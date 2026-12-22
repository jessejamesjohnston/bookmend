package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.usb.verify.BoundedDigest
import com.merrimentlabs.bookmend.usb.verify.IncrementalDigest
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Timer
import kotlin.concurrent.timerTask
import java.util.zip.ZipInputStream

/**
 * The checksum a catalog publishes for the download as served (the `.zip`).
 * ChromeOS catalogs publish SHA-1; the Googlebook catalog publishes MD5 of the
 * same thing.
 */
data class ExpectedDigest(val algorithm: String, val hex: String) {
    companion object {
        fun sha1(hex: String) = ExpectedDigest("SHA-1", hex)
        fun md5(hex: String) = ExpectedDigest("MD5", hex)
    }
}

/**
 * Everything between an opened image stream and a claimed drive: size check,
 * unzip, write, authenticity check and read-back. No Android types, so the
 * whole path runs in plain JVM tests against a simulated drive.
 *
 * Images are written in 512-byte sectors through [BotDevice]. The drive's
 * capacity is read first: when the image size is known up front (a catalog
 * size, a raw file's length, a zip entry header), a drive that is too small
 * fails before any download is read. When it isn't known, a write past the
 * end of the drive is still reported as "too small", not as a hardware fault.
 *
 * @param finishingNoteAfterMs How long the cache flush may take before the screen says the write
 *   is finishing, so a slow flush never looks like a hang.
 */
class FlashEngine(
    private val clock: () -> Long = System::currentTimeMillis,
    private val finishingNoteAfterMs: Long = 3_000,
) {

    /** [FINISHING]: the drive is putting the last of the write on its media (a slow cache flush). */
    enum class Step { UNPACKING, DOWNLOADING, WRITING, FINISHING, VERIFYING }

    /**
     * [SECTOR_SIZE]: the drive's sectors aren't the size recovery images are laid out for.
     * [FLUSH]: the drive reported a medium or hardware error while flushing the write to its media.
     * [SOURCE_SHORT], [SOURCE_LONG]: a raw image gave fewer or more bytes than its source declared.
     */
    enum class Failure { INVALID_ZIP, NOT_A_RECOVERY_IMAGE, DRIVE_TOO_SMALL, SECTOR_SIZE, HARDWARE_WRITE, FLUSH, AUTHENTICITY, VERIFICATION, SOURCE_SHORT, SOURCE_LONG }

    sealed interface Outcome {
        /**
         * [flushConfirmed]: false when the drive never confirmed it had put the write on its media.
         * [sizeKnown]: false for a raw image whose source declared no length, so a source that ended
         * early can't be told from one that ended at its end.
         */
        data class Success(val verification: UsbFlasher.Verification, val flushConfirmed: Boolean = true, val sizeKnown: Boolean = true) : Outcome
        data object Canceled : Outcome
        data class Failed(val failure: Failure) : Outcome
    }

    interface Listener {
        fun onStep(step: Step) {}
        fun onProgress(fraction: Float) {}
        fun onVerifyProgress(fraction: Float) {}

        /** The drive holds this much of the image: [ImageOnDrive.PART] comes just before an attempt's first byte is sent. */
        fun onImageOnDrive(holds: ImageOnDrive) {}
    }

    @Volatile
    private var isCanceled = false

    @Volatile
    private var isVerificationSkipped = false

    /** How much of an image this engine has put on the drive, in this attempt or an earlier one. */
    @Volatile
    var imageOnDrive = ImageOnDrive.NONE
        private set

    private fun nowHolds(holds: ImageOnDrive, listener: Listener) {
        imageOnDrive = holds
        listener.onImageOnDrive(holds)
    }

    /**
     * Stops the write. Once every byte is written the drive holds a whole
     * image, so a stop that arrives during the read-back check only ends the
     * check early (reported as skipped); it never undoes the write.
     */
    fun cancel() {
        isCanceled = true
    }

    /** Ends an in-flight verification early. Skipping is not a failure. */
    fun skipVerification() {
        isVerificationSkipped = true
    }

    /**
     * Clears a cancel or skip before another attempt. [flash] deliberately
     * doesn't do this itself: a cancel that arrives just before the write
     * loop starts must still stop it.
     */
    fun reset() {
        isCanceled = false
        isVerificationSkipped = false
        // The last attempt's image is still there, and it failed its checks: no whole image to speak of.
        if (imageOnDrive == ImageOnDrive.WHOLE) imageOnDrive = ImageOnDrive.PART
    }

    /**
     * Writes [source] to [bot] and verifies it. The caller owns [source]'s
     * stream and the drive: this closes neither.
     *
     * @param expected The catalog checksum of the download; null for local
     *   files, which get write verification only.
     * @param expectedImageSize The catalog's uncompressed size, when known.
     * @param requireDiskImage For a picked file: the first sector written must
     *   start like a recovery image ([RecoveryImageFormat.isDiskImage]), or
     *   nothing is written. The file was checked when it was picked; this
     *   holds for what is actually read now.
     */
    fun flash(
        source: OpenedSource,
        bot: BotDevice,
        expected: ExpectedDigest?,
        expectedImageSize: Long?,
        listener: Listener,
        requireDiskImage: Boolean = false,
    ): Outcome {
        if (isCanceled) return Outcome.Canceled

        val capacity = bot.readCapacity()
        // A recovery image's partition table assumes 512-byte sectors; on any other drive the image
        // would land scrambled, and a drive that tolerates the mismatch would even read it back.
        if (capacity != null && !capacity.fitsRecoveryImages) return Outcome.Failed(Failure.SECTOR_SIZE)
        val driveBytes = capacity?.bytes
        val catalogSize = expectedImageSize?.takeIf { it > 0 }
        val upFrontSize = catalogSize ?: source.contentLength.takeIf { !source.isZip && it > 0 }
        if (tooBig(upFrontSize, driveBytes)) return Outcome.Failed(Failure.DRIVE_TOO_SMALL)

        // With a catalog checksum, hash the raw (compressed) stream as it flows
        // past, so the download's digest is ready when the write finishes.
        val sourceDigest = expected?.let { IncrementalDigest(it.algorithm) }
        val sourceStream: InputStream =
            if (sourceDigest != null) DigestingInputStream(source.stream, sourceDigest) else source.stream

        val image = when (val opened = openImage(source, sourceStream, catalogSize, driveBytes, listener)) {
            is Opened.Failed -> return Outcome.Failed(opened.failure)
            is Opened.Ok -> opened
        }
        val written = when (val result = writeImage(image, bot, driveBytes, requireDiskImage, listener)) {
            is Written.Stopped -> return result.outcome
            is Written.Ok -> result
        }
        // Everything is sent; ask the drive to put its cache on the media before anything is
        // checked or called done. Only a medium or hardware error fails the write; a flush never
        // confirmed is carried to the result, so "ready" doesn't claim more than is known.
        val flush = flush(bot, listener)
        if (flush == BotDevice.FlushOutcome.FAILED) return Outcome.Failed(Failure.FLUSH)
        val flushConfirmed = flush != BotDevice.FlushOutcome.UNCONFIRMED
        if (flushConfirmed) nowHolds(ImageOnDrive.WHOLE, listener)

        // Authenticity: a zip's central directory sits past the .bin entry, so
        // drain the rest of the download before comparing checksums.
        if (sourceDigest != null) {
            val drain = ByteArray(READ_BUFFER)
            while (sourceStream.read(drain) != -1) {
                if (isCanceled) return Outcome.Canceled
            }
            if (!IncrementalDigest.matches(expected.hex, sourceDigest.hexDigest())) {
                return Outcome.Failed(Failure.AUTHENTICITY)
            }
        }

        return when (val checked = readBack(bot, written, authentic = expected != null, listener)) {
            is Outcome.Success -> checked.copy(flushConfirmed = flushConfirmed, sizeKnown = source.isZip || image.declaredBytes != null || expected != null)
            else -> checked
        }
    }

    /** The image's bytes, ready to stream, and the best guess at how many there are (for progress). */
    private sealed interface Opened {
        /** [declaredBytes]: how many bytes a raw image's source said it holds, when it said. */
        class Ok(val data: InputStream, val estimatedSize: Long, val declaredBytes: Long? = null) : Opened
        class Failed(val failure: Failure) : Opened
    }

    /**
     * Finds the image in [source]: the first .bin entry of a zip, or the
     * stream itself. A zip entry's header size is checked against the drive
     * when the catalog gave none.
     */
    private fun openImage(source: OpenedSource, sourceStream: InputStream, catalogSize: Long?, driveBytes: Long?, listener: Listener): Opened {
        // Progress denominator, best first: the catalog size, the zip entry
        // header, a 3x-compression guess from the download size, then 4 GB.
        val estimate: Long = catalogSize ?: when {
            source.contentLength > 0 && source.isZip -> source.contentLength * 3
            source.contentLength > 0 -> source.contentLength
            else -> FALLBACK_ESTIMATE
        }
        if (!source.isZip) {
            listener.onStep(Step.DOWNLOADING)
            return Opened.Ok(sourceStream, estimate, declaredBytes = source.contentLength.takeIf { it > 0 })
        }
        listener.onStep(Step.UNPACKING)
        val zip = ZipInputStream(sourceStream)
        var entry = zip.nextEntry
        while (entry != null && (entry.isDirectory || !entry.name.endsWith(".bin", ignoreCase = true))) {
            entry = zip.nextEntry
        }
        if (entry == null) return Opened.Failed(Failure.INVALID_ZIP)
        if (catalogSize == null && entry.size > 0) {
            if (tooBig(entry.size, driveBytes)) return Opened.Failed(Failure.DRIVE_TOO_SMALL)
            return Opened.Ok(zip, entry.size)
        }
        return Opened.Ok(zip, estimate)
    }

    /** How the write ended: every byte on the drive, with their count and digest, or stopped short. */
    private sealed interface Written {
        class Ok(val bytes: Long, val digestHex: String) : Written
        class Stopped(val outcome: Outcome) : Written
    }

    /**
     * Streams the image to the drive in whole sectors, digesting the bytes as
     * they pass: that digest is what the read-back is checked against.
     */
    private fun writeImage(image: Opened.Ok, bot: BotDevice, driveBytes: Long?, requireDiskImage: Boolean, listener: Listener): Written {
        listener.onStep(Step.WRITING)
        val data = image.data
        val writtenDigest = IncrementalDigest()
        var totalRead = 0L
        var lba = 0L
        var lastUpdate = clock()
        val readBuffer = ByteArray(READ_BUFFER)
        val chunk = ByteArray(CHUNK_BUFFER)
        var chunkPos = 0

        var headChecked = !requireDiskImage
        fun write(bytes: ByteArray): Written? {
            if (!headChecked) {
                if (!RecoveryImageFormat.isDiskImage(bytes)) return Written.Stopped(Outcome.Failed(Failure.NOT_A_RECOVERY_IMAGE))
                headChecked = true
            }
            // Before the attempt's first byte: from here on, whatever ends it leaves part of an image.
            if (lba == 0L) nowHolds(ImageOnDrive.PART, listener)
            if (bot.writeSectors(lba, bytes)) {
                lba += bytes.size / SECTOR
                return null
            }
            val pastEnd = driveBytes != null && (lba * SECTOR + bytes.size) > driveBytes
            return Written.Stopped(Outcome.Failed(if (pastEnd) Failure.DRIVE_TOO_SMALL else Failure.HARDWARE_WRITE))
        }

        var bytesRead = data.read(readBuffer)
        while (bytesRead != -1) {
            if (isCanceled) return Written.Stopped(Outcome.Canceled)
            writtenDigest.update(readBuffer, 0, bytesRead)
            System.arraycopy(readBuffer, 0, chunk, chunkPos, bytesRead)
            chunkPos += bytesRead
            totalRead += bytesRead

            if (chunkPos >= WRITE_THRESHOLD) {
                val whole = (chunkPos / SECTOR) * SECTOR
                write(chunk.copyOf(whole))?.let { return it }
                val remainder = chunkPos - whole
                if (remainder > 0) System.arraycopy(chunk, whole, chunk, 0, remainder)
                chunkPos = remainder
            }

            val now = clock()
            if (now - lastUpdate > PROGRESS_INTERVAL_MS) {
                lastUpdate = now
                listener.onProgress((totalRead.toDouble() / image.estimatedSize).toFloat().coerceIn(0f, 1f))
            }
            bytesRead = data.read(readBuffer)
        }

        // A stop can end the download (it disconnects it); that end is not the image's end.
        if (isCanceled) return Written.Stopped(Outcome.Canceled)
        // A picked file that gave no bytes never reached the disk image check in write(): no
        // sector was sent, and an empty read is not an image, so it ends here and not as a success.
        // It comes before the length check below, whose failures say the drive may be partly written.
        if (requireDiskImage && totalRead == 0L) return Written.Stopped(Outcome.Failed(Failure.NOT_A_RECOVERY_IMAGE))
        // The read-back compares the drive with the bytes read, so it can't see bytes that never
        // came: a provider can end a file early (a cloud pipe whose download failed) without an
        // error. A raw image whose source declared its length must give exactly that many.
        image.declaredBytes?.let { declared ->
            if (totalRead < declared) return Written.Stopped(Outcome.Failed(Failure.SOURCE_SHORT))
            if (totalRead > declared) return Written.Stopped(Outcome.Failed(Failure.SOURCE_LONG))
        }

        // The last partial sector, zero-padded. The padding never enters a digest.
        if (chunkPos > 0) {
            val padded = ByteArray(((chunkPos + SECTOR - 1) / SECTOR) * SECTOR)
            System.arraycopy(chunk, 0, padded, 0, chunkPos)
            write(padded)?.let { return it }
        }
        return Written.Ok(totalRead, writtenDigest.hexDigest())
    }

    /**
     * Write verification: reads back whole sectors, digests exactly the bytes
     * that were written, and compares. A stop or a skip here ends only the
     * check: every byte is already on the drive.
     *
     * @param authentic The download already matched its catalog checksum.
     */
    private fun readBack(bot: BotDevice, written: Written.Ok, authentic: Boolean, listener: Listener): Outcome {
        listener.onStep(Step.VERIFYING)
        listener.onVerifyProgress(0f)
        val readBack = BoundedDigest(written.bytes)
        val totalSectors = (written.bytes + SECTOR - 1) / SECTOR
        var verifyLba = 0L
        var lastVerifyUpdate = clock()
        while (verifyLba < totalSectors) {
            // The download's checksum was compared before the read-back began, so a skip loses only the read-back.
            if (isCanceled || isVerificationSkipped) {
                return Outcome.Success(if (authentic) UsbFlasher.Verification.CHECKSUM_ONLY else UsbFlasher.Verification.SKIPPED)
            }
            val sectors = minOf(VERIFY_CHUNK_SECTORS.toLong(), totalSectors - verifyLba).toInt()
            val bytes = bot.readSectors(verifyLba, sectors)
                ?: return Outcome.Failed(Failure.VERIFICATION)
            readBack.offer(bytes, bytes.size)
            verifyLba += sectors
            val now = clock()
            if (now - lastVerifyUpdate > PROGRESS_INTERVAL_MS) {
                lastVerifyUpdate = now
                listener.onVerifyProgress((readBack.bytesDigested.toDouble() / written.bytes).toFloat().coerceIn(0f, 1f))
            }
        }
        listener.onVerifyProgress(1f)
        if (!IncrementalDigest.matches(written.digestHex, readBack.hexDigest())) {
            return Outcome.Failed(Failure.VERIFICATION)
        }
        return Outcome.Success(if (authentic) UsbFlasher.Verification.AUTHENTIC else UsbFlasher.Verification.WRITE_VERIFIED)
    }

    /** The cache flush; if it takes more than a few seconds, the screen says the write is finishing. */
    private fun flush(bot: BotDevice, listener: Listener): BotDevice.FlushOutcome {
        // The note is posted, if at all, before the flush is marked over: a note firing as the
        // flush ends can't land after the steps that follow it.
        val lock = Any()
        var over = false
        val note = Timer(true)
        note.schedule(timerTask { synchronized(lock) { if (!over) listener.onStep(Step.FINISHING) } }, finishingNoteAfterMs)
        try {
            return bot.synchronizeCache().outcome
        } finally {
            synchronized(lock) { over = true }
            note.cancel()
        }
    }

    /** The same rule the drive step shows and applies ([DriveRequirement]). */
    private fun tooBig(imageBytes: Long?, driveBytes: Long?) =
        imageBytes != null && driveBytes != null && !DriveRequirement(imageBytes).fits(driveBytes)

    /** Passes every byte read through [digest], while ZipInputStream consumes the stream. */
    private class DigestingInputStream(
        source: InputStream,
        private val digest: IncrementalDigest
    ) : FilterInputStream(source) {

        private val single = ByteArray(1)

        override fun read(): Int {
            val value = super.read()
            if (value != -1) {
                single[0] = value.toByte()
                digest.update(single, 0, 1)
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) digest.update(b, off, count)
            return count
        }
    }

    private companion object {
        const val SECTOR = BotDevice.Capacity.RECOVERY_IMAGE_SECTOR
        const val READ_BUFFER = 64 * 1024
        const val CHUNK_BUFFER = 128 * 1024

        /** Write once at least this much is buffered (whole sectors only). */
        const val WRITE_THRESHOLD = 64 * 1024

        /** Read-back chunk: 128 sectors = 64 KB, the same discipline as the write path. */
        const val VERIFY_CHUNK_SECTORS = 128
        const val PROGRESS_INTERVAL_MS = 500L
        const val FALLBACK_ESTIMATE = 4L * 1024 * 1024 * 1024
    }
}

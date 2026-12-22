package com.merrimentlabs.bookmend.usb

import android.content.Context
import android.hardware.usb.UsbManager
import android.util.Log
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.data.OffHostRedirectException
import com.merrimentlabs.bookmend.util.joinSentences
import java.io.InputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes or erases the drive a hold confirmed: the one place the app's screens reach a drive.
 *
 * Android gives apps no block device for a USB drive, so everything goes through the drive's
 * own mass-storage protocol ([com.merrimentlabs.bookmend.usb.bot.BotDevice]). Each write or
 * erase first opens the drive through [openConfirmed], which refuses anything but the drive
 * held. A write then opens the image (a download from Google, or a picked file) and hands both
 * to [FlashEngine], which streams the image onto the drive and checks it; the outcome comes back
 * as a [Result] whose words are ready for the screen. The drive is released however it ends.
 */
class UsbFlasher(
    private val context: Context,
    private val drives: DriveConnector,
    sources: ImageSourceOpener? = null,
    finishingNoteAfterMs: Long = 3_000,
) {

    /** Reaches a download blocked on the network when the person stops. */
    private val stops = StopSignal()
    private val sources: ImageSourceOpener = sources ?: HttpAndContentSourceOpener(context, stops = stops)


    constructor(usbManager: UsbManager, context: Context) :
        this(context, UsbDriveConnector(usbManager, context))

    companion object {
        private const val TAG = "UsbFlasher"
        private const val SECTOR_SIZE = BotDevice.Capacity.RECOVERY_IMAGE_SECTOR

        /** Read-back chunk: 128 sectors = 64 KB, the same buffer discipline as the write path. */
        private const val VERIFY_CHUNK_SECTORS = 128

        /** Erase: zero the first 16 MiB (MBR/GPT + early filesystem metadata). */
        private const val HEAD_WIPE_BYTES = 16L * 1024 * 1024

        /** Erase: zero the last 1 MiB (backup GPT), when capacity is known. */
        private const val TAIL_WIPE_BYTES = 1L * 1024 * 1024
    }

    /** Terminal outcome of a flash attempt. */
    sealed interface Result {
        /**
         * The image was written and verification reached the stated level. [flushConfirmed]: false
         * when the drive never confirmed it had put the write on its media. [sizeKnown]: false for a
         * picked raw image that declared no length, so whether all of it was read can't be known.
         */
        data class Success(val verification: Verification, val flushConfirmed: Boolean = true, val sizeKnown: Boolean = true) : Result

        /** The user canceled; the drive holds a partial image. */
        data object Canceled : Result

        /**
         * Writing failed. [message] is localized and user-facing. [fromTransfers]: the failure came
         * from the drive's transfers, which a pulled drive also causes. [offersErase]: the drive may
         * be partly written and [message] ends by saying to erase it. [wordsIfUnplugged]: the same
         * failure's words once the drive is unplugged, which say to plug it in first.
         */
        data class WriteError(
            val message: String,
            val fromTransfers: Boolean = false,
            val offersErase: Boolean = false,
            val wordsIfUnplugged: String? = null,
        ) : Result

        /**
         * Nothing was opened: the drive at the path isn't the one held, or it
         * was unplugged since. Only a new hold on the drive step can go on.
         */
        data class DriveNotConfirmed(val message: String) : Result

        /**
         * The write completed but verification failed: either the download's
         * checksum didn't match the manifest or the read-back didn't match
         * what was written. The drive contents cannot be trusted; the caller
         * should offer a retry.
         */
        data class VerificationError(val message: String, val fromTransfers: Boolean = false) : Result
    }

    /** How far verification got on a successful flash. */
    enum class Verification {
        /** Download matched the manifest checksum AND the read-back matched the write. */
        AUTHENTIC,

        /** No manifest checksum available (local image); the read-back matched the write. */
        WRITE_VERIFIED,

        /**
         * A download that matched the catalog checksum, whose read-back the
         * person skipped. Skipping is not a failure.
         */
        CHECKSUM_ONLY,

        /** The user chose to skip mid-verification. Skipping is not a failure. */
        SKIPPED
    }

    private val engine = FlashEngine(finishingNoteAfterMs = finishingNoteAfterMs)

    /** How much of an image this flasher has put on the drive, in this attempt or an earlier one. */
    val imageOnDrive: ImageOnDrive get() = engine.imageOnDrive

    /**
     * The one way a drive is opened for writing or erasing: only if the device
     * now at the held path is still the held drive ([ConfirmedDrive]), checked
     * before the open and again after it (the open may reset the drive's port), and its size
     * checked after. The device opened is the one
     * at the path now, never the hold's stale object.
     */
    private fun openConfirmed(grant: WriteGrant): Claim {
        val now = drives.deviceAt(grant.identity.path, grant.device)
        // Nothing was written by this open; whether an earlier write left the drive partly written
        // is for the screen to say, which knows whether one had started.
        when (ConfirmedDrive.check(grant.identity, now, grant.wasUnplugged())) {
            ConfirmedDrive.Refusal.UNPLUGGED -> return Claim.Refused(context.getString(R.string.error_drive_unplugged_unwritten), EraseFailure.UNPLUGGED)
            ConfirmedDrive.Refusal.DIFFERENT_DRIVE -> return Claim.Refused(context.getString(R.string.error_drive_changed), EraseFailure.DIFFERENT_DRIVE)
            null -> Unit
        }
        // The drive the person confirmed: the one open that may reset its port.
        val claim = drives.connectSelected(checkNotNull(now).device)
        // The open may have reset the drive's port: the device at the held path is checked again
        // before anything is read for the size or written.
        if (claim is Claim.Ok) {
            when (ConfirmedDrive.check(grant.identity, drives.deviceAt(grant.identity.path, grant.device), grant.wasUnplugged())) {
                ConfirmedDrive.Refusal.UNPLUGGED -> {
                    claim.release()
                    return Claim.Refused(context.getString(R.string.error_drive_unplugged_unwritten), EraseFailure.UNPLUGGED)
                }
                ConfirmedDrive.Refusal.DIFFERENT_DRIVE -> {
                    claim.release()
                    return Claim.Refused(context.getString(R.string.error_drive_changed), EraseFailure.DIFFERENT_DRIVE)
                }
                null -> Unit
            }
        }
        if (claim is Claim.Ok && grant.identity.capacityBytes != null) {
            val size = claim.bot.readCapacity()?.bytes
            if (!ConfirmedDrive.sizeMatches(grant.identity, size)) {
                claim.release()
                // A size it won't report says nothing about which drive it is, only that it can't be told.
                return if (size == null) {
                    Claim.Refused(context.getString(R.string.error_drive_size_unread), EraseFailure.SIZE_UNREAD)
                } else {
                    Claim.Refused(context.getString(R.string.error_drive_changed), EraseFailure.DIFFERENT_DRIVE)
                }
            }
        }
        return claim
    }

    /**
     * Stops the flash from any thread. The open download is interrupted too, so
     * a read waiting on the network (between reconnects, or on a stalled
     * connection) ends at once and the flash returns [Result.Canceled]; the
     * flash's own thread then closes the stream and the screen erases the drive.
     */
    fun cancel() {
        engine.cancel()
        // Disconnecting can touch the network; the caller is often the main thread. This thread
        // only signals, and nothing it meets may end the app: the stop already holds through
        // engine.cancel(), so the flash ends and the erase follows either way.
        val stopping = thread(name = "bookmend-stop", isDaemon = true, start = false) {
            try {
                stops.stop()
            } catch (e: Exception) {
                Log.e(TAG, "Signaling the stop failed; the flash stops at its next step", e)
            }
        }
        stopping.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, e -> Log.e(TAG, "The stop's thread failed", e) }
        stopping.start()
    }

    /** Requests that an in-flight verification pass end early (skip ≠ fail). */
    fun skipVerification() {
        engine.skipVerification()
    }

    /** Clears a cancel or skip so the next flash runs: call before a retry. */
    fun reset() {
        engine.reset()
        stops.reset()
    }

    /**
     * Streams [image] onto the drive [grant] names, then verifies it. The
     * drive is claimed before the download starts, so a drive that can't be
     * used (no permission, too small) never costs a download. A download is
     * always checked against its catalog checksum; a local file gets write
     * verification only.
     *
     * @param onStep Human-readable phase announcements.
     * @param onProgress Write progress, 0..1.
     * @param onVerifyProgress Read-back verification progress, 0..1.
     * @param onImageOnDrive How much of the image the drive holds, at each change: part of
     *   it just before the first byte is sent, all of it once the drive has saved the last.
     */
    suspend fun flashImageToUsb(
        grant: WriteGrant,
        image: ImageToWrite,
        onStep: (String) -> Unit,
        onProgress: (Float) -> Unit,
        onVerifyProgress: (Float) -> Unit = {},
        onImageOnDrive: (ImageOnDrive) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        var releaseDrive: (() -> Unit)? = null
        var stream: InputStream? = null
        try {
            val claim = openConfirmed(grant)
            if (claim is Claim.Refused) return@withContext Result.DriveNotConfirmed(claim.message)
            if (claim is Claim.Failed) return@withContext writeError(claim.message)
            val drive = claim as Claim.Ok
            releaseDrive = drive.release

            val url = when (image) {
                is ImageToWrite.Download -> image.url
                is ImageToWrite.LocalFile -> image.uri
            }
            val opened = when (val source = sources.open(url, onStep)) {
                is SourceResult.Failed -> return@withContext writeError(source.message)
                is SourceResult.Ok -> source.source
            }
            stream = opened.stream
            // The stop interrupts the download; this thread, the reader, closes it in the finally.
            opened.interruptible?.let(stops::register)

            val local = image is ImageToWrite.LocalFile
            val expected = (image as? ImageToWrite.Download)?.digest
            val catalogSize = (image as? ImageToWrite.Download)?.imageBytes
            val listener = object : FlashEngine.Listener {
                override fun onStep(step: FlashEngine.Step) = onStep(context.getString(stepText(step, local)))
                override fun onProgress(fraction: Float) = onProgress(fraction)
                override fun onVerifyProgress(fraction: Float) = onVerifyProgress(fraction)
                override fun onImageOnDrive(holds: ImageOnDrive) = onImageOnDrive(holds)
            }
            when (val outcome = engine.flash(opened, drive.bot, expected, catalogSize, listener, requireDiskImage = local)) {
                is FlashEngine.Outcome.Success -> Result.Success(outcome.verification, outcome.flushConfirmed, outcome.sizeKnown)
                FlashEngine.Outcome.Canceled -> Result.Canceled
                is FlashEngine.Outcome.Failed -> failure(outcome.failure, local)
            }
        } catch (e: Exception) {
            if (stops.isStopped) {
                // The stop interrupted the download under a blocked read; that's the stop, not a failure.
                return@withContext Result.Canceled
            }
            if (e is OffHostRedirectException) {
                Log.e(TAG, "Refused a redirect away from the download host")
                return@withContext downloadError(R.string.error_off_host)
            }
            if (e is DownloadLostException) {
                Log.e(TAG, "Download lost", e)
                return@withContext downloadError(R.string.error_download_lost)
            }
            // The download failed, not the drive: its zip is damaged, or ends early.
            if (image is ImageToWrite.Download && (e is java.util.zip.ZipException || e is java.io.EOFException)) {
                Log.e(TAG, "The download couldn't be unpacked", e)
                return@withContext downloadError(R.string.error_download_damaged)
            }
            // The picked file failed, not the drive: its provider's read, or a zip that ends early.
            if (image is ImageToWrite.LocalFile && (e is PickedFileReadException || e is java.util.zip.ZipException || e is java.io.EOFException)) {
                Log.e(TAG, "The picked file couldn't be read", e)
                return@withContext fileError(R.string.error_file_read, R.string.error_file_read_unplugged)
            }
            Log.e(TAG, "Error flashing to USB", e)
            Result.WriteError(context.getString(R.string.error_write_failed), fromTransfers = true)
        } finally {
            try {
                stream?.close()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to close input stream", e)
            }
            try {
                releaseDrive?.invoke()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to close USB connection", e)
            }
        }
    }

    private fun stepText(step: FlashEngine.Step, local: Boolean): Int = when (step) {
        FlashEngine.Step.UNPACKING -> if (local) R.string.step_unpacking_local else R.string.step_downloading_unpacking
        FlashEngine.Step.DOWNLOADING -> if (local) R.string.step_reading_local else R.string.step_downloading
        FlashEngine.Step.WRITING -> R.string.step_writing_usb
        FlashEngine.Step.FINISHING -> R.string.step_finishing_write
        FlashEngine.Step.VERIFYING -> R.string.step_verifying
    }

    private fun failure(failure: FlashEngine.Failure, local: Boolean): Result = when (failure) {
        // A picked file can be swapped for the right one; Google's own download can only be tried again.
        FlashEngine.Failure.INVALID_ZIP -> Result.WriteError(context.getString(if (local) R.string.error_invalid_zip else R.string.error_download_no_image))
        FlashEngine.Failure.NOT_A_RECOVERY_IMAGE -> Result.WriteError(context.getString(R.string.error_not_recovery_image))
        FlashEngine.Failure.DRIVE_TOO_SMALL -> Result.WriteError(context.getString(R.string.error_drive_too_small))
        FlashEngine.Failure.SECTOR_SIZE -> Result.WriteError(context.getString(R.string.error_drive_sector_size))
        FlashEngine.Failure.FLUSH -> Result.WriteError(context.getString(R.string.error_flush_failed))
        FlashEngine.Failure.HARDWARE_WRITE -> Result.WriteError(context.getString(R.string.error_hardware_write), fromTransfers = true)
        FlashEngine.Failure.AUTHENTICITY -> Result.VerificationError(context.getString(R.string.error_authenticity_failed))
        FlashEngine.Failure.VERIFICATION -> Result.VerificationError(context.getString(R.string.error_verification_failed), fromTransfers = true)
        // A download is resumed to its full length, and checked against Google's checksum besides.
        FlashEngine.Failure.SOURCE_SHORT ->
            if (local) fileError(R.string.error_file_short, R.string.error_file_short_unplugged) else downloadError(R.string.error_download_lost)
        FlashEngine.Failure.SOURCE_LONG ->
            if (local) fileError(R.string.error_file_long, R.string.error_file_long_unplugged) else downloadError(R.string.error_download_lost)
    }

    /** The picked file failed. Once some of it is on the drive, [words] say so and the erase is offered. */
    private fun fileError(words: Int, unplugged: Int): Result =
        if (engine.imageOnDrive == ImageOnDrive.NONE) Result.WriteError(context.getString(R.string.error_file_unwritten))
        else Result.WriteError(context.getString(words), offersErase = true, wordsIfUnplugged = context.getString(unplugged))

    private fun downloadError(words: Int): Result = writeError(context.getString(words))

    /**
     * The write can't go on, and not because of the drive: [why]. Once some of the image is on the
     * drive, from this attempt or one before it, the words say so and the erase is offered.
     */
    private fun writeError(why: String): Result {
        if (engine.imageOnDrive == ImageOnDrive.NONE) return Result.WriteError(why)
        return Result.WriteError(
            joinSentences(why, context.getString(R.string.error_part_written)),
            offersErase = true,
            wordsIfUnplugged = joinSentences(why, context.getString(R.string.error_part_written_unplugged))
        )
    }

    /** Terminal outcome of an erase. */
    sealed interface EraseResult {
        data object Done : EraseResult

        /** Erased and read back as empty, but the drive never confirmed it had saved the zeros. */
        data object DoneUnconfirmed : EraseResult
        /**
         * [driveNotConfirmed]: the device at the held port wasn't the held drive, so the way on is the drive step.
         * [failure] says why, for the words after a stop; [wipeBegan]: zeros may have reached the drive, so
         * the drive may be partly erased even where nothing else was written.
         */
        data class Error(
            val message: String,
            val driveNotConfirmed: Boolean = false,
            val failure: EraseFailure = EraseFailure.ERASE,
            val wipeBegan: Boolean = false,
        ) : EraseResult
    }

    /**
     * Erases the drive by zeroing its partition structures: the first 16 MiB
     * (MBR/primary GPT plus early filesystem metadata) and, when the drive's
     * capacity is readable, the last 1 MiB (backup GPT). Operating systems then
     * see a blank drive and offer to format it.
     *
     * This is a signature wipe, not data destruction, matching what the
     * desktop Chromebook Recovery Utility's erase does without its FAT32
     * reformat. It takes seconds, so unlike the flash it runs without the
     * KeepAlive foreground service.
     */
    suspend fun eraseDevice(
        grant: WriteGrant,
        onProgress: (Float) -> Unit
    ): EraseResult = withContext(Dispatchers.IO) {
        var releaseDrive: (() -> Unit)? = null
        var wipeBegan = false
        try {
            val claim = openConfirmed(grant)
            if (claim is Claim.Refused) return@withContext EraseResult.Error(claim.message, driveNotConfirmed = true, failure = claim.why)
            if (claim is Claim.Failed) {
                return@withContext EraseResult.Error(claim.message)
            }
            val ok = claim as Claim.Ok
            releaseDrive = ok.release
            val bot = ok.bot

            val capacity = bot.readCapacity()
            if (capacity == null) {
                Log.w(TAG, "READ CAPACITY failed; wiping the head only.")
            }
            // The wipe's offsets count 512-byte sectors; on a drive with other sectors they'd land elsewhere.
            if (capacity != null && !capacity.fitsRecoveryImages) {
                Log.e(TAG, "The drive's sector size is ${capacity.sectorSize} bytes; erasing would land elsewhere, so it wasn't erased")
                return@withContext EraseResult.Error(context.getString(R.string.error_drive_sector_size), failure = EraseFailure.SECTOR_SIZE)
            }

            val headSectors = HEAD_WIPE_BYTES / SECTOR_SIZE
            val headToWipe = capacity?.let { minOf(headSectors, it.totalSectors) } ?: headSectors
            val tailSectors =
                if (capacity != null && capacity.totalSectors > headSectors + TAIL_WIPE_BYTES / SECTOR_SIZE) {
                    TAIL_WIPE_BYTES / SECTOR_SIZE
                } else 0L
            val totalToWipe = headToWipe + tailSectors
            var wiped = 0L
            val zeros = ByteArray(VERIFY_CHUNK_SECTORS * SECTOR_SIZE)

            fun wipeRange(startLba: Long, count: Long): Boolean {
                wipeBegan = true
                var lba = startLba
                val end = startLba + count
                while (lba < end) {
                    val sectors = minOf(VERIFY_CHUNK_SECTORS.toLong(), end - lba).toInt()
                    val buffer = if (sectors == VERIFY_CHUNK_SECTORS) zeros else ByteArray(sectors * SECTOR_SIZE)
                    if (!bot.writeSectors(lba, buffer)) {
                        Log.e(TAG, "Failed to zero sectors at LBA $lba")
                        return false
                    }
                    lba += sectors
                    wiped += sectors
                    onProgress((wiped.toDouble() / totalToWipe).toFloat().coerceIn(0f, 1f))
                }
                return true
            }

            if (!wipeRange(0, headToWipe)) {
                return@withContext EraseResult.Error(context.getString(R.string.error_erase_failed), wipeBegan = true)
            }
            if (tailSectors > 0 && capacity != null) {
                if (!wipeRange(capacity.totalSectors - tailSectors, tailSectors)) {
                    return@withContext EraseResult.Error(context.getString(R.string.error_erase_failed), wipeBegan = true)
                }
            }
            // Done only once the drive has the zeros on its media and block 0 reads back as zeros:
            // worn flash can accept every write and keep none.
            val flush = bot.synchronizeCache().outcome
            if (flush == BotDevice.FlushOutcome.FAILED) {
                return@withContext EraseResult.Error(context.getString(R.string.error_erase_flush_failed), failure = EraseFailure.FLUSH, wipeBegan = true)
            }
            if (bot.readSectors(0L, 1)?.all { it == 0.toByte() } != true) {
                Log.e(TAG, "The erase didn't stick")
                return@withContext EraseResult.Error(context.getString(R.string.error_erase_failed), wipeBegan = true)
            }
            onProgress(1f)
            if (flush == BotDevice.FlushOutcome.UNCONFIRMED) EraseResult.DoneUnconfirmed else EraseResult.Done
        } catch (e: Exception) {
            Log.e(TAG, "Error erasing USB device", e)
            EraseResult.Error(context.getString(R.string.error_erase_failed), wipeBegan = wipeBegan)
        } finally {
            try {
                releaseDrive?.invoke()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to close USB connection", e)
            }
        }
    }
}

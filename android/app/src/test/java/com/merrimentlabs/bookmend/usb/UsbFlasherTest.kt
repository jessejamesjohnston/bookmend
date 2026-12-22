package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * The whole flash path, end to end, against a simulated drive: download (or
 * unzip), write, authenticity check and read-back. The bar is the one that
 * matters for a tool that erases drives: the bytes on the drive are the image,
 * and every failure stops with the message the person will actually read.
 */
@RunWith(RobolectricTestRunner::class)
class UsbFlasherTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)

    /** Not a multiple of 512, and longer than one 64 KB write, so padding and chunking both run. */
    private val image = diskImage(3 * 65536 + 700)

    private fun drive(sectors: Long = 4096) = FakeMassStorage(totalSectors = sectors)

    private suspend fun flash(
        drive: FakeMassStorage,
        source: ImageSourceOpener,
        expectedSha1: String? = null,
        expectedSize: Long? = null,
        onStep: (UsbFlasher, String) -> Unit = { _, _ -> }
    ): Pair<UsbFlasher.Result, FakeDriveConnector> {
        val connector = FakeDriveConnector(drive)
        val flasher = UsbFlasher(context, connector, source)
        // A catalog size or checksum makes it a download (a size alone gets a checksum that never
        // matches, for tests that stop before the end); neither makes it a picked file.
        val image = if (expectedSha1 != null || expectedSize != null) {
            ImageToWrite.Download("https://example.test/image.zip", ExpectedDigest.sha1(expectedSha1 ?: "0".repeat(40)), expectedSize)
        } else {
            ImageToWrite.LocalFile("content://test/image")
        }
        val result = flasher.flashImageToUsb(
            grant = WriteGrant(device),
            image = image,
            onStep = { onStep(flasher, it) },
            onProgress = {}
        )
        return result to connector
    }

    @Test
    fun rawImageLandsOnTheDriveByteForByte() = runTest {
        val drive = drive()
        val (result, connector) = flash(drive, BytesSource(image, isZip = false))

        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), result)
        assertArrayEquals(image, drive.read(0, image.size))
        val tail = drive.read(0, image.size + 512 - image.size % 512).copyOfRange(image.size, image.size + 512 - image.size % 512)
        assertTrue("final sector is zero-padded", tail.all { it == 0.toByte() })
        assertEquals(1, connector.releases)
    }

    @Test
    fun zippedImageWithMatchingChecksumIsAuthentic() = runTest {
        val zip = zipOf("readme.txt" to "hi".toByteArray(), "chromeos_recovery.bin" to image)
        val drive = drive()
        val (result, _) = flash(drive, BytesSource(zip, isZip = true), expectedSha1 = sha1Hex(zip))

        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.AUTHENTIC), result)
        assertArrayEquals(image, drive.read(0, image.size))
    }

    @Test
    fun checksumIsCaseInsensitive() = runTest {
        val zip = zipOf("image.bin" to image)
        val (result, _) = flash(drive(), BytesSource(zip, isZip = true), expectedSha1 = sha1Hex(zip).uppercase())
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.AUTHENTIC), result)
    }

    @Test
    fun checksumMismatchIsAVerificationError() = runTest {
        val zip = zipOf("image.bin" to image)
        val (result, _) = flash(drive(), BytesSource(zip, isZip = true), expectedSha1 = "0".repeat(40))
        assertEquals(
            UsbFlasher.Result.VerificationError(context.getString(R.string.error_authenticity_failed)),
            result
        )
    }

    @Test
    fun aDownloadWithoutAnImageDoesNotTellThePersonToPickAFile() = runTest {
        // The picked-file words ("Choose the recovery .zip…") would be untrue for Google's own download.
        val zip = zipOf("notes.txt" to image)
        val (result, _) = flash(drive(), BytesSource(zip, isZip = true), expectedSha1 = sha1Hex(zip))
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_download_no_image)), result)
    }

    @Test
    fun zipWithoutABinIsRejectedBeforeTouchingTheDrive() = runTest {
        val drive = drive()
        val source = BytesSource(zipOf("notes.txt" to image), isZip = true)
        val (result, _) = flash(drive, source)

        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_invalid_zip)), result)
        assertTrue("nothing was written", drive.commands.none { it.first == FakeMassStorage.OP_WRITE10 })
    }

    @Test
    fun aFailedSectorWriteStopsWithAHardwareError() = runTest {
        val drive = drive().apply { failWriteAtLba = 10 }
        val (result, connector) = flash(drive, BytesSource(image, isZip = false))
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_hardware_write), fromTransfers = true), result)
        assertEquals(1, connector.releases)
    }

    @Test
    fun aDriveTooSmallForARawImageFailsBeforeReadingIt() = runTest {
        val drive = drive(sectors = 200)
        val source = BytesSource(image, isZip = false)
        val (result, _) = flash(drive, source)

        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_drive_too_small)), result)
        assertEquals("not one byte of the image was read", image.size, source.stream!!.available())
        assertTrue(drive.commands.none { it.first == FakeMassStorage.OP_WRITE10 })
    }

    @Test
    fun aDriveTooSmallForTheCatalogSizeFailsBeforeDownloading() = runTest {
        val zip = zipOf("image.bin" to image)
        val source = BytesSource(zip, isZip = true)
        val (result, _) = flash(drive(sectors = 200), source, expectedSize = image.size.toLong())

        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_drive_too_small)), result)
        assertEquals(zip.size, source.stream!!.available())
    }

    @Test
    fun theEngineRefusesADriveTheScreenWouldRefuse() = runTest {
        // 1.05 MB needs 2 MB as the screen shows it (DriveRequirement); this drive holds 1.5 MB,
        // more than the image's exact bytes but less than the figure the screen asked for.
        val drive = drive(sectors = 2930)
        val zip = zipOf("image.bin" to image)
        val (result, _) = flash(drive, BytesSource(zip, isZip = true), expectedSize = 1_050_000L)
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_drive_too_small)), result)
        assertTrue("nothing was written", drive.commands.none { it.first == FakeMassStorage.OP_WRITE10 })
    }

    @Test
    fun aDriveThatFillsUpMidwayIsTooSmallNotBroken() = runTest {
        // A zip with no catalog size and a streamed entry (sizes only after the
        // data): the size is unknown until the drive runs out.
        val zip = zipOf("image.bin" to image)
        val (result, _) = flash(drive(sectors = 200), BytesSource(zip, isZip = true))
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_drive_too_small)), result)
    }

    @Test
    fun aDriveWithoutACapacityStillFlashes() = runTest {
        val drive = drive().apply { capacityFails = true }
        val (result, _) = flash(drive, BytesSource(image, isZip = false))
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), result)
        assertArrayEquals(image, drive.read(0, image.size))
    }

    @Test
    fun md5CatalogChecksumsAuthenticateToo() = runTest {
        val zip = zipOf("android-desktop_signed_recovery_image.bin" to image)
        val md5 = java.security.MessageDigest.getInstance("MD5").digest(zip).joinToString("") { "%02x".format(it) }
        val flasher = UsbFlasher(context, FakeDriveConnector(drive()), BytesSource(zip, isZip = true))
        val result = flasher.flashImageToUsb(
            WriteGrant(device), ImageToWrite.Download("https://example.test/recovery.zip", ExpectedDigest.md5(md5), null),
            onStep = {}, onProgress = {}
        )
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.AUTHENTIC), result)
    }

    @Test
    fun stepsAreAnnouncedInOrderInPlainWords() = runTest {
        val steps = mutableListOf<String>()
        val zip = zipOf("image.bin" to image)
        flash(drive(), BytesSource(zip, isZip = true), expectedSha1 = sha1Hex(zip)) { _, step -> steps += step }
        assertEquals(
            listOf(R.string.step_downloading_unpacking, R.string.step_writing_usb, R.string.step_verifying)
                .map { context.getString(it) },
            steps
        )
    }

    @Test
    fun aTruncatedPickedZipIsAnErrorNotACrash() = runTest {
        val zip = zipOf("image.bin" to image)
        val (result, connector) = flash(drive(), BytesSource(zip.copyOf(zip.size / 2), isZip = true))
        assertTrue(result is UsbFlasher.Result.WriteError)
        assertEquals(1, connector.releases)
    }

    /** What unzipping [zip] to the end of its first entry throws, as the write meets it. */
    private fun unzipFailure(zip: ByteArray): Throwable? = runCatching {
        java.util.zip.ZipInputStream(zip.inputStream()).use { it.nextEntry; it.readBytes() }
    }.exceptionOrNull()

    private val partWritten = "The drive may be partly written. Erase it before using it."
    private val partWrittenUnplugged = "The drive was unplugged, so it may be partly written. Plug it in and erase it before using it."
    private val damaged = "Couldn't use the download. It arrived incomplete or damaged. Try again."

    /** A download that breaks once some of the image is on the drive: [why], what the drive may hold, and the erase. */
    private fun brokenAfterBytes(why: String) =
        UsbFlasher.Result.WriteError("$why $partWritten", offersErase = true, wordsIfUnplugged = "$why $partWrittenUnplugged")

    private suspend fun download(served: ByteArray, zip: ByteArray): UsbFlasher.Result {
        val (result, connector) = flash(drive(), BytesSource(served, isZip = true), expectedSha1 = sha1Hex(zip))
        assertEquals(1, connector.releases)
        return result
    }

    @Test
    fun aDownloadWhoseZipEndsEarlyBlamesTheDownloadAndSaysWhatTheDriveMayHold() = runTest {
        val zip = zipOf("image.bin" to image)
        val cut = zip.copyOf(zip.size / 2)
        assertTrue("the zip ends early", unzipFailure(cut) is java.io.EOFException)
        assertEquals(brokenAfterBytes(damaged), download(cut, zip))
    }

    @Test
    fun aDownloadWhoseZipIsDamagedBlamesTheDownloadAndSaysWhatTheDriveMayHold() = runTest {
        val zip = zipOf("image.bin" to image)
        val broken = zip.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertTrue("the zip is damaged", unzipFailure(broken) is java.util.zip.ZipException)
        assertEquals(brokenAfterBytes(damaged), download(broken, zip))
    }

    @Test
    fun aDownloadDamagedBeforeAnyOfTheImageReachedTheDriveSaysNothingAboutTheDrive() = runTest {
        val zip = zipOf("image.bin" to image)
        val drive = drive()
        // Cut inside the first 64 KB, which are sent to the drive only once they are all there.
        val (result, _) = flash(drive, BytesSource(zip.copyOf(1_000), isZip = true), expectedSha1 = sha1Hex(zip))
        assertEquals(UsbFlasher.Result.WriteError(damaged), result)
        assertFalse("nothing was sent", drive.isWritten(0))
    }

    @Test
    fun aRetryThatCantReachTheServerStillSaysWhatTheFirstTryLeftOnTheDrive() = runTest {
        val zip = zipOf("image.bin" to image)
        var tries = 0
        val source = ImageSourceOpener { url, onStep -> if (tries++ == 0) BytesSource(zip, isZip = true).open(url, onStep) else SourceResult.Failed("Couldn't connect.") }
        val flasher = UsbFlasher(context, FakeDriveConnector(drive().apply { corruptReadAtLba = 5 }), source)
        val download = ImageToWrite.Download("https://example.test/r.zip", ExpectedDigest.sha1(sha1Hex(zip)), image.size.toLong())
        assertTrue(flasher.flashImageToUsb(WriteGrant(device), download, {}, {}) is UsbFlasher.Result.VerificationError)
        flasher.reset()
        assertEquals(brokenAfterBytes("Couldn't connect."), flasher.flashImageToUsb(WriteGrant(device), download, {}, {}))
    }

    @Test
    fun aDownloadThatIsLostMidWriteSaysWhatTheDriveMayHold() = runTest {
        // The connection drops for good after the first sectors: the same drive, whatever broke the download.
        val lost = { serveFirst: Int ->
            ImageSourceOpener { _, _ ->
                SourceResult.Ok(OpenedSource(object : java.io.InputStream() {
                    private var pos = 0
                    override fun read(): Int = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (pos >= serveFirst) throw DownloadLostException("offline")
                        val n = minOf(len, serveFirst - pos)
                        System.arraycopy(image, pos, b, off, n)
                        pos += n
                        return n
                    }
                }, image.size.toLong(), isZip = false))
            }
        }
        val why = context.getString(R.string.error_download_lost)
        assertEquals(brokenAfterBytes(why), flash(drive(), lost(100_000), expectedSha1 = sha1Hex(image)).first)
        assertEquals("nothing had been sent", UsbFlasher.Result.WriteError(why), flash(drive(), lost(1_000), expectedSha1 = sha1Hex(image)).first)
    }

    @Test
    fun aPickedFileThatFailsBeforeAnythingWasSentSaysNothingWasWritten() = runTest {
        val zip = zipOf("image.bin" to image)
        val drive = drive()
        val (result, _) = flash(drive, BytesSource(zip.copyOf(1_000), isZip = true))
        assertEquals(UsbFlasher.Result.WriteError("Couldn't read the image file. Nothing was written to the drive. Choose the file again."), result)
        assertFalse(drive.isWritten(0))
    }

    @Test
    fun aPickedZipThatEndsEarlyBlamesTheFileAndOffersTheErase() = runTest {
        val zip = zipOf("image.bin" to image)
        val (result, _) = flash(drive(), BytesSource(zip.copyOf(zip.size / 2), isZip = true))
        assertEquals(
            UsbFlasher.Result.WriteError(
                context.getString(R.string.error_file_read), offersErase = true, wordsIfUnplugged = context.getString(R.string.error_file_read_unplugged)
            ),
            result
        )
    }

    @Test
    fun aCorruptReadBackIsAVerificationError() = runTest {
        val drive = drive().apply { corruptReadAtLba = 300 }
        val (result, _) = flash(drive, BytesSource(image, isZip = false))
        assertEquals(
            UsbFlasher.Result.VerificationError(context.getString(R.string.error_verification_failed), fromTransfers = true),
            result
        )
    }

    @Test
    fun shortTransfersFromTheDriveStillVerify() = runTest {
        val drive = drive().apply { maxInChunk = 7 }
        val (result, _) = flash(drive, BytesSource(image, isZip = false))
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), result)
    }

    @Test
    fun cancelingBeforeTheWriteLeavesTheDriveUntouched() = runTest {
        val drive = drive()
        val writing = context.getString(R.string.step_writing_usb)
        val source = BytesSource(image, isZip = false)
        val (result, connector) = flash(drive, source) { flasher, step -> if (step == writing) flasher.cancel() }

        assertEquals(UsbFlasher.Result.Canceled, result)
        assertFalse(drive.isWritten(0))
        assertEquals(1, connector.releases)
        assertTrue("the download stream is closed", source.stream!!.closed)
    }

    @Test
    fun skippingVerificationIsASuccessNotAFailure() = runTest {
        val verifying = context.getString(R.string.step_verifying)
        val (result, _) = flash(drive(), BytesSource(image, isZip = false)) { flasher, step ->
            if (step == verifying) flasher.skipVerification()
        }
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.SKIPPED), result)
    }

    @Test
    fun aPickedFileThatIsNotADiskImageIsNeverWritten() = runTest {
        val notAnImage = ("<?xml version=\"1.0\"?><manifest/>" + " ".repeat(300_000)).toByteArray()
        for (source in listOf(BytesSource(notAnImage, isZip = false), BytesSource(zipOf("image.bin" to notAnImage), isZip = true))) {
            val drive = drive()
            val (result, _) = flash(drive, source)
            assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_not_recovery_image)), result)
            assertTrue("nothing was written", drive.commands.none { it.first == FakeMassStorage.OP_WRITE10 })
        }
    }

    /** A picked file whose bytes are [source] is refused as not an image, with no write and no flush sent to the drive. */
    private suspend fun refusedWithNothingSentToTheDrive(source: ImageSourceOpener) {
        val drive = drive()
        val (result, connector) = flash(drive, source)
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_not_recovery_image)), result)
        assertTrue("nothing was written", drive.commands.none { it.first == FakeMassStorage.OP_WRITE10 || it.first == FakeMassStorage.OP_WRITE16 })
        assertTrue("nothing was flushed", drive.commands.none { it.first == FakeMassStorage.OP_SYNCHRONIZE_CACHE10 })
        assertEquals(1, connector.releases)
    }

    // A file that passed the check when it was picked can still give nothing at write time: a
    // provider whose next open ends at once without an error, or a file replaced since.
    @Test
    fun aPickedFileThatGivesNoBytesIsRefusedAndNothingReachesTheDrive() = runTest {
        refusedWithNothingSentToTheDrive(BytesSource(ByteArray(0), isZip = false))
    }

    @Test
    fun aPickedZipWhoseImageIsEmptyIsRefusedAndNothingReachesTheDrive() = runTest {
        refusedWithNothingSentToTheDrive(BytesSource(zipOf("image.bin" to ByteArray(0)), isZip = true))
    }

    /** A picked file whose provider says it holds [declared] bytes and then gives only [bytes]. */
    private fun sizedFile(declared: Long, bytes: ByteArray) =
        ImageSourceOpener { _, _ -> SourceResult.Ok(OpenedSource(bytes.inputStream(), declared, isZip = false)) }

    // A provider can say how long the file is and still give nothing. Nothing was sent to the
    // drive then either, so it gets the same refusal and no erase of a drive nothing touched.
    @Test
    fun aPickedFileThatDeclaresASizeAndGivesNoBytesIsRefusedAndNothingReachesTheDrive() = runTest {
        refusedWithNothingSentToTheDrive(sizedFile(declared = image.size.toLong(), bytes = ByteArray(0)))
    }

    @Test
    fun aPickedFileThatGivesSomeBytesAndEndsBeforeItsDeclaredSizeOffersTheErase() = runTest {
        val drive = drive()
        val (result, _) = flash(drive, sizedFile(declared = image.size.toLong(), bytes = image.copyOf(2 * 65536)))
        assertEquals(
            UsbFlasher.Result.WriteError(
                context.getString(R.string.error_file_short), offersErase = true, wordsIfUnplugged = context.getString(R.string.error_file_short_unplugged)
            ),
            result
        )
        assertTrue("the drive holds what came before the file ended", drive.isWritten(0))
    }

    @Test
    fun aStopBeforeAPickedFilesFirstByteIsAStopNotARefusal() = runTest {
        val drive = drive()
        lateinit var flasher: UsbFlasher
        // The stop closes the file before it gave anything: no bytes, but the person asked for that.
        val stopped = ImageSourceOpener { _, _ ->
            SourceResult.Ok(OpenedSource(object : java.io.InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int { flasher.cancel(); return -1 }
            }, -1, isZip = false))
        }
        flasher = UsbFlasher(context, FakeDriveConnector(drive), stopped)
        val result = flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
        assertEquals(UsbFlasher.Result.Canceled, result)
        assertFalse(drive.isWritten(0))
    }

    @Test
    fun aStopThatEndsTheDownloadWritesNoTrailingSector() = runTest {
        val drive = drive()
        lateinit var flasher: UsbFlasher
        // 700 bytes, less than a sector: the stream ends as the stop closes it.
        val ending = ImageSourceOpener { _, _ ->
            SourceResult.Ok(OpenedSource(object : java.io.InputStream() {
                var served = false
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (served) { flasher.cancel(); return -1 }
                    served = true
                    image.copyInto(b, off, 0, 700)
                    return 700
                }
            }, -1, isZip = false))
        }
        flasher = UsbFlasher(context, FakeDriveConnector(drive), ending)
        val result = flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
        assertEquals(UsbFlasher.Result.Canceled, result)
        assertFalse(drive.isWritten(0))
    }

    @Test
    fun aStopThatArrivesDuringTheCheckNeverUndoesTheWrite() = runTest {
        val verifying = context.getString(R.string.step_verifying)
        val drive = drive()
        val (result, _) = flash(drive, BytesSource(image, isZip = false)) { flasher, step ->
            if (step == verifying) flasher.cancel()
        }
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.SKIPPED), result)
        assertArrayEquals(image.copyOf(512), drive.read(0, 512))
    }

    @Test
    fun aWriteStartedWithNoNetworkSaysSoAndBlamesNoDrive() {
        // No route to the server at all, as with Wi-Fi off: the first request never gets an answer.
        for (offline in listOf(java.net.UnknownHostException("dl.google.com"), java.net.ConnectException("network unreachable"), java.net.SocketTimeoutException("connect timed out"))) {
            val drive = drive()
            val source = HttpAndContentSourceOpener(context, open = { throw offline })
            val result = kotlinx.coroutines.runBlocking {
                UsbFlasher(context, FakeDriveConnector(drive), source).flashImageToUsb(
                    WriteGrant(device), ImageToWrite.Download("https://dl.google.com/r.zip", ExpectedDigest.sha1("0".repeat(40)), null), onStep = {}, onProgress = {}
                )
            }
            assertEquals("$offline", UsbFlasher.Result.WriteError(context.getString(R.string.error_no_connection)), result)
            assertFalse(drive.isWritten(0))
        }
    }

    @Test
    fun aStopThatBreaksABlockedReadIsAStopNotAnError() {
        // The read waits on the network until the stop interrupts it (as disconnect does), and then fails.
        // Closing it from any thread but the reader's throws, as Android's own connection does.
        val interrupted = java.util.concurrent.CountDownLatch(1)
        val died = mutableListOf<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> synchronized(died) { died += e } }
        val blocking = object : java.io.InputStream() {
            var served = false
            @Volatile var reader: Thread? = null
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reader = Thread.currentThread()
                if (!served) { served = true; image.copyInto(b, off, 0, 65_536); return 65_536 }
                interrupted.await(10, java.util.concurrent.TimeUnit.SECONDS)
                throw java.io.IOException("socket closed")
            }
            override fun close() {
                if (reader != null && reader != Thread.currentThread()) throw IllegalStateException("Unbalanced enter/exit")
            }
        }
        try {
            lateinit var flasher: UsbFlasher
            flasher = UsbFlasher(context, FakeDriveConnector(drive()), ImageSourceOpener { _, _ ->
                SourceResult.Ok(OpenedSource(blocking, -1, isZip = false, interruptible = Interruptible { interrupted.countDown() }))
            })
            java.util.Timer().schedule(object : java.util.TimerTask() { override fun run() = flasher.cancel() }, 300)
            val started = System.currentTimeMillis()
            val result = kotlinx.coroutines.runBlocking { flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {}) }
            assertEquals(UsbFlasher.Result.Canceled, result)
            assertTrue("the stop ended the read at once", System.currentTimeMillis() - started < 5_000)
            Thread.sleep(200)
            assertEquals(emptyList<Throwable>(), synchronized(died) { died.toList() })
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun aStopThatFailsToSignalStillEndsTheFlashAndKillsNothing() {
        // Whatever the stop's own thread meets, it never takes the app down.
        val died = mutableListOf<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> synchronized(died) { died += e } }
        try {
            // A slow source, so the stop lands mid-write.
            val slow = object : java.io.ByteArrayInputStream(image) {
                override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(20); return super.read(b, off, minOf(len, 8_192)) }
            }
            lateinit var flasher: UsbFlasher
            flasher = UsbFlasher(context, FakeDriveConnector(drive()), ImageSourceOpener { _, _ ->
                SourceResult.Ok(OpenedSource(slow, image.size.toLong(), isZip = false, interruptible = Interruptible { throw IllegalStateException("Unbalanced enter/exit") }))
            })
            java.util.Timer().schedule(object : java.util.TimerTask() { override fun run() = flasher.cancel() }, 200)
            val result = kotlinx.coroutines.runBlocking {
                flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
            }
            assertEquals(UsbFlasher.Result.Canceled, result)
            Thread.sleep(300)
            assertEquals(emptyList<Throwable>(), synchronized(died) { died.toList() })
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun aDriveThatCannotBeClaimedReportsWhy() = runTest {
        val flasher = UsbFlasher(context, { Claim.Failed("no permission") }, BytesSource(image, isZip = false))
        val result = flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
        assertEquals(UsbFlasher.Result.WriteError("no permission"), result)
    }

    @Test
    fun aSourceThatCannotBeOpenedReportsWhy() = runTest {
        val flasher = UsbFlasher(context, FakeDriveConnector(drive()), { _, _ -> SourceResult.Failed("HTTP 404") })
        val result = flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
        assertEquals(UsbFlasher.Result.WriteError("HTTP 404"), result)
    }

    @Test
    fun aDeadCableIsAnErrorNotACrash() = runTest {
        val drive = drive().apply { transportDead = true }
        val (result, connector) = flash(drive, BytesSource(image, isZip = false))
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_hardware_write), fromTransfers = true), result)
        assertEquals(1, connector.releases)
    }
}

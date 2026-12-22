package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow

/** The flash state machine end to end, against a simulated drive. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FlashViewModelTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val screens = FlashViewModels(app)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }
    private val image = diskImage(200_000)
    private val zip = zipOf("image.bin" to image)

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() {
        // One test runs its main thread by hand; the rest of its write lands by itself.
        Dispatchers.setMain(UnconfinedTestDispatcher())
        screens.leaveAll()
        Dispatchers.resetMain()
    }

    private fun request(digest: ExpectedDigest? = ExpectedDigest.sha1(sha1Hex(zip))) =
        FlashRequest(
            WriteGrant(device),
            if (digest != null) ImageToWrite.Download("https://example.test/r.zip", digest, image.size.toLong()) else ImageToWrite.LocalFile("content://test/r.bin"),
            DeviceFamily.CHROMEBOOK,
            "Acer 514"
        )

    private fun vm(drive: FakeMassStorage = FakeMassStorage(4096), source: ImageSourceOpener = BytesSource(zip, isZip = true), request: FlashRequest = request()) =
        screens.make(request, UsbFlasher(app, FakeDriveConnector(drive), source))

    private fun FlashViewModel.finished(): FlashUiState = runBlocking {
        withTimeout(10_000) { uiState.first { it.isFinished } }
    }

    @Test
    fun aGoodFlashEndsVerifiedAgainstTheCatalog() {
        val vm = vm().apply { start() }
        val state = vm.finished()

        assertFalse(state.hasError)
        assertEquals(UsbFlasher.Verification.AUTHENTIC, state.verification)
        assertEquals(app.getString(R.string.flash_success_verified), state.stepText)
        assertEquals(1f, state.progress)
    }

    @Test
    fun startingTwiceDoesNotStartTwice() {
        val drive = FakeMassStorage(4096)
        val vm = vm(drive).apply { start(); start() }
        vm.finished()
        assertEquals(1, drive.commands.count { it.first == FakeMassStorage.OP_READ_CAPACITY10 })
    }

    @Test
    fun aLocalImageIsWriteVerified() {
        val vm = vm(source = BytesSource(image, isZip = false), request = request(digest = null)).apply { start() }
        assertEquals(UsbFlasher.Verification.WRITE_VERIFIED, vm.finished().verification)
    }

    @Test
    fun aBadReadBackOffersARetryThatCanSucceed() {
        val drive = FakeMassStorage(4096).apply { corruptReadAtLba = 5 }
        val vm = vm(drive).apply { start() }
        val failed = vm.finished()
        assertTrue(failed.hasError)
        assertTrue(failed.canRetry)

        drive.corruptReadAtLba = null
        vm.retryFlash()
        val retried = vm.finished()
        assertFalse(retried.hasError)
        assertEquals(UsbFlasher.Verification.AUTHENTIC, retried.verification)
    }

    @Test
    fun retryingTwiceStartsOneWrite() {
        val drive = FakeMassStorage(4096).apply { corruptReadAtLba = 5 }
        val connector = FakeDriveConnector(drive)
        val vm = screens.make(request(), UsbFlasher(app, connector, BytesSource(zip, isZip = true))).apply { start() }
        vm.finished()
        drive.corruptReadAtLba = null
        // Two taps on Try again before the screen changes.
        vm.retryFlash()
        vm.retryFlash()
        vm.finished()
        assertEquals("the first write and one retry", 2, connector.connects)
    }

    @Test
    fun aWriteFailureDoesNotOfferARetry() {
        val vm = vm(FakeMassStorage(4096).apply { failWriteAtLba = 0 }).apply { start() }
        val state = vm.finished()
        assertTrue(state.hasError)
        assertFalse(state.canRetry)
        assertEquals(app.getString(R.string.error_hardware_write), state.stepText)
    }

    @Test
    fun anUnexpectedFailureShowsThePlainSentenceNotTheException() {
        val throwing = ImageSourceOpener { _, _ -> throw IllegalStateException("SECRET-MARKER-7f3a") }
        val state = vm(source = throwing).apply { start() }.finished()
        assertTrue(state.hasError)
        assertFalse(state.stepText, "SECRET-MARKER-7f3a" in state.stepText)
        assertFalse(state.stepText, state.stepText.startsWith("Error"))
    }

    @Test
    fun stoppingMidFlashResetsTheDrive() {
        val gate = CountDownLatch(1)
        val drive = FakeMassStorage(65_536)
        val slow = ImageSourceOpener { _, _ ->
            SourceResult.Ok(OpenedSource(GatedStream(diskImage(2_000_000), gate), 2_000_000, isZip = false))
        }
        val vm = vm(drive, slow, request(digest = null)).apply { start() }
        runBlocking { withTimeout(5_000) { vm.uiState.first { it.stepText == app.getString(R.string.step_writing_usb) } } }

        vm.cancelFlashAndReset()
        gate.countDown()
        val state = vm.finished()

        assertFalse(state.hasError)
        assertEquals(app.getString(R.string.flash_reset_success), state.stepText)
        assertTrue("the head of the drive was zeroed", drive.read(0, 512).all { it == 0.toByte() })
    }

    @Test
    fun stoppingDuringTheCheckKeepsTheFinishedWrite() {
        val drive = FakeMassStorage(65_536)
        val image = diskImage(400_000)
        lateinit var vm: FlashViewModel
        // The check crawls, so the stop arrives while it runs.
        val slowReads = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && buffer[15].toInt() == FakeMassStorage.OP_READ10) Thread.sleep(20)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        }
        val flasher = UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slowReads)) {} }, BytesSource(image, false))
        vm = screens.make(request(digest = null), flasher).apply { start() }
        runBlocking { withTimeout(10_000) { vm.uiState.first { it.isVerifying } } }

        vm.cancelFlashAndReset()
        val state = vm.finished()

        assertFalse(state.hasError)
        assertTrue("the write was kept, not erased", state.verification != null)
        assertTrue(drive.read(0, 512).contentEquals(image.copyOf(512)))
    }

    @Test
    fun aStopAskedForDuringTheCheckDoesNothing() {
        val drive = FakeMassStorage(65_536)
        val image = diskImage(400_000)
        val slowReads = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && buffer[15].toInt() == FakeMassStorage.OP_READ10) Thread.sleep(20)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        }
        val flasher = UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slowReads)) {} }, BytesSource(image, false))
        val vm = screens.make(request(digest = null), flasher).apply { start() }
        runBlocking { withTimeout(10_000) { vm.uiState.first { it.isVerifying } } }

        vm.cancelFlashAndReset()

        // The view model refuses it, not only the engine: the screen never says "Erasing the drive".
        assertFalse(vm.uiState.value.isErasing)
        assertEquals(app.getString(R.string.step_verifying), vm.uiState.value.stepText)
        vm.finished()
    }

    @Test
    fun anErrorThatArrivesWithAStopStillEndsInTheErase() {
        // The main thread runs only when the test lets it, so the write's error waits while the stop lands.
        val main = kotlinx.coroutines.test.StandardTestDispatcher()
        Dispatchers.setMain(main)
        val drive = FakeMassStorage(65_536).apply { failWriteAtLba = 0 }
        val connector = FakeDriveConnector(drive)
        // The write waits for the test before its first read, so it can't fail and report while the
        // main thread is still running the start.
        val go = java.util.concurrent.CountDownLatch(1)
        val held = com.merrimentlabs.bookmend.usb.ImageSourceOpener { _, _ ->
            com.merrimentlabs.bookmend.usb.SourceResult.Ok(com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.ByteArrayInputStream(image) {
                override fun read(b: ByteArray, off: Int, len: Int): Int { go.await(10, java.util.concurrent.TimeUnit.SECONDS); return super.read(b, off, len) }
            }, image.size.toLong(), isZip = false))
        }
        val vm = screens.make(request(digest = null), UsbFlasher(app, connector, held))
        vm.start()
        main.scheduler.runCurrent()
        go.countDown()
        // The write has failed and let go of the drive; its error hasn't reached the view model yet.
        val deadline = System.currentTimeMillis() + 15_000
        while (connector.releases == 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(1, connector.releases)
        // The fault was the write's; the erase can get through.
        drive.failWriteAtLba = null

        vm.cancelFlashAndReset()
        // The erase runs on its own thread; let the main thread run until it reports, however slow the machine.
        val finishBy = System.currentTimeMillis() + 15_000
        while (!vm.uiState.value.isFinished && System.currentTimeMillis() < finishBy) {
            main.scheduler.advanceUntilIdle()
            Thread.sleep(10)
        }

        val state = vm.uiState.value
        assertEquals(app.getString(R.string.flash_reset_success), state.stepText)
        assertFalse(state.hasError)
        assertTrue("the head of the drive was zeroed", drive.read(0, 512).all { it == 0.toByte() })
    }

    /** A drive whose read-back crawls, so the check is still running when the test acts. */
    private fun slowCheckFlasher(drive: FakeMassStorage, source: ImageSourceOpener) = UsbFlasher(app, {
        com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && buffer[15].toInt() == FakeMassStorage.OP_READ10) Thread.sleep(20)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        })) {}
    }, source)

    @Test
    fun skippingTheCheckOnACatalogImageStillSaysItMatchesGoogle() {
        val big = diskImage(400_000)
        val bigZip = zipOf("image.bin" to big)
        val request = FlashRequest(WriteGrant(device), ImageToWrite.Download("https://example.test/r.zip", ExpectedDigest.sha1(sha1Hex(bigZip)), big.size.toLong()), DeviceFamily.CHROMEBOOK, "Acer 514")
        val vm = screens.make(request, slowCheckFlasher(FakeMassStorage(65_536), BytesSource(bigZip, isZip = true))).apply { start() }
        runBlocking { withTimeout(10_000) { vm.uiState.first { it.isVerifying } } }
        vm.skipVerification()
        val state = vm.finished()
        // The download's checksum was compared before the read-back began; only the read-back was skipped.
        assertEquals(app.getString(R.string.flash_success_checksum_only), state.stepText)
        assertEquals(UsbFlasher.Verification.CHECKSUM_ONLY, state.verification)
    }

    @Test
    fun aSkippedCheckClaimsOnlyWhatWasProven() {
        // The download was proven against Google's checksum; the drive's contents were not read back.
        // The headline says the check was skipped; the chip below says what matched, once.
        val words = app.getString(R.string.flash_success_checksum_only)
        assertTrue(words, "The check was skipped" in words)
        assertFalse(words, "checksum" in words)
        assertFalse(words, "matches" in words)
        assertEquals("Download matches Google's checksum", app.getString(R.string.flash_download_verified_chip))
    }

    @Test
    fun aStopThatLandsAsTheCheckBeginsNeverSaysTheCheckWasSkipped() {
        // The person confirms Stop at the last moment the screen offers it: the download has just
        // ended, every byte is on the drive, and the read-back is about to begin.
        val big = diskImage(400_000)
        val bigZip = zipOf("image.bin" to big)
        lateinit var vm: FlashViewModel
        var saidOnStop = ""
        val endsWithAStop = ImageSourceOpener { _, _ ->
            SourceResult.Ok(OpenedSource(object : java.io.ByteArrayInputStream(bigZip) {
                var stopped = false
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n == -1 && !stopped) {
                        stopped = true
                        assertTrue("Stop is still offered", vm.uiState.value.canStop)
                        vm.cancelFlashAndReset()
                        saidOnStop = vm.uiState.value.stepText
                    }
                    return n
                }
            }, bigZip.size.toLong(), isZip = true))
        }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.Download("https://example.test/r.zip", ExpectedDigest.sha1(sha1Hex(bigZip)), big.size.toLong()), DeviceFamily.CHROMEBOOK, "Acer 514")
        val drive = FakeMassStorage(65_536)
        vm = screens.make(request, UsbFlasher(app, FakeDriveConnector(drive), endsWithAStop)).apply { start() }
        val state = vm.finished()

        // Until the write's result is in, nobody knows whether the drive will be erased.
        assertFalse(saidOnStop, saidOnStop == app.getString(R.string.flash_step_erasing))

        // The write had finished, so nothing was erased, and the words say so; never "the check was skipped".
        assertFalse(state.stepText, "skipped" in state.stepText)
        assertEquals(app.getString(R.string.flash_stopped_after_write), state.stepText)
        assertTrue(drive.read(0, 512).contentEquals(big.copyOf(512)))
    }

    @Test
    fun aPickedFileSaysEachThingOnce() {
        val state = vm(source = BytesSource(image, isZip = false), request = request(digest = null)).apply { start() }.finished()
        assertEquals(UsbFlasher.Verification.WRITE_VERIFIED, state.verification)
        // The chip says every byte matches the file, so the title doesn't say it again.
        assertFalse(state.stepText, app.getString(R.string.flash_checked_chip).lowercase() in state.stepText.lowercase())
    }

    /** A drive at the grant's path that is drive [first] for the first open and [later] after it. */
    private class SwappingConnector(private val first: FakeMassStorage, private val later: FakeMassStorage) : com.merrimentlabs.bookmend.usb.DriveConnector {
        var opens = 0
        override fun connect(device: UsbDevice): com.merrimentlabs.bookmend.usb.Claim =
            com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(if (opens++ == 0) first else later)) {}
    }

    @Test
    fun tryAgainNeverWritesADriveThatWasNotTheOneHeld() {
        // The held drive fails its check and is pulled; another drive turns up at the same path and
        // Android lets Bookmend open it. No Bookmend screen ever named that drive.
        val held = FakeMassStorage(4096).apply { corruptReadAtLba = 5 }
        val other = FakeMassStorage(4096)
        val vm = screens.make(request(), UsbFlasher(app, SwappingConnector(held, other), BytesSource(zip, isZip = true))).apply { start() }
        vm.finished()
        com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName)

        vm.retryFlash()
        Thread.sleep(500)

        assertEquals("the other drive is untouched", 0L, other.sectorsWritten)
        assertFalse(vm.uiState.value.verification == UsbFlasher.Verification.AUTHENTIC)
    }

    @Test
    fun unpluggingAfterAFailedCheckWithdrawsTryAgain() {
        val vm = vm(FakeMassStorage(4096).apply { corruptReadAtLba = 5 }).apply { start() }
        assertTrue(vm.finished().canRetry)

        com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName)

        val state = vm.uiState.value
        assertFalse(state.canRetry)
        assertTrue(state.needsNewDrive)
        assertEquals(app.getString(R.string.error_drive_unplugged), state.stepText)
    }

    @Test
    fun aDrivePulledDuringTheCheckSaysSoAndOffersNoTryAgain() {
        // Every transfer fails from the check's first read, as when the drive is pulled out.
        val drive = FakeMassStorage(4096)
        val pulled = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            var gone = false
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && buffer[15].toInt() == FakeMassStorage.OP_READ10 && !gone) {
                    gone = true
                    com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName)
                }
                return if (gone) -1 else drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = if (gone) -1 else drive.bulkIn(buffer, length, timeoutMs)
        }
        val flasher = UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(pulled)) {} }, BytesSource(zip, isZip = true))
        val state = screens.make(request(), flasher).apply { start() }.finished()

        assertEquals(app.getString(R.string.error_drive_unplugged), state.stepText)
        assertFalse("Try again isn't offered for a drive that was pulled", state.canRetry)
    }

    @Test
    fun aCancelBeforeTheWriteStartsIsNotLost() {
        val drive = FakeMassStorage(4096)
        val flasher = UsbFlasher(app, FakeDriveConnector(drive), BytesSource(image, false))
        flasher.cancel()
        val result = runBlocking { flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {}) }
        assertEquals(UsbFlasher.Result.Canceled, result)
        assertFalse(drive.isWritten(0))

        flasher.reset()
        val again = runBlocking { flasher.flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {}) }
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), again)
    }

    @Test
    fun aFinishWhileAwayPostsANotification() {
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val vm = vm(FakeMassStorage(4096).apply { failWriteAtLba = 0 })
        vm.onBackgroundedChanged(true)
        vm.start()
        vm.finished()
        assertTrue(shadowOf(manager).allNotifications.isNotEmpty())
        vm.onBackgroundedChanged(false)
    }

    @Test
    fun aReadyDriveNotificationSaysWhatItsTitleDoesnt() {
        // Titled "Recovery drive ready"; the body adds the check that passed instead of repeating the title.
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val vm = vm(FakeMassStorage(4096))
        vm.onBackgroundedChanged(true)
        vm.start()
        val state = vm.finished()
        assertEquals(UsbFlasher.Verification.AUTHENTIC, state.verification)
        val posted = shadowOf(manager).allNotifications.last()
        assertEquals(app.getString(R.string.notif_success_title), posted.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString())
        val body = posted.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString()
        assertFalse(body, body.contains(app.getString(R.string.flash_success_verified)))
        assertTrue(body, body.startsWith(app.getString(R.string.flash_verified_chip)))
        vm.onBackgroundedChanged(false)
    }

    @Test
    @org.robolectric.annotation.Config(sdk = [34])
    fun progressNotificationsWorkBelowLiveUpdates() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val vm = vm(source = BytesSource(diskImage(3_000_000), isZip = false), request = request(digest = null), drive = FakeMassStorage(65_536))
        vm.onBackgroundedChanged(true)
        vm.start()
        assertFalse(vm.finished().hasError)
    }

    /** Serves bytes, but holds the second read until [gate] opens, so a test can act mid-flash. */
    private class GatedStream(private val bytes: ByteArray, private val gate: CountDownLatch) : InputStream() {
        private var pos = 0
        private var reads = 0
        override fun read(): Int = if (pos < bytes.size) bytes[pos++].toInt() and 0xff else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (reads++ == 1) gate.await()
            if (pos >= bytes.size) return -1
            val n = minOf(len, bytes.size - pos, 64 * 1024)
            System.arraycopy(bytes, pos, b, off, n)
            pos += n
            return n
        }
    }
}

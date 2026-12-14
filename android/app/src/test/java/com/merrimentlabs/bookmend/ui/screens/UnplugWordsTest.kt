package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.DeviceNow
import com.merrimentlabs.bookmend.usb.DriveConnector
import com.merrimentlabs.bookmend.usb.DriveIdentity
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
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

/**
 * What the write and erase screens, and the notification, say around an unplug: each sentence is
 * true in the state it is shown in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UnplugWordsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = app.getString(id)
    private var nextPath = 1

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private fun device(path: String): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", path)
    }

    private val image = diskImage(200_000)
    private val zip = zipOf("image.bin" to image)

    private fun catalog(bytes: Long = image.size.toLong(), digest: String = sha1Hex(zip)) =
        ImageToWrite.Download("https://example.test/r.zip", ExpectedDigest.sha1(digest), bytes)

    private fun vm(drive: FakeMassStorage, image: ImageToWrite = catalog(), path: String = "/dev/bus/usb/007/${nextPath++}", served: ByteArray = zip): Pair<FlashViewModel, String> {
        val grant = WriteGrant(device(path))
        return FlashViewModel(app, FlashRequest(grant, image, DeviceFamily.CHROMEBOOK, null), UsbFlasher(app, FakeDriveConnector(drive), BytesSource(served, isZip = true))) to path
    }

    private fun FlashViewModel.finished(): FlashUiState = runBlocking { withTimeout(10_000) { uiState.first { it.isFinished } } }

    @Test
    fun anUnplugAfterADriveTooSmallKeepsTheFailuresWords() {
        // The reviewer's probe P1: a catalog image on a 100-sector drive.
        val (vm, path) = vm(FakeMassStorage(100), catalog(bytes = 19_069_493_760))
        vm.start()
        assertEquals(s(R.string.error_drive_too_small), vm.finished().stepText)

        UsbDetachLog.detached(path)

        val state = vm.uiState.value
        assertEquals("the failure's own words stay", s(R.string.error_drive_too_small), state.stepText)
        assertFalse(state.canRetry)
        assertTrue("the way on is the drive step", state.needsNewDrive)
    }

    @Test
    fun anUnplugAfterAChecksumFailureKeepsItsWordsButNotTheTryAgain() {
        val (vm, path) = vm(FakeMassStorage(4096), catalog(digest = "00ff"))
        vm.start()
        assertTrue(vm.finished().canRetry)

        UsbDetachLog.detached(path)

        val state = vm.uiState.value
        assertFalse(state.canRetry)
        assertTrue(state.stepText, state.stepText.startsWith("The download didn't match Google's published checksum"))
        assertFalse("no Try again once it is withdrawn: ${state.stepText}", state.stepText.contains("Try again"))
    }

    @Test
    fun anUnplugAfterAFailedReadBackSaysTheDriveMayBePartlyWritten() {
        val (vm, path) = vm(FakeMassStorage(4096).apply { corruptReadAtLba = 5 })
        vm.start()
        vm.finished()
        UsbDetachLog.detached(path)
        assertEquals(s(R.string.error_drive_unplugged), vm.uiState.value.stepText)
    }

    /** What unzipping [zip] to the end of its first entry throws, as the write meets it. */
    private fun unzipFailure(zip: ByteArray): Throwable? = runCatching {
        java.util.zip.ZipInputStream(zip.inputStream()).use { it.nextEntry; it.readBytes() }
    }.exceptionOrNull()

    /**
     * A catalog download (not a picked file) that breaks mid-write stops with the drive-failure
     * words, so an unplug afterwards says the drive may be partly written. Blaming the download
     * instead would drop that warning once the drive is unplugged, though the drive already holds
     * part of an image.
     */
    private fun aBrokenDownloadThenAnUnplugSaysPartlyWritten(served: ByteArray) {
        val (vm, path) = vm(FakeMassStorage(4096), served = served)
        vm.start()
        assertEquals(s(R.string.error_write_failed), vm.finished().stepText)
        UsbDetachLog.detached(path)
        assertEquals(s(R.string.error_drive_unplugged), vm.uiState.value.stepText)
    }

    @Test
    fun aDownloadThatEndsEarlyThenAnUnplugSaysTheDriveMayBePartlyWritten() {
        val cut = zip.copyOf(zip.size / 2)
        assertTrue("the zip ends early", unzipFailure(cut) is java.io.EOFException)
        aBrokenDownloadThenAnUnplugSaysPartlyWritten(cut)
    }

    @Test
    fun aDamagedDownloadThenAnUnplugSaysTheDriveMayBePartlyWritten() {
        val damaged = zip.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertTrue("the zip is damaged", unzipFailure(damaged) is java.util.zip.ZipException)
        aBrokenDownloadThenAnUnplugSaysPartlyWritten(damaged)
    }

    @Test
    fun aFirstOpenRefusedAfterAnUnplugNeverSaysPartlyWritten() {
        val (vm, path) = vm(FakeMassStorage(4096))
        UsbDetachLog.detached(path)
        vm.start()
        val state = vm.finished()
        assertTrue(state.needsNewDrive)
        assertFalse(state.stepText, state.stepText.contains("partly written"))
        assertEquals(s(R.string.error_drive_unplugged_unwritten), state.stepText)
    }

    @Test
    fun eraseOnlyRefusedAfterAnUnplugNeverSaysPartlyWritten() {
        val path = "/dev/bus/usb/007/${nextPath++}"
        val grant = WriteGrant(device(path))
        UsbDetachLog.detached(path)
        val vm = EraseViewModel(app, grant, UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), BytesSource(ByteArray(0), false)))
        vm.start()
        val state = runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } }
        assertTrue(state.needsNewDrive)
        assertEquals(s(R.string.error_drive_unplugged_unwritten), state.stepText)
    }

    @Test
    fun aNoSerialDriveWhoseSizeCantBeReadIsNotCalledAnotherDrive() {
        // The held drive itself, with one failed size read at the open (probe P8).
        val path = "/dev/bus/usb/007/${nextPath++}"
        val held = device(path)
        val drive = FakeMassStorage(65_536).apply { capacityFails = true }
        val port = object : DriveConnector {
            override fun connect(device: UsbDevice): Claim = Claim.Ok(BotDevice(drive)) {}
            override fun deviceAt(path: String, held: UsbDevice) = DeviceNow(held, 0x0781, 0x5583, null)
        }
        val grant = WriteGrant(held, DriveIdentity(path, 0x0781, 0x5583, null, 65_536L * 512), UsbDetachLog.mark(path))
        val result = runBlocking { UsbFlasher(app, port, BytesSource(image, false)).flashImageToUsb(grant, ImageToWrite.LocalFile("x.bin"), {}, {}) }
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(s(R.string.error_drive_size_unread)), result)
    }

    private fun lastNotification(): Notification? =
        shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.lastOrNull()

    @Test
    fun whileStoppingTheNotificationSaysOnlyThatItIsStopping() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val reading = java.util.concurrent.CountDownLatch(1)
        val stall = com.merrimentlabs.bookmend.usb.ImageSourceOpener { _, _ ->
            com.merrimentlabs.bookmend.usb.SourceResult.Ok(com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int { reading.countDown(); while (!done.get()) Thread.sleep(10); throw java.io.IOException("over") }
            }, -1, isZip = false))
        }
        val grant = WriteGrant(device("/dev/bus/usb/007/${nextPath++}"))
        val vm = FlashViewModel(app, FlashRequest(grant, ImageToWrite.LocalFile("content://t/r.bin"), DeviceFamily.CHROMEBOOK, null), UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), stall))
        try {
            vm.start()
            assertTrue("the write is waiting on the download", reading.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // The stop is asked for; the write hasn't answered yet, so nobody knows whether the drive gets erased.
            vm.uiState.value.let { assertTrue(it.canStop) }
            vm.cancelFlashAndReset()
            vm.onBackgroundedChanged(true)
            val title = lastNotification()?.extras?.getCharSequence(Notification.EXTRA_TITLE).toString()
            assertEquals(s(R.string.notif_stopping_title), title)
        } finally {
            done.set(true)
        }
    }

    @Test
    fun aNotificationNeverKeepsTryAgainAfterTheScreenWithdrewIt() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val (vm, path) = vm(FakeMassStorage(4096).apply { corruptReadAtLba = 5 })
        vm.onBackgroundedChanged(true)
        vm.start()
        vm.finished()
        val before = lastNotification()?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(before, before.contains("Try again"))

        UsbDetachLog.detached(path)

        val after = lastNotification()?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertFalse(after, after.contains("Try again"))
        assertEquals(vm.uiState.value.stepText, after)
    }
}

package com.merrimentlabs.bookmend.ui.screens

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.hardware.usb.UsbDevice
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.FlashNotificationController
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.KeepAliveService
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.usb.bot.BulkTransport
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * The write screen is destroyed while its write or erase is still running, as when the app is
 * swiped away from Recents. The work is abandoned, so the foreground service and its progress
 * notification must end with it: once the drive is let go, and not before. A result that was
 * already posted stays. These run on the real main looper, as the app does, and the screen is
 * destroyed the way Android does it: by clearing the store that holds its view model.
 */
@RunWith(RobolectricTestRunner::class)
class LeftMidWriteTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }
    private val store = ViewModelStore()
    private var keepAliveStopped = false

    @Before fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    /** The write screen's view model for a picked file, held in [store] as a screen's is. */
    private fun screen(flasher: UsbFlasher): FlashViewModel {
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), null, null)
        val factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T = checkNotNull(modelClass.cast(FlashViewModel(app, request, flasher)))
        }
        return ViewModelProvider(store, factory)[FlashViewModel::class.java]
    }

    /** Runs what reached the main thread, until [condition] holds. */
    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    /** True once the app asked Android to stop the foreground service. */
    private fun keepAliveStopped(): Boolean {
        if (shadowOf(app).nextStoppedService?.component?.className == KeepAliveService::class.java.name) keepAliveStopped = true
        return keepAliveStopped
    }

    private fun progressNotification(): Notification? = shadowOf(manager).getNotification(FlashNotificationController.NOTIFICATION_ID)

    @Test
    fun leavingMidWriteEndsTheForegroundServiceAndItsNotification() {
        val file = HeldFile(diskImage(2_000_000))
        val connector = FakeDriveConnector(FakeMassStorage(65_536))
        val vm = screen(UsbFlasher(app, connector, file))
        vm.start()
        file.waitUntilHeld()
        // The person is in another app, so the progress notification is up.
        vm.onBackgroundedChanged(true)
        assertNotNull("the progress notification is showing", progressNotification())

        store.clear()
        file.letGo()

        waitUntil("the drive to be let go") { connector.releases == 1 }
        waitUntil("the foreground service to be stopped") { keepAliveStopped() }
        assertNull("no progress notification is left", progressNotification())
    }

    @Test
    fun leavingDuringTheEraseAfterAStopEndsThemWhenTheEraseIsOver() {
        val file = HeldFile(diskImage(2_000_000))
        val drive = FakeMassStorage(65_536)
        val eraseHeld = AtomicBoolean(false)
        val eraseMayRun = CountDownLatch(1)
        val releases = AtomicInteger()
        // Every transfer made once the erase is held waits: the erase is running, and going nowhere.
        val transport = object : BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (eraseHeld.get()) eraseMayRun.await(10, TimeUnit.SECONDS)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        }
        val vm = screen(UsbFlasher(app, { Claim.Ok(BotDevice(transport)) { releases.incrementAndGet() } }, file))
        vm.start()
        file.waitUntilHeld()
        vm.cancelFlashAndReset()
        eraseHeld.set(true)
        file.letGo()
        waitUntil("the erase to start") { vm.uiState.value.stepText == app.getString(R.string.flash_step_erasing) }

        store.clear()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("the erase still runs, so it keeps the foreground", keepAliveStopped())

        eraseMayRun.countDown()
        waitUntil("the erase to end and let the drive go") { releases.get() == 2 }
        waitUntil("the foreground service to be stopped") { keepAliveStopped() }
        assertNull("no progress notification is left", progressNotification())
        assertTrue("the erase ran to its end", drive.read(0, 512).all { it == 0.toByte() })
    }

    @Test
    fun leavingAfterAWriteThatFinishedWhileAwayKeepsItsResultNotification() {
        val vm = screen(UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), BytesSource(diskImage(200_000), isZip = false)))
        vm.onBackgroundedChanged(true)
        vm.start()
        waitUntil("the write to finish") { vm.uiState.value.isFinished }
        val result = checkNotNull(progressNotification()) { "the result was posted" }
        assertEquals(app.getString(R.string.notif_success_title_file), result.extras.getCharSequence(Notification.EXTRA_TITLE).toString())

        store.clear()
        shadowOf(Looper.getMainLooper()).idle()

        assertSame("the result is still there to read", result, progressNotification())
    }

    /** A picked file that gives its first bytes, then holds the next read until [letGo], so a test can act mid-write. */
    private class HeldFile(private val bytes: ByteArray) : ImageSourceOpener {
        private val held = CountDownLatch(1)
        private val mayGoOn = CountDownLatch(1)

        fun waitUntilHeld() = assertTrue("the write reached the file's second read", held.await(10, TimeUnit.SECONDS))
        fun letGo() = mayGoOn.countDown()

        override fun open(url: String, onStep: (String) -> Unit): SourceResult =
            SourceResult.Ok(OpenedSource(object : InputStream() {
                private var pos = 0
                private var reads = 0
                override fun read(): Int = if (pos < bytes.size) bytes[pos++].toInt() and 0xff else -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (reads++ == 1) {
                        held.countDown()
                        mayGoOn.await(10, TimeUnit.SECONDS)
                    }
                    if (pos >= bytes.size) return -1
                    val n = minOf(len, bytes.size - pos, 64 * 1024)
                    System.arraycopy(bytes, pos, b, off, n)
                    pos += n
                    return n
                }
            }, bytes.size.toLong(), isZip = false))
    }
}

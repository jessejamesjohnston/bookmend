package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.HttpAndContentSourceOpener
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import android.app.Application
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * Stop and erase has to work when the network is the thing that's broken:
 * offline, the download waits between reconnects for up to a minute, and on a
 * stalled connection a read can hang for its whole timeout. A stop never waits
 * on either. It erases promptly and says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StopWhileOfflineTest {

    // A regression in the hand-off between threads hangs rather than fails; this makes it fail.
    @get:org.junit.Rule val timeout: org.junit.rules.Timeout = org.junit.rules.Timeout(60, java.util.concurrent.TimeUnit.SECONDS)

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val screens = FlashViewModels(app)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = diskImage(600_000)
    private val release = CountDownLatch(1)

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun reset() {
        release.countDown()
        screens.leaveAll()
        Dispatchers.resetMain()
    }

    private fun request() = FlashRequest(WriteGrant(device), ImageToWrite.Download("https://dl.google.com/r.bin", ExpectedDigest.sha1(sha1Hex(image)), null), DeviceFamily.CHROMEBOOK, null)

    /** Writes until the download breaks, stops, and returns the finished state and the drive. */
    private fun stopMidDownload(open: (String) -> HttpURLConnection, waitFor: Int, settle: Long = 300, within: Long = 5_000, beforeStop: (FakeMassStorage) -> Unit = {}): Pair<FlashUiState, FakeMassStorage> =
        stopAndErase(request(), { drive -> UsbFlasher(app, FakeDriveConnector(drive), HttpAndContentSourceOpener(app, open, allowed = { true })) }, waitFor, settle, within, beforeStop).let { (state, drive, _) -> state to drive }

    /** Starts [request], waits for [waitFor], stops, and returns the finished state, the drive and the screen. */
    private fun stopAndErase(
        request: FlashRequest,
        flasherFor: (FakeMassStorage) -> UsbFlasher,
        waitFor: Int,
        settle: Long = 300,
        within: Long = 5_000,
        beforeStop: (FakeMassStorage) -> Unit = {},
    ): Triple<FlashUiState, FakeMassStorage, FlashViewModel> {
        val drive = FakeMassStorage(65_536)
        val flasher = flasherFor(drive)
        val vm = screens.make(request, flasher).apply { start() }
        runBlocking { withTimeout(10_000) { vm.uiState.first { it.stepText == app.getString(waitFor) } } }
        // Let the download settle into its wait.
        Thread.sleep(settle)

        beforeStop(drive)
        val stoppedAt = System.currentTimeMillis()
        vm.cancelFlashAndReset()
        val state = runBlocking { withTimeout(5_000) { vm.uiState.first { it.isFinished } } }
        assertTrue("the stop took ${System.currentTimeMillis() - stoppedAt} ms", System.currentTimeMillis() - stoppedAt < within)
        return Triple(state, drive, vm)
    }

    @Test
    fun aStopWhileReconnectingErasesAtOnce() {
        var calls = 0
        // The first answer delivers part of the image and then the network goes away for good.
        val (state, drive) = stopMidDownload({ url ->
            if (calls++ == 0) FakeConnection(url, BrokenAfter(image, 300_000)) else throw IOException("offline")
        // 3.5 s in, the download is in its third wait (4 s, from 3 s to 7 s): a stop must cut it short,
        // with room for the erase on a loaded machine and none for sitting out the wait.
        }, R.string.step_reconnecting, settle = 3_500, within = 2_500)

        assertEquals(app.getString(R.string.flash_reset_success), state.stepText)
        assertTrue("the head of the drive was zeroed", drive.read(0, 512).all { it == 0.toByte() })
    }

    @Test
    fun aStopWhileTheConnectionHangsErasesAtOnce() {
        // A real socket that sends part of the image and then stays open and silent.
        val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            listener.accept().use { socket ->
                val out = socket.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${image.size}\r\nETag: \"v1\"\r\n\r\n".toByteArray())
                out.write(image, 0, 300_000)
                out.flush()
                release.await(60, TimeUnit.SECONDS)
            }
        }
        try {
            val (state, drive) = stopMidDownload({ url -> SocketConnection(url, listener.localPort) }, R.string.step_writing_usb)
            assertEquals(app.getString(R.string.flash_reset_success), state.stepText)
            assertTrue("the head of the drive was zeroed", drive.read(0, 512).all { it == 0.toByte() })
        } finally {
            listener.close()
        }
    }

    @Test
    fun aStopMidWriteOnThePlatformsConnectionErasesAndNothingDies() {
        // Android's own connection: closing its body from any thread but the reader's throws
        // IllegalStateException ("Unbalanced enter/exit"); only disconnect may come from another.
        // On a real Googlebook that close, made by the stop's thread, killed the app and left the
        // drive partly written.
        val died = mutableListOf<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> synchronized(died) { died += e } }
        val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            listener.accept().use { socket ->
                val out = socket.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${image.size}\r\nETag: \"v1\"\r\n\r\n".toByteArray())
                out.write(image, 0, 300_000)
                out.flush()
                release.await(60, TimeUnit.SECONDS)
            }
        }
        try {
            val (state, drive) = stopMidDownload({ url -> PlatformConnection(url, listener.localPort) }, R.string.step_writing_usb)
            Thread.sleep(200)
            assertEquals("no thread died: ${synchronized(died) { died.toList() }}", emptyList<Throwable>(), synchronized(died) { died.toList() })
            assertEquals(app.getString(R.string.flash_reset_success), state.stepText)
            assertTrue("the head of the drive was zeroed", drive.read(0, 512).all { it == 0.toByte() })
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            listener.close()
        }
    }

    /** Writes until the download breaks, stops, and has the erase fail as [beforeStop] sets up. */
    private fun stopMidWrite(connector: (FakeMassStorage) -> com.merrimentlabs.bookmend.usb.DriveConnector = ::FakeDriveConnector, beforeStop: (FakeMassStorage) -> Unit) =
        stopAndErase(request(), { drive ->
            UsbFlasher(app, connector(drive), HttpAndContentSourceOpener(app, { url -> FakeConnection(url, BrokenAfter(image, 300_000)) }, allowed = { true }))
        }, R.string.step_reconnecting, beforeStop = beforeStop)

    /** Opens a picked file that stalls before its first byte, stops while it opens, and erases. */
    private fun stopWhileOpening(beforeStop: (FakeMassStorage) -> Unit): Pair<FlashUiState, StalledPickedFile> {
        val stalled = StalledPickedFile(image, serveFirst = 0, release)
        val uri = android.net.Uri.parse("content://cloud.test/document/opening.bin")
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStream(uri, stalled)
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile(uri.toString()), DeviceFamily.CHROMEBOOK, null)
        val (state, _, _) = stopAndErase(request, { drive -> UsbFlasher(app, FakeDriveConnector(drive)) }, R.string.step_opening_local, beforeStop = beforeStop)
        return state to stalled
    }

    private val unpluggedAfterTheWrite =
        "The drive was unplugged, and the erase after the stop didn't finish. The drive may be partly written. Plug it in and erase it."

    @Test
    fun aStopWhoseEraseFailsKeepsTheErasesReasonAndOffersTheErase() {
        // After a stop the screen says one of two things: erased, or why it couldn't erase and what the
        // drive may hold, with the way to erase it. Never a silent end, never a reason lost.
        val (state, _, _) = stopMidWrite { drive -> drive.failWriteAtLba = 0 }
        assertTrue(state.hasError)
        assertEquals("Couldn't erase the drive after the stop. It may be write-protected, busy, or unplugged. The drive may be partly written. Erase it again.", state.stepText)
        assertTrue("the way to erase it is offered", state.offersErase)
        assertEquals(false, state.needsNewDrive)
    }

    @Test
    fun aStopOnADriveWhoseSectorSizeCantBeErasedSaysSoAndOffersNoErase() {
        // Erasing again can never work here, so the reason stays and no Erase button suggests it might.
        val (state, _, _) = stopMidWrite { drive -> drive.reportedBlockSize = 4096 }
        assertEquals("Couldn't erase the drive after the stop. It uses a sector size Bookmend can't write, so erasing it again won't work. The drive may be partly written.", state.stepText)
        assertEquals(false, state.offersErase)
        assertEquals(false, state.needsNewDrive)
        assertEquals(false, state.canRetry)
    }

    @Test
    fun anUnplugAfterAFailedStopEraseChangesTheWordsAndKeepsTheButtonThatMatchesThem() {
        val (_, _, vm) = stopMidWrite { drive -> drive.failWriteAtLba = 0 }
        com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName.orEmpty())
        val state = vm.uiState.value
        assertEquals(unpluggedAfterTheWrite, state.stepText)
        assertTrue("erasing is the way on", state.offersErase)
        assertEquals("no new write is suggested", false, state.needsNewDrive)
    }

    @Test
    fun anUnplugDuringTheStopEraseSaysTheSameAsOneAfterIt() {
        // The drive is pulled while it is being erased: the erase's writes fail and the unplug is
        // known before its answer. Same drive, same state, same words and button as the unplug after.
        val pulledOnTheErase = { drive: FakeMassStorage ->
            object : com.merrimentlabs.bookmend.usb.DriveConnector {
                var connects = 0
                override fun connect(device: UsbDevice): com.merrimentlabs.bookmend.usb.Claim {
                    if (connects++ == 1) com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName.orEmpty())
                    return com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(drive)) {}
                }
            }
        }
        val (state, _, _) = stopMidWrite(pulledOnTheErase) { drive -> drive.failWriteAtLba = 0 }
        assertEquals(unpluggedAfterTheWrite, state.stepText)
        assertTrue(state.offersErase)
        assertEquals(false, state.needsNewDrive)
    }

    @Test
    fun aStopBeforeAnythingWasWrittenNeverSaysPartlyWritten() {
        // Stopped while the picked file was still opening, then unplugged: nothing reached the drive,
        // so there is nothing to clean up, and the one way on is back to the start.
        val (state, _) = stopWhileOpening { com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName.orEmpty()) }
        assertEquals("The drive was unplugged, and the erase after the stop didn't finish. Nothing was written to the drive.", state.stepText)
        assertEquals(false, state.offersErase)
        assertEquals(false, state.needsNewDrive)
    }

    @Test
    fun aStopBeforeTheWriteWhoseEraseFailedPartWaySaysPartlyErased() {
        // Nothing was written, but the erase's zeros reached part of the drive before it failed.
        val (state, _) = stopWhileOpening { drive -> drive.failWriteAtLba = 4 }
        assertEquals("Couldn't erase the drive after the stop. It may be write-protected, busy, or unplugged. The drive may be partly erased. Erase it again.", state.stepText)
        assertTrue(state.offersErase)
    }

    @Test
    fun aStopWhileAPickedCloudFileStallsErasesAtOnceAndOnlyItsReaderClosesIt() {
        // A file picked from a cloud provider: Android lets the provider answer with a pipe it fills
        // as it downloads, so with the network gone a read waits. The stop must not wait with it,
        // and must not close the provider's stream from another thread (Android promises nothing
        // about that; closing a stream mid-read from the stop's thread is what once crashed the
        // download). Opened and written through the app's own opener and flasher.
        val died = mutableListOf<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> synchronized(died) { died += e } }
        val stalled = StalledPickedFile(image, serveFirst = 300_000, release)
        val uri = android.net.Uri.parse("content://cloud.test/document/stalled.bin")
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStream(uri, stalled)
        try {
            val drive = FakeMassStorage(65_536)
            val flasher = UsbFlasher(app, FakeDriveConnector(drive))
            val vm = screens.make(FlashRequest(WriteGrant(device), ImageToWrite.LocalFile(uri.toString()), DeviceFamily.CHROMEBOOK, null), flasher).apply { start() }
            runBlocking { withTimeout(10_000) { vm.uiState.first { it.stepText == app.getString(R.string.step_writing_usb) } } }
            assertTrue("the read is stalled", stalled.stalled.await(10, TimeUnit.SECONDS))

            val stoppedAt = System.currentTimeMillis()
            vm.cancelFlashAndReset()
            val state = runBlocking { withTimeout(5_000) { vm.uiState.first { it.isFinished } } }
            assertTrue("the stop took ${System.currentTimeMillis() - stoppedAt} ms", System.currentTimeMillis() - stoppedAt < 2_500)
            assertEquals(app.getString(R.string.flash_reset_success), state.stepText)
            assertTrue("the head of the drive was zeroed", drive.read(0, 512).all { it == 0.toByte() })
            assertEquals("the provider's read is still waiting", 1L, release.count)

            // The network comes back: the read returns, and the reading thread closes the stream itself.
            release.countDown()
            assertTrue("the stream was closed", stalled.closed.await(5, TimeUnit.SECONDS))
            assertEquals("closed by the thread that read it", stalled.reader, stalled.closer)
            Thread.sleep(100)
            assertEquals("no thread died", emptyList<Throwable>(), synchronized(died) { died.toList() })
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    /**
     * A cloud provider's pipe: serves [serveFirst] bytes, then blocks until [release]. Closing it
     * from any thread but the one reading it throws, the rule nothing in Android's docs lifts.
     */
    private class StalledPickedFile(private val bytes: ByteArray, private val serveFirst: Int, private val release: CountDownLatch) : InputStream() {
        private var pos = 0
        val stalled = CountDownLatch(1)
        val closed = CountDownLatch(1)
        @Volatile var reader: Thread? = null
        @Volatile var closer: Thread? = null
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            reader = Thread.currentThread()
            if (pos >= serveFirst) {
                stalled.countDown()
                release.await(60, TimeUnit.SECONDS)
                throw IOException("the provider gave up")
            }
            val n = minOf(len, serveFirst - pos)
            System.arraycopy(bytes, pos, b, off, n)
            pos += n
            return n
        }
        override fun close() {
            val r = reader
            if (r != null && r != Thread.currentThread()) throw IllegalStateException("closed from another thread during a read")
            closer = Thread.currentThread()
            closed.countDown()
        }
    }

    /**
     * [SocketConnection], with the one rule of Android's HttpURLConnection the crash came from:
     * its body may be read and closed by one thread only. A close from any other thread throws
     * IllegalStateException, as the platform's okhttp does when a read is under way.
     */
    private class PlatformConnection(url: String, port: Int) : HttpURLConnection(URL(url)) {
        private val inner = SocketConnection(url, port)
        @Volatile private var reader: Thread? = null
        override fun connect() = inner.connect()
        override fun getResponseCode() = inner.responseCode
        override fun getContentLengthLong() = inner.contentLengthLong
        override fun getHeaderField(name: String?): String? = inner.getHeaderField(name)
        override fun getInputStream(): InputStream {
            val body = inner.inputStream
            return object : java.io.FilterInputStream(body) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    reader = Thread.currentThread()
                    return super.read(b, off, len)
                }
                override fun close() {
                    val readBy = reader
                    if (readBy != null && readBy != Thread.currentThread()) throw IllegalStateException("Unbalanced enter/exit")
                    super.close()
                }
            }
        }
        override fun disconnect() = inner.disconnect()
        override fun usingProxy() = false
    }

    /**
     * An HTTP connection over a plain socket whose disconnect closes the
     * socket from any thread, as Android's HttpURLConnection does (it cancels
     * the call). The JVM's own HttpURLConnection can't stand in here: it holds
     * a lock across a blocked read, so its disconnect waits for the read.
     * StopUnblocksDownloadOnDeviceTest checks Android's real one.
     */
    private class SocketConnection(url: String, private val port: Int) : HttpURLConnection(URL(url)) {
        private val socket = Socket()
        private val headers = mutableMapOf<String, String>()
        private var body: InputStream? = null

        override fun connect() {
            if (body != null) return
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port))
            socket.getOutputStream().write("GET /r.bin HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            val input = socket.getInputStream()
            val line = StringBuilder()
            while (true) {
                val c = input.read()
                if (c == '\n'.code) {
                    val text = line.toString().trimEnd('\r')
                    if (text.isEmpty()) break
                    text.split(": ", limit = 2).takeIf { it.size == 2 }?.let { (k, v) -> headers[k] = v }
                    line.clear()
                } else line.append(c.toChar())
            }
            body = input
        }
        override fun getResponseCode(): Int { connect(); return 200 }
        override fun getContentLengthLong() = headers["Content-Length"]?.toLong() ?: -1
        override fun getHeaderField(name: String?): String? = headers[name]
        // Closing the body first drains the rest of the response, as the JVM's and Android's
        // connections do for a reusable connection; only closing the socket ends a stalled read.
        override fun getInputStream(): InputStream {
            connect()
            return object : java.io.FilterInputStream(body!!) {
                override fun close() {
                    while (!socket.isClosed) Thread.sleep(10)
                    super.close()
                }
            }
        }
        override fun disconnect() = socket.close()
        override fun usingProxy() = false
    }

    /** Serves [bytes] up to [cut], then fails every read, like a connection that dropped. */
    private class BrokenAfter(private val bytes: ByteArray, private val cut: Int) : InputStream() {
        private var pos = 0
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= cut) throw IOException("connection reset")
            val n = minOf(len, cut - pos)
            System.arraycopy(bytes, pos, b, off, n)
            pos += n
            return n
        }
    }

    /** A 200 response with a validator, so the download tries to resume. */
    private inner class FakeConnection(url: String, private val body: InputStream) : HttpURLConnection(URL(url)) {
        override fun getResponseCode() = 200
        override fun getContentLengthLong() = image.size.toLong()
        override fun getHeaderField(name: String?): String? = if (name == "ETag") "\"v1\"" else null
        override fun getInputStream() = body
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }
}

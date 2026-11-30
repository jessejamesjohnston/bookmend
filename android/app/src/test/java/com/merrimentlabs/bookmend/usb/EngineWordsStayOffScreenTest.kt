package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.imageBytes
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * Whatever an unexpected exception says, the person never reads it: every
 * failure the flasher returns is one of the app's own sentences. Each kind of
 * exception is thrown from each place the flash and erase paths can meet one,
 * and the result must carry neither the exception's message nor its class name.
 */
@RunWith(RobolectricTestRunner::class)
class EngineWordsStayOffScreenTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = imageBytes(3 * 65536 + 700)

    /** Exceptions as a platform or library might throw them, each carrying the marker or no message at all. */
    private val exceptions: List<() -> Exception> = listOf(
        { IOException(MARKER) },
        { IllegalStateException(MARKER) },
        { SecurityException(MARKER) },
        { RuntimeException(MARKER, IOException(MARKER)) },
        { NullPointerException() },
        { IllegalArgumentException() },
    )

    private fun leaked(message: String, thrown: Exception): Boolean =
        MARKER in message || thrown.javaClass.simpleName in message || "Exception" in message

    private fun throwingConnector(thrown: Exception) = DriveConnector { throw thrown }

    private fun throwingSource(thrown: Exception) = ImageSourceOpener { _, _ -> throw thrown }

    /** Serves part of the image, then fails the read the way a broken stream does. */
    private fun failingMidDownload(thrown: Exception) = ImageSourceOpener { _, _ ->
        val head = ByteArrayInputStream(image, 0, 2 * 65536)
        val stream = object : InputStream() {
            override fun read(): Int = head.read().also { if (it == -1) throw thrown }
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                head.read(b, off, len).also { if (it == -1) throw thrown }
        }
        SourceResult.Ok(OpenedSource(stream, image.size.toLong(), isZip = false))
    }

    private suspend fun flashMessage(connector: DriveConnector, source: ImageSourceOpener): String =
        when (val result = UsbFlasher(context, connector, source).flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})) {
            is UsbFlasher.Result.WriteError -> result.message
            is UsbFlasher.Result.VerificationError -> result.message
            else -> error("expected a failure, got $result")
        }

    @Test
    fun aFlashThatThrowsAnywhereNeverShowsTheExceptionsWords() = runTest {
        for (make in exceptions) {
            val cases = listOf(
                "claiming the drive" to { e: Exception -> throwingConnector(e) to BytesSource(image, isZip = false) },
                "opening the download" to { e: Exception -> FakeDriveConnector(FakeMassStorage(4096)) to throwingSource(e) },
                "mid-download" to { e: Exception -> FakeDriveConnector(FakeMassStorage(4096)) to failingMidDownload(e) },
            )
            for ((where, setup) in cases) {
                val thrown = make()
                val (connector, source) = setup(thrown)
                val message = flashMessage(connector, source)
                assertFalse("$where, ${thrown.javaClass.simpleName}: \"$message\"", leaked(message, thrown))
            }
        }
    }

    @Test
    fun anEraseThatThrowsNeverShowsTheExceptionsWords() = runTest {
        for (make in exceptions) {
            val thrown = make()
            val result = UsbFlasher(context, throwingConnector(thrown), BytesSource(ByteArray(0), false)).eraseDevice(WriteGrant(device)) {}
            val message = (result as UsbFlasher.EraseResult.Error).message
            assertFalse("${thrown.javaClass.simpleName}: \"$message\"", leaked(message, thrown))
        }
    }

    private companion object {
        const val MARKER = "SECRET-MARKER-7f3a"
    }
}

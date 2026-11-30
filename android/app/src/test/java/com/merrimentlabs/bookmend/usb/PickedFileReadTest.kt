package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow

/** A picked file the app can't read is said to be the file's problem, never the drive's. */
@RunWith(RobolectricTestRunner::class)
class PickedFileReadTest {

    @get:Rule val timeout: Timeout = Timeout(60, TimeUnit.SECONDS)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = diskImage(1_000_000)

    private val readWords =
        "Couldn't read the image file, so the drive may be partly written. Erase the drive, then choose the file again."

    private val readWordsUnplugged =
        "Couldn't read the image file. The drive was unplugged, so it may be partly written. Plug it in and erase it, then choose the file again."

    private fun flash(uri: String): UsbFlasher.Result = runBlocking {
        UsbFlasher(context, FakeDriveConnector(FakeMassStorage(65_536))).flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile(uri), {}, {})
    }

    /** Serves the first 300,000 bytes, then fails with [failure]. */
    private fun failingAfterAPart(failure: () -> Throwable) = object : InputStream() {
        var pos = 0
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= 300_000) throw failure()
            val n = minOf(len, 300_000 - pos)
            System.arraycopy(image, pos, b, off, n)
            pos += n
            return n
        }
    }

    @Test
    fun aProviderReadErrorBlamesTheFileAndOffersTheErase() {
        val uri = Uri.parse("content://read.test/failing.bin")
        shadowOf(context.contentResolver).registerInputStream(uri, failingAfterAPart { IOException("the provider gave up") })
        assertEquals(UsbFlasher.Result.WriteError(readWords, offersErase = true, wordsIfUnplugged = readWordsUnplugged), flash(uri.toString()))
    }

    @Test
    fun aProviderErrorThatIsntAnExceptionEndsTheWriteInsteadOfFreezingIt() {
        // An Error (out of memory, a provider's own bug) on the reader's thread must reach the write.
        val uri = Uri.parse("content://read.test/error.bin")
        shadowOf(context.contentResolver).registerInputStream(uri, failingAfterAPart { StackOverflowError("provider bug") })
        assertEquals(UsbFlasher.Result.WriteError(readWords, offersErase = true, wordsIfUnplugged = readWordsUnplugged), flash(uri.toString()))
    }

    @Test
    fun aPickedZipCutShortBlamesTheFile() {
        val zip = zipOf("image.bin" to image)
        val uri = Uri.parse("content://read.test/cut.zip")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(zip.copyOf(zip.size * 6 / 10)))
        assertEquals(UsbFlasher.Result.WriteError(readWords, offersErase = true, wordsIfUnplugged = readWordsUnplugged), flash(uri.toString()))
    }

    /** A provider whose open gives no stream at all. */
    class NoStream : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    @Test
    fun aProviderThatGivesNoStreamSaysTheFileCouldntBeOpened() {
        Robolectric.setupContentProvider(NoStream::class.java, "nostream.test")
        val result = HttpAndContentSourceOpener(context).open("content://nostream.test/document/1") {}
        assertEquals(context.getString(R.string.error_open_local), (result as SourceResult.Failed).message)
    }

    /** A provider that refuses the open (permission withdrawn, file gone). */
    class Refusing : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw SecurityException("no access")
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    @Test
    fun aRefusedOpenSaysTheFileCouldntBeOpened() {
        // Nothing was written, so there is nothing to erase.
        Robolectric.setupContentProvider(Refusing::class.java, "refused.test")
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_open_local)), flash("content://refused.test/document/1"))
    }
}

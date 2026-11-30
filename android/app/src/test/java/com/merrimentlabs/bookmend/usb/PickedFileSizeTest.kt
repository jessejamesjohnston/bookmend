package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * A picked raw image must be read whole: the drive is checked against the bytes that were read, so
 * a file that ends early would otherwise be written, read back as a match and called complete.
 */
@RunWith(RobolectricTestRunner::class)
class PickedFileSizeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = diskImage(1_000_000)

    /** A provider whose size column says [reported] while its file holds [file]'s bytes. */
    class SizedFiles : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>("recovery.bin", reported)) }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

        companion object {
            lateinit var file: File
            var reported = 0L
        }
    }

    private fun flash(served: ByteArray, reported: Long): Pair<UsbFlasher.Result, FakeMassStorage> {
        SizedFiles.file = File.createTempFile("picked", ".bin").apply { writeBytes(served); deleteOnExit() }
        SizedFiles.reported = reported
        Robolectric.setupContentProvider(SizedFiles::class.java, "sized.test")
        val drive = FakeMassStorage(65_536)
        val result = runBlocking {
            UsbFlasher(context, FakeDriveConnector(drive)).flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("content://sized.test/document/1"), {}, {})
        }
        return result to drive
    }

    private val cutShortWords =
        "Couldn't read the whole image file. It ended before its full size, so the drive may be partly written. Erase the drive, then choose the file again."

    @Test
    fun aRawPickedFileThatEndsBeforeItsReportedSizeIsNeverASuccess() {
        // The provider reports 1,000,000 bytes and serves 500,000, as a cloud pipe can when its download fails.
        val (result, _) = flash(image.copyOf(500_000), reported = 1_000_000)
        assertTrue("a file cut short is never a success: $result", result !is UsbFlasher.Result.Success)
        assertEquals(cutShortWords, (result as UsbFlasher.Result.WriteError).message)
        assertEquals(
            "Couldn't read the whole image file. It ended before its full size. The drive was unplugged, so it may be partly written. Plug it in and erase it, then choose the file again.",
            result.wordsIfUnplugged
        )
    }

    @Test
    fun aRawPickedFileLongerThanItsReportedSizeIsNeverASuccess() {
        val (result, _) = flash(image, reported = 500_000)
        assertTrue("a file that doesn't match its size is never a success: $result", result !is UsbFlasher.Result.Success)
        assertEquals(
            "Couldn't use the image file. It's longer than its reported size, so the drive may be partly written. Erase the drive, then choose the file again.",
            (result as UsbFlasher.Result.WriteError).message
        )
    }

    @Test
    fun aRawPickedFileOfExactlyItsReportedSizeStillSucceeds() {
        val (result, drive) = flash(image, reported = image.size.toLong())
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), result)
        assertTrue(drive.read(0, image.size).contentEquals(image))
    }
}

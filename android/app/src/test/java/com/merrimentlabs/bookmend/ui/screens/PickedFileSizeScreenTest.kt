package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.PickedFileSizeTest
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.app.Application
import android.hardware.usb.UsbDevice
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow

/** What the finished screen says about a picked raw image, depending on what its size says. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PickedFileSizeScreenTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val screens = FlashViewModels(app)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = diskImage(1_000_000)

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() {
        screens.leaveAll()
        Dispatchers.resetMain()
    }

    private fun finish(uri: String): FlashUiState {
        val vm = screens.make(FlashRequest(WriteGrant(device), ImageToWrite.LocalFile(uri), DeviceFamily.CHROMEBOOK, null), UsbFlasher(app, FakeDriveConnector(FakeMassStorage(65_536)))).apply { start() }
        return runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } }
    }

    @Test
    fun aFileCutShortSaysSoAndOffersTheErase() {
        PickedFileSizeTest.SizedFiles.file = File.createTempFile("picked", ".bin").apply { writeBytes(image.copyOf(500_000)); deleteOnExit() }
        PickedFileSizeTest.SizedFiles.reported = image.size.toLong()
        Robolectric.setupContentProvider(PickedFileSizeTest.SizedFiles::class.java, "sized.test")

        val state = finish("content://sized.test/document/1")

        assertTrue(state.hasError)
        assertEquals("Couldn't read the whole image file. It ended before its full size, so the drive may be partly written. Erase the drive, then choose the file again.", state.stepText)
        assertTrue("the erase it names is offered", state.offersErase)
        assertFalse(state.canRetry)
    }

    /** A provider that serves [bytes] and then fails, or ends; the drive is unplugged on [unplugAt]. */
    private fun fileError(name: String, size: Long, served: ByteArray, unplugBeforeTheEnd: Boolean): Pair<FlashUiState, FlashViewModel> {
        PickedFileSizeTest.SizedFiles.file = File.createTempFile("picked", ".bin").apply { writeBytes(served); deleteOnExit() }
        PickedFileSizeTest.SizedFiles.reported = size
        Robolectric.setupContentProvider(PickedFileSizeTest.SizedFiles::class.java, name)
        val drive = FakeMassStorage(65_536)
        // The drive is pulled once the write has sent its first sectors, before the file's end is read.
        val connector = object : com.merrimentlabs.bookmend.usb.DriveConnector {
            override fun connect(device: UsbDevice): com.merrimentlabs.bookmend.usb.Claim {
                val pulling = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
                    var writes = 0
                    override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                        if (unplugBeforeTheEnd && length == 31 && buffer[15].toInt() == FakeMassStorage.OP_WRITE10 && writes++ == 0) {
                            com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName.orEmpty())
                        }
                        return drive.bulkOut(buffer, length, timeoutMs)
                    }
                    override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
                }
                return com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(pulling)) {}
            }
        }
        val vm = screens.make(FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://$name/document/1"), DeviceFamily.CHROMEBOOK, null), UsbFlasher(app, connector)).apply { start() }
        return runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } } to vm
    }

    private val cutShortUnplugged =
        "Couldn't read the whole image file. It ended before its full size. The drive was unplugged, so it may be partly written. Plug it in and erase it, then choose the file again."

    @Test
    fun aFileCutShortOnADriveUnpluggedBeforeTheEndSaysPlugItInAndErase() {
        val (state, _) = fileError("short1.test", image.size.toLong(), image.copyOf(500_000), unplugBeforeTheEnd = true)
        assertEquals(cutShortUnplugged, state.stepText)
        assertTrue("the erase it names is offered", state.offersErase)
        assertFalse("no new write is suggested", state.needsNewDrive)
    }

    @Test
    fun aFileCutShortThenUnpluggedSaysTheSameAsUnpluggedFirst() {
        val (_, vm) = fileError("short2.test", image.size.toLong(), image.copyOf(500_000), unplugBeforeTheEnd = false)
        com.merrimentlabs.bookmend.usb.UsbDetachLog.detached(device.deviceName.orEmpty())
        val state = vm.uiState.value
        assertEquals(cutShortUnplugged, state.stepText)
        assertTrue(state.offersErase)
        assertFalse(state.needsNewDrive)
    }

    @Test
    fun aFileTooLongOnADriveUnpluggedBeforeTheEndSaysPlugItInAndErase() {
        val (state, _) = fileError("long1.test", 500_000, image, unplugBeforeTheEnd = true)
        assertEquals("Couldn't use the image file. It's longer than its reported size. The drive was unplugged, so it may be partly written. Plug it in and erase it, then choose the file again.", state.stepText)
        assertTrue(state.offersErase)
        assertFalse(state.needsNewDrive)
    }

    @Test
    fun aFileThatReportsNoSizeIsNotCalledWhole() {
        // Nothing says how big the file is, so a provider that stopped early can't be told apart.
        // The screen says what the check showed and what it couldn't.
        val uri = Uri.parse("content://unsized.test/recovery.bin")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(image))

        val state = finish(uri.toString())

        assertFalse(state.stepText, state.hasError)
        assertEquals("Everything Bookmend read from the image file is on the drive. The file didn't report its size, so Bookmend can't tell it read all of it.", state.stepText)
        assertFalse("the chip says only what was read matches", state.sizeKnown)
    }
}

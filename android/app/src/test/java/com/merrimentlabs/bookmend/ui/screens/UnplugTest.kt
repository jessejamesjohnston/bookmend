package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.DeviceNow
import com.merrimentlabs.bookmend.usb.DriveConnector
import com.merrimentlabs.bookmend.usb.DriveIdentity
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import android.app.Application
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.robolectric.shadow.api.Shadow

/**
 * After the held drive is unplugged, no open for writing or erasing goes ahead, whatever the drive
 * at the port now reports: not even a twin with the same vendor, product, serial and size.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UnplugTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val screens = FlashViewModels(app)

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() {
        // One test runs its main thread by hand; the rest of its write lands by itself.
        Dispatchers.setMain(UnconfinedTestDispatcher())
        screens.leaveAll()
        Dispatchers.resetMain()
    }

    private fun device(path: String): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", path)
    }

    /** Drive A at the port, until [swapped]: then its twin B, reporting the same ids, serial and size. */
    private class TwinPort(val a: FakeMassStorage, val b: FakeMassStorage, val heldDevice: UsbDevice, val twinDevice: UsbDevice) : DriveConnector {
        @Volatile var swapped = false
        @Volatile var asked = 0
        override fun connect(device: UsbDevice): Claim = Claim.Ok(BotDevice(if (device === twinDevice) b else a)) {}
        override fun deviceAt(path: String, held: UsbDevice): DeviceNow { asked++; return DeviceNow(if (swapped) twinDevice else heldDevice, 0x0781, 0x5583, "4C530001") }
    }

    /**
     * A download that stalls until the stop interrupts it, as one does while "Reconnecting…": no
     * transfer runs, so nothing fails. Like a real download it hands the stop an interrupt, since the
     * stop never closes a stream from its own thread; without one, this read would end only if the
     * stop happened to land before the flash reached it.
     */
    private class Stall : ImageSourceOpener {
        val opened = CountDownLatch(1)
        override fun open(url: String, onStep: (String) -> Unit): SourceResult {
            opened.countDown()
            val stream = object : InputStream() {
                @Volatile var interrupted = false
                override fun read(): Int = read(ByteArray(1), 0, 1)
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    while (!interrupted) Thread.sleep(10)
                    throw IOException("interrupted")
                }
            }
            return SourceResult.Ok(OpenedSource(stream, -1, isZip = false, interruptible = { stream.interrupted = true }))
        }
    }

    @Test
    fun stopAndEraseAfterAnUnplugNeverErasesATwinWithTheSameSerial() {
        val path = "/dev/bus/usb/005/001"
        val a = FakeMassStorage(65_536)
        val b = FakeMassStorage(65_536)
        val port = TwinPort(a, b, device(path), device(path))
        val grant = WriteGrant(port.heldDevice, DriveIdentity(path, 0x0781, 0x5583, "4C530001", a.totalSectors * 512), UsbDetachLog.mark(path))
        val stall = Stall()
        val vm = screens.make(FlashRequest(grant, ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null), UsbFlasher(app, port, stall))
        vm.start()
        assertTrue("the download opened", stall.opened.await(5, TimeUnit.SECONDS))

        // A is pulled during the stall and its twin B is plugged in; then Stop and erase.
        port.swapped = true
        UsbDetachLog.detached(path)
        assertTrue("Stop is still offered", vm.uiState.value.canStop)
        vm.cancelFlashAndReset()
        val state = runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } }

        assertEquals("the twin is untouched", 0L, b.sectorsWritten)
        assertTrue(state.hasError)
        assertFalse("no write on the old hold", state.canRetry)
        // Whether the write had been announced when the stop landed depends on timing; either way the
        // words say so, and the erase (a fresh hold at its own drive step) is offered only if it had.
        assertTrue(state.stepText, state.stepText.startsWith("The drive was unplugged, and the erase after the stop didn't finish."))
        assertEquals(state.stepText, "partly written" in state.stepText, state.offersErase)
        assertFalse(state.needsNewDrive)
    }

    @Test
    fun aTryAgainTapHandledBeforeTheUnplugEventStartsNothing() {
        // The check fails, then the drive is pulled and the person taps Try again: the tap is
        // handled before the unplug event reaches the screen. It starts no write and asks for no drive.
        val main = kotlinx.coroutines.test.StandardTestDispatcher()
        Dispatchers.setMain(main)
        val path = "/dev/bus/usb/005/002"
        val image = com.merrimentlabs.bookmend.usb.fake.diskImage(100_000)
        val a = FakeMassStorage(4096).apply { corruptReadAtLba = 5 }
        val port = TwinPort(a, FakeMassStorage(4096), device(path), device(path))
        val grant = WriteGrant(port.heldDevice, DriveIdentity(path, 0x0781, 0x5583, "4C530001", a.totalSectors * 512), UsbDetachLog.mark(path))
        val vm = screens.make(FlashRequest(grant, ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null),
            UsbFlasher(app, port, com.merrimentlabs.bookmend.usb.fake.BytesSource(image, false)))
        vm.start()
        val deadline = System.currentTimeMillis() + 10_000
        while (!vm.uiState.value.isFinished && System.currentTimeMillis() < deadline) { main.scheduler.advanceUntilIdle(); Thread.sleep(10) }
        assertTrue(vm.uiState.value.canRetry)

        UsbDetachLog.detached(path)
        val askedBefore = port.asked
        vm.retryFlash()
        repeat(30) { main.scheduler.advanceUntilIdle(); Thread.sleep(10) }

        assertEquals("no drive was asked for", askedBefore, port.asked)
        assertTrue(!vm.uiState.value.canRetry && vm.uiState.value.needsNewDrive)
    }

    @Test
    fun anotherDevicesUnplugLeavesTryAgainOffered() {
        // The check fails; then some other USB device (a mouse, a second drive) is unplugged.
        val path = "/dev/bus/usb/005/003"
        val image = com.merrimentlabs.bookmend.usb.fake.diskImage(100_000)
        val a = FakeMassStorage(4096).apply { corruptReadAtLba = 5 }
        val port = TwinPort(a, FakeMassStorage(4096), device(path), device(path))
        val grant = WriteGrant(port.heldDevice, DriveIdentity(path, 0x0781, 0x5583, "4C530001", a.totalSectors * 512), UsbDetachLog.mark(path))
        val vm = screens.make(FlashRequest(grant, ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null),
            UsbFlasher(app, port, com.merrimentlabs.bookmend.usb.fake.BytesSource(image, false)))
        vm.start()
        val failed = runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } }
        assertTrue(failed.canRetry)

        UsbDetachLog.detached("/dev/bus/usb/005/099")

        assertEquals("nothing changed", failed, vm.uiState.value)
        assertTrue(!grant.wasUnplugged())
    }
}

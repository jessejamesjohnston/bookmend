package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * A drive is written or erased only if the device now at the held path is the
 * drive the person held for. Generated in both directions: the ways another
 * drive can stand at the same path, each refused, and the same drive, opened.
 */
@RunWith(RobolectricTestRunner::class)
class ConfirmedDriveTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var nextPath = 1

    private fun device(path: String): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        ReflectionHelpers.setField(it, "mName", path)
    }

    private fun held(serial: String?, capacity: Long? = 64_000_000_000) =
        DriveIdentity("/dev/bus/usb/001/00${nextPath++}", vendorId = 0x0781, productId = 0x5583, serial = serial, capacityBytes = capacity)

    private fun now(identity: DriveIdentity, vendor: Int = identity.vendorId, product: Int = identity.productId, serial: String? = identity.serial) =
        DeviceNow(device(identity.path), vendor, product, serial)

    @Test
    fun anotherDriveAtTheSamePathIsRefused() {
        val withSerial = held(serial = "4C530001")
        val noSerial = held(serial = null)
        val refused = listOf(
            "nothing at the path" to ConfirmedDrive.check(withSerial, null, unpluggedSince = false),
            "another vendor" to ConfirmedDrive.check(withSerial, now(withSerial, vendor = 0x0951), false),
            "another product" to ConfirmedDrive.check(withSerial, now(withSerial, product = 0x1666), false),
            "the same model with another serial" to ConfirmedDrive.check(withSerial, now(withSerial, serial = "4C530002"), false),
            "a serial where the held drive had none" to ConfirmedDrive.check(noSerial, now(noSerial, serial = "4C530003"), false),
            "no serial now where the held drive had one" to ConfirmedDrive.check(withSerial, now(withSerial, serial = null), false),
            "no serial, unplugged and plugged in again at the same path" to ConfirmedDrive.check(noSerial, now(noSerial), unpluggedSince = true),
            "the same serial, unplugged and plugged in again (or a twin sharing it)" to ConfirmedDrive.check(withSerial, now(withSerial), unpluggedSince = true),
            "no serial, another vendor" to ConfirmedDrive.check(noSerial, now(noSerial, vendor = 0x0951), false),
        )
        for ((case, refusal) in refused) assertTrue(case, refusal != null)
        assertTrue("another size", !ConfirmedDrive.sizeMatches(withSerial, 32_000_000_000))
        assertTrue("no serial, another size", !ConfirmedDrive.sizeMatches(noSerial, 63_999_000_000))
        assertTrue("no serial, a size it won't report", !ConfirmedDrive.sizeMatches(noSerial, null))
    }

    @Test
    fun theHeldDriveIsOpened() {
        val withSerial = held(serial = "4C530001")
        val noSerial = held(serial = null)
        assertNull("the same drive, never unplugged", ConfirmedDrive.check(withSerial, now(withSerial), false))
        assertNull("no serial, never unplugged", ConfirmedDrive.check(noSerial, now(noSerial), false))
        assertTrue(ConfirmedDrive.sizeMatches(withSerial, 64_000_000_000))
        assertTrue("with a serial, a size it won't report", ConfirmedDrive.sizeMatches(withSerial, null))
        assertTrue("no size held", ConfirmedDrive.sizeMatches(held(serial = null, capacity = null), 1L))
    }

    /**
     * A connector whose device at the path is [standing], and whose drive is [drive]. It records
     * the paths it was asked about and the devices it was asked to open.
     */
    private class Port(private val drive: FakeMassStorage, var standing: (UsbDevice) -> DeviceNow?) : DriveConnector {
        var opened = 0
        val askedPaths = mutableListOf<String>()
        val openedDevices = mutableListOf<UsbDevice>()
        override fun connect(device: UsbDevice): Claim { opened++; openedDevices += device; return Claim.Ok(BotDevice(drive)) {} }
        override fun deviceAt(path: String, held: UsbDevice): DeviceNow? { askedPaths += path; return standing(held) }
    }

    private fun write(grant: WriteGrant, port: Port) = runBlocking {
        UsbFlasher(context, port, BytesSource(diskImage(100_000), false)).flashImageToUsb(grant, ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
    }

    @Test
    fun everyOpenGoesThroughTheCheck() {
        val drive = FakeMassStorage(65_536)
        val held = device("/dev/bus/usb/002/002")
        val grant = WriteGrant(held, DriveIdentity(held.deviceName, 0x0781, 0x5583, "4C530001", drive.totalSectors * 512), UsbDetachLog.mark(held.deviceName))

        val swapped = Port(drive) { DeviceNow(it, 0x0781, 0x5583, "OTHER") }
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(context.getString(R.string.error_drive_changed)), write(grant, swapped))
        val erase = runBlocking { UsbFlasher(context, swapped, BytesSource(ByteArray(0), false)).eraseDevice(grant) {} }
        assertEquals(UsbFlasher.EraseResult.Error(context.getString(R.string.error_drive_changed), driveNotConfirmed = true, failure = EraseFailure.DIFFERENT_DRIVE), erase)
        assertEquals("nothing was opened", 0, swapped.opened)
        assertTrue(!drive.isWritten(0))

        val resized = Port(FakeMassStorage(32_768)) { DeviceNow(it, 0x0781, 0x5583, "4C530001") }
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(context.getString(R.string.error_drive_changed)), write(grant, resized))

        val gone = Port(drive) { null }
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(context.getString(R.string.error_drive_unplugged_unwritten)), write(grant, gone))

        val same = Port(drive) { DeviceNow(it, 0x0781, 0x5583, "4C530001") }
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), write(grant, same))
    }

    @Test
    fun aDriveThatChangesDuringTheOpenIsLetGoAndNotWritten() {
        // The open may reset the port; the device at the path is asked about again after it.
        val drive = FakeMassStorage(65_536)
        val held = device("/dev/bus/usb/002/005")
        val grant = WriteGrant(held, DriveIdentity(held.deviceName, 0x0781, 0x5583, "4C530001", drive.totalSectors * 512), UsbDetachLog.mark(held.deviceName))
        var asked = 0
        var released = 0
        val port = object : DriveConnector {
            override fun connect(device: UsbDevice): Claim = Claim.Ok(BotDevice(drive)) { released++ }
            override fun deviceAt(path: String, held: UsbDevice): DeviceNow? =
                if (asked++ == 0) DeviceNow(held, 0x0781, 0x5583, "4C530001") else DeviceNow(held, 0x0781, 0x5583, "OTHER")
        }
        val result = runBlocking { UsbFlasher(context, port, BytesSource(diskImage(100_000), false)).flashImageToUsb(grant, ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {}) }
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(context.getString(R.string.error_drive_changed)), result)
        assertEquals(2, asked)
        assertEquals(1, released)
        assertEquals("nothing was written", 0L, drive.sectorsWritten)

        asked = 0
        val gone = object : DriveConnector by port {
            override fun deviceAt(path: String, held: UsbDevice): DeviceNow? = if (asked++ == 0) DeviceNow(held, 0x0781, 0x5583, "4C530001") else null
        }
        val erase = runBlocking { UsbFlasher(context, gone, BytesSource(ByteArray(0), false)).eraseDevice(grant) {} }
        assertEquals(UsbFlasher.EraseResult.Error(context.getString(R.string.error_drive_unplugged_unwritten), driveNotConfirmed = true, failure = EraseFailure.UNPLUGGED), erase)
        assertEquals("nothing was written", 0L, drive.sectorsWritten)
    }

    @Test
    fun aDriveThatReEnumeratesDuringTheOpenEndsTheSessionAndNothingIsWritten() {
        // A port reset that makes the drive come back as a new device is an unplug at the path:
        // the open's second check refuses it, the connection is let go, and nothing is written.
        val drive = FakeMassStorage(65_536)
        val held = device("/dev/bus/usb/002/006")
        val grant = WriteGrant(held, DriveIdentity(held.deviceName, 0x0781, 0x5583, "4C530001", drive.totalSectors * 512), UsbDetachLog.mark(held.deviceName))
        var released = 0
        val port = object : DriveConnector {
            override fun connect(device: UsbDevice): Claim = error("a write's open is always the selected one")
            override fun connectSelected(device: UsbDevice): Claim {
                UsbDetachLog.detached(device.deviceName)
                return Claim.Ok(BotDevice(drive)) { released++ }
            }
            override fun deviceAt(path: String, held: UsbDevice): DeviceNow? = DeviceNow(held, 0x0781, 0x5583, "4C530001")
        }
        val result = runBlocking { UsbFlasher(context, port, BytesSource(diskImage(100_000), false)).flashImageToUsb(grant, ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {}) }
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(context.getString(R.string.error_drive_unplugged_unwritten)), result)
        assertEquals(1, released)
        assertEquals("nothing was written", 0L, drive.sectorsWritten)
    }

    @Test
    fun theWriteAndEraseOpenTheConfirmedDriveAsSelectedAndNoOtherDevice() {
        // Only the selected open may reset a port: the write and the erase use it, on the device at the held path.
        val drive = FakeMassStorage(65_536)
        val held = device("/dev/bus/usb/002/007")
        val grant = WriteGrant(held, DriveIdentity(held.deviceName, 0x0781, 0x5583, "4C530001", drive.totalSectors * 512), UsbDetachLog.mark(held.deviceName))
        val opened = mutableListOf<String>()
        val port = object : DriveConnector {
            override fun connect(device: UsbDevice): Claim = error("not selected")
            override fun connectSelected(device: UsbDevice): Claim { opened += device.deviceName; return Claim.Ok(BotDevice(drive)) {} }
            override fun deviceAt(path: String, held: UsbDevice): DeviceNow? = DeviceNow(held, 0x0781, 0x5583, "4C530001")
        }
        assertEquals(UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED), runBlocking {
            UsbFlasher(context, port, BytesSource(diskImage(100_000), false)).flashImageToUsb(grant, ImageToWrite.LocalFile("x.bin"), onStep = {}, onProgress = {})
        })
        runBlocking { UsbFlasher(context, port, BytesSource(ByteArray(0), false)).eraseDevice(grant) {} }
        assertEquals(listOf(held.deviceName, held.deviceName), opened)
    }

    @Test
    fun anEraseOnADriveThatWontReportItsSizeSaysSoNotAnotherDrive() {
        // A drive with no serial number is told by its size; this one answers but won't say it, so it
        // can't be told from another drive.
        val drive = FakeMassStorage(65_536).apply { capacityFails = true }
        val held = device("/dev/bus/usb/002/004")
        val grant = WriteGrant(held, DriveIdentity(held.deviceName, 0x0781, 0x5583, null, drive.totalSectors * 512), UsbDetachLog.mark(held.deviceName))
        val port = Port(drive) { DeviceNow(it, 0x0781, 0x5583, null) }
        val erase = runBlocking { UsbFlasher(context, port, BytesSource(ByteArray(0), false)).eraseDevice(grant) {} }
        assertEquals(UsbFlasher.EraseResult.Error(context.getString(R.string.error_drive_size_unread), driveNotConfirmed = true, failure = EraseFailure.SIZE_UNREAD), erase)
        assertEquals("nothing was written", 0L, drive.sectorsWritten)
    }

    private enum class SizeNow { SAME, OTHER, UNREPORTED }

    /**
     * Every combination of what can differ between the held drive and the device now at its
     * path, written and erased through the real open. The expectation is the rule as stated, not
     * the code: nothing at the path, or any unplug since the hold, refuses; otherwise vendor and
     * product must match, the serial must be the same one (or none then and none now), and a held
     * size must be the size now (a size the drive won't report passes only with a serial). Every
     * refusal before the claim opens nothing; every open asks about the held path and opens the
     * device at it now, never the object the hold kept.
     */
    @Test
    fun everyCombinationIsOpenedOnlyWhenItIsTheHeldDrive() {
        val heldSectors = 65_536L
        var cases = 0
        for (heldSerial in listOf("4C530001", null))
            for (heldSize in listOf(true, false))
                for (present in listOf(true, false))
                    for (sameVendor in listOf(true, false))
                        for (sameProduct in listOf(true, false))
                            for (serialNow in listOf("4C530001", "4C530002", null))
                                for (sizeNow in SizeNow.values())
                                    for (unplugged in listOf(false, true)) {
                                        if (!present && !(sameVendor && sameProduct && serialNow == heldSerial && sizeNow == SizeNow.SAME)) continue
                                        val path = "/dev/bus/usb/009/${cases + 1}"
                                        val held = device(path)
                                        val atPathNow = device(path)
                                        val grant = WriteGrant(held, DriveIdentity(path, 0x0781, 0x5583, heldSerial, if (heldSize) heldSectors * 512 else null), UsbDetachLog.mark(path))
                                        if (unplugged) UsbDetachLog.detached(path)
                                        val drive = FakeMassStorage(if (sizeNow == SizeNow.OTHER) heldSectors / 2 else heldSectors).apply { capacityFails = sizeNow == SizeNow.UNREPORTED }
                                        val port = Port(drive) {
                                            if (present) DeviceNow(atPathNow, if (sameVendor) 0x0781 else 0x0951, if (sameProduct) 0x5583 else 0x1666, serialNow) else null
                                        }
                                        val refusedBeforeOpen = !present || unplugged || !sameVendor || !sameProduct ||
                                            if (heldSerial != null) serialNow != heldSerial else serialNow != null
                                        val refusedBySize = heldSize && (sizeNow == SizeNow.OTHER || (sizeNow == SizeNow.UNREPORTED && heldSerial == null))
                                        val case = "serial held=$heldSerial now=$serialNow size held=$heldSize now=$sizeNow present=$present vendor=$sameVendor product=$sameProduct unplugged=$unplugged"
                                        val written = write(grant, port)
                                        val erased = runBlocking { UsbFlasher(context, port, BytesSource(ByteArray(0), false)).eraseDevice(grant) {} }
                                        assertTrue("$case: asked only about the held path", port.askedPaths.all { it == path } && port.askedPaths.isNotEmpty())
                                        assertTrue("$case: opened only the device at the path now", port.openedDevices.all { it === atPathNow })
                                        if (refusedBeforeOpen || refusedBySize) {
                                            assertTrue(case, written is UsbFlasher.Result.DriveNotConfirmed)
                                            assertTrue(case, erased is UsbFlasher.EraseResult.Error && erased.driveNotConfirmed)
                                            assertTrue("$case: nothing written", !drive.isWritten(0))
                                            if (refusedBeforeOpen) assertEquals("$case: nothing opened", 0, port.opened)
                                        } else {
                                            assertTrue(case, written is UsbFlasher.Result.Success)
                                            assertTrue(case, !(erased is UsbFlasher.EraseResult.Error && erased.driveNotConfirmed))
                                        }
                                        cases++
                                    }
        assertEquals(296, cases)
    }

    @Test
    fun theSameDrivePluggedBackInIsNeverCalledAnotherDrive() {
        // Plugged back in, the drive has lost Bookmend's USB permission, so Android won't give its
        // serial: it reads as no serial. The words say what happened, the unplug.
        val drive = FakeMassStorage(65_536)
        val path = "/dev/bus/usb/004/007"
        val held = device(path)
        val grant = WriteGrant(held, DriveIdentity(path, 0x0781, 0x5583, "4C530001", drive.totalSectors * 512), UsbDetachLog.mark(path))
        UsbDetachLog.detached(path)
        val back = Port(drive) { DeviceNow(it, 0x0781, 0x5583, null) }
        val unplugged = context.getString(R.string.error_drive_unplugged_unwritten)
        assertEquals(UsbFlasher.Result.DriveNotConfirmed(unplugged), write(grant, back))
        assertEquals(UsbFlasher.EraseResult.Error(unplugged, driveNotConfirmed = true, failure = EraseFailure.UNPLUGGED), runBlocking { UsbFlasher(context, back, BytesSource(ByteArray(0), false)).eraseDevice(grant) {} })
    }

    @Test
    fun androidsUnplugBroadcastRetiresAGrant() {
        val held = device("/dev/bus/usb/003/004")
        val grant = WriteGrant(held)
        UsbDetachLog.listen(context)
        assertTrue(!grant.wasUnplugged())
        context.sendBroadcast(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, held))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(grant.wasUnplugged())
    }

    @Test
    fun anUnplugAtAnotherPathIsNotThisDrivesUnplug() {
        val held = device("/dev/bus/usb/003/010")
        // This port saw an unplug before the hold (a drive pulled and plugged in again), so it has
        // a history; only an unplug after the hold, at this port, counts.
        UsbDetachLog.detached("/dev/bus/usb/003/010")
        val grant = WriteGrant(held)
        UsbDetachLog.detached("/dev/bus/usb/003/011")
        UsbDetachLog.detached("/dev/bus/usb/003/01")
        assertTrue(!grant.wasUnplugged())
        UsbDetachLog.detached("/dev/bus/usb/003/010")
        assertTrue(grant.wasUnplugged())
    }
}

package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * Real drives that bend the rules, end to end through the write, the check and the erase: the
 * ones a mainstream operating system works with are written; the ones that would end in a drive
 * that starts nothing are refused, in words the screen can show.
 */
@RunWith(RobolectricTestRunner::class)
class DriveQuirksTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = diskImage(3 * 65536 + 700)

    private suspend fun flash(drive: FakeMassStorage): UsbFlasher.Result =
        UsbFlasher(context, FakeDriveConnector(drive), BytesSource(image, isZip = false))
            .flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("content://test/image"), onStep = {}, onProgress = {})

    private suspend fun erase(drive: FakeMassStorage): UsbFlasher.EraseResult =
        UsbFlasher(context, FakeDriveConnector(drive), BytesSource(ByteArray(0), false)).eraseDevice(WriteGrant(device)) {}

    private val verified = UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED)

    @Test
    fun aDriveThatEchoesTheWrongTagIsWrittenAndChecked() = runTest {
        // Linux keeps such drives on a quirk list (a Kingston DataTraveler among them).
        val drive = FakeMassStorage(4096).apply { statusTag = { 0 } }
        assertEquals(verified, flash(drive))
        assertArrayEquals(image, drive.read(0, image.size))
        assertEquals(UsbFlasher.EraseResult.Done, erase(drive))
    }

    @Test
    fun aDriveWithItsOwnStatusSignatureIsWrittenAndChecked() = runTest {
        val drive = FakeMassStorage(4096).apply { statusSignature = 0x73425355 } // "USBs"
        assertEquals(verified, flash(drive))
        assertArrayEquals(image, drive.read(0, image.size))
    }

    @Test
    fun aDriveWhoseSectorsArentFiveHundredTwelveBytesIsRefusedEverywhere() = runTest {
        val sectorWords = context.getString(R.string.error_drive_sector_size)
        val drive = FakeMassStorage(4096).apply { reportedBlockSize = 4096 }
        assertEquals(UsbFlasher.Result.WriteError(sectorWords), flash(drive))
        assertEquals("nothing written", 0L, drive.sectorsWritten)
        assertEquals(UsbFlasher.EraseResult.Error(sectorWords, failure = EraseFailure.SECTOR_SIZE), erase(drive))
        assertEquals("nothing erased", 0L, drive.sectorsWritten)
        val inspector = DriveInspector(FakeDriveConnector(drive), StandardTestDispatcher(testScheduler), sectorSizeMessage = sectorWords)
        assertEquals(DriveSize.Unusable(sectorWords), inspector.capacity(device))
    }

    @Test
    fun theCacheIsFlushedBeforeTheCheckAndBeforeTheEraseSaysDone() = runTest {
        val drive = FakeMassStorage(4096)
        assertEquals(verified, flash(drive))
        val lastWrite = drive.commands.indexOfLast { it.first == FakeMassStorage.OP_WRITE10 }
        val sync = drive.commands.indexOfFirst { it.first == FakeMassStorage.OP_SYNCHRONIZE_CACHE10 }
        val firstCheckRead = drive.commands.indexOfFirst { it.first == FakeMassStorage.OP_READ10 }
        assertTrue("flushed after the last write ($sync, $lastWrite)", sync > lastWrite)
        assertTrue("flushed before the check reads ($sync, $firstCheckRead)", sync < firstCheckRead)

        val erased = FakeMassStorage(65_536)
        assertEquals(UsbFlasher.EraseResult.Done, erase(erased))
        assertEquals(1, erased.syncs)
    }

    @Test
    fun aDriveWithoutTheFlushCommandStillSucceeds() = runTest {
        assertEquals(verified, flash(FakeMassStorage(4096).apply { sync = FakeMassStorage.Sync.UNSUPPORTED }))
        assertEquals(UsbFlasher.EraseResult.Done, erase(FakeMassStorage(65_536).apply { sync = FakeMassStorage.Sync.UNSUPPORTED }))
    }

    @Test
    fun aFailedFlushIsAFailedWrite() = runTest {
        assertEquals(
            UsbFlasher.Result.WriteError(context.getString(R.string.error_flush_failed)),
            flash(FakeMassStorage(4096).apply { sync = FakeMassStorage.Sync.FAILS })
        )
        assertEquals(
            UsbFlasher.EraseResult.Error(context.getString(R.string.error_erase_flush_failed), failure = EraseFailure.FLUSH, wipeBegan = true),
            erase(FakeMassStorage(65_536).apply { sync = FakeMassStorage.Sync.FAILS })
        )
    }

    @Test
    fun aDriveOverTwoTebibytesIsMeasuredAndErasedAtItsRealEnd() = runTest {
        val blocks = (1L shl 33) // 4 TiB of 512-byte blocks
        val drive = FakeMassStorage(blocks, fill = 0x55)
        val size = DriveInspector(FakeDriveConnector(drive), StandardTestDispatcher(testScheduler), sectorSizeMessage = "").capacity(device)
        assertEquals(DriveSize.Known(blocks * 512), size)
        assertEquals(UsbFlasher.EraseResult.Done, erase(drive))
        assertTrue("the last block is wiped", drive.read(blocks - 1, 512).all { it == 0.toByte() })
        assertTrue("the tail is written with the 16-byte command", drive.commands.any { it.first == FakeMassStorage.OP_WRITE16 })
    }

    @Test
    fun aDriveThatClaimsASizeNoDriveHasHasNoSize() = runTest {
        // A drive that lies with a huge last block: no size is shown, so no sheet can open with it.
        val drive = FakeMassStorage(4096).apply { reportedBlocksOffset = (1L shl 50) }
        val size = DriveInspector(FakeDriveConnector(drive), StandardTestDispatcher(testScheduler), sectorSizeMessage = "").capacity(device)
        assertEquals(DriveSize.Unknown, size)
    }

    @Test
    fun aDriveThatReportsOneBlockShortIsStillLeftEmpty() = runTest {
        val drive = FakeMassStorage(65_536, fill = 0x55).apply { reportedBlocksOffset = -1 }
        assertEquals(UsbFlasher.EraseResult.Done, erase(drive))
        assertTrue("block 0 (the partition table) is zeros", drive.read(0, 512).all { it == 0.toByte() })
        assertTrue("the block it didn't report is left as it was", drive.read(65_535, 512).all { it == 0x55.toByte() })
        assertTrue("the block before it is wiped", drive.read(65_534, 512).all { it == 0.toByte() })
    }

    @Test
    fun anEraseThatDidntStickIsNotCalledEmpty() = runTest {
        // Worn flash that passes every write and keeps none of them.
        val drive = FakeMassStorage(65_536, fill = 0x55).apply { dropWrites = true }
        assertEquals(UsbFlasher.EraseResult.Error(context.getString(R.string.error_erase_failed), wipeBegan = true), erase(drive))
    }
}

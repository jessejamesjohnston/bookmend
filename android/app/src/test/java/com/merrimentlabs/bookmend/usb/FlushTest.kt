package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage.Sync
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * The cache flush after a write, against every answer a drive gives it. A complete, correct
 * write is never failed by the flush; only a medium or hardware error on it fails the write, in
 * words that say so; and after that, Try again works on the same drive without a replug.
 */
@RunWith(RobolectricTestRunner::class)
class FlushTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val image = diskImage(3 * 65536 + 700)
    private val verified = UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED)

    private suspend fun flash(drive: FakeMassStorage, steps: MutableList<String> = mutableListOf()): UsbFlasher.Result =
        UsbFlasher(context, FakeDriveConnector(drive), BytesSource(image, isZip = false))
            .flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("content://test/image"), onStep = { steps += it }, onProgress = {})

    private suspend fun erase(drive: FakeMassStorage): UsbFlasher.EraseResult =
        UsbFlasher(context, FakeDriveConnector(drive), BytesSource(ByteArray(0), false)).eraseDevice(WriteGrant(device)) {}

    private fun drive(answer: Sync, blocks: Long = 4096) = FakeMassStorage(blocks).apply { sync = answer; syncDelayMs = 30_000 }

    @Test
    fun aFlushTheDriveDoesntSupportOrDoesntApplyIsAFinishedWrite() = runTest {
        for (answer in listOf(Sync.FLUSHES, Sync.UNSUPPORTED, Sync.UNSUPPORTED_SHORT_SENSE, Sync.NO_SENSE)) {
            val drive = drive(answer)
            assertEquals("$answer", verified, flash(drive))
            assertArrayEquals("$answer", image, drive.read(0, image.size))
            assertEquals("$answer erase", UsbFlasher.EraseResult.Done, erase(drive(answer, 65_536)))
        }
    }

    @Test
    fun aFlushThatDidntCompleteIsSentOnceMoreAndThenConfirmed() = runTest {
        // A stall (reset, then again), UNIT ATTENTION (the command wasn't run), and a flush that
        // never reached the drive: each is asked once more, and the second answer confirms.
        for (setUp in listOf<FakeMassStorage.() -> Unit>({ sync = Sync.STALLS; syncAnswersLeft = 1 }, { sync = Sync.UNIT_ATTENTION; syncAnswersLeft = 1 }, { syncCommandsLost = 1 })) {
            val drive = FakeMassStorage(4096).apply(setUp)
            assertEquals(verified, flash(drive))
            assertArrayEquals(image, drive.read(0, image.size))
            assertEquals(UsbFlasher.EraseResult.Done, erase(FakeMassStorage(65_536).apply(setUp)))
        }
    }

    @Test
    fun aFlushNeverConfirmedEndsWithoutClaimingTheDriveSavedIt() = runTest {
        val unconfirmed = UsbFlasher.Result.Success(UsbFlasher.Verification.WRITE_VERIFIED, flushConfirmed = false)
        for (setUp in listOf<FakeMassStorage.() -> Unit>({ sync = Sync.STALLS }, { sync = Sync.UNIT_ATTENTION }, { sync = Sync.UNREADABLE_SENSE }, { sync = Sync.SLOW; syncDelayMs = 90_000 }, { syncCommandsLost = 2 })) {
            val drive = FakeMassStorage(4096).apply(setUp)
            assertEquals(unconfirmed, flash(drive))
            assertArrayEquals("the read-back matched", image, drive.read(0, image.size))
            assertEquals(UsbFlasher.EraseResult.DoneUnconfirmed, erase(FakeMassStorage(65_536).apply(setUp)))
        }
    }

    @Test
    fun aDriveThatSaysTheFlushIsUnsupportedIsAskedOnce() = runTest {
        val drive = drive(Sync.UNSUPPORTED)
        assertEquals(verified, flash(drive))
        assertEquals(1, drive.syncs)
    }

    @Test
    fun aFlushThatTakesThirtySecondsIsWaitedFor() = runTest {
        assertEquals(verified, flash(drive(Sync.SLOW)))
        assertEquals(UsbFlasher.EraseResult.Done, erase(drive(Sync.SLOW, 65_536)))
    }

    @Test
    fun aMediumOrHardwareErrorOnTheFlushFailsTheWriteInWordsThatSaySo() = runTest {
        for (answer in listOf(Sync.FAILS, Sync.HARDWARE_ERROR, Sync.DESCRIPTOR_FAILURE)) {
            assertEquals("$answer", UsbFlasher.Result.WriteError(context.getString(R.string.error_flush_failed)), flash(drive(answer)))
            assertEquals("$answer", UsbFlasher.EraseResult.Error(context.getString(R.string.error_erase_flush_failed), failure = EraseFailure.FLUSH, wipeBegan = true), erase(drive(answer, 65_536)))
        }
    }

    @Test
    fun afterAFailedFlushTryAgainWorksWithoutAReplug() = runTest {
        val drive = drive(Sync.FAILS).apply { syncAnswersLeft = 1 }
        assertEquals(UsbFlasher.Result.WriteError(context.getString(R.string.error_flush_failed)), flash(drive))
        assertEquals("Try again, same drive, same pipes", verified, flash(drive))
        val stalled = drive(Sync.STALLS).apply { syncAnswersLeft = 1 }
        assertEquals("reset, asked again, confirmed", verified, flash(stalled))
        assertEquals(verified, flash(stalled))
    }

    @Test
    fun aSlowFlushSaysTheWriteIsFinishingAndAFastOneDoesnt() = runTest {
        val finishing = context.getString(R.string.step_finishing_write)
        val slow = mutableListOf<String>()
        val result = UsbFlasher(context, FakeDriveConnector(FakeMassStorage(4096).apply { syncSleepMs = 500 }), BytesSource(image, isZip = false), finishingNoteAfterMs = 50)
            .flashImageToUsb(WriteGrant(device), ImageToWrite.LocalFile("content://test/image"), onStep = { slow += it }, onProgress = {})
        assertEquals(verified, result)
        assertEquals("said once, between the write and the check", 1, slow.count { it == finishing })
        assertEquals(context.getString(R.string.step_verifying), slow.last())

        val fast = mutableListOf<String>()
        assertEquals(verified, flash(FakeMassStorage(4096), fast))
        assertTrue("not for a flush that ends at once", finishing !in fast)
    }
}

package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.app.Application
import android.hardware.usb.UsbDevice
import androidx.test.core.app.ApplicationProvider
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

/** When the drive never confirmed it finished saving, the done screens say only what is known. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UnconfirmedFlushWordsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val screens = FlashViewModels(app)
    private fun s(id: Int) = app.getString(id)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/008/001")
    }

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() {
        screens.leaveAll()
        Dispatchers.resetMain()
    }

    private fun writeTo(drive: FakeMassStorage): FlashUiState {
        val image = diskImage(100_000)
        val vm = screens.make(FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://t/r.bin"), DeviceFamily.CHROMEBOOK, null),
            UsbFlasher(app, FakeDriveConnector(drive), BytesSource(image, false)))
        vm.start()
        return runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } }
    }

    @Test
    fun theWriteSaysToWaitBeforeUnplugging() {
        val state = writeTo(FakeMassStorage(4096).apply { sync = FakeMassStorage.Sync.STALLS })
        assertFalse(state.hasError)
        assertTrue(state.stepText, state.stepText.endsWith(s(R.string.flash_saved_unconfirmed)))
        // A picked file's single-sentence done message gets its full stop before the next sentence.
        assertEquals(s(R.string.flash_success_file) + ". " + s(R.string.flash_saved_unconfirmed), state.stepText)
        assertFalse("a confirmed flush says nothing more", writeTo(FakeMassStorage(4096)).stepText.contains(s(R.string.flash_saved_unconfirmed)))
    }

    @Test
    fun theEraseSaysToWaitBeforeUnplugging() {
        val vm = EraseViewModel(app, WriteGrant(device), UsbFlasher(app, FakeDriveConnector(FakeMassStorage(65_536).apply { sync = FakeMassStorage.Sync.UNIT_ATTENTION }), BytesSource(ByteArray(0), false)))
        vm.start()
        val state = runBlocking { withTimeout(10_000) { vm.uiState.first { it.isFinished } } }
        assertFalse(state.hasError)
        assertEquals(s(R.string.erase_success_detail_unconfirmed), state.detailText)
    }
}

package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.DriveConnector
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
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

/** The standalone erase flow's finished states, against a simulated drive. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EraseViewModelTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private fun finished(connector: DriveConnector): EraseUiState = runBlocking {
        val vm = EraseViewModel(app, WriteGrant(device), UsbFlasher(app, connector, BytesSource(ByteArray(0), false)))
        vm.start()
        withTimeout(10_000) { vm.uiState.first { it.isFinished } }
    }

    @Test
    fun aFailedEraseShowsTheAppsSentenceWithNoPrefix() {
        val state = finished(FakeDriveConnector(FakeMassStorage(4096).apply { failWriteAtLba = 0 }))
        assertTrue(state.hasError)
        assertEquals(app.getString(R.string.error_erase_failed), state.stepText)
    }

    @Test
    fun anUnexpectedFailureNeverShowsTheException() {
        val state = finished { throw IllegalStateException("SECRET-MARKER-7f3a") }
        assertTrue(state.hasError)
        assertFalse(state.stepText, "SECRET-MARKER-7f3a" in state.stepText)
    }
}

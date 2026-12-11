package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.EraseScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * The standalone erase ends on its own: its result line is a live region, so a screen reader says
 * "erased" or "couldn't erase" when it arrives, as it does for a write's result.
 */
@RunWith(RobolectricTestRunner::class)
class EraseAnnouncedTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }

    /** Runs the erase to its end and returns how the line saying [text], its result, is announced. */
    private fun eraseThenLiveRegionOf(text: String, flasher: (android.app.Application) -> UsbFlasher): LiveRegionMode? {
        compose.setContent { BookmendTheme { Surface { EraseScreen({ WriteGrant(device) }, onFinish = {}, flasher = flasher) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)
    }

    @Test
    fun aFinishedEraseIsAnnounced() {
        val live = eraseThenLiveRegionOf(context.getString(R.string.erase_success)) { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(65_536)), BytesSource(ByteArray(0), false)) }
        assertEquals(LiveRegionMode.Polite, live)
    }

    @Test
    fun anEraseThatFailedIsAnnounced() {
        val live = eraseThenLiveRegionOf("The drive couldn't be opened") { app -> UsbFlasher(app, { Claim.Failed("The drive couldn't be opened") }, BytesSource(ByteArray(0), false)) }
        assertEquals(LiveRegionMode.Polite, live)
    }
}

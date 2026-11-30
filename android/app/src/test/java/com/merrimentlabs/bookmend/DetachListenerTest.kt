package com.merrimentlabs.bookmend

import com.merrimentlabs.bookmend.usb.WriteGrant
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper

/**
 * The app hears Android's unplug broadcast for as long as a write permission can live: from the
 * activity's start, through rotation and a rebuilt screen. Nothing in this test listens itself;
 * MainActivity does.
 */
@RunWith(RobolectricTestRunner::class)
class DetachListenerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun device(path: String): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", path)
    }

    private fun unplug(device: UsbDevice) {
        context.sendBroadcast(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, device))
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun theActivityListensForUnplugsThroughRotationAndRebuilds() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val first = device("/dev/bus/usb/006/001")
            val grant = WriteGrant(first)
            unplug(first)
            assertTrue("heard while the activity runs", grant.wasUnplugged())

            // A permission made before a rotation is still retired by an unplug after it.
            val second = device("/dev/bus/usb/006/002")
            val kept = WriteGrant(second)
            scenario.recreate()
            assertFalse(kept.wasUnplugged())
            unplug(second)
            assertTrue("heard after a rotation", kept.wasUnplugged())

            // And again after the screen is rebuilt a second time.
            val third = device("/dev/bus/usb/006/003")
            val later = WriteGrant(third)
            scenario.recreate()
            unplug(third)
            assertTrue("heard after a second rebuild", later.wasUnplugged())
        }
    }
}

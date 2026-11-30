package com.merrimentlabs.bookmend.ui

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * The dwell-click setting isn't public, so a device may refuse to say. The drive step is drawn
 * with it, so a refusal must never crash it; it falls back to the button and dialog.
 */
@RunWith(RobolectricTestRunner::class)
class TouchAdaptationRefusedTest {

    /** A device that refuses reads of hidden settings, as Android can for settings that aren't public. */
    @Implements(Settings.Secure::class)
    class RefusingSecure {
        companion object {
            @JvmStatic
            @Implementation
            fun getInt(resolver: ContentResolver, name: String, def: Int): Int =
                if (name == "accessibility_autoclick_enabled") throw SecurityException("Settings key: <$name> is not readable") else def
        }
    }

    @Test
    @Config(shadows = [RefusingSecure::class])
    fun aDeviceThatWontSayGetsTheButtonAndDialogInsteadOfACrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("a refused read counts as adapted: the safe confirm", TouchAdaptation.read(context))
    }
}

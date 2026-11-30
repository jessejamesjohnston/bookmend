package com.merrimentlabs.bookmend.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The write sheet says Android will ask about notifications exactly when Android will. */
@RunWith(RobolectricTestRunner::class)
class NotificationAskTest {

    @Test
    fun theSentenceShowsOnlyWhenAndroidWillAsk() {
        // (sdk, granted, asked before, rationale) to "Android will ask".
        val table = listOf(
            listOf(33, false, false, false) to true, // never asked
            listOf(33, false, true, true) to true, // refused once: Android asks again
            listOf(33, false, true, false) to false, // refused for good: Android asks nothing
            listOf(33, true, true, false) to false, // allowed
            listOf(37, false, false, false) to true,
            listOf(32, false, false, false) to false, // no runtime permission before Android 13
        )
        for ((row, expected) in table) {
            val (sdk, granted, asked, rationale) = row
            assertEquals("$row", expected, NotificationAsk.androidWillAsk(sdk as Int, granted as Boolean, asked as Boolean, rationale as Boolean))
        }
    }

    @Test
    fun askingIsRemembered() {
        val context: Context = ApplicationProvider.getApplicationContext()
        assertFalse(NotificationAsk.askedBefore(context))
        NotificationAsk.recordAsked(context)
        assertTrue(NotificationAsk.askedBefore(context))
    }
}

package com.merrimentlabs.bookmend.ui

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Whether Android will ask about notifications, for the write sheet and the updates row: "refused
 * for good" comes from Android's answer to the app's own request, never from a guess.
 */
@RunWith(RobolectricTestRunner::class)
class NotificationAskTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun androidAsksUnlessGrantedOrRefusedForGood() {
        assertTrue("never asked", NotificationAsk.willAsk(33, granted = false, refusedForGood = false))
        assertTrue(NotificationAsk.willAsk(37, granted = false, refusedForGood = false))
        assertFalse("allowed", NotificationAsk.willAsk(33, granted = true, refusedForGood = false))
        assertFalse("refused for good", NotificationAsk.willAsk(33, granted = false, refusedForGood = true))
        assertFalse("nothing to ask before Android 13", NotificationAsk.willAsk(32, granted = false, refusedForGood = false))
    }

    @Test
    fun refusedForGoodIsReadFromTheAnswer() {
        // (granted, rationale before, rationale after, asked before) to "refused for good".
        val table = listOf(
            listOf(false, false, true, false) to false, // the first "Don't allow": Android asks again
            listOf(false, true, false, true) to true, // the second "Don't allow"
            listOf(false, false, false, true) to true, // asked before, and Android answered without a dialog
            listOf(false, false, false, false) to false, // the first question dismissed with Back
            listOf(false, true, true, true) to false, // refused, and Android still offers to ask
            listOf(true, true, false, true) to false, // allowed
        )
        for ((row, expected) in table) {
            val (granted, before, after, asked) = row
            assertEquals("$row", expected, NotificationAsk.refusedForGood(granted, before, after, asked))
        }
    }

    @Test
    fun aDismissedQuestionIsAskedAgainAndASecondAnswerWithoutADialogIsForGood() {
        assertTrue("never asked", NotificationAsk.androidWillAsk(context))
        NotificationAsk.beforeAsk(context)
        NotificationAsk.recordAnswer(context, granted = false)
        assertTrue("dismissed with Back: Android still asks", NotificationAsk.androidWillAsk(context))
        NotificationAsk.beforeAsk(context)
        NotificationAsk.recordAnswer(context, granted = false)
        assertFalse("answered without a dialog after asking before", NotificationAsk.androidWillAsk(context))
    }

    @Test
    fun allowedThenTakenBackAndroidAsksAgain() {
        repeat(2) { NotificationAsk.beforeAsk(context); NotificationAsk.recordAnswer(context, granted = false) }
        assertFalse(NotificationAsk.androidWillAsk(context))
        // Allowed later in Android's Settings, then taken back (or reset for an unused app).
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse("allowed", NotificationAsk.androidWillAsk(context))
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue("the old refusal was cleared once it was allowed", NotificationAsk.androidWillAsk(context))
    }

    @Test
    fun askingIsRemembered() {
        assertFalse(NotificationAsk.askedBefore(context))
        NotificationAsk.beforeAsk(context)
        assertTrue(NotificationAsk.askedBefore(context))
    }

    @Test
    fun beforeAndroid13AndroidNeverAsks() = onAndroid12 {
        assertFalse(NotificationAsk.androidWillAsk(context))
    }
}

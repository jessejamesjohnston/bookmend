package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.FlashNotificationController
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Each sentence on the write screen and in its notification is true in every state it shows in. */
@RunWith(RobolectricTestRunner::class)
class TrueWordsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun theNotificationNamesWhatIsHappening() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val controller = FlashNotificationController(context, "a drive").apply { createChannel(); startKeepAlive() }
        val words = mapOf(
            FlashNotificationController.Phase.FLASHING to "written",
            FlashNotificationController.Phase.VERIFYING to "checked",
            FlashNotificationController.Phase.ERASING to "erased",
        )
        for ((phase, word) in words) {
            controller.postProgress(0.42f, phase)
            val text = shadowOf(manager).allNotifications.last().extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            assertTrue("$phase: $text", text.endsWith(word))
            assertTrue("$phase: $text", text.startsWith("42"))
        }
        controller.stopKeepAlive()
    }

    @Test
    fun stopHasOneNameEverywhere() {
        assertEquals(s(R.string.flash_cancel_and_reset), s(R.string.flash_stop_confirm))
        assertTrue(s(R.string.flash_stop_title), s(R.string.flash_stop_title).startsWith(s(R.string.flash_stop_confirm)))
    }

    @Test
    fun theSuggestedDriveSizeReadsRightForEverySize() {
        // "a 8 GB drive" is wrong; the sentence has to work for 8 as well as 16 and 32.
        for (gb in listOf(4, 8, 16, 32, 64, 128)) {
            val line = s(R.string.drive_requirement, "7.9 GB", "$gb GB")
            assertFalse(line, Regex("\\ba $gb\\b").containsMatchIn(line))
            assertFalse(line, Regex("\\ban $gb\\b").containsMatchIn(line))
        }
    }

    @Test
    fun aRefusedFileSaysWhatToPickInstead() {
        // An error says what happened in the person's terms, then what to do.
        for (id in listOf(R.string.error_not_recovery_image, R.string.error_image_too_small, R.string.error_invalid_zip)) {
            val line = s(id)
            assertTrue(line, listOf("isn't a recovery image", "too small", "Couldn't find").any { it in line })
            assertTrue(line, "Choose" in line)
        }
    }

    @Test
    fun aSizeNeverBreaksFromItsUnit() {
        // A line break between "8" and "GB" reads as two facts. Each size on the first screen and in
        // the file refusals keeps its unit with a no-break space.
        for (id in listOf(R.string.welcome_need_drive, R.string.welcome_need_network, R.string.error_image_too_small)) {
            val line = s(id)
            assertFalse(line, Regex("\\d GB").containsMatchIn(line))
        }
    }

    @Test
    fun theEraseNoteIsTrueFromItsFirstPercent() {
        // Shown whenever Back arrives during an erase, from 1%: it can't say the erase is almost
        // done, or explain a stop the screen doesn't offer.
        val line = s(R.string.erase_back_waits)
        assertFalse(line, "finishing" in line)
        assertFalse(line, "stopping" in line.lowercase())
    }

    @Test
    fun theZipRefusalIsTrueWhenTheImageIsOnlyFarIn() {
        // Refused also when the image isn't among the first entries: such a zip may hold one.
        val line = s(R.string.error_invalid_zip)
        assertFalse(line, "doesn't hold" in line)
        assertTrue(line, "Choose" in line)
    }

    @Test
    fun theStopQuestionIsTrueForAPickedFile() {
        // The same dialog stops a download and a write from a picked file, which has no download.
        assertFalse(s(R.string.flash_stop_body), "download" in s(R.string.flash_stop_body))
    }
}

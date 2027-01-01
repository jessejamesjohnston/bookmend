package com.merrimentlabs.bookmend.ui

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.StopWritingDialog
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every sheet and dialog says its sentences in the Body style: no sentence is demoted to a smaller
 * size; a secondary one is Body in the muted color. Buttons that sit together have labels of one
 * size.
 */
@RunWith(RobolectricTestRunner::class)
class DialogTextTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
    private lateinit var body: TextStyle
    private lateinit var label: TextStyle

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { body = MaterialTheme.typography.bodyLarge; label = MaterialTheme.typography.labelLarge; content() } }
    }

    private fun style(text: String): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        // The hold button draws its label twice, once for each color it crosses.
        compose.onAllNodesWithText(text, useUnmergedTree = true).onFirst().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style
    }

    private fun assertBody(text: String) {
        val style = style(text)
        assertEquals(text, body.fontSize, style.fontSize)
        assertEquals(text, body.lineHeight, style.lineHeight)
    }

    @Test
    fun theWriteSheetSaysBothSentencesInOneSize() {
        show { DrivePicker(listOf(drive), null, "HP Googlebook 14", false, "c", false, {}, {}, {}, {}, asksForNotifications = true) }
        assertBody(s(R.string.drive_confirm_body, "HP Googlebook 14"))
        assertBody(s(R.string.drive_confirm_notifications))
        // The hold and Cancel sit together: one label size.
        assertEquals(label.fontSize, style(s(R.string.drive_confirm_hold)).fontSize)
        assertEquals(label.fontSize, style(s(R.string.drive_cancel)).fontSize)
    }

    @Test
    fun theAdaptedSheetsButtonAndCancelShareALabelSize() {
        show { DrivePicker(listOf(drive), null, "HP Googlebook 14", false, "c", false, {}, {}, {}, {}, touchAdapted = true) }
        assertEquals(label.fontSize, style(s(R.string.drive_confirm_action)).fontSize)
        assertEquals(label.fontSize, style(s(R.string.drive_cancel)).fontSize)
    }

    @Test
    fun theEraseSheetUsesTheSameSize() {
        show { DrivePicker(listOf(drive), null, null, true, "c", false, {}, {}, {}, {}) }
        assertBody(s(R.string.drive_confirm_body_erase))
    }

    @Test
    fun theFileSheetUsesTheSameSize() {
        show { DrivePicker(listOf(drive), null, null, false, "c", false, {}, {}, {}, {}) }
        assertBody(s(R.string.drive_confirm_body_file))
    }

    @Test
    fun thePermissionDialogUsesTheSameSize() {
        show { DrivePicker(listOf(drive), null, null, false, null, true, {}, {}, {}, {}) }
        assertBody(s(R.string.permission_denied_usb))
    }

    @Test
    fun theStopDialogUsesTheSameSize() {
        show { StopWritingDialog({}, {}) }
        assertBody(s(R.string.flash_stop_body))
    }
}

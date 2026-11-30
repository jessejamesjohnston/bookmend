package com.merrimentlabs.bookmend.ui.screens

import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A person with only a keyboard can finish the wizard: Tab reaches each
 * control, Enter and Space act on it, and the erase still asks for a
 * deliberate hold rather than a single key press.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class KeyboardTest {

    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun show(content: @Composable () -> Unit) = compose.setContent { BookmendTheme() { Surface { content() } } }

    private var confirmed = 0

    private fun showHoldButton() = show {
        HoldToConfirmButton(label = "Hold to erase", holdingLabel = "Holding…", onConfirm = { confirmed++ })
    }

    private fun tabToTheButton() {
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNode(isFocused()).assertExists()
        compose.onNodeWithText("Hold to erase").assertExists()
    }

    @Test
    fun tabReachesTheHoldButtonAndHoldingEnterConfirms() {
        showHoldButton()
        tabToTheButton()
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Enter) }
        assertEquals(1, confirmed)
    }

    @Test
    fun aFinishedHoldConfirmsOnceHoweverTheKeyKeepsGoing() {
        showHoldButton()
        tabToTheButton()
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Enter) }
        // A held key repeats, and a second press may follow before the screen moves on.
        repeat(3) {
            compose.onNode(isFocused()).performKeyInput { keyDown(Key.Enter) }
            compose.mainClock.advanceTimeBy(1_500)
            compose.onNode(isFocused()).performKeyInput { keyUp(Key.Enter) }
        }
        assertEquals(1, confirmed)
    }

    @Test
    fun holdingSpaceConfirmsToo() {
        showHoldButton()
        tabToTheButton()
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Spacebar) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Spacebar) }
        assertEquals(1, confirmed)
    }

    @Test
    fun aQuickKeyPressDoesNotErase() {
        showHoldButton()
        tabToTheButton()
        // Drive the clock by hand: left to itself, the test clock would run the fill to the end.
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Enter) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Spacebar) }
        compose.mainClock.advanceTimeBy(100)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(0, confirmed)
    }

    @Test
    fun stoppingAWriteAsksFirstWithCancelFocused() {
        var stopped = 0
        var canceled = 0
        show { StopWritingDialog(onStop = { stopped++ }, onCancel = { canceled++ }) }
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertExists()
        compose.onNode(isFocused() and hasText(s(R.string.drive_cancel))).assertExists()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }
        assertEquals(0, stopped)
        assertEquals(1, canceled)
    }

    @Test
    fun escapeClosesTheStopDialogAsCancel() {
        var stopped = 0
        var canceled = 0
        show { StopWritingDialog(onStop = { stopped++ }, onCancel = { canceled++ }) }
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertEquals(0, stopped)
        assertEquals(1, canceled)
    }

    @Test
    fun escapeClosesTheEraseSheet() {
        var dismissed = 0
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, "Acer Chromebook 514", false, "c", false, {}, { confirmed++ }, { dismissed++ }, {}) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.drive_confirm_hold)).fetchSemanticsNodes().isNotEmpty() }
        val hold = s(R.string.drive_confirm_hold)
        repeat(4) {
            if (compose.onAllNodes(isFocused() and hasText(hold)).fetchSemanticsNodes().isEmpty()) {
                compose.onAllNodes(isRoot()).let { roots -> roots[roots.fetchSemanticsNodes().size - 1] }.performKeyInput { pressKey(Key.Tab) }
            }
        }
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertEquals(0, confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun theEraseSheetOpensWithCancelFocusedAndEscapeClosesItAtOnce() {
        var dismissed = 0
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, "Acer Chromebook 514", false, "c", false, {}, { confirmed++ }, { dismissed++ }, {}) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.drive_confirm_hold)).fetchSemanticsNodes().isNotEmpty() }
        // The safe choice has focus as the sheet opens, so Enter by habit erases nothing.
        compose.waitUntil(5_000) { compose.onAllNodes(isFocused() and hasText(s(R.string.drive_cancel))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertEquals(0, confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun theEraseSheetIsReachableByKeyboard() {
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, "Acer Chromebook 514", false, "c", false, {}, { confirmed++ }, {}, {}) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.drive_confirm_hold)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.drive_confirm_hold)).assertExists()
        // The sheet is its own window: Tab within it until the hold button has focus.
        val hold = s(R.string.drive_confirm_hold)
        repeat(4) {
            if (compose.onAllNodes(isFocused() and hasText(hold)).fetchSemanticsNodes().isEmpty()) {
                compose.onAllNodes(isRoot()).let { roots -> roots[roots.fetchSemanticsNodes().size - 1] }.performKeyInput { pressKey(Key.Tab) }
            }
        }
        compose.onNode(isFocused() and hasText(hold)).assertExists()
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Enter) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Enter) }
        assertEquals(1, confirmed)
    }
}

package com.merrimentlabs.bookmend.ui.screens

import android.content.Context
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowViewRootImpl
import org.robolectric.util.ReflectionHelpers

/**
 * The hold that guards an erase confirms only while the key or the pointer is still down on the
 * button, with the button focused (for a key) and its window in front. Every other way a hold can
 * end is here, and none of them erases: focus moves off the button, the window stops being in
 * front, the pointer slides off, or the button leaves the screen (the sheet closes, the drive is
 * unplugged, a touch-adapting service turns on). The button has no disabled state: where it can't
 * be used it isn't shown.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class HoldEndsEarlyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun show(content: @Composable () -> Unit) = compose.setContent { BookmendTheme { Surface { content() } } }

    private var confirmed = 0
    private var buttonShown by mutableStateOf(true)

    /** The hold button above a second control, as in the sheet, in a window with room below both. */
    private fun showHoldButtonAboveCancel() = show {
        Column(Modifier.fillMaxSize()) {
            if (buttonShown) HoldToConfirmButton(label = "Hold to erase", holdingLabel = "Holding", onConfirm = { confirmed++ })
            TextButton(onClick = {}) { Text("Cancel") }
        }
    }

    /** Tab to the hold button, hold Space on it, and let part of the hold pass. The clock is the test's from here. */
    private fun holdSpaceForAWhile() {
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNode(isFocused() and hasText("Hold to erase")).assertExists()
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Spacebar) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Holding").assertExists()
    }

    /** Lets far more than a whole hold pass. */
    private fun waitOutAWholeHold() = compose.mainClock.advanceTimeBy(3_000)

    /** Tells a window whether it is in front, the way Android tells the app: through the window's view root. */
    private fun tellWindow(decor: View, inFront: Boolean) {
        compose.runOnUiThread {
            val root = ReflectionHelpers.callInstanceMethod<Any>(decor, "getViewRootImpl")
            Shadow.extract<ShadowViewRootImpl>(root).callWindowFocusChanged(inFront)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(inFront, decor.hasWindowFocus())
    }

    /** The window stops being in front; no key release is delivered. */
    private fun windowLosesFocus(decor: View = compose.activity.window.decorView) {
        assertTrue("the window starts in front", decor.hasWindowFocus())
        tellWindow(decor, inFront = false)
    }

    @Test
    fun movingFocusOffTheButtonMidHoldNeverConfirms() {
        showHoldButtonAboveCancel()
        holdSpaceForAWhile()
        // Tab while Space is still down: focus moves to Cancel, and the release lands there.
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Tab) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNode(isFocused() and hasText("Cancel")).assertExists()
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Spacebar) }
        waitOutAWholeHold()
        assertEquals(0, confirmed)
        compose.onNodeWithText("Hold to erase").assertExists()
    }

    @Test
    fun theWindowLosingFocusMidKeyHoldNeverConfirms() {
        showHoldButtonAboveCancel()
        holdSpaceForAWhile()
        windowLosesFocus()
        waitOutAWholeHold()
        assertEquals(0, confirmed)
    }

    @Test
    fun theWindowLosingFocusMidTouchHoldNeverConfirms() {
        showHoldButtonAboveCancel()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Hold to erase").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Holding").assertExists()
        windowLosesFocus()
        waitOutAWholeHold()
        assertEquals(0, confirmed)
    }

    @Test
    fun slidingThePointerOffTheButtonMidHoldNeverConfirms() {
        showHoldButtonAboveCancel()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Hold to erase").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Holding").performTouchInput { moveTo(bottomCenter + Offset(0f, 200f)) }
        waitOutAWholeHold()
        assertEquals(0, confirmed)
    }

    @Test
    fun theButtonLeavingTheScreenMidHoldNeverConfirms() {
        showHoldButtonAboveCancel()
        holdSpaceForAWhile()
        buttonShown = false
        waitOutAWholeHold()
        assertEquals(0, confirmed)
        compose.onNodeWithText("Holding").assertDoesNotExist()
    }

    @Test
    fun aHoldStartedRightAfterAnotherGetsNoCreditForIt() {
        showHoldButtonAboveCancel()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Hold to erase").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Holding").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(50)
        compose.onNodeWithText("Holding").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("a second press of a second is not a whole hold", 0, confirmed)
        compose.mainClock.advanceTimeBy(400)
        assertEquals(1, confirmed)
    }

    @Test
    fun anotherDriveUnderTheSheetStartsItsConfirmationOver() {
        touchAdapted = true
        drives = listOf(drive, drive.copy(id = "d", name = "Second Drive"))
        show { DrivePicker(drives, null, "Example Laptop 14", false, confirming, false, {}, { confirmed++ }, { dismissed++ }, {}, touchAdapted = true) }
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, "Example Drive (64 GB)"), substring = true).assertExists()
        confirming = "d"
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, "Second Drive (64 GB)"), substring = true).assertDoesNotExist()
        assertEquals(0, confirmed)
    }

    private var confirming by mutableStateOf("c")
    private val drive = DriveItem("c", "Example Drive", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
    private var drives by mutableStateOf(listOf(drive))
    private var touchAdapted by mutableStateOf(false)
    private var dismissed = 0
    private val hold get() = s(R.string.drive_confirm_hold)

    /** The drive step with its sheet open over [drive], as after a tap on the drive's card. */
    private fun showTheSheet() {
        show { DrivePicker(drives, null, "Example Laptop 14", false, "c", false, {}, { confirmed++ }, { dismissed++ }, {}, touchAdapted = touchAdapted) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(hold).fetchSemanticsNodes().isNotEmpty() }
        // Cancel takes focus as the sheet opens.
        compose.waitUntil(5_000) { compose.onAllNodes(isFocused() and hasText(s(R.string.drive_cancel))).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The sheet is its own window: keys go to its root. */
    private fun sheetKeys(keys: androidx.compose.ui.test.KeyInjectionScope.() -> Unit) =
        compose.onAllNodes(isRoot()).let { roots -> roots[roots.fetchSemanticsNodes().size - 1] }.performKeyInput(keys)

    /** In the sheet: Tab to the hold button, hold Space on it, and let part of the hold pass. */
    private fun holdSpaceInTheSheetForAWhile() {
        repeat(4) {
            if (compose.onAllNodes(isFocused() and hasText(hold)).fetchSemanticsNodes().isEmpty()) sheetKeys { pressKey(Key.Tab) }
        }
        compose.onNode(isFocused() and hasText(hold)).assertExists()
        compose.mainClock.autoAdvance = false
        sheetKeys { keyDown(Key.Spacebar) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText(s(R.string.drive_confirm_holding)).assertExists()
    }

    @Test
    fun inTheSheetTabbingToCancelMidHoldNeverConfirms() {
        showTheSheet()
        holdSpaceInTheSheetForAWhile()
        sheetKeys { pressKey(Key.Tab) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNode(isFocused() and hasText(s(R.string.drive_cancel))).assertExists()
        sheetKeys { keyUp(Key.Spacebar) }
        waitOutAWholeHold()
        assertEquals(0, confirmed)
    }

    @Test
    fun inTheSheetTheWindowLosingFocusMidHoldNeverConfirms() {
        showTheSheet()
        // The sheet's own window, not the activity's behind it. Robolectric opens it without ever
        // telling it that it is in front, as a device does, so the test says so first.
        val sheetRoot = compose.onAllNodes(isRoot()).let { roots -> roots[roots.fetchSemanticsNodes().size - 1] }.fetchSemanticsNode().root
        val sheetWindow = (sheetRoot as ViewRootForTest).view.rootView
        tellWindow(sheetWindow, inFront = true)
        holdSpaceInTheSheetForAWhile()
        windowLosesFocus(sheetWindow)
        waitOutAWholeHold()
        assertEquals(0, confirmed)
    }

    @Test
    fun theDriveBeingUnpluggedMidHoldClosesTheSheetAndNeverConfirms() {
        showTheSheet()
        holdSpaceInTheSheetForAWhile()
        drives = emptyList()
        waitOutAWholeHold()
        assertEquals(0, confirmed)
        compose.onNodeWithText(s(R.string.drive_confirm_holding)).assertDoesNotExist()
    }

    @Test
    fun aTouchAdaptingServiceTurningOnMidHoldTakesTheButtonAwayAndNeverConfirms() {
        showTheSheet()
        holdSpaceInTheSheetForAWhile()
        touchAdapted = true
        waitOutAWholeHold()
        assertEquals(0, confirmed)
        compose.onNodeWithText(s(R.string.drive_confirm_holding)).assertDoesNotExist()
    }

    @Test
    fun aTouchHoldInTheSheetConfirmsWhileCancelKeepsTheFocus() {
        showTheSheet()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(hold).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_500)
        assertEquals(1, confirmed)
        assertEquals(0, dismissed)
    }
}

package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * With an accessibility service that changes how touch works, the hold is replaced by a visible
 * button and a dialog that names the drive; the dialog's confirm is the only way to the write. With
 * no such service the hold is the only way, and there is no button, dialog or instant action.
 */
@RunWith(RobolectricTestRunner::class)
class TouchAdaptedTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
    private val named = "Samsung BAR (64 GB)"
    private val confirmed = mutableListOf<String>()

    private fun sheet(touchAdapted: Boolean, eraseOnly: Boolean = false) = show {
        DrivePicker(listOf(drive), null, if (eraseOnly) null else "HP Googlebook 14", eraseOnly, "c", false, {}, { confirmed += it }, {}, {}, touchAdapted = touchAdapted)
    }

    /** The dialog's Cancel, not the sheet's behind it: the one beside the dialog's sentence. */
    private fun inDialog() = hasAnyAncestor(hasAnyDescendant(hasText(s(R.string.drive_confirm_dialog_body, named))))
    private fun dialogCancel() = hasText(s(R.string.drive_cancel)) and inDialog()
    /** The dialog's confirm, not the sheet's button behind it with the same words. */
    private fun dialogConfirm(label: Int = R.string.drive_confirm_action) = hasText(s(label)) and inDialog()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } }
    }

    private fun service(id: String, explores: Boolean = false, gestures: Boolean = false, tool: Boolean = false) =
        TouchAdaptation.EnabledService(id, explores, gestures, tool)
    private fun adapted(services: List<TouchAdaptation.EnabledService> = emptyList(), exploration: Boolean = false, timeout: Int = 0, autoclick: Boolean = false) =
        TouchAdaptation.isAdapted(exploration, services, timeout, autoclick)

    @Test
    fun touchChangingServicesAdaptTheConfirm() {
        // Each as an Android 17 image lists it (dumpsys package), not as remembered.
        val talkBack = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"
        val switchAccess = "com.google.android.accessibility.switchaccess/com.android.switchaccess.SwitchAccessService"
        val voiceAccess = "com.google.android.apps.accessibility.voiceaccess/com.google.android.apps.accessibility.voiceaccess.JustSpeakService"
        val samsungTalkBack = "com.samsung.android.accessibility.talkback/com.samsung.android.marvin.talkback.TalkBackService"
        val universalSwitch = "com.samsung.accessibility/com.samsung.accessibility.universalswitch.UniversalSwitchService"
        for (id in listOf(talkBack, switchAccess, voiceAccess, samsungTalkBack, universalSwitch)) assertTrue(id, adapted(listOf(service(id))))
        // Select to Speak reads aloud; touch works as usual.
        assertFalse(adapted(listOf(service("com.google.android.marvin.talkback/com.google.android.accessibility.selecttospeak.SelectToSpeakService"))))
        assertFalse("nothing on", adapted())
    }

    @Test
    fun anyServiceThatExploresByTouchOrIsAToolThatPerformsGesturesAdaptsTheConfirm() {
        // A service no list names (another maker's switch or screen reader) still counts by what it asks for.
        assertTrue("requests touch exploration", adapted(listOf(service("com.example/.Reader", explores = true))))
        assertTrue("a tool that performs gestures", adapted(listOf(service("com.example/.Switch", gestures = true, tool = true))))
    }

    @Test
    fun aWindowManagerThatPerformsGesturesKeepsTheHold() {
        // Cadence as a Googlebook lists it: it performs gestures, and declares no accessibility tool.
        val cadence = "com.google.android.desktop.cadence/com.google.android.desktop.cadence.core.overlay.CadenceAccessibilityService"
        assertFalse(adapted(listOf(service(cadence, gestures = true))))
    }

    @Test
    fun theSystemsOwnSettingsAdaptTheConfirm() {
        assertTrue("touch exploration", adapted(exploration = true))
        assertTrue("a longer time to take action", adapted(timeout = 30_000))
        assertTrue("dwell click (autoclick)", adapted(autoclick = true))
    }

    @Test
    fun aServiceAndAutoclickAreReadFromTheSystem() {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        assertFalse(TouchAdaptation.read(context))
        android.provider.Settings.Secure.putInt(context.contentResolver, "accessibility_autoclick_enabled", 1)
        assertTrue("autoclick", TouchAdaptation.read(context))
        android.provider.Settings.Secure.putInt(context.contentResolver, "accessibility_autoclick_enabled", 0)
        val gestures = android.accessibilityservice.AccessibilityServiceInfo()
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(gestures, "setCapabilities",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES))
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(gestures))
        assertFalse("performs gestures, and is no accessibility tool", TouchAdaptation.read(context))
        org.robolectric.util.ReflectionHelpers.setField(gestures, "mIsAccessibilityTool", true)
        assertTrue("an accessibility tool that performs gestures", TouchAdaptation.read(context))
        val explores = android.accessibilityservice.AccessibilityServiceInfo().apply { flags = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE }
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(explores))
        assertTrue("a service that asks for touch exploration", TouchAdaptation.read(context))
    }

    @Test
    fun theSystemsTouchExplorationIsRead() {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        assertFalse(TouchAdaptation.read(context))
        shadowOf(manager).setTouchExplorationEnabled(true)
        assertTrue(TouchAdaptation.read(context))
    }

    @Test
    fun theScreenFollowsAServiceTurnedOn() {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        var adapted: Boolean? = null
        show { adapted = rememberTouchAdapted() }
        compose.waitForIdle()
        assertEquals(false, adapted)
        shadowOf(manager).setTouchExplorationEnabled(true)
        compose.waitForIdle()
        assertEquals(true, adapted)
    }

    @Test
    fun withAServiceOnTheButtonOpensADialogThatNamesTheDriveWithCancelFocused() {
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_hold)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, named)).assertExists()
        compose.waitUntil(5_000) { compose.onAllNodes(dialogCancel() and isFocused()).fetchSemanticsNodes().size == 1 }
        assertEquals("opening the dialog writes nothing", emptyList<String>(), confirmed)
    }

    @Test
    fun cancelingTheDialogWritesNothing() {
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNode(dialogCancel()).performClick()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, named)).assertDoesNotExist()
        assertEquals(emptyList<String>(), confirmed)
    }

    @Test
    fun onlyTheDialogsConfirmLeadsToTheWrite() {
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNode(dialogConfirm()).performClick()
        assertEquals(listOf("c"), confirmed)
    }

    @Test
    fun theDialogsConfirmSaysWhatHappens() {
        // Erase and write in the write flow, as the sheet's button said; Erase in the erase-only flow.
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNode(dialogConfirm(R.string.drive_confirm_action)).assertExists()
    }

    @Test
    fun twoActivationsInOneFrameConfirmOnce() {
        // A double activation, or a switch-access rescan, lands twice before the dialog is gone.
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        val click = compose.onNode(dialogConfirm()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { click(); click() }
        compose.waitForIdle()
        assertEquals(listOf("c"), confirmed)
    }

    @Test
    fun enterPressedTwiceOnTheConfirmConfirmsOnce() {
        // Two Enter presses in one batch, before the dialog closes (the test input can't send key repeats).
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNode(dialogConfirm()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(dialogConfirm()).performKeyInput { pressKey(Key.Enter); pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals(listOf("c"), confirmed)
    }

    @Test
    fun aScreenReaderHearsTheWarningAsTheDialogOpens() {
        // Cancel takes the focus, so the dialog itself names what will be erased: its pane title is
        // the warning, which TalkBack says as the dialog appears, before "Cancel, button".
        sheet(touchAdapted = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        val warning = s(R.string.drive_confirm_dialog_body, named)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, warning)).assertExists()
        assertTrue(warning.contains(named) && warning.contains("lose the files"))
    }

    @Test
    fun theEraseOnlyDialogSaysErase() {
        sheet(touchAdapted = true, eraseOnly = true)
        compose.onNodeWithText(s(R.string.drive_confirm_action_erase)).performClick()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, named)).assertExists()
    }

    @Test
    fun withNoServiceThereIsOnlyTheHold() {
        sheet(touchAdapted = false)
        compose.onNodeWithText(s(R.string.drive_confirm_hold)).assertExists()
        compose.onNodeWithText(s(R.string.drive_confirm_action)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, named)).assertDoesNotExist()
        // No instant action on the hold either: nothing but a finished hold reaches the write.
        compose.onNodeWithText(s(R.string.drive_confirm_hold)).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        assertEquals(emptyList<String>(), confirmed)
    }
}

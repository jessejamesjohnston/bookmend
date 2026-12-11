package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.EraseScreen
import com.merrimentlabs.bookmend.ui.screens.FinishedLayout
import com.merrimentlabs.bookmend.ui.screens.FlashUiState
import com.merrimentlabs.bookmend.ui.screens.IdentifyScreen
import com.merrimentlabs.bookmend.ui.screens.InterruptedNotice
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.screens.StopWritingDialog
import com.merrimentlabs.bookmend.ui.screens.WelcomeScreen
import com.merrimentlabs.bookmend.ui.screens.WriteProgress
import com.merrimentlabs.bookmend.ui.settings.UpdatesRow
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.DriveSize
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import kotlin.math.abs

/**
 * Every button with words on it is drawn at least 48dp tall, on every screen and in every dialog,
 * and buttons that sit together are the same height. What is measured is the button's own box,
 * the one its shape is painted in, not its touch target: Material pads the target of a shorter
 * button out to 48dp without drawing it any taller.
 *
 * The test draws with real fonts (native graphics). Without them text is measured with a stand-in
 * font whose lines are taller than a device's, so a button of Material's default height already
 * measures past 48dp and nothing here could fail.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h860dp-xxhdpi")
class ButtonHeightTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }
    private val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } }
    }

    /** A button that carries words: icon-only buttons have a description and no text. */
    private val wordedButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    private fun heightDp(matcher: SemanticsMatcher): List<Float> =
        compose.onAllNodes(matcher).fetchSemanticsNodes().map { it.size.height / compose.density.density }

    /**
     * Every worded button now showing is at least 48dp tall. Each of [labels] must be one of them,
     * so a screen that never reached its state can't pass by showing nothing.
     */
    private fun everyButtonIsTall(vararg labels: String) {
        compose.waitForIdle()
        for (label in labels) assertTrue("no button says \"$label\"", heightDp(wordedButton and hasText(label)).isNotEmpty())
        for (node in compose.onAllNodes(wordedButton).fetchSemanticsNodes()) {
            val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
            val height = node.size.height / compose.density.density
            assertTrue("\"$words\" is drawn ${height}dp tall, under 48dp", height >= 48f - 0.5f)
        }
    }

    /** The buttons, one for each matcher, are drawn the same height as each other. */
    private fun sameHeight(vararg buttons: SemanticsMatcher) {
        val heights = buttons.map { heightDp(wordedButton and it).single() }
        assertTrue("buttons that sit together differ in height: $heights", heights.all { abs(it - heights.first()) <= 0.5f })
    }

    /** Inside the dialog whose sentence is [body], not the screen behind it. */
    private fun inDialog(body: String) = hasAnyAncestor(hasAnyDescendant(hasText(body)))

    @Test
    fun theFirstScreen() {
        show { WelcomeScreen({}, {}) }
        everyButtonIsTall(s(R.string.welcome_start), s(R.string.menu_use_file))
    }

    @Test
    fun findingAModelWhenTheListCantBeLoaded() {
        show { IdentifyScreen(CatalogState.Unavailable, { IdentifyResult.NoMatch(it) }, {}, {}, {}) }
        everyButtonIsTall(s(R.string.identify_find), s(R.string.identify_browse), s(R.string.action_try_again))
    }

    @Test
    fun browsingModelsWhenTheListCantBeLoaded() {
        show { ModelBrowserScreen(DeviceFamily.CHROMEBOOK, CatalogState.Unavailable, null, null, {}, {}) }
        everyButtonIsTall(s(R.string.action_try_again))
    }

    @Test
    fun aScreenRebuiltWithoutItsHold() {
        show { InterruptedNotice(R.string.interrupted_body_erase, {}, {}) }
        everyButtonIsTall(s(R.string.interrupted_choose_drive), s(R.string.action_back_to_home))
        sameHeight(hasText(s(R.string.interrupted_choose_drive)), hasText(s(R.string.action_back_to_home)))
    }

    @Test
    fun theConfirmSheet() {
        show { DrivePicker(listOf(drive), null, "HP Googlebook 14", false, "c", false, {}, {}, {}, {}) }
        everyButtonIsTall(s(R.string.drive_cancel))
    }

    @Test
    fun theConfirmDialogForAdaptedTouch() {
        show { DrivePicker(listOf(drive), null, "HP Googlebook 14", false, "c", false, {}, {}, {}, {}, touchAdapted = true) }
        everyButtonIsTall(s(R.string.drive_confirm_action), s(R.string.drive_cancel))
        compose.onNode(wordedButton and hasText(s(R.string.drive_confirm_action))).performClick()
        val dialog = inDialog(s(R.string.drive_confirm_dialog_body, "Samsung BAR (64 GB)"))
        everyButtonIsTall(s(R.string.drive_confirm_action), s(R.string.drive_cancel))
        sameHeight(hasText(s(R.string.drive_confirm_action)) and dialog, hasText(s(R.string.drive_cancel)) and dialog)
    }

    @Test
    fun theDialogAfterAccessToADriveIsRefused() {
        show { DrivePicker(listOf(drive), null, "HP Googlebook 14", false, null, true, {}, {}, {}, {}) }
        everyButtonIsTall(s(R.string.action_ok))
    }

    @Test
    fun aWriteInProgress() {
        show { Column { WriteProgress(FlashUiState(stepText = "Writing"), { 0.3f }, false, {}, {}) } }
        everyButtonIsTall(s(R.string.flash_cancel_and_reset))
    }

    @Test
    fun aCheckInProgress() {
        show { Column { WriteProgress(FlashUiState(stepText = "Checking", isVerifying = true), { 0.3f }, false, {}, {}) } }
        everyButtonIsTall(s(R.string.flash_skip_verification))
    }

    @Test
    fun theDialogBeforeStoppingAWrite() {
        show { StopWritingDialog({}, {}) }
        everyButtonIsTall(s(R.string.flash_stop_confirm), s(R.string.drive_cancel))
        sameHeight(hasText(s(R.string.flash_stop_confirm)), hasText(s(R.string.drive_cancel)))
    }

    private fun finished(state: FlashUiState, vararg labels: Int) {
        show { FinishedLayout(state.copy(stepText = "The write ended", isFinished = true), null, {}, {}) }
        val words = labels.map { s(it) }
        everyButtonIsTall(*words.toTypedArray())
        sameHeight(*words.map { hasText(it) }.toTypedArray())
    }

    @Test fun aFinishedWrite() = finished(FlashUiState(), R.string.action_back_to_home)

    @Test fun aWriteThatCanBeTriedAgain() =
        finished(FlashUiState(hasError = true, canRetry = true), R.string.flash_retry, R.string.flash_choose_other_drive, R.string.action_back_to_home)

    @Test fun aWriteWhoseDriveIsGone() =
        finished(FlashUiState(hasError = true, needsNewDrive = true), R.string.interrupted_choose_drive, R.string.action_back_to_home)

    @Test fun aStoppedWriteThatOffersTheErase() =
        finished(FlashUiState(hasError = true, offersErase = true), R.string.menu_erase_drive, R.string.action_back_to_home)

    /** Runs the standalone erase to its end, which shows [last]. */
    private fun erase(last: String, flasher: (android.app.Application) -> UsbFlasher) {
        show { EraseScreen({ WriteGrant(device) }, onFinish = {}, flasher = flasher) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(last).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aFinishedErase() {
        erase(s(R.string.action_back_to_home)) { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(65_536)), BytesSource(ByteArray(0), false)) }
        everyButtonIsTall(s(R.string.action_back_to_home))
    }

    @Test
    fun anEraseWhoseDriveIsGone() {
        erase(s(R.string.interrupted_choose_drive)) { app -> UsbFlasher(app, { Claim.Refused("The drive at this port isn't the one you chose") }, BytesSource(ByteArray(0), false)) }
        everyButtonIsTall(s(R.string.interrupted_choose_drive), s(R.string.action_back_to_home))
        sameHeight(hasText(s(R.string.interrupted_choose_drive)), hasText(s(R.string.action_back_to_home)))
    }

    @Test
    fun theSentenceBeforeAndroidAsksAboutNotifications() {
        show { Column { UpdatesRow("0.1.1", {}) } }
        compose.onNode(hasContentDescription("Check weekly") and hasClickAction()).performClick()
        everyButtonIsTall(s(R.string.action_not_now), s(R.string.action_continue))
        sameHeight(hasText(s(R.string.action_not_now)), hasText(s(R.string.action_continue)))
    }

    @Test
    fun theNoteWhileNotificationsAreOff() {
        show {
            Column {
                NotificationsOffNote("Notifications are off", canAsk = true, onAllow = {})
                NotificationsOffNote("Notifications are off", canAsk = false, onAllow = {}, stacked = true)
            }
        }
        everyButtonIsTall(s(R.string.action_allow_notifications), s(R.string.action_open_settings))
    }

    @Test
    fun theMessageBarsAction() {
        show { MessageBar(BarMessage("Version 0.2.0 is out", "View release", {}), onDismiss = {}) }
        everyButtonIsTall("View release")
    }
}

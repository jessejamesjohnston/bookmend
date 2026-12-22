package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.RecoveryApp
import com.merrimentlabs.bookmend.ui.WizardViewModel
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.update.FakeGitHub
import com.merrimentlabs.bookmend.update.UpdateChecker
import com.merrimentlabs.bookmend.update.UpdatePrefs
import com.merrimentlabs.bookmend.update.WeeklyUpdateCheck
import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.pm.PackageManager
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.annotation.GraphicsMode

/** The updates row in About: off by default, quiet until asked, and every answer a check can give. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class UpdatesRowTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val github = FakeGitHub()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before fun fakeGitHub() { UpdateChecker.factory = { github.checker } }
    @After fun realGitHub() { UpdateChecker.factory = { UpdateChecker() } }

    private var visible by mutableStateOf(true)
    private lateinit var inputMode: InputModeManager

    private fun openSettings() {
        val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { throw IOException("offline") }, Dispatchers.Unconfined))
        compose.setContent { BookmendTheme { inputMode = LocalInputModeManager.current; Surface { if (visible) RecoveryApp(wizard = wizard) } } }
        compose.onNode(hasContentDescription("Settings")).performClick()
        compose.waitForIdle()
    }

    /** Leaves the app's screens and comes back to Settings: nothing the page remembered survives, only what is stored. */
    private fun visitAgain() {
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        compose.runOnIdle { visible = true }
        compose.onNode(hasContentDescription("Settings")).performClick()
        compose.waitForIdle()
    }

    private val ask = "Bookmend tells you about a new version with a notification. Allow notifications so it can show."

    private fun switch() = compose.onNode(hasContentDescription("Check weekly") and hasClickAction())
    private fun checkNow() = compose.onNode(hasContentDescription("Check for updates, ", substring = true) and hasClickAction())

    @Test
    fun offByDefaultAndNothingIsContactedUntilAsked() {
        openSettings()
        switch().performScrollTo()
        assertEquals(ToggleableState.Off, switch().fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        checkNow().assertExists()
        assertEquals("Check for updates, Select to check now. The switch checks weekly.", checkNow().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        compose.waitForIdle()
        assertTrue("nothing asked GitHub", github.asked.isEmpty())
        assertNull("no weekly job", scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
    }

    @Test
    fun theRowSitsAfterLicenseAndBeforeHelp() {
        openSettings()
        val license = compose.onNode(hasContentDescription("License, ", substring = true)).fetchSemanticsNode().positionInRoot.y
        val updates = switch().fetchSemanticsNode().positionInRoot.y
        val help = compose.onNode(hasContentDescription("Help, ", substring = true)).fetchSemanticsNode().positionInRoot.y
        assertTrue(license < updates && updates < help)
    }

    @Test
    fun switchingOnSchedulesTheWeeklyCheckAndAsksFirstForNotifications() {
        openSettings()
        switch().performScrollTo().performClick()
        assertTrue(UpdatePrefs(app).weekly)
        assertNotNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        assertTrue("switching on asks GitHub nothing by itself", github.asked.isEmpty())
        // One sentence of why, then Not now and Continue; Android's question only from Continue.
        compose.onNodeWithText("Bookmend tells you about a new version with a notification. Allow notifications so it can show.").assertExists()
        assertNull(shadowOf(compose.activity).lastRequestedPermission)
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(compose.activity).lastRequestedPermission?.requestedPermissions?.toList())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/two-target-asking.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test
    fun notNowKeepsTheSwitchOnAndAsksNothing() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Not now").performScrollTo().performClick()
        assertNull(shadowOf(compose.activity).lastRequestedPermission)
        assertTrue(UpdatePrefs(app).weekly)
    }

    @Test
    fun aSentenceLeftUnansweredShowsAgainOnTheNextVisit() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText(ask).assertExists()
        visitAgain()
        switch().performScrollTo()
        compose.onNodeWithText(ask).assertExists()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(compose.activity).lastRequestedPermission?.requestedPermissions?.toList())
    }

    @Test
    fun afterNotNowTheSentenceDoesNotComeBack() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Not now").performScrollTo().performClick()
        visitAgain()
        switch().performScrollTo()
        compose.onNodeWithText(ask).assertDoesNotExist()
    }

    @Test
    fun anUnansweredSentenceStaysAwayOnceAndroidWouldNotAsk() {
        openSettings()
        switch().performScrollTo().performClick()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        visitAgain()
        switch().performScrollTo()
        compose.onNodeWithText(ask).assertDoesNotExist()
    }

    @Test
    fun anUnansweredSentenceStaysAwayOnceTheSwitchIsOff() {
        openSettings()
        switch().performScrollTo().performClick()
        UpdatePrefs(app).weekly = false
        visitAgain()
        switch().performScrollTo()
        compose.onNodeWithText(ask).assertDoesNotExist()
    }

    private val note = "Notifications are off, so a new version won't be announced"

    /** Answers Android's last notification question, as the person would. */
    private fun answer(granted: Boolean, androidAsksAgain: Boolean = false) {
        val request = shadowOf(compose.activity).lastRequestedPermission!!
        if (granted) shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, androidAsksAgain)
        val result = if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        val data = Intent()
            .putExtra(ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS, request.requestedPermissions)
            .putExtra(ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, intArrayOf(result))
        compose.runOnIdle {
            compose.activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, data)
            // As Android does when it delivers an answer: the request is over, so the next one is asked.
            ReflectionHelpers.setField(compose.activity, "mHasCurrentPermissionsRequest", false)
        }
        compose.waitForIdle()
    }

    private fun noteSays(action: String) {
        switch().performScrollTo()
        compose.onNodeWithText(note).assertExists()
        compose.onNodeWithText(action).assertExists()
    }

    @Test
    fun aSingleRefusalShowsTheNoteWithAllowNotifications() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        answer(granted = false, androidAsksAgain = true)
        noteSays("Allow notifications")
        compose.onNodeWithText("Open Settings").assertDoesNotExist()
        val asked = shadowOf(compose.activity).lastRequestedPermission
        compose.onNodeWithText("Allow notifications").performScrollTo().performClick()
        assertTrue("Android's question opens again, directly", shadowOf(compose.activity).lastRequestedPermission !== asked)
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(compose.activity).lastRequestedPermission?.requestedPermissions?.toList())
    }

    @Test
    fun notNowShowsTheNoteWithAllowNotifications() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Not now").performScrollTo().performClick()
        noteSays("Allow notifications")
    }

    @Test
    fun notificationsTurnedOffLaterShowTheNoteWithOpenSettings() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText(ask).assertDoesNotExist()
        compose.onNodeWithText(note).assertDoesNotExist()
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        visitAgain()
        noteSays("Open Settings")
    }

    @Test
    fun onlyTheUpdatesChannelBlockedShowsNoNote() {
        // The note follows the app's notifications only (as in the other apps); the channel stops just the weekly job.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(WeeklyUpdateCheck.CHANNEL, "App updates", NotificationManager.IMPORTANCE_NONE))
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText(ask).assertDoesNotExist()
        compose.onNodeWithText(note).assertDoesNotExist()
    }

    @Test
    fun refusedTwiceShowsTheNoteWithOpenSettings() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        answer(granted = false, androidAsksAgain = true)
        compose.onNodeWithText("Allow notifications").performScrollTo().performClick()
        answer(granted = false, androidAsksAgain = false)
        noteSays("Open Settings")
        compose.onNodeWithText("Allow notifications").assertDoesNotExist()
    }

    @Test
    fun aFirstQuestionDismissedWithBackStillOffersAllowNotifications() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        // Back: Android answers "not granted" with no rationale, as it would for a refusal for good.
        answer(granted = false, androidAsksAgain = false)
        noteSays("Allow notifications")
        compose.onNodeWithText("Open Settings").assertDoesNotExist()
    }

    @Test
    fun allowedThenTakenBackOffersTheSentenceAgain() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        answer(granted = true)
        compose.onNodeWithText(note).assertDoesNotExist()
        // Taken back in Android's Settings, or by Android's reset for unused apps: Android asks again.
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        visitAgain()
        noteSays("Allow notifications")
        switch().performClick()
        switch().performClick()
        compose.onNodeWithText(ask).assertExists()
    }

    @Test
    fun onAndroid12AndOlderTheNoteOffersOpenSettingsAndNothingIsAsked() = com.merrimentlabs.bookmend.ui.onAndroid12 {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText(ask).assertDoesNotExist()
        noteSays("Open Settings")
        compose.onNodeWithText("Allow notifications").assertDoesNotExist()
        assertNull(shadowOf(compose.activity).lastRequestedPermission)
    }

    @Test
    fun allowingClearsTheNote() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Not now").performScrollTo().performClick()
        compose.onNodeWithText("Allow notifications").performScrollTo().performClick()
        answer(granted = true)
        compose.onNodeWithText(note).assertDoesNotExist()
    }

    private fun pressFromTheKeyboard(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
        node.performScrollTo().requestFocus()
        node.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
    }

    private fun noteButton(label: String) = compose.onNode(hasText(label) and hasClickAction())

    /** The sentence's buttons leave with it, so the keyboard's place moves to the note that replaces it. */
    @Test
    fun afterNotNowFromTheKeyboardFocusLandsOnTheNote() {
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        pressFromTheKeyboard(switch())
        pressFromTheKeyboard(compose.onNodeWithText("Not now"))
        noteButton("Allow notifications").assertIsFocused()
    }

    @Test
    fun afterDontAllowFromTheKeyboardFocusLandsOnTheNote() {
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        pressFromTheKeyboard(switch())
        pressFromTheKeyboard(compose.onNodeWithText("Continue"))
        answer(granted = false, androidAsksAgain = true)
        noteButton("Allow notifications").assertIsFocused()
        // Refused for good from the note: the button changes, and focus stays in the note.
        pressFromTheKeyboard(noteButton("Allow notifications"))
        answer(granted = false, androidAsksAgain = false)
        noteButton("Open Settings").assertIsFocused()
    }

    /** Allowed, there is no note to land on: the keyboard's place goes back to the switch that asked. */
    @Test
    fun afterAllowFromTheKeyboardFocusLandsOnTheSwitch() {
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        pressFromTheKeyboard(switch())
        pressFromTheKeyboard(compose.onNodeWithText("Continue"))
        answer(granted = true)
        switch().assertIsFocused()
    }

    @Test
    fun allowedFromTheNoteByKeyboardFocusLandsOnTheSwitch() {
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        pressFromTheKeyboard(switch())
        pressFromTheKeyboard(compose.onNodeWithText("Not now"))
        pressFromTheKeyboard(noteButton("Allow notifications"))
        answer(granted = true)
        switch().assertIsFocused()
    }

    @Test
    fun afterATapOnContinueAndAllowNothingTakesFocus() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        answer(granted = true)
        switch().assertIsNotFocused()
    }

    @Test
    fun afterATapOnNotNowNothingTakesFocus() {
        openSettings()
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Not now").performScrollTo().performClick()
        noteButton("Allow notifications").assertIsNotFocused()
    }

    @Test
    fun withTheSwitchOffThereIsNoNote() {
        openSettings()
        switch().performScrollTo()
        compose.onNodeWithText(note).assertDoesNotExist()
    }

    private fun viewRelease() = compose.onNode(hasText("View release") and hasClickAction())
    private fun close() = compose.onNode(hasContentDescription("Close") and hasClickAction())

    /** A newer version's answer, asked from the keyboard; the clock then stops so the bar stays. */
    private fun answerFromTheKeyboard() {
        github.body = """{"tag_name":"v9.0.0"}"""
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        checkNow().performScrollTo().requestFocus()
        checkNow().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Version 9.0.0 is available")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.autoAdvance = false
    }

    @Test
    fun theBarsButtonsAreTheNextTabStopsAfterTheRowThenTheSwitch() {
        answerFromTheKeyboard()
        checkNow().assertIsFocused()
        checkNow().performKeyInput { pressKey(Key.Tab) }
        viewRelease().assertIsFocused()
        viewRelease().performKeyInput { pressKey(Key.Tab) }
        close().assertIsFocused()
        close().performKeyInput { pressKey(Key.Tab) }
        switch().assertIsFocused()
        // And back the same way.
        switch().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        close().assertIsFocused()
        close().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        viewRelease().assertIsFocused()
        viewRelease().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        checkNow().assertIsFocused()
    }

    @Test
    fun aBarWithoutAnActionPutsCloseNext() {
        github.body = """{"tag_name":"v0.0.1"}"""
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        checkNow().performScrollTo().requestFocus()
        checkNow().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("You have the latest version")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.autoAdvance = false
        checkNow().assertIsFocused()
        checkNow().performKeyInput { pressKey(Key.Tab) }
        close().assertIsFocused()
        close().performKeyInput { pressKey(Key.Tab) }
        switch().assertIsFocused()
    }

    @Test
    fun theBarDoesNotTakeFocusAndClosingItReturnsFocusToTheRow() {
        answerFromTheKeyboard()
        checkNow().assertIsFocused()
        checkNow().performKeyInput { pressKey(Key.Tab) }
        viewRelease().performKeyInput { pressKey(Key.Tab) }
        close().assertIsFocused()
        close().performKeyInput { pressKey(Key.Enter) }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.onAllNodes(hasText("Version 9.0.0 is available")).assertCountEquals(0)
        checkNow().assertIsFocused()
    }

    @Test
    fun withoutTheBarTheRowIsFollowedByTheSwitch() {
        openSettings()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        checkNow().performScrollTo().requestFocus()
        checkNow().performKeyInput { pressKey(Key.Tab) }
        switch().assertIsFocused()
    }

    @Test
    fun switchingOffCancelsTheWeeklyCheck() {
        openSettings()
        switch().performScrollTo().performClick()
        switch().performClick()
        assertFalse(UpdatePrefs(app).weekly)
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
    }

    private val idleOff = "Check for updates, Select to check now. The switch checks weekly."

    /** Presses the row, waits for the bar to say [words], and checks the row's line didn't change. */
    private fun answers(words: String) {
        // Through the row's own click: a bar already showing can sit over the row on a short window.
        checkNow().performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(words)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("the row's line still explains the row", idleOff, checkNow().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
    }

    @Test
    fun theLatestVersionIsSaidInTheBarAndTheLineStays() {
        github.body = """{"tag_name":"v0.0.1"}"""
        openSettings()
        answers("You have the latest version")
        assertEquals(1, github.asked.size)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/bar-latest-phone.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test
    fun aNewerVersionOpensItsPageOnlyFromViewRelease() {
        github.body = """{"tag_name":"v9.0.0"}"""
        openSettings()
        answers("Version 9.0.0 is available")
        assertNull("nothing left the app on its own", shadowOf(compose.activity).nextStartedActivity)
        compose.onNode(hasText("View release") and hasClickAction()).performClick()
        val opened = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened?.action)
        assertEquals("https://github.com/jessejamesjohnston/bookmend/releases/latest", opened?.dataString)
    }

    @Test
    fun noConnectionAndOddAnswersSayWhatHappenedAndEachReplacesTheLast() {
        github.offline = true
        openSettings()
        answers("Couldn't reach GitHub. Check your connection and try again.")
        github.offline = false
        github.code = 404
        answers("No release is published yet")
        assertTrue("the new bar replaced the old", compose.onAllNodes(hasText("Couldn't reach GitHub. Check your connection and try again.")).fetchSemanticsNodes().isEmpty())
        github.code = 500
        answers("GitHub didn't answer with a release. Try again later.")
    }

    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi")
    fun aNewerVersionsBarOnAPhone() {
        github.body = """{"tag_name":"v9.0.0"}"""
        openSettings()
        answers("Version 9.0.0 is available")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/bar-new-version-phone.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi")
    fun aNewerVersionsBarInTheLaptopWindowSitsInTheColumn() {
        github.body = """{"tag_name":"v9.0.0"}"""
        openSettings()
        answers("Version 9.0.0 is available")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/bar-new-version-1040.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val bar = compose.onNode(hasText("Version 9.0.0 is available")).fetchSemanticsNode()
        val card = checkNow().fetchSemanticsNode()
        val window = compose.onRoot().fetchSemanticsNode().size.width
        assertTrue("inside the content column, not the window's width", bar.positionInRoot.x >= card.positionInRoot.x - with(compose.density) { 16.dp.toPx() } && bar.positionInRoot.x > 100f && window > 0)
    }

    @Test
    fun theSwitchMeetsTheOtherRowsTrailingIcons() {
        openSettings()
        switch().performScrollTo()
        // Drawn pixels: the switch's track ends where the License row's open-in-browser glyph ends.
        val license = compose.onNode(hasContentDescription("License, ", substring = true)).fetchSemanticsNode().boundsInWindow
        val s = switch().fetchSemanticsNode().boundsInWindow
        val image = DrawnEdge.window(compose.activity)
        assertEquals(DrawnEdge.end(image, license, license.right), DrawnEdge.end(image, s, license.right), with(compose.density) { 2.dp.toPx() })
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun onATabletTheAboutBlockWithTheRow() {
        openSettings()
        switch().performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/two-target-about-tablet.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi")
    fun onAPhoneTheAboutBlockWithTheRow() {
        openSettings()
        switch().performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/two-target-about-phone.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi")
    fun inTheLaptopWindowTheAboutBlockWithTheRow() {
        openSettings()
        switch().performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/two-target-about-1040.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}

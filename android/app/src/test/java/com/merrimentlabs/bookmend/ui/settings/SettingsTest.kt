package com.merrimentlabs.bookmend.ui.settings

import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import com.merrimentlabs.bookmend.ui.screens.OpenSourceNotices
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.RecoveryApp
import com.merrimentlabs.bookmend.ui.WizardViewModel
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings is one tap from the first screen, behind the gear, and holds the About block in the
 * shape every Merriment Labs app gives it: a centered column at most 720dp wide with its own top bar,
 * a section label above a card of rows in the family's order, each row with its icon and a sign of
 * where it goes, the copyright line below, and an "Open-source notices" page. Each link opens where
 * it says.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalRoborazziApi::class, ExperimentalTestApi::class)
class SettingsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = app.getString(id, *args)
    private var primary: Color = Color.Unspecified

    private val rows = listOf("Merriment Labs", "Source code", "Privacy", "Open-source notices", "License", "Help", "Contact")

    private lateinit var inputMode: InputModeManager

    private fun openSettings() {
        val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { throw IOException("offline") }, Dispatchers.Unconfined))
        compose.setContent { BookmendTheme { inputMode = LocalInputModeManager.current; primary = MaterialTheme.colorScheme.primary; Surface { RecoveryApp(wizard = wizard) } } }
        compose.onNode(hasContentDescription("Settings")).performClick()
    }

    /** A row: TalkBack reads it as one phrase that starts with its title. */
    private fun row(title: String): SemanticsNodeInteraction = compose.onNode(hasContentDescription("$title, ", substring = true))

    private fun opened(): String? = shadowOf(compose.activity).nextStartedActivity?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString

    private fun style(text: String): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style
    }

    private fun dp(px: Float) = with(compose.density) { px.toDp() }

    @Test
    fun theGearOpensAboutWithTheVersionOnce() {
        openSettings()
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
        compose.onNodeWithText("Bookmend $version").assertExists()
        compose.onNodeWithText("Copyright © 2026 Jesse Johnston. Published by Merriment Labs.").performScrollTo().assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/about.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test
    fun theRowsComeInTheFamilysOrder() {
        openSettings()
        // The rows in the order the card holds them, top to bottom.
        val all = compose.onAllNodesWithContentDescription(", ", substring = true).fetchSemanticsNodes()
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.substringBefore(", ") }
            .filter { it in rows }
        assertEquals(rows, all)
    }

    @Test
    fun rowsSayWhereTheyGo() {
        openSettings()
        row("Source code").assertExists().let { node ->
            val said = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.single()
            assertEquals("Source code, github.com/jessejamesjohnston/bookmend, opens in browser", said)
        }
        val notices = row("Open-source notices").fetchSemanticsNode()
        assertEquals("Open-source notices, The open-source software Bookmend is built with", notices.config[SemanticsProperties.ContentDescription].single())
        assertEquals(androidx.compose.ui.semantics.Role.Button, notices.config.getOrNull(SemanticsProperties.Role))
    }

    @Test
    fun eachLinkOpensWhereItSays() {
        openSettings()
        val expected = mapOf(
            "Help" to "https://merrimentlabs.com/support/bookmend",
            "Source code" to "https://github.com/jessejamesjohnston/bookmend",
            "Privacy" to "https://merrimentlabs.com/privacy/bookmend",
            "License" to "https://github.com/jessejamesjohnston/bookmend/blob/main/LICENSE",
            "Merriment Labs" to "https://merrimentlabs.com",
        )
        for ((title, url) in expected) {
            row(title).performScrollTo().performClick()
            assertEquals(title, url, opened())
        }
    }

    @Test
    fun theMakerHelpAndContactRowsSayWhatTheHouseSays() {
        openSettings()
        assertEquals("Merriment Labs, Made by Jesse Johnston, opens in browser", row("Merriment Labs").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        assertEquals("Help, Answers to common questions, opens in browser", row("Help").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        assertEquals("Contact, hello@merrimentlabs.com, opens email", row("Contact").performScrollTo().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
    }

    @Test
    fun contactStartsAnEmailToTheStudio() {
        openSettings()
        row("Contact").performScrollTo().performClick()
        val sent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, sent?.action)
        assertEquals(listOf("hello@merrimentlabs.com"), sent?.getStringArrayExtra(Intent.EXTRA_EMAIL)?.toList())
    }

    @Test
    fun withNoEmailAppTheAddressIsCopiedAndSaidSo() {
        openSettings()
        // With activities checked, Robolectric finds no email app, as on a device with none.
        org.robolectric.Shadows.shadowOf(app).checkActivities(true)
        row("Contact").performScrollTo().performClick()
        compose.onNodeWithText("No email app is set up here, so the address is copied").assertExists()
    }

    @Test
    fun withNoBrowserTheBarNamesThePage() {
        openSettings()
        shadowOf(app).checkActivities(true)
        row("Help").performScrollTo().performClick()
        compose.onNodeWithText("No browser on this device can open https://merrimentlabs.com/support/bookmend").assertExists()
    }

    @Test
    fun closingAMessageFromTheKeyboardReturnsToTheRowThatAsked() {
        openSettings()
        shadowOf(app).checkActivities(true)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        row("Help").requestFocus()
        row("Help").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        val close = compose.onNodeWithContentDescription("Close")
        close.requestFocus()
        close.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        row("Help").assertIsFocused()
        close.requestFocus()
        close.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        close.assertDoesNotExist()
        row("Help").assertIsFocused()
    }

    @Test
    fun theSectionLabelRowsAndCopyrightUseTheHouseType() {
        openSettings()
        val label = style(s(R.string.about_section))
        assertEquals(14.sp, label.fontSize)
        assertEquals(FontWeight.SemiBold, label.fontWeight)
        assertEquals(primary, label.color)
        compose.onNode(isHeading() and androidx.compose.ui.test.hasText(s(R.string.about_section))).assertExists()
        val title = style("Source code")
        assertEquals(16.sp, title.fontSize)
        assertEquals(FontWeight.Medium, title.fontWeight)
        assertEquals(14.sp, style(s(R.string.about_source_summary)).fontSize)
        assertEquals(12.sp, style(s(R.string.about_copyright)).fontSize)
        // A two-line row measures 56 to 64dp.
        val height = dp(row("Source code").fetchSemanticsNode().size.height.toFloat())
        assertTrue("row height $height", height >= 56.dp && height <= 64.dp)
        // The copyright sits outside and below the card.
        val copyright = compose.onNodeWithText(s(R.string.about_copyright)).performScrollTo().fetchSemanticsNode().boundsInRoot
        val lastRow = row("Help").fetchSemanticsNode().boundsInRoot
        assertTrue("the copyright is below the card", copyright.top >= lastRow.bottom)
    }

    @Test
    fun onAPhoneTheColumnIsTheWindowLessSixteenEachSide() {
        openSettings()
        val card = row("Source code").fetchSemanticsNode().boundsInRoot
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(16f, dp(card.left).value, 1f)
        assertEquals(16f, dp(window.right - card.right).value, 1f)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun inAWideWindowTheColumnIsCenteredAndAtMost720AndTheTitleStaysAtTheWindowsEdge() {
        openSettings()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/about-1280.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val card = row("Source code").fetchSemanticsNode().boundsInRoot
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals("content is 720 less 24 each side", 672f, dp(card.width).value, 1f)
        assertTrue("centered", abs((card.left - window.left) - (window.right - card.right)) <= 2f)
        val title = compose.onNode(isHeading() and androidx.compose.ui.test.hasText(s(R.string.settings_title))).fetchSemanticsNode().boundsInRoot
        assertEquals("the title is where every screen's bar has it: 4, the arrow's 48, 4", 56f, dp(title.left - window.left).value, 1f)
        assertEquals(22.sp, style(s(R.string.settings_title)).fontSize)
        assertEquals(FontWeight.SemiBold, style(s(R.string.settings_title)).fontWeight)
    }

    @Test
    fun theNoticesPageListsBookmendFirstThenEachComponentWithItsText() {
        openSettings()
        row("Open-source notices").performScrollTo().performClick()
        compose.onNode(isHeading() and androidx.compose.ui.test.hasText(s(R.string.licenses_title))).assertExists()
        assertEquals("Open-source notices", s(R.string.licenses_title))
        compose.onNodeWithText(s(R.string.licenses_intro)).assertExists()
        // Bookmend's own row comes before the intro; each component reads "version · license".
        val own = row("Bookmend").fetchSemanticsNode().boundsInRoot
        val intro = compose.onNodeWithText(s(R.string.licenses_intro)).fetchSemanticsNode().boundsInRoot
        assertTrue("Bookmend's own row is first", own.bottom <= intro.top)
        row("Figtree").performScrollTo().assertExists()
        // A component opens a page of its license text; Back returns to the list.
        row("Bookmend").performScrollTo().performClick()
        compose.onNodeWithText("Copyright 2026 Jesse Johnston", substring = true).assertExists()
        compose.onNodeWithText("Published by Merriment Labs (https://merrimentlabs.com)", substring = true).assertExists()
        compose.onNodeWithText("TERMS AND CONDITIONS FOR USE", substring = true).assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(s(R.string.licenses_intro)).assertExists()
    }

    @Test
    fun aNoticeOpensAtItsTopAndBackReturnsToItsRow() {
        openSettings()
        row("Open-source notices").performScrollTo().performClick()
        compose.waitForIdle()
        val far = OpenSourceNotices.load(compose.activity.resources).last().name
        row(far).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNode(isHeading() and androidx.compose.ui.test.hasText(far)).assertIsDisplayed()
        compose.onNodeWithContentDescription(s(R.string.action_back)).assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        row(far).assertIsDisplayed()
    }
}

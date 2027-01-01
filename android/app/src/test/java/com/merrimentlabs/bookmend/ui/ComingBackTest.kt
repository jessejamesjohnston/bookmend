package com.merrimentlabs.bookmend.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.LicensesScreen
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Coming back to a screen (from Settings, a rotation, or after Android closed the app) finds it as it was left. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ComingBackTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun show(content: @Composable () -> Unit) = compose.setContent { BookmendTheme { Surface { content() } } }

    private val googlebooks = CatalogParser.googlebook(CatalogFixtures.googlebook)
    private var served: String? = CatalogFixtures.googlebook
    private val repo get() = RecoveryRepository(CatalogFetcher { url -> served?.takeIf { url == RecoveryRepository.GOOGLEBOOK_URL } ?: throw IOException("offline") }, Dispatchers.Unconfined)

    /** The drive step as Android rebuilds it after closing the app: a version was chosen, and only its key was saved. */
    private fun driveStepRebuilt(imageKey: String): WizardViewModel {
        val wizard = WizardViewModel(SavedStateHandle(mapOf(WizardViewModel.KEY_FAMILY to DeviceFamily.GOOGLEBOOK.name, WizardViewModel.KEY_IMAGE to imageKey)), repo)
        lateinit var nav: NavHostController
        show { nav = rememberNavController(); RecoveryApp(wizard, nav) }
        compose.runOnUiThread { listOf(Route.Family.pattern, Route.Models.withQuery(), Route.Drive.pattern).forEach { nav.navigate(it) } }
        compose.waitForIdle()
        return wizard
    }

    @Test
    fun theDriveStepRebuiltOfflineOffersTryAgainAndThenTheDrive() {
        served = null
        driveStepRebuilt(googlebooks.first().key)
        compose.onNodeWithText(s(R.string.drive_title)).assertDoesNotExist()
        served = CatalogFixtures.googlebook
        compose.onNodeWithText(s(R.string.action_try_again)).performClick()
        compose.onNodeWithText(s(R.string.drive_title)).assertIsDisplayed()
    }

    @Test
    fun aVersionGoogleNoLongerListsLeadsBackToTheModels() {
        driveStepRebuilt("https://example.com/gone.zip")
        compose.onNodeWithText(s(R.string.drive_title)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.models_title_googlebook)).assertIsDisplayed()
    }

    @Test
    fun aPageKeepsItsPlaceWhileSettingsOpensAndCloses() {
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        show { RecoveryApp(wizard) }
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        val title = s(R.string.family_title)
        fun top() = compose.onNodeWithText(title).fetchSemanticsNode().positionInRoot.y
        val rest = top()
        val seen = mutableSetOf<Float>()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasContentDescription(s(R.string.settings_title))).performClick()
        repeat(40) {
            compose.mainClock.advanceTimeByFrame()
            if (compose.onAllNodes(hasText(title)).fetchSemanticsNodes().isNotEmpty()) seen += top()
        }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        repeat(40) {
            compose.mainClock.advanceTimeByFrame()
            if (compose.onAllNodes(hasText(title)).fetchSemanticsNodes().isNotEmpty()) seen += top()
        }
        assertEquals("never up or down, going or coming", setOf(rest), seen)
    }

    @Test
    fun theModelFoundByItsIdOpensOnceNotAgainAfterBackAndARotation() {
        val restore = StateRestorationTester(compose)
        val name = "HP Googlebook 14"
        restore.setContent { BookmendTheme { Surface { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(googlebooks), name, null, {}, {}) } } }
        compose.onNodeWithText(s(R.string.models_select_version)).assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(s(R.string.models_select_version)).assertDoesNotExist()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(s(R.string.models_select_version)).assertDoesNotExist()
    }

    @Test
    fun aVersionGoneFromTheCatalogFallsBackToOneThatCanBeChosen() {
        var catalog = googlebooks
        val restore = StateRestorationTester(compose)
        val picked = googlebooks.first { it.name == "HP Googlebook 14" }
        restore.setContent { BookmendTheme { Surface { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(catalog), picked.name, picked, {}, {}) } } }
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        catalog = googlebooks.map { it.copy(url = it.url + "?new") }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(s(R.string.models_select_version)).assertIsDisplayed()
    }

    @Test
    fun aModelGoneFromTheCatalogLeadsBackToAListThatIsNotEmpty() {
        var catalog = googlebooks
        val restore = StateRestorationTester(compose)
        restore.setContent { BookmendTheme { Surface { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(catalog), "HP Googlebook 14", null, {}, {}) } } }
        compose.onNodeWithText(s(R.string.models_select_version)).assertIsDisplayed()
        catalog = googlebooks.filterNot { it.name == "HP Googlebook 14" }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(s(R.string.models_title_googlebook)).assertIsDisplayed()
        compose.onNode(hasText(s(R.string.models_search), substring = true)).assertIsDisplayed()
    }

    @Test
    fun backFromANoticeGivesTheKeyboardBackToItsRow() {
        show { LicensesScreen() }
        val figtree = hasContentDescription("Figtree, ", substring = true)
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.onNode(figtree).performScrollTo().performClick()
        compose.onNode(figtree).assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(figtree and isFocused()).assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h320dp-xhdpi", fontScale = 2f)
    fun inTheSmallestWindowWithLargeTextTheEraseSheetStillReachesItsButtons() {
        val drive = DriveItem("c", "Example Drive With A Long Name", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, "Example Laptop 14", false, "c", false, {}, {}, {}, {}, asksForNotifications = true) }
        compose.onNodeWithText(s(R.string.drive_confirm_hold)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.drive_cancel)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.drive_confirm_title, "Example Drive With A Long Name (64 GB)")).performScrollTo().assertIsDisplayed()
    }
}

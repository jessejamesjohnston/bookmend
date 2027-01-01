package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.screens.AfterFlashGuide
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.driveName
import com.merrimentlabs.bookmend.ui.screens.sheetOpensFor
import com.merrimentlabs.bookmend.usb.DriveSize
import com.merrimentlabs.bookmend.ui.screens.DriveScreen
import com.merrimentlabs.bookmend.ui.screens.EraseScreen
import com.merrimentlabs.bookmend.ui.screens.FamilyScreen
import com.merrimentlabs.bookmend.ui.screens.FlashScreen
import com.merrimentlabs.bookmend.ui.screens.HoldToConfirmButton
import com.merrimentlabs.bookmend.ui.screens.IdentifyScreen
import com.merrimentlabs.bookmend.ui.screens.LicensesScreen
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.screens.VerificationChip
import com.merrimentlabs.bookmend.ui.screens.WelcomeScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow

/**
 * The choosing screens rendered in the brand colors, their states, and the
 * taps that move the wizard on ([WriteScreensTest] has the write and erase
 * screens). `./gradlew recordRoborazziDebug` saves the captures
 * (the README's screenshots come from here).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class ScreensTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val chromeOs = CatalogParser.chromeOs(CatalogFixtures.chromeOs, false)
    private val googlebooks = CatalogParser.googlebook(CatalogFixtures.googlebook)

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            BookmendTheme() {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }

    /**
     * Draws the screen for real (so drawing code runs and counts) and saves it
     * under build/outputs/roborazzi, where the README's screenshots come from.
     */
    private fun capture(name: String) =
        compose.onRoot().captureRoboImage(
            "build/outputs/roborazzi/$name.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
        )

    @Test
    fun welcome() {
        var started = false
        var file = false
        show { WelcomeScreen(onStart = { started = true }, onUseFile = { file = true }) }
        compose.onNodeWithText(s(R.string.welcome_title)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.welcome_need_title)).assertIsDisplayed()
        capture("welcome")
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
        assertTrue(started && file)
    }

    @Test
    fun family() {
        var chosen: DeviceFamily? = null
        show { FamilyScreen(selected = DeviceFamily.CHROMEBOOK, onChoose = { chosen = it }) }
        capture("family")
        compose.onNodeWithText(s(R.string.family_googlebook)).performClick()
        assertEquals(DeviceFamily.GOOGLEBOOK, chosen)
    }

    @Test
    fun identifyWhileTheCatalogLoads() {
        show { IdentifyScreen(CatalogState.Loading, { IdentifyResult.NoMatch(it) }, {}, {}, {}) }
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("SPHERION")
        compose.onNodeWithText(s(R.string.identify_browse)).assertIsDisplayed()
    }

    @Test
    fun identifyFindsAMatch() {
        var found: String? = null
        show {
            IdentifyScreen(CatalogState.Ready(chromeOs), { IdentifyResult.Match("Acer Chromebook 514") }, {}, { found = it }, {})
        }
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("SPHERION C4B")
        capture("identify")
        compose.onNodeWithText(s(R.string.identify_find)).performClick()
        assertEquals("Acer Chromebook 514", found)
    }

    @Test
    fun identifyExplainsAMiss() {
        show { IdentifyScreen(CatalogState.Ready(chromeOs), { IdentifyResult.NoMatch(it.trim()) }, {}, {}, {}) }
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("NOPE")
        compose.onNodeWithText(s(R.string.identify_find)).performClick()
        compose.onNodeWithText(s(R.string.identify_no_match)).assertIsDisplayed()
        // The refusal names the field and the way out; it never repeats what was typed.
        assertTrue("NOPE" !in s(R.string.identify_no_match) && "%" !in s(R.string.identify_no_match))
    }

    @Test
    fun identifyListsSeveralMatches() {
        var found: String? = null
        var browsed = false
        show {
            IdentifyScreen(CatalogState.Ready(chromeOs), { IdentifyResult.Several(listOf("One", "Two")) }, {}, { found = it }, { browsed = true })
        }
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("TWIN")
        compose.onNodeWithText(s(R.string.identify_find)).performClick()
        compose.onNodeWithText(s(R.string.identify_several)).assertIsDisplayed()
        compose.onNodeWithText("Two").performClick()
        compose.onNodeWithText(s(R.string.identify_browse)).performClick()
        assertEquals("Two", found)
        assertTrue(browsed)
    }

    @Test
    fun identifyOffersARetryOffline() {
        var retried = false
        show { IdentifyScreen(CatalogState.Unavailable, { IdentifyResult.NoMatch(it) }, { retried = true }, {}, {}) }
        compose.onNodeWithText(s(R.string.identify_find)).assertIsNotEnabled()
        compose.onNodeWithText(s(R.string.action_try_again)).performClick()
        assertTrue(retried)
    }

    @Test
    fun browserLoadingAndOffline() {
        var retried = false
        val state = androidx.compose.runtime.mutableStateOf<CatalogState>(CatalogState.Loading)
        show { ModelBrowserScreen(DeviceFamily.CHROMEBOOK, state.value, null, null, { retried = true }, {}) }
        compose.onNodeWithText(s(R.string.models_loading)).assertIsDisplayed()
        state.value = CatalogState.Unavailable
        compose.onNodeWithText(s(R.string.models_unavailable_title)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.action_try_again)).performClick()
        assertTrue(retried)
    }

    @Test
    fun browserPicksAModelAndAVersion() {
        val many = chromeOs + (1..20).map { chromeOs.first().copy(name = "Filler $it", url = "https://x/$it.zip", manufacturer = "Zeta") }
        var chosen: com.merrimentlabs.bookmend.data.CatalogImage? = null
        show { ModelBrowserScreen(DeviceFamily.CHROMEBOOK, CatalogState.Ready(many), null, null, {}, { chosen = it }) }
        compose.onNodeWithText("Acer").assertIsDisplayed()
        capture("models")
        compose.onNode(hasText(s(R.string.models_search))).performTextInput("514")
        compose.onNodeWithText("Acer Chromebook 514 (CB514-2H, CB514-2HT)").performClick()
        compose.onNodeWithText(s(R.string.models_channel_recommended)).assertIsDisplayed()
        capture("versions")
        compose.onNodeWithText(s(R.string.models_channel_beta)).performClick()
        compose.onNodeWithText(s(R.string.models_select_version)).performClick()
        assertEquals("BETA", chosen?.channel)
    }

    @Test @org.robolectric.annotation.Config(qualifiers = "w900dp-h700dp-xhdpi")
    fun pickingAModelPutsTheKeyboardAway() {
        // A foldable shows the list and the versions side by side, so the search field stays on
        // screen; picking a model must take its focus (and the keyboard with it), or the keyboard
        // hides "Use this version".
        val many = chromeOs + (1..20).map { chromeOs.first().copy(name = "Filler $it", url = "https://x/$it.zip", manufacturer = "Zeta") }
        show { ModelBrowserScreen(DeviceFamily.CHROMEBOOK, CatalogState.Ready(many), null, null, {}, {}) }
        compose.onNode(hasText(s(R.string.models_search))).performTextInput("Filler 1")
        compose.onNode(hasText(s(R.string.models_search), substring = true) and isFocused()).assertExists()
        compose.onNodeWithText("Filler 12").performClick()
        compose.onNodeWithText(s(R.string.models_select_version)).assertExists()
        compose.onNode(hasText(s(R.string.models_search), substring = true) and isFocused()).assertDoesNotExist()
    }

    @Test
    fun browserFindsNothingForANonsenseSearch() {
        val many = chromeOs + (1..20).map { chromeOs.first().copy(name = "Filler $it", url = "https://x/$it.zip") }
        show { ModelBrowserScreen(DeviceFamily.CHROMEBOOK, CatalogState.Ready(many), null, null, {}, {}) }
        compose.onNode(hasText(s(R.string.models_search))).performTextInput("qqqq")
        compose.onNodeWithText(s(R.string.models_none_found)).assertIsDisplayed()
    }

    @Test
    fun browserOpensAnExactMatchAndShowsGooglebookSizes() {
        show {
            ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(googlebooks), "HP Googlebook 14", googlebooks.last(), {}, {})
        }
        compose.onNodeWithText(s(R.string.models_size_line, "7.7 GB", "19.3 GB")).assertIsDisplayed()
    }

    @Test
    fun googlebookListExplainsMissingModels() {
        show { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(googlebooks), null, null, {}, {}) }
        compose.onNodeWithText(s(R.string.models_googlebook_note)).assertIsDisplayed()
        capture("googlebooks")
    }

    @Test
    fun driveWaitsForADrive() {
        show { DriveScreen(requiredBytes = 19_230_966_272, targetName = "HP Googlebook 14", eraseOnly = false, onConfirmed = {}) }
        compose.onNodeWithText(s(R.string.drive_requirement, "19.3 GB", "32 GB")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.drive_empty_title)).assertIsDisplayed()
        capture("drive")
    }

    @Test
    fun drivesShowWhatTheyAre() {
        val selected = mutableListOf<String>()
        val drives = listOf(
            DriveItem("a", "SanDisk Ultra", DriveCheck.NotChecked),
            DriveItem("b", "Kingston DataTraveler", DriveCheck.Checking),
            DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000))),
            DriveItem("d", "Old stick", DriveCheck.Done(DriveSize.Known(4_000_000_000))),
            DriveItem("e", "Card reader", DriveCheck.Done(DriveSize.Unknown)),
            DriveItem("f", "Busy drive", DriveCheck.Done(DriveSize.Unusable(s(R.string.error_claim_interface)))),
        )
        show {
            DrivePicker(drives, 4_500_000_000, "Acer Chromebook 514", false, null, false, { selected += it }, {}, {}, {})
        }
        for (text in listOf(s(R.string.drive_tap_to_check), s(R.string.drive_checking), "64 GB", s(R.string.drive_too_small, "4 GB", "4.5 GB"), s(R.string.error_claim_interface))) {
            assertTrue(text, compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        capture("drives")
        compose.onAllNodesWithText("SanDisk Ultra")[0].performClick()
        assertEquals(listOf("a"), selected)
    }

    @Test
    fun theEraseSheetNamesTheDriveAndNeedsAHold() {
        var confirmed: String? = null
        var dismissed = 0
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, "Acer Chromebook 514", false, "c", false, {}, { confirmed = it }, { dismissed++ }, {}) }
        compose.onNodeWithText(s(R.string.drive_confirm_title, "Samsung BAR (64 GB)")).assertExists()
        compose.onNodeWithText(s(R.string.drive_confirm_body, "Acer Chromebook 514")).assertExists()
        capture("confirm")
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText(s(R.string.drive_confirm_hold))).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_500)
        // Full now, so it reads "Holding…": let go.
        compose.onNode(hasText(s(R.string.drive_confirm_holding))).performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(s(R.string.drive_cancel)).performClick()
        assertEquals("c", confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun theEraseOnlySheetSaysNothingIsWritten() {
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, null, true, "c", false, {}, {}, {}, {}) }
        compose.onNodeWithText("Hold to erase").assertExists()
        compose.onNodeWithText("Hold to erase and write").assertDoesNotExist()
        compose.onNodeWithText("You'll lose the files on this drive, though recovery tools could still find some").assertExists()
    }

    @Test
    fun theSheetForAnImageFileSaysWhatReplacesTheDrive() {
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, null, false, "c", false, {}, {}, {}, {}) }
        compose.onNodeWithText("You'll lose the files on this drive. The image file is written to it.").assertExists()
    }

    @Test
    fun theDriveSizeAskedForIsTheSizeAccepted() {
        // A real catalog image just under 8 billion bytes, and a drive sold as 8 GB that holds 7.8 billion.
        val image = 7_820_313_088L
        val drives = listOf(
            DriveItem("a", "Small drive", DriveCheck.Done(DriveSize.Known(7_800_000_000))),
            DriveItem("b", "Big enough", DriveCheck.Done(DriveSize.Known(7_950_000_000))),
        )
        show { DrivePicker(drives, image, "Lenovo Chromebook", false, null, false, {}, {}, {}, {}) }
        // What the screen asks for is the real figure it enforces, and a drive size that is sure to hold it.
        compose.onNodeWithText(s(R.string.drive_requirement, "7.9 GB", "16 GB")).assertExists()
        compose.onNodeWithText(s(R.string.drive_too_small, "7.8 GB", "7.9 GB")).assertExists()
        compose.onNodeWithText("7.9 GB").assertExists()
    }

    @Test
    fun aDriveJustBiggerThanTheImageButUnderTheFigureAskedForIsTooSmall() {
        // 7.85 billion bytes holds the 7.82 billion byte image exactly, but the screen asked for 7.9 GB.
        val drives = listOf(DriveItem("a", "Close call", DriveCheck.Done(DriveSize.Known(7_850_000_000))))
        show { DrivePicker(drives, 7_820_313_088L, "Lenovo Chromebook", false, null, false, {}, {}, {}, {}) }
        compose.onNodeWithText(s(R.string.drive_too_small, "7.8 GB", "7.9 GB")).assertExists()
    }

    @Test
    fun theWelcomeDoesNotPromiseOneDriveSizeForEveryChromebook() {
        // Measured from Google's catalogs: most images fit 8 GB, ChromeOS Flex and a few models need 16, Googlebooks 32.
        val line = s(R.string.welcome_need_drive)
        // "Most" is the promise; the model page says the exact size.
        assertTrue(line, "Most Chromebooks" in line && "32" in line)
    }

    @Test
    fun aRefusedPermissionIsExplained() {
        var dismissed = false
        show { DrivePicker(emptyList(), null, null, true, null, true, {}, {}, {}, { dismissed = true }) }
        compose.onNodeWithText(s(R.string.permission_denied_usb)).assertExists()
        compose.onNodeWithText(s(R.string.action_ok)).performClick()
        assertTrue(dismissed)
    }

    @Test
    fun driveNamesComeFromTheDrive() {
        assertEquals("SanDisk Ultra", driveName(" SanDisk ", "Ultra", "USB drive"))
        assertEquals("Kingston", driveName("Kingston", "Kingston", "USB drive"))
        assertEquals("USB drive", driveName(null, "  ", "USB drive"))
        // The product already names the maker: said once.
        assertEquals("SSK Storage", driveName("SSK", "SSK Storage", "USB drive"))
        assertEquals("SanDisk Ultra Fit", driveName("SANDISK", "SanDisk Ultra Fit", "USB drive"))
        // Only a whole word counts.
        assertEquals("Sam SamsungDrive", driveName("Sam", "SamsungDrive", "USB drive"))
        assertEquals("Patriot", driveName("Patriot", "", "USB drive"))
    }

    @Test
    fun theEraseSheetOpensOnlyForASizeThatWasReadAndFits() {
        assertTrue(sheetOpensFor(DriveSize.Known(64_000_000_000), null))
        assertTrue(sheetOpensFor(DriveSize.Known(64_000_000_000), 8_000_000_000))
        assertTrue("too small", !sheetOpensFor(DriveSize.Known(4_000_000_000), 8_000_000_000))
        assertTrue("size unread", !sheetOpensFor(DriveSize.Unknown, null))
        assertTrue("unusable", !sheetOpensFor(DriveSize.Unusable("no"), null))
    }

    @Test
    fun aUasDriveNotYetSelectedReadsAsAPlainInvitationNotAFailure() {
        val drive = DriveItem("c", "SSK Storage", DriveCheck.Done(DriveSize.AwaitingSelection))
        show { DrivePicker(listOf(drive), null, null, true, "c", false, {}, {}, {}, {}) }
        compose.onNodeWithText(s(R.string.drive_select_to_read)).assertExists()
        compose.onNodeWithText(s(R.string.drive_size_unread)).assertDoesNotExist()
        compose.onNodeWithText("Hold to erase").assertDoesNotExist()
        assertTrue(!sheetOpensFor(DriveSize.AwaitingSelection, null))
    }

    @Test
    fun aDriveWhoseSizeWasntReadSaysSoAndGetsNoSheet() {
        val drive = DriveItem("c", "SSK Storage", DriveCheck.Done(DriveSize.Unknown))
        // Even asked to confirm it, the sheet doesn't open without a size.
        show { DrivePicker(listOf(drive), null, null, true, "c", false, {}, {}, {}, {}) }
        compose.onNodeWithText(s(R.string.drive_size_unread)).assertExists()
        compose.onNodeWithText("Hold to erase").assertDoesNotExist()
        compose.onNodeWithText(s(R.string.drive_confirm_title, "SSK Storage")).assertDoesNotExist()
    }


    @Test
    fun holdToConfirmRunsOnlyOnAFullHold() {
        var confirmed = 0
        show { HoldToConfirmButton("Hold", "Keep holding", onConfirm = { confirmed++ }, holdMillis = 600) }
        // No instant action for a screen reader: with one on, the sheet confirms by a dialog instead.
        compose.onNode(hasText("Hold")).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))

        compose.mainClock.autoAdvance = false
        compose.onNode(hasText("Hold")).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("Keep holding").assertIsDisplayed()
        compose.onNodeWithText("Keep holding").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(400)
        assertEquals("let go early: nothing happens", 0, confirmed)

        compose.onNode(hasText("Hold")).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(800)
        assertEquals(1, confirmed)
    }

    @Test
    fun guidesUseEachFamilysKeys() {
        show {
            androidx.compose.foundation.layout.Column {
                VerificationChip(UsbFlasher.Verification.AUTHENTIC)
                VerificationChip(UsbFlasher.Verification.WRITE_VERIFIED)
                VerificationChip(UsbFlasher.Verification.SKIPPED)
                AfterFlashGuide(DeviceFamily.GOOGLEBOOK)
                AfterFlashGuide(DeviceFamily.CHROMEBOOK)
            }
        }
        compose.onNodeWithText(s(R.string.flash_verified_chip)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.guide_keys_googlebook)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.guide_keys_chromebook)).assertExists()
        // Only a Chromebook guide has the tablet line (one match, though both guides show).
        compose.onNodeWithText(s(R.string.guide_keys_tablet)).assertExists()
    }

    @Test
    fun licensesShowTheirText() {
        show { LicensesScreen() }
        compose.onNode(hasContentDescription("Figtree, ", substring = true)).performScrollTo().assertExists()
        compose.onNode(hasContentDescription("Bookmend, Apache License 2.0")).performScrollTo().performClick()
        compose.onNodeWithText("TERMS AND CONDITIONS FOR USE", substring = true).assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("TERMS AND CONDITIONS FOR USE", substring = true).assertDoesNotExist()
    }

    @Test
    fun stepsReadAsOnePhrase() {
        show { WizardSteps(current = 2) }
        compose.onNode(hasContentDescription(s(R.string.step_progress_description, 2, 3, s(R.string.step_label_drive)))).assertExists()
    }

    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }

    private fun wizardWith(vararg catalogs: Pair<String, String>) = WizardViewModel(
        SavedStateHandle(),
        RecoveryRepository(CatalogFetcher { url -> catalogs.toMap()[url] ?: throw IOException("offline") }, Dispatchers.Unconfined)
    )

    @Test
    fun aChromebookIsFoundByItsHardwareId() {
        val wizard = wizardWith(RecoveryRepository.CHROMEOS_URL to CatalogFixtures.chromeOs)
        show { RecoveryApp(wizard = wizard) }
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        compose.onNodeWithText(s(R.string.family_chromebook)).performClick()
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("SPHERION C4B")
        compose.onNodeWithText(s(R.string.identify_find)).performClick()
        compose.onNodeWithText(s(R.string.models_channel_recommended)).assertExists()
        compose.onNode(hasContentDescription(s(R.string.action_back))).performClick()
        compose.onNode(hasContentDescription(s(R.string.action_back))).performClick()
        compose.onNodeWithText(s(R.string.identify_browse)).performClick()
        compose.onNodeWithText("Lenovo").assertExists()
    }

    @Test
    fun theFlashAndEraseRoutesWriteOnlyAfterAHold() {
        val wizard = wizardWith(RecoveryRepository.GOOGLEBOOK_URL to CatalogFixtures.googlebook)
        val connector = FakeDriveConnector(FakeMassStorage(65_536))
        val image = zipOf("image.bin" to diskImage(100_000))
        lateinit var nav: androidx.navigation.NavHostController
        show {
            nav = androidx.navigation.compose.rememberNavController()
            RecoveryApp(wizard = wizard, navController = nav, flasher = { app -> UsbFlasher(app, connector, BytesSource(image, true)) })
        }
        wizard.chooseFamily(DeviceFamily.GOOGLEBOOK)
        wizard.chooseImage((wizard.catalog.value as CatalogState.Ready).images.first())

        // No hold: each route says so and leaves the drive alone, and the way on is the drive step.
        compose.runOnUiThread { nav.navigate(Route.Drive.pattern); nav.navigate(Route.Flash.pattern) }
        compose.onNodeWithText(s(R.string.interrupted_body_write)).assertExists()
        compose.onNodeWithText(s(R.string.interrupted_choose_drive)).performClick()
        compose.onNodeWithText(s(R.string.drive_title)).assertExists()
        compose.runOnUiThread { nav.navigate(Route.EraseDrive.pattern); nav.navigate(Route.EraseFlash.pattern) }
        compose.onNodeWithText(s(R.string.interrupted_body_erase)).assertExists()
        compose.onNodeWithText(s(R.string.action_back_to_home)).performClick()
        compose.onNodeWithText(s(R.string.welcome_title)).assertExists()
        assertEquals(0, connector.connects)

        // After a hold, the write runs (and fails the checksum here), and Close goes home.
        wizard.chooseImage((wizard.catalog.value as CatalogState.Ready).images.first())
        wizard.holdConfirmed(WriteGrant(device))
        compose.runOnUiThread { nav.navigate(Route.Flash.pattern) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription(s(R.string.action_home))).performClick()
        compose.onNodeWithText(s(R.string.welcome_title)).assertExists()
        assertEquals(1, connector.connects)

        wizard.holdConfirmed(WriteGrant(device))
        compose.runOnUiThread { nav.navigate(Route.EraseFlash.pattern) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.erase_success)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, connector.connects)
    }


    @Test
    fun theWholeWizardWalksToTheDriveStep() {
        val repo = RecoveryRepository(
            CatalogFetcher { url ->
                mapOf(RecoveryRepository.GOOGLEBOOK_URL to CatalogFixtures.googlebook)[url] ?: throw IOException("offline")
            },
            Dispatchers.Unconfined
        )
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        val routes = mutableListOf<Route?>()
        show { RecoveryApp(wizard = wizard, onRouteChanged = { routes += it }) }

        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        compose.onNodeWithText(s(R.string.family_googlebook)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("HP Googlebook 14").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("HP Googlebook 14").performClick()
        compose.onNodeWithText(s(R.string.models_select_version)).performClick()
        compose.onNodeWithText(s(R.string.drive_title)).assertIsDisplayed()
        compose.onNode(hasContentDescription(s(R.string.settings_title))).performClick()
        compose.onNode(hasContentDescription(s(R.string.licenses_title) + ", ", substring = true)).performScrollTo().performClick()
        compose.onNode(hasContentDescription("Figtree, ", substring = true)).assertExists()
        compose.onNode(hasContentDescription(s(R.string.action_back))).performClick()
        compose.onNode(hasContentDescription(s(R.string.action_back))).performClick()
        compose.onNode(hasContentDescription(s(R.string.action_more))).performClick()
        compose.onNodeWithText(s(R.string.menu_erase_drive)).performClick()
        compose.waitForIdle()

        val visited = routes.filterNotNull().filterIndexed { i, r -> i == 0 || routes.filterNotNull()[i - 1] != r }
        assertEquals(listOf(Route.Welcome, Route.Family, Route.Models, Route.Drive, Route.Settings, Route.Licenses, Route.Settings, Route.Drive, Route.EraseDrive), visited)
    }
}

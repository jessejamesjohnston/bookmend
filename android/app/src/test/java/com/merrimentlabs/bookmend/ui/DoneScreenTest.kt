package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The finished write, in the whole app: the headline says the drive is ready, the checksum fact
 * is said once, and everything (the guide's last step and the way out included) fits the window
 * without scrolling, on a laptop and on a phone either way up, at normal and 130% text (all but a
 * phone on its side at 130%, where only the guide scrolls).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class DoneScreenTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }

    /** A real write to the end: a catalog image whose checksum matches, so the drive is ready and checked. */
    private fun finishAWrite() {
        val image = diskImage(100_000)
        val zip = zipOf("image.bin" to image)
        val catalog = """[{"channel":"STABLE","name":"HP Chromebook 14","manufacturer":"HP",
            "url":"https://dl.google.com/x.zip","sha1":"${sha1Hex(zip)}","filesize":${image.size}}]"""
        val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { url ->
            mapOf(RecoveryRepository.CHROMEOS_URL to catalog)[url] ?: throw IOException("offline")
        }, Dispatchers.Unconfined))
        lateinit var nav: NavHostController
        compose.setContent {
            BookmendTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    nav = rememberNavController()
                    RecoveryApp(wizard = wizard, navController = nav, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), BytesSource(zip, true)) })
                }
            }
        }
        wizard.chooseFamily(DeviceFamily.CHROMEBOOK)
        wizard.chooseImage((wizard.catalog.value as CatalogState.Ready).images.first())
        wizard.holdConfirmed(WriteGrant(device))
        compose.runOnUiThread { nav.navigate(Route.Drive.pattern); nav.navigate(Route.Flash.pattern) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_verified_chip)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun SemanticsNodeInteraction.assertFullyOnScreen(what: String) {
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val node = fetchSemanticsNode().boundsInRoot
        assertTrue("$what at $node is not fully inside the window $window", node.top >= window.top && node.bottom <= window.bottom && node.height > 0)
    }

    private fun fits(capture: String) {
        finishAWrite()
        // Captured first, so a layout that fails leaves a picture of what it drew.
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/done-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNodeWithText(s(R.string.flash_success_verified)).assertFullyOnScreen("the headline")
        compose.onNodeWithText(s(R.string.flash_verified_chip)).assertFullyOnScreen("the checksum")
        compose.onNodeWithText(s(R.string.guide_insert)).assertFullyOnScreen("the guide's last step")
        compose.onNodeWithText(s(R.string.guide_erases)).assertFullyOnScreen("the guide's warning")
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertFullyOnScreen("Back to start")
    }

    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi")
    fun theHeadlineSaysReadyAndTheChecksumIsSaidOnce() {
        finishAWrite()
        assertEquals("Your recovery drive is ready", s(R.string.flash_success_verified))
        assertFalse(s(R.string.flash_success_verified).contains("checksum"))
        assertEquals("the checksum fact, once", 1, compose.onAllNodesWithText("checksum", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
    }

    @Test @Config(qualifiers = "w1280dp-h640dp-mdpi") fun fitsALaptopWindow() = fits("1280x640")
    @Test @Config(qualifiers = "w1280dp-h640dp-mdpi", fontScale = 1.3f) fun fitsALaptopWindowAt130() = fits("1280x640-130")
    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi") fun fitsTheDefaultWindow() = fits("1040x660")
    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi", fontScale = 1.3f) fun fitsTheDefaultWindowAt130() = fits("1040x660-130")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi") fun fitsAPhoneUpright() = fits("412x860")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi", fontScale = 1.3f) fun fitsAPhoneUprightAt130() = fits("412x860-130")
    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi") fun fitsAPhoneOnItsSide() = fits("915x380")

    /** The longest success there is: a stop that landed as the write finished, on a drive that didn't confirm saving. */
    private fun longestSuccess(capture: String) {
        val words = com.merrimentlabs.bookmend.util.joinSentences(s(R.string.flash_stopped_after_write), s(R.string.flash_saved_unconfirmed))
        compose.setContent {
            BookmendTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                        com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = words, isFinished = true, verification = UsbFlasher.Verification.CHECKSUM_ONLY),
                        DeviceFamily.GOOGLEBOOK, {}, {}
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/done-longest-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNodeWithText(words).assertFullyOnScreen("the headline")
        compose.onNodeWithText(s(R.string.flash_download_verified_chip)).assertFullyOnScreen("the checksum")
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertFullyOnScreen("Back to start")
    }

    /** A finished screen with no guide (an error, or a picked file): its button sits with its words, not at the window's foot. */
    private fun buttonStaysWithItsWords(state: com.merrimentlabs.bookmend.ui.screens.FlashUiState, button: Int, capture: String) {
        compose.setContent {
            BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { com.merrimentlabs.bookmend.ui.screens.FinishedLayout(state, null, {}, {}) } }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/done-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val words = compose.onNodeWithText(state.stepText).fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithText(s(button)).fetchSemanticsNode().boundsInRoot
        val gap = with(compose.density) { (action.top - words.bottom).toDp() }
        assertTrue("the button is $gap below its words", gap <= 120.dp)
    }

    @Test @Config(qualifiers = "w1040dp-h596dp-mdpi")
    fun aFailedCheckKeepsTryAgainWithItsWords() = buttonStaysWithItsWords(
        com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = s(R.string.error_drive_unplugged), isFinished = true, hasError = true, canRetry = true), R.string.flash_retry, "error-1040x596"
    )

    @Test @Config(qualifiers = "w1040dp-h596dp-mdpi")
    fun aPickedFileKeepsBackToStartWithItsWords() = buttonStaysWithItsWords(
        com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = s(R.string.flash_success_file), isFinished = true, verification = UsbFlasher.Verification.WRITE_VERIFIED), R.string.action_back_to_home, "file-1040x596"
    )

    /**
     * The longest message a stop whose erase didn't finish can end on, with both its buttons: the
     * words, Erase a USB drive and Back to start all fit without scrolling.
     */
    private fun longestStopErase(capture: String) {
        val flags = listOf(false, true)
        val outcomes = com.merrimentlabs.bookmend.usb.EraseFailure.entries.flatMap { failure ->
            flags.flatMap { written -> flags.flatMap { wiped -> flags.map { unplugged ->
                com.merrimentlabs.bookmend.ui.screens.stopEraseOutcome(failure, written, wiped, unplugged) { s(it) }
            } } }
        }
        val longest = outcomes.filter { it.offersErase }.maxBy { it.words.length }
        assertTrue("it is the longest of all", outcomes.all { it.words.length <= longest.words.length })
        compose.setContent {
            BookmendTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                        com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = longest.words, isFinished = true, hasError = true, offersErase = true),
                        null, onRetry = {}, onFinish = {}, onEraseDrive = {}
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/done-stop-erase-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNodeWithText(longest.words).assertFullyOnScreen("the words")
        compose.onNodeWithText(s(R.string.menu_erase_drive)).assertFullyOnScreen("Erase a USB drive")
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertFullyOnScreen("Back to start")
    }

    @Test @Config(qualifiers = "w1040dp-h596dp-mdpi") fun theLongestStopEraseFitsTheDefaultWindow() = longestStopErase("1040x596")
    @Test @Config(qualifiers = "w1040dp-h596dp-mdpi", fontScale = 1.3f) fun theLongestStopEraseFitsTheDefaultWindowAt130() = longestStopErase("1040x596-130")
    @Test @Config(qualifiers = "w412dp-h796dp-xxhdpi") fun theLongestStopEraseFitsAPhoneUpright() = longestStopErase("412x796")
    @Test @Config(qualifiers = "w412dp-h796dp-xxhdpi", fontScale = 1.3f) fun theLongestStopEraseFitsAPhoneUprightAt130() = longestStopErase("412x796-130")
    @Test @Config(qualifiers = "w915dp-h316dp-xxhdpi") fun theLongestStopEraseFitsAPhoneOnItsSide() = longestStopErase("915x316")

    // The screen below the 64dp top bar: the default window less its caption, and a phone either way up.
    @Test @Config(qualifiers = "w1040dp-h596dp-mdpi") fun theLongestSuccessFitsTheDefaultWindow() = longestSuccess("1040x596")
    @Test @Config(qualifiers = "w412dp-h796dp-xxhdpi") fun theLongestSuccessFitsAPhoneUpright() = longestSuccess("412x796")
    @Test @Config(qualifiers = "w915dp-h316dp-xxhdpi") fun theLongestSuccessFitsAPhoneOnItsSide() = longestSuccess("915x316")

    /**
     * Beyond what fits: a phone on its side at 130% text has 300dp of height under the top bar, and
     * the guide needs more than that even at the window's full width. The outcome and the way out
     * stay on screen, and only the guide's pane scrolls, to its last line.
     */
    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi", fontScale = 1.3f)
    fun onAPhoneOnItsSideAt130OnlyTheGuideScrolls() {
        finishAWrite()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/done-915x380-130.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNodeWithText(s(R.string.flash_success_verified)).assertFullyOnScreen("the headline")
        compose.onNodeWithText(s(R.string.flash_verified_chip)).assertFullyOnScreen("the checksum")
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertFullyOnScreen("Back to start")
        compose.onNodeWithText(s(R.string.guide_erases)).performScrollTo().assertFullyOnScreen("the guide's warning, scrolled to")
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertFullyOnScreen("Back to start, after the guide scrolled")
    }
}

package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * On every supported size the first screen's primary action, and everything
 * a person needs to read before taking it, is on screen without scrolling.
 * The sizes leave room for the system's own bars: a 13-inch laptop window
 * less its caption bar and shelf, and a phone on its side less its status bar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class FirstScreenFitsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = context.getString(id)

    private fun showApp() {
        val wizard = WizardViewModel(
            SavedStateHandle(),
            RecoveryRepository(CatalogFetcher { url -> mapOf(RecoveryRepository.CHROMEOS_URL to CatalogFixtures.chromeOs)[url] ?: throw IOException("offline") }, Dispatchers.Unconfined)
        )
        compose.setContent {
            BookmendTheme() {
                Surface(color = MaterialTheme.colorScheme.background) { RecoveryApp(wizard = wizard) }
            }
        }
    }

    /** The node lies wholly inside the window: nothing of it is clipped or scrolled away. */
    private fun SemanticsNodeInteraction.assertFullyOnScreen(what: String) {
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val node = fetchSemanticsNode().boundsInRoot
        assertTrue("$what at $node is not fully inside the window $window", node.top >= window.top && node.bottom <= window.bottom && node.height > 0)
    }

    private fun welcomeFits(capture: String) {
        showApp()
        compose.onNode(hasText(s(R.string.welcome_title))).assertFullyOnScreen("the title")
        compose.onNodeWithText(s(R.string.welcome_need_network)).assertFullyOnScreen("the last thing you need")
        compose.onNodeWithText(s(R.string.welcome_start)).assertFullyOnScreen("Get started")
        compose.onNodeWithText(s(R.string.menu_use_file)).assertFullyOnScreen("Use an image file")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/fit-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun welcomeFitsALaptopWindow() = welcomeFits("1280x800")

    @Test @Config(qualifiers = "w1280dp-h720dp-mdpi")
    fun welcomeFitsAShortLaptopWindow() = welcomeFits("1280x720")

    @Test @Config(qualifiers = "w1280dp-h640dp-mdpi")
    fun welcomeFitsALaptopWindowLessItsCaptionAndShelf() = welcomeFits("1280x640")

    // House sizes (rule 6), each less a 40dp caption: the Googlebook's normal window and the declared default.
    @Test @Config(qualifiers = "w1120dp-h660dp-mdpi")
    fun welcomeFitsTheGooglebooksNormalWindow() = welcomeFits("1120x660")

    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi")
    fun welcomeFitsTheDefaultWindow() = welcomeFits("1040x660")

    @Test @Config(qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 2.0f)
    fun atDoubleTextSizeGetStartedStaysOnScreenOnASmallPhone() {
        showApp()
        compose.onNodeWithText(s(R.string.welcome_start)).assertFullyOnScreen("Get started")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/fit-360x640-font2.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi")
    fun welcomeFitsAPhoneOnItsSide() = welcomeFits("915x380")

    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi")
    fun welcomeFitsAPhoneUpright() = welcomeFits("412x860")

    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi", fontScale = 2.0f)
    fun atDoubleTextSizeGetStartedStaysOnScreen() {
        showApp()
        compose.onNodeWithText(s(R.string.welcome_start)).assertFullyOnScreen("Get started")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/fit-412x860-font2.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi")
    fun identifyFitsAPhoneOnItsSide() {
        showApp()
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        compose.onNodeWithText(s(R.string.family_chromebook)).performClick()
        compose.onNode(hasText(s(R.string.identify_title))).assertFullyOnScreen("the title")
        compose.onNode(hasText(s(R.string.identify_field))).assertFullyOnScreen("the field to type in")
        compose.onNodeWithText(s(R.string.identify_find)).assertFullyOnScreen("Find my Chromebook")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/fit-identify-915x380.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}

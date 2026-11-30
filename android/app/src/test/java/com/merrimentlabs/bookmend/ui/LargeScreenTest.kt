package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.screens.WelcomeScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Wide windows (a Googlebook, a tablet) get the model list and its versions side by side; dark follows the system. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class LargeScreenTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val options = RoborazziOptions(taskType = RoborazziTaskType.Record)

    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun aWideWindowShowsListAndVersionsTogether() {
        val images = CatalogParser.chromeOs(com.merrimentlabs.bookmend.data.PictureCatalog.chromeOs, false)
        compose.setContent {
            BookmendTheme() {
                Surface(color = MaterialTheme.colorScheme.background) {
                    ModelBrowserScreen(DeviceFamily.CHROMEBOOK, CatalogState.Ready(images), null, null, {}, {})
                }
            }
        }
        compose.onAllNodesWithText("Acer Chromebook 514 (CB514-2H, CB514-2HT)")[0].performClick()
        // Both panes at once: the list's search and the detail's versions.
        assertTrue(compose.onAllNodesWithText(context.getString(R.string.models_search)).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText(context.getString(R.string.models_channel_recommended)).fetchSemanticsNodes().isNotEmpty())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/wide-models.png", roborazziOptions = options)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-night-xxhdpi")
    fun darkFollowsTheSystem() {
        compose.setContent {
            BookmendTheme(darkTheme = true) {
                Surface(color = MaterialTheme.colorScheme.background) { WelcomeScreen({}, {}) }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/welcome-dark.png", roborazziOptions = options)
    }
}

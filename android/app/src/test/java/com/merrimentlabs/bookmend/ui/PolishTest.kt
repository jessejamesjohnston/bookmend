package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.LicensesScreen
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.usb.DriveSize
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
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

/** The finish of the drive, model and license screens: focus, words and layout. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class PolishTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun show(keyboard: Boolean = false, content: @Composable () -> Unit) = compose.setContent {
        // A window a key has been pressed in, as on a laptop: clickable controls take focus there.
        if (keyboard) {
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
        }
        BookmendTheme { Surface { content() } }
    }

    @Test
    fun aTopBarIconsFocusRingIsDrawnInsideItsOwnBounds() {
        var primary = Color.Unspecified
        // The icon sits in a box clipped to its edges, as at a window's edge or under the bar's label.
        show(keyboard = true) {
            primary = MaterialTheme.colorScheme.primary
            Box(Modifier.size(40.dp).clipToBounds().testTag("edge")) {
                Box(Modifier.fillMaxSize().focusRing(CircleShape, inside = true).focusable())
            }
        }
        // The first key press puts the window in keyboard mode, where icon buttons take focus.
        repeat(3) {
            if (compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty()) compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        }
        compose.onNode(isFocused()).assertExists()
        compose.waitForIdle()
        val file = java.io.File("build/outputs/roborazzi/focus-ring-edge.png")
        compose.onNodeWithTag("edge").captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val image = javax.imageio.ImageIO.read(file)
        val want = primary.toArgb()
        // The middle of each edge, where a ring outside the bounds is cut off (a round ring
        // outside still shows at the corners, so they prove nothing).
        val w = image.width
        val h = image.height
        val edges = mapOf(
            "left" to (0 until 4).map { it to h / 2 }, "right" to (w - 4 until w).map { it to h / 2 },
            "top" to (0 until 4).map { w / 2 to it }, "bottom" to (h - 4 until h).map { w / 2 to it },
        )
        for ((edge, points) in edges) {
            assertTrue("the ring shows at the $edge edge", points.any { (x, y) -> image.getRGB(x, y) == want })
        }
    }

    @Test
    fun theWriteSheetSaysNotificationsAreAskedForNext() {
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, "Acer Chromebook 514", false, "c", false, {}, {}, {}, {}, asksForNotifications = true) }
        compose.onNodeWithText(s(R.string.drive_confirm_notifications)).assertExists()
    }

    @Test
    fun aDriveBeingAskedAboutSaysWhyAndWaits() {
        // The app's own line comes before Android's question, and the card can't start a second one.
        var selected = 0
        show { DrivePicker(listOf(DriveItem("a", "SanDisk Ultra", DriveCheck.AskingAccess)), 8_000_000_000, "HP Googlebook 14", false, null, false, { selected++ }, {}, {}, {}) }
        compose.onNodeWithText(s(R.string.drive_asking_access), substring = true).assertExists()
        compose.onNodeWithText(s(R.string.drive_tap_to_check), substring = true).assertDoesNotExist()
        // A card waiting for a tap says why the tap is wanted (house rule 17): Bookmend asks Android for access to read the size.
        assertTrue(s(R.string.drive_tap_to_check).contains("access") && s(R.string.drive_tap_to_check).contains("size"))
        compose.onNodeWithText("SanDisk Ultra", substring = true).performClick()
        assertTrue("a press while Android is asked does nothing", selected == 0)
    }

    @Test
    fun theEraseOnlySheetDoesNotMentionNotifications() {
        val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
        show { DrivePicker(listOf(drive), null, null, true, "c", false, {}, {}, {}, {}, asksForNotifications = false) }
        compose.onNodeWithText(s(R.string.drive_confirm_notifications)).assertDoesNotExist()
    }

    @Test
    fun aGooglebookVersionReadsAsADateNotABuildString() {
        val json = """[{"name":"HP Googlebook 14","manufacturer":"HP","channel":"STABLE","url":"https://dl.google.com/g.zip",
            "md5":"cc11","filesize":19230966272,"buildidentifier":"16693588_CL3B.260622.276.R5","dateupdated":"2026-11-06"}]"""
        val images = CatalogParser.googlebook(json)
        show { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(images), "HP Googlebook 14", null, {}, {}) }
        compose.onNodeWithText(s(R.string.models_channel_updated, "Nov 6, 2026")).assertExists()
        compose.onNodeWithText("16693588_CL3B", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun choosingAModelByKeyboardMovesFocusToItsVersions() {
        val json = """[{"name":"HP Googlebook 14","manufacturer":"HP","channel":"STABLE","url":"https://dl.google.com/g.zip","md5":"cc11","filesize":19230966272},
            {"name":"Lenovo Googlebook 15","manufacturer":"Lenovo","channel":"STABLE","url":"https://dl.google.com/h.zip","md5":"dd11","filesize":19069493760}]"""
        show(keyboard = true) { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(CatalogParser.googlebook(json)), null, null, {}, {}) }
        val hp = compose.onNode(hasText("HP Googlebook 14"))
        repeat(6) {
            if (compose.onAllNodes(isFocused() and hasText("HP Googlebook 14")).fetchSemanticsNodes().isEmpty()) {
                compose.onRoot().performKeyInput { pressKey(Key.Tab) }
            }
        }
        hp.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        // The two panes sit side by side; the next key press should land among the versions.
        compose.onNode(isFocused() and hasText(s(R.string.models_channel_stable), substring = true)).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h860dp", fontScale = 2.0f)
    fun aRefusalOnThePhoneScrollsWithTheContentNotTheButtons() {
        // Pinned under the buttons, a long note at 200% font squeezed the scrolling content to a sliver.
        show { com.merrimentlabs.bookmend.ui.screens.WelcomeScreen({}, {}, s(R.string.error_image_too_small)) }
        compose.onNode(hasText(s(R.string.error_image_too_small)) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasScrollAction()))
            .assertExists()
        compose.onNodeWithText(s(R.string.welcome_start)).assertIsDisplayed()
    }

    @Test
    fun licenseTextReflowsToTheWindow() {
        show { LicensesScreen() }
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Bookmend, Apache License 2.0")).performClick()
        // In the file this sentence breaks after "authorized by"; on screen it reads as one paragraph.
        compose.onNodeWithText("\"Licensor\" shall mean the copyright owner or entity authorized by the copyright owner that is granting the License.", substring = true)
            .performScrollTo().assertExists()
    }
}

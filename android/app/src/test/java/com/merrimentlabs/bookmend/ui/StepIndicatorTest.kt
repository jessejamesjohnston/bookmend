package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The step indicator in the top bar starts where the step's content starts. In a wide window the
 * content is a centered column, and an indicator left at the window's edge reads as belonging to
 * nothing; on a phone the column fills the window and the indicator keeps its place after back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepIndicatorTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var nav: NavHostController
    private lateinit var wizard: WizardViewModel

    private fun openFamilyStep() {
        wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { throw IOException("offline") }, Dispatchers.Unconfined))
        compose.setContent { BookmendTheme { Surface { nav = rememberNavController(); RecoveryApp(wizard = wizard, navController = nav) } } }
        compose.onNode(hasText(context.getString(R.string.welcome_start)) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun chromebook() = compose.onNode(hasText(context.getString(R.string.family_chromebook)) and hasClickAction())
    private fun steps() = compose.onNode(hasContentDescription("Step 1 of 3: Device"))
    private fun back() = compose.onNode(hasContentDescription(context.getString(R.string.action_back)))
    private fun identifyTitle() = compose.onNode(hasText(context.getString(R.string.identify_title)))
    private fun SemanticsNodeInteraction.box(): Rect = fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }

    private fun startsWithTheContent() {
        openFamilyStep()
        assertEquals("on the family step", chromebook().box().left, steps().box().left, 1f)
        chromebook().performClick()
        compose.waitForIdle()
        assertEquals("on the identify step", identifyTitle().box().left, steps().box().left, 1f)
    }

    /** The drive step has no actions and the usual 600dp column; no drive is plugged in, and none is held. */
    private fun startsWithTheDriveStep() {
        openFamilyStep()
        compose.runOnIdle { wizard.chooseLocalImage("content://files/image.bin"); nav.navigate(Route.Drive.pattern) }
        compose.waitForIdle()
        val steps = compose.onNode(hasContentDescription("Step 2 of 3: Drive")).box()
        val title = compose.onNode(hasText(context.getString(R.string.drive_title))).box()
        assertEquals("on the drive step", title.left, steps.left, 1f)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun onTheDriveStepOnATabletOnItsSide() = startsWithTheDriveStep()
    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi") fun onTheDriveStepOnATabletUpright() = startsWithTheDriveStep()

    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun onATabletOnItsSide() = startsWithTheContent()
    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi") fun onATabletUpright() = startsWithTheContent()
    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi") fun inTheDeclaredWindow() = startsWithTheContent()

    @Test @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    fun onAPhoneItKeepsItsPlaceAfterBack() {
        openFamilyStep()
        val steps = steps().box()
        val back = back().box()
        assertTrue("after back: $steps, $back", steps.left >= back.right)
        assertTrue("next to back, as before: $steps, $back", steps.left - back.right <= with(compose.density) { 24.dp.toPx() })
    }

    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi")
    fun besideTheActionsOnAPhoneOnItsSideItKeepsItsPlaceAfterBack() {
        openFamilyStep()
        chromebook().performClick()
        compose.waitForIdle()
        // Identify puts its buttons beside the content here, so the content starts at the window's edge.
        val steps = steps().box()
        val back = back().box()
        assertTrue("after back: $steps, $back", steps.left >= back.right)
        assertTrue("next to back, as before: $steps, $back", steps.left - back.right <= with(compose.density) { 24.dp.toPx() })
    }
}

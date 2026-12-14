package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.FamilyScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The two choices on the family screen are the same width and the same height at every window
 * size and text size, though their words differ in length, whether they sit side by side or stack.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class FamilyCardsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun sameSize(capture: String) {
        compose.setContent { BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { FamilyScreen(selected = null, onChoose = {}) } } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/family-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        // Sizes as laid out: a card scrolled partly out of view still has its whole size.
        val chromebook = card(R.string.family_chromebook)
        val googlebook = card(R.string.family_googlebook)
        assertTrue("widths differ: $chromebook and $googlebook", abs(chromebook.width - googlebook.width) <= 1f)
        assertTrue("heights differ: $chromebook and $googlebook", abs(chromebook.height - googlebook.height) <= 1f)
        assertTrue("the cards overlap: $chromebook and $googlebook", !chromebook.overlaps(googlebook))
        val window = compose.onRoot().fetchSemanticsNode().size.width
        assertTrue("a card runs off the window", chromebook.right <= window && googlebook.right <= window)
        // Each name is one line: a card too narrow for it used to break "Chromebook" mid-word.
        for (name in listOf(R.string.family_chromebook, R.string.family_googlebook)) assertEquals(context.getString(name), 1, lines(name))
    }

    private fun card(name: Int): Rect {
        val node = compose.onNodeWithText(context.getString(name)).fetchSemanticsNode()
        return Rect(node.positionInRoot, node.size.toSize())
    }

    private fun lines(name: Int): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(context.getString(name), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().lineCount
    }

    /**
     * On a laptop window and a tablet, where the choices sit side by side, the longer hint (the
     * Googlebook's) takes at most two lines, so neither choice looks cramped; the two stay equal.
     */
    private fun hintsFitTwoLines(capture: String) {
        sameSize(capture)
        for (hint in listOf(R.string.family_chromebook_hint, R.string.family_googlebook_hint)) {
            assertTrue("${context.getString(hint)} takes ${lines(hint)} lines", lines(hint) <= 2)
        }
        val chromebook = card(R.string.family_chromebook)
        val googlebook = card(R.string.family_googlebook)
        assertEquals("side by side", chromebook.top, googlebook.top, 1f)
    }

    /** The two choices sit 8dp apart, the family's gap between stacked items, side by side too. */
    private fun eightApart(sideBySide: Boolean) {
        compose.setContent { BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { FamilyScreen(selected = null, onChoose = {}) } } }
        val chromebook = card(R.string.family_chromebook)
        val googlebook = card(R.string.family_googlebook)
        val gap = if (sideBySide) googlebook.left - chromebook.right else googlebook.top - chromebook.bottom
        assertEquals("the gap between the cards, in dp", 8f, with(compose.density) { gap.toDp().value }, 0.5f)
    }

    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi") fun stackedOnAPhoneTheCardsAreEightApart() = eightApart(sideBySide = false)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun sideBySideOnATabletTheCardsAreEightApart() = eightApart(sideBySide = true)

    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi") fun theHintsFitTwoLinesInTheDeclaredWindow() = hintsFitTwoLines("hints-1040x700")
    @Test @Config(qualifiers = "w1120dp-h700dp-mdpi") fun theHintsFitTwoLinesAt1120() = hintsFitTwoLines("hints-1120x700")
    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi") fun theHintsFitTwoLinesAt1280() = hintsFitTwoLines("hints-1280x800")
    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi") fun theHintsFitTwoLinesOnATablet() = hintsFitTwoLines("hints-800x1280")

    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi") fun onALaptop() = sameSize("1280x800")
    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi") fun inTheDefaultWindow() = sameSize("1040x660")
    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi", fontScale = 1.3f) fun onALaptopAt130() = sameSize("1280x800-130")
    @Test @Config(qualifiers = "w1280dp-h640dp-mdpi", fontScale = 2f) fun onAShortLaptopAt200() = sameSize("1280x640-200")
    @Test @Config(qualifiers = "w600dp-h900dp-xhdpi", fontScale = 1.3f) fun onASmallTabletAt130() = sameSize("600x900-130")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi") fun onAPhone() = sameSize("412x860")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi", fontScale = 1.3f) fun onAPhoneAt130() = sameSize("412x860-130")
    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi", fontScale = 2f) fun onASmallPhoneAt200() = sameSize("360x740-200")
    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi") fun onAPhoneOnItsSide() = sameSize("915x380")
    @Test @Config(qualifiers = "w915dp-h380dp-xxhdpi", fontScale = 1.3f) fun onAPhoneOnItsSideAt130() = sameSize("915x380-130")
}

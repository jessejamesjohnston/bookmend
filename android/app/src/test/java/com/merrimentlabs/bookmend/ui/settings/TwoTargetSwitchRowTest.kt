package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two-target row: the row does one thing, the switch another, the same at every width, mirrored right to left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class TwoTargetSwitchRowTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val line = "Select to check now. The switch checks weekly."
    private var checked by mutableStateOf(false)
    private var presses by mutableIntStateOf(0)
    private lateinit var inputMode: InputModeManager

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                BookmendTheme {
                    inputMode = LocalInputModeManager.current
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.padding(16.dp)) {
                            RowsCard {
                                SettingsRow(Icons.Outlined.Gavel, "License", "Apache License 2.0", RowGoes.BROWSER) {}
                                RowDivider()
                                TwoTargetSwitchRow(Icons.Outlined.SystemUpdate, "Check for updates", line, { presses++ }, checked, { checked = it }, "Check weekly")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun row(): SemanticsNodeInteraction = compose.onNode(hasContentDescription("Check for updates, ", substring = true) and hasClickAction())
    private fun switch(): SemanticsNodeInteraction = compose.onNode(hasContentDescription("Check weekly") and hasClickAction())
    private fun other(): SemanticsNodeInteraction = compose.onNode(hasContentDescription("License, ", substring = true))
    private fun SemanticsNodeInteraction.box(): Rect = fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
    private fun SemanticsNodeInteraction.inWindow(): Rect = fetchSemanticsNode().boundsInWindow
    private fun px(dp: Float) = with(compose.density) { dp.dp.toPx() }

    @Test
    fun theRowIsAButtonThatSaysItsLineAndTheSwitchIsLabeledWithItsState() {
        show()
        val r = row().fetchSemanticsNode().config
        assertEquals(Role.Button, r.getOrNull(SemanticsProperties.Role))
        assertEquals("Check for updates, $line", r[SemanticsProperties.ContentDescription].single())
        val s = switch().fetchSemanticsNode().config
        assertEquals(Role.Switch, s.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.Off, s.getOrNull(SemanticsProperties.ToggleableState))
    }

    @Test
    fun pressingTheSwitchDoesNotCheckAndPressingTheRowDoesNotFlipTheSwitch() {
        show()
        switch().performClick()
        assertTrue(checked)
        assertEquals("the switch started no check", 0, presses)
        row().performClick()
        assertEquals(1, presses)
        assertTrue("the row left the switch as it was", checked)
    }

    @Test
    fun eachTargetIsAtLeast48Square() {
        show()
        for (target in listOf(row(), switch())) {
            val b = target.box()
            assertTrue("$b", b.width >= px(48f) - 0.5f && b.height >= px(48f) - 0.5f)
        }
    }

    @Test
    fun theKeyboardReachesTheRowThenTheSwitch() {
        show()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        row().requestFocus()
        row().assertIsFocused()
        row().performKeyInput { pressKey(Key.Tab) }
        switch().assertIsFocused()
        switch().performKeyInput { pressKey(Key.Spacebar) }
        assertTrue(checked)
        assertEquals(0, presses)
    }

    /** Same arrangement at every width: the switch on the row's line, at the far end, meeting the other rows' trailing icons. */
    private fun sameArrangement(capture: String) {
        show()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/two-target-$capture.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val r = row().box()
        val s = switch().box()
        val o = other().box()
        assertTrue("the switch is beside the row, not below it", s.top < r.bottom && s.bottom > r.top)
        assertTrue("the row ends before the switch", r.right <= s.left)
        // Drawn pixels, not layout boxes: the switch's track ends where the link icon's glyph ends.
        val image = DrawnEdge.window(compose.activity)
        val ow = other().inWindow()
        val iconEnd = DrawnEdge.end(image, ow, ow.right)
        val switchEnd = DrawnEdge.end(image, switch().inWindow(), ow.right)
        assertEquals("the switch's drawn end meets the other rows' drawn icons", iconEnd, switchEnd, px(2f))
        assertFalse("nothing overlaps", r.overlaps(s))
    }

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun onANarrowPhone() = sameArrangement("360")
    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi", fontScale = 2f) fun onANarrowPhoneAt200() = sameArrangement("360-200")
    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi") fun onATablet() = sameArrangement("800x1280")
    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi") fun inTheDeclaredWindow() = sameArrangement("1040x700")
    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi") fun onALaptop() = sameArrangement("1280x800")

    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi")
    fun rightToLeftMirrors() {
        show(LayoutDirection.Rtl)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/two-target-rtl.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("the switch is at the left end, the row to its right", switch().box().right <= row().box().left)
    }
}

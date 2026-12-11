package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.IdentifyScreen
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.settings.DrawnEdge
import com.merrimentlabs.bookmend.ui.settings.RowDivider
import com.merrimentlabs.bookmend.ui.settings.RowGoes
import com.merrimentlabs.bookmend.ui.settings.RowsCard
import com.merrimentlabs.bookmend.ui.settings.SettingsRow
import com.merrimentlabs.bookmend.ui.settings.TwoTargetSwitchRow
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.ui.theme.FocusRingWidth
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * A row that fills its container shows its whole focus ring, read from the drawn pixels: a ring
 * drawn beyond the row's bounds is cut off by a card's clip or a window's edge, or painted over by
 * the row beside it, and then nothing says where Tab is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowFocusRingTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var inputMode: InputModeManager
    private var accent = 0

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        BookmendTheme {
            inputMode = LocalInputModeManager.current
            accent = MaterialTheme.colorScheme.primary.toArgb()
            Surface(color = MaterialTheme.colorScheme.background) { content() }
        }
    }

    /**
     * Focuses [row] as the keyboard does and returns the sides where no pixel of the ring's color is
     * drawn at the middle of the row's edge, looking two ring widths to either side of it.
     */
    private fun sidesWithoutARing(row: SemanticsNodeInteraction): List<String> {
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        row.requestFocus()
        compose.waitForIdle()
        row.assertIsFocused()
        val image = DrawnEdge.window(compose.activity)
        val box = row.fetchSemanticsNode().boundsInWindow
        val reach = ceil(with(compose.density) { FocusRingWidth.toPx() } * 2).toInt()
        fun near(edge: Float, limit: Int) = (edge.toInt() - reach until edge.toInt() + reach).filter { it in 0 until limit }
        val midX = box.center.x.toInt()
        val midY = box.center.y.toInt()
        val drawn = mapOf(
            "left" to near(box.left, image.width).any { image.getPixel(it, midY) == accent },
            "right" to near(box.right, image.width).any { image.getPixel(it, midY) == accent },
            "top" to near(box.top, image.height).any { image.getPixel(midX, it) == accent },
            "bottom" to near(box.bottom, image.height).any { image.getPixel(midX, it) == accent },
        )
        return drawn.filterValues { !it }.keys.toList()
    }

    private fun settingsRow(title: String) = compose.onNode(hasContentDescription("$title, ", substring = true) and hasClickAction())

    @Test
    fun aCardsOnlyRowShowsItsRingOnEverySide() {
        show { Column(Modifier.padding(16.dp)) { RowsCard { SettingsRow(Icons.Outlined.Gavel, "Only", "The one row", RowGoes.IN_APP) {} } } }
        assertEquals(emptyList<String>(), sidesWithoutARing(settingsRow("Only")))
    }

    @Test
    fun aRowBetweenTwoOthersShowsItsRingOnEverySide() {
        show {
            Column(Modifier.padding(16.dp)) {
                RowsCard {
                    SettingsRow(Icons.Outlined.Gavel, "First", "Above", RowGoes.BROWSER) {}
                    RowDivider()
                    SettingsRow(Icons.Outlined.Gavel, "Middle", "Between", RowGoes.BROWSER) {}
                    RowDivider()
                    SettingsRow(Icons.Outlined.Gavel, "Last", "Below", RowGoes.BROWSER) {}
                }
            }
        }
        assertEquals(emptyList<String>(), sidesWithoutARing(settingsRow("Middle")))
    }

    @Test
    fun aTwoTargetRowShowsItsRingOnEverySide() {
        show {
            Column(Modifier.padding(16.dp)) {
                RowsCard {
                    SettingsRow(Icons.Outlined.Gavel, "First", "Above", RowGoes.BROWSER) {}
                    RowDivider()
                    TwoTargetSwitchRow(Icons.Outlined.Gavel, "Check", "Checks now", {}, false, {}, "Weekly")
                    RowDivider()
                    SettingsRow(Icons.Outlined.Gavel, "Last", "Below", RowGoes.BROWSER) {}
                }
            }
        }
        assertEquals(emptyList<String>(), sidesWithoutARing(settingsRow("Check")))
    }

    private val models = CatalogParser.chromeOs(CatalogFixtures.chromeOs, false).first().let { base ->
        (1..20).map { base.copy(name = "Model $it", url = "https://example.test/$it.zip", manufacturer = "Maker") }
    }

    @Test
    fun aModelInTheListShowsItsRingOnEverySide() {
        show { ModelBrowserScreen(DeviceFamily.CHROMEBOOK, CatalogState.Ready(models), null, null, {}, {}) }
        assertEquals(emptyList<String>(), sidesWithoutARing(compose.onNode(hasText("Model 10") and hasClickAction())))
    }

    @Test
    fun oneOfSeveralMatchesShowsItsRingOnEverySide() {
        show { IdentifyScreen(CatalogState.Ready(models), { IdentifyResult.Several(listOf("One", "Two")) }, {}, {}, {}) }
        compose.onNode(hasText(context.getString(R.string.identify_field))).performTextInput("TWIN")
        compose.onNodeWithText(context.getString(R.string.identify_find)).performClick()
        assertEquals(emptyList<String>(), sidesWithoutARing(compose.onNode(hasText("One") and hasClickAction())))
    }
}

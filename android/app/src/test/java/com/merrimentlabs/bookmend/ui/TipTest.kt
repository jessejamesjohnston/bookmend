package com.merrimentlabs.bookmend.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The name a button without words shows under a resting mouse pointer. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class TipTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(keyboard: Boolean = false) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val config = Configuration(LocalConfiguration.current)
            if (keyboard) {
                config.keyboard = Configuration.KEYBOARD_QWERTY
                config.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
            }
            CompositionLocalProvider(LocalConfiguration provides config) {
                BookmendTheme {
                    Surface {
                        Tip("Settings", Modifier.padding(80.dp), key = R.string.key_settings) {
                            IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = "gear" }) {}
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
    }

    private val gear get() = compose.onNodeWithContentDescription("gear")
    private fun reads(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the name shows once the pointer rests, stays, and goes when it leaves`() {
        show()
        gear.performMouseInput { moveTo(center) }
        compose.mainClock.advanceTimeBy(TIP_DELAY_MS - 200)
        assertFalse("not while only passing over", reads("Settings"))
        compose.mainClock.advanceTimeBy(600)
        assertTrue(reads("Settings"))
        compose.mainClock.advanceTimeBy(10_000)
        assertTrue("as long as the pointer rests there", reads("Settings"))
        gear.performMouseInput { moveTo(Offset(-60f, -60f)) }
        compose.mainClock.advanceTimeBy(1_000)
        assertFalse(reads("Settings"))
    }

    @Test
    fun `a press puts the name away`() {
        show()
        gear.performMouseInput { moveTo(center) }
        compose.mainClock.advanceTimeBy(1_000)
        gear.performMouseInput { press(); release() }
        compose.mainClock.advanceTimeBy(1_000)
        assertFalse(reads("Settings"))
    }

    @Test
    fun `with a keyboard the name carries the shortcut`() {
        show(keyboard = true)
        gear.performMouseInput { moveTo(center) }
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue(reads("Settings (Ctrl+,)"))
    }

    @Test
    fun `keyboard focus alone shows nothing`() {
        show(keyboard = true)
        gear.requestFocus()
        compose.mainClock.advanceTimeBy(2_000)
        assertFalse(reads("Settings (Ctrl+,)"))
    }

    /** A new icon button without a name under the pointer fails here. */
    @Test
    fun `every icon button in the app has one`() {
        val without = File("src/main").walk().filter { it.extension == "kt" }.flatMap { file ->
            val lines = file.readLines()
            lines.indices.filter { lines[it].contains(Regex("\\bIconButton\\(")) && "Tip(" !in lines[it - 1] }.map { "${file.name}:${it + 1}" }
        }.toList()
        assertEquals(emptyList<String>(), without)
    }
}

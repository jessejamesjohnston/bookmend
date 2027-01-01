package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.theme.BookmendDark
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dark scheme's cards stand out from the page, each layer from the one below, and text on them is legible. */
class DarkContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun atLeast(what: String, floor: Float, a: Color, b: Color) =
        assertTrue("$what: ${contrast(a, b)}", contrast(a, b) >= floor)

    @Test
    fun `dark layers and the text on them`() = with(BookmendDark) {
        atLeast("card on page", 1.25f, surfaceContainer, background)
        atLeast("dialog on card", 1.1f, surfaceContainerHigh, surfaceContainer)
        atLeast("track on dialog", 1.1f, surfaceContainerHighest, surfaceContainerHigh)
        for ((name, ground) in listOf("page" to background, "card" to surfaceContainer, "dialog" to surfaceContainerHigh, "track" to surfaceContainerHighest)) {
            atLeast("text on $name", 4.5f, onSurface, ground)
            atLeast("muted text on $name", 4.5f, onSurfaceVariant, ground)
            atLeast("accent on $name", 4.5f, primary, ground)
            atLeast("error on $name", 4.5f, error, ground)
            atLeast("outline on $name", 3f, outline, ground)
        }
    }
}

// The older createAndroidComposeRule, so that one copy serves every app whatever its Compose version.
@file:Suppress("DEPRECATION")

package com.merrimentlabs.kit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as Argb
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Measures drawn pixels, at 4 pixels to the dp, so what is checked is what the eye gets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h200dp-640dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpticalCenterTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Material's "keyboard arrow right". */
    private val CHEVRON = ImageVector.Builder("chevron", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M8.59,16.59L13.17,12 8.59,7.41 10,6l6,6 -6,6 -1.41,-1.41z"), fill = SolidColor(Color.Black)).build()

    private class Ink(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** The dark pixels of a 48dp bar drawn in the window's corner with [text] and maybe a chevron in it. */
    private fun draw(text: String, style: TextStyle, chevron: Boolean = false): Pair<Ink, Int> {
        var width = 0
        rule.activity.runOnUiThread {
            rule.activity.setContent {
                Row(
                    Modifier.height(48.dp).background(Color.White).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text, style = style, color = Color.Black, maxLines = 1)
                    if (chevron) Icon(
                        CHEVRON, null, tint = Color.Black,
                        modifier = Modifier.trimToInk(IconInk.CHEVRON_FORWARD).size(24.dp),
                    )
                }
            }
        }
        rule.waitForIdle()
        val content = rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
        val picture = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(Argb.RED) }
        content.draw(canvas)
        val barHeight = 48 * 4
        while (width < picture.width && picture.getPixel(width, 0) != Argb.RED) width++
        var l = width; var t = barHeight; var r = -1; var b = -1
        for (y in 0 until barHeight) for (x in 0 until width) if (Argb.green(picture.getPixel(x, y)) < 128) {
            l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y)
        }
        return Ink(l, t, r + 1, b + 1) to width
    }

    /** How far the middle of a letter's ink is below the bar's middle, in dp. */
    private fun below(letter: String, style: TextStyle): Float = draw(letter, style).first.let { ((it.top + it.bottom) / 2f - 96f) / 4f }

    @Test fun theBarsMiddleIsHalfwayBetweenTheCapitalsAndTheSmallLetters() {
        val plain = OpticalCenterSubject.label
        val lifted = plain.opticalLabel()
        println("plain: H ${below("H", plain)} x ${below("x", plain)}; lifted: H ${below("H", lifted)} x ${below("x", lifted)}")
        assertEquals(0f, (below("H", lifted) + below("x", lifted)) / 2, 0.3f)
    }

    @Test fun aLabelAndItsChevronAreAsFarFromBothEnds() {
        val (ink, width) = draw("Next article", OpticalCenterSubject.label.opticalLabel(), chevron = true)
        println("start ${ink.left / 4f} end ${(width - ink.right) / 4f}")
        assertEquals(ink.left / 4f, (width - ink.right) / 4f, 1.5f)
    }
}

package com.merrimentlabs.bookmend.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

/** The keyboard focus ring's width: thick enough to find at a glance on a laptop screen. */
val FocusRingWidth = 3.dp

/**
 * Draws a ring in the accent color just outside the control while it has
 * keyboard focus, in the control's own [shape]. Material's default focus state
 * is a faint tint that is easy to lose; this makes Tab's position obvious.
 * Place it before the control's own clip so the ring isn't cut off.
 *
 * @param inside Draws the ring just inside the control's bounds instead, for
 *   controls that sit against a window edge, a clipping parent or a neighbor
 *   (the top bar's icon buttons, whose 48dp target already surrounds the
 *   visible circle, and rows that fill a card or a list), where a ring outside
 *   would be cut off or painted over.
 */
@Composable
fun Modifier.focusRing(shape: Shape = RoundedCornerShape(12.dp), inside: Boolean = false, color: Color = MaterialTheme.colorScheme.primary): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .drawWithContent {
            drawContent()
            if (focused) {
                val width = FocusRingWidth.toPx()
                // The stroke is centered on the outline: outside, it lies wholly beyond the
                // bounds; inside, wholly within them.
                val offset = if (inside) width / 2 else -width
                val ring = Size(size.width - offset * 2, size.height - offset * 2)
                val outline: Outline = shape.createOutline(ring, layoutDirection, this)
                translate(offset, offset) {
                    drawOutline(outline, color, style = Stroke(width = width))
                }
            }
        }
}

/**
 * Gives this control the keyboard focus when [now] becomes true: on Back, the row that opened the
 * page. After a touch nothing happens, because Android lets no row take focus then.
 */
@Composable
internal fun Modifier.takesFocus(now: Boolean): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(now) { if (now) requester.requestFocus() }
    return focusRequester(requester)
}

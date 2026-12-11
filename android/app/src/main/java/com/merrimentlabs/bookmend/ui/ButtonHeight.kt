package com.merrimentlabs.bookmend.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The least height a button with words on it is drawn at. Material draws its buttons 40dp tall
 * and only pads the touch target out to 48dp; this makes the button you see as tall as the one
 * you can press.
 */
private val MinButtonHeight = 48.dp

/** Draws a button at least [MinButtonHeight] tall. Larger text still makes it taller. */
fun Modifier.minButtonHeight(): Modifier = heightIn(min = MinButtonHeight)

package com.merrimentlabs.bookmend.ui

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.window.core.layout.WindowSizeClass

/**
 * True for a window under 480dp tall: a phone on its side, or a short laptop
 * window. There, illustrations give way to the text and the controls.
 */
@Composable
fun isShortWindow(): Boolean =
    !currentWindowAdaptiveInfo().windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)

/** True for a window 840dp wide or more (Material's expanded width class): a laptop, a tablet on its side, a phone on its side. */
@Composable
fun isWideWindow(): Boolean =
    currentWindowAdaptiveInfo().windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

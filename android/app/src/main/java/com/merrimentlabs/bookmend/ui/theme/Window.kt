package com.merrimentlabs.bookmend.ui.theme

import android.app.Activity
import android.app.ActivityManager
import android.os.Build
import android.view.WindowInsetsController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable

/**
 * Paints the window and its laptop caption bar in [color] (house rule 4): the caption is
 * transparent over the app's own top bar, with caption buttons dark on a light color and light on
 * a dark one, and the task carries [label] and the same color. Called again whenever the color
 * changes, as it does between light and dark. The same shape as Tackboard's.
 */
fun Activity.paintWindow(color: Color, label: String) {
    val argb = color.toArgb()
    window.setBackgroundDrawable(argb.toDrawable())
    // The task's own color and label: the builder exists from Android 13; before it, the task keeps the app's.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    setTaskDescription(
        ActivityManager.TaskDescription.Builder()
            .setLabel(label)
            .setPrimaryColor(argb)
            .setBackgroundColor(argb)
            .setStatusBarColor(argb)
            .setNavigationBarColor(argb)
            .build()
    )
    // The caption-bar appearance flags exist from Android 15; on 14 the window has no caption.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
    val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS or
        WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS
    val transparent = WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND
    window.insetsController?.setSystemBarsAppearance(
        (if (color.luminance() > 0.5f) lightBars else 0) or transparent,
        lightBars or transparent,
    )
}

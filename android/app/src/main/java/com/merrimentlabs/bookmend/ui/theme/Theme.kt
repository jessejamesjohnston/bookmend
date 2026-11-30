package com.merrimentlabs.bookmend.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable

/**
 * Light or dark follows the system. Colors are always the brand's navy and
 * coral, never the wallpaper's, so the app looks the same on every device and
 * matches its icon and its screenshots.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BookmendTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // MaterialExpressiveTheme keeps our color scheme but adopts the expressive
    // defaults for everything left null: the springy MotionScheme (read by the
    // wizard transitions and wavy indicators) and the expressive shape family.
    MaterialExpressiveTheme(
        colorScheme = if (darkTheme) BookmendDark else BookmendLight,
        typography = Typography,
        content = content
    )
}

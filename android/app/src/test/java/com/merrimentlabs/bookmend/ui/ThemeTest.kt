package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Bookmend wears its own navy and coral on every device, never the wallpaper's colors. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeTest {

    @get:Rule val compose = createComposeRule()

    private fun primaryOf(dark: Boolean): Color {
        var primary = Color.Unspecified
        compose.setContent { BookmendTheme(darkTheme = dark) { primary = MaterialTheme.colorScheme.primary } }
        compose.waitForIdle()
        return primary
    }

    @Test
    fun lightIsTheBrandNavyOnAndroid12AndUp() = assertEquals(Color(0xFF2E3B63), primaryOf(dark = false))

    @Test
    fun darkIsTheBrandsLightNavy() = assertEquals(Color(0xFFB8C4F0), primaryOf(dark = true))
}

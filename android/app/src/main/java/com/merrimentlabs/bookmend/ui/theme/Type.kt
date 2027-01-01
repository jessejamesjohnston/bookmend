package com.merrimentlabs.bookmend.ui.theme

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.kit.opticalLabel
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun figtree(weight: Int) = Font(
    R.font.figtree,
    FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Figtree (SIL OFL 1.1), one variable file for every weight. */
val Figtree = FontFamily(figtree(400), figtree(500), figtree(600), figtree(700), figtree(800))

/**
 * Material 3's scale, Expressive styles included, set in Figtree, with the
 * sizes the Merriment Labs apps share for these roles: step title 28/34
 * SemiBold, top-bar title 22/28 SemiBold, section label 14/20 SemiBold, row
 * title 16/22 Medium, body 16/24, supporting 14/20, button 15/20 SemiBold and
 * fine print 12/16. The rest stay Material's.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
val Typography: Typography = Typography().let { base ->
    fun TextStyle.f() = copy(fontFamily = Figtree)
    fun TextStyle.house(size: Int, line: Int, weight: FontWeight) = copy(fontFamily = Figtree, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)
    Typography(
        displayLarge = base.displayLarge.f(),
        displayMedium = base.displayMedium.f(),
        displaySmall = base.displaySmall.f(),
        headlineLarge = base.headlineLarge.f(),
        headlineMedium = base.headlineMedium.house(28, 34, FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.f(),
        titleLarge = base.titleLarge.house(22, 28, FontWeight.SemiBold),
        titleMedium = base.titleMedium.house(16, 22, FontWeight.Medium),
        titleSmall = base.titleSmall.house(14, 20, FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.house(16, 24, FontWeight.Normal),
        bodyMedium = base.bodyMedium.house(14, 20, FontWeight.Normal),
        bodySmall = base.bodySmall.house(12, 16, FontWeight.Normal),
        labelLarge = base.labelLarge.house(15, 20, FontWeight.SemiBold).opticalLabel(),
        labelMedium = base.labelMedium.f(),
        labelSmall = base.labelSmall.f(),
        displayLargeEmphasized = base.displayLargeEmphasized.f(),
        displayMediumEmphasized = base.displayMediumEmphasized.f(),
        displaySmallEmphasized = base.displaySmallEmphasized.f(),
        headlineLargeEmphasized = base.headlineLargeEmphasized.f(),
        headlineMediumEmphasized = base.headlineMediumEmphasized.house(28, 34, FontWeight.SemiBold),
        headlineSmallEmphasized = base.headlineSmallEmphasized.f(),
        titleLargeEmphasized = base.titleLargeEmphasized.f(),
        titleMediumEmphasized = base.titleMediumEmphasized.f(),
        titleSmallEmphasized = base.titleSmallEmphasized.f(),
        bodyLargeEmphasized = base.bodyLargeEmphasized.f(),
        bodyMediumEmphasized = base.bodyMediumEmphasized.f(),
        bodySmallEmphasized = base.bodySmallEmphasized.f(),
        labelLargeEmphasized = base.labelLargeEmphasized.f(),
        labelMediumEmphasized = base.labelMediumEmphasized.f(),
        labelSmallEmphasized = base.labelSmallEmphasized.f(),
    )
}

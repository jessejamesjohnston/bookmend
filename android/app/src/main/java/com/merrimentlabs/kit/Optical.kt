package com.merrimentlabs.kit

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import kotlin.math.roundToInt

/*
 * Centering by what is drawn, not by the boxes around it. This file is shared by the Merriment Labs
 * apps; each keeps an identical copy.
 *
 * Two boxes mislead the eye inside a button. A text's box is centered on its capitals, but a label
 * such as "Next article" is mostly small letters, whose middle is lower, so the words look low beside
 * an icon. And an icon's box has empty sides: a chevron fills less than a third of its box, so a
 * button that pads the box evenly looks pushed to the other side.
 */

/** Figtree's measurements, in ems: the box a line gets with no line height set, its capitals and its small letters. */
private const val NATURAL_LINE = 1.2f
private const val CAP_HEIGHT = 0.7f
private const val X_HEIGHT = 0.5f

/**
 * How far a sentence-case label moves up, in ems: a quarter of the gap between capitals and small
 * letters, which puts the button's middle halfway between the middle of the two.
 */
const val LABEL_LIFT = (CAP_HEIGHT - X_HEIGHT) / 4

/**
 * This style for a sentence-case label in Figtree on a button, chip or tab: the line keeps its height
 * and the letters sit [LABEL_LIFT] higher in it. Every label in a row takes it, so baselines still
 * agree. Labels in capitals or digits ("OK", "30s") are centered already and don't.
 */
fun TextStyle.opticalLabel(): TextStyle {
    val spare = lineHeight.value - NATURAL_LINE * fontSize.value
    require(spare >= 2 * LABEL_LIFT * fontSize.value) { "The line is too tight to lift the label in it" }
    return copy(
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment(0.5f - LABEL_LIFT * fontSize.value / spare),
            trim = LineHeightStyle.Trim.None,
        ),
    )
}

/** The empty sides of a 24-unit Material icon, in those units, measured from its path. */
enum class IconInk(internal val start: Float, internal val end: Float) {
    CHEVRON_FORWARD(8.59f, 8f),
    CHEVRON_BACK(8f, 8.59f),
    ARROW(4f, 4f),
    ADD(5f, 5f),
}

/**
 * Lays an icon out at the width of its drawing, so the gap and the padding beside it are the ones
 * the eye sees. With it, a button uses the same padding on both sides and an 8dp gap. Only for an
 * icon beside a label: an icon alone in a button is already drawn to look centered.
 * Put it before any size: `Modifier.trimToInk(...).size(20.dp)`.
 */
fun Modifier.trimToInk(ink: IconInk): Modifier = layout { measurable, constraints ->
    val icon = measurable.measure(constraints)
    val start = (icon.width * ink.start / 24f).roundToInt()
    val end = (icon.width * ink.end / 24f).roundToInt()
    layout(icon.width - start - end, icon.height) { icon.placeRelative(-start, 0) }
}

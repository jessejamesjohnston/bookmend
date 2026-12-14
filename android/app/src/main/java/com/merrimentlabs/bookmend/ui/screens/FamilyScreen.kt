package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.LaptopChromebook
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.ui.theme.focusRing

/**
 * Chromebook or Googlebook: they use different catalogs and different recovery keys. The column
 * is a little wider than other steps' so that, side by side, each choice's hint fits on two lines.
 */
@Composable
fun FamilyScreen(selected: DeviceFamily?, onChoose: (DeviceFamily) -> Unit) {
    StepLayout(maxWidth = FamilyColumnMaxWidth) {
        StepTitle(stringResource(R.string.family_title), Modifier.padding(top = 16.dp))
        StepBody(stringResource(R.string.family_body))
        val chromebook = stringResource(R.string.family_chromebook)
        val googlebook = stringResource(R.string.family_googlebook)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fit = cardFit(maxWidth, longestName(chromebook, googlebook))
            EqualCards(fit.sideBySide, Modifier.fillMaxWidth()) {
                FamilyCard(
                    icon = Icons.Outlined.LaptopChromebook.takeIf { fit.showIcon },
                    title = chromebook,
                    hint = stringResource(R.string.family_chromebook_hint),
                    isSelected = selected == DeviceFamily.CHROMEBOOK,
                    onClick = { onChoose(DeviceFamily.CHROMEBOOK) }
                )
                FamilyCard(
                    icon = Icons.Outlined.Laptop.takeIf { fit.showIcon },
                    title = googlebook,
                    hint = stringResource(R.string.family_googlebook_hint),
                    isSelected = selected == DeviceFamily.GOOGLEBOOK,
                    onClick = { onChoose(DeviceFamily.GOOGLEBOOK) }
                )
            }
        }
    }
}

/** The width of the longer name, as the cards draw it. */
@Composable
private fun longestName(vararg names: String): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.titleLarge
    val density = LocalDensity.current
    return with(density) { names.maxOf { measurer.measure(it, style, softWrap = false).size.width }.toDp() }
}

/** How the choices sit: side by side or stacked, and whether there is room for their icons. */
internal data class CardFit(val sideBySide: Boolean, val showIcon: Boolean)

/** A card's padding, gaps and arrow around its text; with the icon, the icon and its gap too. */
private val CardChrome = 80.dp
private val IconChrome = 56.dp

/**
 * Side by side only when each card can show its name on one line beside its icon; otherwise
 * stacked, at full width, without the icon when even that leaves too little room for the name.
 */
internal fun cardFit(width: Dp, name: Dp): CardFit {
    val half = (width - CardGap) / 2
    if (half >= CardMinWidth && half - CardChrome - IconChrome >= name) return CardFit(sideBySide = true, showIcon = true)
    return CardFit(sideBySide = false, showIcon = width - CardChrome - IconChrome >= name)
}

/** The family step's column cap: two cards of about 310dp, against 270dp in the usual 600dp column. */
internal val FamilyColumnMaxWidth = 680.dp

/** Side by side, each card gets at least this width; narrower, they stack. */
private val CardMinWidth = 260.dp
/** The family's gap between stacked items, kept side by side too. */
private val CardGap = 8.dp

/**
 * The choices side by side or stacked, and always the same size: every card takes the width it is
 * given and the height of the tallest, so a longer hint never makes one choice look bigger.
 */
@Composable
private fun EqualCards(sideBySide: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { cards, constraints ->
        val gap = CardGap.roundToPx()
        val total = constraints.maxWidth
        val width = if (sideBySide) (total - gap * (cards.size - 1)) / cards.size else total
        val height = cards.maxOf { it.maxIntrinsicHeight(width) }
        val placed = cards.map { it.measure(Constraints.fixed(width, height)) }
        val tall = if (sideBySide) height else height * cards.size + gap * (cards.size - 1)
        layout(total, tall) {
            placed.forEachIndexed { i, card ->
                if (sideBySide) card.placeRelative(i * (width + gap), 0) else card.placeRelative(0, i * (height + gap))
            }
        }
    }
}

@Composable
private fun FamilyCard(
    icon: ImageVector?,
    title: String,
    hint: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        onClick = onClick,
        border = BorderStroke(
            if (isSelected) 2.dp else 1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ),
        modifier = modifier.semantics {
            role = Role.Button
            this.selected = isSelected
        }.focusRing(CardDefaults.shape)
    ) {
        Row(Modifier.fillMaxSize().padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

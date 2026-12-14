package com.merrimentlabs.bookmend.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.ui.isShortWindow
import com.merrimentlabs.bookmend.ui.isWideWindow
import com.merrimentlabs.bookmend.ui.wizardContentWidth
import com.merrimentlabs.bookmend.util.UI_NUMBER_LOCALE
import com.merrimentlabs.bookmend.usb.DriveRequirement

/**
 * The shape of every wizard step on a phone: scrolling content, and the
 * step's actions pinned at the bottom where a thumb reaches them. On wide
 * windows the whole column is capped and centered. On a wide, short window
 * (a phone on its side) the actions move beside the content instead, so the
 * content keeps the full height. A step with no actions (the drive step) keeps the centered
 * column there too: there is nothing to put beside it.
 *
 * @param maxWidth The centered column's cap; a step whose side-by-side choices need more room than
 *   prose does may raise it.
 */
@Composable
fun StepLayout(
    modifier: Modifier = Modifier,
    maxWidth: Dp = StepColumnMaxWidth,
    actions: @Composable ColumnScope.() -> Unit = NoActions,
    content: @Composable ColumnScope.() -> Unit,
) {
    val column = stepColumn(maxWidth, hasActions = actions !== NoActions)
    if (column == null) {
        Row(
            modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp)
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content
            )
            Column(
                Modifier.width(SideActionsWidth).fillMaxHeight().imePadding().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                content = actions
            )
        }
        return
    }
    Column(modifier.wizardContentWidth(column)) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StepGutter, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content
        )
        // The actions sit above an on-screen keyboard, never under it.
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = actions
        )
    }
}

/**
 * The cap of the centered column [StepLayout] lays a step out in, or null on a wide, short window
 * for a step with actions, where they sit beside content that starts at the window's edge. The
 * top bar's step indicator reads it too, to start where the step's content starts.
 */
@Composable
internal fun stepColumn(maxWidth: Dp = StepColumnMaxWidth, hasActions: Boolean): Dp? =
    if (hasActions && isShortWindow() && isWideWindow()) null else maxWidth

/** A step's usual column cap. */
private val StepColumnMaxWidth = 600.dp

/** The space between a step's column edge and its content. */
internal val StepGutter = 24.dp

/** A step with no actions: [StepLayout] then reserves no room for them. */
private val NoActions: @Composable ColumnScope.() -> Unit = {}

/** The actions column beside the content on a wide, short window. */
private val SideActionsWidth = 280.dp

/** A step's title: large, emphasized, and announced as a heading. */
@Composable
fun StepTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMediumEmphasized,
        modifier = modifier.semantics { heading() }
    )
}

/** A step's sentence of explanation under its title: Body, in the muted color. */
@Composable
fun StepBody(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/**
 * A sentence in a sheet or a dialog, always in the Body style, so no sentence sits beside another
 * in a different size. A secondary sentence is [muted]: Body in the muted color.
 */
@Composable
fun DialogText(text: String, modifier: Modifier = Modifier, muted: Boolean = false) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified, modifier = modifier)
}

/** Fills the screen and centers [content]: loading and empty states. */
@Composable
fun CenteredState(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.CenterVertically),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        content = content
    )
}

/** Human-readable size in decimal units, as drives are sold ("32 GB"). */
fun formatBytes(bytes: Long): String {
    val gb = bytes / 1_000_000_000.0
    return when {
        gb >= 10 -> "%.0f GB".format(UI_NUMBER_LOCALE, gb)
        gb >= 1 -> "%.1f GB".format(UI_NUMBER_LOCALE, gb).replace(".0 GB", " GB")
        else -> "%.0f MB".format(UI_NUMBER_LOCALE, bytes / 1_000_000.0)
    }
}

/**
 * A size at the precision [DriveRequirement.sizeStep] gives it ("7.9 GB",
 * "16 GB", "512 MB"), rounded [up] or down, never to nearest: the space an
 * image needs is shown rounded up and a drive's capacity rounded down, so the
 * two figures compare the way [DriveRequirement.fits] does.
 */
fun formatStepped(bytes: Long, up: Boolean): String {
    val step = DriveRequirement.sizeStep(bytes)
    val steps = if (up) (bytes + step - 1) / step else bytes / step
    if (step < 100_000_000L) return "$steps MB"
    val text = if (steps % 10 == 0L) "${steps / 10}" else "%d.%d".format(UI_NUMBER_LOCALE, steps / 10, steps % 10)
    return "$text GB"
}

/** The space [requirement] asks for, exactly the figure it enforces. */
fun formatNeeded(requirement: DriveRequirement): String = formatStepped(requirement.minimumBytes, up = true)

/** A drive's capacity as shown: rounded down, so it never reads as more than the drive holds. */
fun formatCapacity(bytes: Long): String = formatStepped(bytes, up = false)

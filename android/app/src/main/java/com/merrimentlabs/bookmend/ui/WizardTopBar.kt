package com.merrimentlabs.bookmend.ui

import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import com.merrimentlabs.bookmend.ui.screens.FamilyColumnMaxWidth
import com.merrimentlabs.bookmend.ui.screens.StepGutter
import com.merrimentlabs.bookmend.ui.screens.stepColumn
import kotlin.math.roundToInt

/** The bar's height below the status bar; each wizard screen keeps this much room for it. */
val WizardBarHeight = 64.dp

/**
 * The bar over every screen: the step indicator or a screen's name, back (or close while a
 * drive is being written), and the tools, which are hidden while a drive is being written or
 * erased because leaving would abandon real work on the drive.
 *
 * @param onHome Used for close when there is no system back to go through.
 * @param onUp Used for back when there is no system back to go through.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WizardTopBar(
    route: Route?,
    onHome: () -> Unit,
    onUp: () -> Unit,
    onSettings: () -> Unit,
    onEraseDrive: () -> Unit,
) {
    val busy = Route.isBusy(route)
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    TopAppBar(
        expandedHeight = WizardBarHeight,
        title = {
            // Outside the wizard's steps the bar is empty: the erase screens carry their own
            // headline, and Settings and its notices page have their own bar.
            if (route != null && route.step > 0) WizardSteps(current = route.step, modifier = Modifier.startAtColumn(stepColumnOf(route)))
        },
        navigationIcon = {
            when {
                route == null || route == Route.Welcome -> Unit
                // While a drive is being written or erased, close goes through the
                // screen's own back handling, which asks before abandoning the drive.
                busy -> Tip(stringResource(R.string.action_home), key = R.string.key_escape) {
                    IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = { backDispatcher?.onBackPressed() ?: onHome() }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_home))
                    }
                }
                // The same back as the system gesture, so a screen's own back
                // handling (the model browser's list and detail) applies first.
                else -> Tip(stringResource(R.string.action_back), key = R.string.key_escape) {
                    IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = { backDispatcher?.onBackPressed() ?: onUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            }
        },
        actions = {
            if (!busy && route != Route.Settings) {
                Tip(stringResource(R.string.settings_title), key = R.string.key_settings) {
                    IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = onSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                }
            }
            if (!busy) {
                var open by remember { mutableStateOf(false) }
                Tip(stringResource(R.string.action_more)) {
                    IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = { open = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
                    }
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_erase_drive)) },
                        onClick = { open = false; onEraseDrive() }
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

/**
 * The centered column the step at [route] lays out in, as its screen sets it, or null for a step
 * whose content is not one centered column: the model browser's list and versions panes, and the
 * write screen, whose layout changes as the write runs.
 */
@Composable
private fun stepColumnOf(route: Route): Dp? = when (route) {
    Route.Family -> stepColumn(FamilyColumnMaxWidth, hasActions = false)
    Route.Identify -> stepColumn(hasActions = true)
    Route.Drive -> stepColumn(hasActions = false)
    else -> null
}

/**
 * Moves the bar's title along to start where the content of a centered column of [maxWidth]
 * starts, so in a wide window the step indicator sits over the step rather than at the window's
 * edge. It never moves before its usual place after back (a phone, where the column fills the
 * window) or past the bar's end. The column is centered between the side system bars, as the
 * scaffold places the content. Bookmend lays out left to right only.
 */
@Composable
private fun Modifier.startAtColumn(maxWidth: Dp?): Modifier {
    if (maxWidth == null) return this
    val sides = ScaffoldDefaults.contentWindowInsets
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
        val left = sides.getLeft(this, LayoutDirection.Ltr)
        val right = sides.getRight(this, LayoutDirection.Ltr)
        val column = maxWidth.roundToPx()
        val gutter = StepGutter.roundToPx()
        layout(width, placeable.height) {
            val here = coordinates
            val x = if (here == null) 0 else {
                val content = here.findRootCoordinates().size.width - left - right
                val columnStart = left + ((content - column) / 2).coerceAtLeast(0) + gutter
                (columnStart - here.positionInRoot().x.roundToInt()).coerceIn(0, (width - placeable.width).coerceAtLeast(0))
            }
            placeable.place(x, 0)
        }
    }
}

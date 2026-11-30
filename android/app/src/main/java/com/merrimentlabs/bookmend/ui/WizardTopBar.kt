package com.merrimentlabs.bookmend.ui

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource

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
        title = {
            // Outside the wizard's steps the bar is empty: the erase screens carry their own
            // headline, and Settings and its notices page have their own bar.
            if (route != null && route.step > 0) WizardSteps(current = route.step)
        },
        navigationIcon = {
            when {
                route == null || route == Route.Welcome -> Unit
                // While a drive is being written or erased, close goes through the
                // screen's own back handling, which asks before abandoning the drive.
                busy -> IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = { backDispatcher?.onBackPressed() ?: onHome() }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_home))
                }
                // The same back as the system gesture, so a screen's own back
                // handling (the model browser's list and detail) applies first.
                else -> IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = { backDispatcher?.onBackPressed() ?: onUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            }
        },
        actions = {
            if (!busy && route != Route.Settings) {
                IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = onSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings_title))
                }
            }
            if (!busy) {
                var open by remember { mutableStateOf(false) }
                IconButton(modifier = Modifier.focusRing(CircleShape, inside = true), onClick = { open = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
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

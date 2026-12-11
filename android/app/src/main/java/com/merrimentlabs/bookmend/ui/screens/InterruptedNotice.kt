package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.ui.wizardContentWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * What a write or erase screen shows when Android rebuilt it without the hold
 * that started it (the app was closed in the background). Nothing runs from
 * here: the person picks the drive again and holds again.
 *
 * @param body What may have happened to the drive, for a write or an erase.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun InterruptedNotice(body: Int, onChooseDriveAgain: () -> Unit, onStartOver: () -> Unit) {
    Column(
        Modifier.wizardContentWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
    ) {
        Text(
            stringResource(R.string.interrupted_title),
            style = MaterialTheme.typography.titleLargeEmphasized,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Button(modifier = Modifier.fillMaxWidth().minButtonHeight().focusRing(CircleShape), onClick = onChooseDriveAgain) {
            Text(stringResource(R.string.interrupted_choose_drive))
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth().minButtonHeight().focusRing(CircleShape), onClick = onStartOver) {
            Text(stringResource(R.string.action_back_to_home))
        }
    }
}

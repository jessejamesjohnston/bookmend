package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.focusRing
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The quiet note shown while the app's notifications are off, wherever that costs something (a
 * write in progress, the weekly update check): [text] says what won't happen, and one button gives
 * the way back. While Android would still show its question ([canAsk]) the button is "Allow
 * notifications" and calls [onAllow], which asks it. Once Android won't, the button is "Open
 * Settings" and opens the app's notification page in Android's Settings.
 *
 * @param stacked The button sits under the centered sentence, for a note with the width to itself;
 *   otherwise at the end of the sentence's line, for a note under a settings row.
 * @param buttonModifier For the button, whichever it is, so a caller can move focus to it.
 */
@Composable
internal fun NotificationsOffNote(
    text: String,
    canAsk: Boolean,
    onAllow: () -> Unit,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    buttonModifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = modifier) {
        val style = MaterialTheme.typography.bodyMedium
        val color = MaterialTheme.colorScheme.onSecondaryContainer
        if (stacked) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text, style = style, color = color, textAlign = TextAlign.Center)
                WayBackButton(canAsk, onAllow, buttonModifier)
            }
        } else {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = style, color = color, modifier = Modifier.weight(1f))
                WayBackButton(canAsk, onAllow, buttonModifier)
            }
        }
    }
}

/** "Allow notifications" while Android would show its question, "Open Settings" once it won't. */
@Composable
private fun WayBackButton(canAsk: Boolean, onAllow: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    if (canAsk) {
        TextButton(modifier = modifier.minButtonHeight().focusRing(CircleShape), onClick = onAllow) { Text(stringResource(R.string.action_allow_notifications)) }
    } else {
        TextButton(
            modifier = modifier.minButtonHeight().focusRing(CircleShape),
            onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
        ) { Text(stringResource(R.string.action_open_settings)) }
    }
}

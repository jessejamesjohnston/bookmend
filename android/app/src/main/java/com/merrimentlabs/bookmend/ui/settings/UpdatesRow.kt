package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.BarMessage
import com.merrimentlabs.bookmend.ui.ExternalLinks
import com.merrimentlabs.bookmend.ui.NotificationAsk
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.update.UpdateCheckResult
import com.merrimentlabs.bookmend.update.UpdateChecker
import com.merrimentlabs.bookmend.update.UpdatePrefs
import com.merrimentlabs.bookmend.update.WeeklyUpdateCheck
import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

/**
 * Bookmend's updates row (the house's rule 35, as one two-target row): "Check for updates", which
 * checks now when pressed, and at its far end a switch, "Check weekly", off by default. The row's
 * line always explains the row (it reads "Checking GitHub…" only while a check runs); the answer
 * goes to [onAnswer], for the page's message bar. A newer version's page opens only from the bar's
 * "View release", so nothing leaves the app without that press. Nothing asks GitHub until the
 * person presses the row or turns the switch on.
 *
 * Turning the switch on asks for the notification permission the way the house asks (rule 17): one
 * sentence of why with "Not now" and "Continue", and Android's question only from Continue. Once
 * notifications are off for good, a note says a new version won't be announced, with Open
 * Settings (rule 18). Nothing is ever installed by the app: Android asks the person to confirm any
 * app installed from outside a store.
 */
@Composable
internal fun UpdatesRow(version: String, onAnswer: (BarMessage) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { UpdatePrefs(context) }
    val scope = rememberCoroutineScope()
    var weekly by remember { mutableStateOf(prefs.weekly) }
    var checking by remember { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var notificationsOff by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asking = false
        notificationsOff = notificationsOff(context)
    }
    LifecycleResumeEffect(weekly) {
        notificationsOff = weekly && !asking && notificationsOff(context) && !NotificationAsk.androidWillAsk(context)
        onPauseOrDispose {}
    }

    val subtitle = stringResource(
        when {
            checking -> R.string.update_checking
            weekly -> R.string.update_idle_on
            else -> R.string.update_idle_off
        }
    )
    val viewRelease = stringResource(R.string.update_view_release)
    // Read when the answer arrives, after composition: from the composition's resources, not the context.
    val resources = LocalResources.current

    TwoTargetSwitchRow(
        icon = Icons.Outlined.SystemUpdate,
        title = stringResource(R.string.update_check),
        subtitle = subtitle,
        switchLabel = stringResource(R.string.update_weekly),
        checked = weekly,
        onCheckedChange = { on ->
            weekly = on
            prefs.weekly = on
            WeeklyUpdateCheck.sync(context, on)
            asking = on && NotificationAsk.androidWillAsk(context)
            notificationsOff = on && !asking && notificationsOff(context)
        },
        onClick = {
            // Once per press: a second press while a check runs does nothing.
            if (checking) return@TwoTargetSwitchRow
            checking = true
            scope.launch {
                val result = UpdateChecker.factory().check(version)
                checking = false
                onAnswer(
                    when (result) {
                        is UpdateCheckResult.Available -> BarMessage(
                            resources.getString(R.string.update_available, result.version), viewRelease,
                            onAction = { ExternalLinks.open(context, UpdateChecker.RELEASES_PAGE) }
                        )
                        UpdateCheckResult.UpToDate -> BarMessage(resources.getString(R.string.update_latest))
                        UpdateCheckResult.NoRelease -> BarMessage(resources.getString(R.string.update_no_release))
                        UpdateCheckResult.Offline -> BarMessage(resources.getString(R.string.update_offline))
                        UpdateCheckResult.Failed -> BarMessage(resources.getString(R.string.update_failed))
                    }
                )
            }
        },
    )
    if (asking) {
        PermissionAsk(
            onNotNow = { asking = false },
            onContinue = {
                NotificationAsk.recordAsked(context)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else asking = false
            },
        )
    } else if (notificationsOff) {
        NotificationsOffNote()
    }
}

/** The sentence before Android's question, with Not now and Continue at the end (rule 17). */
@Composable
private fun PermissionAsk(onNotNow: () -> Unit, onContinue: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 8.dp)) {
        Text(stringResource(R.string.update_ask), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onNotNow, modifier = Modifier.focusRing(CircleShape)) { Text(stringResource(R.string.action_not_now)) }
            Button(onClick = onContinue, modifier = Modifier.focusRing(CircleShape)) { Text(stringResource(R.string.action_continue)) }
        }
    }
}

/** Once notifications are off for good: what won't happen, and the way to Android's Settings (rule 18). */
@Composable
private fun NotificationsOffNote() {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.update_notifications_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                modifier = Modifier.focusRing(CircleShape),
                onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
            ) { Text(stringResource(R.string.action_open_settings)) }
        }
    }
}

private fun notificationsOff(context: Context) = !NotificationManagerCompat.from(context).areNotificationsEnabled()

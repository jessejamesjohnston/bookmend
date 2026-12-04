package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.NotificationAsk
import com.merrimentlabs.bookmend.ui.theme.focusRing
import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Asks for the notification permission at the moment the write starts (the progress and the
 * result arrive as notifications while the app is out of sight), then starts the write whatever
 * the answer. When Android won't ask (refused for good), the answer is already known.
 *
 * @return True once the answer is in and notifications are off, so the screen can say so. It is
 *   read again each time the screen comes back, as it does from Android's Settings.
 */
@Composable
internal fun askForNotificationsThenStart(start: () -> Unit): Boolean {
    val context = LocalContext.current
    var answered by remember { mutableStateOf(false) }
    var off by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        NotificationAsk.recordAnswer(context, granted)
        off = notificationsOff(context)
        answered = true
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && NotificationAsk.androidWillAsk(context)) {
            // Remembered, so Android's answer tells a refusal it will ask about again from one it won't.
            NotificationAsk.beforeAsk(context)
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            off = notificationsOff(context)
            answered = true
        }
        start()
    }
    LifecycleResumeEffect(answered) {
        if (answered) off = notificationsOff(context)
        onPauseOrDispose {}
    }
    return answered && off
}

private fun notificationsOff(context: Context) = !NotificationManagerCompat.from(context).areNotificationsEnabled()

/** The quiet note under the progress when notifications are off, with the way to turn them on in Android's Settings. */
@Composable
internal fun NotificationsOffNote() {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.flash_notifications_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                textAlign = TextAlign.Center
            )
            TextButton(
                modifier = Modifier.focusRing(CircleShape),
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    )
                }
            ) {
                Text(stringResource(R.string.action_open_settings))
            }
        }
    }
}

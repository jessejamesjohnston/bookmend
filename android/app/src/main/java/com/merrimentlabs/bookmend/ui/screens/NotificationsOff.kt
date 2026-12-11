package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.NotificationAsk
import com.merrimentlabs.bookmend.ui.NotificationsOffNote
import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * What the write screen knows about notifications once Android's answer is in.
 *
 * @property off The answer is in and notifications are off, so the screen says so.
 * @property canAsk Android would still show its question, so the note can ask it again.
 * @property ask Asks Android's question again.
 */
internal class WriteNotifications(val off: Boolean, val canAsk: Boolean, val ask: () -> Unit)

/**
 * Asks for the notification permission at the moment the write starts (the progress and the
 * result arrive as notifications while the app is out of sight), then starts the write whatever
 * the answer. When Android won't ask (refused for good), the answer is already known.
 *
 * @return What to say once the answer is in. It is read again after each answer and each time the
 *   screen comes back, as it does from Android's Settings.
 */
@Composable
internal fun askForNotificationsThenStart(start: () -> Unit): WriteNotifications {
    val context = LocalContext.current
    var answered by remember { mutableStateOf(false) }
    var off by remember { mutableStateOf(false) }
    var canAsk by remember { mutableStateOf(false) }
    fun read() {
        off = notificationsOff(context)
        canAsk = NotificationAsk.androidWillAsk(context)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        NotificationAsk.recordAnswer(context, granted)
        read()
        answered = true
    }
    // The permission exists from Android 13; before it Android has no question to show.
    fun ask() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        // Remembered, so Android's answer tells a refusal it will ask about again from one it won't.
        NotificationAsk.beforeAsk(context)
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(Unit) {
        if (NotificationAsk.androidWillAsk(context)) {
            ask()
        } else {
            read()
            answered = true
        }
        start()
    }
    LifecycleResumeEffect(answered) {
        if (answered) read()
        onPauseOrDispose {}
    }
    return WriteNotifications(off = answered && off, canAsk = canAsk, ask = ::ask)
}

private fun notificationsOff(context: Context) = !NotificationManagerCompat.from(context).areNotificationsEnabled()

/** The quiet note under the progress while notifications are off, with the way to turn them on. */
@Composable
internal fun WriteNotificationsOffNote(notifications: WriteNotifications) {
    NotificationsOffNote(
        text = stringResource(R.string.flash_notifications_off),
        canAsk = notifications.canAsk,
        onAllow = notifications.ask,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        stacked = true,
    )
}

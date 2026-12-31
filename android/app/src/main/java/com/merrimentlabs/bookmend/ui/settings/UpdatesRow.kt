package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.BarFocusOrder
import com.merrimentlabs.bookmend.ui.BarMessage
import com.merrimentlabs.bookmend.ui.ExternalLinks
import com.merrimentlabs.bookmend.ui.NotificationAsk
import com.merrimentlabs.bookmend.ui.NotificationsOffNote
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.update.UpdateCheckResult
import com.merrimentlabs.bookmend.update.UpdateChecker
import com.merrimentlabs.bookmend.update.UpdatePrefs
import com.merrimentlabs.bookmend.update.WeeklyUpdateCheck
import android.Manifest
import android.os.Build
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

/**
 * Bookmend's updates row, one row with two targets: "Check for updates", which
 * checks now when pressed, and at its far end a switch, "Check weekly", off by default. The row's
 * line always explains the row (it reads "Checking GitHub…" only while a check runs); the answer
 * goes to [onAnswer], for the page's message bar. A newer version's page opens only from the bar's
 * "View release", so nothing leaves the app without that press. Nothing asks GitHub until the
 * person presses the row or turns the switch on.
 *
 * Turning the switch on asks for the notification permission in two steps: one sentence of why
 * with "Not now" and "Continue", and Android's question only from Continue.
 * Whenever the switch is on, the sentence isn't showing and the app's notifications are off, a note says
 * a new version won't be announced: with "Allow notifications" while Android would still
 * ask, and "Open Settings" once it won't. Nothing is ever installed by the app: Android asks the person to confirm any
 * app installed from outside a store.
 */
@Composable
internal fun UpdatesRow(version: String, onAnswer: (BarMessage) -> Unit, order: BarFocusOrder? = null, barShowing: Boolean = false) {
    val context = LocalContext.current
    val prefs = remember(context) { UpdatePrefs(context) }
    val scope = rememberCoroutineScope()
    var weekly by remember { mutableStateOf(prefs.weekly) }
    var checking by remember { mutableStateOf(false) }
    // A sentence left unanswered on an earlier visit shows again while Android would still ask.
    var asking by rememberSaveable { mutableStateOf(prefs.weekly && prefs.askPending && NotificationAsk.androidWillAsk(context)) }
    var notificationsOff by remember { mutableStateOf(false) }
    var canAsk by remember { mutableStateOf(false) }
    // The note follows the app's notifications now; a blocked "App updates" channel shows no note.
    fun refreshNote() {
        notificationsOff = weekly && !asking && !WeeklyUpdateCheck.appNotificationsOn(context)
        canAsk = NotificationAsk.androidWillAsk(context)
    }
    // The sentence's buttons, or Android's question, go away with the answer, and the keyboard's
    // place would go with them; it moves to the note that replaces them, or with notifications
    // allowed, when there is no note, to the switch that started it all. A tap moves nothing.
    val noteFocus = remember { FocusRequester() }
    val switchFocus = remember { FocusRequester() }
    var placeFocus by remember { mutableStateOf(false) }
    val inputModes = LocalInputModeManager.current
    fun answered() {
        asking = false
        prefs.askPending = false
        refreshNote()
        placeFocus = inputModes.inputMode == InputMode.Keyboard
    }
    LaunchedEffect(placeFocus) {
        if (placeFocus) (if (notificationsOff) noteFocus else switchFocus).requestFocus()
        placeFocus = false
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        NotificationAsk.recordAnswer(context, granted)
        answered()
    }
    LifecycleResumeEffect(weekly) {
        refreshNote()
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
        // While the bar shows, its buttons are the next Tab stops after the row, then the switch.
        rowModifier = if (order == null) Modifier else Modifier.focusRequester(order.origin).focusProperties { if (barShowing) next = order.first },
        switchModifier = if (order == null) Modifier.focusRequester(switchFocus) else Modifier.focusRequester(switchFocus).focusRequester(order.then).focusProperties { if (barShowing) previous = order.last },
        checked = weekly,
        onCheckedChange = { on ->
            weekly = on
            prefs.weekly = on
            WeeklyUpdateCheck.sync(context, on)
            asking = on && NotificationAsk.androidWillAsk(context)
            prefs.askPending = asking
            refreshNote()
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
                            onAction = {
                                val page = UpdateChecker.RELEASES_PAGE
                                if (!ExternalLinks.open(context, page)) onAnswer(BarMessage(resources.getString(R.string.about_no_browser, page)))
                            }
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
            onNotNow = { answered() },
            onContinue = {
                prefs.askPending = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    NotificationAsk.beforeAsk(context)
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    answered()
                }
            },
        )
    } else if (notificationsOff) {
        NotificationsOffNote(
            text = stringResource(R.string.update_notifications_off),
            canAsk = canAsk,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            buttonModifier = Modifier.focusRequester(noteFocus),
            onAllow = {
                // Shown only while Android would ask, which is Android 13 and newer.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    NotificationAsk.beforeAsk(context)
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
        )
    }
}

/** The sentence before Android's question, with Not now and Continue at the end. */
@Composable
private fun PermissionAsk(onNotNow: () -> Unit, onContinue: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 8.dp)) {
        Text(stringResource(R.string.update_ask), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onNotNow, modifier = Modifier.minButtonHeight().focusRing(CircleShape)) { Text(stringResource(R.string.action_not_now)) }
            Button(onClick = onContinue, modifier = Modifier.minButtonHeight().focusRing(CircleShape)) { Text(stringResource(R.string.action_continue)) }
        }
    }
}

package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * One message for the bottom message bar: [text], and an optional action ([actionLabel], [onAction]).
 * A [long] one stays as long as one with an action: Android's own "copied" bubble covers the bar for its first seconds.
 * [from] is the row that asked, when it isn't the updates row: the keyboard goes back to it as the bar closes.
 * [id] tells a new message from an old one with the same words, so a repeat restarts the bar.
 */
data class BarMessage(val text: String, val actionLabel: String? = null, val onAction: (() -> Unit)? = null, val long: Boolean = false, val from: FocusRequester? = null, val id: Long = System.nanoTime())

/**
 * Where the bar's controls sit in the keyboard's order: right after the control that asked
 * ([origin]), and before the one that follows it on the page ([then]). Focus goes back to [origin],
 * or to the message's own row ([BarMessage.from]), when the bar closes while one of its controls has focus.
 */
class BarFocusOrder {
    val origin = FocusRequester()
    val then = FocusRequester()
    /** The bar's first control (its action, or Close), and its last (Close). */
    val first = FocusRequester()
    val last = FocusRequester()
}

/**
 * The app's bottom message bar: a snackbar drawn inside the app's own layout, never a system toast.
 *
 * - It shows for Android's recommended time for its content ([barTimeoutMillis]): longer when the
 *   person asked Android for more time to act, and longer with an action than without.
 * - It is announced to screen readers when it appears.
 * - Its action and its Close button are focusable, so a keyboard reaches them while it shows, and
 *   it stays while either has focus. With [order] they are the next Tab stops after the control
 *   that asked, and focus goes back to that control when the bar closes. It never takes focus
 *   when it appears.
 * - A new message replaces the one showing.
 *
 * The caller places it above the system bars and inside its content column.
 */
@Composable
fun MessageBar(message: BarMessage?, onDismiss: () -> Unit, modifier: Modifier = Modifier, order: BarFocusOrder? = null) {
    if (message == null) return
    val accessibility = LocalAccessibilityManager.current
    var focused by remember(message.id) { mutableStateOf(false) }
    val timeout = barTimeoutMillis(accessibility, hasAction = message.actionLabel != null || message.long)
    // Closed from the keyboard: focus goes back to the control that asked, not to the page's top.
    fun close() {
        if (focused) (message.from ?: order?.origin)?.let { runCatching { it.requestFocus() } }
        onDismiss()
    }
    val hasAction = message.actionLabel != null && message.onAction != null
    val first = if (order == null) Modifier else Modifier.focusRequester(order.first).focusProperties { previous = message.from ?: order.origin }
    val last = if (order == null || message.from != null) Modifier else Modifier.focusRequester(order.last).focusProperties { next = order.then }
    LaunchedEffect(message.id, focused) {
        // While the person is on the bar with the keyboard, it waits for them.
        if (focused) return@LaunchedEffect
        delay(timeout)
        onDismiss()
    }
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.onFocusChanged { focused = it.hasFocus },
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
            if (message.actionLabel != null && message.onAction != null) {
                TextButton(
                    // Closed first, so a message the action shows stays up.
                    onClick = { close(); message.onAction.invoke() },
                    modifier = first.minButtonHeight().focusRing(CircleShape, color = MaterialTheme.colorScheme.inversePrimary)
                ) {
                    Text(message.actionLabel, color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
            Tip(stringResource(R.string.action_close)) {
                IconButton(onClick = ::close, modifier = (if (hasAction) last else first.then(last)).focusRing(CircleShape, color = MaterialTheme.colorScheme.inversePrimary)) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                }
            }
        }
    }
}

/**
 * How long a bar shows: Android's recommended timeout (the person's "time to take action" setting)
 * for a bar of text with a Close icon, and controls when it has an action, starting from 6 seconds
 * for a plain answer and 10 seconds with an action.
 */
internal fun barTimeoutMillis(accessibility: AccessibilityManager?, hasAction: Boolean): Long {
    val base = if (hasAction) LONG_MS else SHORT_MS
    return accessibility?.calculateRecommendedTimeoutMillis(base, containsIcons = true, containsText = true, containsControls = hasAction) ?: base
}

private const val SHORT_MS = 6_000L
private const val LONG_MS = 10_000L

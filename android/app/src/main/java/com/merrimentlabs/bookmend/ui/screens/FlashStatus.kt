package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.isShortWindow
import com.merrimentlabs.bookmend.ui.isWideWindow
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.util.englishStringResource
import com.merrimentlabs.bookmend.ui.closeOnEscape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The pieces of the flash screen's status column: the finished badge, the
 * status line, the progress for a write and for an erase, and the
 * confirmation before stopping. The finished screen is in FlashFinished.kt.
 */

/** The success or error badge shown once the flow has finished. [erased]: a stop's erase finished, so the drive isn't ready. */
@Composable
internal fun FinishedBadge(hasError: Boolean, erased: Boolean = false) {
    if (!hasError) {
        val description = stringResource(if (erased) R.string.flash_erased_icon else R.string.flash_success_icon)
        MorphingSuccessBadge(contentDescription = description, modifier = Modifier.padding(bottom = 24.dp))
    } else {
        ErrorBadge(contentDescription = stringResource(R.string.flash_error_icon), modifier = Modifier.padding(bottom = 24.dp))
    }
}

/** What is happening now. Its changes are announced, so a screen reader follows the write. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StatusLine(text: String, isFinished: Boolean, bottomGap: Dp = 32.dp) {
    Text(
        text = text,
        style = if (isFinished) MaterialTheme.typography.titleLargeEmphasized else MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(bottom = bottomGap).semantics { liveRegion = LiveRegionMode.Polite },
        textAlign = TextAlign.Center
    )
}

/**
 * A write or check in progress: how far, the time left once it can be
 * estimated, the reminder to keep the drive in, and the one action that
 * fits the phase. A write runs for minutes while the person does something
 * else, so where there is the height the percentage is the largest thing on
 * the screen and grows with the window: it is read from across the room.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WriteProgress(uiState: FlashUiState, progress: () -> Float, backDuringCheck: Boolean, onSkipCheck: () -> Unit, onStop: () -> Unit, stopAnsweredByCheck: Boolean = false, actionFocus: FocusRequester? = null) {
    val action = if (actionFocus == null) Modifier else Modifier.focusRequester(actionFocus)
    val percent = englishStringResource(R.string.flash_progress_percent, (uiState.progress * 100).toInt())
    val timeLeft = uiState.secondsLeft?.let { stringResource(R.string.flash_time_left, formatDuration(it)) }
        ?: stringResource(R.string.flash_time_estimating)
    // In a short window (a phone on its side) the height belongs to the button that stops the write:
    // there the two figures share one line under the bar.
    val short = isShortWindow()
    if (!short) Text(percent, style = percentStyle(), maxLines = 1, modifier = Modifier.padding(bottom = 12.dp))
    LinearWavyProgressIndicator(
        progress = progress,
        // The wave settles flat as the write completes, per the Expressive spec.
        amplitude = { p -> if (p >= 1f) 0f else 1f },
        modifier = Modifier.fillMaxWidth()
    )
    if (short) {
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(percent, style = MaterialTheme.typography.bodyMedium)
            Text(timeLeft, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        Text(timeLeft, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
    }
    Text(
        stringResource(R.string.flash_keep_plugged),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = if (short) 12.dp else 4.dp)
    )
    Spacer(modifier = Modifier.height(24.dp))
    if (uiState.canStop) {
        OutlinedButton(modifier = action.minButtonHeight().focusRing(CircleShape), onClick = onStop) {
            Text(stringResource(R.string.flash_cancel_and_reset))
        }
    } else {
        // The check: skipping is allowed and is not a failure. Stopping would
        // erase a finished write, so it isn't offered, and Back waits.
        if (stopAnsweredByCheck) {
            Text(
                stringResource(R.string.flash_stop_answered_by_check),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (backDuringCheck) {
            Text(
                stringResource(R.string.flash_check_back_waits),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        OutlinedButton(modifier = action.minButtonHeight().focusRing(CircleShape), onClick = onSkipCheck) {
            Text(stringResource(R.string.flash_skip_verification))
        }
    }
}

/** The percentage's size: larger still in a wide window. */
@Composable
private fun percentStyle(): TextStyle {
    val base = MaterialTheme.typography.displayLarge
    if (!isWideWindow()) return base
    return base.copy(fontSize = base.fontSize * WIDE_PERCENT, lineHeight = base.lineHeight * WIDE_PERCENT)
}

private const val WIDE_PERCENT = 2f

/**
 * The reset after a stopped write: how far the erase has got.
 *
 * @param stopping The stop was asked for and the write hasn't answered: nothing is known yet about
 *   an erase, so Back's note says only that the write is stopping.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun EraseProgress(fraction: Float, progress: () -> Float, backPressed: Boolean = false, stopping: Boolean = false) {
    LinearWavyProgressIndicator(
        progress = progress,
        amplitude = { p -> if (p >= 1f) 0f else 1f },
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        text = englishStringResource(R.string.flash_progress_percent, (fraction * 100).toInt()),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp)
    )
    if (backPressed) BackWaitsForErase(stopping)
}

/** Said when Back, Escape or Close arrives during an erase (or the stop before it): it waits, and why. */
@Composable
internal fun BackWaitsForErase(stopping: Boolean = false) {
    Text(
        stringResource(if (stopping) R.string.flash_stopping_back_waits else R.string.erase_back_waits),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }
    )
}

/**
 * Asks before stopping a write, which erases the drive. Cancel has focus, so
 * Enter or Space pressed by habit keeps the write going.
 */
@Composable
internal fun StopWritingDialog(onStop: () -> Unit, onCancel: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.closeOnEscape(onCancel),
        title = { Text(stringResource(R.string.flash_stop_title)) },
        text = { DialogText(stringResource(R.string.flash_stop_body)) },
        confirmButton = {
            TextButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onStop) { Text(stringResource(R.string.flash_stop_confirm)) }
        },
        dismissButton = {
            TextButton(modifier = Modifier.focusRequester(cancelFocus).minButtonHeight().focusRing(CircleShape), onClick = onCancel) {
                Text(stringResource(R.string.drive_cancel))
            }
            // Inside the dialog's own composition, so the button exists when focus is asked for.
            LaunchedEffect(Unit) { cancelFocus.requestFocus() }
        }
    )
}

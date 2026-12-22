package com.merrimentlabs.bookmend.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.DialogText
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.usb.WriteRecord

/**
 * Says what an earlier write left on its drive when nothing else could: Android ended the whole app
 * during it, or its screen was left with notifications off. It is a dialog, not a message bar,
 * because the drive looks finished and isn't, and it is said once: closing it in any way, or going
 * on to the erase, is the end of it.
 *
 * @param onErase Opens Erase a USB drive.
 */
@Composable
internal fun LeftWriteNotice(onErase: () -> Unit) {
    val context = LocalContext.current
    val record = remember(context) { WriteRecord(context) }
    var left by remember { mutableStateOf(emptyMap<String, String>()) }
    DisposableEffect(record) {
        val stopListening = record.listen { left = record.untold() }
        left = record.untold()
        onDispose(stopListening)
    }
    if (left.isEmpty()) return
    fun close() = record.forget(left.keys)
    val okFocus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = ::close,
        modifier = Modifier.closeOnEscape(::close),
        title = { Text(stringResource(R.string.notif_error_title)) },
        // Two drives left behind in the same way share the one sentence.
        text = { DialogText(left.values.distinct().joinToString("\n\n")) },
        confirmButton = {
            TextButton(modifier = Modifier.focusRequester(okFocus).minButtonHeight().focusRing(CircleShape), onClick = ::close) {
                Text(stringResource(R.string.action_ok))
            }
            // Inside the dialog's own composition, so the button exists when focus is asked for.
            LaunchedEffect(Unit) { okFocus.requestFocus() }
        },
        dismissButton = {
            TextButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = { close(); onErase() }) {
                Text(stringResource(R.string.menu_erase_drive))
            }
        }
    )
}

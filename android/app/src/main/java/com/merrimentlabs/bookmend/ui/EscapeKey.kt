package com.merrimentlabs.bookmend.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Closes a dialog or sheet when Escape is pressed while focus is inside it.
 * Compose dialogs and sheets don't treat Escape as Back on their own, so
 * each one names what closing means, usually its Cancel.
 */
fun Modifier.closeOnEscape(onClose: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.key != Key.Escape) return@onPreviewKeyEvent false
    if (event.type == KeyEventType.KeyUp) onClose()
    true
}

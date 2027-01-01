package com.merrimentlabs.bookmend.ui

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.merrimentlabs.bookmend.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A button without words shows its name while a mouse or trackpad pointer rests on it, with its
 * keyboard shortcut [key] where a keyboard is in use. Only the pointer shows it: shown on keyboard
 * focus too, it would use up the next Escape. TalkBack reads the button's own name, so [name] is
 * the same words.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Tip(name: String, modifier: Modifier = Modifier, @StringRes key: Int? = null, content: @Composable () -> Unit) {
    val text = if (key != null && keysInUse()) stringResource(R.string.tip_with_key, name, stringResource(key)) else name
    // It stays until the pointer leaves: otherwise Material takes it away after a second and a half.
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    Box(
        modifier.pointerInput(state) {
            awaitPointerEventScope {
                var pending: Job? = null
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // The first move past the edge can arrive as a plain move.
                    val left = event.changes.any { it.isOutOfBounds(size, Size.Zero) }
                    when {
                        event.type == PointerEventType.Exit || event.type == PointerEventType.Press || left -> {
                            pending?.cancel()
                            state.dismiss()
                        }
                        event.type == PointerEventType.Enter -> {
                            pending?.cancel()
                            pending = scope.launch { delay(TIP_DELAY_MS); state.show() }
                        }
                    }
                }
            }
        }
    ) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
            tooltip = { PlainTooltip { Text(text) } },
            state = state,
            focusable = false,
            enableUserInput = false,
            content = content,
        )
    }
}

/** How long the pointer rests before the name shows: crossing a row of buttons shows none. */
internal const val TIP_DELAY_MS = 500L

/** Whether shortcuts mean anything here: a laptop, or a hardware keyboard attached. */
@Composable
private fun keysInUse(): Boolean {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val laptop = remember(context) { ExternalLinks.isLaptop(context) }
    return laptop || (config.keyboard == Configuration.KEYBOARD_QWERTY && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO)
}

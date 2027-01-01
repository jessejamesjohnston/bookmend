package com.merrimentlabs.bookmend.ui.screens

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.MotionDurationScale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.delay
import android.view.ViewTreeObserver
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.ui.theme.focusRing
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A destructive action that takes a deliberate press: the fill grows while
 * held and the action runs when it is full; letting go early drains it. A
 * keyboard user holds Space or Enter the same way, so one stray key press
 * never erases a drive. A finished hold is its only way in: with a service
 * that changes how touch works (TalkBack, Switch Access, Voice Access), the
 * sheet shows a button and a confirmation dialog instead of this.
 */
@Composable
fun HoldToConfirmButton(
    label: String,
    holdingLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    holdMillis: Int = 1200,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val container = MaterialTheme.colorScheme.errorContainer
    val fill = MaterialTheme.colorScheme.error
    // Which hold is running; a remembered holder, since a key repeat or recomposition must not start a second.
    val holding = remember { HoldState() }

    // A finished hold confirms at most once, however many key repeats or presses follow.
    fun confirmOnce() {
        if (holding.confirmed) return
        holding.confirmed = true
        onConfirm()
    }

    fun startHold() {
        // Running already, or already confirmed: a key repeat or a second press does nothing.
        if (holding.job?.isActive == true || holding.confirmed) return
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        holding.job = scope.launch {
            // Every hold starts from empty: one that was let go counts for nothing.
            launch(RealTime) {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(holdMillis, easing = LinearEasing))
            }
            // The time held is what confirms, never the fill: an animation can be cut short.
            delay(holdMillis.toLong())
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            confirmOnce()
        }
    }

    fun endHold() {
        holding.job?.cancel()
        holding.job = null
        if (!holding.confirmed) scope.launch { progress.animateTo(0f, tween(250)) }
    }

    // The window no longer in front ends a hold as well, told here as it happens: Android may
    // deliver the key's release nowhere, and a touch can go on under whatever took its place.
    val view = LocalView.current
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { inFront -> if (!inFront && holding.job != null) endHold() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .focusRing(CircleShape)
            .clip(CircleShape)
            .background(container)
            // One node for screen readers: a button, named by its label. No click action: holding is the only way in.
            .semantics(mergeDescendants = true) { role = Role.Button }
            .onKeyEvent { event ->
                if (event.key != Key.Spacebar && event.key != Key.Enter && event.key != Key.NumPadEnter) return@onKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> startHold()
                    KeyEventType.KeyUp -> endHold()
                }
                true
            }
            // A key's release goes to whatever has focus by then, so a hold can't outlast the button's focus.
            .onFocusChanged { if (!it.isFocused && holding.job != null) endHold() }
            .focusable()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    startHold()
                    waitForUpOrCancellation()
                    endHold()
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val held by remember { derivedStateOf { progress.value > 0f } }
        val words = if (held) holdingLabel else label
        // The button style, as Cancel below it has.
        val style = MaterialTheme.typography.labelLarge
        Text(words, style = style, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.align(Alignment.Center))
        // The fill carries its own copy of the label, so each letter is in the color that reads on what is behind it.
        Box(
            Modifier
                .matchParentSize()
                .drawWithContent { clipRect(right = size.width * progress.value) { this@drawWithContent.drawContent() } }
                .background(fill)
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center
        ) {
            Text(words, style = style, color = MaterialTheme.colorScheme.onError)
        }
    }
}

/** The fill shows time passing, so it runs in real time whatever speed the phone's animations are set to, or with them off. */
private object RealTime : MotionDurationScale {
    override val scaleFactor = 1f
}

private class HoldState {
    var job: Job? = null
    var confirmed = false
}

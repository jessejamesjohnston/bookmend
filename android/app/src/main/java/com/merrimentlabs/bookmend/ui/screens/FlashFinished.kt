package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The finished screen. Everything it says (the badge, the headline, the check that passed, and on
 * success how to recover) fits the window without scrolling on a laptop and on a phone held either
 * way, and the way out is always on screen: it never scrolls away with the text.
 */

/** Wide enough for the outcome and the recovery guide side by side (a laptop, a phone on its side). */
private val TwoPanesFrom = 720.dp

/** The narrowest the outcome's pane gets beside the guide; the guide takes the rest. */
private val OutcomePaneMin = 260.dp
private val OutcomePaneMax = 360.dp

/** Readable width cap for one column, as in the wizard. */
private val OneColumnMaxWidth = 600.dp

/** The widest the two panes get together, so a large window keeps them close. */
private val TwoPanesMaxWidth = 1040.dp

/**
 * The finished write, a success or an error: the badge when there is room for it, the
 * headline, on success the check that passed and how to recover, then the way out and a retry where
 * one helps.
 *
 * In a wide window the outcome and its buttons sit beside the recovery guide. In a narrow one they
 * stack, and the buttons are pinned below the text. Either way the text scrolls only where the
 * window is too small for it, and the buttons never scroll out of sight.
 */
@Composable
internal fun FinishedLayout(uiState: FlashUiState, family: DeviceFamily?, onRetry: () -> Unit, onFinish: () -> Unit, onChooseDrive: () -> Unit = onFinish, onEraseDrive: () -> Unit = onFinish) {
    val guide = family?.takeIf { !uiState.hasError && uiState.verification != null }
    BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
        if (guide != null && maxWidth >= TwoPanesFrom) {
            TwoPanes(uiState, guide, outcomeWidth = (maxWidth * 0.34f).coerceIn(OutcomePaneMin, OutcomePaneMax)) {
                OutcomeActions(uiState, onRetry, onFinish, onChooseDrive, onEraseDrive)
            }
        } else {
            OneColumn(uiState, guide, gutter = if (maxWidth < OneColumnMaxWidth) 16.dp else 24.dp) {
                OutcomeActions(uiState, onRetry, onFinish, onChooseDrive, onEraseDrive)
            }
        }
    }
}

/** The outcome beside the guide; each pane scrolls on its own only if the window is too short for it. */
@Composable
private fun TwoPanes(uiState: FlashUiState, guide: DeviceFamily, outcomeWidth: Dp, actions: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = TwoPanesMaxWidth).fillMaxHeight().padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // The buttons are pinned under the outcome; only the outcome's words scroll, if they must.
            Column(Modifier.width(outcomeWidth).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                BadgeIfRoom(uiState.hasError, uiState.isErased, Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                        Headline(uiState)
                    }
                }
                actions()
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                AfterFlashGuide(guide, Modifier.verticalScroll(rememberScrollState()))
            }
        }
    }
}

/** Everything in one column, with the buttons kept below it. */
@Composable
private fun OneColumn(uiState: FlashUiState, guide: DeviceFamily?, gutter: Dp, actions: @Composable () -> Unit) {
    // Text and buttons are centered together; the text takes at most the room the buttons leave,
    // so the buttons stay on screen and only the text scrolls when the window is too short.
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
            BadgeIfRoom(uiState.hasError, uiState.isErased, Modifier.widthIn(max = OneColumnMaxWidth).fillMaxWidth()) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = gutter, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Headline(uiState)
                    if (guide != null) AfterFlashGuide(guide, Modifier.padding(top = 4.dp, bottom = 8.dp))
                }
            }
        }
        Column(Modifier.padding(start = gutter, end = gutter, top = 8.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            actions()
        }
    }
}

/** The headline, and on success the chip that says which check passed. */
@Composable
private fun Headline(uiState: FlashUiState) {
    StatusLine(uiState.stepText, isFinished = true, bottomGap = 12.dp)
    if (!uiState.hasError) {
        uiState.verification?.let {
            VerificationChip(it, uiState.sizeKnown)
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * The badge above [content] when both fit the height they are given; otherwise the badge is left
 * out, as it only repeats what the headline says, and [content] gets all the room.
 */
@Composable
private fun BadgeIfRoom(hasError: Boolean, erased: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(contents = listOf({ FinishedBadge(hasError, erased) }, content), modifier = modifier) { (badgeParts, contentParts), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val badge = badgeParts.first().measure(loose)
        val needs = contentParts.first().maxIntrinsicHeight(constraints.maxWidth)
        val withBadge = needs + badge.height <= constraints.maxHeight
        val room = if (withBadge) constraints.maxHeight - badge.height else constraints.maxHeight
        val body = contentParts.first().measure(loose.copy(maxHeight = room))
        val top = if (withBadge) badge.height else 0
        val width = maxOf(body.width, if (withBadge) badge.width else 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        layout(width, top + body.height) {
            if (withBadge) badge.place((width - badge.width) / 2, 0)
            body.place((width - body.width) / 2, top)
        }
    }
}

/** The way out, and a retry, another drive or the erase where one helps. */
@Composable
private fun OutcomeActions(uiState: FlashUiState, onRetry: () -> Unit, onFinish: () -> Unit, onChooseDrive: () -> Unit, onEraseDrive: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            uiState.offersErase -> {
                // A stop couldn't erase the drive: the erase is the way on, from its own drive step.
                Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onEraseDrive) {
                    Text(stringResource(R.string.menu_erase_drive))
                }
                OutlinedButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onFinish) {
                    Text(stringResource(R.string.action_back_to_home))
                }
            }
            uiState.needsNewDrive -> {
                // The held drive is gone or changed: only a new hold, on the drive step, can write again.
                Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onChooseDrive) {
                    Text(stringResource(R.string.interrupted_choose_drive))
                }
                OutlinedButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onFinish) {
                    Text(stringResource(R.string.action_back_to_home))
                }
            }
            uiState.canRetry -> {
                Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onRetry) {
                    Text(stringResource(R.string.flash_retry))
                }
                OutlinedButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onChooseDrive) {
                    Text(stringResource(R.string.flash_choose_other_drive))
                }
                OutlinedButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onFinish) {
                    Text(stringResource(R.string.action_back_to_home))
                }
            }
            else -> Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onFinish) {
                Text(stringResource(R.string.action_back_to_home))
            }
        }
    }
}

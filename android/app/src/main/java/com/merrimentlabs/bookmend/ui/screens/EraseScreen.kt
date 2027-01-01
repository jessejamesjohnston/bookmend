package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.ui.isShortWindow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.ui.wizardContentWidth
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.util.englishStringResource
import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Renders the standalone erase flow: a real zeroing of the drive's partition
 * structures, driven by [EraseViewModel]. The screen is a pure renderer, in
 * the same shape as [FlashScreen].
 *
 * @param takeGrant Hands over the hold's grant, once, when the view model is
 *   first made; a screen rebuilt after Android closed the app gets null and
 *   erases nothing.
 */
@Composable
fun EraseScreen(
    takeGrant: () -> WriteGrant?,
    onFinish: () -> Unit,
    onChooseDriveAgain: () -> Unit = onFinish,
    flasher: ((Application) -> UsbFlasher)? = null,
) {
    val viewModel: EraseViewModel = viewModel {
        val app = checkNotNull(this[AndroidViewModelFactory.APPLICATION_KEY])
        val grant = takeGrant()
        if (flasher == null) EraseViewModel(app, grant) else EraseViewModel(app, grant, flasher(app))
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (uiState.isInterrupted) {
        // The top bar's Close says "Start over", and Back and Escape arrive the same way: all go to the start.
        BackHandler(onBack = onFinish)
        InterruptedNotice(R.string.interrupted_body_erase, onChooseDriveAgain, onFinish)
        return
    }

    LaunchedEffect(Unit) {
        viewModel.start()
    }

    // The erase takes seconds and leaving mid-way would leave the drive half-wiped, so Back,
    // Escape and the top bar's close wait for it, and say so; once it has finished they go to the start.
    var backPressed by rememberSaveable { mutableStateOf(false) }
    BackHandler { if (uiState.isFinished) onFinish() else backPressed = true }

    val haptics = LocalHapticFeedback.current
    LaunchedEffect(uiState.isFinished) {
        if (uiState.isFinished) {
            haptics.performHapticFeedback(
                if (uiState.hasError) HapticFeedbackType.Reject else HapticFeedbackType.Confirm
            )
        }
    }

    val animatedProgress by animateFloatAsState(
        targetValue = uiState.progress,
        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "eraseProgress"
    )

    Column(
        modifier = Modifier.wizardContentWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // In a short window the words and the buttons need the badge's room.
        if (uiState.isFinished && !isShortWindow()) {
            if (!uiState.hasError) {
                MorphingSuccessBadge(
                    contentDescription = null,
                    modifier = Modifier.padding(bottom = 24.dp)
                )
            } else {
                ErrorBadge(
                    contentDescription = stringResource(R.string.flash_error_icon),
                    modifier = Modifier.padding(bottom = 24.dp)
                )
            }
        }

        // Announced as it changes, so a screen reader hears the result when the erase ends.
        StatusLine(uiState.stepText, isFinished = uiState.isFinished, bottomGap = 16.dp)

        uiState.detailText?.let { detail ->
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }

        if (!uiState.isFinished) {
            Spacer(modifier = Modifier.height(16.dp))
            LinearWavyProgressIndicator(
                progress = { animatedProgress },
                amplitude = { p -> if (p >= 1f) 0f else 1f },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = englishStringResource(R.string.flash_progress_percent, (uiState.progress * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.erase_do_not_remove),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (backPressed) BackWaitsForErase()
        } else if (uiState.needsNewDrive) {
            Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onChooseDriveAgain) {
                Text(stringResource(R.string.interrupted_choose_drive))
            }
            TextButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onFinish) {
                Text(stringResource(R.string.action_back_to_home))
            }
        } else {
            Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onFinish) {
                Text(stringResource(R.string.action_back_to_home))
            }
        }
    }
}

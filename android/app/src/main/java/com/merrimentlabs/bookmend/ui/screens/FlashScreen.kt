package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteRecord
import android.app.Application
import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * The write and its outcome. The erase, write and check state machine, the
 * flasher's lifecycle, the foreground service and the progress notification
 * all live in [FlashViewModel]. This screen keeps only what needs the view
 * layer: asking for the notification permission, telling the view model when
 * the person can't see the screen, and drawing the state.
 *
 * @param takeRequest Hands over the hold's request. Called once, when this
 *   screen's view model is first made, so a rotation keeps the running write
 *   and a screen rebuilt after Android closed the app gets null and writes
 *   nothing.
 * @param onFinish Called when the person leaves the finished screen.
 * @param onChooseDriveAgain Back to the drive step, from a rebuilt screen.
 * @param onEraseDrive To Erase a USB drive, offered when a stop couldn't erase.
 * @param flasher Builds the flasher; tests pass a simulated drive.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlashScreen(
    takeRequest: () -> FlashRequest?,
    onFinish: () -> Unit,
    onChooseDriveAgain: () -> Unit = onFinish,
    onEraseDrive: () -> Unit = onFinish,
    flasher: ((Application) -> UsbFlasher)? = null,
) {
    val viewModel: FlashViewModel = viewModel {
        val app = checkNotNull(this[AndroidViewModelFactory.APPLICATION_KEY])
        val request = takeRequest()
        if (flasher == null) FlashViewModel(app, request) else FlashViewModel(app, request, flasher(app))
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (uiState.isInterrupted) {
        // The notice says what the write may have left on the drive, so nothing else needs to.
        val context = LocalContext.current
        LaunchedEffect(Unit) { WriteRecord(context).run { forget(untold().keys) } }
        // The top bar's Close says "Start over", and Back and Escape arrive the same way: all go to the start.
        BackHandler(onBack = onFinish)
        InterruptedNotice(R.string.interrupted_body_write, onChooseDriveAgain, onFinish)
        return
    }
    val family = viewModel.family

    val notifications = askForNotificationsThenStart(viewModel::start)
    ReportWhenOutOfSight(viewModel)
    FinishHaptic(uiState)

    // Animated with the spec the wavy indicator is designed around, so discrete
    // progress callbacks (every ~500ms from the flasher) glide instead of stepping.
    val animatedProgress by animateFloatAsState(
        targetValue = uiState.progress,
        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "flashProgress"
    )

    // Stopping erases the drive and throws away the download, so it asks first.
    var confirmingStop by rememberSaveable { mutableStateOf(false) }
    var backDuringCheck by rememberSaveable { mutableStateOf(false) }
    // A stop question still open when writing finished: the check answers it.
    var stopAnsweredByCheck by rememberSaveable { mutableStateOf(false) }
    var backDuringErase by rememberSaveable { mutableStateOf(false) }
    // Back, Escape and the top bar's close all arrive here, and follow the same phase rule as the
    // buttons. Mid-write they ask first, as the stop button does. During the check the drive
    // already holds the image, so they wait and say so. During the reset they wait for the erase.
    // Once finished they go to the start.
    BackHandler {
        when (uiState.phase) {
            FlashPhase.FINISHED -> onFinish()
            FlashPhase.WRITING -> confirmingStop = true
            FlashPhase.CHECKING -> backDuringCheck = true
            FlashPhase.RESETTING -> backDuringErase = true
            FlashPhase.INTERRUPTED -> Unit
        }
    }
    // Each question and note belongs to the phase it was asked in. A stop question left open as
    // the write turned into the check, or a note from one check, never returns in a later phase
    // (a retry's write or check).
    LaunchedEffect(uiState.phase) {
        // The person asked to stop and the write finished first. The drive is complete, so nothing
        // is erased, but the request gets an answer instead of a question that silently goes away.
        if (uiState.phase == FlashPhase.CHECKING && confirmingStop) stopAnsweredByCheck = true
        if (uiState.phase != FlashPhase.CHECKING) stopAnsweredByCheck = false
        if (uiState.phase != FlashPhase.WRITING) confirmingStop = false
        if (uiState.phase != FlashPhase.CHECKING) backDuringCheck = false
        if (uiState.phase != FlashPhase.RESETTING) backDuringErase = false
    }
    if (confirmingStop && uiState.canStop) {
        StopWritingDialog(
            onStop = { confirmingStop = false; viewModel.cancelFlashAndReset() },
            onCancel = { confirmingStop = false }
        )
    }

    if (uiState.isFinished) {
        FinishedLayout(uiState, family, onRetry = viewModel::retryFlash, onFinish = onFinish, onChooseDrive = onChooseDriveAgain, onEraseDrive = onEraseDrive)
        return
    }
    WorkingLayout(
        uiState,
        progress = { animatedProgress },
        backDuringCheck = backDuringCheck,
        backDuringErase = backDuringErase,
        stopAnsweredByCheck = stopAnsweredByCheck,
        onSkipCheck = viewModel::skipVerification,
        onStop = { confirmingStop = true },
        actionModifier = Modifier.focusRequester(notifications.actionFocus),
        note = { if (notifications.off) WriteNotificationsOffNote(notifications) },
    )
}

/**
 * The write, the check or the reset under way. [progress] is the bar's own, animated between
 * [uiState]'s steps; [actionModifier] is for a write's or a check's button, and [note] sits under it.
 */
@Composable
internal fun WorkingLayout(
    uiState: FlashUiState,
    progress: () -> Float,
    backDuringCheck: Boolean = false,
    backDuringErase: Boolean = false,
    stopAnsweredByCheck: Boolean = false,
    onSkipCheck: () -> Unit,
    onStop: () -> Unit,
    actionModifier: Modifier = Modifier,
    note: @Composable () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Status, progress and the action for the phase, capped to the readable content width and centered.
        Column(
            modifier = Modifier
                .widthIn(max = FlashContentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            StatusLine(uiState.stepText, isFinished = false)
            when {
                uiState.isErasing -> EraseProgress(uiState.progress, progress, backDuringErase, uiState.isStopping)
                else -> {
                    WriteProgress(
                        uiState = uiState,
                        progress = progress,
                        backDuringCheck = backDuringCheck,
                        stopAnsweredByCheck = stopAnsweredByCheck,
                        onSkipCheck = onSkipCheck,
                        onStop = onStop,
                        actionModifier = actionModifier
                    )
                    note()
                }
            }
        }
    }
}

/** Readable width cap for the flash screen's status and progress column (matches the wizard content width). */
private val FlashContentMaxWidth = 600.dp

/**
 * Tells the view model when the person can't see the screen: the app is
 * paused, or its window lost focus (hidden behind another window on a
 * laptop). Either way the progress moves to the notification.
 */
@Composable
private fun ReportWhenOutOfSight(viewModel: FlashViewModel) {
    var isLifecycleBackgrounded by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    var isWindowFocused by remember { mutableStateOf(view.hasWindowFocus()) }

    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus -> isWindowFocused = hasFocus }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                isLifecycleBackgrounded = true
            } else if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START) {
                isLifecycleBackgrounded = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isBackgrounded = isLifecycleBackgrounded || !isWindowFocused
    LaunchedEffect(isBackgrounded) { viewModel.onBackgroundedChanged(isBackgrounded) }
}

/**
 * One distinct haptic at the moment the flow ends: Confirm for success,
 * Reject for failure. performHapticFeedback respects the system's
 * touch-feedback setting, so people who turned haptics off feel nothing.
 */
@Composable
private fun FinishHaptic(uiState: FlashUiState) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(uiState.isFinished) {
        if (uiState.isFinished) {
            haptics.performHapticFeedback(if (uiState.hasError) HapticFeedbackType.Reject else HapticFeedbackType.Confirm)
        }
    }
}

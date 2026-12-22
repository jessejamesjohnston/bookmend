package com.merrimentlabs.bookmend.ui.screens

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.util.joinSentences
import com.merrimentlabs.bookmend.usb.FlashNotificationController
import com.merrimentlabs.bookmend.usb.FlashNotificationController.Phase
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.ImageOnDrive
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Snapshot of everything [FlashScreen] needs to render.
 *
 * @param stepText The headline status line (step description, success message, or error).
 * @param progress Progress of the current phase (write or verification), 0f..1f.
 * @param isErasing True while the pre-flash (or cancel-triggered) erase pass is running.
 * @param isVerifying True while the post-write read-back verification is running.
 * @param isFinished True once the flow reached a terminal state (success or error).
 * @param hasError True if the terminal state was an error.
 * @param canRetry True when the terminal error is a verification failure: the write
 *   itself worked, so offering a full re-flash is the actionable recovery.
 */
data class FlashUiState(
    val stepText: String = "",
    val progress: Float = 0f,
    val isErasing: Boolean = false,
    val isVerifying: Boolean = false,
    val isFinished: Boolean = false,
    val hasError: Boolean = false,
    val canRetry: Boolean = false,
    /** How far the finished flash was checked; null until it finishes well. */
    val verification: UsbFlasher.Verification? = null,
    /** Rounded seconds left in the current phase, once it can be estimated. */
    val secondsLeft: Long? = null,
    /** The screen was rebuilt without a hold made in this process: nothing runs, the person is asked again. */
    val isInterrupted: Boolean = false,
    /**
     * The held drive was unplugged, or the drive at its port isn't the one
     * held: this screen can't write again, and the way on is the drive step.
     */
    val needsNewDrive: Boolean = false,
    /** A stop was asked for and the write hasn't answered: whether the drive gets erased isn't known yet. */
    val isStopping: Boolean = false,
    /** The drive may be partly written (a stop couldn't erase it, or the file ended early), and the screen offers Erase a USB drive. */
    val offersErase: Boolean = false,
    /** False for a picked raw image that declared no length: the check can't show all of it was read. */
    val sizeKnown: Boolean = true,
    /** The stop's erase finished: the drive is blank, so nothing on screen may call it ready. */
    val isErased: Boolean = false,
) {
    /** Where the flow is. Every control and Back read this one rule. */
    val phase: FlashPhase
        get() = when {
            isInterrupted -> FlashPhase.INTERRUPTED
            isFinished -> FlashPhase.FINISHED
            isErasing -> FlashPhase.RESETTING
            isVerifying -> FlashPhase.CHECKING
            else -> FlashPhase.WRITING
        }

    /**
     * Whether stopping (which erases the drive) is offered: only while the
     * image is still being written. During the check the drive already holds
     * the whole image, and during the reset the erase is already running.
     */
    val canStop: Boolean get() = phase == FlashPhase.WRITING
}

/** The flash flow's phases, as the screen and Back treat them. */
enum class FlashPhase { WRITING, CHECKING, RESETTING, FINISHED, INTERRUPTED }

/**
 * ViewModel owning the flash execution state machine:
 *
 *   writing --> checking --> success / error
 *      |            |
 *      |            +-- skip, or a stop that lands here -> success (unchecked; skip != fail)
 *      +-- stop -> erasing (reset) -> reset
 *
 * A stop asked for while writing always ends in the reset erase, whatever the
 * write returns (canceled, or an error such as the download giving up), except
 * when the write had already finished: then the image stays.
 *
 * It drives [UsbFlasher] on a background dispatcher, holds the UI state across
 * configuration changes, and delegates every notification / Foreground Service
 * concern to [FlashNotificationController]. [FlashScreen] is left as a pure
 * renderer of [FlashUiState].
 *
 * Verification is default-on: official images are checked twice (the download
 * against the manifest checksum, the drive against the written bytes); local
 * images get write verification only, since there is no authority to check
 * authenticity against.
 *
 * Scoped to the flash destination's NavBackStackEntry, so the running flash
 * survives rotation and resizing, and [onCleared] cancels the flasher, so
 * leaving the screen never leaves a write loop running unseen. The flasher can
 * take minutes to return after that. Until it has, this view model outlives its
 * screen, and then says once what the drive holds ([tellAfterLeaving]).
 *
 * @param request The hold's grant, the image and its catalog checksum and size;
 *   null when the screen was rebuilt without a hold (after Android closed the
 *   app in the background), and then nothing is ever written.
 * @param flasher Replaceable so tests can flash a simulated drive.
 */
class FlashViewModel(
    application: Application,
    private val request: FlashRequest?,
    private val flasher: UsbFlasher = UsbFlasher(
        application.getSystemService(Context.USB_SERVICE) as UsbManager,
        application
    ),
    private val notifications: FlashNotificationController = FlashNotificationController(application, request?.grant?.identity?.code.orEmpty()),
    private val record: WriteRecord = WriteRecord(application),
    private val clock: () -> Long = System::currentTimeMillis,
) : AndroidViewModel(application) {

    private val eta = EtaEstimator()

    init {
        // An unplug of the held drive retires this screen's permission: once a write has
        // failed, Try again is withdrawn and the drive step is the way on.
        request?.let { held ->
            viewModelScope.launch {
                UsbDetachLog.events.collect { path ->
                    if (path == held.grant.identity.path) retireIfFailed()
                }
            }
        }
    }

    /**
     * A failed write whose drive was unplugged: Try again is withdrawn and the drive step is the
     * way on. The failure's own words stay unless the unplug could have caused it (see
     * [wordsAfterUnplug]); a notification already posted is replaced with the same words.
     */
    private fun retireIfFailed() {
        val before = _uiState.value
        if (!before.isFinished || !before.hasError) return
        val stopped = stopEraseFailure
        if (stopped != null) {
            // After a stop the erase is the way on, not a new write: the same words and button as
            // when the unplug came before the erase's answer.
            val outcome = stopEraseOutcome(stopped.failure, partlyWritten, stopped.wipeBegan, unplugged = true, ::string)
            _uiState.update { it.copy(stepText = outcome.words, canRetry = false, needsNewDrive = false, offersErase = outcome.offersErase) }
            if (errorNotificationPosted) notifications.postCompletion(string(R.string.notif_error_title), outcome.words)
            return
        }
        val words = wordsAfterUnplug ?: unpluggedWords()
        // A failure that offers the erase keeps it as the way on, and its words say to plug the drive in.
        val erase = before.offersErase
        _uiState.update { it.copy(stepText = words, canRetry = false, needsNewDrive = !erase) }
        if (errorNotificationPosted) notifications.postCompletion(string(R.string.notif_error_title), words)
    }

    /** The erase after a stop didn't finish: why, and whether its zeros reached the drive. Null otherwise. */
    @Volatile
    private var stopEraseFailure: UsbFlasher.EraseResult.Error? = null

    /** The unplugged sentence: "may be partly written" only once some of the image was sent. */
    private fun unpluggedWords(): String =
        string(if (partlyWritten) R.string.error_drive_unplugged else R.string.error_drive_unplugged_unwritten)

    /** Some of the image reached the drive in this screen: from then on, an unplug may have left it partly written. */
    private val partlyWritten: Boolean get() = flasher.imageOnDrive != ImageOnDrive.NONE

    /**
     * What the last failure says if the drive is then unplugged: null when the unplug could
     * have caused it (the drive's transfers failed), so the unplugged sentence replaces it;
     * otherwise its own words, without a Try again the screen no longer offers.
     */
    private var wordsAfterUnplug: String? = null

    /** An error notification is showing; an unplug that changes the words replaces it. */
    private var errorNotificationPosted = false

    /** The family being recovered, for the guide on the finished screen. */
    val family get() = request?.family

    private val _uiState = MutableStateFlow(
        if (request == null) FlashUiState(isInterrupted = true)
        else FlashUiState(stepText = application.getString(R.string.flash_step_starting))
    )
    val uiState: StateFlow<FlashUiState> = _uiState.asStateFlow()

    private var started = false
    /** A stop was asked for: whatever the write returns next ends in the reset erase. Read where the write's result lands. */
    @Volatile
    private var isCanceledReset = false

    /** The screen is gone. Whatever the flasher returns from here on goes to [tellAfterLeaving]. */
    @Volatile
    private var isLeft = false

    /** Held while a write's progress is posted, so none posted as the screen goes can land after "Stopping". */
    private val posting = Any()

    /**
     * Tracks whether the app is currently backgrounded (reported by the screen),
     * so terminal notifications are only posted when the user isn't looking.
     * Volatile because the flash pipeline reads it from a background dispatcher.
     */
    @Volatile
    private var isBackgrounded = false

    /**
     * Kicks off the flow. Idempotent: recomposition, rotation, or returning to the
     * screen must not restart a running flash.
     */
    fun start() {
        if (started || request == null) return
        started = true

        notifications.createChannel()
        // Claim foreground priority once at the beginning. This prevents
        // ForegroundServiceStartNotAllowedException if the user leaves mid-flash.
        notifications.startKeepAlive()

        flash()
    }

    /**
     * Cancels the in-flight write, then really erases the drive's partition
     * structures so the user ends with a drive that really is reset rather
     * than a half-written image. The erase itself starts only after the
     * flasher reports Canceled: the write loop must
     * release the USB interface before anyone else can claim it.
     */
    fun cancelFlashAndReset() {
        // The stop dialog can still be open as the write turns into the check.
        if (!_uiState.value.canStop) return
        // Before the cancel: the write can return the moment it sees the cancel, and its result
        // must already find the stop, and find "Stopping" on screen to replace rather than be
        // replaced by it. (On the main thread the result waits its turn anyway; a caller on another
        // thread could otherwise see the finished words overwritten by "Stopping".)
        isCanceledReset = true
        // "Stopping", not "Erasing": a write that had already finished keeps the drive as it is,
        // and only the write's result says which. The erase names itself when it starts.
        _uiState.update { it.copy(stepText = string(R.string.flash_step_stopping), progress = 0f, isErasing = true, isVerifying = false, isStopping = true) }
        flasher.cancel()
    }

    /** Ends the verification pass early. Skipping is a success, not a failure. */
    fun skipVerification() {
        flasher.skipVerification()
    }

    /**
     * Full re-flash after a verification failure: the drive contents can't be
     * trusted, so the only honest recovery is writing (and verifying) again.
     */
    fun retryFlash() {
        // Once per failure: the first call moves the state on, so a second tap finds nothing to retry.
        val state = _uiState.value
        if (!state.isFinished || !state.canRetry) return
        if (request?.grant?.wasUnplugged() == true) {
            retireIfFailed()
            return
        }
        eta.reset()
        flasher.reset()
        _uiState.update {
            FlashUiState(stepText = string(R.string.flash_step_starting))
        }
        // The failed attempt's image is on the drive until this one's first byte.
        if (partlyWritten) noteOnDrive(unfinishedWords(ImageOnDrive.PART, ::string))
        notifications.startKeepAlive()
        flash()
    }

    /**
     * Called by the screen whenever the app's foreground-ness changes (lifecycle
     * state or window focus). Foregrounded: the in-app UI shows progress, so the
     * notification is dismissed. Backgrounded mid-run: post one immediately so the
     * status chip appears without waiting for the next progress tick.
     */
    fun onBackgroundedChanged(backgrounded: Boolean) {
        isBackgrounded = backgrounded
        val state = _uiState.value
        if (!backgrounded) {
            notifications.dismiss()
            if (state.isFinished) forgetRecord()
        } else if (!state.isFinished && !state.hasError) {
            notifications.postProgress(state.progress, state.toPhase())
        }
    }

    /**
     * The screen is gone: popped from the back stack, or destroyed with the app swiped out of
     * Recents or its activity reclaimed. Stop the flasher cooperatively so the write loop doesn't
     * keep running against a drive nobody is watching; the flasher's finally block releases the USB
     * interface. Until the write has returned the service keeps the process alive for it, and the
     * notification says it is stopping, not how far it got.
     */
    override fun onCleared() {
        synchronized(posting) {
            isLeft = true
            val state = _uiState.value
            if (!state.isFinished) notifications.postProgress(state.progress, if (state.phase == FlashPhase.WRITING) Phase.STOPPING else state.toPhase())
        }
        flasher.cancel()
    }

    /**
     * The write or its erase returned after its screen was left. Its result goes to a notification,
     * once; where Android won't show one and the drive needs erasing, the words wait for the next
     * time the app is opened, or show at once if it is open. If the drive was written or erased
     * again meanwhile, that is what the person needs to hear about, and this says nothing.
     */
    private fun tellAfterLeaving(ending: WriteEnding) {
        val shown = notifications.postCompletionUnlessSuperseded(string(ending.title), ending.text)
        notifications.stopKeepAlive()
        if (shown == null) return
        if (ending.needsErase && !shown) record.leave(drive, ending.text) else forgetRecord()
    }

    private val drive get() = request?.grant?.identity?.code.orEmpty()

    /** What the drive would hold if the app ended now. On disk before this returns, off the main thread. */
    private fun noteOnDrive(words: String) = record.note(drive, words, onDiskFirst = Looper.myLooper() != Looper.getMainLooper())

    /**
     * The screen or a notification says how the write ended, so the next opening of the app needn't.
     * A write that never reached the drive leaves alone what an earlier one left there.
     */
    private fun forgetRecord() {
        if (notifications.hasChangedDrive) record.forget(setOf(drive))
    }

    private fun FlashUiState.toPhase(): Phase = when {
        isStopping -> Phase.STOPPING
        isErasing -> Phase.ERASING
        isVerifying -> Phase.VERIFYING
        else -> Phase.FLASHING
    }

    /**
     * The reset path after a canceled write: really zero the partition
     * structures so nothing tries to mount the half-written image, then land
     * on the reset summary.
     */
    private fun eraseForReset(request: FlashRequest) {
        _uiState.update { it.copy(stepText = string(R.string.flash_step_erasing), progress = 0f, isStopping = false) }
        // The erase's zeros are the first thing sent. An earlier write's words stay if they are still waiting.
        val noted = !partlyWritten && drive !in record.untoldOrRunning()
        if (noted) noteOnDrive(joinSentences(string(R.string.stop_erase_partly_erased), string(R.string.stop_erase_again)))
        untilItReturns {
            // Whatever goes wrong on the way, the screen ends on one of two things: erased, or the
            // drive may be partly written with the way to erase it. Never a silent end.
            val result = try {
                flasher.eraseDevice(request.grant) { p ->
                    _uiState.update { it.copy(progress = p) }
                    notifications.postProgress(p, Phase.ERASING)
                }
            } catch (e: Exception) {
                // Nothing says how far it got, so it may have reached the drive.
                Log.e(TAG, "The erase after a stop failed unexpectedly", e)
                UsbFlasher.EraseResult.Error(string(R.string.error_erase_failed), wipeBegan = true)
            }
            if (result is UsbFlasher.EraseResult.Error) {
                // The erase's own reason, what the drive may hold, and the erase only where it can help.
                stopEraseFailure = result
                if (result.wipeBegan) notifications.claimDrive() else if (noted) record.forget(setOf(drive))
                val outcome = stopEraseOutcome(result.failure, partlyWritten, result.wipeBegan, request.grant.wasUnplugged(), ::string)
                if (isLeft) {
                    tellAfterLeaving(WriteEnding(R.string.notif_error_title, outcome.words, needsErase = outcome.offersErase))
                } else {
                    finishWithError(outcome.words, canRetry = false, offersErase = outcome.offersErase)
                }
                return@untilItReturns
            }
            notifications.claimDrive()
            val unconfirmed = if (result is UsbFlasher.EraseResult.DoneUnconfirmed) string(R.string.flash_saved_unconfirmed) else ""
            val words = joinSentences(string(R.string.flash_reset_success), unconfirmed)
            if (isLeft) {
                tellAfterLeaving(WriteEnding(R.string.notif_error_title, words))
                return@untilItReturns
            }
            notifications.stopKeepAlive()
            forgetRecord()
            _uiState.update { it.copy(stepText = words, progress = 1f, isFinished = true, hasError = false, isErased = true) }
        }
    }

    /**
     * Runs a write or an erase to its return, even when the screen is left on the way. Leaving
     * cancels [viewModelScope], and a canceled coroutine would never see the result: the one thing
     * that says what the drive holds, and the moment the foreground service can end.
     */
    private fun untilItReturns(work: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { work() } }
    }

    private fun string(resId: Int): String = getApplication<Application>().getString(resId)

    private fun flash() {
        val request = request ?: return
        untilItReturns {
            val result = write(request)
            // A stop asked for before the result: whatever the write returned, the drive gets erased,
            // unless the write had already finished.
            val stopAsked = isCanceledReset
            isCanceledReset = false
            when {
                isLeft -> tellAfterLeaving(leftEnding(result, flasher.imageOnDrive, request.isFile, stopAsked, ::string))
                result is UsbFlasher.Result.Success -> finishWell(result, request.isFile, stopAsked)
                result is UsbFlasher.Result.DriveNotConfirmed -> {
                    val words = if (request.grant.wasUnplugged()) unpluggedWords() else result.message
                    wordsAfterUnplug = words
                    finishWithError(words, canRetry = false, needsNewDrive = true)
                }
                // Canceled, or an error on the way out, which doesn't change what the person asked
                // for. The write loop has released the USB interface; now the erase can claim it.
                stopAsked -> eraseForReset(request)
                result is UsbFlasher.Result.WriteError ->
                    finishFailedWrite(request, result.message, result.fromTransfers, erase = result.takeIf { it.offersErase }, canRetry = false)
                result is UsbFlasher.Result.VerificationError ->
                    finishFailedWrite(request, result.message, result.fromTransfers, erase = null, canRetry = true)
                // Only a stop or leaving cancels a write, and both are handled above. Nothing is erased that nobody asked for.
                else -> finishWithError(unfinishedWords(flasher.imageOnDrive, ::string), canRetry = false, offersErase = partlyWritten)
            }
        }
    }

    /** The write itself, with its progress on the screen and in the notification. */
    private suspend fun write(request: FlashRequest): UsbFlasher.Result = try {
        flasher.flashImageToUsb(
            grant = request.grant,
            image = request.image,
            onStep = { step -> _uiState.update { it.copy(stepText = step) } },
            onProgress = { p ->
                val left = eta.update(clock(), p)
                _uiState.update { it.copy(progress = p, isVerifying = false, secondsLeft = left) }
                // A write told to stop can still report the chunk it was on.
                synchronized(posting) { notifications.postProgress(p, if (isLeft || isCanceledReset) Phase.STOPPING else Phase.FLASHING) }
            },
            onVerifyProgress = { p ->
                if (!_uiState.value.isVerifying) eta.reset()
                val left = eta.update(clock(), p)
                _uiState.update { it.copy(progress = p, isVerifying = true, secondsLeft = left) }
                notifications.postProgress(p, Phase.VERIFYING)
            },
            onImageOnDrive = { holds ->
                // The first byte makes whatever was known of this drive untrue.
                if (holds == ImageOnDrive.PART) notifications.claimDrive()
                if (notifications.speaksForDrive()) noteOnDrive(unfinishedWords(holds, ::string))
            }
        )
    } catch (e: Exception) {
        // The flasher turns its own failures into results; anything that still gets out
        // becomes one here, and a stop still goes on to its erase.
        Log.e(TAG, "The write failed unexpectedly", e)
        UsbFlasher.Result.WriteError(string(R.string.error_write_failed), fromTransfers = true)
    }

    private val FlashRequest.isFile get() = image is ImageToWrite.LocalFile

    private fun finishWell(result: UsbFlasher.Result.Success, isFile: Boolean, stopAsked: Boolean) {
        val words = successWords(result, isFile, stopAsked, ::string)
        // Side effects first: whoever sees "finished" can rely on them being done.
        notifications.stopKeepAlive()
        forgetRecord()
        if (isBackgrounded) {
            val ending = successEnding(words, result.verification, isFile, ::string)
            notifications.postCompletion(string(ending.title), ending.text)
        }
        _uiState.update {
            it.copy(stepText = words, progress = 1f, isErasing = false, isStopping = false, isVerifying = false, isFinished = true, verification = result.verification, sizeKnown = result.sizeKnown, secondsLeft = null)
        }
    }

    /** A failure of the write or its checks. [erase]: the same failure where it offers the erase, with its words after an unplug. */
    private fun finishFailedWrite(request: FlashRequest, message: String, fromTransfers: Boolean, erase: UsbFlasher.Result.WriteError?, canRetry: Boolean) {
        wordsAfterUnplug = when {
            erase != null -> erase.wordsIfUnplugged ?: message
            fromTransfers -> null
            message == string(R.string.error_authenticity_failed) -> string(R.string.error_authenticity_failed_no_retry)
            else -> message
        }
        if (request.grant.wasUnplugged()) {
            // Unplugged before the result: Try again is gone, and the words follow the same rule as a later unplug.
            finishWithError(wordsAfterUnplug ?: unpluggedWords(), canRetry = false, needsNewDrive = erase == null, offersErase = erase != null)
        } else {
            finishWithError(message, canRetry = canRetry, offersErase = erase != null)
        }
    }

    private fun finishWithError(message: String, canRetry: Boolean, needsNewDrive: Boolean = false, offersErase: Boolean = false) {
        notifications.stopKeepAlive()
        val shown = isBackgrounded && notifications.postCompletion(string(R.string.notif_error_title), message)
        errorNotificationPosted = errorNotificationPosted || isBackgrounded
        if (isBackgrounded && !shown && (offersErase || partlyWritten)) {
            // Nobody is looking and no notification can say it. The screen forgets this once it is seen.
            record.leave(drive, if (offersErase) message else joinSentences(message, string(R.string.error_part_written)))
        } else {
            forgetRecord()
        }
        _uiState.update {
            it.copy(
                isStopping = false,
                stepText = message,
                isVerifying = false,
                isFinished = true,
                hasError = true,
                canRetry = canRetry,
                needsNewDrive = needsNewDrive,
                offersErase = offersErase
            )
        }
    }
}

private const val TAG = "FlashViewModel"

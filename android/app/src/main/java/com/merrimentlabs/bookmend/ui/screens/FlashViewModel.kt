package com.merrimentlabs.bookmend.ui.screens

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.util.joinSentences
import com.merrimentlabs.bookmend.usb.FlashNotificationController
import com.merrimentlabs.bookmend.usb.FlashNotificationController.Phase
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import com.merrimentlabs.bookmend.usb.UsbFlasher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
 * leaving the screen never leaves a write loop running unseen.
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
    private val notifications: FlashNotificationController = FlashNotificationController(application),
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
            val outcome = stopEraseOutcome(stopped.failure, writeStarted, stopped.wipeBegan, unplugged = true, ::string)
            _uiState.update { it.copy(stepText = outcome.words, canRetry = false, needsNewDrive = false, offersErase = outcome.offersErase) }
            if (errorNotificationPosted) notifications.postCompletion(string(R.string.notif_error_title), outcome.words, isError = true)
            return
        }
        val words = wordsAfterUnplug ?: unpluggedWords()
        // A failure that offers the erase keeps it as the way on, and its words say to plug the drive in.
        val erase = before.offersErase
        _uiState.update { it.copy(stepText = words, canRetry = false, needsNewDrive = !erase) }
        if (errorNotificationPosted) notifications.postCompletion(string(R.string.notif_error_title), words, isError = true)
    }

    /** The erase after a stop didn't finish: why, and whether its zeros reached the drive. Null otherwise. */
    @Volatile
    private var stopEraseFailure: UsbFlasher.EraseResult.Error? = null

    /** The unplugged sentence: "may be partly written" only once a write had started. */
    private fun unpluggedWords(): String =
        string(if (writeStarted) R.string.error_drive_unplugged else R.string.error_drive_unplugged_unwritten)

    /** A write reached the drive in this screen: from then on, an unplug may have left it partly written. */
    @Volatile
    private var writeStarted = false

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
            notifications.dismissProgress()
        } else if (!state.isFinished && !state.hasError) {
            notifications.postProgress(state.progress, state.toPhase())
        }
    }

    /**
     * The body of the "Recovery drive ready" notification. The title already says the drive is
     * ready, so the body leads with the check that passed (the chip's words) and keeps the rest of
     * the message: that the check was skipped, that writing had finished when stopped, or that
     * the drive didn't confirm it finished saving.
     */
    private fun readyNotificationText(message: String, verification: UsbFlasher.Verification): String {
        val ready = string(R.string.flash_success_verified)
        val rest = message.replace(Regex("\\s*" + Regex.escape(ready) + "\\.?"), " ").replace(Regex("\\s+"), " ").trim()
        val check = when (verification) {
            UsbFlasher.Verification.AUTHENTIC -> string(R.string.flash_verified_chip)
            UsbFlasher.Verification.CHECKSUM_ONLY -> string(R.string.flash_download_verified_chip)
            else -> ""
        }
        return joinSentences(check, rest)
    }

    /**
     * The screen was popped from the back stack. Stop the flasher cooperatively so
     * the write loop doesn't keep running against a drive nobody is watching; the
     * flasher's finally block releases the USB interface.
     */
    override fun onCleared() {
        flasher.cancel()
    }

    /**
     * The screen was left while a write or erase ran. Its coroutine is canceled, so none of the
     * endings that stop the foreground service is reached. This runs when the flasher has
     * returned: the drive is let go and no more progress can be posted, so the service and its
     * progress notification end here and nothing brings them back. A result posted earlier is
     * never touched: a finished write has no coroutine left to cancel.
     */
    private fun endKeepAliveAfterLeaving() {
        notifications.stopKeepAlive()
        notifications.dismissProgress()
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
        viewModelScope.launch {
            // Whatever goes wrong on the way, the screen ends on one of two things: erased, or the
            // drive may be partly written with the way to erase it. Never a silent end.
            val result = try {
                flasher.eraseDevice(request.grant) { p ->
                    _uiState.update { it.copy(progress = p) }
                    notifications.postProgress(p, Phase.ERASING)
                }
            } catch (e: CancellationException) {
                endKeepAliveAfterLeaving()
                throw e
            } catch (e: Exception) {
                // Nothing says how far it got, so it may have reached the drive.
                Log.e(TAG, "The erase after a stop failed unexpectedly", e)
                UsbFlasher.EraseResult.Error(string(R.string.error_erase_failed), wipeBegan = true)
            }
            notifications.stopKeepAlive()
            when (result) {
                is UsbFlasher.EraseResult.Error -> {
                    // The erase's own reason, what the drive may hold, and the erase only where it can help.
                    stopEraseFailure = result
                    val outcome = stopEraseOutcome(result.failure, writeStarted, result.wipeBegan, request.grant.wasUnplugged(), ::string)
                    finishWithError(outcome.words, canRetry = false, offersErase = outcome.offersErase)
                }
                is UsbFlasher.EraseResult.Done -> _uiState.update {
                    it.copy(stepText = string(R.string.flash_reset_success), progress = 1f, isFinished = true, hasError = false, isErased = true)
                }
                is UsbFlasher.EraseResult.DoneUnconfirmed -> _uiState.update {
                    it.copy(stepText = joinSentences(string(R.string.flash_reset_success), string(R.string.flash_saved_unconfirmed)), progress = 1f, isFinished = true, hasError = false, isErased = true)
                }
            }
        }
    }

    private fun string(resId: Int): String = getApplication<Application>().getString(resId)

    private fun flash() {
        val request = request ?: return
        viewModelScope.launch {
            val result = try { flasher.flashImageToUsb(
                grant = request.grant,
                image = request.image,
                onStep = { step ->
                    if (step == string(R.string.step_writing_usb)) writeStarted = true
                    _uiState.update { it.copy(stepText = step) }
                },
                onProgress = { p ->
                    writeStarted = true
                    val left = eta.update(clock(), p)
                    _uiState.update { it.copy(progress = p, isVerifying = false, secondsLeft = left) }
                    notifications.postProgress(p, Phase.FLASHING)
                },
                onVerifyProgress = { p ->
                    if (!_uiState.value.isVerifying) eta.reset()
                    val left = eta.update(clock(), p)
                    _uiState.update { it.copy(progress = p, isVerifying = true, secondsLeft = left) }
                    notifications.postProgress(p, Phase.VERIFYING)
                }
            ) } catch (e: CancellationException) {
                endKeepAliveAfterLeaving()
                throw e
            } catch (e: Exception) {
                // The flasher turns its own failures into results; anything that still gets out
                // becomes one here, and a stop still goes on to its erase.
                Log.e(TAG, "The write failed unexpectedly", e)
                UsbFlasher.Result.WriteError(string(R.string.error_write_failed), fromTransfers = true)
            }

            when (result) {
                is UsbFlasher.Result.Canceled -> {
                    if (isCanceledReset) {
                        // The write loop has released the USB interface; now the
                        // reset-erase can claim it.
                        isCanceledReset = false
                        eraseForReset(request)
                    } else {
                        // Canceled because the screen was left (onCleared).
                        notifications.stopKeepAlive()
                    }
                }
                is UsbFlasher.Result.Success -> {
                    // A picked file is only known to be shaped like a disk image and written
                    // faithfully, so its words never call it a recovery drive.
                    val isFile = request.image is ImageToWrite.LocalFile
                    // A stop that landed as the write finished doesn't erase it: every byte is on the
                    // drive. The words say so, not that a check was skipped: the person asked to stop.
                    val stoppedAfterWrite = isCanceledReset
                    isCanceledReset = false
                    // A picked file that reported no size: lead with what is known, the bytes that were read.
                    val unsized = isFile && !result.sizeKnown
                    val done = when {
                        stoppedAfterWrite && unsized -> string(R.string.flash_stopped_after_write_file_unsized)
                        stoppedAfterWrite -> string(if (isFile) R.string.flash_stopped_after_write_file else R.string.flash_stopped_after_write)
                        result.verification == UsbFlasher.Verification.AUTHENTIC -> string(R.string.flash_success_verified)
                        result.verification == UsbFlasher.Verification.CHECKSUM_ONLY -> string(R.string.flash_success_checksum_only)
                        // A picked file (WRITE_VERIFIED, or SKIPPED, which only a picked file reaches): the
                        // chip says every byte matches the file when it does; the title doesn't repeat it.
                        unsized -> string(R.string.flash_success_file_unsized)
                        else -> string(R.string.flash_success_file)
                    }.let { words ->
                        // Without a declared length, a file that ended early looks like one that ended at its end.
                        if (result.sizeKnown) words else joinSentences(words, string(R.string.flash_file_size_unknown))
                    }
                    // What was read back matched; that the drive saved it isn't known, so it says so.
                    val message = if (result.flushConfirmed) done else joinSentences(done, string(R.string.flash_saved_unconfirmed))
                    // Side effects first: whoever sees "finished" can rely on them being done.
                    notifications.stopKeepAlive()
                    if (isBackgrounded) {
                        notifications.postCompletion(string(if (isFile) R.string.notif_success_title_file else R.string.notif_success_title), if (isFile) message else readyNotificationText(message, result.verification), isError = false)
                    }
                    _uiState.update {
                        it.copy(stepText = message, progress = 1f, isErasing = false, isStopping = false, isVerifying = false, isFinished = true, verification = result.verification, sizeKnown = result.sizeKnown, secondsLeft = null)
                    }
                }
                is UsbFlasher.Result.WriteError, is UsbFlasher.Result.VerificationError -> {
                    if (isCanceledReset) {
                        // The person asked to stop and erase; an error on the way out doesn't change that.
                        isCanceledReset = false
                        eraseForReset(request)
                    } else {
                        val message = (result as? UsbFlasher.Result.WriteError)?.message ?: (result as UsbFlasher.Result.VerificationError).message
                        val fromTransfers = (result as? UsbFlasher.Result.WriteError)?.fromTransfers ?: (result as UsbFlasher.Result.VerificationError).fromTransfers
                        val erase = (result as? UsbFlasher.Result.WriteError)?.takeIf { it.offersErase }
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
                            finishWithError(message, canRetry = result is UsbFlasher.Result.VerificationError, offersErase = erase != null)
                        }
                    }
                }
                is UsbFlasher.Result.DriveNotConfirmed -> {
                    val words = if (request.grant.wasUnplugged()) unpluggedWords() else result.message
                    wordsAfterUnplug = words
                    finishWithError(words, canRetry = false, needsNewDrive = true)
                }
            }
        }
    }

    private fun finishWithError(message: String, canRetry: Boolean, needsNewDrive: Boolean = false, offersErase: Boolean = false) {
        notifications.stopKeepAlive()
        if (isBackgrounded) {
            notifications.postCompletion(string(R.string.notif_error_title), message, isError = true)
            errorNotificationPosted = true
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

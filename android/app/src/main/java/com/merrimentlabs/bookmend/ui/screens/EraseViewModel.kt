package com.merrimentlabs.bookmend.ui.screens

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.FlashNotificationController
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteRecord
import com.merrimentlabs.bookmend.usb.WriteGrant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Snapshot of everything [EraseScreen] needs to render. */
data class EraseUiState(
    val stepText: String = "",
    val detailText: String? = null,
    val progress: Float = 0f,
    val isFinished: Boolean = false,
    val hasError: Boolean = false,
    /** The screen was rebuilt without a hold made in this process: nothing runs, the person is asked again. */
    val isInterrupted: Boolean = false,
    /** The drive was unplugged, or the one at its port isn't the one held: the way on is the drive step. */
    val needsNewDrive: Boolean = false,
)

/**
 * ViewModel for the standalone erase flow (the overflow menu's "Erase a USB
 * drive"). Drives [UsbFlasher.eraseDevice], which zeroes the drive's
 * partition structures. [grant] is null when the screen was rebuilt without a
 * hold, and then nothing is erased.
 *
 * The erase takes seconds, so unlike the flash flow there is no foreground
 * service or notification story; the ViewModel just needs to survive
 * configuration changes mid-wipe.
 */
class EraseViewModel(
    application: Application,
    private val grant: WriteGrant?,
    private val flasher: UsbFlasher = UsbFlasher(application.getSystemService(Context.USB_SERVICE) as UsbManager, application),
) : AndroidViewModel(application) {


    private val _uiState = MutableStateFlow(
        if (grant == null) EraseUiState(isInterrupted = true)
        else EraseUiState(stepText = application.getString(R.string.erase_step))
    )
    val uiState: StateFlow<EraseUiState> = _uiState.asStateFlow()

    private var started = false

    /** Starts the wipe. Idempotent across recomposition and recreation; does nothing without a grant. */
    fun start() {
        val grant = grant ?: return
        if (started) return
        started = true

        viewModelScope.launch {
            val result = flasher.eraseDevice(grant) { p ->
                _uiState.update { it.copy(progress = p) }
            }
            if (result !is UsbFlasher.EraseResult.Error) {
                // Whatever an earlier write said about this drive, it is blank now.
                val drive = grant.identity.code
                FlashNotificationController(getApplication(), drive).claimDrive()
                WriteRecord(getApplication()).forget(setOf(drive))
            }
            when (result) {
                is UsbFlasher.EraseResult.Done, is UsbFlasher.EraseResult.DoneUnconfirmed -> _uiState.update {
                    it.copy(
                        stepText = string(R.string.erase_success),
                        detailText = string(if (result is UsbFlasher.EraseResult.Done) R.string.erase_success_detail else R.string.erase_success_detail_unconfirmed),
                        progress = 1f,
                        isFinished = true
                    )
                }
                is UsbFlasher.EraseResult.Error -> _uiState.update {
                    it.copy(
                        stepText = result.message,
                        isFinished = true,
                        hasError = true,
                        needsNewDrive = result.driveNotConfirmed || grant.wasUnplugged()
                    )
                }
            }
        }
    }

    private fun string(resId: Int, vararg args: Any): String =
        getApplication<Application>().getString(resId, *args)
}

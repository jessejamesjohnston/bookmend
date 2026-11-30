package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import java.io.IOException

/**
 * Checks a file from the picker before any drive is chosen, with the same
 * rule the write applies ([RecoveryImageFormat]), so a file that isn't a
 * recovery image is refused where it was picked, with what the app expects.
 */
class PickedImageCheck(private val context: Context) {

    /** The message to show for [uri], or null when it may be written. Reads only the file's first bytes. */
    fun refusal(uri: String): Int? {
        val parsed = uri.toUri()
        return try {
            val size = context.pickedFileSize(parsed).takeIf { it > 0 }
            val open = { context.contentResolver.openInputStream(parsed) ?: throw IOException("the provider gave no stream") }
            when (RecoveryImageFormat.check(open, size)) {
                RecoveryImageFormat.Verdict.DISK_IMAGE, RecoveryImageFormat.Verdict.ZIPPED_DISK_IMAGE -> null
                RecoveryImageFormat.Verdict.NOT_AN_IMAGE -> R.string.error_not_recovery_image
                RecoveryImageFormat.Verdict.ZIP_WITHOUT_AN_IMAGE -> R.string.error_invalid_zip
                RecoveryImageFormat.Verdict.TOO_SMALL -> R.string.error_image_too_small
            }
        } catch (e: IOException) {
            Log.e(TAG, "Couldn't read the picked file", e)
            R.string.error_open_local
        } catch (e: SecurityException) {
            Log.e(TAG, "No longer allowed to read the picked file", e)
            R.string.error_open_local
        }
    }

    private companion object {
        const val TAG = "PickedImageCheck"
    }
}

package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.ImageOnDrive
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.util.joinSentences

/*
 * What a write says once it is over: on its finished screen, in its notification, and when nobody
 * was on its screen any more. Pure functions of how it ended, so every state can be read in a test.
 */

/**
 * The finished screen's words for a write that succeeded. A picked file ([isFile]) is only known to
 * be shaped like a disk image and written faithfully, so its words never call it a recovery drive.
 *
 * @param stopAsked A stop landed as the write finished. It doesn't erase the drive, since every byte
 *   is there, and the words say so, not that a check was skipped: the person asked to stop.
 */
internal fun successWords(result: UsbFlasher.Result.Success, isFile: Boolean, stopAsked: Boolean, string: (Int) -> String): String {
    // A picked file that reported no size: lead with what is known, the bytes that were read.
    val unsized = isFile && !result.sizeKnown
    val done = when {
        stopAsked && unsized -> string(R.string.flash_stopped_after_write_file_unsized)
        stopAsked -> string(if (isFile) R.string.flash_stopped_after_write_file else R.string.flash_stopped_after_write)
        result.verification == UsbFlasher.Verification.AUTHENTIC -> string(R.string.flash_success_verified)
        result.verification == UsbFlasher.Verification.CHECKSUM_ONLY -> string(R.string.flash_success_checksum_only)
        // A picked file (WRITE_VERIFIED, or SKIPPED, which only a picked file reaches): the
        // chip says every byte matches the file when it does; the title doesn't repeat it.
        unsized -> string(R.string.flash_success_file_unsized)
        else -> string(R.string.flash_success_file)
    }
    return joinSentences(
        done,
        // Without a declared length, a file that ended early looks like one that ended at its end.
        if (result.sizeKnown) "" else string(R.string.flash_file_size_unknown),
        // What was read back matched; that the drive saved it isn't known, so it says so.
        if (result.flushConfirmed) "" else string(R.string.flash_saved_unconfirmed),
    )
}

/**
 * A write that is over, as a notification says it.
 *
 * @property needsErase The drive may hold something that must not be used as it is, so these words
 *   have to reach the person even when no notification can.
 */
internal data class WriteEnding(val title: Int, val text: String, val needsErase: Boolean = false)

/** A successful write's notification, from the finished screen's [words]. */
internal fun successEnding(words: String, verification: UsbFlasher.Verification, isFile: Boolean, string: (Int) -> String): WriteEnding {
    if (isFile) return WriteEnding(R.string.notif_success_title_file, words)
    // The title already says the drive is ready, so the text leads with the check that passed (the
    // chip's words) and keeps the rest: that the check was skipped, that writing had finished when
    // stopped, or that the drive didn't confirm it finished saving.
    val ready = string(R.string.flash_success_verified)
    val rest = words.replace(Regex("\\s*" + Regex.escape(ready) + "\\.?"), " ").replace(Regex("\\s+"), " ").trim()
    val check = when (verification) {
        UsbFlasher.Verification.AUTHENTIC -> string(R.string.flash_verified_chip)
        UsbFlasher.Verification.CHECKSUM_ONLY -> string(R.string.flash_download_verified_chip)
        else -> ""
    }
    return WriteEnding(R.string.notif_success_title, joinSentences(check, rest))
}

/**
 * What a write says when its screen was left before it returned: the app was swiped out of
 * Recents, or Android reclaimed its screen. Leaving stops the write wherever it is, so the words follow from
 * what the drive holds:
 * - the write had finished, and only the check was cut short: the same words as skipping the check,
 *   unless the drive never confirmed it saved everything (it may have been pulled meanwhile);
 * - the download didn't match Google's checksum: that, and to erase the drive before using it;
 * - part or all of an image is there, unfinished or unchecked: to erase it before using it;
 * - nothing was sent: that, or the write's own reason where it had already failed on its own.
 */
internal fun leftEnding(result: UsbFlasher.Result, holds: ImageOnDrive, isFile: Boolean, stopAsked: Boolean, string: (Int) -> String): WriteEnding = when {
    result is UsbFlasher.Result.Success && result.flushConfirmed -> successEnding(successWords(result, isFile, stopAsked, string), result.verification, isFile, string)
    result is UsbFlasher.Result.VerificationError && !result.fromTransfers ->
        WriteEnding(R.string.notif_error_title, joinSentences(string(R.string.error_authenticity_failed_no_retry), string(R.string.erase_before_use)), needsErase = true)
    holds != ImageOnDrive.NONE -> WriteEnding(R.string.notif_error_title, unfinishedWords(holds, string), needsErase = true)
    result is UsbFlasher.Result.WriteError && !stopAsked -> WriteEnding(R.string.notif_error_title, result.message)
    result is UsbFlasher.Result.DriveNotConfirmed && !stopAsked -> WriteEnding(R.string.notif_error_title, result.message)
    else -> WriteEnding(R.string.notif_error_title, unfinishedWords(holds, string))
}

/** What a write that ends now, before its checks, leaves on the drive. */
internal fun unfinishedWords(holds: ImageOnDrive, string: (Int) -> String): String = string(
    when (holds) {
        ImageOnDrive.NONE -> R.string.left_unwritten
        ImageOnDrive.PART -> R.string.left_partly_written
        ImageOnDrive.WHOLE -> R.string.left_unchecked
    }
)

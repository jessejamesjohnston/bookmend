package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.EraseFailure
import com.merrimentlabs.bookmend.util.joinSentences

/** What the screen says after a stop whose erase didn't finish, and whether it offers the erase. */
data class StopEraseOutcome(val words: String, val offersErase: Boolean)

/**
 * The words and the way on after a stop whose erase didn't finish. These are safety words, since the
 * drive may hold part of an image, so each is plain and exact:
 * - First, why the erase didn't finish, the erase's own reason. An unplug, before or after the
 *   erase's answer, gives the same words; only a sector size erasing can never fix outranks it.
 * - Then what the drive may hold: "partly written" only once the write had started, "partly erased"
 *   when only the erase's zeros reached it, otherwise that nothing was written.
 * - The erase is offered only when the drive may hold something to clean up and erasing it could
 *   work, and then the last sentence says to erase it, so the words and the button agree. Otherwise
 *   the one way on is back to the start.
 *
 * @param unplugged The held drive was unplugged, whenever that was noticed.
 */
fun stopEraseOutcome(failure: EraseFailure, writeStarted: Boolean, wipeBegan: Boolean, unplugged: Boolean, string: (Int) -> String): StopEraseOutcome {
    val sector = failure == EraseFailure.SECTOR_SIZE
    val gone = !sector && (unplugged || failure == EraseFailure.UNPLUGGED)
    // The device at the port isn't (or can't be told to be) the held drive: "the drive" alone would name the wrong one.
    val chosen = !gone && (failure == EraseFailure.DIFFERENT_DRIVE || failure == EraseFailure.SIZE_UNREAD)
    val why = when {
        sector -> listOf(R.string.stop_erase_couldnt, R.string.stop_erase_why_sector)
        gone -> listOf(R.string.stop_erase_unplugged)
        failure == EraseFailure.DIFFERENT_DRIVE -> listOf(R.string.stop_erase_couldnt, R.string.stop_erase_why_other_drive)
        failure == EraseFailure.SIZE_UNREAD -> listOf(R.string.stop_erase_couldnt, R.string.stop_erase_why_size_unread)
        failure == EraseFailure.FLUSH -> listOf(R.string.stop_erase_couldnt, R.string.stop_erase_why_flush)
        else -> listOf(R.string.stop_erase_couldnt, R.string.stop_erase_why_failed)
    }
    val holds = when {
        writeStarted -> if (chosen) R.string.stop_erase_partly_written_chosen else R.string.stop_erase_partly_written
        wipeBegan -> if (chosen) R.string.stop_erase_partly_erased_chosen else R.string.stop_erase_partly_erased
        else -> if (chosen) R.string.stop_erase_unwritten_chosen else R.string.stop_erase_unwritten
    }
    val offersErase = (writeStarted || wipeBegan) && !sector
    val action = when {
        !offersErase -> null
        gone -> R.string.stop_erase_plug_in
        chosen -> R.string.stop_erase_plug_in_chosen
        else -> R.string.stop_erase_again
    }
    val parts = why + holds + listOfNotNull(action)
    return StopEraseOutcome(joinSentences(*parts.map(string).toTypedArray()), offersErase)
}

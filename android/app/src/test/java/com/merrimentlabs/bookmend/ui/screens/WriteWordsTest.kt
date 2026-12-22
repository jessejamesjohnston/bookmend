package com.merrimentlabs.bookmend.ui.screens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.ImageOnDrive
import com.merrimentlabs.bookmend.usb.UsbFlasher.Result
import com.merrimentlabs.bookmend.usb.UsbFlasher.Verification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a write says after its screen was left, in every state it can return in. */
@RunWith(RobolectricTestRunner::class)
class WriteWordsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private data class Case(val result: Result, val holds: ImageOnDrive, val isFile: Boolean, val stopAsked: Boolean)

    private val results = Verification.entries.flatMap { listOf(Result.Success(it), Result.Success(it, flushConfirmed = false)) } + listOf(
        Result.Canceled,
        Result.WriteError("The write's own reason", fromTransfers = false),
        Result.WriteError("A transfer failed", fromTransfers = true),
        Result.VerificationError("The checksum didn't match"),
        Result.VerificationError("The read-back failed", fromTransfers = true),
        Result.DriveNotConfirmed("Another drive is at that port"),
    )

    private val all = results.flatMap { result ->
        ImageOnDrive.entries.flatMap { holds ->
            listOf(false, true).flatMap { file -> listOf(false, true).map { stop -> Case(result, holds, file, stop) } }
        }
    }

    /** A finished write is only told as one if the drive confirmed it had saved everything. */
    private val Case.finished get() = result is Result.Success && result.flushConfirmed

    private fun Case.ending() = leftEnding(result, holds, isFile, stopAsked, context::getString)

    @Test
    fun aDriveThatHoldsAnUnfinishedImageIsAlwaysCalledUnfit() {
        for (case in all.filter { it.holds != ImageOnDrive.NONE && !it.finished }) {
            val ending = case.ending()
            assertTrue("$case: must reach the person", ending.needsErase)
            assertEquals("$case", R.string.notif_error_title, ending.title)
            assertTrue("$case: ${ending.text}", Regex("Erase (it|the drive) before using it\\.$").containsMatchIn(ending.text))
        }
    }

    @Test
    fun aDriveNothingWasSentToIsNeverCalledPartlyWritten() {
        // A checksum is only compared once the whole image is on the drive.
        for (case in all.filter { it.holds == ImageOnDrive.NONE && it.result != Result.VerificationError("The checksum didn't match") }) {
            val text = case.ending().text
            assertFalse("$case: $text", "partly written" in text || "Erase it" in text)
        }
    }

    @Test
    fun aFinishedWriteNeverAsksForAnErase() {
        for (case in all.filter { it.finished }) {
            val ending = case.ending()
            assertFalse("$case", ending.needsErase)
            assertEquals("$case", if (case.isFile) R.string.notif_success_title_file else R.string.notif_success_title, ending.title)
        }
    }

    /** One exact row per state a person can leave in: the words they read, not the formula restated. */
    @Test
    fun eachRowSaysExactlyThis() {
        fun text(result: Result, holds: ImageOnDrive, isFile: Boolean = false, stopAsked: Boolean = false) = Case(result, holds, isFile, stopAsked).ending().text
        val rows = listOf(
            text(Result.Canceled, ImageOnDrive.NONE) to "Stopped. Nothing was written to the drive.",
            text(Result.Canceled, ImageOnDrive.PART) to "Stopped. The drive may be partly written. Erase it before using it.",
            text(Result.Canceled, ImageOnDrive.WHOLE) to "Stopped before the drive was checked. Erase it before using it.",
            text(Result.WriteError("Too small"), ImageOnDrive.NONE) to "Too small",
            text(Result.WriteError("Too small"), ImageOnDrive.NONE, stopAsked = true) to "Stopped. Nothing was written to the drive.",
            text(Result.WriteError("Pulled", fromTransfers = true), ImageOnDrive.PART) to "Stopped. The drive may be partly written. Erase it before using it.",
            text(Result.VerificationError("The checksum didn't match"), ImageOnDrive.WHOLE) to
                "The download didn't match Google's published checksum, so it may be damaged. Erase the drive before using it.",
            text(Result.DriveNotConfirmed("Another drive"), ImageOnDrive.NONE) to "Another drive",
            text(Result.Success(Verification.CHECKSUM_ONLY), ImageOnDrive.WHOLE) to "Download matches Google's checksum. The check was skipped.",
            text(Result.Success(Verification.AUTHENTIC), ImageOnDrive.WHOLE) to "Matches Google's checksum",
            text(Result.Success(Verification.SKIPPED), ImageOnDrive.WHOLE, isFile = true) to "The image file is on the drive",
            text(Result.Success(Verification.SKIPPED, flushConfirmed = false), ImageOnDrive.PART, isFile = true) to
                "Stopped. The drive may be partly written. Erase it before using it.",
            text(Result.Success(Verification.CHECKSUM_ONLY), ImageOnDrive.WHOLE, stopAsked = true) to
                "Download matches Google's checksum. Writing had finished when you stopped, so the drive wasn't erased.",
        )
        for ((actual, expected) in rows) assertEquals(expected, actual)
    }
}

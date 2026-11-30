package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.EraseFailure
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every state a stop's failed erase can end in, generated: why, whether the write had started,
 * whether the erase's zeros reached the drive, and whether it was unplugged.
 */
@RunWith(RobolectricTestRunner::class)
class StopEraseWordsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val all = EraseFailure.entries.flatMap { failure ->
        listOf(false, true).flatMap { written ->
            listOf(false, true).flatMap { wiped ->
                listOf(false, true).map { unplugged -> Case(failure, written, wiped, unplugged) }
            }
        }
    }

    private data class Case(val failure: EraseFailure, val written: Boolean, val wiped: Boolean, val unplugged: Boolean)

    private fun Case.outcome() = stopEraseOutcome(failure, written, wiped, unplugged, context::getString)

    private fun sentences(words: String) = words.split(Regex("(?<=\\.) ")).map { it.trimEnd('.') }

    @Test
    fun partlyWrittenOnlyOnceTheWriteHadStarted() {
        for (case in all) {
            val words = case.outcome().words
            assertEquals("$case: $words", case.written, "partly written" in words)
            assertEquals("$case: $words", !case.written && case.wiped, "partly erased" in words)
            assertEquals("$case: $words", !case.written && !case.wiped, words.contains("Nothing was written"))
        }
    }

    @Test
    fun theEraseIsOfferedOnlyWhereItCanHelpAndTheLastSentenceSaysToDoIt() {
        for (case in all) {
            val outcome = case.outcome()
            val helps = (case.written || case.wiped) && case.failure != EraseFailure.SECTOR_SIZE
            assertEquals("$case: ${outcome.words}", helps, outcome.offersErase)
            val last = sentences(outcome.words).last()
            if (helps) {
                assertTrue("$case ends by saying to erase: ${outcome.words}", last.lowercase().contains("erase it"))
            } else {
                // Back to start is the one way on: nothing tells the person to erase or to choose a drive.
                assertFalse("$case: ${outcome.words}", outcome.words.contains("erase it") || outcome.words.contains("Erase it"))
                assertFalse("$case: ${outcome.words}", outcome.words.contains("choose", ignoreCase = true) && outcome.words.contains("again"))
            }
        }
    }

    @Test
    fun theReasonIsKept() {
        for (case in all) {
            val words = case.outcome().words
            when {
                case.failure == EraseFailure.SECTOR_SIZE -> assertTrue(words, words.contains("sector size") && words.contains("won't work"))
                case.unplugged || case.failure == EraseFailure.UNPLUGGED -> assertTrue(words, words.startsWith("The drive was unplugged"))
                case.failure == EraseFailure.FLUSH -> assertTrue(words, words.contains("error while saving the erase"))
                case.failure == EraseFailure.DIFFERENT_DRIVE -> assertTrue(words, words.contains("isn't the one you chose") && !words.contains("The drive may"))
                case.failure == EraseFailure.SIZE_UNREAD -> assertTrue(words, words.contains("couldn't read the size") && !words.contains("The drive may"))
                else -> assertTrue(words, words.contains("write-protected, busy, or unplugged"))
            }
        }
    }

    /** One exact row per reason and state: the words a person reads, not the formula restated. */
    @Test
    fun eachRowSaysExactlyThis() {
        fun words(failure: EraseFailure, written: Boolean, wiped: Boolean, unplugged: Boolean) =
            stopEraseOutcome(failure, written, wiped, unplugged, context::getString)
        val rows = listOf(
            words(EraseFailure.ERASE, true, true, false) to StopEraseOutcome("Couldn't erase the drive after the stop. It may be write-protected, busy, or unplugged. The drive may be partly written. Erase it again.", true),
            words(EraseFailure.ERASE, false, true, false) to StopEraseOutcome("Couldn't erase the drive after the stop. It may be write-protected, busy, or unplugged. The drive may be partly erased. Erase it again.", true),
            words(EraseFailure.ERASE, false, false, false) to StopEraseOutcome("Couldn't erase the drive after the stop. It may be write-protected, busy, or unplugged. Nothing was written to the drive.", false),
            words(EraseFailure.FLUSH, true, true, false) to StopEraseOutcome("Couldn't erase the drive after the stop. It reported an error while saving the erase, so it may be faulty. The drive may be partly written. Erase it again.", true),
            words(EraseFailure.FLUSH, false, true, false) to StopEraseOutcome("Couldn't erase the drive after the stop. It reported an error while saving the erase, so it may be faulty. The drive may be partly erased. Erase it again.", true),
            words(EraseFailure.SECTOR_SIZE, false, false, false) to StopEraseOutcome("Couldn't erase the drive after the stop. It uses a sector size Bookmend can't write, so erasing it again won't work. Nothing was written to the drive.", false),
            words(EraseFailure.SECTOR_SIZE, true, false, true) to StopEraseOutcome("Couldn't erase the drive after the stop. It uses a sector size Bookmend can't write, so erasing it again won't work. The drive may be partly written.", false),
            words(EraseFailure.UNPLUGGED, true, false, true) to StopEraseOutcome("The drive was unplugged, and the erase after the stop didn't finish. The drive may be partly written. Plug it in and erase it.", true),
            words(EraseFailure.ERASE, false, true, true) to StopEraseOutcome("The drive was unplugged, and the erase after the stop didn't finish. The drive may be partly erased. Plug it in and erase it.", true),
            words(EraseFailure.UNPLUGGED, false, false, true) to StopEraseOutcome("The drive was unplugged, and the erase after the stop didn't finish. Nothing was written to the drive.", false),
            // A different drive that is also unplugged: the unplug wins, and "the drive" is the one chosen.
            words(EraseFailure.DIFFERENT_DRIVE, true, false, true) to StopEraseOutcome("The drive was unplugged, and the erase after the stop didn't finish. The drive may be partly written. Plug it in and erase it.", true),
            words(EraseFailure.DIFFERENT_DRIVE, true, false, false) to StopEraseOutcome("Couldn't erase the drive after the stop. The drive at that port isn't the one you chose. The drive you chose may be partly written. Plug in the drive you chose and erase it.", true),
            words(EraseFailure.DIFFERENT_DRIVE, false, false, false) to StopEraseOutcome("Couldn't erase the drive after the stop. The drive at that port isn't the one you chose. Nothing was written to the drive you chose.", false),
            words(EraseFailure.SIZE_UNREAD, true, false, false) to StopEraseOutcome("Couldn't erase the drive after the stop. Bookmend couldn't read the size of the drive at that port, so it can't tell it's the one you chose. The drive you chose may be partly written. Plug in the drive you chose and erase it.", true),
            words(EraseFailure.SIZE_UNREAD, false, false, false) to StopEraseOutcome("Couldn't erase the drive after the stop. Bookmend couldn't read the size of the drive at that port, so it can't tell it's the one you chose. Nothing was written to the drive you chose.", false),
        )
        for ((actual, expected) in rows) assertEquals(expected, actual)
    }

    @Test
    fun everyMessageIsWholeSentences() {
        for (case in all) {
            val words = case.outcome().words
            assertTrue(words, words.endsWith("."))
            assertFalse(words, words.contains("..") || words.contains(";") || words.contains("—"))
            assertTrue(words, sentences(words).all { it.first().isUpperCase() })
        }
        assertEquals(EraseFailure.entries.size * 8, all.size)
    }
}

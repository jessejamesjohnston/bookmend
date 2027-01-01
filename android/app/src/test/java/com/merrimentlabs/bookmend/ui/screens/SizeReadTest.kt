package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.DriveSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A size read that runs past the card's limit is told as unread, and a second select while it is
 * still running waits for that read instead of opening the drive a second time (which the kernel
 * would refuse, and the card would blame another app). The check's end decides the sheet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SizeReadTest {

    @Test
    fun aReadPastTheLimitIsUnreadAndASecondSelectWaitsForIt() = runTest {
        val reader = SizeReader(backgroundScope, limitMillis = 30_000)
        val answer = CompletableDeferred<DriveSize>()
        var opens = 0
        val read: suspend () -> DriveSize = { opens++; answer.await() }

        assertEquals(DriveSize.Unknown, reader.size("/dev/a", read))
        assertEquals("one open so far", 1, opens)

        // Selected again while the first read still holds the drive: it is awaited, not opened again.
        answer.complete(DriveSize.Known(64_000_000_000))
        assertEquals(DriveSize.Known(64_000_000_000), reader.size("/dev/a", read))
        assertEquals(1, opens)
    }

    @Test
    fun aFinishedReadIsNotReusedAndAnotherDriveGetsItsOwn() = runTest {
        val reader = SizeReader(backgroundScope, limitMillis = 30_000)
        var opens = 0
        val read: suspend () -> DriveSize = { opens++; DriveSize.Known(8_000_000_000) }
        reader.size("/dev/a", read)
        advanceUntilIdle()
        reader.size("/dev/a", read)
        reader.size("/dev/b", read)
        assertEquals(3, opens)
    }

    @Test
    fun theSheetOpensOnlyAfterATapForASizeThatWasReadAndFits() {
        val state = DriveStepState()
        state.startCheck("/dev/a", tapped = false)
        state.finishCheck("/dev/a", DriveSize.Known(64_000_000_000), openSheet = false, requiredBytes = null)
        assertNull("no tap, no sheet", state.confirming)
        assertEquals(DriveCheck.Done(DriveSize.Known(64_000_000_000)), state.checks["/dev/a"])

        state.startCheck("/dev/a", tapped = true)
        state.finishCheck("/dev/a", DriveSize.Known(4_000_000_000), openSheet = true, requiredBytes = 8_000_000_000)
        assertNull("too small", state.confirming)
        state.finishCheck("/dev/a", DriveSize.Unknown, openSheet = true, requiredBytes = null)
        assertNull("unread", state.confirming)
        assertEquals(DriveCheck.Done(DriveSize.Unknown), state.checks["/dev/a"])

        state.finishCheck("/dev/a", DriveSize.Known(64_000_000_000), openSheet = true, requiredBytes = 8_000_000_000)
        assertEquals("/dev/a", state.confirming)
    }

    @Test
    fun onlyATapMakesTheReadASelectedOne() {
        // A selected read may reset a UAS drive's port; the reads the app starts on its own never are.
        val state = DriveStepState()
        val tapped = state.startCheck("/dev/a", tapped = true)
        assertEquals(SizeRead(selected = true, openSheet = true), tapped)
        assertEquals(DriveCheck.Checking, state.checks["/dev/a"])
        assertEquals(SizeRead(selected = false, openSheet = false), state.startCheck("/dev/b", tapped = false))
    }
}

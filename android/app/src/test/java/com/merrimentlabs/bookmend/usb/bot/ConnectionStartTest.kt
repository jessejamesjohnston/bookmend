package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.bot.BotDevice.Failure
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How a connection starts, and what one connection's failure can leave for the next: every
 * connection begins with READ CAPACITY, a status counts only when it fits, and bytes a failed
 * command left in the pipes are never taken for a later command's answer.
 */
class ConnectionStartTest {

    /** The ways a command can fail and leave bytes behind in the pipes. */
    private enum class Hiccup { STATUS_TIMED_OUT, STATUS_SILENT, DATA_CUT_SHORT, OUT_REPORTED_FAILED }

    /** Passes [drive] through, with one [hiccup] armed for the next command; reset recovery only when [canReset]. */
    private class Pipes(val drive: FakeMassStorage, private val canReset: Boolean) : BulkTransport {
        var hiccup: Hiccup? = null
        private var empties = 0
        private var inStatus = false

        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            inStatus = false
            val moved = drive.bulkOut(buffer, length, timeoutMs)
            if (hiccup == Hiccup.OUT_REPORTED_FAILED && length != 31) { hiccup = null; return -1 }
            if (length != 31 && hiccup == null) inStatus = true
            return moved
        }

        override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            when (hiccup) {
                Hiccup.STATUS_TIMED_OUT -> if (length <= 13) { hiccup = null; return -1 }
                Hiccup.STATUS_SILENT -> if (length <= 13) { if (++empties > 3) hiccup = null; return 0 }
                Hiccup.DATA_CUT_SHORT -> if (length > 13) { hiccup = null; return drive.bulkIn(buffer, 100, timeoutMs).let { -1 } }
                else -> Unit
            }
            return drive.bulkIn(buffer, length, timeoutMs)
        }

        override fun resetRecovery(): Boolean = canReset && drive.resetRecovery()
    }

    @Test
    fun aConnectionsFirstCommandIsReadCapacity() {
        val drive = FakeMassStorage(4096)
        for (first in listOf<(BotDevice) -> Any?>({ it.writeSectors(0L, ByteArray(512)) }, { it.readSectors(0L, 1) }, { it.synchronizeCache().outcome.takeIf { o -> o == BotDevice.FlushOutcome.FLUSHED } })) {
            val bot = BotDevice(drive) {}
            val sent = drive.commands.size
            val result = first(bot)
            assertTrue("refused: $result", result == false || result == null)
            assertEquals(Failure.CapacityNotReadFirst, bot.lastFailure)
            assertEquals("nothing sent", sent, drive.commands.size)
        }
        val bot = BotDevice(drive) {}
        assertTrue(bot.readCapacity() != null)
        assertTrue("after the capacity, anything", bot.writeSectors(0L, ByteArray(512)))
    }

    @Test
    fun whatAFailedConnectionLeavesIsNeverTakenForTheNextConnectionsAnswer() {
        val data = ByteArray(512) { (it * 7).toByte() }
        for (canReset in listOf(true, false)) for (hiccup in Hiccup.values()) {
            val case = "$hiccup, reset recovery ${if (canReset) "available" else "unavailable"}"
            val pipes = Pipes(FakeMassStorage(4096, fill = 0x55), canReset)
            // The first connection fails one command with the hiccup.
            val first = BotDevice(pipes) {}
            assertTrue(case, first.readCapacity() != null)
            pipes.hiccup = hiccup
            if (hiccup == Hiccup.DATA_CUT_SHORT) assertNull(case, first.readSectors(8L, 1)) else assertTrue(case, !first.writeSectors(8L, ByteArray(512)))
            pipes.hiccup = null

            // A new connection, as Try again or the next screen makes, on the same drive.
            val next = BotDevice(pipes) {}
            val capacity = next.readCapacity()
            assertTrue("$case: never a wrong size", capacity == null || capacity == BotDevice.Capacity(4096, 512))
            if (canReset) assertTrue("$case: with reset recovery the next connection reads the size", capacity != null)
            if (capacity == null) continue
            val written = next.writeSectors(20L, data)
            if (written) assertArrayEquals("$case: a write called done is on the drive", data, pipes.drive.read(20L, 512))
            if (canReset) assertTrue("$case: with reset recovery the next connection just works", written)
        }
    }

    @Test
    fun theSignatureIsLearnedOnlyFromAStatusThatPassesEveryCheck() {
        // The first status carries an odd signature and another command's tag: tolerated only
        // with the standard signature, so refused, and nothing is learned from it.
        val drive = FakeMassStorage(4096).apply { statusSignature = 0x73425355; statusTag = { it + 100 } }
        val bot = BotDevice(drive) {}
        assertNull(bot.readCapacity())
        assertEquals(Failure.MalformedStatus("tag"), bot.lastFailure)

        // The same drive with its own tags: its signature is learned from a status that fits.
        val fits = FakeMassStorage(4096).apply { statusSignature = 0x73425355 }
        val learned = BotDevice(fits) {}
        assertTrue(learned.readCapacity() != null)
        fits.statusSignature = 0x53425355
        assertNull("and a change refused", learned.readSectors(0L, 1))
        assertEquals(Failure.MalformedStatus("signature"), learned.lastFailure)
    }

    @Test
    fun theTwoOverflowEdgesAreRefused() {
        val drive = FakeMassStorage(4096)
        val bot = BotDevice(drive) {}
        assertTrue(bot.readCapacity() != null)
        val sent = drive.commands.size
        assertTrue(!bot.writeSectors(Long.MAX_VALUE - 1, ByteArray(2 * 512)))
        assertEquals(Failure.OutOfBounds, bot.lastFailure)
        assertNull(bot.readSectors(Long.MAX_VALUE, 1))
        assertEquals("nothing sent for either", sent, drive.commands.size)

        // A drive that claims Long.MAX_VALUE as its last block (the count would wrap negative).
        val huge = FakeMassStorage(1L shl 33)
        val claims = object : BulkTransport by huge {
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
                huge.bulkIn(buffer, length, timeoutMs).also { if (length == 32 && it == 32) java.nio.ByteBuffer.wrap(buffer).putLong(0, Long.MAX_VALUE) }
        }
        val asked = BotDevice(claims) {}
        assertNull(asked.readCapacity())
        assertEquals(Failure.MalformedCapacity, asked.lastFailure)
    }
}

package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A drive just taken from the system's storage driver: each preparation, then the size, until one
 * works; a drive that answered without a size is asked once more and no further steps run; a drive
 * that never answers is told apart.
 */
class FirstContactTest {

    /** A drive that takes no command block until [wakesAfter] preparations have run. */
    private class Stuck(val drive: FakeMassStorage, val wakesAfter: Int) : BulkTransport by drive {
        var prepared = 0
        var commandBlocks = 0
        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (length == 31) {
                commandBlocks++
                if (prepared < wakesAfter) return -1
            }
            return drive.bulkOut(buffer, length, timeoutMs)
        }
    }

    private val notes = mutableListOf<String>()
    private val pauses = mutableListOf<Long>()

    private fun contact(transport: Stuck, vararg works: Boolean): Pair<BotDevice, BotDevice.Capacity?> {
        val bot = BotDevice(transport, info = {}, log = {})
        val steps = works.mapIndexed { i, ok -> Preparation("step ${i + 1}") { if (ok) transport.prepared++; ok } }
        return bot to firstContact(bot, steps, { pauses += it }) { notes += it }
    }

    @Test
    fun aDriveThatAnswersAfterTheFirstStepIsAskedOnce() {
        val transport = Stuck(FakeMassStorage(4096), wakesAfter = 1)
        val (_, size) = contact(transport, true, true, true)
        assertEquals(4096L, size?.totalSectors)
        assertEquals(1, transport.commandBlocks)
        assertEquals(listOf("First contact: step 1: done", "First contact: size read after step 1"), notes)
    }

    @Test
    fun eachStepIsTriedInTurnUntilTheDriveAnswers() {
        val transport = Stuck(FakeMassStorage(4096), wakesAfter = 2)
        val (bot, size) = contact(transport, true, true, true)
        assertNotNull(size)
        assertTrue(bot.answeredAny)
        assertEquals("First contact: size read after step 2", notes.last())
        assertTrue(pauses.isEmpty())
    }

    @Test
    fun aStepThatFailedIsSkippedWithoutARead() {
        val transport = Stuck(FakeMassStorage(4096), wakesAfter = 2)
        val (_, size) = contact(transport, true, false, true)
        assertNotNull(size)
        assertEquals(2, transport.commandBlocks)
        assertTrue(notes.contains("First contact: step 2: failed"))
        assertEquals("First contact: size read after step 3", notes.last())
    }

    @Test
    fun aDriveThatNeverAnswersIsSaidSo() {
        val transport = Stuck(FakeMassStorage(4096), wakesAfter = 99)
        val (bot, size) = contact(transport, true, true, true)
        assertNull(size)
        assertFalse(bot.answeredAny)
        assertEquals(3, transport.commandBlocks)
        assertEquals("First contact: no size; the drive never answered", notes.last())
    }

    @Test
    fun aDriveThatAnsweredWithANonsenseSizeIsNotAskedAgain() {
        val transport = Stuck(FakeMassStorage(4096).apply { reportedBlockSize = 0 }, wakesAfter = 0)
        val (bot, size) = contact(transport, true, true)
        assertNull(size)
        assertTrue(bot.answeredAny)
        assertEquals(1, transport.commandBlocks)
        assertTrue(pauses.isEmpty())
        assertEquals("First contact: no size; the drive answered but gave none", notes.last())
    }

    /**
     * A drive that answers its first [times] commands with data and a failed status (as some do
     * once after a reset), then works.
     */
    private class RefusesOnce(val drive: FakeMassStorage, var times: Int = 1) : BulkTransport by drive {
        private var tag = -1
        private var ins = 0
        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (times > 0 && length == 31) { tag = java.nio.ByteBuffer.wrap(buffer, 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int; ins = 0; return length }
            return drive.bulkOut(buffer, length, timeoutMs)
        }
        override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (times <= 0) return drive.bulkIn(buffer, length, timeoutMs)
            return if (ins++ == 0) length else {
                times--
                java.nio.ByteBuffer.wrap(buffer).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0x53425355).putInt(tag).putInt(0).put(1)
                13
            }
        }
    }

    @Test
    fun aDriveThatAnswersButNeverGivesASizeRunsNoFurtherStep() {
        val transport = RefusesOnce(FakeMassStorage(4096), times = 99)
        val bot = BotDevice(transport, info = {}, log = {})
        var stepsRun = 0
        val steps = List(3) { i -> Preparation("step ${i + 1}") { stepsRun++; true } }
        assertNull(firstContact(bot, steps, { pauses += it }) { notes += it })
        assertEquals("asked once more, then no more steps", 1, stepsRun)
        assertEquals(listOf(1_000L), pauses)
        assertEquals("First contact: no size; the drive answered but gave none", notes.last())
    }

    @Test
    fun aDriveThatRefusedTheFirstReadIsAskedAgainAfterAPauseAndNoMoreStepsRun() {
        val transport = RefusesOnce(FakeMassStorage(4096))
        val bot = BotDevice(transport, info = {}, log = {})
        var stepsRun = 0
        val steps = List(3) { i -> Preparation("step ${i + 1}") { stepsRun++; true } }
        val size = firstContact(bot, steps, { pauses += it }) { notes += it }
        assertEquals(4096L, size?.totalSectors)
        assertEquals(1, stepsRun)
        assertEquals(listOf(1_000L), pauses)
        assertEquals("First contact: size read when asked again", notes.last())
    }

    @Test
    fun theReadAfterAStepThatAllowsLongerWaitsLonger() {
        // A drive just reset may take longer than usual to answer its first command: that read's
        // wait is longer (bounded), and later reads are back to the usual wait.
        val waits = mutableListOf<Int>()
        val drive = FakeMassStorage(4096)
        val watched = object : BulkTransport by drive {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int { if (length == 31) waits += timeoutMs; return drive.bulkOut(buffer, length, timeoutMs) }
        }
        val bot = BotDevice(watched, info = {}, log = {})
        val steps = listOf(Preparation("port reset, then try", readTimeoutMs = 10_000) { true })
        assertNotNull(firstContact(bot, steps, { pauses += it }) { notes += it })
        assertNotNull(bot.readSectors(0L, 1))
        assertEquals(listOf(10_000, 5_000), waits)
    }
}

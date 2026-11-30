package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.bot.BotDevice.Failure
import com.merrimentlabs.bookmend.usb.bot.BotDevice.Phase
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Generated drive answers that break the Bulk-Only Transport rules, each refused with the right
 * reason and never mistaken for success. The well-formed answers come from [FakeMassStorage];
 * [Tamper] changes them on the way in.
 */
class MalformedDriveTest {

    /**
     * Passes a [FakeMassStorage] through, changing what comes back. After each command it knows
     * how many data bytes the command asked for, so it can tell the data from the status.
     */
    private class Tamper(private val drive: FakeMassStorage) : BulkTransport {
        /** Rewrites status byte [index] (0..12). */
        var status: (index: Int, byte: Byte) -> Byte = { _, b -> b }
        /** Ends the status after this many bytes with a failed transfer. */
        var statusCutAt: Int? = null
        /** Answers every status read with zero bytes. */
        var statusSilent = false
        /** Ends the data after this many bytes with a failed transfer. */
        var dataCutAt: Int? = null
        /** Reports every data-out transfer one byte short (the drive still gets them all). */
        var dataOutShort = false
        /** Answers the first data-in read with zero bytes; the drive answers normally after it. */
        var dataInEmptyOnce = false
        /** Rewrites the 8-byte capacity answer. */
        var capacity: ((ByteArray) -> Unit)? = null
        /** Changes nothing until armed: a test warms the drive up with one clean command first. */
        var armed = true
        var calls = 0
        var statusReads = 0
        private var dataLength = 0
        private var seen = 0

        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            calls++
            if (length == 31) {
                val wrapper = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
                dataLength = if (buffer[12].toInt() and 0x80 != 0) wrapper.getInt(8) else 0
                seen = 0
            }
            val moved = drive.bulkOut(buffer, length, timeoutMs)
            return if (armed && dataOutShort && length != 31 && moved == length) moved - 1 else moved
        }

        override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            calls++
            if (!armed) return drive.bulkIn(buffer, length, timeoutMs).also { if (it > 0) seen += it }
            val inStatus = seen >= dataLength
            if (inStatus) statusReads++
            if (inStatus && statusSilent) return 0
            if (!inStatus && dataInEmptyOnce) { dataInEmptyOnce = false; return 0 }
            // A cut lands on its exact byte: the transfer before it is shortened to end there.
            val room = when {
                inStatus && statusCutAt != null -> statusCutAt!! - (seen - dataLength)
                !inStatus && dataCutAt != null -> dataCutAt!! - seen
                else -> length
            }
            if (room <= 0) return -1
            val moved = drive.bulkIn(buffer, minOf(length, room), timeoutMs)
            if (moved > 0) {
                if (!inStatus && dataLength == 8) capacity?.invoke(buffer)
                for (i in 0 until moved) {
                    val at = seen + i - dataLength
                    if (at >= 0) buffer[i] = status(at, buffer[i])
                }
                seen += moved
            }
            return moved
        }
    }

    private enum class Command { CAPACITY, WRITE, READ }

    /** Notes the transport logged, across the test. */
    private val notes = mutableListOf<String>()

    /**
     * Runs [command] against a tampered drive, after one clean command, so the drive's status
     * signature has been learned and [tamper] applies to a later status, as in a real session.
     */
    private fun run(command: Command, tamper: Tamper.() -> Unit): Pair<Boolean, Failure?> {
        val transport = Tamper(FakeMassStorage(4096).apply { maxInChunk = 7 }).apply(tamper)
        val bot = BotDevice(transport) { notes += it }
        transport.armed = false
        assertTrue("the warm-up passes", bot.readCapacity() != null)
        transport.armed = true
        val ok = when (command) {
            Command.CAPACITY -> bot.readCapacity() != null
            Command.WRITE -> bot.writeSectors(3, ByteArray(512) { it.toByte() })
            Command.READ -> bot.readSectors(3, 1) != null
        }
        return ok to bot.lastFailure
    }

    @Test
    fun everyCorruptedStatusByteIsJudgedByWhatItBreaks() {
        var cases = 0
        for (command in Command.values())
            for (index in 0 until 13)
                for (flip in listOf(0x01, 0x80, 0xff)) {
                    val (ok, failure) = run(command) { status = { i, b -> if (i == index) (b.toInt() xor flip).toByte() else b } }
                    val case = "$command byte $index ^ $flip"
                    when (index) {
                        // The signature was learned from the first status: a change is refused.
                        in 0..3 -> assertEquals(case, Failure.MalformedStatus("signature"), failure)
                        // Another tag on the one status owed, otherwise well formed: accepted.
                        in 4..7 -> assertTrue(case, ok)
                        // The residue is clamped to the data phase: the status decides.
                        in 8..11 -> assertTrue(case, ok)
                        else -> when (flip) {
                            0x01 -> assertEquals(case, Failure.CommandFailed(1), failure)
                            else -> assertEquals(case, Failure.MalformedStatus("status ${flip and 0xff}"), failure)
                        }
                    }
                    if (index !in 4..7 && !ok) assertTrue("$case failed for a reason", failure != null)
                    if (index in 0..3 || index == 12) assertTrue("$case is never a success", !ok)
                    cases++
                }
        assertEquals(117, cases)
    }

    @Test
    fun onlyStatusZeroPasses() {
        for (command in Command.values())
            for (code in 0..255) {
                val (ok, failure) = run(command) { status = { i, b -> if (i == 12) code.toByte() else b } }
                val expected = when (code) {
                    0 -> null
                    1, 2 -> Failure.CommandFailed(code)
                    else -> Failure.MalformedStatus("status $code")
                }
                assertEquals("$command status $code", code == 0, ok)
                assertEquals("$command status $code", expected, failure)
            }
    }

    @Test
    fun aStatusCutShortAtAnyByteIsATransferFailure() {
        for (command in Command.values())
            for (cut in 0 until 13) {
                val (ok, failure) = run(command) { statusCutAt = cut }
                assertTrue("$command cut at $cut", !ok)
                assertEquals("$command cut at $cut", Failure.Transfer(Phase.STATUS), failure)
            }
    }

    @Test
    fun aDriveThatAnswersTheStatusWithNothingIsGivenUpOnNotWaitedForForever() {
        for (command in Command.values()) {
            lateinit var transport: Tamper
            val (ok, failure) = run(command) { statusSilent = true; transport = this }
            assertTrue(!ok)
            assertEquals(Failure.Transfer(Phase.STATUS), failure)
            assertTrue("a bounded number of empty reads: ${transport.statusReads}", transport.statusReads <= 4)
        }
    }

    @Test
    fun dataCutShortAtAnyPointIsATransferFailure() {
        for (cut in 0 until 512 step 37) {
            val (ok, failure) = run(Command.READ) { dataCutAt = cut }
            assertTrue("read cut at $cut", !ok)
            assertEquals(Failure.Transfer(Phase.DATA), failure)
        }
        for (cut in 0 until 8) {
            val (ok, failure) = run(Command.CAPACITY) { dataCutAt = cut }
            assertTrue("capacity cut at $cut", !ok)
            assertEquals(Failure.Transfer(Phase.DATA), failure)
        }
    }

    @Test
    fun capacityAnswersAreReadAsUnsignedAndAZeroBlockSizeIsRefused() {
        val random = java.util.Random(7)
        repeat(200) {
            val lastBlock = random.nextInt()
            val blockSize = if (it % 10 == 0) 0 else 1 + random.nextInt(65_536)
            val transport = Tamper(FakeMassStorage(4096)).apply {
                capacity = { answer -> ByteBuffer.wrap(answer).order(ByteOrder.BIG_ENDIAN).putInt(lastBlock).putInt(blockSize) }
            }
            val bot = BotDevice(transport)
            val answer = bot.readCapacity()
            if (blockSize == 0) {
                assertEquals(null, answer)
                assertEquals(Failure.MalformedCapacity, bot.lastFailure)
            } else {
                assertEquals((lastBlock.toLong() and 0xffff_ffffL) + 1, answer?.totalSectors)
                assertEquals(blockSize, answer?.sectorSize)
            }
        }
    }

    @Test
    fun requestsOutOfBoundsAreRefusedBeforeAnythingIsSent() {
        for (bytes in listOf(0, 1, 511, 513, 1000, 0x10000 * 512)) {
            val transport = Tamper(FakeMassStorage(4096))
            val bot = BotDevice(transport)
            assertTrue("write of $bytes bytes", !bot.writeSectors(0, ByteArray(bytes)))
            assertEquals(Failure.OutOfBounds, bot.lastFailure)
            assertEquals("nothing sent for $bytes bytes", 0, transport.calls)
        }
        for (count in listOf(0, -1, 0x10000)) {
            val transport = Tamper(FakeMassStorage(4096))
            val bot = BotDevice(transport)
            assertEquals(null, bot.readSectors(0, count))
            assertEquals(Failure.OutOfBounds, bot.lastFailure)
            assertEquals("nothing sent for $count sectors", 0, transport.calls)
        }
    }

    @Test
    fun aSuccessClearsTheLastFailure() {
        val bot = BotDevice(Tamper(FakeMassStorage(4096)))
        assertTrue(bot.readCapacity() != null)
        bot.readSectors(0, 0)
        assertEquals(Failure.OutOfBounds, bot.lastFailure)
        assertTrue(bot.readSectors(0, 1) != null)
        assertEquals(null, bot.lastFailure)
    }

    @Test
    fun aDataTransferThatFallsShortFailsTheCommand() {
        val (written, writeFailure) = run(Command.WRITE) { dataOutShort = true }
        assertTrue("a write whose data fell short is never a success", !written)
        assertEquals(Failure.Transfer(Phase.DATA), writeFailure)
        for (command in listOf(Command.READ, Command.CAPACITY)) {
            val (ok, failure) = run(command) { dataInEmptyOnce = true }
            assertTrue("$command answered with nothing is never a success", !ok)
            assertEquals(Failure.Transfer(Phase.DATA), failure)
        }
    }

    @Test
    fun theSignatureIsLearnedFromTheFirstStatusAndAChangeIsRefused() {
        var signature = 0x73425355 // a drive's own "USBs"
        val drive = FakeMassStorage(4096)
        val bot = BotDevice(drive) {}
        drive.statusSignature = signature
        assertTrue("its own signature, learned", bot.readCapacity() != null)
        assertTrue("and kept", bot.readSectors(0, 1) != null)
        signature = 0x53425355
        drive.statusSignature = signature
        assertEquals(null, bot.readSectors(0, 1))
        assertEquals(Failure.MalformedStatus("signature"), bot.lastFailure)
    }

    @Test
    fun aStatusLeftOverFromAFailedCommandIsNeverTakenForTheNextOnes() {
        // The read fails mid-data, leaving its status in the pipe; the drive echoes a wrong tag.
        val transport = Tamper(FakeMassStorage(4096)).apply { statusTag(this) }
        val bot = BotDevice(transport) {}
        assertTrue(bot.readCapacity() != null)
        transport.dataCutAt = 100
        assertEquals(null, bot.readSectors(0, 1))
        transport.dataCutAt = null
        // Two statuses are now owed, so a mismatched tag can't be matched to its command.
        assertEquals(null, bot.readCapacity())
        assertEquals(Failure.MalformedStatus("tag"), bot.lastFailure)
    }

    private fun statusTag(transport: Tamper) {
        transport.status = { i, b -> if (i in 4..7) (b.toInt() xor 0x5a).toByte() else b }
    }

    @Test
    fun aToleratedTagIsNotedOnceWithoutNamingTheDrive() {
        val transport = Tamper(FakeMassStorage(4096)).apply { statusTag(this) }
        val seen = mutableListOf<String>()
        val bot = BotDevice(transport) { seen += it }
        assertTrue(bot.readCapacity() != null)
        repeat(5) { assertTrue(bot.readSectors(it.toLong(), 1) != null) }
        assertEquals(1, seen.size)
        assertTrue(seen.single(), !seen.single().contains("0x") && !Regex("[0-9a-f]{4}:[0-9a-f]{4}").containsMatchIn(seen.single()))
    }

    @Test
    fun aMalformedStatusWithAnotherTagIsStillRefused() {
        val (ok, failure) = run(Command.READ) { status = { i, b -> when (i) { in 4..7 -> (b.toInt() xor 1).toByte(); 12 -> 7; else -> b } } }
        assertTrue(!ok)
        assertEquals(Failure.MalformedStatus("tag"), failure)
    }

    @Test
    fun aCommandBlockTheDriveTookShortFailsTheCommand() {
        val drive = FakeMassStorage(4096)
        val short = object : BulkTransport by drive {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
                if (length == 31) 30 else drive.bulkOut(buffer, length, timeoutMs)
        }
        val bot = BotDevice(short) {}
        assertEquals(null, bot.readCapacity())
        assertEquals(Failure.Transfer(Phase.COMMAND), bot.lastFailure)
    }

    @Test
    fun noTransferIsLongerThanSixteenKilobytes() {
        val drive = FakeMassStorage(4096)
        val lengths = mutableListOf<Int>()
        val watched = object : BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkOut(buffer, length, timeoutMs).also { lengths += length }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs).also { lengths += length }
        }
        val bot = BotDevice(watched) {}
        assertTrue(bot.readCapacity() != null)
        assertTrue(bot.writeSectors(0L, ByteArray(128 * 512)))
        assertTrue(bot.readSectors(0L, 128) != null)
        assertTrue("longest ${lengths.max()}", lengths.all { it <= 16 * 1024 })
        assertTrue("the 64 KB went in more than one transfer each way", lengths.count { it == 16 * 1024 } >= 8)
    }
}

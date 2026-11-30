package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The transport against the strict one it loosened, over generated faulty drives. The baseline
 * is modeled here from what the strict transport did: every status had to carry "USBS" and its
 * own command's tag; more than three empty status reads failed; a block size of zero was refused;
 * the residue was ignored (this one clamps it, which ends the same); READ CAPACITY(10) was the only size question.
 *
 * Every scenario must end the same way under both, except for the differences listed in
 * [Difference], each in the direction it names. A new difference fails here until it is listed.
 */
class TransportDifferentialTest {

    /** The deliberate differences: what the strict transport did, and what this one does instead. */
    private enum class Difference(val old: Outcome, val new: Outcome) {
        /** A status with another command's tag, once the pipe is proven in step (a loosening). */
        TOLERATED_TAG(Outcome.FAILED, Outcome.PASSED),
        /** A drive whose status signature isn't "USBS" but stays the same (a loosening). */
        LEARNED_SIGNATURE(Outcome.FAILED, Outcome.PASSED),
        /** A drive of 2 TiB or more: READ CAPACITY(10) answers its maximum. */
        CAPACITY_OVER_TWO_TIB(Outcome.WRONG_SIZE, Outcome.PASSED),
    }

    private enum class Outcome { PASSED, FAILED, WRONG_SIZE }

    private enum class Command { CAPACITY, WRITE, READ }

    /** The strict transport's behavior, for one command. */
    private class Legacy(private val transport: BulkTransport) {
        private var tag = 0

        fun run(command: Command): Outcome = when (command) {
            Command.CAPACITY -> {
                if (!send(0x25, 8, inward = true, lba = 0, count = 0)) Outcome.FAILED
                else {
                    val answer = receive(8) ?: return Outcome.FAILED
                    val fields = ByteBuffer.wrap(answer)
                    val last = fields.int.toLong() and 0xffff_ffffL
                    when {
                        status() != true -> Outcome.FAILED
                        fields.int <= 0 -> Outcome.FAILED
                        last == 0xffff_ffffL -> Outcome.WRONG_SIZE
                        else -> Outcome.PASSED
                    }
                }
            }
            Command.WRITE -> {
                val data = ByteArray(512) { it.toByte() }
                if (!send(0x2A, data.size, inward = false, lba = 3, count = 1)) Outcome.FAILED
                else if (transport.bulkOut(data, data.size, 5000) != data.size) Outcome.FAILED
                else verdict(status())
            }
            Command.READ -> {
                if (!send(0x28, 512, inward = true, lba = 3, count = 1)) Outcome.FAILED
                else if (receive(512) == null) Outcome.FAILED
                else verdict(status())
            }
        }

        private fun verdict(passed: Boolean?) = if (passed == true) Outcome.PASSED else Outcome.FAILED

        private fun send(opcode: Int, length: Int, inward: Boolean, lba: Int, count: Int): Boolean {
            val command = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
                .put(opcode.toByte()).put(0).putInt(lba).put(0).putShort(count.toShort()).put(0)
                .array()
            val wrapper = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x43425355).putInt(++tag).putInt(length).put(if (inward) 0x80.toByte() else 0).put(0).put(10)
                .put(command)
                .array()
            return transport.bulkOut(wrapper, 31, 5000) == 31
        }

        private fun receive(length: Int): ByteArray? {
            val out = ByteArray(length)
            var have = 0
            while (have < length) {
                val chunk = ByteArray(length - have)
                val moved = transport.bulkIn(chunk, chunk.size, 5000)
                if (moved <= 0) return null
                chunk.copyInto(out, have, 0, moved)
                have += moved
            }
            return out
        }

        /** True when the status is "USBS", carries this command's tag and says passed. */
        private fun status(): Boolean {
            val status = ByteArray(13)
            val scratch = ByteArray(13)
            var have = 0
            var empty = 0
            while (have < 13) {
                val moved = transport.bulkIn(scratch, 13 - have, 5000)
                if (moved < 0) return false
                if (moved == 0 && ++empty > 3) return false
                scratch.copyInto(status, have, 0, moved)
                have += moved
            }
            val fields = ByteBuffer.wrap(status).order(ByteOrder.LITTLE_ENDIAN)
            return fields.int == 0x53425355 && fields.int == tag && status[12] == 0.toByte()
        }
    }

    /** A drive with one fault, applied after a clean first command. */
    private data class Fault(val name: String, val expected: Difference? = null, val drive: () -> FakeMassStorage = { FakeMassStorage(4096) }, val tamper: Tamper.() -> Unit = {})

    /** Passes [drive] through, changing the status, the data or the capacity answer once armed. */
    private class Tamper(val drive: FakeMassStorage) : BulkTransport {
        var armed = false
        var status: (Int, Byte) -> Byte = { _, b -> b }
        var statusCutAt: Int? = null
        var silent = false
        var dataCutAt: Int? = null
        var capacity: ((ByteArray) -> Unit)? = null
        private var dataLength = 0
        private var seen = 0

        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (length == 31) {
                dataLength = if (buffer[12].toInt() and 0x80 != 0) ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).getInt(8) else 0
                seen = 0
            }
            return drive.bulkOut(buffer, length, timeoutMs)
        }

        override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (!armed) return drive.bulkIn(buffer, length, timeoutMs).also { if (it > 0) seen += it }
            val inStatus = seen >= dataLength
            if (inStatus && silent) return 0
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

    private fun faults(): List<Fault> = buildList {
        add(Fault("none"))
        for (index in 0 until 13) for (flip in listOf(0x01, 0x40, 0xff)) {
            val expected = when (index) {
                in 4..7 -> Difference.TOLERATED_TAG
                else -> null
            }
            add(Fault("status byte $index ^ $flip", expected, tamper = { status = { i, b -> if (i == index) (b.toInt() xor flip).toByte() else b } }))
        }
        for (code in 1..255) add(Fault("status code $code", tamper = { status = { i, b -> if (i == 12) code.toByte() else b } }))
        for (cut in 0 until 13) add(Fault("status cut at $cut", tamper = { statusCutAt = cut }))
        for (cut in listOf(0, 1, 7, 100, 511)) add(Fault("data cut at $cut", tamper = { dataCutAt = cut }))
        add(Fault("silent status", tamper = { silent = true }))
        add(Fault("tag always another", Difference.TOLERATED_TAG, tamper = { status = { i, b -> if (i in 4..7) 0 else b } }))
        add(Fault("own signature from the start", Difference.LEARNED_SIGNATURE, drive = { FakeMassStorage(4096).apply { statusSignature = 0x73425355 } }))
        add(Fault("block size zero", tamper = { capacity = { ByteBuffer.wrap(it).putInt(4, 0) } }))
        add(Fault("over 2 TiB", Difference.CAPACITY_OVER_TWO_TIB, drive = { FakeMassStorage(1L shl 33) }))
    }

    /** Runs [command] after a clean capacity read on a fresh drive with [fault], under one transport. */
    private fun outcome(fault: Fault, command: Command, legacy: Boolean): Outcome {
        val tamper = Tamper(fault.drive()).apply(fault.tamper)
        val warmUp: () -> Unit
        val run: () -> Outcome
        if (legacy) {
            val old = Legacy(tamper)
            warmUp = { old.run(Command.CAPACITY) }
            run = { old.run(command) }
        } else {
            val bot = BotDevice(tamper) {}
            warmUp = { bot.readCapacity() }
            run = {
                when (command) {
                    // The size itself is compared: a transport that never asks READ CAPACITY(16) fails here.
                    Command.CAPACITY -> when (val capacity = bot.readCapacity()) {
                        null -> Outcome.FAILED
                        else -> if (capacity.totalSectors == tamper.drive.totalSectors) Outcome.PASSED else Outcome.WRONG_SIZE
                    }
                    Command.WRITE -> if (bot.writeSectors(3L, ByteArray(512) { it.toByte() })) Outcome.PASSED else Outcome.FAILED
                    Command.READ -> if (bot.readSectors(3L, 1) != null) Outcome.PASSED else Outcome.FAILED
                }
            }
        }
        warmUp()
        tamper.armed = true
        return run()
    }

    @Test
    fun everyGeneratedFaultEndsTheSameWayOrAsAListedDifference() {
        var scenarios = 0
        val seenDifferences = mutableSetOf<Difference>()
        for (fault in faults()) for (command in Command.values()) {
            val old = outcome(fault, command, legacy = true)
            val new = outcome(fault, command, legacy = false)
            scenarios++
            if (old == new) continue
            val difference = fault.expected
            assertTrue("${fault.name}, $command: old $old, new $new, and no difference is listed", difference != null)
            assertEquals("${fault.name}, $command: the listed direction", difference!!.old to difference.new, old to new)
            seenDifferences += difference
        }
        assertTrue("generated $scenarios", scenarios > 900)
        // Each listed difference happens somewhere: none is listed for nothing.
        assertEquals(Difference.values().toSet(), seenDifferences)
    }

    @Test
    fun aStatusLeftOverFromAFailedCommandIsRefusedByBoth() {
        // A read's status read fails once, leaving its status (passed) in the pipe. The write that
        // follows reads that status: both transports refuse it, the strict one for its tag, this
        // one because two statuses are owed.
        for (legacy in listOf(true, false)) {
            val tamper = Tamper(FakeMassStorage(4096))
            val outcome = if (legacy) {
                val old = Legacy(tamper)
                old.run(Command.CAPACITY)
                tamper.armed = true; tamper.statusCutAt = 0
                assertEquals(Outcome.FAILED, old.run(Command.READ))
                tamper.statusCutAt = null
                old.run(Command.WRITE)
            } else {
                val bot = BotDevice(tamper) {}
                bot.readCapacity()
                tamper.armed = true; tamper.statusCutAt = 0
                assertEquals(null, bot.readSectors(3L, 1))
                tamper.statusCutAt = null
                if (bot.writeSectors(3L, ByteArray(512))) Outcome.PASSED else Outcome.FAILED
            }
            assertEquals("legacy=$legacy", Outcome.FAILED, outcome)
        }
    }
}

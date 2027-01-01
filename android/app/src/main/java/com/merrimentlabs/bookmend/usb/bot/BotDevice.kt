package com.merrimentlabs.bookmend.usb.bot

import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A USB drive spoken to with SCSI over the mass-storage class's Bulk-Only Transport. Three
 * commands are enough to write and check a recovery image: READ CAPACITY(10), WRITE(10) and
 * READ(10).
 *
 * Every command runs the transport's three phases in order:
 * 1. **Command:** a 31-byte Command Block Wrapper out, carrying the SCSI command, the number
 *    of bytes to move, their direction and a tag.
 * 2. **Data:** the bytes themselves, out for a write and in for a read, in transfers of at most
 *    [CHUNK] bytes (larger single transfers fail on some Android devices).
 * 3. **Status:** a 13-byte Command Status Wrapper in; status 0 means the command passed.
 *
 * **How strict the status check is.** As tolerant as a mainstream operating system, wherever
 * tolerance can't cause a wrong write:
 * - The signature is learned from the drive's first status and required unchanged afterwards,
 *   as Linux does: some drives send their own instead of "USBS". A drive that changes it is out
 *   of step, and refused.
 * - A status with another command's tag is accepted only when it is otherwise well formed and
 *   exactly one command is waiting for its status. Some flash drives echo a wrong tag (Linux
 *   keeps a quirk list for them). This transport never sends a command before the last one's
 *   status is read, so such a status can only belong to that command. The tag still guards the
 *   case it is for: a command that failed before its status was read leaves that status in the
 *   pipe, and a later command's status read could pick it up; then two are waiting, and a
 *   mismatched tag is refused.
 *
 * The public calls answer false or null on any failure, and [lastFailure] says which phase
 * failed and why. Nothing here retries: the caller decides what a failure means.
 *
 * Blocks are addressed as Long. A command that stays below block 2^32 uses the 10-byte READ(10)
 * or WRITE(10), as every drive supports; one that reaches past it (drives over 2 TiB) uses the
 * 16-byte READ(16) or WRITE(16). READ CAPACITY(10) caps at 2 TiB, so a drive that answers its
 * maximum is asked again with READ CAPACITY(16).
 *
 * @param info Where each failed transfer is described (its phase, direction, the bytes asked for
 *   and moved, the result and how long it took) and the connection's first answered command is
 *   noted. Never drive contents or identity.
 * @param log Where the one note about a tolerated tag, each reset recovery and each flush go; it names no drive.
 */
class BotDevice(
    private val transport: BulkTransport,
    private val info: (String) -> Unit = {},
    private val log: (String) -> Unit = { Log.w(TAG, it) },
) {

    /** The drive's size: [totalSectors] blocks of [sectorSize] bytes. */
    data class Capacity(val totalSectors: Long, val sectorSize: Int) {
        /**
         * Whether a recovery image can start from this drive: its partition table is laid out for
         * 512-byte sectors, so on any other drive it would land scrambled. The one place this rule
         * is written; the drive step, the write and the erase all ask it.
         */
        val fitsRecoveryImages: Boolean get() = sectorSize == RECOVERY_IMAGE_SECTOR

        /**
         * The size in bytes, or null when it isn't one a real drive could have (over 256 TiB, or so
         * large the product overflows): a drive that lies about its size has none. A small size
         * is real, and is shown as too small.
         */
        val bytes: Long? get() = try {
            Math.multiplyExact(totalSectors, sectorSize.toLong()).takeIf { it in 1..MAX_BYTES }
        } catch (e: ArithmeticException) {
            null
        }

        companion object {
            /** The sector size recovery images are laid out for. */
            const val RECOVERY_IMAGE_SECTOR = 512
            private const val MAX_BYTES = 256L shl 40
        }
    }

    /** How a cache flush ended. */
    enum class FlushOutcome(val words: String) {
        /** The drive says what was written is on its media. */
        FLUSHED("flushed"),
        /** The drive answered that the command doesn't apply: no cache, or none to flush. */
        UNSUPPORTED("unsupported"),
        /**
         * Asked twice, and neither time confirmed: a stall, no answer within the wait, UNIT
         * ATTENTION (the command wasn't run), a failure with no readable reason, or a command that never reached the drive. What
         * was written may still be in the drive's cache.
         */
        UNCONFIRMED("not confirmed"),
        /** A medium or hardware error: the drive couldn't put the write on its media. */
        FAILED("medium or hardware error"),
    }

    /** One attempt's answer: [ASK_AGAIN] after a reset that worked, or after UNIT ATTENTION or an unread reason. */
    private enum class Attempt { FLUSHED, UNSUPPORTED, FAILED, ASK_AGAIN, NO_CONFIRMATION }

    /** A cache flush's outcome, and how long it took. */
    data class Flush(val outcome: FlushOutcome, val millis: Long)

    /** The phase of a command in which a transfer failed. */
    enum class Phase { COMMAND, DATA, STATUS }

    /** Why the last command failed. */
    sealed interface Failure {
        /** The request was out of bounds (not whole sectors, none, or too many); nothing was sent. */
        data object OutOfBounds : Failure

        /** A transfer failed, or moved fewer bytes than the phase needed. */
        data class Transfer(val phase: Phase) : Failure

        /** The status wrapper was malformed: wrong signature, another command's tag, or an unknown status. */
        data class MalformedStatus(val what: String) : Failure

        /** The drive reported that the command failed (status 1) or a phase error (status 2). */
        data class CommandFailed(val status: Int) : Failure

        /** The drive's capacity answer named a block size of zero, or a size no drive has. */
        data object MalformedCapacity : Failure

        /**
         * A command other than READ CAPACITY was asked for before this connection had read the
         * capacity. Every connection starts with it, which the status check relies on.
         */
        data object CapacityNotReadFirst : Failure
    }

    /** Why the most recent call failed, or null when it succeeded. */
    var lastFailure: Failure? = null
        private set

    private var tag = 0

    /** The status signature the drive's first status used; every later status must match it. */
    private var learnedSignature: Int? = null

    /** Commands sent whose status hasn't been read: more than one means the pipe is out of step. */
    private var statusesOwed = 0

    /** This connection's first command, READ CAPACITY, has been sent. */
    private var opened = false

    /**
     * A data-in phase has completed on this connection, every byte it asked for received: proof
     * the pipe was in step, which a tolerated tag needs. READ CAPACITY comes first and has one, so
     * a drive that always echoes the wrong tag still works.
     */
    private var inStep = false

    private var toleratedTagNoted = false

    /** The wait for each transfer of a command; [waitingUpTo] lengthens it for one call. */
    private var timeoutMs = TIMEOUT_MS

    /**
     * Runs [block] with each transfer allowed up to [millis] (at least the usual wait, at most
     * [MAX_TIMEOUT_MS]), then the usual wait again: for a drive's first command after a port reset.
     */
    internal fun <T> waitingUpTo(millis: Int, block: () -> T): T {
        timeoutMs = millis.coerceIn(TIMEOUT_MS, MAX_TIMEOUT_MS)
        try {
            return block()
        } finally {
            timeoutMs = TIMEOUT_MS
        }
    }

    /** True once a command on this connection has completed with a well-formed status, whatever it said. */
    var answeredAny = false
        private set

    /** The opcode of the command being run, for the transfer log. */
    private var command: Byte = 0

    // The most recent transfer, kept as plain numbers and described only when one fails: a write
    // makes millions of transfers, and a string for each would be built for nothing.
    private var lastPhase = Phase.COMMAND
    private var lastInward = false
    private var lastLength = 0
    private var lastMoved = 0
    private var lastMillis = 0L
    private var lastTimeoutMs = 0

    /**
     * Runs one bulk transfer and remembers it for the log: the phase, direction, bytes asked for
     * and moved (negative is Android's failure result), and the time taken against the timeout.
     * The time tells a transfer the drive never answered (it ran to the timeout) from one Android
     * refused at once.
     */
    private inline fun transfer(phase: Phase, inward: Boolean, length: Int, timeoutMs: Int, call: () -> Int): Int {
        val started = System.nanoTime()
        val moved = call()
        lastPhase = phase
        lastInward = inward
        lastLength = length
        lastMoved = moved
        lastMillis = (System.nanoTime() - started) / 1_000_000
        lastTimeoutMs = timeoutMs
        return moved
    }

    private fun describeLastTransfer(): String =
        "command 0x%02x, %s stage, %s, asked %d bytes, moved %d, after %d ms of %d".format(
            command.toInt() and 0xff, lastPhase.name.lowercase(), if (lastInward) "in" else "out", lastLength, lastMoved, lastMillis, lastTimeoutMs,
        )

    /** Writes whole sectors starting at [lba]. False when the request is out of bounds or the drive didn't take it. */
    fun writeSectors(lba: Long, data: ByteArray): Boolean = attempt(false) {
        val sectors = sectorCount(data.size)
        if (lba < 0) fail(Failure.OutOfBounds)
        val tag = sendCommand(rw(WRITE_10, WRITE_16, lba, sectors), data.size, Direction.OUT)
        var offset = 0
        while (offset < data.size) {
            val length = minOf(CHUNK, data.size - offset)
            val chunk = data.copyOfRange(offset, offset + length)
            if (transfer(Phase.DATA, false, length, timeoutMs) { transport.bulkOut(chunk, length, timeoutMs) } != length) fail(Failure.Transfer(Phase.DATA))
            offset += length
        }
        // A drive may hold a write in its cache until the status: give it longer.
        readStatus(tag, WRITE_STATUS_TIMEOUT_MS, data.size)
        true
    }

    /** The 32-bit form: [lba]'s bits are read as unsigned, as the 10-byte commands carry them. */
    fun writeSectors(lba: Int, data: ByteArray): Boolean = writeSectors(lba.toLong() and 0xffff_ffffL, data)

    /** Reads [numSectors] whole sectors from [lba], or null on any failure. */
    fun readSectors(lba: Long, numSectors: Int): ByteArray? = attempt(null) {
        if (numSectors !in 1..MAX_SECTORS || lba < 0) fail(Failure.OutOfBounds)
        val data = ByteArray(numSectors * SECTOR)
        val tag = sendCommand(rw(READ_10, READ_16, lba, numSectors), data.size, Direction.IN)
        receive(data)
        readStatus(tag, timeoutMs, data.size)
        data
    }

    /** The 32-bit form, as [writeSectors]'s. */
    fun readSectors(lba: Int, numSectors: Int): ByteArray? = readSectors(lba.toLong() and 0xffff_ffffL, numSectors)

    /**
     * The drive's block count and block size, or null on any failure. READ CAPACITY(10) first;
     * if it answers its maximum (the drive is 2 TiB or more), READ CAPACITY(16). Either answer
     * names the LAST block's address, so the count is one more; the fields are big-endian.
     */
    fun readCapacity(): Capacity? = attempt(null) {
        val answer = ByteArray(CAPACITY_10_ANSWER)
        val tag = sendCommand(ByteArray(10).also { it[0] = READ_CAPACITY_10 }, answer.size, Direction.IN)
        receive(answer)
        readStatus(tag, timeoutMs, answer.size)
        val fields = ByteBuffer.wrap(answer).order(ByteOrder.BIG_ENDIAN)
        val lastBlock = fields.int.toLong() and 0xffff_ffffL
        val blockSize = fields.int
        if (lastBlock == 0xffff_ffffL) return@attempt readCapacity16()
        if (blockSize <= 0) fail(Failure.MalformedCapacity)
        Capacity(totalSectors = lastBlock + 1, sectorSize = blockSize)
    }

    private fun readCapacity16(): Capacity {
        val answer = ByteArray(CAPACITY_16_ANSWER)
        val command = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .put(SERVICE_ACTION_IN_16).put(READ_CAPACITY_16).putLong(0).putInt(answer.size).put(0).put(0)
            .array()
        val tag = sendCommand(command, answer.size, Direction.IN)
        receive(answer)
        readStatus(tag, timeoutMs, answer.size)
        val fields = ByteBuffer.wrap(answer).order(ByteOrder.BIG_ENDIAN)
        val lastBlock = fields.long
        val blockSize = fields.int
        // A last block of Long.MAX_VALUE would make the count wrap negative: no drive answers that.
        if (blockSize <= 0 || lastBlock < 0 || lastBlock == Long.MAX_VALUE) fail(Failure.MalformedCapacity)
        return Capacity(totalSectors = lastBlock + 1, sectorSize = blockSize)
    }

    /**
     * SYNCHRONIZE CACHE(10) for the whole drive, waiting up to a minute (Linux's wait). The write
     * is already complete when this is asked, so only a drive that reports a medium or hardware
     * error fails it ([FlushOutcome.FAILED]). A drive that answers that the command doesn't apply
     * (ILLEGAL REQUEST or any other key but UNIT ATTENTION, in sense data of any length) has nothing
     * to flush. A flush that didn't complete (a stall or no answer, after which the pipes get
     * reset recovery; UNIT ATTENTION; a failure whose reason
     * couldn't be read; a command that never reached the drive) is asked once more,
     * and if that isn't confirmed either it is [FlushOutcome.UNCONFIRMED]. Logs one line: the
     * outcome, the attempts and how long it took.
     */
    fun synchronizeCache(): Flush {
        val started = System.nanoTime()
        var attempts = 1
        var answer = flushAttempt()
        if (answer == Attempt.ASK_AGAIN) {
            attempts++
            answer = flushAttempt()
        }
        val outcome = when (answer) {
            Attempt.FLUSHED -> FlushOutcome.FLUSHED
            Attempt.UNSUPPORTED -> FlushOutcome.UNSUPPORTED
            Attempt.FAILED -> FlushOutcome.FAILED
            Attempt.ASK_AGAIN, Attempt.NO_CONFIRMATION -> FlushOutcome.UNCONFIRMED
        }
        return Flush(outcome, (System.nanoTime() - started) / 1_000_000)
            .also { log("Cache flush: ${outcome.words}, $attempts ${if (attempts == 1) "attempt" else "attempts"}, ${it.millis} ms") }
    }

    private fun flushAttempt(): Attempt = try {
        val tag = sendCommand(ByteArray(10).also { it[0] = SYNCHRONIZE_CACHE_10 }, 0, Direction.OUT)
        readStatus(tag, FLUSH_TIMEOUT_MS, 0)
        lastFailure = null
        Attempt.FLUSHED
    } catch (stop: Stop) {
        lastFailure = stop.failure
        if (stop.failure == Failure.CommandFailed(STATUS_FAILED)) {
            when (senseKey()) {
                SENSE_MEDIUM_ERROR, SENSE_HARDWARE_ERROR -> Attempt.FAILED
                // UNIT ATTENTION: the drive reported an event and didn't run the command.
                SENSE_UNIT_ATTENTION -> Attempt.ASK_AGAIN
                // It failed and the reason couldn't be read: nothing says the write is on the media.
                null -> Attempt.ASK_AGAIN
                else -> Attempt.UNSUPPORTED
            }
        } else if (recover(if (stop.failure is Failure.Transfer) "a flush with no answer" else "a flush with a malformed status")) {
            Attempt.ASK_AGAIN
        } else {
            Attempt.NO_CONFIRMATION
        }
    }

    /**
     * REQUEST SENSE: the sense key of the last failed command (byte 2, or byte 1 in the
     * descriptor format some large drives use), or null
     * when it couldn't be read. Sense data may be shorter than asked for: the data phase ends with
     * the one short transfer the drive sends, and the key needs only its first three bytes.
     */
    private fun senseKey(): Int? = try {
        val sense = ByteArray(SENSE_LENGTH)
        val tag = sendCommand(ByteArray(6).also { it[0] = REQUEST_SENSE; it[4] = SENSE_LENGTH.toByte() }, sense.size, Direction.IN)
        val moved = transfer(Phase.DATA, true, sense.size, timeoutMs) { transport.bulkIn(sense, sense.size, timeoutMs) }
        if (moved < 0) fail(Failure.Transfer(Phase.DATA))
        readStatus(tag, timeoutMs, sense.size)
        if (moved < 3) null else sense[if (sense[0].toInt() and 0x7f in DESCRIPTOR_SENSE) 1 else 2].toInt() and 0x0f
    } catch (stop: Stop) {
        recover("a failed sense read")
        null
    }

    /**
     * Reset recovery after a failure that may have left the pipes out of step; once done, nothing
     * is owed. Logs one line: what triggered it and whether it worked (no drive detail).
     */
    private fun recover(trigger: String): Boolean {
        val done = transport.resetRecovery()
        if (done) statusesOwed = 0
        log("Reset recovery after $trigger: ${if (done) "done" else "failed"}")
        return done
    }

    private enum class Direction(val flags: Byte) { OUT(0x00), IN(0x80.toByte()) }

    /** Ends a command early with [failure]; caught by [attempt]. */
    private class Stop(val failure: Failure) : Exception(null, null, false, false)

    private fun fail(failure: Failure): Nothing {
        if (failure is Failure.Transfer) info("Transfer failed: ${describeLastTransfer()}")
        throw Stop(failure)
    }

    private inline fun <T> attempt(onFailure: T, command: () -> T): T = try {
        command().also { lastFailure = null }
    } catch (stop: Stop) {
        lastFailure = stop.failure
        // A transfer that failed or a status that made no sense may leave bytes in the pipes.
        when (stop.failure) {
            is Failure.Transfer -> recover("a failed transfer")
            is Failure.MalformedStatus -> recover("a malformed status")
            else -> Unit
        }
        onFailure
    }

    /** The sector count for [bytes], which must be whole sectors and fit the command's 16-bit length. */
    private fun sectorCount(bytes: Int): Int {
        if (bytes <= 0 || bytes % SECTOR != 0 || bytes / SECTOR > MAX_SECTORS) fail(Failure.OutOfBounds)
        return bytes / SECTOR
    }

    /**
     * A read or write command: the 10-byte form (opcode, flags, a 32-bit block address, group, a
     * 16-bit count, control) while the blocks stay below 2^32, else the 16-byte form (a 64-bit
     * address and a 32-bit count).
     */
    private fun rw(opcode10: Byte, opcode16: Byte, lba: Long, sectors: Int): ByteArray =
        if (lba > Long.MAX_VALUE - sectors) fail(Failure.OutOfBounds)
        else if (lba + sectors - 1 <= 0xffff_ffffL) {
            ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
                .put(opcode10).put(0).putInt(lba.toInt()).put(0).putShort(sectors.toShort()).put(0)
                .array()
        } else {
            ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
                .put(opcode16).put(0).putLong(lba).putInt(sectors).put(0).put(0)
                .array()
        }

    /** Phase 1: the Command Block Wrapper. Returns the tag the status must carry. */
    private fun sendCommand(command: ByteArray, dataLength: Int, direction: Direction): Int {
        if (!opened && command[0] != READ_CAPACITY_10) fail(Failure.CapacityNotReadFirst)
        opened = true
        this.command = command[0]
        val tag = ++tag
        val wrapper = ByteBuffer.allocate(CBW_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CBW_SIGNATURE).putInt(tag).putInt(dataLength)
            .put(direction.flags).put(LUN).put(command.size.toByte()).put(command)
            .array()
        if (transfer(Phase.COMMAND, false, CBW_SIZE, timeoutMs) { transport.bulkOut(wrapper, CBW_SIZE, timeoutMs) } != CBW_SIZE) fail(Failure.Transfer(Phase.COMMAND))
        statusesOwed++
        return tag
    }

    /**
     * Phase 2 inward: fills [into], in transfers of at most [CHUNK] bytes. A transfer may move
     * fewer bytes than asked (bulk endpoints end on packet boundaries), so the rest is asked for
     * again; a failed or empty transfer ends the command.
     */
    private fun receive(into: ByteArray) {
        var offset = 0
        while (offset < into.size) {
            val chunk = ByteArray(minOf(CHUNK, into.size - offset))
            val moved = transfer(Phase.DATA, true, chunk.size, timeoutMs) { transport.bulkIn(chunk, chunk.size, timeoutMs) }
            if (moved <= 0) fail(Failure.Transfer(Phase.DATA))
            chunk.copyInto(into, offset, 0, moved)
            offset += moved
        }
        inStep = true
    }

    /**
     * Phase 3: the Command Status Wrapper, gathered across short transfers (each transfer lands
     * at the start of its buffer, so it is read into a scratch buffer and copied along). A few
     * empty transfers are allowed; more mean the drive has stopped answering.
     *
     * Checked in order: the signature (once learned), the tag, the status code. The residue is
     * clamped to the bytes the command moves, and is a condition only for tolerating a wrong tag. The signature is learned only from a status that
     * passed every other check with its own command's tag. Another command's tag is tolerated
     * only once this connection has completed a data-in phase in step ([inStep]), only when this
     * is the one status owed, and, before a signature is learned, only with the standard one.
     *
     * @param dataLength The bytes the command's data phase moves (the residue's upper bound).
     */
    private fun readStatus(tag: Int, timeoutMs: Int, dataLength: Int) {
        val status = ByteArray(CSW_SIZE)
        val scratch = ByteArray(CSW_SIZE)
        var have = 0
        var empty = 0
        while (have < CSW_SIZE) {
            val moved = transfer(Phase.STATUS, true, CSW_SIZE - have, timeoutMs) { transport.bulkIn(scratch, CSW_SIZE - have, timeoutMs) }
            when {
                moved < 0 -> fail(Failure.Transfer(Phase.STATUS))
                moved == 0 -> if (++empty > MAX_EMPTY_STATUS_READS) fail(Failure.Transfer(Phase.STATUS))
                else -> { scratch.copyInto(status, have, 0, moved); have += moved }
            }
        }
        // A whole status was read, whatever it says: it is no longer owed.
        val owed = statusesOwed
        statusesOwed = maxOf(0, statusesOwed - 1)
        val fields = ByteBuffer.wrap(status).order(ByteOrder.LITTLE_ENDIAN)
        val signature = fields.int
        val echoed = fields.int
        val residue = fields.int.toLong() and 0xffff_ffffL
        val code = fields.get().toInt() and 0xff
        val learned = learnedSignature
        if (learned != null && signature != learned) fail(Failure.MalformedStatus("signature"))
        if (echoed != tag) {
            // Tolerated only when nothing else could own it: the pipe was proven in step on this
            // connection, this is the one status owed, and the rest of it is well formed.
            if (!inStep || owed != 1 || (learned == null && signature != CSW_SIGNATURE) || residue > dataLength || code !in STATUS_PASSED..STATUS_PHASE_ERROR) {
                fail(Failure.MalformedStatus("tag"))
            }
            if (!toleratedTagNoted) {
                toleratedTagNoted = true
                log("The drive answered with another command's tag; accepted, as only one command was waiting.")
            }
        }
        // The residue (bytes the drive didn't process) is clamped to the data phase, as Linux does:
        // some drives send garbage there, and every data transfer was already counted. Only a
        // tolerated tag needs it to be plausible. The status byte decides.
        if (code !in STATUS_PASSED..STATUS_PHASE_ERROR) fail(Failure.MalformedStatus("status $code"))
        if (learned == null && echoed == tag) learnedSignature = signature
        if (!answeredAny) {
            answeredAny = true
            info("First command answered: command 0x%02x, status %d".format(command.toInt() and 0xff, code))
        }
        if (code != STATUS_PASSED) fail(Failure.CommandFailed(code))
    }

    private companion object {
        const val TAG = "BotDevice"
        /** Every transfer counts 512-byte blocks: the only drives written are ones with that sector size. */
        const val SECTOR = Capacity.RECOVERY_IMAGE_SECTOR
        /** WRITE(10) and READ(10) count blocks in 16 bits. */
        const val MAX_SECTORS = 0xffff
        const val CHUNK = 16 * 1024
        const val TIMEOUT_MS = 5_000
        const val MAX_TIMEOUT_MS = 15_000
        const val WRITE_STATUS_TIMEOUT_MS = 10_000
        const val FLUSH_TIMEOUT_MS = 60_000
        const val MAX_EMPTY_STATUS_READS = 3

        const val CBW_SIZE = 31
        const val CBW_SIGNATURE = 0x43425355 // "USBC", little-endian on the wire
        const val CSW_SIZE = 13
        const val CSW_SIGNATURE = 0x53425355 // "USBS"
        const val LUN: Byte = 0
        const val STATUS_PASSED = 0
        const val STATUS_FAILED = 1
        const val STATUS_PHASE_ERROR = 2

        const val READ_CAPACITY_10: Byte = 0x25
        const val READ_10: Byte = 0x28
        const val WRITE_10: Byte = 0x2A
        const val READ_16: Byte = 0x88.toByte()
        const val WRITE_16: Byte = 0x8A.toByte()
        const val SERVICE_ACTION_IN_16: Byte = 0x9E.toByte()
        const val READ_CAPACITY_16: Byte = 0x10
        const val SYNCHRONIZE_CACHE_10: Byte = 0x35
        const val REQUEST_SENSE: Byte = 0x03
        const val SENSE_LENGTH = 18
        /** Response codes of descriptor-format sense data. */
        private val DESCRIPTOR_SENSE = 0x72..0x73
        const val SENSE_MEDIUM_ERROR = 0x03
        const val SENSE_HARDWARE_ERROR = 0x04
        const val SENSE_UNIT_ATTENTION = 0x06
        const val CAPACITY_10_ANSWER = 8
        const val CAPACITY_16_ANSWER = 32
    }
}

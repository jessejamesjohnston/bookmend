package com.merrimentlabs.bookmend.usb.fake

import com.merrimentlabs.bookmend.usb.bot.BulkTransport
import com.merrimentlabs.bookmend.usb.bot.ControlPipe
import com.merrimentlabs.bookmend.usb.bot.bulkOnlyResetRecovery
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A USB flash drive simulated at the Bulk-Only Transport level: it parses the
 * 31-byte command blocks [com.merrimentlabs.bookmend.usb.bot.BotDevice] sends,
 * keeps sectors in a sparse map, and answers with 13-byte status blocks. Tests
 * therefore exercise the real SCSI framing, not a stand-in for it.
 *
 * Sectors never written read back as [fill], so a test can tell written,
 * zeroed and untouched regions apart.
 */
class FakeMassStorage(
    /** Drive size in 512-byte sectors. Writes past it fail, as on real media. */
    val totalSectors: Long,
    private val fill: Byte = 0xAA.toByte(),
    /** False keeps nothing: writes are counted and every read returns [fill]. */
    private val storeWrites: Boolean = true
) : BulkTransport, ControlPipe {

    /** Sectors accepted by successful writes. */
    var sectorsWritten = 0L
        private set

    /** Fail (status 1) any WRITE(10) that touches this LBA. */
    var failWriteAtLba: Long? = null

    /** Flip one byte of this LBA on every READ(10), simulating bad flash. */
    var corruptReadAtLba: Long? = null

    /** READ CAPACITY(10) answers with a failed status. */
    var capacityFails = false

    /** Largest IN transfer the drive returns at once (short reads are legal). */
    var maxInChunk = Int.MAX_VALUE

    /** Every bulk OUT call fails at the transport level (cable pulled). */
    var transportDead = false

    /**
     * How SYNCHRONIZE CACHE is answered: passed; CHECK CONDITION with the sense key ILLEGAL
     * REQUEST (in full 18-byte sense data, or in 8 bytes), NO SENSE or UNIT ATTENTION; a MEDIUM or
     * HARDWARE ERROR; a stalled pipe that answers nothing until reset recovery; or a status that
     * arrives only after [syncDelayMs].
     */
    enum class Sync { FLUSHES, UNSUPPORTED, UNSUPPORTED_SHORT_SENSE, UNREADABLE_SENSE, DESCRIPTOR_FAILURE, NO_SENSE, UNIT_ATTENTION, FAILS, HARDWARE_ERROR, STALLS, SLOW }
    var sync = Sync.FLUSHES

    /** With [Sync.SLOW]: how long the flush takes. A status read that waits less gets nothing. */
    var syncDelayMs = 0

    /** Really sleeps this long before answering a flush, for tests of what the screen shows meanwhile. */
    var syncSleepMs = 0L

    /** How many flushes answer as [sync] before the drive answers [Sync.FLUSHES]. */
    var syncAnswersLeft = Int.MAX_VALUE

    /** Times the host ran Bulk-Only reset recovery. */
    var resets = 0
        private set

    /** The pipe is halted: every IN transfer fails until reset recovery. */
    private var stalled = false

    /**
     * USB data toggles on the IN pipe, the host's and the drive's: each delivered packet flips
     * both. When they disagree, the host takes the next packet for a repeat and drops it.
     * CLEAR_FEATURE(ENDPOINT_HALT) resets only the drive's; selecting the interface again resets
     * only the host's, as Android does.
     */
    private var hostToggle = 0
    private var driveToggle = 0

    /** The next status read times out after the drive has sent the status (the host gave up on it). */
    var nextStatusLost = false

    /** How many SYNCHRONIZE CACHE command blocks are lost on the way to the drive. */
    var syncCommandsLost = 0

    /** Selecting the interface again fails. */
    var selectInterfaceFails = false

    /** Each control request received, as (request type, request, index). */
    val controls = mutableListOf<Triple<Int, Int, Int>>()

    /** A status that only a read waiting at least this long receives. */
    private var delayedStatusMs = 0

    /** The block length READ CAPACITY reports; data is still kept in 512-byte sectors. */
    var reportedBlockSize = SECTOR

    /** Added to the block count READ CAPACITY reports (-1: one block short, as some drives do). */
    var reportedBlocksOffset = 0L

    /** Writes pass but nothing is kept: worn flash that has silently gone read-only. */
    var dropWrites = false

    /** The status signature this drive sends (some drives send their own). */
    var statusSignature = CSW_SIGNATURE

    /** The tag this drive puts in its status, given the command's (some drives echo another). */
    var statusTag: (Int) -> Int = { it }

    /** SYNCHRONIZE CACHE commands received. */
    var syncs = 0
        private set

    /** The sense key the next REQUEST SENSE reports, and how many bytes of sense data it sends. */
    private var senseKey = 0
    private var senseLength = 18
    private var descriptorSense = false

    /** Each received command, as (opcode, lba, sector count). */
    val commands = mutableListOf<Triple<Int, Long, Int>>()

    private val sectors = HashMap<Long, ByteArray>()
    /** Bytes the drive will return on bulk IN, as whole arrays so large reads stay cheap. */
    private val pendingIn = ArrayDeque<ByteArray>()
    private var pendingInPos = 0
    private var pendingWrite: PendingWrite? = null

    private class PendingWrite(val tag: Int, val lba: Long, val bytes: ByteArray, var received: Int = 0)

    /** The drive's contents from [startLba], [length] bytes long. */
    fun read(startLba: Long, length: Int): ByteArray {
        val out = ByteArray(length)
        var pos = 0
        var lba = startLba
        while (pos < length) {
            val sector = sectorAt(lba)
            val n = minOf(SECTOR, length - pos)
            System.arraycopy(sector, 0, out, pos, n)
            pos += n
            lba++
        }
        return out
    }

    /** True once any WRITE(10) has stored data at [lba]. */
    fun isWritten(lba: Long): Boolean = sectors.containsKey(lba)

    override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        if (transportDead) return -1
        val write = pendingWrite
        if (write != null) {
            System.arraycopy(buffer, 0, write.bytes, write.received, length)
            write.received += length
            if (write.received == write.bytes.size) finishWrite(write)
            return length
        }
        require(length == 31) { "expected a 31-byte CBW, got $length bytes" }
        if (syncCommandsLost > 0 && (buffer[15].toInt() and 0xff) == OP_SYNCHRONIZE_CACHE10) {
            syncCommandsLost--
            return -1
        }
        val cbw = ByteBuffer.wrap(buffer, 0, 31).order(ByteOrder.LITTLE_ENDIAN)
        require(cbw.int == CBW_SIGNATURE) { "bad CBW signature" }
        val tag = cbw.int
        val transferLength = cbw.int
        cbw.get() // flags
        cbw.get() // LUN
        cbw.get() // command length
        val opcode = buffer[15].toInt() and 0xff
        val sixteen = opcode == OP_WRITE16 || opcode == OP_READ16
        val lba = if (sixteen) ByteBuffer.wrap(buffer, 17, 8).order(ByteOrder.BIG_ENDIAN).long else beInt(buffer, 17).toLong() and 0xffffffffL
        val count = if (sixteen) beInt(buffer, 25) else ((buffer[22].toInt() and 0xff) shl 8) or (buffer[23].toInt() and 0xff)
        commands += Triple(opcode, lba, count)
        when (opcode) {
            OP_WRITE10, OP_WRITE16 -> {
                require(transferLength == count * SECTOR) { "WRITE length mismatch" }
                pendingWrite = PendingWrite(tag, lba, ByteArray(transferLength))
            }
            OP_SYNCHRONIZE_CACHE10 -> {
                syncs++
                if (syncSleepMs > 0) Thread.sleep(syncSleepMs)
                val answer = if (syncAnswersLeft-- > 0) sync else Sync.FLUSHES
                senseLength = 18
                when (answer) {
                    Sync.FLUSHES -> queueStatus(tag, 0, failed = false)
                    // CHECK CONDITION; REQUEST SENSE then gives the sense key.
                    Sync.UNSUPPORTED -> { senseKey = 0x05; queueStatus(tag, 0, failed = true) }
                    Sync.UNSUPPORTED_SHORT_SENSE -> { senseKey = 0x05; senseLength = 8; queueStatus(tag, 0, failed = true) }
                    // Fails, and its sense data stops before the key.
                    Sync.UNREADABLE_SENSE -> { senseKey = 0x04; senseLength = 2; queueStatus(tag, 0, failed = true) }
                    // A medium error told in descriptor format, whose key is in byte 1.
                    Sync.DESCRIPTOR_FAILURE -> { senseKey = 0x03; descriptorSense = true; queueStatus(tag, 0, failed = true) }
                    Sync.NO_SENSE -> { senseKey = 0x00; queueStatus(tag, 0, failed = true) }
                    Sync.UNIT_ATTENTION -> { senseKey = 0x06; queueStatus(tag, 0, failed = true) }
                    Sync.FAILS -> { senseKey = 0x03; queueStatus(tag, 0, failed = true) }
                    Sync.HARDWARE_ERROR -> { senseKey = 0x04; queueStatus(tag, 0, failed = true) }
                    Sync.STALLS -> stalled = true
                    Sync.SLOW -> { delayedStatusMs = syncDelayMs; queueStatus(tag, 0, failed = false) }
                }
            }
            OP_REQUEST_SENSE -> {
                val sense = ByteArray(18).also { it[0] = 0x70; it[2] = senseKey.toByte(); it[7] = 10 }
                if (descriptorSense) { sense.fill(0); sense[0] = 0x72; sense[1] = senseKey.toByte(); descriptorSense = false }
                senseKey = 0
                val sent = minOf(senseLength, transferLength)
                pendingIn.addLast(sense.copyOf(sent))
                queueStatus(tag, transferLength - sent, failed = false)
            }
            OP_READ_CAPACITY16 -> {
                val answer = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
                answer.putLong(totalSectors + reportedBlocksOffset - 1)
                answer.putInt(reportedBlockSize)
                pendingIn.addLast(answer.array().copyOf(minOf(32, transferLength)))
                queueStatus(tag, 0, failed = false)
            }
            OP_READ10, OP_READ16 -> {
                require(transferLength == count * SECTOR) { "READ length mismatch" }
                if (lba + count > totalSectors) {
                    queueStatus(tag, transferLength, failed = true)
                } else {
                    val data = ByteArray(count * SECTOR)
                    for (i in 0 until count) {
                        System.arraycopy(sectorAt(lba + i), 0, data, i * SECTOR, SECTOR)
                        if (corruptReadAtLba == lba + i) {
                            data[i * SECTOR] = (data[i * SECTOR].toInt() xor 0xff).toByte()
                        }
                    }
                    pendingIn.addLast(data)
                    queueStatus(tag, 0, failed = false)
                }
            }
            OP_READ_CAPACITY10 -> {
                if (capacityFails) {
                    queueStatus(tag, 8, failed = true)
                } else {
                    val answer = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                    // Past 2 TiB the 10-byte answer says "ask READ CAPACITY(16)".
                    val last = totalSectors + reportedBlocksOffset - 1
                    answer.putInt(if (last > 0xffff_ffffL) -1 else last.toInt())
                    answer.putInt(reportedBlockSize)
                    pendingIn.addLast(answer.array())
                    queueStatus(tag, 0, failed = false)
                }
            }
            else -> error("unsupported opcode 0x${opcode.toString(16)}")
        }
        return length
    }

    override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        if (stalled) return -1
        val waiting = pendingIn.firstOrNull()
        if (waiting != null && nextStatusLost && waiting.size == 13) {
            // The drive sent the status and flipped its toggle; the host had stopped waiting.
            nextStatusLost = false
            pendingIn.removeFirst()
            driveToggle = driveToggle xor 1
            return -1
        }
        if (waiting != null && hostToggle != driveToggle) {
            // Out of step: the host drops the packet as a repeat, and the drive moves on past it.
            dropPacket(minOf(length, maxInChunk, waiting.size - pendingInPos))
            driveToggle = hostToggle
            return -1
        }
        // A slow flush: the status isn't there for a read that gives up sooner.
        if (delayedStatusMs > 0) {
            if (timeoutMs < delayedStatusMs) return -1
            delayedStatusMs = 0
        }
        val head = pendingIn.firstOrNull() ?: return -1
        val n = minOf(length, maxInChunk, head.size - pendingInPos, buffer.size)
        System.arraycopy(head, pendingInPos, buffer, 0, n)
        hostToggle = hostToggle xor 1
        driveToggle = driveToggle xor 1
        pendingInPos += n
        if (pendingInPos == head.size) {
            pendingIn.removeFirst()
            pendingInPos = 0
        }
        return n
    }

    private fun dropPacket(n: Int) {
        pendingInPos += n
        if (pendingInPos >= pendingIn.first().size) {
            pendingIn.removeFirst()
            pendingInPos = 0
        }
    }

    /** Bulk-Only reset recovery, run by the app's own sequence ([bulkOnlyResetRecovery]). */
    override fun resetRecovery(): Boolean {
        resets++
        return bulkOnlyResetRecovery(this, 0, IN_ADDRESS, OUT_ADDRESS)
    }

    override fun control(requestType: Int, request: Int, value: Int, index: Int): Int {
        controls += Triple(requestType, request, index)
        when {
            // Bulk-Only Mass Storage Reset: the drive drops whatever it was doing.
            requestType == 0x21 && request == 0xFF -> {
                stalled = false
                delayedStatusMs = 0
                pendingIn.clear()
                pendingInPos = 0
                pendingWrite = null
            }
            // CLEAR_FEATURE(ENDPOINT_HALT): the drive's toggle for that endpoint starts again.
            requestType == 0x02 && request == 0x01 && index == IN_ADDRESS -> driveToggle = 0
        }
        return 0
    }

    override fun selectInterfaceAgain(): Boolean {
        if (selectInterfaceFails) return false
        hostToggle = 0
        return true
    }

    private fun finishWrite(write: PendingWrite) {
        pendingWrite = null
        val count = write.bytes.size / SECTOR
        val outOfRange = write.lba + count > totalSectors
        val injected = failWriteAtLba?.let { it >= write.lba && it < write.lba + count } == true
        if (!outOfRange && !injected) {
            sectorsWritten += count
            if (storeWrites && !dropWrites) for (i in 0 until count) {
                sectors[write.lba + i] = write.bytes.copyOfRange(i * SECTOR, (i + 1) * SECTOR)
            }
        }
        queueStatus(write.tag, 0, failed = outOfRange || injected)
    }

    private fun queueStatus(tag: Int, residue: Int, failed: Boolean) {
        val csw = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN)
        csw.putInt(statusSignature)
        csw.putInt(statusTag(tag))
        csw.putInt(residue)
        csw.put(if (failed) 1 else 0)
        pendingIn.addLast(csw.array())
    }

    private val blank = ByteArray(SECTOR) { fill }

    private fun sectorAt(lba: Long): ByteArray = sectors[lba] ?: blank

    private fun beInt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xff) shl 24) or ((b[at + 1].toInt() and 0xff) shl 16) or
            ((b[at + 2].toInt() and 0xff) shl 8) or (b[at + 3].toInt() and 0xff)

    companion object {
        const val SECTOR = 512
        const val OP_WRITE10 = 0x2A
        const val OP_READ10 = 0x28
        const val OP_READ_CAPACITY10 = 0x25
        const val OP_WRITE16 = 0x8A
        const val OP_READ16 = 0x88
        const val OP_READ_CAPACITY16 = 0x9E
        const val OP_SYNCHRONIZE_CACHE10 = 0x35
        const val OP_REQUEST_SENSE = 0x03
        const val IN_ADDRESS = 0x81
        const val OUT_ADDRESS = 0x02
        private const val CBW_SIGNATURE = 0x43425355
        const val CSW_SIGNATURE = 0x53425355
    }
}

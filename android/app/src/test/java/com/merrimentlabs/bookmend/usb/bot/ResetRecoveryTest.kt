package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.bot.BotDevice.Failure
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reset recovery puts both ends of the pipes back at the start, says what it did, and leaves the
 * connection able to go on; and the residue is clamped, not refused.
 */
class ResetRecoveryTest {

    private val data = ByteArray(512) { (it * 3).toByte() }

    @Test
    fun afterALostStatusTryAgainWorksWhereverTheFailureFell() {
        // The drive sent a write's status after the host stopped waiting: the drive's data toggle
        // moved on and the host's didn't. How many packets came before decides which way they disagree.
        // Packets of 512 bytes, as a high-speed drive sends them, so a read's length moves the toggles.
        for (readsBefore in 0..3) {
            val drive = FakeMassStorage(4096).apply { maxInChunk = 512 }
            val first = BotDevice(drive) {}
            assertTrue(first.readCapacity() != null)
            if (readsBefore > 0) assertTrue(first.readSectors(0L, readsBefore) != null)
            drive.nextStatusLost = true
            assertTrue("the write's status was lost", !first.writeSectors(8L, data))

            val again = BotDevice(drive) {}
            assertTrue("$readsBefore reads before: the next connection reads the size", again.readCapacity() != null)
            assertTrue("$readsBefore reads before: and writes", again.writeSectors(8L, data))
            assertArrayEquals(data, drive.read(8L, 512))
        }
    }

    @Test
    fun theResetSelectsTheInterfaceAgainAfterTheDrivesRequests() {
        val drive = FakeMassStorage(4096)
        assertTrue(drive.resetRecovery())
        assertEquals(listOf(Triple(0x21, 0xFF, 0), Triple(0x02, 0x01, 0x81), Triple(0x02, 0x01, 0x02)), drive.controls)
        drive.selectInterfaceFails = true
        assertTrue("a failed re-select is a failed recovery", !drive.resetRecovery())
    }

    @Test
    fun eachResetIsLoggedWithWhatTriggeredItAndHowItWent() {
        val drive = FakeMassStorage(4096)
        val notes = mutableListOf<String>()
        val bot = BotDevice(drive) { notes += it }
        assertTrue(bot.readCapacity() != null)
        drive.nextStatusLost = true
        assertTrue(!bot.writeSectors(8L, data))
        assertEquals(listOf("Reset recovery after a failed transfer: done"), notes.filter { it.startsWith("Reset recovery") })

        drive.selectInterfaceFails = true
        drive.nextStatusLost = true
        assertTrue(!bot.writeSectors(8L, data))
        assertEquals("Reset recovery after a failed transfer: failed", notes.last { it.startsWith("Reset recovery") })
        assertTrue("no drive detail", notes.none { Regex("[0-9a-f]{4}:[0-9a-f]{4}|/dev/").containsMatchIn(it) })
    }

    @Test
    fun aResetClearsWhatIsOwedSoADriveThatMisTagsGoesOn() {
        // A drive that always echoes the wrong tag: after a failed command and a reset, the same
        // connection's next status is the one owed again, so its tag is tolerated.
        val drive = FakeMassStorage(4096).apply { statusTag = { 0 } }
        val bot = BotDevice(drive) {}
        assertTrue(bot.readCapacity() != null)
        drive.nextStatusLost = true
        assertTrue(!bot.writeSectors(8L, data))
        assertTrue("the same connection goes on", bot.writeSectors(8L, data))
        assertArrayEquals(data, drive.read(8L, 512))
    }

    @Test
    fun aResidueLargerThanTheDataIsClampedNotRefused() {
        val drive = FakeMassStorage(4096)
        var bogus = false
        val pipes = object : BulkTransport by drive {
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
                drive.bulkIn(buffer, length, timeoutMs).also { if (bogus && it == 13) buffer[11] = 0x7f }
        }
        val bot = BotDevice(pipes) {}
        assertTrue(bot.readCapacity() != null)
        bogus = true
        assertTrue("its own tag: the residue is clamped", bot.readSectors(0L, 1) != null)
    }

    @Test
    fun butABogusResidueStillKeepsAWrongTagFromBeingTolerated() {
        val drive = FakeMassStorage(4096)
        var bogus = false
        val pipes = object : BulkTransport by drive {
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
                drive.bulkIn(buffer, length, timeoutMs).also { if (bogus && it == 13) { buffer[11] = 0x7f; buffer[4] = (buffer[4] + 1).toByte() } }
        }
        val bot = BotDevice(pipes) {}
        assertTrue(bot.readCapacity() != null)
        bogus = true
        assertNull(bot.readSectors(0L, 1))
        assertEquals(Failure.MalformedStatus("tag"), bot.lastFailure)
    }
}

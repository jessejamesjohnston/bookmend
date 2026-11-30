package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.bot.BotDevice.Capacity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A drive's size in bytes is given only when it is one a real drive could have, and never by overflowing. */
class CapacityBytesTest {

    @Test
    fun aRealDrivesSizeIsItsSectorsTimesTheirSize() {
        assertEquals(64_000_000_000L - 64_000_000_000L % 512, Capacity(64_000_000_000L / 512, 512).bytes)
        assertEquals("a tiny drive is real, and too small", 512L, Capacity(1, 512).bytes)
        assertEquals(256L shl 40, Capacity((256L shl 40) / 4096, 4096).bytes)
    }

    @Test
    fun aSizeNoDriveHasIsNone() {
        assertNull("over 256 TiB", Capacity((256L shl 40) / 512 + 1, 512).bytes)
        assertNull("overflows", Capacity(Long.MAX_VALUE - 1, 512).bytes)
        assertNull("overflows past zero", Capacity(1L shl 55, 4096).bytes)
    }
}

package com.merrimentlabs.bookmend.usb

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The native usbfs file can issue only its three requests, on a descriptor it is given and never
 * closes, and the Kotlin side lets nothing out of bounds reach it.
 */
class UsbfsTest {

    private val source = File("src/main/jni/usbfs.c").readText()
    private val code = source.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")

    @Test
    fun onlyTheThreeRequestsAreIssued() {
        val requests = Regex("""ioctl\(\s*fd\s*,\s*(\w+)""").findAll(code).map { it.groupValues[1] }.toList()
        assertEquals(listOf("USBDEVFS_RELEASEINTERFACE", "USBDEVFS_CLAIMINTERFACE", "USBDEVFS_RESET"), requests)
        assertEquals("no other call reaches ioctl", 3, Regex("""\bioctl\(""").findAll(code).count())
        val usbfs = Regex("""USBDEVFS_\w+""").findAll(code).map { it.value }.toSet()
        assertEquals(setOf("USBDEVFS_RELEASEINTERFACE", "USBDEVFS_CLAIMINTERFACE", "USBDEVFS_RESET"), usbfs)
    }

    @Test
    fun theDescriptorIsNeverOpenedOrClosedHere() {
        for (call in listOf("close(", "open(", "dup(", "dup2(", "fcntl(")) assertFalse(call, code.contains(call))
    }

    @Test
    fun theErrnoIsReadStraightAfterTheCall() {
        assertTrue(code.contains("return ret < 0 ? errno : 0;"))
        assertEquals("every request goes through result()", 3, Regex("""return result\(ioctl\(""").findAll(code).count())
    }

    @Test
    fun nothingOutOfBoundsReachesTheKernel() {
        var calls = 0
        val call = { calls++; 0 }
        assertEquals("EBADF", 9, usbfsChecked(true, -1, 0, call))
        assertEquals("EINVAL", 22, usbfsChecked(true, 3, -1, call))
        assertEquals("EINVAL", 22, usbfsChecked(true, 3, 256, call))
        assertEquals("library not loaded", 22, usbfsChecked(false, 3, 0, call))
        assertEquals(0, calls)
        assertEquals(0, usbfsChecked(true, 3, 255, call))
        assertEquals(1, calls)
    }
}

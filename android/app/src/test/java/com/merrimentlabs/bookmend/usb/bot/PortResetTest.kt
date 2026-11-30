package com.merrimentlabs.bookmend.usb.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The port reset that keeps the drive with the app: release without the system's driver, reset,
 * claim again (always, once released), select Bulk-Only, recover; every result logged, and any
 * failure ends it.
 */
class PortResetTest {

    private class Steps(
        val release: Int = 0,
        val reset: Int = 0,
        val claim: Int = 0,
        val select: Boolean = true,
        val recover: Boolean = true,
        val force: Boolean = true,
        val throwAt: String? = null,
    ) : PortResetSteps {
        val calls = mutableListOf<String>()
        private fun step(name: String) { calls += name; if (name == throwAt) throw IllegalStateException(name) }
        override fun release(): Int { step("release"); return release }
        override fun reset(): Int { step("reset"); return reset }
        override fun claim(): Int { step("claim"); return claim }
        override fun forceClaim(): Boolean { step("force"); return force }
        override fun selectAlternate(): Boolean { step("select"); return select }
        override fun recover(): Boolean { step("recover"); return recover }
    }

    private val notes = mutableListOf<String>()

    @Test
    fun everyStepRunsInOrderAndIsLogged() {
        val steps = Steps()
        assertTrue(portReset(steps, { notes += it }))
        assertEquals(listOf("release", "reset", "claim", "select", "recover"), steps.calls)
        assertEquals(
            listOf(
                "Port reset: release the interface, the system's driver left off: ok",
                "Port reset: reset the port: ok",
                "Port reset: claim the interface again: ok",
                "Port reset: select the Bulk-Only setting: ok",
                "Port reset: Bulk-Only reset recovery: done",
            ),
            notes,
        )
    }

    @Test
    fun aFailedReleaseStopsBeforeTheReset() {
        val steps = Steps(release = 16)
        assertFalse(portReset(steps, { notes += it }) { if (it == 16) "EBUSY" else "?" })
        assertEquals(listOf("release"), steps.calls)
        assertEquals("Port reset: release the interface, the system's driver left off: failed (EBUSY)", notes.single())
    }

    @Test
    fun aFailedResetStillClaimsTheInterfaceAgain() {
        val steps = Steps(reset = 13)
        assertFalse(portReset(steps, { notes += it }))
        assertEquals(listOf("release", "reset", "claim"), steps.calls)
        assertTrue(notes.contains("Port reset: reset the port: failed (errno 13)"))
    }

    @Test
    fun aFailedUsbfsClaimFallsBackToAndroidsOwnClaim() {
        // Android's claim takes the interface again through a path whose close reconnects the system's driver.
        val steps = Steps(claim = 16)
        assertTrue(portReset(steps, { notes += it }))
        assertEquals(listOf("release", "reset", "claim", "force", "select", "recover"), steps.calls)
        assertTrue(notes.contains("Port reset: claim through Android instead: ok"))
    }

    @Test
    fun whenNeitherClaimWorksTheResetFailsAndSaysSo() {
        val steps = Steps(claim = 16, force = false)
        assertFalse(portReset(steps, { notes += it }))
        assertEquals(listOf("release", "reset", "claim", "force"), steps.calls)
        assertTrue(notes.last(), notes.last().startsWith("Port reset: the interface is held by no one here"))
    }

    @Test
    fun anExceptionAfterTheReleaseStillTakesTheInterfaceBack() {
        val reset = Steps(throwAt = "reset")
        assertFalse(portReset(reset, { notes += it }))
        assertEquals(listOf("release", "reset", "claim"), reset.calls)
        assertTrue(notes.contains("Port reset: stopped by an error (IllegalStateException)"))
        // A usbfs claim that throws is an unheld interface: Android's claim takes it.
        val claim = Steps(throwAt = "claim")
        assertTrue(portReset(claim, {}))
        assertEquals(listOf("release", "reset", "claim", "force", "select", "recover"), claim.calls)
    }

    @Test
    fun anExceptionBeforeTheReleaseOrAfterTheClaimNeedsNothingTakenBack() {
        val release = Steps(throwAt = "release")
        assertFalse(portReset(release, {}))
        assertEquals(listOf("release"), release.calls)
        val select = Steps(throwAt = "select")
        assertFalse(portReset(select, {}))
        assertEquals(listOf("release", "reset", "claim", "select"), select.calls)
    }

    @Test
    fun aFailedClaimSelectOrRecoveryFailsTheReset() {
        val claim = Steps(claim = 16, force = false)
        assertFalse(portReset(claim, {}))
        assertEquals(listOf("release", "reset", "claim", "force"), claim.calls)
        val select = Steps(select = false)
        assertFalse(portReset(select, {}))
        assertEquals(listOf("release", "reset", "claim", "select"), select.calls)
        assertFalse(portReset(Steps(recover = false), {}))
    }
}

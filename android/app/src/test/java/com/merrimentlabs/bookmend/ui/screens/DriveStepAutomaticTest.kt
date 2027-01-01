package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.DriveSize
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drive step reads sizes without a tap: a drive Android already lets the app use is read at
 * once, and a lone drive gets one permission request, after the app's own line saying why, and
 * only while Bookmend is in front on the drive step. Android's answer is matched to the drive it
 * was asked for, and a refusal is remembered for as long as that drive stays plugged in. Nothing
 * here opens the erase sheet or leads to a write; the only thing it starts is the size read.
 */
class DriveStepAutomaticTest {

    private val reads = mutableListOf<String>()
    private val asks = mutableListOf<String>()
    /** How often each path has been unplugged, as the app-wide unplug log counts it. */
    private val unplugs = mutableMapOf<String, Int>()
    private val memory = AskMemory { unplugs[it] ?: 0 }

    private fun state() = DriveStepState(asked = memory)

    private fun DriveStepState.run(pluggedIn: List<String>, allowed: Set<String> = emptySet(), inFront: Boolean = true) =
        runAutomatic(pluggedIn, hasPermission = { it in allowed }, inForeground = inFront, readSize = { reads += it }, askSoon = { asks += it })

    @Test
    fun aLoneDriveGetsOneRequestWithItsReasonOnScreenFirst() {
        val state = state()
        state.run(listOf("/dev/a"))
        assertEquals(listOf("/dev/a"), asks)
        assertEquals("the card says why before Android asks", DriveCheck.AskingAccess, state.checks["/dev/a"])
        assertTrue(state.isWaitingOn("/dev/a"))
        assertTrue("still in front after the pause: Android is asked", state.askNow("/dev/a", inForeground = true))
        assertEquals(emptyList<String>(), reads)
        // The list changes (a rotation, another drive's event) and the same drive is not asked again.
        state.run(listOf("/dev/a"))
        assertEquals(listOf("/dev/a"), asks)
    }

    @Test
    fun nothingIsAskedWhileBookmendIsNotInFront() {
        val state = state()
        state.run(listOf("/dev/a"), inFront = false)
        assertEquals("no USB prompt over another app", emptyList<String>(), asks)
        assertNull(state.checks["/dev/a"])
        // Back in front, it asks.
        state.run(listOf("/dev/a"))
        assertEquals(listOf("/dev/a"), asks)
    }

    @Test
    fun leavingDuringThePauseCancelsTheRequestUntilBookmendIsBack() {
        val state = state()
        state.run(listOf("/dev/a"))
        assertFalse("gone to another app during the pause: Android is not asked", state.askNow("/dev/a", inForeground = false))
        assertEquals("the card offers the tap again", DriveCheck.NotChecked, state.checks["/dev/a"])
        assertFalse(state.isWaitingOn("/dev/a"))
        state.run(listOf("/dev/a"))
        assertEquals("asked again once back in front", listOf("/dev/a", "/dev/a"), asks)
    }

    @Test
    fun severalDrivesWaitForATapAsBefore() {
        val state = state()
        state.run(listOf("/dev/a", "/dev/b"))
        assertEquals(emptyList<String>(), asks)
        assertEquals(emptyList<String>(), reads)
        assertNull(state.checks["/dev/a"])
        assertFalse(state.isWaitingOn("/dev/a"))
    }

    @Test
    fun drivesAlreadyAllowedAreReadAtOnceWithNoSheet() {
        val state = state()
        state.run(listOf("/dev/a", "/dev/b"), allowed = setOf("/dev/a", "/dev/b"))
        assertEquals(listOf("/dev/a", "/dev/b"), reads)
        assertEquals(emptyList<String>(), asks)
        assertNull("no erase sheet without a tap", state.confirming)
        state.checks["/dev/a"] = DriveCheck.Done(DriveSize.Known(64_000_000_000))
        state.checks["/dev/b"] = DriveCheck.Checking
        state.run(listOf("/dev/a", "/dev/b"), allowed = setOf("/dev/a", "/dev/b"))
        assertEquals("once read, not read again", listOf("/dev/a", "/dev/b"), reads)
    }

    @Test
    fun aGrantedRequestReadsTheSizeAndOpensNoSheet() {
        val state = state()
        state.run(listOf("/dev/a"))
        assertEquals(PermissionOutcome(read = "/dev/a", openSheet = false), state.onPermissionAnswer("/dev/a", granted = true))
        assertFalse(state.isWaitingOn("/dev/a"))
        assertFalse(state.permissionDenied)
        assertNull(state.confirming)
    }

    @Test
    fun aRefusedRequestGoesQuietlyBackToSelectAndIsNotAskedAgain() {
        val state = state()
        state.run(listOf("/dev/a"))
        assertEquals(PermissionOutcome(read = null, openSheet = false), state.onPermissionAnswer("/dev/a", granted = false))
        assertEquals("the card offers a tap again", DriveCheck.NotChecked, state.checks["/dev/a"])
        assertFalse("no dialog for a request the person didn't make", state.permissionDenied)
        state.run(listOf("/dev/a"))
        assertEquals("asked once only", listOf("/dev/a"), asks)
    }

    @Test
    fun aRefusalIsRememberedOnTheNextVisitWhileTheDriveStaysPluggedIn() {
        state().apply { run(listOf("/dev/a")); onPermissionAnswer("/dev/a", granted = false) }
        // Leaving the step and coming back (or the Erase-a-drive route) makes a new state.
        state().run(listOf("/dev/a"))
        assertEquals("not asked on the next visit", listOf("/dev/a"), asks)
        // Unplugged and plugged back in, it is a new attachment: asked again.
        unplugs["/dev/a"] = 1
        state().run(listOf("/dev/a"))
        assertEquals(listOf("/dev/a", "/dev/a"), asks)
    }

    @Test
    fun theAnswerGoesToTheDriveItWasAskedForNotTheLatestRequest() {
        val state = state()
        state.run(listOf("/dev/a"))
        // A second drive is plugged in during the pause and tapped.
        state.askedByTap("/dev/b")
        assertEquals("b's answer opens b's sheet", PermissionOutcome(read = "/dev/b", openSheet = true), state.onPermissionAnswer("/dev/b", granted = true))
        assertTrue("a is still waiting on its own answer", state.isWaitingOn("/dev/a"))
        assertEquals(PermissionOutcome(read = null, openSheet = false), state.onPermissionAnswer("/dev/a", granted = false))
        assertEquals("a's card isn't left grayed out", DriveCheck.NotChecked, state.checks["/dev/a"])
        assertFalse(state.permissionDenied)
    }

    @Test
    fun anAnswerThatNamesNoDriveGoesToTheOnlyRequest() {
        val state = state()
        state.askedByTap("/dev/a")
        assertEquals(PermissionOutcome(read = "/dev/a", openSheet = true), state.onPermissionAnswer(null, granted = true))
        state.askedByTap("/dev/a")
        state.askedByTap("/dev/b")
        assertEquals("two waiting and no name: nothing is guessed", PermissionOutcome(read = null, openSheet = false), state.onPermissionAnswer(null, granted = true))
    }

    @Test
    fun aTapStillAsksAndAnswersAsBefore() {
        val state = state()
        state.askedByTap("/dev/a")
        assertEquals(PermissionOutcome(read = "/dev/a", openSheet = true), state.onPermissionAnswer("/dev/a", granted = true))
        state.askedByTap("/dev/a")
        assertEquals(PermissionOutcome(read = null, openSheet = false), state.onPermissionAnswer("/dev/a", granted = false))
        assertTrue("a refused tap says what to do", state.permissionDenied)
    }

    private val big = DriveSize.Known(64_000_000_000)

    @Test
    fun onlyTheDriveTappedLastOpensTheEraseSheet() {
        val state = state()
        state.startCheck("/dev/slow", tapped = true)
        state.startCheck("/dev/fast", tapped = true)
        state.finishCheck("/dev/slow", big, openSheet = true, requiredBytes = null)
        assertNull("another drive was tapped since", state.confirming)
        state.finishCheck("/dev/fast", big, openSheet = true, requiredBytes = null)
        assertEquals("/dev/fast", state.confirming)
    }

    @Test
    fun aLatePermissionAnswerOpensNoSheetOverALaterTap() {
        val state = state()
        state.askedByTap("/dev/a")
        state.startCheck("/dev/b", tapped = true)
        assertEquals(PermissionOutcome(read = "/dev/a", openSheet = false), state.onPermissionAnswer("/dev/a", granted = true))
    }

    @Test
    fun aDriveUnpluggedWhileItIsReadLeavesNothingBehind() {
        val state = state()
        state.startCheck("/dev/a", tapped = true)
        state.keepOnly(emptySet())
        state.finishCheck("/dev/a", big, openSheet = true, requiredBytes = null)
        assertNull(state.confirming)
        assertNull(state.checks["/dev/a"])
    }

    @Test
    fun anOpenEraseSheetIsNeverChangedToAnotherDrive() {
        val state = state()
        state.startCheck("/dev/slow", tapped = true)
        state.startCheck("/dev/fast", tapped = true)
        state.finishCheck("/dev/fast", big, openSheet = true, requiredBytes = null)
        state.finishCheck("/dev/slow", big, openSheet = true, requiredBytes = null)
        assertEquals("/dev/fast", state.confirming)
        assertEquals("the slow drive's card still shows its size", DriveCheck.Done(big), state.checks["/dev/slow"])
        // Nor by a permission answered late, with the sheet already open.
        state.startCheck("/dev/late", tapped = true)
        state.finishCheck("/dev/late", big, openSheet = true, requiredBytes = null)
        assertEquals("/dev/fast", state.confirming)
    }

    @Test
    fun anAnswerWithNoRequestDoesNothing() {
        val state = state()
        assertEquals(PermissionOutcome(read = null, openSheet = false), state.onPermissionAnswer("/dev/a", granted = true))
        assertFalse(state.askNow("/dev/a", inForeground = true))
        assertFalse(state.permissionDenied)
    }

    @Test
    fun aDriveUnpluggedWhileAskedDropsTheRequest() {
        val state = state()
        state.run(listOf("/dev/a"))
        state.keepOnly(emptySet())
        assertFalse(state.isWaitingOn("/dev/a"))
        assertFalse(state.askNow("/dev/a", inForeground = true))
        assertEquals(PermissionOutcome(read = null, openSheet = false), state.onPermissionAnswer("/dev/a", granted = true))
    }

    @Test
    fun theAutomaticRequestSurvivesARestore() {
        val state = state()
        state.run(listOf("/dev/a"))
        val saved = with(DriveStepState.Saver) { SaverScope { true }.save(state) }!!
        val restored = DriveStepState.Saver.restore(saved)!!
        assertTrue(restored.isWaitingOn("/dev/a"))
        // The answer to the request made before the restore is still the quiet, automatic kind.
        assertEquals(PermissionOutcome(read = null, openSheet = false), restored.onPermissionAnswer("/dev/a", granted = false))
        assertFalse(restored.permissionDenied)
        restored.runAutomatic(listOf("/dev/a"), { false }, true, { reads += it }, { asks += it })
        assertEquals("not asked again after the restore", listOf("/dev/a"), asks)
    }
}

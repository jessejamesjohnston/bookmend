package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.usb.bot.FirstContactPlan.PLAIN_THEN_BULK_ONLY_RESET
import com.merrimentlabs.bookmend.usb.bot.FirstContactPlan.PORT_RESET_FIRST
import com.merrimentlabs.bookmend.usb.bot.NoAnswer.SILENT
import com.merrimentlabs.bookmend.usb.bot.NoAnswer.UAS_SILENT_AFTER_RESET
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A port reset is made first, and only, on a drive the person selected that offers a UAS setting,
 * where the app can make one. Any other open (a read the app starts on its own, on plug-in or with
 * "Always allow", or a drive without a UAS setting) is never reset.
 */
class FirstContactPlanTest {

    @Test
    fun aDriveNotSelectedIsNeverReset() {
        for (uas in listOf(true, false)) for (can in listOf(true, false)) {
            assertEquals(PLAIN_THEN_BULK_ONLY_RESET, firstContactPlan(uas = uas, selected = false, canPortReset = can))
        }
    }

    @Test
    fun aDriveWithoutAUasSettingIsNeverReset() {
        assertEquals(PLAIN_THEN_BULK_ONLY_RESET, firstContactPlan(uas = false, selected = true, canPortReset = true))
    }

    @Test
    fun aSelectedUasDriveIsResetFirst() {
        assertEquals(PORT_RESET_FIRST, firstContactPlan(uas = true, selected = true, canPortReset = true))
    }

    @Test
    fun withoutTheNativeLibraryThereIsNoPortReset() {
        assertEquals(PLAIN_THEN_BULK_ONLY_RESET, firstContactPlan(uas = true, selected = true, canPortReset = false))
    }

    @Test
    fun aDriveThatNeverAnsweredIsToldWhatIsTrueForIt() {
        assertEquals(UAS_SILENT_AFTER_RESET, noAnswer(uas = true, plan = PORT_RESET_FIRST))
        assertEquals("no reset could be made", SILENT, noAnswer(uas = true, plan = PLAIN_THEN_BULK_ONLY_RESET))
        assertEquals(SILENT, noAnswer(uas = false, plan = PLAIN_THEN_BULK_ONLY_RESET))
    }

    @Test
    fun aRefusedResetFallsBackToThePlainPathBeforeAnythingElse() {
        assertEquals(
            listOf("port reset, then try", "first try", "reset, then try again"),
            firstContactSteps(PORT_RESET_FIRST).map { it.label },
        )
        assertEquals(listOf("first try", "reset, then try again"), firstContactSteps(PLAIN_THEN_BULK_ONLY_RESET).map { it.label })
    }
}

package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.screens.EveryWriteReturns
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.DriveStepState
import com.merrimentlabs.bookmend.ui.screens.IdentifyScreen
import com.merrimentlabs.bookmend.ui.screens.rememberDriveStepState
import com.merrimentlabs.bookmend.usb.DriveSize
import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What a person typed, chose or was told survives a rotation, a window resize
 * or the app being reclaimed in the background: each test goes through a real
 * save and restore of the instance state.
 */
@RunWith(RobolectricTestRunner::class)
class StateSurvivesTest {

    @get:Rule(order = 0) val writes = EveryWriteReturns()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val chromeOs = CatalogParser.chromeOs(CatalogFixtures.chromeOs, false)

    @Test
    fun identifysNoMatchSurvivesARestore() {
        val restore = StateRestorationTester(compose)
        restore.setContent { IdentifyScreen(CatalogState.Ready(chromeOs), { IdentifyResult.NoMatch(it.trim()) }, {}, {}, {}) }
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("NOPE")
        compose.onNodeWithText(s(R.string.identify_find)).performClick()

        restore.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(s(R.string.identify_no_match)).assertExists()
    }

    @Test
    fun identifysSeveralMatchesSurviveARestore() {
        val restore = StateRestorationTester(compose)
        restore.setContent { IdentifyScreen(CatalogState.Ready(chromeOs), { IdentifyResult.Several(listOf("One", "Two")) }, {}, {}, {}) }
        compose.onNode(hasText(s(R.string.identify_field))).performTextInput("TWIN")
        compose.onNodeWithText(s(R.string.identify_find)).performClick()

        restore.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(s(R.string.identify_several)).assertExists()
        compose.onNodeWithText("Two").assertExists()
    }

    @Test
    fun theDriveStepKeepsItsChecksAndTheOpenSheetThroughARestore() {
        val restore = StateRestorationTester(compose)
        lateinit var state: DriveStepState
        restore.setContent {
            state = rememberDriveStepState()
            val names = mapOf("/dev/a" to "SanDisk Ultra", "/dev/b" to "Kingston", "/dev/c" to "Busy drive", "/dev/d" to "Card reader")
            DrivePicker(
                drives = names.map { (id, name) -> DriveItem(id, name, state.checks[id] ?: DriveCheck.NotChecked) },
                requiredBytes = 8_000_000_000,
                targetName = "Acer Chromebook 514",
                eraseOnly = false,
                confirming = state.confirming,
                permissionDenied = state.permissionDenied,
                onSelect = {}, onConfirm = {}, onDismissConfirm = {}, onDismissDenied = {},
            )
        }
        compose.runOnIdle {
            state.checks["/dev/a"] = DriveCheck.Done(DriveSize.Known(64_000_000_000))
            state.checks["/dev/b"] = DriveCheck.Checking
            state.checks["/dev/c"] = DriveCheck.Done(DriveSize.Unusable("Another app is using it"))
            state.checks["/dev/d"] = DriveCheck.Done(DriveSize.Unknown)
            state.confirming = "/dev/a"
            state.askedByTap("/dev/b")
        }

        restore.emulateSavedInstanceStateRestore()

        compose.runOnIdle {
            assertEquals(DriveCheck.Done(DriveSize.Known(64_000_000_000)), state.checks["/dev/a"])
            assertEquals(DriveCheck.Done(DriveSize.Unusable("Another app is using it")), state.checks["/dev/c"])
            assertEquals(DriveCheck.Done(DriveSize.Unknown), state.checks["/dev/d"])
            assertEquals("/dev/a", state.confirming)
            assertTrue("a grant arriving after the restore still finds its drive", state.isWaitingOn("/dev/b"))
            assertFalse(state.permissionDenied)
        }
        compose.onNodeWithText(s(R.string.drive_confirm_title, "SanDisk Ultra (64 GB)")).assertExists()
    }

    @Test
    fun theStopQuestionKeepsItsAnswerThroughARestore() {
        val restore = StateRestorationTester(compose)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val stall = com.merrimentlabs.bookmend.usb.ImageSourceOpener { _, _ ->
            com.merrimentlabs.bookmend.usb.SourceResult.Ok(com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (done.get()) throw java.io.IOException("test over")
                    Thread.sleep(20); return 1
                }
            }, -1, isZip = false))
        }
        val device = org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.usb.UsbDevice::class.java)
        val request = FlashRequest(com.merrimentlabs.bookmend.usb.WriteGrant(device), com.merrimentlabs.bookmend.usb.ImageToWrite.LocalFile("content://test/r.bin"), null, null)
        restore.setContent {
            com.merrimentlabs.bookmend.ui.screens.FlashScreen({ request }, onFinish = {}, flasher = { app ->
                com.merrimentlabs.bookmend.usb.UsbFlasher(app, com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector(com.merrimentlabs.bookmend.usb.fake.FakeMassStorage(4096)), stall)
            })
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_cancel_and_reset)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).performClick()

        // Asked and not yet answered: the question survives a rotation.
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertExists()

        // Answered: it stays answered through the next one.
        compose.onNodeWithText(s(R.string.drive_cancel)).performClick()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
        done.set(true)
    }

    @Test
    fun aCheckInterruptedByARestoreCanBeStartedAgain() {
        val restore = StateRestorationTester(compose)
        lateinit var state: DriveStepState
        restore.setContent { state = rememberDriveStepState() }
        compose.runOnIdle {
            state.checks["/dev/b"] = DriveCheck.Checking
            state.permissionDenied = true
        }

        restore.emulateSavedInstanceStateRestore()

        compose.runOnIdle {
            // The check's coroutine ended with the old screen, so "checking" would never finish.
            assertTrue(state.checks["/dev/b"] == null || state.checks["/dev/b"] == DriveCheck.NotChecked)
            assertTrue(state.permissionDenied)
        }
    }
}

package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.screens.EraseViewModel
import com.merrimentlabs.bookmend.ui.screens.FlashViewModels
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.app.Application
import android.hardware.usb.UsbDevice
import android.os.Parcelable
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.io.Serializable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * The rule that guards every write: a drive is claimed only with a hold made
 * in this process, used once. Tested in both directions over every kind of
 * write (catalog image, image file, erase only): generated ways to reach a
 * write screen without a fresh hold, each of which must leave the drive
 * untouched, and the one way that must write.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WritesNeedAHoldTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val screens = FlashViewModels(app)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val dispatcher = UnconfinedTestDispatcher()
    private val repo = RecoveryRepository(
        CatalogFetcher { url -> mapOf(RecoveryRepository.GOOGLEBOOK_URL to CatalogFixtures.googlebook)[url] ?: throw IOException("offline") },
        dispatcher
    )

    @Before fun main() = Dispatchers.setMain(dispatcher)
    @After fun reset() {
        screens.leaveAll()
        Dispatchers.resetMain()
    }

    private enum class Kind { CATALOG, FILE, ERASE }

    /** One way to arrive at a write screen: what happened to the wizard before the screen took its grant. */
    private class Arrival(val name: String, val prepare: (wizard: WizardViewModel, saved: SavedStateHandle, hold: () -> Unit) -> WizardViewModel)

    private val refusedArrivals = listOf(
        Arrival("no hold at all") { wizard, _, _ -> wizard },
        Arrival("a hold, then Android ended the process") { _, saved, hold ->
            hold()
            WizardViewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }), repo)
        },
        Arrival("a hold already used by an earlier screen") { wizard, _, hold ->
            hold()
            wizard.takeFlashRequest()
            wizard.takeEraseGrant()
            wizard
        },
        Arrival("a hold, then Back to start") { wizard, _, hold ->
            hold()
            wizard.reset()
            wizard
        },
    )

    private val freshHold = Arrival("a hold just made") { wizard, _, hold -> hold(); wizard }

    private fun choose(wizard: WizardViewModel, kind: Kind) {
        when (kind) {
            Kind.CATALOG -> {
                wizard.chooseFamily(DeviceFamily.GOOGLEBOOK)
                wizard.chooseImage((wizard.catalog.value as CatalogState.Ready).images.first())
            }
            Kind.FILE -> wizard.chooseLocalImage("content://files/image.bin")
            Kind.ERASE -> Unit
        }
    }

    /** Arrives at the write screen for [kind] by [arrival], starts it, and returns how often the drive was claimed. */
    private fun claimsAfter(kind: Kind, arrival: Arrival): Int {
        val saved = SavedStateHandle()
        val first = WizardViewModel(saved, repo).also { choose(it, kind) }
        val wizard = arrival.prepare(first, saved) { first.holdConfirmed(WriteGrant(device)) }
        val connector = FakeDriveConnector(FakeMassStorage(65_536))
        val flasher = UsbFlasher(app, connector, BytesSource(diskImage(100_000), isZip = false))
        runBlocking {
            withTimeout(10_000) {
                if (kind == Kind.ERASE) {
                    val vm = EraseViewModel(app, wizard.takeEraseGrant(), flasher).apply { start() }
                    vm.uiState.first { it.isFinished || it.isInterrupted }
                } else {
                    val vm = screens.make(wizard.takeFlashRequest(), flasher).apply { start() }
                    vm.uiState.first { it.isFinished || it.isInterrupted }
                }
            }
        }
        return connector.connects
    }

    @Test
    fun noWriteStartsWithoutAFreshHold() {
        for (kind in Kind.entries) for (arrival in refusedArrivals) {
            assertEquals("$kind after ${arrival.name}", 0, claimsAfter(kind, arrival))
        }
    }

    @Test
    fun aFreshHoldStartsExactlyOneWrite() {
        for (kind in Kind.entries) {
            assertEquals("$kind after ${freshHold.name}", 1, claimsAfter(kind, freshHold))
        }
    }

    @Test
    fun aHoldBeforeThereIsAnythingToWriteGrantsNothing() {
        // A restored catalog choice isn't found again until the catalog loads; a hold before then
        // must not leave a grant behind for a later write screen.
        val offline = RecoveryRepository(CatalogFetcher { throw IOException("offline") }, dispatcher)
        val saved = SavedStateHandle(mapOf(WizardViewModel.KEY_FAMILY to "GOOGLEBOOK", WizardViewModel.KEY_IMAGE to "https://dl.google.com/g.zip"))
        val wizard = WizardViewModel(saved, offline)
        assertFalse(wizard.confirmWrite(WriteGrant(device)))
        assertEquals(null, wizard.takeFlashRequest())
        assertEquals(null, wizard.takeEraseGrant())

        wizard.chooseLocalImage("content://files/image.bin")
        assertTrue(wizard.confirmWrite(WriteGrant(device)))
        assertTrue(wizard.takeFlashRequest() != null)
    }

    @Test
    fun anEraseHoldIsTakenOnceAndLeavesNothingForAWrite() {
        val wizard = WizardViewModel(SavedStateHandle(), repo).apply { chooseLocalImage("content://files/image.bin") }
        wizard.holdConfirmed(WriteGrant(device))
        assertTrue("the erase screen takes the hold", wizard.takeEraseGrant() != null)
        assertEquals("a second erase screen finds none", null, wizard.takeEraseGrant())
        assertEquals("nor does a write screen", null, wizard.takeFlashRequest())
    }

    @Test
    fun aGrantCannotBeSavedOrCarriedAcrossAProcess() {
        val grant = WriteGrant(device)
        assertFalse(Parcelable::class.java.isAssignableFrom(WriteGrant::class.java))
        assertFalse(Serializable::class.java.isAssignableFrom(WriteGrant::class.java))
        assertThrows(IllegalArgumentException::class.java) { SavedStateHandle()["grant"] = grant }
        val wizard = WizardViewModel(SavedStateHandle(), repo).apply { chooseLocalImage("content://files/image.bin") }
        wizard.holdConfirmed(grant)
        assertTrue("one hold gives one request", wizard.takeFlashRequest() != null)
        assertEquals(null, wizard.takeFlashRequest())
    }
}

package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.WriteGrant
import android.hardware.usb.UsbDevice
import androidx.lifecycle.SavedStateHandle
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WizardViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val bodies = mutableMapOf(
        RecoveryRepository.CHROMEOS_URL to CatalogFixtures.chromeOs,
        RecoveryRepository.FLEX_URL to CatalogFixtures.flex,
        RecoveryRepository.GOOGLEBOOK_URL to CatalogFixtures.googlebook,
    )
    private val repo = RecoveryRepository(CatalogFetcher { bodies[it] ?: throw IOException("offline") }, dispatcher)
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)

    @Before fun main() = Dispatchers.setMain(dispatcher)
    @After fun reset() = Dispatchers.resetMain()

    private fun vm(saved: SavedStateHandle = SavedStateHandle()) = WizardViewModel(saved, repo)

    @Test
    fun choosingAFamilyLoadsItsCatalog() {
        val vm = vm()
        assertNull(vm.family.value)
        vm.chooseFamily(DeviceFamily.GOOGLEBOOK)

        assertEquals(DeviceFamily.GOOGLEBOOK, vm.family.value)
        assertEquals(2, (vm.catalog.value as CatalogState.Ready).images.size)
    }

    @Test
    fun anUnreachableCatalogCanBeRetried() {
        bodies.clear()
        val vm = vm()
        vm.chooseFamily(DeviceFamily.GOOGLEBOOK)
        assertEquals(CatalogState.Unavailable, vm.catalog.value)

        bodies[RecoveryRepository.GOOGLEBOOK_URL] = CatalogFixtures.googlebook
        vm.retryCatalog()
        assertTrue(vm.catalog.value is CatalogState.Ready)
    }

    @Test
    fun hardwareIdsResolveToOneSeveralOrNone() {
        val vm = vm().apply { chooseFamily(DeviceFamily.CHROMEBOOK) }
        assertEquals(IdentifyResult.Match("Acer Chromebook 514 (CB514-2H, CB514-2HT)"), vm.identify("spherion x"))
        assertEquals(IdentifyResult.NoMatch("ZZZ"), vm.identify(" ZZZ "))

        val many = vm.catalog.value as CatalogState.Ready
        assertTrue(many.images.isNotEmpty())
    }

    @Test
    fun severalMatchesAreListed() {
        bodies[RecoveryRepository.CHROMEOS_URL] = """
            [{"name":"One","manufacturer":"A","hwidmatch":"^TWIN.*","url":"https://dl.google.com/1.zip"},
             {"name":"Two","manufacturer":"A","hwidmatch":"^TWIN.*","url":"https://dl.google.com/2.zip"}]
        """.trimIndent()
        val vm = vm().apply { chooseFamily(DeviceFamily.CHROMEBOOK) }
        assertEquals(IdentifyResult.Several(listOf("One", "Two")), vm.identify("TWIN-A"))
    }

    @Test
    fun aCatalogChoiceBecomesAFlashRequestWithItsChecksum() {
        val vm = vm().apply { chooseFamily(DeviceFamily.GOOGLEBOOK) }
        val hp = (vm.catalog.value as CatalogState.Ready).images.first { it.manufacturer == "HP" }
        vm.chooseImage(hp)
        assertNull("no hold yet", vm.takeFlashRequest())

        vm.holdConfirmed(WriteGrant(device))
        val request = vm.takeFlashRequest()!!

        assertEquals(ImageToWrite.Download(hp.url, ExpectedDigest.md5("b611bc540e60288a199ae01e2ed17949"), 19230966272L), request.image)
        assertEquals(DeviceFamily.GOOGLEBOOK, request.family)
        assertEquals("HP Googlebook 14", request.modelName)
    }

    @Test
    fun aFlexInstallerCarriesNoFamilySoNoChromebookKeyGuideFollowsIt() {
        // Flex goes onto a PC or a Mac, which has no Esc and Refresh keys and no recovery screen.
        val vm = vm().apply { chooseFamily(DeviceFamily.CHROMEBOOK) }
        val flex = (vm.catalog.value as CatalogState.Ready).images.single { it.isFlex }
        vm.chooseImage(flex)
        vm.holdConfirmed(WriteGrant(device))
        val request = vm.takeFlashRequest()!!

        assertTrue("still a checked download", request.image is ImageToWrite.Download)
        assertNull(request.family)
        assertEquals("ChromeOS Flex", request.modelName)
    }

    @Test
    fun aChromebookImageKeepsItsFamilyForTheGuide() {
        val vm = vm().apply { chooseFamily(DeviceFamily.CHROMEBOOK) }
        val chromebook = (vm.catalog.value as CatalogState.Ready).images.first { !it.isFlex && it.canBeChecked }
        vm.chooseImage(chromebook)
        vm.holdConfirmed(WriteGrant(device))
        assertEquals(DeviceFamily.CHROMEBOOK, vm.takeFlashRequest()!!.family)
    }

    @Test
    fun aLocalFileFlashesWithoutAChecksum() {
        val vm = vm().apply { chooseLocalImage("content://files/image.bin"); holdConfirmed(WriteGrant(device)) }
        val request = vm.takeFlashRequest()!!
        assertEquals(ImageToWrite.LocalFile("content://files/image.bin"), request.image)
    }

    @Test
    fun choicesSurviveProcessDeath() {
        val saved = SavedStateHandle()
        val first = vm(saved).apply { chooseFamily(DeviceFamily.CHROMEBOOK) }
        val pick = (first.catalog.value as CatalogState.Ready).images.first { it.channel == "BETA" }
        first.chooseImage(pick)

        val revived = vm(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertEquals(DeviceFamily.CHROMEBOOK, revived.family.value)
        assertEquals(pick, revived.image.value)
    }

    @Test
    fun switchingFamiliesForgetsTheImage() {
        val vm = vm().apply { chooseFamily(DeviceFamily.CHROMEBOOK) }
        vm.chooseImage((vm.catalog.value as CatalogState.Ready).images.first())
        vm.chooseFamily(DeviceFamily.GOOGLEBOOK)
        assertNull(vm.image.value)
    }

    @Test
    fun resetClearsChoicesButKeepsTheFamily() {
        val vm = vm().apply { chooseFamily(DeviceFamily.GOOGLEBOOK) }
        vm.chooseImage((vm.catalog.value as CatalogState.Ready).images.first())
        vm.holdConfirmed(WriteGrant(device))
        vm.reset()
        assertNull(vm.image.value)
        assertNull("starting over forgets the hold", vm.takeFlashRequest())
        assertEquals(DeviceFamily.GOOGLEBOOK, vm.family.value)
    }

    @Test
    fun aHandedOffChoiceLandsOnTheSameModel() {
        val sender = vm().apply { chooseFamily(DeviceFamily.GOOGLEBOOK) }
        val hp = (sender.catalog.value as CatalogState.Ready).images.first { it.manufacturer == "HP" }
        sender.chooseImage(hp)
        val extras = sender.handoffExtras()

        val receiver = vm()
        assertTrue(receiver.restoreHandoff(extras.getString(WizardViewModel.KEY_FAMILY), extras.getString(WizardViewModel.KEY_IMAGE)))
        assertEquals(hp, receiver.image.value)
        assertEquals(Route.Models.withQuery("HP Googlebook 14"), receiver.handoffRoute.value)
        receiver.handoffShown()
        assertNull(receiver.handoffRoute.value)
    }

    @Test
    fun aHandoffWithoutAFamilyIsIgnored() {
        val vm = vm()
        assertEquals(false, vm.restoreHandoff(null, null))
        assertEquals(false, vm.restoreHandoff("TOASTER", null))
        assertNull(vm.handoffRoute.value)
    }

    @Test
    fun aFamilyOnlyHandoffOpensTheBrowser() {
        val vm = vm()
        vm.restoreHandoff("CHROMEBOOK", null)
        assertEquals(Route.Models.withQuery(), vm.handoffRoute.value)
    }

    @Test
    fun aHandoffThatFailedToLoadNeverRedirectsALaterChoice() {
        for (start in listOf<WizardViewModel.() -> Unit>({ chooseFamily(DeviceFamily.CHROMEBOOK) }, { reset(); retryCatalog() }, { chooseLocalImage("content://files/image.bin"); retryCatalog() })) {
            val served = bodies.toMap()
            bodies.clear()
            val vm = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { bodies[it] ?: throw IOException("offline") }, dispatcher))
            vm.restoreHandoff("GOOGLEBOOK", null)
            assertEquals(CatalogState.Unavailable, vm.catalog.value)
            bodies += served
            vm.start()
            assertTrue(vm.catalog.value is CatalogState.Ready)
            assertNull(vm.handoffRoute.value)
        }
    }

    @Test
    fun aHandoffThatLoadsOnTryAgainStillOpensItsModel() {
        val served = bodies.toMap()
        bodies.clear()
        val vm = vm()
        vm.restoreHandoff("GOOGLEBOOK", null)
        bodies += served
        vm.retryCatalog()
        assertEquals(Route.Models.withQuery(), vm.handoffRoute.value)
    }
}

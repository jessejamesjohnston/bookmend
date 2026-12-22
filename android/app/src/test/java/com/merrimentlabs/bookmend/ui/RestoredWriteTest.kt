package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.screens.EveryWriteReturns
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

/**
 * Android can end Bookmend's process while it sits in the background and later
 * rebuild the screen the person left, write screen included. A rebuilt write or
 * erase screen must never touch the drive on its own: the permission to write
 * comes from the hold, and a restored process has not seen one. A rotation, by
 * contrast, keeps the one write that is running.
 */
@RunWith(RobolectricTestRunner::class)
class RestoredWriteTest {

    @get:Rule(order = 0) val writes = EveryWriteReturns()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = context.getString(id)

    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }

    // The catalog loads at once, the way a cached catalog would after a restore.
    private val repo = RecoveryRepository(
        CatalogFetcher { url -> mapOf(RecoveryRepository.GOOGLEBOOK_URL to CatalogFixtures.googlebook)[url] ?: throw IOException("offline") },
        Dispatchers.Unconfined
    )

    private val processes = mutableListOf<ViewModelStoreOwner>()

    private fun freshProcess() = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }.also { processes += it }

    /** A process that died took its view models with it; here they are cleared, or they would go on listening for unplugs. */
    @After fun endTheProcesses() = processes.forEach { it.viewModelStore.clear() }

    /** Everything a process keeps across its own death: the saved state, copied as Android would. */
    private fun SavedStateHandle.afterProcessDeath() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    /** What a person can be writing when Android closes the app. */
    private enum class Kind { CATALOG, FILE, ERASE }

    /**
     * Runs one write or erase of [kind] to the end after a hold, then lets
     * Android end the process and rebuild the screen. Returns how many times
     * the drive was claimed in all.
     */
    private fun writeThenRestore(kind: Kind): Int {
        val connector = FakeDriveConnector(FakeMassStorage(65_536))
        val source = BytesSource(diskImage(200_000), isZip = false)
        val saved = SavedStateHandle()
        // Plain variables: the restore below rebuilds the content and reads them afresh.
        var wizard = WizardViewModel(saved, repo)
        var process = freshProcess()
        lateinit var nav: NavHostController
        val restore = StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides process) {
                nav = rememberNavController()
                BookmendTheme {
                    Surface { RecoveryApp(wizard = wizard, navController = nav, flasher = { app -> UsbFlasher(app, connector, source) }) }
                }
            }
        }

        compose.runOnUiThread {
            when (kind) {
                Kind.CATALOG -> {
                    wizard.chooseFamily(DeviceFamily.GOOGLEBOOK)
                    wizard.chooseImage((wizard.catalog.value as CatalogState.Ready).images.first())
                }
                Kind.FILE -> wizard.chooseLocalImage("content://files/image.bin")
                Kind.ERASE -> Unit
            }
            wizard.holdConfirmed(WriteGrant(device))
            if (kind == Kind.ERASE) {
                nav.navigate(Route.EraseDrive.pattern); nav.navigate(Route.EraseFlash.pattern)
            } else {
                nav.navigate(Route.Drive.pattern); nav.navigate(Route.Flash.pattern)
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("the hold starts one $kind", 1, connector.connects)

        // The process dies in the background and the person comes back from Recents.
        wizard = WizardViewModel(saved.afterProcessDeath(), repo)
        process = freshProcess()
        restore.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()

        compose.onNodeWithText(s(if (kind == Kind.ERASE) R.string.interrupted_body_erase else R.string.interrupted_body_write)).assertExists()
        return connector.connects
    }

    @Test
    fun aRestoredCatalogWriteWritesNothing() = assertEquals(1, writeThenRestore(Kind.CATALOG))

    @Test
    fun aRestoredImageFileWriteWritesNothing() = assertEquals(1, writeThenRestore(Kind.FILE))

    @Test
    fun aRestoredEraseErasesNothing() = assertEquals(1, writeThenRestore(Kind.ERASE))

    @Test
    fun aRotationKeepsTheOneWriteThatIsRunning() {
        val connector = FakeDriveConnector(FakeMassStorage(65_536))
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        lateinit var nav: NavHostController
        val restore = StateRestorationTester(compose)
        restore.setContent {
            nav = rememberNavController()
            BookmendTheme {
                Surface { RecoveryApp(wizard = wizard, navController = nav, flasher = { app -> UsbFlasher(app, connector, BytesSource(diskImage(400_000), false)) }) }
            }
        }
        compose.runOnUiThread {
            wizard.chooseLocalImage("content://files/image.bin")
            wizard.holdConfirmed(WriteGrant(device))
            nav.navigate(Route.Drive.pattern); nav.navigate(Route.Flash.pattern)
        }

        // A configuration change: the instance state is saved and restored, the view models live on.
        restore.emulateSavedInstanceStateRestore()

        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.interrupted_title)).assertDoesNotExist()
        assertEquals(1, connector.connects)
    }
}

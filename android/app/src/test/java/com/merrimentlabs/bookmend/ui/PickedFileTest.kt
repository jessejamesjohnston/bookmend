package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * "Use an image file" checks the file before the drive step: a file that
 * isn't a recovery image is refused on the welcome screen with what the app
 * expects, and a recovery image goes on to the drive step.
 */
@RunWith(RobolectricTestRunner::class)
class PickedFileTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    /** A document provider standing in for the system picker's files, each with the size it reports. */
    class Picks : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any>(uri.lastPathSegment!!, sizes.getValue(uri.lastPathSegment!!)))
            }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            // A slow provider (a cloud file, say): opening waits until the test lets it.
            if (uri.lastPathSegment in slow) gate.await(20, java.util.concurrent.TimeUnit.SECONDS)
            return ParcelFileDescriptor.open(files.getValue(uri.lastPathSegment!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

        companion object {
            val files = mutableMapOf<String, File>()
            val sizes = mutableMapOf<String, Long>()
            val slow = mutableSetOf<String>()
            var gate = java.util.concurrent.CountDownLatch(0)
        }
    }

    private fun offer(name: String, bytes: ByteArray, reportedSize: Long = bytes.size.toLong()): Uri {
        Picks.files[name] = File.createTempFile("pick", ".tmp").apply { writeBytes(bytes); deleteOnExit() }
        Picks.sizes[name] = reportedSize
        return Uri.parse("content://picks.test/$name")
    }

    @org.junit.After
    fun release() {
        Picks.gate.countDown()
        Picks.slow.clear()
    }

    @Before
    fun provider() {
        Robolectric.setupContentProvider(Picks::class.java, "picks.test")
    }

    private fun pickerOwner(picked: Uri): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, picked)
            }
        }
        return object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
    }

    private fun slowRecoveryZip(): Uri {
        val uri = offer("cloud-recovery.zip", zipOf("android-desktop_signed_recovery_image.bin" to diskImage(64 * 1024)))
        Picks.slow += "cloud-recovery.zip"
        Picks.gate = java.util.concurrent.CountDownLatch(1)
        return uri
    }

    private val repo = RecoveryRepository(
        CatalogFetcher { url -> mapOf(RecoveryRepository.GOOGLEBOOK_URL to com.merrimentlabs.bookmend.data.CatalogFixtures.googlebook)[url] ?: throw IOException("offline") },
        Dispatchers.Unconfined
    )

    @Test
    fun aLateResultNeverMovesThePersonOffWhereTheyWent() {
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickerOwner(slowRecoveryZip())) {
                BookmendTheme { Surface { RecoveryApp(wizard = wizard) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
        waitFor(s(R.string.welcome_checking_file))
        // The person moves on and chooses a catalog model while the file is still being read.
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        compose.onNodeWithText(s(R.string.family_googlebook)).performClick()
        waitFor("HP Googlebook 14")
        compose.onNodeWithText("HP Googlebook 14").performClick()
        compose.onNodeWithText(s(R.string.models_select_version)).performClick()
        waitFor(s(R.string.drive_title))
        val chosen = wizard.image.value

        Picks.gate.countDown()
        Thread.sleep(500)
        compose.waitForIdle()

        assertEquals("the catalog choice stands", chosen, wizard.image.value)
        assertEquals(null, wizard.localImage.value)
        compose.onNodeWithText(s(R.string.drive_requirement, "19.3 GB", "32 GB")).assertExists()
    }

    @Test
    fun aCheckLeftBehindDoesNotActWhenThePersonComesBack() {
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickerOwner(slowRecoveryZip())) {
                BookmendTheme { Surface { RecoveryApp(wizard = wizard) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
        waitFor(s(R.string.welcome_checking_file))
        // Away and straight back: the check was the old visit's and ended when the person left.
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        waitFor(s(R.string.family_title))
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(s(R.string.welcome_title))

        Picks.gate.countDown()
        Thread.sleep(500)
        compose.waitForIdle()

        compose.onNodeWithText(s(R.string.welcome_title)).assertExists()
        assertEquals(0, compose.onAllNodesWithText(s(R.string.drive_title)).fetchSemanticsNodes().size)
        compose.onNodeWithText(s(R.string.welcome_checking_file)).assertDoesNotExist()
    }

    /** A picker that hands its result back only when the test says, as a slow system picker can. */
    private class LatePicker(private val picked: Uri) : ActivityResultRegistryOwner {
        private var pending: Int? = null
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                pending = requestCode
            }
        }
        fun deliver() = activityResultRegistry.dispatchResult(checkNotNull(pending), picked)
    }

    /**
     * Picks a recovery file, leaves the welcome screen before the picker answers, lets the answer
     * arrive, then comes back to the welcome screen by [comeBack]. Returns the wizard.
     */
    private fun pickThenLeave(comeBack: (androidx.navigation.NavHostController, WizardViewModel) -> Unit): WizardViewModel {
        // comeBack runs on the test thread; it does its own UI-thread work and clicks.
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        val picker = LatePicker(offer("late.zip", zipOf("android-desktop_signed_recovery_image.bin" to diskImage(64 * 1024))))
        lateinit var nav: androidx.navigation.NavHostController
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                nav = androidx.navigation.compose.rememberNavController()
                BookmendTheme { Surface { RecoveryApp(wizard = wizard, navController = nav) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
        compose.onNodeWithText(s(R.string.welcome_start)).performClick()
        waitFor(s(R.string.family_title))

        compose.runOnUiThread { picker.deliver() }
        Thread.sleep(500)
        compose.waitForIdle()
        comeBack(nav, wizard)
        waitFor(s(R.string.welcome_title))
        Thread.sleep(300)
        compose.waitForIdle()
        return wizard
    }

    private fun assertStillOnWelcome(wizard: WizardViewModel) {
        compose.onNodeWithText(s(R.string.welcome_title)).assertExists()
        assertEquals(0, compose.onAllNodesWithText(s(R.string.drive_title)).fetchSemanticsNodes().size)
        assertEquals(null, wizard.localImage.value)
    }

    @Test
    fun aPickerAnswerAfterLeavingIsDroppedWhenThePersonComesBackByBack() {
        val wizard = pickThenLeave { _, _ -> compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } }
        assertStillOnWelcome(wizard)
    }

    @Test
    fun aPickerAnswerStillCountsAfterAndroidRebuiltTheWelcomeScreen() {
        // Android may end the process while the system picker covers the app; the person never left the welcome screen.
        val saved = SavedStateHandle()
        var wizard = WizardViewModel(saved, repo)
        var process: androidx.lifecycle.ViewModelStoreOwner = object : androidx.lifecycle.ViewModelStoreOwner { override val viewModelStore = androidx.lifecycle.ViewModelStore() }
        val picker = LatePicker(offer("rebuilt.zip", zipOf("android-desktop_signed_recovery_image.bin" to diskImage(64 * 1024))))
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker, androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides process) {
                BookmendTheme { Surface { RecoveryApp(wizard = wizard) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()

        wizard = WizardViewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }), repo)
        process = object : androidx.lifecycle.ViewModelStoreOwner { override val viewModelStore = androidx.lifecycle.ViewModelStore() }
        restore.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.runOnUiThread { picker.deliver() }

        waitFor(s(R.string.drive_title))
    }

    @Test
    fun aPickerAnswerAfterLeavingIsDroppedWhenThePersonStartsOver() {
        // What "Back to start" does from any screen: start over (reset) and pop to the welcome screen.
        val wizard = pickThenLeave { nav, w -> compose.runOnUiThread { w.reset(); nav.popBackStack(Route.Welcome.pattern, inclusive = false) } }
        assertStillOnWelcome(wizard)
    }

    @Test
    fun aCheckRunningThroughARotationStillFinishes() {
        val wizard = WizardViewModel(SavedStateHandle(), repo)
        val owner = pickerOwner(slowRecoveryZip())
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                BookmendTheme { Surface { RecoveryApp(wizard = wizard) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
        waitFor(s(R.string.welcome_checking_file))

        restore.emulateSavedInstanceStateRestore()
        Picks.gate.countDown()

        waitFor(s(R.string.drive_title))
    }

    @Test
    fun aCheckCutOffByProcessDeathIsNeverShownAsRunning() {
        val saved = SavedStateHandle()
        var wizard = WizardViewModel(saved, repo)
        var process: androidx.lifecycle.ViewModelStoreOwner = object : androidx.lifecycle.ViewModelStoreOwner { override val viewModelStore = androidx.lifecycle.ViewModelStore() }
        val owner = pickerOwner(slowRecoveryZip())
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides process) {
                BookmendTheme { Surface { RecoveryApp(wizard = wizard) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
        waitFor(s(R.string.welcome_checking_file))

        wizard = WizardViewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }), repo)
        process = object : androidx.lifecycle.ViewModelStoreOwner { override val viewModelStore = androidx.lifecycle.ViewModelStore() }
        restore.emulateSavedInstanceStateRestore()
        Picks.gate.countDown()
        Thread.sleep(300)
        compose.waitForIdle()

        compose.onNodeWithText(s(R.string.welcome_title)).assertExists()
        compose.onNodeWithText(s(R.string.welcome_checking_file)).assertDoesNotExist()
    }

    /** Shows the app with a picker that hands back [picked]. */
    private fun showPicking(picked: Uri) {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, picked)
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { throw IOException("offline") }, Dispatchers.Unconfined))
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                BookmendTheme { Surface { RecoveryApp(wizard = wizard) } }
            }
        }
        compose.onNodeWithText(s(R.string.menu_use_file)).performClick()
    }

    private fun waitFor(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun anXmlFileIsRefusedWhereItWasPicked() {
        showPicking(offer("AndroidManifest.xml", ("<?xml version=\"1.0\"?><manifest/>" + " ".repeat(4000)).toByteArray()))
        waitFor(s(R.string.error_not_recovery_image))
        compose.onNodeWithText(s(R.string.welcome_title)).assertExists()
        assertEquals(0, compose.onAllNodesWithText(s(R.string.drive_title)).fetchSemanticsNodes().size)
    }

    /** Picks a file that isn't a recovery image, in the whole app, and checks its refusal can be seen. */
    private fun theRefusalIsInView() {
        showPicking(offer("AndroidManifest.xml", ("<?xml version=\"1.0\"?><manifest/>" + " ".repeat(4000)).toByteArray()))
        waitFor(s(R.string.error_not_recovery_image))
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.error_not_recovery_image)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.welcome_start)).assertIsDisplayed()
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h640dp")
    fun theRefusalCanBeSeenOnASmallPhone() = theRefusalIsInView()

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h780dp")
    fun theRefusalCanBeSeenOnAnOrdinaryPhone() = theRefusalIsInView()

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w1280dp-h800dp")
    fun theRefusalCanBeSeenInALaptopWindow() = theRefusalIsInView()

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h640dp", fontScale = 2.0f)
    fun theRefusalCanBeSeenOnASmallPhoneAtTwiceTheFontSize() = theRefusalIsInView()

    @Test
    fun aZipWithoutAnImageIsRefused() {
        showPicking(offer("photos.zip", zipOf("photo.jpg" to ByteArray(2000))))
        waitFor(s(R.string.error_invalid_zip))
    }

    @Test
    fun aRecoveryZipGoesOnToTheDriveStep() {
        showPicking(offer("recovery.zip", zipOf("android-desktop_signed_recovery_image.bin" to diskImage(64 * 1024))))
        waitFor(s(R.string.drive_title))
    }

    @Test
    fun aRawRecoveryImageGoesOnToTheDriveStep() {
        showPicking(offer("chromeos.bin", diskImage(64 * 1024), reportedSize = 2_538_799_104L))
        waitFor(s(R.string.drive_title))
    }
}

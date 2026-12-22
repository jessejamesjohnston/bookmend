package com.merrimentlabs.bookmend.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.WriteRecord
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A write that ended with nobody told is told when the app is opened: once, and with the way to erase the drive. */
@RunWith(RobolectricTestRunner::class)
class LeftWriteNoticeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val record = WriteRecord(context)
    private fun s(id: Int) = context.getString(id)
    private val words = "Stopped. The drive may be partly written. Erase it before using it."
    private lateinit var nav: NavHostController

    private fun openTheApp() {
        val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { throw IOException("offline") }, Dispatchers.Unconfined))
        compose.setContent {
            nav = rememberNavController()
            BookmendTheme { Surface { RecoveryApp(wizard = wizard, navController = nav) } }
        }
        compose.waitForIdle()
    }

    private fun theNotice() = compose.onNodeWithText(words)

    @Test
    fun anAppThatDiedMidWriteSaysSoWhenItIsOpenedAndOnlyOnce() {
        record.note("a write", words)
        openTheApp()
        theNotice().assertExists()
        compose.onNodeWithText(s(R.string.notif_error_title)).assertExists()
        compose.onNodeWithText(s(R.string.action_ok)).assertIsFocused().performClick()
        theNotice().assertDoesNotExist()
        assertEquals("nothing is left to say next time", emptyMap<String, String>(), record.untold())
    }

    @Test
    fun itLeadsToTheEraseAndBackFromThereIsTheStart() {
        record.note("a write", words)
        openTheApp()
        compose.onNodeWithText(s(R.string.menu_erase_drive)).performClick()
        compose.waitForIdle()
        assertEquals(Route.EraseDrive.pattern, nav.currentDestination?.route)
        theNotice().assertDoesNotExist()
        compose.runOnUiThread { nav.popBackStack() }
        compose.waitForIdle()
        assertEquals(Route.Welcome.pattern, nav.currentDestination?.route)
    }

    @Test
    fun escapeClosesItForGood() {
        record.note("a write", words)
        openTheApp()
        compose.onNodeWithText(s(R.string.action_ok)).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        theNotice().assertDoesNotExist()
        assertEquals(emptyMap<String, String>(), record.untold())
    }

    @Test
    fun aLeftWriteThatReturnsWhileTheAppIsOpenAgainIsToldThen() {
        openTheApp()
        theNotice().assertDoesNotExist()
        // The same words were already stored when the write began.
        record.note("a write", words)
        compose.runOnUiThread { record.leave("a write", words) }
        compose.waitForIdle()
        theNotice().assertExists()
    }

    @Test
    fun nothingToldShowsNothing() {
        openTheApp()
        compose.onNodeWithText(s(R.string.notif_error_title)).assertDoesNotExist()
    }

    @Test
    fun aRebuiltWriteScreenSaysItItself() {
        // Android closed the app and rebuilt it on the write screen, whose own notice says the drive may be partly written.
        record.note("a write", words)
        openTheAppOn(Route.Flash)
        compose.onNodeWithText(s(R.string.interrupted_body_write)).assertExists()
        theNotice().assertDoesNotExist()
        compose.onNodeWithText(s(R.string.action_back_to_home)).performClick()
        compose.waitForIdle()
        theNotice().assertDoesNotExist()
    }

    private fun openTheAppOn(route: Route) {
        val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { throw IOException("offline") }, Dispatchers.Unconfined))
        compose.setContent {
            nav = rememberNavController()
            BookmendTheme { Surface { RecoveryApp(wizard = wizard, navController = nav) } }
        }
        compose.runOnUiThread { nav.navigate(route.pattern) }
        compose.waitForIdle()
    }
}

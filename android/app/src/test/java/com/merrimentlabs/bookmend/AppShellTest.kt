package com.merrimentlabs.bookmend

import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogFixtures
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.WizardViewModel
import com.merrimentlabs.bookmend.usb.KeepAliveService
import android.app.Notification
import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The activity: splash, theme, the wizard, and a Continue On arrival. */
@RunWith(RobolectricTestRunner::class)
class AppShellTest {

    @get:Rule val compose = createEmptyComposeRule()
    private val original = RecoveryRepository.instance
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun offlineCatalog() {
        RecoveryRepository.instance = RecoveryRepository(
            CatalogFetcher { url -> mapOf(RecoveryRepository.GOOGLEBOOK_URL to CatalogFixtures.googlebook)[url] ?: throw IOException("offline") },
            Dispatchers.Unconfined
        )
    }

    @After fun restore() { RecoveryRepository.instance = original }

    @Test
    fun opensOnWelcome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText(context.getString(R.string.welcome_title)).assertExists()
        }
    }

    @Test
    fun escapeGoesBackAStepAndDoesNothingOnTheFirstScreen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun escape() = scenario.onActivity { activity ->
                activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ESCAPE))
                activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ESCAPE))
            }
            compose.onNodeWithText(context.getString(R.string.welcome_start)).performClick()
            compose.onNodeWithText(context.getString(R.string.family_title)).assertExists()
            escape()
            compose.onNodeWithText(context.getString(R.string.welcome_title)).assertExists()
            escape()
            compose.onNodeWithText(context.getString(R.string.welcome_title)).assertExists()
            scenario.onActivity { assertEquals(false, it.isFinishing) }
        }
    }

    @Test
    fun ctrlCommaOpensSettings() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val meta = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
                activity.onKeyDown(android.view.KeyEvent.KEYCODE_COMMA, android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_COMMA, 0, meta))
            }
            compose.onNodeWithText(context.getString(R.string.about_section)).assertExists()
        }
    }

    @Test
    fun aHandedOffChoiceOpensOnTheSameModel() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(WizardViewModel.KEY_FAMILY, "GOOGLEBOOK")
            .putExtra(WizardViewModel.KEY_IMAGE, "https://dl.google.com/q.zip")
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("HP Googlebook 14").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test
    fun aHandoffMidWriteIsIgnored() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        // Pretend the wizard is writing a drive, as RecoveryApp reports it.
        val field = MainActivity::class.java.getDeclaredField("currentRoute").apply { isAccessible = true }
        field.set(activity, com.merrimentlabs.bookmend.ui.Route.Flash)
        controller.newIntent(Intent(context, MainActivity::class.java).putExtra(WizardViewModel.KEY_FAMILY, "GOOGLEBOOK"))
        val wizard = androidx.lifecycle.ViewModelProvider(activity)[WizardViewModel::class.java]
        assertEquals(null, wizard.family.value)
        controller.pause().stop().destroy()
    }

    @Test
    fun aHandoffCanArriveWhileOpen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.newIntent(Intent(context, MainActivity::class.java).putExtra(WizardViewModel.KEY_FAMILY, "GOOGLEBOOK"))
        val wizard = androidx.lifecycle.ViewModelProvider(controller.get())[WizardViewModel::class.java]
        assertEquals("not busy, so the handoff is taken", com.merrimentlabs.bookmend.data.DeviceFamily.GOOGLEBOOK, wizard.family.value)
        controller.newIntent(Intent(context, MainActivity::class.java))
        controller.pause().stop().destroy()
    }

    @Test
    fun aChoiceFromAnotherDeviceIsPassedOnToTheMainWindowAndNothingElseIs() {
        val sent = Intent(context, ArriveActivity::class.java)
            .putExtra(WizardViewModel.KEY_FAMILY, "GOOGLEBOOK").putExtra(WizardViewModel.KEY_IMAGE, "https://dl.google.com/q.zip")
            .putExtra("something else", "x")
        val arrive = Robolectric.buildActivity(ArriveActivity::class.java, sent).create().get()
        val onward = shadowOf(arrive).nextStartedActivity
        assertEquals(MainActivity::class.java.name, onward.component?.className)
        assertEquals("the window already open takes it, whatever is over it", Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP, onward.flags)
        assertEquals(setOf(WizardViewModel.KEY_FAMILY, WizardViewModel.KEY_IMAGE), onward.extras!!.keySet())
        assertEquals("GOOGLEBOOK", onward.getStringExtra(WizardViewModel.KEY_FAMILY))
        assertEquals("https://dl.google.com/q.zip", onward.getStringExtra(WizardViewModel.KEY_IMAGE))
        assertEquals("a window without a display must be gone at once", true, arrive.isFinishing)
    }

    @Test
    fun extrasThatCannotBeReadAreNoChoiceAndNoCrash() {
        // A Parcelable and a Serializable of a class this app doesn't have.
        for (thrown in listOf(android.os.BadParcelableException("unmarshalling"), RuntimeException("reading a Serializable object"))) {
            val hostile = object : Intent() {
                override fun getStringExtra(name: String?): String? = throw thrown
            }
            assertEquals(null, hostile.sentText(WizardViewModel.KEY_FAMILY))
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            controller.newIntent(hostile)
            assertEquals(null, androidx.lifecycle.ViewModelProvider(controller.get())[WizardViewModel::class.java].family.value)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun anArrivalWithNothingInItOnlyOpensTheMainWindow() {
        val arrive = Robolectric.buildActivity(ArriveActivity::class.java, Intent(context, ArriveActivity::class.java)).create().get()
        val onward = shadowOf(arrive).nextStartedActivity
        assertEquals(MainActivity::class.java.name, onward.component?.className)
        assertEquals(null, onward.extras)
    }

    @Test
    fun theKeepAliveServiceHoldsTheForeground() {
        KeepAliveService.currentNotification = Notification.Builder(context, "flash").setSmallIcon(R.drawable.ic_notification).build()
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        controller.startCommand(0, 1)
        assertEquals(1001, shadowOf(controller.get()).lastForegroundNotificationId)
        assertEquals(null, controller.get().onBind(null))
        KeepAliveService.currentNotification = null
        controller.startCommand(0, 2)
        controller.destroy()
    }
}

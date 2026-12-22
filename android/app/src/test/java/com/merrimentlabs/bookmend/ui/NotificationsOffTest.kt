package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.screens.EveryWriteReturns
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.FlashScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Surface
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * With notifications refused, progress shows only on the write screen, so the screen says so
 * quietly and offers the way back: Android's question while Android would still show it, Android's
 * Settings once it won't. With them allowed, it says nothing.
 */
@RunWith(RobolectricTestRunner::class)
class NotificationsOffTest {

    @get:Rule(order = 0) val writes = EveryWriteReturns()
    /** The window opens in touch mode, as on a phone; the keyboard tests switch it. */
    @get:Rule(order = 0) val touch = object : ExternalResource() {
        override fun before() = InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = context.getString(id)
    private val done = AtomicBoolean(false)

    /**
     * Ends the write and waits for the screen to show its end, while the screen is still up. A write
     * left to be canceled by the screen's own end finishes on the main thread later, and can land
     * after this test's Android is gone, inside the next test.
     */
    @After fun stopTheWrite() {
        done.set(true)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_cancel_and_reset)).fetchSemanticsNodes().isEmpty() }
    }

    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }

    /** A file that trickles until the test is done, so the write stays under way. */
    private val trickle = ImageSourceOpener { _, _ ->
        SourceResult.Ok(OpenedSource(object : InputStream() {
            override fun read(): Int = read(ByteArray(1), 0, 1)
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (done.get()) throw IOException("test over")
                Thread.sleep(20); b[off] = 0; return 1
            }
        }, -1, isZip = false))
    }

    private lateinit var inputMode: InputModeManager

    private fun startAWrite() {
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), null, null)
        compose.setContent {
            BookmendTheme {
                inputMode = LocalInputModeManager.current
                Surface {
                    FlashScreen({ request }, onFinish = {}, flasher = { app: Application -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), trickle) })
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_cancel_and_reset)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun notificationsAre(on: Boolean) = shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(on)
    private fun lastAsk() = shadowOf(compose.activity).lastRequestedPermission

    /** Answers Android's last notification question, as the person would. */
    private fun answer(granted: Boolean, androidAsksAgain: Boolean = false) {
        val request = lastAsk()!!
        if (granted) shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationsAre(granted)
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, androidAsksAgain)
        val data = Intent()
            .putExtra(ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS, request.requestedPermissions)
            .putExtra(
                ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
                intArrayOf(if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED)
            )
        compose.runOnIdle {
            compose.activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, data)
            // As Android does when it delivers an answer: the request is over, so the next one is asked.
            ReflectionHelpers.setField(compose.activity, "mHasCurrentPermissionsRequest", false)
        }
        compose.waitForIdle()
    }

    private fun theNoteOffers(action: Int, not: Int) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_notifications_off)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(action)).assertExists()
        compose.onNodeWithText(s(not)).assertDoesNotExist()
    }

    @Test
    fun aSingleRefusalOffersAllowNotificationsAndAsksAgain() {
        startAWrite()
        answer(granted = false, androidAsksAgain = true)
        theNoteOffers(R.string.action_allow_notifications, not = R.string.action_open_settings)
        val first = lastAsk()
        compose.onNodeWithText(s(R.string.action_allow_notifications)).performClick()
        compose.waitForIdle()
        assertNotSame("Android's question opens again", first, lastAsk())
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), lastAsk()?.requestedPermissions?.toList())
    }

    @Test
    fun aFirstQuestionDismissedOffersAllowNotifications() {
        startAWrite()
        // Back: Android answers "not granted" with no rationale, as it would for a refusal for good.
        answer(granted = false, androidAsksAgain = false)
        theNoteOffers(R.string.action_allow_notifications, not = R.string.action_open_settings)
    }

    @Test
    fun refusedASecondTimeFromTheNoteItOffersSettings() {
        startAWrite()
        answer(granted = false, androidAsksAgain = true)
        compose.onNodeWithText(s(R.string.action_allow_notifications)).performClick()
        answer(granted = false, androidAsksAgain = false)
        theNoteOffers(R.string.action_open_settings, not = R.string.action_allow_notifications)
    }

    @Test
    fun allowingFromTheNoteClearsIt() {
        startAWrite()
        answer(granted = false, androidAsksAgain = true)
        compose.onNodeWithText(s(R.string.action_allow_notifications)).performClick()
        answer(granted = true)
        assertEquals(0, compose.onAllNodesWithText(s(R.string.flash_notifications_off)).fetchSemanticsNodes().size)
    }

    /** Starts a write and answers its first question with a refusal, on the keyboard. */
    private fun refusedOnTheKeyboard() {
        startAWrite()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        answer(granted = false, androidAsksAgain = true)
        compose.onNodeWithText(s(R.string.action_allow_notifications)).assertIsNotFocused().requestFocus()
        compose.onNodeWithText(s(R.string.action_allow_notifications)).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
    }

    /** The note leaves with the answer, so the keyboard's place moves to the one button left; Stop asks before it stops. */
    @Test
    fun allowedFromTheNoteByKeyboardFocusLandsOnTheWritesButton() {
        refusedOnTheKeyboard()
        answer(granted = true)
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).assertIsFocused()
    }

    @Test
    fun refusedForGoodFromTheNoteByKeyboardFocusStaysInTheNote() {
        refusedOnTheKeyboard()
        answer(granted = false, androidAsksAgain = false)
        compose.onNodeWithText(s(R.string.action_open_settings)).assertIsFocused()
    }

    @Test
    fun allowedFromTheNoteByATapNothingTakesFocus() {
        startAWrite()
        answer(granted = false, androidAsksAgain = true)
        compose.onNodeWithText(s(R.string.action_allow_notifications)).performClick()
        answer(granted = true)
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).assertIsNotFocused()
    }

    @Test
    fun allowedButTurnedOffInAndroidsSettingsTheNoteOffersSettings() {
        // The permission is held, so Android has no question to show: only its Settings turn them back on.
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationsAre(false)
        startAWrite()
        theNoteOffers(R.string.action_open_settings, not = R.string.action_allow_notifications)
        assertNull(lastAsk())
    }

    @Test
    fun onAndroid12AndOlderTheNoteOffersSettingsAndNothingIsAsked() = onAndroid12 {
        notificationsAre(false)
        startAWrite()
        theNoteOffers(R.string.action_open_settings, not = R.string.action_allow_notifications)
        assertNull(lastAsk())
    }

    @Test
    fun refusedForGoodTheWriteScreenOffersSettings() {
        // Asked before, then Android answered without showing anything: refused for good.
        repeat(2) { NotificationAsk.beforeAsk(context); NotificationAsk.recordAnswer(context, granted = false) }
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        startAWrite()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_notifications_off)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.action_open_settings)).performClick()
        val opened = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(context.packageName, opened.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun aQuestionLeftUnansweredIsAskedAgainWhenAWriteStarts() {
        // The first question dismissed (Back): no rationale, no earlier ask, so Android still asks.
        NotificationAsk.beforeAsk(context)
        NotificationAsk.recordAnswer(context, granted = false)
        startAWrite()
        compose.waitForIdle()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(compose.activity).lastRequestedPermission?.requestedPermissions?.toList())
    }

    @Test
    fun allowedTheWriteScreenSaysNothingAboutThem() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        startAWrite()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText(s(R.string.flash_notifications_off)).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(s(R.string.action_open_settings)).fetchSemanticsNodes().size)
    }
}

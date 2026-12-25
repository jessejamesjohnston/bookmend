package com.merrimentlabs.bookmend

import com.merrimentlabs.bookmend.update.WeeklyUpdateCheck
import com.merrimentlabs.bookmend.ui.Links
import com.merrimentlabs.bookmend.ui.RecoveryApp
import com.merrimentlabs.bookmend.ui.Route
import com.merrimentlabs.bookmend.ui.WizardViewModel
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.ui.theme.paintWindow
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import com.merrimentlabs.bookmend.util.CoverageExempt
import android.app.HandoffActivityData
import android.app.HandoffActivityDataRequestInfo
import android.app.HandoffActivityParams
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

class MainActivity : ComponentActivity() {

    private val wizard: WizardViewModel by viewModels {
        viewModelFactory { initializer { WizardViewModel(createSavedStateHandle()) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The weekly update check's schedule follows its switch, even if Android dropped the job; never a check here.
        WeeklyUpdateCheck.syncWithSwitch(applicationContext)
        // A write screen learns its drive was unplugged from this log, whatever screen is showing.
        UsbDetachLog.listen(this)
        if (savedInstanceState == null) receiveHandoff(intent)
        setContent {
            BookmendTheme {
                // The caption bar takes the top bar's color, again whenever light and dark switch.
                val topBar = MaterialTheme.colorScheme.surface
                LaunchedEffect(topBar) { paintWindow(topBar, getString(R.string.app_name)) }
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    RecoveryApp(wizard = wizard, onRouteChanged = ::onRouteChanged, settingsRequests = settingsRequests)
                }
            }
        }
    }

    /**
     * Ctrl+comma opens Settings, as it does in most desktop apps. Read on key
     * down: by the time the comma comes up, Ctrl may already be released.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_COMMA && event.isCtrlPressed) {
            if (event.repeatCount == 0) settingsRequests++
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Lists Ctrl+comma in the system's keyboard shortcuts sheet (Meta+/), with its name. */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        data += KeyboardShortcutGroup(
            getString(R.string.app_name),
            listOf(KeyboardShortcutInfo(getString(R.string.settings_title), KeyEvent.KEYCODE_COMMA, KeyEvent.META_CTRL_ON))
        )
    }

    /**
     * Escape goes back a step, as Back does, when nothing on screen used the
     * key. On the first screen there is nothing to go back to, and Escape does
     * nothing rather than closing the app. Dialogs and sheets sit in their own
     * windows and close on Escape themselves (closeOnEscape).
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyUp(keyCode, event)
        if (onBackPressedDispatcher.hasEnabledCallbacks()) onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveHandoff(intent)
    }

    /**
     * Continue On (Android 17): offered while the person is choosing what to
     * recover, so they can pick up on a Googlebook where the drive is plugged
     * in. Withdrawn while a drive is being written or erased: that drive is
     * physically in this device, and a second device can't continue it.
     */
    private fun onRouteChanged(route: Route?) {
        currentRoute = route
        if (Build.VERSION.SDK_INT >= HANDOFF_API) updateHandoff(route)
    }

    private var currentRoute: Route? = null

    /** How many times Ctrl+comma was pressed; RecoveryApp opens Settings on each. */
    private var settingsRequests by mutableIntStateOf(0)

    @RequiresApi(HANDOFF_API)
    @CoverageExempt("Android 17 handoff API; Robolectric models up to API 36.")
    private fun updateHandoff(route: Route?) {
        val choosing = route == Route.Family || route == Route.Identify || route == Route.Models || route == Route.Drive
        setHandoffEnabled(
            choosing && wizard.family.value != null,
            HandoffActivityParams.Builder().setAllowHandoffWithoutPackageInstalled(true).build()
        )
    }

    /**
     * What travels: the family and the chosen image. It arrives through [ArriveActivity], never here
     * directly. Without Bookmend there, the project page opens.
     */
    @RequiresApi(HANDOFF_API)
    @CoverageExempt("Android 17 handoff API; Robolectric models up to API 36.")
    override fun onHandoffActivityDataRequested(info: HandoffActivityDataRequestInfo): HandoffActivityData =
        HandoffActivityData.Builder(ComponentName(this, ArriveActivity::class.java))
            .setExtras(wizard.handoffExtras())
            .setFallbackUri(Links.REPO.toUri())
            .build()

    /** A handoff arriving mid-write is ignored: taking it would cancel a half-written drive. */
    private fun receiveHandoff(intent: Intent?) {
        if (Route.isBusy(currentRoute)) return
        if (intent == null) return
        wizard.restoreHandoff(intent.sentText(WizardViewModel.KEY_FAMILY), intent.sentText(WizardViewModel.KEY_IMAGE))
    }

    private companion object {
        /** Android 17, where Continue On's handoff API arrived. */
        const val HANDOFF_API = 37
    }
}

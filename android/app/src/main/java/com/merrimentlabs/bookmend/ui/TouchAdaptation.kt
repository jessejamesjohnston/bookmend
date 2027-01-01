package com.merrimentlabs.bookmend.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Whether the way this person touches has been changed, so a press held for more than a second is
 * not a fair thing to ask. Then the hold that confirms an erase is replaced by an ordinary button
 * and a confirmation dialog. Decided broadly, since a missed case leaves someone with a hold they
 * can't do: touch exploration; any enabled service that asks for touch exploration, or that performs
 * gestures and tells Android it is an accessibility tool (a screen reader or a switch, whoever makes
 * it); the named services (TalkBack from
 * Google or Samsung, Switch Access, Voice Access, Samsung's Universal Switch); the system's dwell
 * click (autoclick), or a device that won't say whether it is on; and a longer "time to take action"
 * than the default.
 *
 * Performing gestures alone doesn't count. Window managers and overlays ask for that too, such as
 * Google's Cadence on a Googlebook: counting them took the hold away from people who can do it.
 */
object TouchAdaptation {

    /**
     * An enabled accessibility service: "package/class", what it asks the system for, and whether it
     * declares itself a [tool] for people with disabilities.
     */
    data class EnabledService(val id: String, val explores: Boolean, val gestures: Boolean, val tool: Boolean)

    /** Services that take over touch, by their class. */
    private val touchServiceClasses = listOf(".TalkBackService", ".SwitchAccessService", ".UniversalSwitchService")

    /** Voice Access, which presses buttons by voice and can't hold one. */
    private const val VOICE_ACCESS = "com.google.android.apps.accessibility.voiceaccess"

    /** The system's dwell click setting (Settings.Secure, not public API). */
    private const val AUTOCLICK = "accessibility_autoclick_enabled"

    /** @param actionTimeoutMillis The system's time to take action; 0 when not set. */
    fun isAdapted(touchExploration: Boolean, services: Collection<EnabledService>, actionTimeoutMillis: Int, autoclick: Boolean): Boolean =
        touchExploration || autoclick || actionTimeoutMillis > 0 || services.any { service ->
            service.explores || (service.gestures && service.tool) ||
                service.id.substringBefore('/') == VOICE_ACCESS || touchServiceClasses.any { service.id.endsWith(it) }
        }

    /** Reads the answer from the system now. */
    fun read(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val services = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).map { info ->
            EnabledService(
                id = info.resolveInfo?.serviceInfo?.let { "${it.packageName}/${it.name}" }.orEmpty(),
                explores = info.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE != 0,
                gestures = info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0,
                // Before Android 12 a service can't say, so one that performs gestures counts.
                tool = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || info.isAccessibilityTool,
            )
        }
        val timeout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            manager.getRecommendedTimeoutMillis(0, AccessibilityManager.FLAG_CONTENT_CONTROLS)
        } else 0
        return isAdapted(manager.isTouchExplorationEnabled, services, timeout, autoclickOn(context))
    }

    /**
     * Dwell click is on. The setting isn't public, so a device may refuse to say; the drive step is
     * drawn with this answer, so a refusal never crashes it. It counts as on: the button and dialog
     * are the confirm everyone can use.
     */
    private fun autoclickOn(context: Context): Boolean = try {
        Settings.Secure.getInt(context.contentResolver, AUTOCLICK, 0) == 1
    } catch (e: RuntimeException) {
        Log.w("TouchAdaptation", "The dwell click setting can't be read; the confirm uses the button and dialog", e)
        true
    }
}

/** [TouchAdaptation.read], read again when a service turns on or off and when the app comes back. */
@Composable
fun rememberTouchAdapted(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var adapted by remember { mutableStateOf(TouchAdaptation.read(context)) }
    DisposableEffect(context, lifecycle) {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val onState = AccessibilityManager.AccessibilityStateChangeListener { adapted = TouchAdaptation.read(context) }
        val onTouch = AccessibilityManager.TouchExplorationStateChangeListener { adapted = TouchAdaptation.read(context) }
        val onResume = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) adapted = TouchAdaptation.read(context) }
        manager.addAccessibilityStateChangeListener(onState)
        manager.addTouchExplorationStateChangeListener(onTouch)
        lifecycle.addObserver(onResume)
        onDispose {
            manager.removeAccessibilityStateChangeListener(onState)
            manager.removeTouchExplorationStateChangeListener(onTouch)
            lifecycle.removeObserver(onResume)
        }
    }
    return adapted
}

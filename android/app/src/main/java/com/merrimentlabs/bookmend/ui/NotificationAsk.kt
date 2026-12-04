package com.merrimentlabs.bookmend.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/**
 * Whether Android will show its notification question: for the write sheet's sentence before a
 * write ("Next, Android asks…") and for the updates row's sentence and note. "Refused for good" is
 * recorded from Android's answer to the app's own request, never guessed.
 */
object NotificationAsk {

    /**
     * Android asks unless the permission is granted or the person refused it for good. Before
     * Android 13 there is nothing to ask.
     */
    fun willAsk(sdk: Int, granted: Boolean, refusedForGood: Boolean): Boolean =
        sdk >= Build.VERSION_CODES.TIRAMISU && !granted && !refusedForGood

    /**
     * Refused for good, decided from Android's answer to the app's own request (rule 18): not
     * granted, no rationale after it, and either a rationale before it (the second "Don't allow")
     * or an earlier ask (Android answered without showing anything). A first question dismissed
     * without an answer leaves no rationale either side and no earlier ask, so Android still asks.
     */
    fun refusedForGood(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean, askedBefore: Boolean): Boolean =
        !granted && !rationaleAfter && (rationaleBefore || askedBefore)

    /**
     * [willAsk] for this device and this app now. A permission seen granted clears a stored
     * refusal: allowed and later taken back (in Android's Settings, or by Android's reset for
     * unused apps), Android asks again.
     */
    fun androidWillAsk(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val granted = granted(context)
        if (granted && refused(context)) prefs(context).edit { putBoolean(KEY_REFUSED, false) }
        return willAsk(Build.VERSION.SDK_INT, granted, refused(context))
    }

    /** Whether the app has asked before, on this install. */
    fun askedBefore(context: Context): Boolean = prefs(context).getBoolean(KEY_ASKED, false)

    /** Just before the app asks: what [recordAnswer] needs to read the answer. */
    fun beforeAsk(context: Context) {
        prefs(context).edit {
            putBoolean(KEY_ASKED_EARLIER, askedBefore(context))
            putBoolean(KEY_RATIONALE_BEFORE, rationale(context))
            putBoolean(KEY_ASKED, true)
        }
    }

    /** Android's answer to the app's request: records or clears "refused for good". */
    fun recordAnswer(context: Context, granted: Boolean) {
        val p = prefs(context)
        val refused = refusedForGood(granted, p.getBoolean(KEY_RATIONALE_BEFORE, false), rationale(context), p.getBoolean(KEY_ASKED_EARLIER, false))
        p.edit { putBoolean(KEY_REFUSED, refused) }
    }

    private fun refused(context: Context) = prefs(context).getBoolean(KEY_REFUSED, false)
    // The permission exists from Android 13; before it there is nothing to grant or explain.
    private fun granted(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    private fun rationale(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }

    private const val PREFS = "bookmend"
    private const val KEY_ASKED = "notifications.asked"
    private const val KEY_ASKED_EARLIER = "notifications.asked_earlier"
    private const val KEY_RATIONALE_BEFORE = "notifications.rationale_before"
    private const val KEY_REFUSED = "notifications.refused_for_good"
}

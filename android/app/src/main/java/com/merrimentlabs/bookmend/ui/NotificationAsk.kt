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
 * Whether Android will show its notification question as a write starts, so
 * the write sheet's sentence before it ("Next, Android asks…") is true.
 */
object NotificationAsk {

    /**
     * Android asks unless the permission is granted, or the person refused it
     * for good: asked before, and Android no longer offers to ask again
     * (no rationale). Before Android 13 there is nothing to ask.
     */
    fun androidWillAsk(sdk: Int, granted: Boolean, askedBefore: Boolean, showRationale: Boolean): Boolean =
        sdk >= Build.VERSION_CODES.TIRAMISU && !granted && (!askedBefore || showRationale)

    /** [androidWillAsk] for this device and this app now. */
    fun androidWillAsk(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val rationale = context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
        return androidWillAsk(Build.VERSION.SDK_INT, granted, askedBefore(context), rationale)
    }

    /** Whether the app has asked before, on this install. */
    fun askedBefore(context: Context): Boolean = prefs(context).getBoolean(KEY_ASKED, false)

    /** Records that the app asked, just before it does. */
    fun recordAsked(context: Context) {
        prefs(context).edit { putBoolean(KEY_ASKED, true) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }

    private const val PREFS = "bookmend"
    private const val KEY_ASKED = "notifications.asked"
}

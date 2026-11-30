package com.merrimentlabs.bookmend.update

import android.content.Context
import androidx.core.content.edit

/**
 * The weekly update check's two facts: whether it is on (off until the person turns it on) and
 * the last version it announced, so each version is announced once. Android's backup is off for
 * the whole app, so neither leaves the device.
 */
class UpdatePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** The weekly check is on. */
    var weekly: Boolean
        get() = prefs.getBoolean(WEEKLY, false)
        set(value) = prefs.edit { putBoolean(WEEKLY, value) }

    /** The last version the weekly check announced, if any. */
    var lastAnnounced: String?
        get() = prefs.getString(LAST_ANNOUNCED, null)
        set(value) = prefs.edit { putString(LAST_ANNOUNCED, value) }

    private companion object {
        const val WEEKLY = "weekly"
        const val LAST_ANNOUNCED = "last_announced"
    }
}

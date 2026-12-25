package com.merrimentlabs.bookmend

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.merrimentlabs.bookmend.ui.WizardViewModel

/**
 * Where a choice from another device comes in (Continue On), only to be passed on to [MainActivity].
 * Android 17 counts a window that was already open, and only had to come forward or take the new
 * intent, as one that couldn't be started, and then opens the fallback web page over it. This one
 * never stays open, so it is started anew each time. Any app can start it, so only the two extras
 * the wizard reads go on, and the wizard checks both.
 *
 * The main window that is open takes the choice even with something over it in its task (the file
 * picker, a browser tab), which closes: a second main window wouldn't know of a write the first is
 * doing, and could reach for the same drive.
 */
class ArriveActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val onward = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        for (key in listOf(WizardViewModel.KEY_FAMILY, WizardViewModel.KEY_IMAGE)) {
            intent.sentText(key)?.let { onward.putExtra(key, it) }
        }
        startActivity(onward)
        finish()
    }
}

/**
 * The text another app or device sent as [key], or null. Up to Android 12, one extra of a class this
 * app doesn't have makes reading any of them throw, which must not end the app, or a write with it.
 * It throws a BadParcelableException or, for a Serializable, a plain RuntimeException.
 */
internal fun Intent.sentText(key: String): String? = try {
    getStringExtra(key)
} catch (e: RuntimeException) {
    Log.w("Bookmend", "extras that can't be read", e)
    null
}

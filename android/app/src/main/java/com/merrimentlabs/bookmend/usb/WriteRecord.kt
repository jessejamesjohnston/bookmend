package com.merrimentlabs.bookmend.usb

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Remembers what a write left on its drive until the person has been told. A write notes it before
 * its first byte is sent and again as that changes, and forgets it once its screen or a
 * notification has said how it ended. What is still here later is a write that ended with nobody
 * told: Android ended the whole app, or notifications were off and nobody was on the screen. The
 * next time the app opens, it says so.
 *
 * Kept by drive ([DriveIdentity.code]), so a drive written or erased again has only its latest.
 */
class WriteRecord(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("writes", Context.MODE_PRIVATE)

    /** If the write to [drive] ended now, [words] would be true of it. [onDiskFirst]: they are stored before this returns. */
    fun note(drive: String, words: String, onDiskFirst: Boolean = false) = prefs.edit(commit = onDiskFirst) { putString(drive, words) }

    /** The write to [drive] is over with nobody told: [words] wait for the app to be opened, or show now if it is. */
    fun leave(drive: String, words: String) {
        // Two edits: a listener hears only a value that changed, and these words may already be there.
        forget(setOf(drive))
        note(drive, words)
    }

    /** The person knows what these drives hold. */
    fun forget(drives: Set<String>) = prefs.edit { drives.forEach(::remove) }

    /** What each write that is over left behind untold, by drive. A write still running isn't over. */
    fun untold(): Map<String, String> = untoldOrRunning().filterKeys { !KeepAlive.isWriting(it) }

    /** [untold], and what each write still running would leave behind. */
    fun untoldOrRunning(): Map<String, String> = prefs.all.mapNotNull { (drive, words) -> (words as? String)?.let { drive to it } }.toMap()

    /** Calls [listener] on the main thread at every change, until the returned function is called. */
    fun listen(listener: () -> Unit): () -> Unit {
        val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> listener() }
        prefs.registerOnSharedPreferenceChangeListener(onChange)
        return { prefs.unregisterOnSharedPreferenceChangeListener(onChange) }
    }
}

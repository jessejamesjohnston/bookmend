package com.merrimentlabs.bookmend.usb

import android.util.Log

/**
 * Ends a read blocked on another thread without touching that thread's stream: for a download,
 * [HttpURLConnection.disconnect][java.net.HttpURLConnection.disconnect], which Android documents as
 * callable from another thread and which makes the blocked read fail; for a picked file, a wake-up
 * of the flash's wait on [PickedFileStream], whose reader thread is left to its read. The reader
 * then closes its own stream. A stream is never read on one thread and closed on another: Android's connection
 * throws IllegalStateException when its body is closed during a read ("Unbalanced enter/exit"),
 * which once killed the app on a stop and left the drive partly written.
 */
fun interface Interruptible {
    fun interrupt()
}

/**
 * Carries a stop to whatever the flash is blocked on. A download can sit for a minute between
 * reconnects, or hang in a read on a stalled connection, and a file picked from a cloud provider can
 * wait on the network in its open or a read; interrupting it from the stopping thread ends that wait
 * at once, so a stop never waits on the network. The stopping thread only signals.
 */
class StopSignal {

    @Volatile
    var isStopped = false
        private set

    private val open = mutableListOf<Interruptible>()

    /** Interrupts [download] when a stop arrives, or at once if one already has. */
    fun register(download: Interruptible) {
        synchronized(this) {
            if (!isStopped) {
                open += download
                return
            }
        }
        interruptSafely(download)
    }

    /** Stops: interrupts every registered download. Safe from any thread, and never throws. */
    fun stop() {
        val toInterrupt = synchronized(this) {
            isStopped = true
            open.toList().also { open.clear() }
        }
        toInterrupt.forEach(::interruptSafely)
    }

    /** Clears a stop before another attempt. */
    fun reset() {
        synchronized(this) {
            isStopped = false
            open.clear()
        }
    }

    // The stop already holds: the flash sees isStopped at its next step and the erase follows, so a
    // signal that fails is logged, never allowed to end the stop's thread (and with it the app).
    private fun interruptSafely(download: Interruptible) {
        try {
            download.interrupt()
        } catch (e: Exception) {
            Log.w("StopSignal", "Interrupting a download failed; the flash stops at its next step", e)
        }
    }
}

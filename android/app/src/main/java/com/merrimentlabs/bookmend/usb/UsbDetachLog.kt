package com.merrimentlabs.bookmend.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Every unplug of a USB device in this process, by device path. A grant notes
 * the count for its path at the hold ([mark]), so a write screen can tell its
 * drive was unplugged since, even if a drive is at that path again. Listening
 * starts once per process, from the activity.
 */
object UsbDetachLog {

    private val counts = ConcurrentHashMap<String, Int>()
    private val unplugs = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /**
     * Which application context is listened on, by identity (holding the context itself would
     * leak it): one per process on a device, a new one per test under Robolectric.
     */
    @Volatile
    private var listeningOn: Int? = null

    /** Each unplug's device path, as it happens. */
    val events: SharedFlow<String> = unplugs.asSharedFlow()

    /** How many times the device at [path] has been unplugged in this process. */
    fun mark(path: String): Int = counts[path] ?: 0

    /** Records an unplug at [path]. */
    fun detached(path: String) {
        counts.merge(path, 1, Int::plus)
        unplugs.tryEmit(path)
    }

    /** Starts recording Android's unplug broadcasts for the life of the process. Safe to call again. */
    @Synchronized
    fun listen(context: Context) {
        val app = context.applicationContext
        val id = System.identityHashCode(app)
        if (listeningOn == id) return
        listeningOn = id
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)?.let { detached(it.deviceName) }
            }
        }
        // NOT_EXPORTED still receives system broadcasts; it only blocks other apps.
        ContextCompat.registerReceiver(app, receiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}

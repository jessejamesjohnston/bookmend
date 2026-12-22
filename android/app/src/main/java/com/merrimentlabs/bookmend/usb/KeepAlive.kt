package com.merrimentlabs.bookmend.usb

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Which writes need [KeepAliveService] now. The service and its one progress notification belong to
 * the whole process, and a write belongs to its screen, which can be gone long before the write
 * returns: a drive may take two minutes to answer the last flush. A second write, to another drive,
 * can start in that time. So each write holds the service under its own token, and the service ends
 * with the last holder, never with the first one that happens to finish.
 *
 * The notification shows the newest holder's progress. A token that holds nothing changes nothing,
 * so progress that arrives late can't bring the notification back.
 */
internal object KeepAlive {

    private const val TAG = "KeepAlive"

    /**
     * A write under way: the drive it writes ([DriveIdentity.code]) and its latest notification.
     * [superseded]: something newer has written or erased the drive since, so what this write left
     * there is gone.
     */
    private class Holder(val drive: String, var notification: Notification, var superseded: Boolean = false)

    /** By token, oldest holder first. */
    private val holders = LinkedHashMap<String, Holder>()

    /** Takes the foreground for [token]'s write to [drive], showing [notification], and starts the service if it isn't running. */
    @Synchronized
    fun hold(context: Context, token: String, drive: String, notification: Notification) {
        holders.remove(token)
        holders[token] = Holder(drive, notification)
        KeepAliveService.currentNotification = notification
        try {
            context.startForegroundService(Intent(context, KeepAliveService::class.java))
        } catch (e: Exception) {
            Log.e(TAG, "Could not start KeepAliveService", e)
        }
    }

    /** Replaces [token]'s notification, which shows if no newer write holds the service. */
    @Synchronized
    fun update(context: Context, token: String, notification: Notification) {
        val holder = holders[token] ?: return
        holder.notification = notification
        if (holders.keys.last() == token) show(context, notification)
    }

    /**
     * [token]'s write has returned. The last holder ends the service and takes the notification
     * down; otherwise the notification goes back to the newest write still holding on.
     */
    @Synchronized
    fun letGo(context: Context, token: String) {
        if (holders.remove(token) == null) return
        val next = holders.values.lastOrNull()
        if (next != null) {
            show(context, next.notification)
            return
        }
        context.stopService(Intent(context, KeepAliveService::class.java))
        // Where Android refused the service the foreground, the notification is an ordinary one
        // that ending the service leaves behind.
        manager(context).cancel(FlashNotificationController.NOTIFICATION_ID)
    }

    /** Takes [token]'s progress out of sight; one a newer write is showing stays. */
    @Synchronized
    fun hide(context: Context, token: String) {
        if (holders.keys.lastOrNull() == token) manager(context).cancel(FlashNotificationController.NOTIFICATION_ID)
    }

    /** [token]'s write or erase is changing what [drive] holds, so an earlier write still returning no longer knows. */
    @Synchronized
    fun claimDrive(token: String, drive: String) =
        holders.forEach { (holder, write) -> if (holder != token && write.drive == drive) write.superseded = true }

    /** True while [token]'s write is under way and nothing newer has changed its drive. */
    @Synchronized
    fun speaksForItsDrive(token: String): Boolean = holders[token]?.superseded == false

    /** True while a write to [drive] is under way. */
    @Synchronized
    fun isWriting(drive: String): Boolean = holders.values.any { it.drive == drive }

    /** True while any write holds the service. */
    @Synchronized
    fun isHeld(): Boolean = holders.isNotEmpty()

    private fun show(context: Context, notification: Notification) {
        KeepAliveService.currentNotification = notification
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager(context).notify(FlashNotificationController.NOTIFICATION_ID, notification)
        }
    }

    private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}

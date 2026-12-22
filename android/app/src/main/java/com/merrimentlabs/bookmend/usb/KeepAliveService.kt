package com.merrimentlabs.bookmend.usb

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Keeps Bookmend in the foreground for as long as a drive is being written or erased. Android
 * may stop a background app at any moment to reclaim memory; a write runs for many minutes, and
 * one stopped halfway leaves a drive that starts nothing. In the foreground, the process and the
 * USB connection it owns stay alive while the person uses other apps.
 *
 * [KeepAlive] starts it for the first write and ends it with the last. The service shows the
 * notification [FlashNotificationController] built last
 * ([currentNotification]): the progress, and on Android 16 the Live Update chip. Nothing binds to
 * it, and Android doesn't restart it after stopping it, since the write it kept alive is gone too.
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = currentNotification ?: return START_NOT_STICKY
        try {
            // From Android 14 the foreground's type must be named, and it must be the manifest's:
            // a connected USB device. Before that, Android takes it from the manifest.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(FlashNotificationController.NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(FlashNotificationController.NOTIFICATION_ID, notification)
            }
        } catch (e: RuntimeException) {
            // Android can refuse the foreground (started too late from the background, or a
            // permission withdrawn). The write goes on in the app; only the guarantee is lost.
            Log.e(TAG, "Could not enter the foreground", e)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "KeepAliveService"

        /** The notification to show, set by [KeepAlive] before it starts the service. */
        @Volatile
        var currentNotification: Notification? = null
    }
}

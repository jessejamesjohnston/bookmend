package com.merrimentlabs.bookmend.usb

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.merrimentlabs.bookmend.MainActivity
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.util.englishString
import java.util.UUID

/**
 * Owns every notification and foreground-service concern of the flash flow.
 *
 * The flashing pipeline needs three pieces of system plumbing to survive and stay
 * visible while the user is away from the app:
 * 1. The "flash_progress" notification channel.
 * 2. The [KeepAliveService] Foreground Service, which claims foreground priority so the
 *    OS doesn't kill the multi-minute write when the app is backgrounded.
 *    The service and its notification are the whole process's, so each write holds them under its
 *    own token ([KeepAlive]), and only the last write to let go ends them.
 * 3. The progress notification itself: on API 36 (Android 16) an "amber-alert style"
 *    Live Update built with `Notification.ProgressStyle()` and `setShortCriticalText`
 *    (projected into the status-bar chip), with a `NotificationCompat` fallback for
 *    older releases.
 *
 * Keeping all of that here means [com.merrimentlabs.bookmend.ui.screens.FlashViewModel]
 * only decides *when* to notify, never *how*.
 *
 * @param drive The drive written ([DriveIdentity.code]). The result of a write that changed it is
 *   posted under it, so two drives' results stand side by side, and a drive written again has only
 *   its latest.
 */
class FlashNotificationController(private val context: Context, private val drive: String) {

    /** Names this controller's write among those that hold the service. */
    private val token = UUID.randomUUID().toString()

    /** What the result of a write that sent nothing is posted under: beside an earlier write's warning, never over it. */
    private val unchanged = "$drive/unchanged"

    /** This write, or its erase, has changed what the drive holds. Until then, what an earlier one said still stands. */
    @Volatile
    var hasChangedDrive = false
        private set

    /**
     * Which phase the progress notification narrates. [STOPPING]: the write was told to stop and
     * hasn't answered, so no erase is promised.
     */
    enum class Phase { STOPPING, ERASING, FLASHING, VERIFYING }

    companion object {
        /** The icon's navy, for the notification accent. */
        private val BRAND_NAVY = 0xFF2E3B63.toInt()
        private const val CHANNEL_ID = "flash_progress"
        /** The one progress notification; [KeepAliveService] holds the foreground with it. */
        internal const val NOTIFICATION_ID = 1001
        /**
         * A write's result, under its drive's code, with a mark when it changed nothing. Its own id, because Android takes the progress
         * notification down on its own time after the service ends, and would take a result with it.
         */
        internal const val RESULT_ID = 1002
        private const val REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    }

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val pendingIntent: PendingIntent by lazy {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Creates the progress notification channel. Safe to call repeatedly. */
    fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        notificationManager.createNotificationChannel(channel)
    }

    /**
     * Starts [KeepAliveService] with an initial notification so the app holds
     * foreground priority for the whole flash, even if the user immediately
     * minimizes during an erase-first pass.
     */
    fun startKeepAlive() {
        val initialNotif = buildProgressNotification(
            0f,
            context.getString(R.string.notif_preparing_title),
            context.getString(R.string.notif_preparing_text),
            context.getString(R.string.notif_preparing_chip)
        )
        KeepAlive.hold(context, token, drive, initialNotif)
    }

    /**
     * The write has returned: ends [KeepAliveService] and the progress notification, unless another
     * write still needs them. Only the write that asked for the service can end it.
     */
    fun stopKeepAlive() = KeepAlive.letGo(context, token)

    /**
     * Publishes the current progress: refreshes the notification the Foreground
     * Service is holding and (if the user granted notification permission) posts it. Does nothing
     * before the write starts or after it ends.
     */
    fun postProgress(progress: Float, phase: Phase) {
        // The status-bar chip only fits a short word, hence a compact variant of each title.
        val title = when (phase) {
            Phase.STOPPING -> context.getString(R.string.notif_stopping_title)
            Phase.ERASING -> context.getString(R.string.notif_erasing_title)
            Phase.VERIFYING -> context.getString(R.string.notif_verifying_title)
            Phase.FLASHING -> context.getString(R.string.notif_writing_title)
        }
        val chipText = when (phase) {
            Phase.STOPPING -> context.getString(R.string.notif_stopping_chip)
            Phase.ERASING -> context.getString(R.string.notif_erasing_chip)
            Phase.VERIFYING -> context.getString(R.string.notif_verifying_chip)
            Phase.FLASHING -> context.getString(R.string.notif_writing_chip)
        }
        val text = when (phase) {
            Phase.STOPPING -> context.getString(R.string.flash_step_stopping)
            Phase.ERASING -> context.englishString(R.string.notif_percent_erased, progress * 100)
            Phase.VERIFYING -> context.englishString(R.string.notif_percent_checked, progress * 100)
            Phase.FLASHING -> context.englishString(R.string.notif_percent_written, progress * 100)
        }

        KeepAlive.update(context, token, buildProgressNotification(progress, title, text, chipText))
    }

    /** Removes this write's notifications: the person is looking at its screen again. */
    fun dismiss() {
        KeepAlive.hide(context, token)
        notificationManager.cancel(unchanged, RESULT_ID)
        if (hasChangedDrive) notificationManager.cancel(drive, RESULT_ID)
    }

    /**
     * This write (or an erase) has changed what the drive holds, so what an earlier write said about
     * it is no longer true: its result goes away, and if it is still returning, it will say nothing.
     */
    fun claimDrive() = synchronized(KeepAlive) {
        hasChangedDrive = true
        KeepAlive.claimDrive(token, drive)
        notificationManager.cancel(drive, RESULT_ID)
        notificationManager.cancel(unchanged, RESULT_ID)
    }

    /** [postCompletion], unless something newer has changed the drive: then nothing is posted, and it returns null. */
    fun postCompletionUnlessSuperseded(title: String, text: String): Boolean? =
        // One step with the claim that would supersede it, so a claim can't fall between the check and the post.
        synchronized(KeepAlive) { if (speaksForDrive()) postCompletion(title, text) else null }

    /** True while this write is under way ([stopKeepAlive] ends it) and nothing newer has changed the drive. */
    fun speaksForDrive(): Boolean = KeepAlive.speaksForItsDrive(token)

    /**
     * Posts how the write ended, for a person who isn't on its screen.
     *
     * @return False when Android won't show it: notifications are off, for the app or for this channel.
     */
    fun postCompletion(title: String, text: String): Boolean {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        notificationManager.notify(if (hasChangedDrive) drive else unchanged, RESULT_ID, builder.build())
        return notificationManager.areNotificationsEnabled() &&
            notificationManager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * The ongoing progress notification: one that doesn't sound again on each update, opens the
     * app when tapped, and stays until the write ends. From Android 16 it is a Live Update.
     */
    private fun buildProgressNotification(progress: Float, title: String, text: String, chipText: String): Notification =
        if (Build.VERSION.SDK_INT >= 36) liveUpdate(progress, title, text, chipText) else plainProgress(progress, title, text)

    /**
     * Android 16 and later: the platform's progress style, a short chip for the status bar, and
     * the request to promote the notification there.
     */
    @RequiresApi(36)
    private fun liveUpdate(progress: Float, title: String, text: String, chipText: String): Notification {
        val percent = (progress * 100).toInt()
        val builder = Notification.Builder(context, CHANNEL_ID).apply {
            setSmallIcon(R.drawable.ic_notification)
            setColor(BRAND_NAVY)
            setCategory(Notification.CATEGORY_PROGRESS)
            setContentTitle(title)
            setContentText(text)
            setShortCriticalText(chipText)
            setProgress(100, percent, false)
            setStyle(Notification.ProgressStyle().setProgress(percent))
            setOngoing(true)
            setOnlyAlertOnce(true)
            setContentIntent(pendingIntent)
            setAutoCancel(true)
        }
        if (Build.VERSION.SDK_INT >= 37) {
            builder.setRequestPromotedOngoing(true)
        } else {
            // Android 16 reads the request from this extra; the SDK names it
            // Notification.EXTRA_REQUEST_PROMOTED_ONGOING from Android 16 QPR2 on.
            builder.addExtras(Bundle().apply { putBoolean(REQUEST_PROMOTED_ONGOING, true) })
        }
        return builder.build()
    }

    /** Before Android 16: a plain notification with a progress bar, in thousandths for a smooth bar. */
    private fun plainProgress(progress: Float, title: String, text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID).apply {
            setSmallIcon(R.drawable.ic_notification)
            setColor(BRAND_NAVY)
            setCategory(NotificationCompat.CATEGORY_PROGRESS)
            setContentTitle(title)
            setContentText(text)
            setProgress(1000, (progress * 1000).toInt(), false)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setContentIntent(pendingIntent)
            setAutoCancel(true)
        }.build()
}

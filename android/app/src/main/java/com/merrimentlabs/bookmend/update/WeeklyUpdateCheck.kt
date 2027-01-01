package com.merrimentlabs.bookmend.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.ExternalLinks
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * The opt-in weekly check (Settings, About, off by default). Scheduled only while the switch is
 * on; turning it off cancels the job, so with the switch off Bookmend never asks GitHub on its own.
 *
 * It uses Android's own job scheduler. The job survives a restart (RECEIVE_BOOT_COMPLETED), waits
 * for a battery that isn't low, and waits for a network connection (ACCESS_NETWORK_STATE, which
 * Android requires for that), so a week's check doesn't run offline and fail.
 */
object WeeklyUpdateCheck {
    const val JOB_ID = 4301
    val INTERVAL_MS: Long = TimeUnit.DAYS.toMillis(7)

    /**
     * The window at the end of each week in which the job may run. Without it the window is the
     * whole week, and Android may run the first check minutes after the switch is turned on.
     */
    val FLEX_MS: Long = TimeUnit.DAYS.toMillis(1)

    /**
     * Puts the schedule in line with the switch, as stored: at app start and after an update, since
     * Android can drop the job (a force stop cancels an app's jobs) while the switch still says on.
     * Asks GitHub nothing.
     */
    fun syncWithSwitch(context: Context) = sync(context, UpdatePrefs(context).weekly)

    /**
     * Schedules the weekly job when [enabled], cancels it otherwise. Never throws: it runs as the app
     * opens, and a scheduler that refuses must not stop that; the next start tries again.
     */
    fun sync(context: Context, enabled: Boolean) {
        runCatching { syncOrThrow(context, enabled) }
            .onFailure { android.util.Log.w("UpdateCheck", "Couldn't schedule the weekly check", it) }
    }

    private fun syncOrThrow(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return
        }
        // Scheduled once; switching on again keeps the week already counting. A job scheduled by an
        // earlier version (no network requirement, a whole-week window) is replaced (same id); only
        // this version's job has the one-day window.
        if (scheduler.getPendingJob(JOB_ID)?.flexMillis == FLEX_MS) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateCheckJob::class.java))
            .setPeriodic(INTERVAL_MS, FLEX_MS)
            .setPersisted(true)
            .setRequiresBatteryNotLow(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        scheduler.schedule(job)
    }

    /**
     * One weekly check: a newer version posts one quiet notification that opens the release page,
     * once per version. When no notification can be shown (no permission, notifications off for the
     * app, or the "App updates" channel blocked) it asks GitHub nothing, and the version stays
     * unannounced so a later week tells the person once notifications are allowed.
     *
     * @return The version announced, or null.
     */
    suspend fun run(context: Context, checker: UpdateChecker): String? {
        val prefs = UpdatePrefs(context)
        if (!prefs.weekly || !canNotify(context)) return null
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: return null
        val found = checker.check(installed) as? UpdateCheckResult.Available ?: return null
        // GitHub took its time: the person may have switched the check or notifications off meanwhile.
        if (!prefs.weekly || !canNotify(context)) return null
        if (prefs.lastAnnounced == found.version || !notify(context, found.version)) return null
        prefs.lastAnnounced = found.version
        return found.version
    }

    /**
     * The app's notifications are on: the permission (Android 13 and newer) and the app-level switch.
     * Settings shows its note from this alone; a blocked channel only stops the weekly job.
     */
    internal fun appNotificationsOn(context: Context): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
        ) return false
        return context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    }

    /** A notification would show: the app's notifications are on and the "App updates" channel isn't blocked. */
    private fun canNotify(context: Context): Boolean {
        if (!appNotificationsOn(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        // The channel exists once a version was announced; the person may have blocked it since.
        return manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notify(context: Context, version: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.update_notification_channel), NotificationManager.IMPORTANCE_LOW))
        }
        // Asked again: notifications may have been turned off while GitHub answered, and a version nobody saw isn't announced.
        if (!canNotify(context)) return false
        val open = ExternalLinks.browserIntent(UpdateChecker.RELEASES_PAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(context, NOTIFICATION_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_notification_title, version))
            .setContentText(context.getString(R.string.update_notification_text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        return true
    }

    const val CHANNEL = "updates"
    const val NOTIFICATION_ID = 4301
}

/** Runs [WeeklyUpdateCheck.run] when the scheduler starts the weekly job. */
class UpdateCheckJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try {
                WeeklyUpdateCheck.run(applicationContext, UpdateChecker.factory())
            } catch (e: Throwable) {
                // Nothing here may end the app; next week asks again.
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.w("UpdateCheck", "The weekly check failed", e)
            } finally {
                // A failed week isn't retried: the next one asks again.
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // Android wants it over, or the switch went off: nothing may be announced after this.
        scope.coroutineContext.cancelChildren()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/**
 * After the app is updated, puts the weekly schedule back in line with the switch. Android keeps
 * persisted jobs across an update as a rule; this makes sure, and asks GitHub nothing.
 */
class ScheduleAfterUpdate : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        WeeklyUpdateCheck.syncWithSwitch(context)
    }
}

package com.merrimentlabs.bookmend.update

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The weekly check: scheduled only while it is on, with its constraints, announcing each version once. */
@RunWith(RobolectricTestRunner::class)
class WeeklyUpdateCheckTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    @After fun realGitHub() { UpdateChecker.factory = { UpdateChecker() } }

    @Test
    fun onItIsAWeeklyJobThatSurvivesARestartAndWaitsForBatteryAndANetwork() {
        WeeklyUpdateCheck.sync(app, true)
        val job = scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)!!
        assertTrue(job.isPeriodic)
        assertEquals(7L * 24 * 60 * 60 * 1000, job.intervalMillis)
        assertTrue("survives a restart", job.isPersisted)
        assertTrue("waits for a battery that isn't low", job.isRequireBatteryNotLow)
        assertNotNull("waits for any connection", job.requiredNetwork)
        // The run window is the week's last day, so turning the switch on never checks at once.
        assertEquals(24L * 60 * 60 * 1000, job.flexMillis)
        assertEquals(UpdateCheckJob::class.java.name, job.service.className)
    }

    @Test
    fun aJobFromAnEarlierVersionWithoutTheNetworkIsReplaced() {
        // 0.1.0 scheduled the job with no network requirement.
        val old = JobInfo.Builder(WeeklyUpdateCheck.JOB_ID, ComponentName(app, UpdateCheckJob::class.java))
            .setPeriodic(WeeklyUpdateCheck.INTERVAL_MS).setPersisted(true).setRequiresBatteryNotLow(true).build()
        scheduler.schedule(old)
        UpdatePrefs(app).weekly = true
        WeeklyUpdateCheck.syncWithSwitch(app)
        val job = scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)!!
        assertNotNull("now waits for a connection", job.requiredNetwork)
        assertEquals(WeeklyUpdateCheck.FLEX_MS, job.flexMillis)
        assertTrue(job.isPeriodic && job.isPersisted)
        assertEquals(7L * 24 * 60 * 60 * 1000, job.intervalMillis)
        assertEquals(1, scheduler.allPendingJobs.size)
    }

    @Test
    fun offCancelsIt() {
        WeeklyUpdateCheck.sync(app, true)
        WeeklyUpdateCheck.sync(app, false)
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
    }

    @Test
    fun switchingOnAgainKeepsTheWeekAlreadyCounting() {
        WeeklyUpdateCheck.sync(app, true)
        val first = scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)
        WeeklyUpdateCheck.sync(app, true)
        assertTrue(first === scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID) || first == scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        assertEquals(1, scheduler.allPendingJobs.size)
    }

    @Test
    fun aNewerVersionIsAnnouncedOnceQuietly() {
        UpdatePrefs(app).weekly = true
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertEquals("9.0.0", runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        val posted = notifications.allNotifications.single()
        assertEquals("Bookmend 9.0.0 is available", posted.extras.getString("android.title"))
        assertEquals(NotificationManager.IMPORTANCE_LOW, app.getSystemService(NotificationManager::class.java).getNotificationChannel(WeeklyUpdateCheck.CHANNEL).importance)
        assertNull("the same version again is not announced again", runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertEquals(1, notifications.allNotifications.size)
    }

    @Test
    fun offItAsksNothingEvenIfTheJobRuns() {
        UpdatePrefs(app).weekly = false
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
    }

    @Test
    fun withoutNotificationsTheVersionWaitsToBeAnnounced() {
        UpdatePrefs(app).weekly = true
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
        assertFalse(UpdatePrefs(app).lastAnnounced == "9.0.0")
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun notificationsOffForTheAppAskNothing() {
        UpdatePrefs(app).weekly = true
        notifications.setNotificationsEnabled(false)
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
        assertNull(UpdatePrefs(app).lastAnnounced)
    }

    @Test
    fun notificationsTurnedOffWhileGitHubAnswersLeaveTheVersionForLater() {
        UpdatePrefs(app).weekly = true
        val github = FakeGitHub()
        github.stream = {
            notifications.setNotificationsEnabled(false)
            """{"tag_name":"v9.0.0"}""".byteInputStream()
        }
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertEquals(1, github.asked.size)
        assertNull("the version waits to be announced", UpdatePrefs(app).lastAnnounced)
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun aBlockedUpdatesChannelAsksNothingAndAnnouncesNothing() {
        UpdatePrefs(app).weekly = true
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(WeeklyUpdateCheck.CHANNEL, "App updates", NotificationManager.IMPORTANCE_NONE))
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
        assertNull("the version waits to be announced", UpdatePrefs(app).lastAnnounced)
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun aSchedulerThatThrowsNeverStopsTheCaller() {
        // sync runs as the app opens; a refusing scheduler must not stop that.
        val refusing = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getSystemService(name: String): Any? =
                if (name == Context.JOB_SCHEDULER_SERVICE) throw IllegalStateException("scheduler refused") else super.getSystemService(name)
        }
        UpdatePrefs(app).weekly = true
        WeeklyUpdateCheck.syncWithSwitch(refusing)
        WeeklyUpdateCheck.sync(refusing, false)
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
    }

    @Test
    fun switchedOffWhileGitHubAnswersNothingIsAnnounced() {
        UpdatePrefs(app).weekly = true
        val github = FakeGitHub()
        github.stream = {
            UpdatePrefs(app).weekly = false
            """{"tag_name":"v9.0.0"}""".byteInputStream()
        }
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertEquals(1, github.asked.size)
        assertNull("the version waits to be announced", UpdatePrefs(app).lastAnnounced)
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun aJobAndroidStopsWhileGitHubAnswersAnnouncesNothing() {
        UpdatePrefs(app).weekly = true
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val github = FakeGitHub()
        github.stream = {
            asked.countDown()
            answer.await(5, TimeUnit.SECONDS)
            """{"tag_name":"v9.0.0"}""".byteInputStream()
        }
        UpdateChecker.factory = { github.checker }
        val controller = Robolectric.buildService(UpdateCheckJob::class.java).create()
        val params = jobParameters()
        controller.get().onStartJob(params)
        assertTrue("GitHub was asked", asked.await(5, TimeUnit.SECONDS))
        assertFalse("a stopped week is not retried", controller.get().onStopJob(params))
        answer.countDown()
        val deadline = System.currentTimeMillis() + 5_000
        while (!shadowOf(controller.get()).isJobFinished && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("the run ended", shadowOf(controller.get()).isJobFinished)
        assertTrue(notifications.allNotifications.isEmpty())
        assertNull("the version waits to be announced", UpdatePrefs(app).lastAnnounced)
        controller.destroy()
    }

    /** JobParameters has no public constructor; the job only hands it back to jobFinished. */
    private fun jobParameters(): JobParameters {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, JobParameters::class.java) as JobParameters
    }
}

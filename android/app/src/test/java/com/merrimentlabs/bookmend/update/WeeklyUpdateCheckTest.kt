package com.merrimentlabs.bookmend.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The weekly check: scheduled only while it is on, with its constraints, announcing each version once. */
@RunWith(RobolectricTestRunner::class)
class WeeklyUpdateCheckTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun onItIsAWeeklyJobThatSurvivesARestartAndWaitsForBattery() {
        WeeklyUpdateCheck.sync(app, true)
        val job = scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)!!
        assertTrue(job.isPeriodic)
        assertEquals(7L * 24 * 60 * 60 * 1000, job.intervalMillis)
        assertTrue("survives a restart", job.isPersisted)
        assertTrue("waits for a battery that isn't low", job.isRequireBatteryNotLow)
        // A network constraint would need ACCESS_NETWORK_STATE; a week with no connection waits for the next.
        assertNull(job.requiredNetwork)
        assertEquals(UpdateCheckJob::class.java.name, job.service.className)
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
        assertFalse(UpdatePrefs(app).lastAnnounced == "9.0.0")
        assertTrue(notifications.allNotifications.isEmpty())
    }
}

package com.merrimentlabs.bookmend.update

import com.merrimentlabs.bookmend.MainActivity
import android.app.Application
import android.app.job.JobScheduler
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Android can drop the weekly job (a force stop cancels an app's jobs) while the switch still says
 * it checks weekly. The schedule is put back in line with the switch when the app starts and after
 * an update, and that never asks GitHub anything.
 */
@RunWith(RobolectricTestRunner::class)
class ScheduleAtStartTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val github = FakeGitHub()

    @Before fun fakeGitHub() { UpdateChecker.factory = { github.checker } }
    @After fun realGitHub() { UpdateChecker.factory = { UpdateChecker() } }

    @Test
    fun aDroppedWeeklyJobComesBackWhenTheAppStarts() {
        UpdatePrefs(app).weekly = true
        assertNull("Android dropped it", scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        ActivityScenario.launch(MainActivity::class.java).use {
            assertNotNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        }
        assertTrue("starting asked GitHub nothing", github.asked.isEmpty())
    }

    @Test
    fun aJobLeftWithTheSwitchOffIsCancelledWhenTheAppStarts() {
        WeeklyUpdateCheck.sync(app, true)
        UpdatePrefs(app).weekly = false
        ActivityScenario.launch(MainActivity::class.java).use {
            assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        }
        assertTrue(github.asked.isEmpty())
    }

    @Test
    fun anUpdateOfTheAppPutsTheScheduleBack() {
        UpdatePrefs(app).weekly = true
        ScheduleAfterUpdate().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertNotNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        assertTrue(github.asked.isEmpty())
    }

    @Test
    fun theUpdateReceiverIsDeclaredForThePackageReplacedBroadcastAndNotExported() {
        val receivers = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName), 0)
        assertTrue(receivers.any { it.activityInfo.name == ScheduleAfterUpdate::class.java.name && !it.activityInfo.exported })
    }
}

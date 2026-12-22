package com.merrimentlabs.bookmend.usb

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The foreground service, started the way a write starts it. */
@RunWith(RobolectricTestRunner::class)
class KeepAliveServiceTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aWriteHoldsTheForegroundWithItsNotificationAndLetsGoWhenItEnds() {
        val notifications = FlashNotificationController(app, "a drive")
        notifications.createChannel()
        notifications.startKeepAlive()

        val started: Intent = checkNotNull(shadowOf(app).nextStartedService) { "the service was started" }
        assertEquals(KeepAliveService::class.java.name, started.component?.className)

        val service = Robolectric.buildService(KeepAliveService::class.java, started).create().startCommand(0, 1).get()
        val shadow = shadowOf(service)
        assertNotNull("in the foreground", shadow.lastForegroundNotification)
        assertSame(KeepAliveService.currentNotification, shadow.lastForegroundNotification)
        assertEquals(FlashNotificationController.NOTIFICATION_ID, shadow.lastForegroundNotificationId)

        notifications.stopKeepAlive()
        assertEquals(KeepAliveService::class.java.name, shadowOf(app).nextStoppedService?.component?.className)
    }
}

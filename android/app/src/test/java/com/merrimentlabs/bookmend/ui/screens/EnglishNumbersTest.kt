package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.WizardSteps
import com.merrimentlabs.bookmend.usb.FlashNotificationController
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Bookmend's interface is English only, so a number in it is written the
 * English way whatever language the device uses: "7.7 GB" and "12.5% checked"
 * under German, Western digits under Arabic. Two sources of locale are at
 * play and both are covered: Kotlin's String.format follows the JVM default,
 * and Android's getString follows the resource configuration.
 */
@RunWith(RobolectricTestRunner::class)
class EnglishNumbersTest {

    @get:Rule val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "de-rDE")
    fun driveSizesUseAPointUnderGerman() {
        assertEquals("8 GB", formatBytes(8_000_000_000))
        assertEquals("7.7 GB", formatBytes(7_700_000_000))
        assertEquals("64 GB", formatBytes(64_000_000_000))
        assertEquals("500 MB", formatBytes(500_000_000))
    }

    @Test
    @Config(qualifiers = "de-rDE")
    fun theProgressNotificationUsesAPointUnderGerman() {
        assertEquals("12.5% checked", progressNotificationText(0.125f))
    }

    @Test
    @Config(qualifiers = "ar-rEG")
    fun theProgressNotificationUsesWesternDigitsUnderArabic() {
        assertEquals("12.5% checked", progressNotificationText(0.125f))
    }

    @Test
    @Config(qualifiers = "ar-rEG")
    fun theStepIndicatorUsesWesternDigitsUnderArabic() {
        compose.setContent { WizardSteps(current = 2) }
        val expected = "Step 2 of 3: " + app.getString(R.string.step_label_drive)
        compose.onNode(hasContentDescription(expected)).assertExists()
    }

    /**
     * Every string with a number placeholder is formatted through the English
     * helpers, so a new call site can't bring the device's digits back.
     */
    @Test
    fun numberPlaceholdersAreOnlyFilledInEnglish() {
        val strings = File("src/main/res/values/strings.xml").readText()
        val numeric = Regex("""<string name="(\w+)">[^<]*%(\d\$)?[.\d]*[df]""").findAll(strings).map { it.groupValues[1] }.toList()
        assertTrue("found the numeric strings", numeric.size >= 3)
        val sources = File("src/main/java").walk().filter { it.extension == "kt" }.map { it.path to it.readText() }.toList()
        for (name in numeric) {
            val direct = Regex("""(stringResource|getString|string)\(\s*R\.string\.$name\b""")
            val offenders = sources.filter { (_, text) -> direct.containsMatchIn(text) }.map { it.first }
            assertEquals("R.string.$name filled with the device's locale in", emptyList<String>(), offenders)
        }
    }

    private fun progressNotificationText(fraction: Float): String {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val controller = FlashNotificationController(app, "a drive").apply { createChannel(); startKeepAlive() }
        controller.postProgress(fraction, FlashNotificationController.Phase.VERIFYING)
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(manager).allNotifications.last()
        controller.stopKeepAlive()
        return posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    }
}

package com.merrimentlabs.bookmend.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Links that leave the app: a laptop-class device (it reports the PC feature, as Chromebooks and
 * Googlebooks do) opens them in the browser as a normal tab; a phone, foldable or tablet opens
 * them in a Custom Tab, or in the browser when no app provides Custom Tabs.
 */
@RunWith(RobolectricTestRunner::class)
class ExternalLinksTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val url = "https://github.com/jessejamesjohnston/bookmend"

    private fun laptop(isLaptop: Boolean) = shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PC, isLaptop)

    /** A browser that handles web links and, when [customTabs], provides Custom Tabs too. */
    private fun browser(customTabs: Boolean) {
        val pm = shadowOf(app.packageManager)
        val activity = ComponentName("com.example.browser", "com.example.browser.Main")
        pm.addActivityIfNotPresent(activity)
        pm.addIntentFilterForActivity(activity, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE); addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("http"); addDataScheme("https")
        })
        if (customTabs) {
            val service = ComponentName("com.example.browser", "com.example.browser.Tabs")
            pm.addServiceIfNotPresent(service)
            pm.addIntentFilterForService(service, IntentFilter(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION))
        }
    }

    private fun opened(): Intent = checkNotNull(shadowOf(app).nextStartedActivity) { "nothing was opened" }

    private val Intent.isCustomTab get() = hasExtra(CustomTabsIntent.EXTRA_SESSION)

    @Test
    fun onALaptopALinkOpensInTheBrowserAsANormalTab() {
        laptop(true)
        browser(customTabs = true)
        ExternalLinks.open(app, url)
        val intent = opened()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(Uri.parse(url), intent.data)
        assertFalse("not a Custom Tab on a laptop", intent.isCustomTab)
    }

    @Test
    fun onAPhoneALinkOpensInACustomTab() {
        laptop(false)
        browser(customTabs = true)
        ExternalLinks.open(app, url)
        val intent = opened()
        assertEquals(Uri.parse(url), intent.data)
        assertTrue("a Custom Tab", intent.isCustomTab)
    }

    @Test
    fun onAPhoneWithNoCustomTabsALinkFallsBackToTheBrowser() {
        laptop(false)
        browser(customTabs = false)
        ExternalLinks.open(app, url)
        val intent = opened()
        assertEquals(Uri.parse(url), intent.data)
        assertFalse(intent.isCustomTab)
    }

    @Test
    fun withNothingToOpenALinkTheCallerIsToldAndNothingCrashes() {
        laptop(false)
        // With nothing installed to open it, starting the link throws, as on a real device.
        shadowOf(app).checkActivities(true)
        assertFalse(ExternalLinks.open(app, url))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}

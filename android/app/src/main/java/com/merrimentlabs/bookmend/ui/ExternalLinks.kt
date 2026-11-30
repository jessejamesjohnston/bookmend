package com.merrimentlabs.bookmend.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri

/**
 * Opens every link that leaves the app. On a laptop-class device (one that reports the PC
 * feature, as Chromebooks and Googlebooks do) the link opens in the default browser as a normal
 * tab, where a laptop's links belong. On a phone, foldable or tablet it opens in a Custom Tab
 * over the app, or in the browser when no installed app provides Custom Tabs.
 */
object ExternalLinks {

    /**
     * Whether the system reports a laptop-class device. The feature's name is written out:
     * `PackageManager.FEATURE_PC` is the same string but only exists from Android 8.1, and
     * Bookmend runs from 8.0, where asking for the name simply answers false.
     */
    fun isLaptop(context: Context): Boolean = context.packageManager.hasSystemFeature(FEATURE_PC)

    private const val FEATURE_PC = "android.hardware.type.pc"

    /** Opens [url] as this device's kind calls for; with nothing installed that opens web links, does nothing. */
    fun open(context: Context, url: String) {
        val uri = url.toUri()
        try {
            if (!isLaptop(context) && CustomTabsClient.getPackageName(context, emptyList()) != null) {
                CustomTabsIntent.Builder().build().apply { intent.addNewTaskIfNeeded(context) }.launchUrl(context, uri)
            } else {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addNewTaskIfNeeded(context))
            }
        } catch (e: ActivityNotFoundException) {
            // Nothing on the device opens web links: there is nothing to open, and nothing else to do.
        }
    }

    /**
     * The intent that opens [url] in the default browser, for a notification that opens a web page,
     * where neither a Custom Tab nor the device's kind can be decided.
     */
    fun browserIntent(url: String): Intent = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)

    /**
     * Starts an email to [address] with [subject]. With no email app on the device the address is
     * copied instead, and the answer is false so the caller can say so; it never fails silently.
     */
    fun email(context: Context, address: String, subject: String): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, "mailto:".toUri())
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(address))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .addNewTaskIfNeeded(context)
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(address, address))
            false
        }
    }

    /** Started from outside an activity (the application context), Android needs a new task. */
    private fun Intent.addNewTaskIfNeeded(context: Context): Intent =
        if (context is Activity) this else addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

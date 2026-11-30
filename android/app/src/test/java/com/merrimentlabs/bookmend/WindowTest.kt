package com.merrimentlabs.bookmend

import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.WindowInsetsController
import androidx.test.core.app.ActivityScenario
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element

/**
 * The window on a laptop (house rules 1, 2 and 4): it declares the family's default size and
 * minimums, is resizable, and its caption bar takes the app's own color, with caption buttons
 * light or dark to match.
 */
@RunWith(RobolectricTestRunner::class)
class WindowTest {

    private val ns = "http://schemas.android.com/apk/res/android"

    private fun mainActivity(): Element {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = doc.getElementsByTagName("activity")
        return (0 until activities.length).map { activities.item(it) as Element }.single { it.getAttributeNS(ns, "name") == ".MainActivity" }
    }

    @Test
    fun theMainWindowDeclaresTheFamilySize() {
        val layout = mainActivity().getElementsByTagName("layout").item(0) as Element?
        assertTrue("the main activity has a <layout>", layout != null)
        assertEquals("1040dp", layout!!.getAttributeNS(ns, "defaultWidth"))
        assertEquals("700dp", layout.getAttributeNS(ns, "defaultHeight"))
        assertEquals("320dp", layout.getAttributeNS(ns, "minWidth"))
        assertEquals("320dp", layout.getAttributeNS(ns, "minHeight"))
    }

    @Test
    fun theMainWindowIsResizable() {
        assertEquals("true", mainActivity().getAttributeNS(ns, "resizeableActivity"))
    }

    @Test
    fun theSettingsShortcutIsListed() {
        // House rule 22: the system's shortcuts sheet (Meta+/) shows every key the app answers.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val groups = mutableListOf<android.view.KeyboardShortcutGroup>()
                activity.onProvideKeyboardShortcuts(groups, null, 0)
                val shortcut = groups.single().items.single()
                assertEquals(activity.getString(R.string.settings_title), shortcut.label)
                assertEquals(android.view.KeyEvent.KEYCODE_COMMA, shortcut.keycode)
                assertEquals(android.view.KeyEvent.META_CTRL_ON, shortcut.modifiers)
            }
        }
    }

    private fun captionAppearance(): Pair<Int, Int> {
        var appearance = 0
        var color = 0
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                appearance = it.window.insetsController!!.systemBarsAppearance
                // The window behind the caption is painted the page's color.
                color = (it.window.decorView.background as ColorDrawable).color
            }
        }
        return appearance to color
    }

    @Test @Config(sdk = [35], qualifiers = "notnight")
    fun inLightTheCaptionIsTheAppsPageWithDarkButtons() {
        val (appearance, color) = captionAppearance()
        assertTrue("dark caption buttons on the light page", appearance and WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS != 0)
        assertTrue("the caption shows the page", appearance and WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND != 0)
        assertEquals("an opaque page color", 0xFF, color ushr 24)
        assertTrue("a light page color", AndroidColor.luminance(color) > 0.5f)
    }

    @Test @Config(sdk = [35], qualifiers = "night")
    fun inDarkTheCaptionIsTheAppsPageWithLightButtons() {
        val (appearance, color) = captionAppearance()
        assertEquals("light caption buttons on the dark page", 0, appearance and WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS)
        assertTrue("the caption shows the page", appearance and WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND != 0)
        assertTrue("a dark page color", AndroidColor.luminance(color) < 0.5f)
    }
}

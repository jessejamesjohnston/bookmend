package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Bookmend is in English only, so it lays out left to right whatever the
 * device language. Under Arabic, the screen, a dialog, the erase sheet and
 * the overflow menu (each in its own window) all stay left to right, so
 * English text never mirrors and its punctuation stays at the end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ar")
class LeftToRightTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val seen = mutableMapOf<String, LayoutDirection>()

    @Composable
    private fun Record(name: String) {
        seen[name] = LocalLayoutDirection.current
        Text(name)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun everyWindowStaysLeftToRightUnderArabic() {
        compose.setContent {
            BookmendTheme {
                Record("screen")
                AlertDialog(onDismissRequest = {}, confirmButton = { Record("dialog") })
                ModalBottomSheet(onDismissRequest = {}, sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))) { Record("sheet") }
                Box { DropdownMenu(expanded = true, onDismissRequest = {}) { Record("menu") } }
            }
        }
        compose.waitForIdle()
        assertEquals(mapOf("screen" to LayoutDirection.Ltr, "dialog" to LayoutDirection.Ltr, "sheet" to LayoutDirection.Ltr, "menu" to LayoutDirection.Ltr), seen)
    }

    @Test
    fun theManifestDoesNotAskForRightToLeftLayout() {
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml")).documentElement
        val application = manifest.getElementsByTagName("application").item(0) as org.w3c.dom.Element
        assertEquals("false", application.getAttributeNS("http://schemas.android.com/apk/res/android", "supportsRtl"))
    }
}

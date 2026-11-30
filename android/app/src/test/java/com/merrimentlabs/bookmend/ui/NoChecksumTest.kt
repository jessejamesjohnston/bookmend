package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogImage
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every official image is checked against the checksum Google publishes for
 * it. An entry that comes without one can't be checked, so it is refused
 * before anything is downloaded, and the screen says why. The rule is tested
 * in both directions: generated ways a checksum can be missing, and the
 * real shapes that must be accepted, for both catalog formats.
 */
@RunWith(RobolectricTestRunner::class)
class NoChecksumTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = context.getString(id)
    private val gson = Gson()

    /** Ways a catalog entry can arrive without a usable checksum. */
    private val missing: List<Map<String, Any?>> = listOf(emptyMap(), mapOf("x" to null), mapOf("x" to ""), mapOf("x" to "   "), mapOf("x" to "\t\n"))

    private fun chromeOs(field: Map<String, Any?>) = CatalogParser.chromeOs(
        gson.toJson(listOf(mapOf("name" to "Model", "manufacturer" to "Acme", "url" to "https://dl.google.com/m.zip") + field.mapKeys { "sha1" })),
        isFlex = false
    ).single()

    private fun googlebook(field: Map<String, Any?>) = CatalogParser.googlebook(
        gson.toJson(listOf(mapOf("name" to "Model", "manufacturer" to "Acme", "url" to "https://dl.google.com/m.zip") + field.mapKeys { "md5" }))
    ).single()

    @Test
    fun entriesWithoutAChecksumCannotBeChecked() {
        for (field in missing) {
            assertTrue("$field", !chromeOs(field).canBeChecked)
            assertTrue("$field", !googlebook(field).canBeChecked)
        }
    }

    @Test
    fun entriesWithAChecksumCanBeChecked() {
        for (hex in listOf("cab8a6a3bedc7faeea683db3d60f606f6398491f", "a77018d77aae45b56e780f9580860966", "CAB8A6A3BEDC7FAEEA683DB3D60F606F6398491F")) {
            assertTrue(hex, chromeOs(mapOf("x" to hex)).canBeChecked)
            assertTrue(hex, googlebook(mapOf("x" to hex)).canBeChecked)
        }
    }

    @Test
    fun aStableVersionWithoutAChecksumIsNeitherRecommendedNorPreselected() {
        val json = gson.toJson(listOf(
            mapOf("name" to "Model", "manufacturer" to "Acme", "channel" to "STABLE", "url" to "https://dl.google.com/s.zip"),
            mapOf("name" to "Model", "manufacturer" to "Acme", "channel" to "BETA", "url" to "https://dl.google.com/b.zip", "md5" to "a77018d77aae45b56e780f9580860966"),
        ))
        val images = CatalogParser.googlebook(json)
        val chosen = mutableListOf<CatalogImage>()
        compose.setContent {
            BookmendTheme { Surface { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(images), "Model", null, {}, { chosen += it }) } }
        }
        compose.onNodeWithText(s(R.string.models_channel_recommended)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.models_select_version)).performClick()
        assertEquals(listOf("BETA"), chosen.map { it.channel })
    }

    @Test
    fun aRestoredChoiceWithoutAChecksumIsNotTakenUp() {
        val json = gson.toJson(listOf(mapOf("name" to "Model", "manufacturer" to "Acme", "channel" to "STABLE", "url" to "https://dl.google.com/s.zip")))
        val repo = com.merrimentlabs.bookmend.data.RecoveryRepository(com.merrimentlabs.bookmend.data.CatalogFetcher { url ->
            if (url == com.merrimentlabs.bookmend.data.RecoveryRepository.GOOGLEBOOK_URL) json else throw java.io.IOException("offline")
        }, kotlinx.coroutines.Dispatchers.Unconfined)
        // A saved or handed-off key that now names an entry with no checksum.
        val saved = SavedStateHandle(mapOf(WizardViewModel.KEY_FAMILY to "GOOGLEBOOK", WizardViewModel.KEY_IMAGE to "https://dl.google.com/s.zip"))
        val wizard = WizardViewModel(saved, repo)
        assertEquals(null, wizard.image.value)
        assertEquals(false, wizard.hasImage())
    }

    @Test
    fun aVersionWithoutAChecksumIsRefusedWithAReason() {
        val unchecked = googlebook(emptyMap())
        val chosen = mutableListOf<CatalogImage>()
        compose.setContent {
            BookmendTheme {
                Surface { ModelBrowserScreen(DeviceFamily.GOOGLEBOOK, CatalogState.Ready(listOf(unchecked)), "Model", null, {}, { chosen += it }) }
            }
        }
        compose.onNodeWithText(s(R.string.models_no_checksum)).assertExists()
        compose.onNodeWithText(s(R.string.models_select_version)).assertIsNotEnabled().performClick()
        assertEquals(emptyList<CatalogImage>(), chosen)

        // And should anything else offer it, the wizard won't take it as a choice.
        val wizard = WizardViewModel(SavedStateHandle())
        wizard.chooseImage(unchecked)
        assertEquals(null, wizard.image.value)
    }
}

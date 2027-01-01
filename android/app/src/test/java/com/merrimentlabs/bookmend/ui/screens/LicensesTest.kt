package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The licenses screen credits everything the app ships: every library in the
 * generated runtime list, plus what isn't a Gradle dependency, each with its
 * license's full text (Apache-2.0 asks for the text, not a link).
 */
@RunWith(RobolectricTestRunner::class)
class LicensesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val notices = OpenSourceNotices.load(context.resources)
    private val generated = context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }

    @Test
    fun everyLibraryOnTheRuntimeClasspathHasARow() {
        val libraries = JSONObject(generated).getJSONArray("libraries")
        val ids = (0 until libraries.length()).map { libraries.getJSONObject(it).getString("uniqueId") }
        assertTrue("the generated list is real", ids.size > 50)
        val rows = notices.map { it.id }.toSet()
        assertEquals(emptyList<String>(), ids.filterNot { it in rows })
    }

    @Test
    fun theAppsDirectLibrariesHaveRows() {
        val ids = notices.map { it.id }
        for (expected in listOf("com.google.code.gson:gson", "androidx.compose.material3:material3", "org.jetbrains.kotlin:kotlin-stdlib")) {
            assertTrue("missing $expected", expected in ids)
        }
    }

    @Test
    fun whatIsntAGradleDependencyIsListedToo() {
        val ids = notices.map { it.id }
        assertEquals("bookmend", ids.first())
        assertTrue("figtree" in ids)
    }

    @Test
    fun everyRowCarriesItsLicensesFullText() {
        for (notice in notices) {
            assertTrue("${notice.id} has no license name", notice.license.isNotBlank())
            assertTrue("${notice.id}: ${notice.license} text is missing", notice.text.length > 1000)
        }
    }

    @Test
    fun testOnlyLibrariesNeverReachTheScreen() {
        assertFalse(notices.any { it.id.startsWith("junit:") || it.id.startsWith("org.robolectric") || "roborazzi" in it.id })
    }

    @Test
    fun aLicenseTheFileDoesntDefineIsSkipped() {
        val json = """{"libraries":[{"uniqueId":"a:a","name":"Alpha","artifactVersion":"1","licenses":["MIT","nope"]}],
            "licenses":{"MIT":{"name":"MIT License","content":"text"}}}"""
        assertEquals(listOf("MIT License"), OpenSourceNotices.parse(json).map { it.license })
    }

    @Test
    fun aLibraryUnderTwoLicensesHasARowForEach() {
        val json = """{"libraries":[{"uniqueId":"a:a","name":"Alpha","artifactVersion":"1","licenses":["MIT","BSD"]}],
            "licenses":{"MIT":{"name":"MIT License","content":"text"},"BSD":{"name":"BSD License","content":"other"}}}"""
        assertEquals("each opens its own text", 2, OpenSourceNotices.parse(json).map { it.id }.toSet().size)
    }
}

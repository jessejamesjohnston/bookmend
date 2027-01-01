package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import android.content.res.Resources
import org.json.JSONObject

/** A component Bookmend ships, and the license it ships under, with the license's full text. */
data class Notice(val id: String, val name: String, val holder: String, val license: String, val text: String, val version: String = "") {
    /** The row's second line: "version · license". */
    val summary: String get() = listOf(version, license).filter(String::isNotBlank).joinToString(" · ")

    /** The page a row opens: who holds it (for Bookmend, its NOTICE), then the license's text. */
    val page: String get() = listOf(holder, text).filter(String::isNotBlank).joinToString("\n\n")
}

/**
 * Everything the licenses screen credits. The libraries come from
 * `res/raw/aboutlibraries.json`, which the AboutLibraries Gradle plugin writes
 * from each variant's runtime classpath (app/build.gradle.kts), so a release
 * build lists exactly the libraries it ships and the build fails on a license
 * nobody has reviewed. What isn't a Gradle dependency (Bookmend itself and the
 * bundled font) is listed here by hand.
 * Parsed with the platform's org.json, and every file is referenced through
 * `R.raw`, so resource shrinking keeps them in a release build.
 */
object OpenSourceNotices {

    @Volatile private var read: List<Notice>? = null

    /** The notices, read from the app's files once. Settings calls this off the main thread as it opens, so the page finds them ready. */
    fun all(resources: Resources): List<Notice> = read ?: synchronized(this) { read ?: load(resources).also { read = it } }

    /** Bookmend first, then everything else by name. */
    fun load(resources: Resources): List<Notice> {
        val raw = { id: Int -> resources.openRawResource(id).bufferedReader().use { it.readText() } }
        val apache = raw(R.raw.license_apache_2_0)
        val own = listOf(
            // The NOTICE file's lines, each its own paragraph, then the license.
            Notice(OWN, "Bookmend", "Bookmend\n\nCopyright 2026 Jesse Johnston\n\nPublished by Merriment Labs (https://merrimentlabs.com)", APACHE, apache),
        )
        val bundled = listOf(
            Notice("figtree", "Figtree", "The Figtree Project Authors", "SIL Open Font License 1.1", raw(R.raw.license_figtree_ofl)),
        )
        val libraries = parse(raw(R.raw.aboutlibraries))
        return own + (libraries + bundled).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** The generated file's libraries, each with its license's name and text; a license id the file doesn't define is skipped. */
    fun parse(json: String): List<Notice> {
        val root = JSONObject(json)
        val licenses = root.optJSONObject("licenses") ?: JSONObject()
        val libraries = root.optJSONArray("libraries") ?: return emptyList()
        return (0 until libraries.length()).flatMap { i ->
            val library = libraries.getJSONObject(i)
            val id = library.getString("uniqueId")
            val holder = library.optJSONObject("organization")?.optString("name").orEmpty()
                .ifBlank { library.optJSONArray("developers")?.optJSONObject(0)?.optString("name").orEmpty() }
            val version = library.optString("artifactVersion")
            val ids = library.optJSONArray("licenses")
            (0 until (ids?.length() ?: 0)).mapNotNull { j ->
                val licenseId = ids!!.getString(j)
                val license = licenses.optJSONObject(licenseId) ?: return@mapNotNull null
                Notice(
                    // A library under two licenses has a row for each, and each opens its own text.
                    id = if (ids.length() == 1) id else "$id $licenseId",
                    name = library.optString("name").ifBlank { id },
                    holder = holder,
                    license = license.optString("name"),
                    text = license.optString("content"),
                    version = version,
                )
            }
        }
    }

    private const val APACHE = "Apache License 2.0"

    /** Bookmend's own row. */
    const val OWN = "bookmend"
}

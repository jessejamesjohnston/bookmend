package com.merrimentlabs.bookmend.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Gson fills the catalog entries by reflection, so a release build shrunk by R8 parses every
 * catalog as empty unless the entry classes are kept by name. A class renamed without its rule
 * fails here, not silently in a release.
 */
class ShrinkRulesTest {

    @Test
    fun everyCatalogEntryClassIsKeptForGson() {
        val rules = File("proguard-rules.pro").readText()
        for (entry in listOf(ChromeOsEntry::class.java, GooglebookEntry::class.java)) {
            assertTrue("${entry.name} is kept", rules.contains("-keep class ${entry.name} { <fields>; <init>(...); }"))
        }
    }
}

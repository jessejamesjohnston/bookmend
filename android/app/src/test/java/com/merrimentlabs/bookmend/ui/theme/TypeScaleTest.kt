package com.merrimentlabs.bookmend.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The type scale the Merriment Labs apps share: each role's size, line height and weight, in Figtree,
 * and no size written into a screen instead of taken from the scale.
 */
class TypeScaleTest {

    private fun assertRole(role: String, style: TextStyle, size: Int, line: Int, weight: FontWeight) {
        assertEquals("$role size", size.sp, style.fontSize)
        assertEquals("$role line height", line.sp, style.lineHeight)
        assertEquals("$role weight", weight, style.fontWeight)
        assertEquals("$role face", Figtree, style.fontFamily)
    }

    @Test
    fun everyRoleHasTheHouseNumbers() {
        assertRole("home and step title", Typography.headlineMedium, 28, 34, FontWeight.SemiBold)
        assertRole("home and step title, emphasized", Typography.headlineMediumEmphasized, 28, 34, FontWeight.SemiBold)
        assertRole("top-bar title", Typography.titleLarge, 22, 28, FontWeight.SemiBold)
        assertRole("section label", Typography.titleSmall, 14, 20, FontWeight.SemiBold)
        assertRole("row title", Typography.titleMedium, 16, 22, FontWeight.Medium)
        assertRole("body", Typography.bodyLarge, 16, 24, FontWeight.Normal)
        assertRole("supporting", Typography.bodyMedium, 14, 20, FontWeight.Normal)
        assertRole("button", Typography.labelLarge, 15, 20, FontWeight.SemiBold)
        assertRole("fine print", Typography.bodySmall, 12, 16, FontWeight.Normal)
    }

    @Test
    fun noScreenWritesItsOwnTextSize() {
        val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" && it.parentFile?.name != "theme" }.toList()
        assertEquals("the screens were found", true, sources.size > 20)
        val written = Regex("""\b\d+(\.\d+)?\.sp\b""")
        val offenders = sources.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line -> if (written.containsMatchIn(line)) "${file.name}:${i + 1}: ${line.trim()}" else null }
        }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}

package com.merrimentlabs.bookmend.data

/**
 * Finds a Chromebook from the hardware ID its recovery screen shows (for
 * example "SPHERION C4B-K3E"). Catalog entries carry a regular expression per
 * model; a bad expression in the catalog is skipped, never thrown.
 */
object HardwareId {

    /** Normalizes what a person typed: trims, collapses spaces, upper-cases. */
    fun normalize(input: String): String = input.trim().replace(Regex("\\s+"), " ").uppercase()

    /** The model names whose pattern matches [input], best guess first. */
    fun match(input: String, images: List<CatalogImage>): List<String> {
        val id = normalize(input)
        if (id.isEmpty()) return emptyList()
        return images.asSequence()
            .filter { matches(it, id) }
            .map { it.name }
            .distinct()
            .toList()
    }

    /**
     * True when [input] could be [image]'s hardware ID, as someone types it in a
     * search box: either the whole pattern matches, or [input] (three characters
     * or more) is the start of the code word the pattern begins with, so
     * "sphe" finds a model whose pattern is "^SPHERION.*".
     */
    fun couldBe(image: CatalogImage, input: String): Boolean {
        val id = normalize(input)
        if (id.isEmpty()) return false
        if (matches(image, id)) return true
        val prefix = image.hwidMatch?.let { LEADING_CODE.find(it)?.groupValues?.get(1) } ?: return false
        return id.length >= MIN_PREFIX && prefix.startsWith(id)
    }

    private fun matches(image: CatalogImage, id: String): Boolean =
        image.hwidMatch != null &&
            runCatching { Regex(image.hwidMatch, RegexOption.IGNORE_CASE).containsMatchIn(id) }.getOrDefault(false)

    /** The literal code word at the start of a pattern: "^SPHERION.*" gives "SPHERION". */
    private val LEADING_CODE = Regex("""^\^([A-Z0-9-]+)""")
    private const val MIN_PREFIX = 3
}

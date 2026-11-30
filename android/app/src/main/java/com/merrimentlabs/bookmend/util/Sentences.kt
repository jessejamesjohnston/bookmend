package com.merrimentlabs.bookmend.util

/**
 * Joins whole sentences into one message. The app's single-sentence strings end without a period,
 * so when one is followed by another sentence it gets its period here, and no two sentences run
 * together. A part on its own is returned as it is, so a single sentence still has none.
 */
fun joinSentences(vararg parts: String): String {
    val kept = parts.map(String::trim).filter(String::isNotEmpty)
    if (kept.size <= 1) return kept.firstOrNull().orEmpty()
    return kept.joinToString(" ") { if (it.last() in SENTENCE_ENDS) it else "$it." }
}

private const val SENTENCE_ENDS = ".!?…"

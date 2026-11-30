package com.merrimentlabs.bookmend

import com.merrimentlabs.bookmend.util.joinSentences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The wording rules every string in res/values/strings.xml follows, checked on the text a
 * person sees (XML entities and Android escapes decoded), across <string>, <plurals> and
 * <string-array>, including the ones marked translatable="false":
 *
 * - A single sentence has no closing period. A block of two or more sentences keeps them.
 * - A trailing ellipsis only marks something in progress, so the label's first word is letters
 *   only, at least six long and ends in "ing" ("Ringing…", "Writing to the drive…", but not
 *   "Ring…" or "Bring…"). Never on a label that opens a dialog or a screen.
 * - Two parts are joined with a middle dot ( · ) or a comma, never an em dash, an en dash, a
 *   hyphen standing in for a dash (" - " or "--") or a semicolon.
 * - American spelling.
 * - Natural contractions ("can't", "it's"), unless the words sit inside quotation marks.
 * - Lists of three or more take a serial comma. That check only prints a warning: it cannot
 *   tell a list from a phrase that happens to contain "and".
 *
 * Sentence case and plain wording are left to review. An entry may break a rule only through
 * [ALLOWED], and every entry there says why.
 */
class StringStyleTest {

    /** One piece of text: a <string>, or one item of a <plurals> or <string-array>. */
    data class Entry(val name: String, val text: String)

    private enum class Rule { SINGLE_SENTENCE_PERIOD, ELLIPSIS, DASH_OR_SEMICOLON_JOIN, UK_SPELLING, UNCONTRACTED }

    private companion object {
        /** Exceptions, keyed by rule and resource name. Each value is the reason. */
        val ALLOWED: Map<Pair<Rule, String>, String> = mapOf(
            (Rule.SINGLE_SENTENCE_PERIOD to "about_description") to
                "The tagline is quoted word for word, period included, wherever Bookmend is described (house rule 14).",
        )

        val UK_SPELLINGS = Regex(
            "\\b(cancell(ed|ing)|colour(s|ed|ful|ing)?|favourites?|behaviours?|" +
                "centre[sd]?|organis(e|ed|es|ing|ation)|recognis(e|ed|es|ing|able))\\b",
            RegexOption.IGNORE_CASE,
        )
        val UNCONTRACTED = Regex(
            "\\b(do not|cannot|will not|you are|it is|does not|is not)\\b",
            RegexOption.IGNORE_CASE,
        )
        /** Text inside straight or curly double quotes, which may be someone else's words. */
        val QUOTED = Regex("\"[^\"]*\"|“[^”]*”")
        val SENTENCE_END = Regex("[.!?](?=\\s|$)")
        /** A first word that reads as something in progress: letters only, six or more, "-ing". */
        val PROGRESS_WORD = Regex("\\p{L}{3,}ing", RegexOption.IGNORE_CASE)
        val SERIAL_COMMA_MISSING = Regex("\\w[^,.;:·]*, [^,.;:·]+ (and|or) \\w")
    }

    /** Undoes Android's string escapes and its optional surrounding double quotes. */
    private fun decodeAndroid(raw: String): String {
        var s = raw.trim()
        if (s.length >= 2 && s.first() == '"' && s.last() == '"') s = s.substring(1, s.length - 1)
        s = Regex("\\\\u([0-9a-fA-F]{4})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                out.append(
                    when (val n = s[i + 1]) {
                        'n' -> '\n'
                        't' -> '\t'
                        else -> n
                    },
                )
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /** Every entry in a strings file, decoded. XML entities are decoded by the parser. */
    private fun entries(file: java.io.File): List<Entry> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = mutableListOf<Entry>()
        val children = doc.documentElement.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            val name = el.getAttribute("name")
            when (el.tagName) {
                "string" -> out += Entry(name, decodeAndroid(el.textContent))
                "plurals", "string-array" -> {
                    val items = el.getElementsByTagName("item")
                    for (j in 0 until items.length) {
                        val item = items.item(j) as Element
                        val key = item.getAttribute("quantity").ifEmpty { j.toString() }
                        out += Entry("$name[$key]", decodeAndroid(item.textContent))
                    }
                }
            }
        }
        return out
    }

    /** The rules [text] breaks, with a short note for each. */
    private fun violations(text: String): Map<Rule, String> {
        val found = linkedMapOf<Rule, String>()
        val t = text.trim()
        val sentences = SENTENCE_END.findAll(t).count()
        if (t.endsWith(".") && !t.endsWith("...") && sentences == 1) {
            found[Rule.SINGLE_SENTENCE_PERIOD] = "a single sentence ends in a period"
        }
        val ellipsis = when {
            t.endsWith("…") -> t.dropLast(1)
            t.endsWith("...") -> t.dropLast(3)
            else -> null
        }
        if (ellipsis != null && !PROGRESS_WORD.matches(ellipsis.trim().substringBefore(' '))) {
            found[Rule.ELLIPSIS] = "a trailing ellipsis on something that is not in progress"
        }
        if ('\u2014' in t || '\u2013' in t || " - " in t || "--" in t || Regex(";\\s").containsMatchIn(t)) {
            found[Rule.DASH_OR_SEMICOLON_JOIN] = "a dash or semicolon join (use · or a comma)"
        }
        UK_SPELLINGS.find(t)?.let { found[Rule.UK_SPELLING] = "UK spelling \"${it.value}\"" }
        val unquoted = QUOTED.replace(t.replace('’', '\''), "")
        UNCONTRACTED.find(unquoted)?.let { found[Rule.UNCONTRACTED] = "\"${it.value}\" reads better contracted" }
        return found
    }

    private fun stringsFile(): java.io.File =
        listOf(
            java.io.File("src/main/res/values/strings.xml"),
            java.io.File("app/src/main/res/values/strings.xml"),
        ).first { it.exists() }

    @Test fun everyStringFollowsTheWordingRules() {
        val all = entries(stringsFile())
        assertTrue("strings.xml parsed to ${all.size} entries", all.size > 100)

        val problems = mutableListOf<String>()
        val used = mutableSetOf<Pair<Rule, String>>()
        for (e in all) {
            for ((rule, note) in violations(e.text)) {
                val key = rule to e.name
                if (key in ALLOWED) used += key else problems += "${e.name}: $note: \"${e.text}\""
            }
            if (SERIAL_COMMA_MISSING.containsMatchIn(e.text)) {
                println("WARNING ${e.name}: a list of three or more may be missing its serial comma: \"${e.text}\"")
            }
        }
        val stale = ALLOWED.keys - used
        if (stale.isNotEmpty()) problems += "allowlist entries no string needs any more: $stale"
        if (problems.isNotEmpty()) fail("Strings that break the wording rules:\n" + problems.joinToString("\n"))
    }

    @Test fun everyAllowlistEntryNamesAStringAndSaysWhy() {
        val names = entries(stringsFile()).map { it.name }.toSet()
        for ((key, reason) in ALLOWED) {
            assertTrue("$key names a string in strings.xml", key.second in names)
            assertTrue("$key gives a reason", reason.isNotBlank())
        }
    }

    @Test fun theTaglineMatchesTheReadmeCharacterForCharacter() {
        // The README states the tagline and About quotes it word for word (house rule 14).
        val readme = listOf(java.io.File("../../README.md"), java.io.File("../README.md")).first { it.exists() }
        val quoted = Regex("<p align=\"center\"><b>([^<]+)</b></p>").find(readme.readText())
        assertTrue("the README states the tagline in its centered bold line", quoted != null)
        assertEquals(quoted!!.groupValues[1], entries(stringsFile()).single { it.name == "about_description" }.text)
    }

    @Test fun theRulesCatchWhatTheyShould() {
        fun rules(text: String) = violations(text).keys
        assertEquals(setOf(Rule.SINGLE_SENTENCE_PERIOD), rules("Allow notifications so the alarm can show."))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Custom color…"))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Edit name..."))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Choose a setting…"))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Settings…"))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Ring…"))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Bring…"))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Bring it…"))
        assertEquals(setOf(Rule.ELLIPSIS), rules("Re-ring…"))
        assertEquals(setOf(Rule.DASH_OR_SEMICOLON_JOIN), rules("Working offline \u2014 using saved data"))
        assertEquals(setOf(Rule.DASH_OR_SEMICOLON_JOIN), rules("Paused \u2013 tap to resume"))
        assertEquals(setOf(Rule.DASH_OR_SEMICOLON_JOIN), rules("Paused; tap to resume"))
        assertEquals(setOf(Rule.DASH_OR_SEMICOLON_JOIN), rules("Paused - tap to resume"))
        assertEquals(setOf(Rule.DASH_OR_SEMICOLON_JOIN), rules("Paused -- tap to resume"))
        assertEquals(setOf(Rule.DASH_OR_SEMICOLON_JOIN), rules("Paused--tap to resume"))
        for (uk in listOf("Sign-in cancelled", "Pick a colour", "Favourites", "Odd behaviour", "Centre it", "Organise", "Recognised")) {
            assertEquals(uk, setOf(Rule.UK_SPELLING), rules(uk))
        }
        for (long in listOf("Do not stop", "You cannot miss it", "It will not ring", "You are set", "It is set", "It does not ring", "This is not set")) {
            assertEquals(long, setOf(Rule.UNCONTRACTED), rules(long))
        }
    }

    @Test fun theRulesLeaveGoodTextAlone() {
        for (good in listOf(
            "Ringing…",
            "Syncing...",
            "Writing to the drive…",
            "Open-source notices",
            "Wi-Fi and Bluetooth stay off",
            "Every byte checked",
            "Apache License 2.0",
            "1.7 GB download · needs a drive of at least 8 GB",
            "Plug one in. It shows up here on its own.",
            "Copyright © 2026 Jesse Johnston. Not affiliated with Google.",
            "Add the %1\$s widget. %2\$s.",
            "Pick a color",
            "Colors",
            "Canceled",
            "Don't stop, it's set, you're done",
            "The sign says \"Do not enter\"",
            "The sign says “It is closed”",
        )) {
            assertEquals(good, emptyMap<Rule, String>(), violations(good))
        }
    }

    /**
     * Every done and erase message the screens build from parts, in every combination: each
     * follows the wording rules, and no two sentences run together.
     */
    @Test fun everyDoneMessageBuiltFromPartsReadsRight() {
        val strings = entries(stringsFile()).associate { it.name to it.text }
        val wait = strings.getValue("flash_saved_unconfirmed")
        val done = listOf("flash_success_verified", "flash_success_checksum_only", "flash_success_file",
            "flash_stopped_after_write", "flash_stopped_after_write_file", "flash_reset_success").map(strings::getValue)
        val erase = listOf("erase_success_detail", "erase_success_detail_unconfirmed").map(strings::getValue)
        val unsized = strings.getValue("flash_file_size_unknown")
        val file = listOf("flash_success_file_unsized", "flash_stopped_after_write_file_unsized").map(strings::getValue)
        val built = done.map { joinSentences(it) } + done.map { joinSentences(it, wait) } + erase.map { joinSentences(it) } +
            file.map { joinSentences(it, unsized) } + file.map { joinSentences(it, unsized, wait) }
        for (message in built) {
            assertEquals(message, emptyMap<Rule, String>(), violations(message))
            // A part's last word followed straight by the next part's first: two sentences run together.
            for (part in done + wait + unsized) {
                val at = message.indexOf(part)
                if (at > 0) assertTrue("no full stop before \"$part\" in \"$message\"", message.substring(0, at).trimEnd().last() in ".!?…")
            }
        }
        assertEquals(done.size * 2 + erase.size + file.size * 2, built.size)
    }

    /** Every message the screen builds after a stop whose erase didn't finish, in every state, follows the rules. */
    @Test fun everyStopEraseMessageReadsRight() {
        val strings = entries(stringsFile()).associate { it.name to it.text }
        val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        val flags = listOf(false, true)
        var built = 0
        for (failure in com.merrimentlabs.bookmend.usb.EraseFailure.entries) for (written in flags) for (wiped in flags) for (unplugged in flags) {
            val message = com.merrimentlabs.bookmend.ui.screens.stopEraseOutcome(failure, written, wiped, unplugged) { strings.getValue(names.getValue(it)) }.words
            assertEquals(message, emptyMap<Rule, String>(), violations(message))
            built++
        }
        assertEquals(com.merrimentlabs.bookmend.usb.EraseFailure.entries.size * 8, built)
    }

    @Test fun decodingUndoesAndroidEscapes() {
        assertEquals("Google's catalog", decodeAndroid("Google\\'s catalog"))
        assertEquals("a\nb", decodeAndroid("a\\nb"))
        assertEquals("…", decodeAndroid("\\u2026"))
        assertEquals("  padded  ", decodeAndroid("\"  padded  \""))
        assertFalse(decodeAndroid("\\\"quoted\\\"").contains('\\'))
    }
}

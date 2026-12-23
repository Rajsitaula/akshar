/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.voicebench

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * Kotlin port of `benchmarks/voice/tools/voice_normalize.py`, normalisation version
 * [VERSION]. It exists only so the developer utility can show a number on the phone. The number of
 * record is the one the Python scorer computes from the exported file.
 *
 * The port follows the Python rule list rule by rule and in the same order. [fingerprint] is
 * computed exactly like the Python `fingerprint()`, and the unit tests compare it with the value
 * pinned in `test_voice_normalize.py`, so a change of the scorer's rules fails the build here
 * until this file is updated. Text is processed by code point, as Python does.
 */
object VoiceBenchNormalizer {
    const val VERSION = "1.0.0"

    private const val ZERO_WIDTH = "\u200b\u200c\u200d\u2060\ufeff\u00ad"
    private const val DASHES = "-\u2010\u2011\u2012\u2013\u2014\u2015\u2212"
    private const val APOSTROPHES = "'\u2018\u2019\u02bc"
    private const val SPOKEN_SYMBOLS = "%\u2030&@#"
    private const val VIRAMA = "\u094d"
    private const val ANUSVARA = "\u0902"

    val RULE_NAMES: List<String> = listOf(
        "nfc", "remove_zero_width", "nukta_form", "unify_digits", "digit_grouping", "hyphen_as_space",
        "remove_punctuation", "lowercase_latin", "fold_vowel_length", "fold_sibilants", "fold_ba_va",
        "fold_nasals", "collapse_whitespace",
    )

    private val LENIENT_ONLY = setOf("fold_vowel_length", "fold_sibilants", "fold_ba_va", "fold_nasals")

    /** The scorer's profiles. Only [STRICT] and [NORMALIZED] are headline profiles. */
    enum class Profile(val id: String, val rules: List<String>) {
        STRICT("strict", listOf("nfc", "collapse_whitespace")),
        NORMALIZED("normalized", RULE_NAMES.filter { it !in LENIENT_ONLY }),
        LENIENT_ORTHOGRAPHY("lenient_orthography", RULE_NAMES),
    }

    private val DIGIT_COMMA = Regex("(?<=\\p{Nd}),(?=\\p{Nd}{2,3}(?!\\p{Nd}))")

    private val NASALS: List<Pair<String, String>> = listOf(
        "\u0919" to "\u0915\u0916\u0917\u0918",
        "\u091e" to "\u091a\u091b\u091c\u091d",
        "\u0923" to "\u091f\u0920\u0921\u0922",
        "\u0928" to "\u0924\u0925\u0926\u0927",
        "\u092e" to "\u092a\u092b\u092c\u092d",
    )
    private val NASAL_PATTERNS: List<Regex> = NASALS.map { (nasal, stops) -> Regex("$nasal$VIRAMA(?=[$stops])") }

    /**
     * Characters for which Python's `str.isdigit()` is true although they are not in category Nd
     * (superscripts, circled digits and the like), as inclusive code point ranges. Unicode 15.
     */
    private val OTHER_DIGIT_RANGES: IntArray = intArrayOf(
        0xb2, 0xb3, 0xb9, 0xb9, 0x1369, 0x1371, 0x19da, 0x19da, 0x2070, 0x2070, 0x2074, 0x2079,
        0x2080, 0x2089, 0x2460, 0x2468, 0x2474, 0x247c, 0x2488, 0x2490, 0x24ea, 0x24ea, 0x24f5, 0x24fd,
        0x24ff, 0x24ff, 0x2776, 0x277e, 0x2780, 0x2788, 0x278a, 0x2792, 0x10a40, 0x10a43,
        0x10e60, 0x10e68, 0x11052, 0x1105a, 0x1f100, 0x1f10a,
    )

    /** The probe corpus of the Python `fingerprint()`, code point for code point. */
    private val PROBE: List<String> = listOf(
        "(FTIR)\u092e\u093e\u0930\u094d\u092b\u0924 \u201c\u0915\u201d\u0932\u0947",
        "\u0917\u0930\u094d\u200d\u092f\u094c\u0901 \u0917\u0930\u094d\u092f\u094c\u0901 \u0915\u200c\u0916 " +
            "\u0915\u093c \u0929 \u0928\u093c \u0967,\u0966\u0966,\u0966\u0966\u0966 3.5 10:30 " +
            "\u0968\u0966\u0968\u096b",
        "\u0939\u094b,\u0924\u0930 \u0906\u092e\u093e-\u092c\u0941\u092c\u093e it's \u201cWiFi\u201d | " +
            "\u0965 \u0964 ?!",
        "\u096b\u0966% \u0930 & @ # \$ ~ \u00bd (\u0909\u0926\u093e\u0939\u0930\u0923) \u0921\u093e.\u0930\u093e\u092e",
        "  \u0938\u0919\u094d\u0918   \u0938\u0902\u0918 \u0906\u0901 \u0908 \u090a \u0915\u0940 \u0915\u0942 " +
            "\u0936\u0947\u0937 \u0935\u0928  ",
    )

    /** Applies the named rules in the fixed order of [RULE_NAMES]. Unknown names are an error. */
    fun applyRules(input: String, rules: Collection<String>): String {
        val active = rules.toSet()
        val unknown = active - RULE_NAMES.toSet()
        require(unknown.isEmpty()) { "unknown normalisation rules: ${unknown.sorted()}" }
        var text = input
        if ("nfc" in active) text = Normalizer.normalize(text, Normalizer.Form.NFC)
        if ("remove_zero_width" in active) {
            text = text.filterNot { it in ZERO_WIDTH }
            if ("nfc" in active) text = Normalizer.normalize(text, Normalizer.Form.NFC)
        }
        if ("nukta_form" in active) {
            text = text.replace("\u0929", "\u0928\u093c").replace("\u0931", "\u0930\u093c")
                .replace("\u0934", "\u0933\u093c")
        }
        if ("unify_digits" in active) {
            text = mapChars(text) { if (it in '\u0966'..'\u096f') '0' + (it - '\u0966') else it }
        }
        if ("digit_grouping" in active) text = DIGIT_COMMA.replace(text, "")
        if ("hyphen_as_space" in active || "remove_punctuation" in active) text = punctuation(text, active)
        if ("lowercase_latin" in active) text = text.lowercase(Locale.ROOT)
        if ("fold_vowel_length" in active) {
            text = mapChars(text) {
                when (it) {
                    '\u0908' -> '\u0907'
                    '\u090a' -> '\u0909'
                    '\u0940' -> '\u093f'
                    '\u0942' -> '\u0941'
                    else -> it
                }
            }
        }
        if ("fold_sibilants" in active) text = mapChars(text) { if (it == '\u0936' || it == '\u0937') '\u0938' else it }
        if ("fold_ba_va" in active) text = text.replace('\u0935', '\u092c')
        if ("fold_nasals" in active) {
            for (pattern in NASAL_PATTERNS) text = pattern.replace(text, ANUSVARA)
            text = text.replace('\u0901', '\u0902')
        }
        if ("collapse_whitespace" in active) text = splitWhitespace(text).joinToString(" ")
        return text
    }

    fun normalize(text: String, profile: Profile = Profile.NORMALIZED): String = applyRules(text, profile.rules)

    /** The words WER is computed on. An empty or punctuation-only text has no words. */
    fun words(text: String, profile: Profile = Profile.NORMALIZED): List<String> =
        splitWhitespace(normalize(text, profile))

    /** SHA-256 over the version and each profile's output on the probe corpus, as the scorer does. */
    fun fingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(VERSION.toByteArray(Charsets.UTF_8))
        for (profile in Profile.entries.sortedBy { it.id }) {
            digest.update("${profile.id}:${profile.rules.joinToString(",")}".toByteArray(Charsets.UTF_8))
            for (line in PROBE) {
                digest.update(applyRules(line, profile.rules).toByteArray(Charsets.UTF_8))
                digest.update('\n'.code.toByte())
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------------------------------------------------------------------------------------------

    private inline fun mapChars(text: String, transform: (Char) -> Char): String {
        val out = CharArray(text.length)
        for (i in text.indices) out[i] = transform(text[i])
        return String(out)
    }

    private fun punctuation(text: String, rules: Set<String>): String {
        val points = text.codePoints().toArray()
        val out = StringBuilder(text.length)
        val hyphenAsSpace = "hyphen_as_space" in rules
        val removePunctuation = "remove_punctuation" in rules
        for (i in points.indices) {
            val ch = points[i]
            val prev = if (i > 0) points[i - 1] else -1
            val next = if (i + 1 < points.size) points[i + 1] else -1
            when {
                isIn(ch, DASHES) -> if (hyphenAsSpace) out.append(' ') else out.appendCodePoint(ch)
                !removePunctuation -> out.appendCodePoint(ch)
                isIn(ch, APOSTROPHES) && isLetterOrMark(prev) && isLetterOrMark(next) -> Unit
                closesBeforeSuffix(ch, prev, next) -> Unit
                (ch == '.'.code || ch == ':'.code) && isPythonDigit(prev) && isPythonDigit(next) ->
                    out.appendCodePoint(ch)
                ch == '|'.code || (isPunctuation(ch) && !isIn(ch, SPOKEN_SYMBOLS)) -> out.append(' ')
                else -> out.appendCodePoint(ch)
            }
        }
        return out.toString()
    }

    private fun isIn(codePoint: Int, chars: String): Boolean =
        codePoint in 0..0xffff && chars.indexOf(codePoint.toChar()) >= 0

    private fun closesBeforeSuffix(ch: Int, prev: Int, next: Int): Boolean {
        val type = if (ch >= 0) Character.getType(ch) else -1
        val closing = ch == '"'.code || type == Character.END_PUNCTUATION.toInt() ||
            type == Character.FINAL_QUOTE_PUNCTUATION.toInt()
        return closing && (isLetterOrMark(prev) || isPythonDigit(prev)) && next in 0x0900..0x0963
    }

    /** Unicode general category L* or M*. */
    private fun isLetterOrMark(codePoint: Int): Boolean {
        if (codePoint < 0) return false
        return when (Character.getType(codePoint).toByte()) {
            Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
            Character.MODIFIER_LETTER, Character.OTHER_LETTER,
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
            else -> false
        }
    }

    /** Unicode general category P*. */
    private fun isPunctuation(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION -> true
        else -> false
    }

    /** Python `str.isdigit()` for one code point: category Nd, or a digit of another numeric type. */
    private fun isPythonDigit(codePoint: Int): Boolean {
        if (codePoint < 0) return false
        if (Character.getType(codePoint) == Character.DECIMAL_DIGIT_NUMBER.toInt()) return true
        var i = 0
        while (i < OTHER_DIGIT_RANGES.size) {
            if (codePoint >= OTHER_DIGIT_RANGES[i] && codePoint <= OTHER_DIGIT_RANGES[i + 1]) return true
            i += 2
        }
        return false
    }

    /** Python `str.isspace()` for one UTF-16 unit (all such characters are in the basic plane). */
    private fun isPythonSpace(c: Char): Boolean = when (c) {
        '\t', '\n', '\u000b', '\u000c', '\r', '\u001c', '\u001d', '\u001e', '\u001f', ' ', '\u0085', '\u00a0',
        '\u1680', '\u2028', '\u2029', '\u202f', '\u205f', '\u3000' -> true
        else -> c in '\u2000'..'\u200a'
    }

    /** Python `str.split()` with no argument. */
    private fun splitWhitespace(text: String): List<String> {
        val out = ArrayList<String>()
        var start = -1
        for (i in text.indices) {
            if (isPythonSpace(text[i])) {
                if (start >= 0) {
                    out.add(text.substring(start, i))
                    start = -1
                }
            } else if (start < 0) {
                start = i
            }
        }
        if (start >= 0) out.add(text.substring(start))
        return out
    }
}

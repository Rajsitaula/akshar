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

package org.akshar.linguistics

/**
 * Platform-neutral physical (hardware) keyboard mapper for all Akshar Nepali layouts.
 *
 * Maps US-QWERTY ASCII keycaps (both unshifted and shifted) to their Devanagari Unicode output
 * for Akshar's four direct Devanagari layouts, and identifies Romanized Nepali (which routes
 * Latin characters through the IME composing and transliteration pipeline) vs English/other
 * passthrough layouts.
 *
 * Reuses [BakamanKeyMapper] verbatim for Traditional Bakaman and Preeti Half-Shift so there is a
 * single source of truth for all 47 physical Bakaman keys and 11 Preeti overrides.
 */
object NepaliHardwareKeyMapper {

    enum class Layout {
        /** Traditional Nepali Bakaman (MPP / LTK Unicode, `nepali_bakaman`). */
        BAKAMAN_TRADITIONAL,

        /** Authentic Preeti Half-Shift layout (`nepali_bakaman_preeti`). */
        BAKAMAN_PREETI,

        /** Direct Nepali Unicode Phonetic (`nepali_unicode_phonetic`, MPP mobile/desktop Romanized). */
        UNICODE_PHONETIC,

        /** Direct Nepali Alphabet (`nepali_alphabet`, Varnamala 4-row layout). */
        DIRECT_ALPHABET,

        /** Romanized Nepali transliteration (`nepali_romanized`, English letters -> Devanagari). */
        ROMANIZED,

        /** English QWERTY or any non-Nepali layout (handled natively by the OS). */
        PASSTHROUGH,
    }

    /** Resolves the hardware keyboard [Layout] for a subtype's `characters` component ID. */
    fun layoutForCharactersId(charactersLayoutId: String): Layout = when (charactersLayoutId) {
        "nepali_bakaman" -> Layout.BAKAMAN_TRADITIONAL
        "nepali_bakaman_preeti" -> Layout.BAKAMAN_PREETI
        "nepali_unicode_phonetic" -> Layout.UNICODE_PHONETIC
        "nepali_alphabet" -> Layout.DIRECT_ALPHABET
        "nepali_romanized" -> Layout.ROMANIZED
        else -> Layout.PASSTHROUGH
    }

    /** True for layouts that map physical keys directly to Devanagari code points. */
    fun isDirectDevanagariLayout(layout: Layout): Boolean = when (layout) {
        Layout.BAKAMAN_TRADITIONAL,
        Layout.BAKAMAN_PREETI,
        Layout.UNICODE_PHONETIC,
        Layout.DIRECT_ALPHABET,
        -> true
        Layout.ROMANIZED,
        Layout.PASSTHROUGH,
        -> false
    }

    /**
     * Exact physical QWERTY mapping matching `nepali_unicode_phonetic.json` (all 60 Normal/Shift
     * faces) plus standard Devanagari digits (`1..0`), MPP desktop halanta (`/` and `\`),
     * `ङ` (`|` and `<`), Danda (`.` / `>`), and joiners (`=` ZWJ / `+` ZWNJ).
     * Never emits `U+25CC` dotted circle.
     */
    private val UNICODE_PHONETIC_MAP: Map<Char, String> = mapOf(
        // Digits & joiners
        '1' to "\u0967", // १
        '2' to "\u0968", // २
        '3' to "\u0969", // ३
        '4' to "\u096A", // ४
        '5' to "\u096B", // ५
        '6' to "\u096C", // ६
        '7' to "\u096D", // ७
        '8' to "\u096E", // ८
        '9' to "\u096F", // ९
        '0' to "\u0966", // ०
        '=' to "\u200D", // ZWJ
        '+' to "\u200C", // ZWNJ

        // Row 1 (11 keys: q w e r t y u i o p [) — Normal
        'q' to "\u091F", // ट
        'w' to "\u094C", // ौ
        'e' to "\u0947", // े
        'r' to "\u0930", // र
        't' to "\u0924", // त
        'y' to "\u092F", // य
        'u' to "\u0941", // ु
        'i' to "\u093F", // ि
        'o' to "\u094B", // ो
        'p' to "\u092A", // प
        '[' to "\u0907", // इ

        // Row 1 — Shift
        'Q' to "\u0920", // ठ
        'W' to "\u0914", // औ
        'E' to "\u0948", // ै
        'R' to "\u0943", // ृ
        'T' to "\u0925", // थ
        'Y' to "\u091E", // ञ
        'U' to "\u0942", // ू
        'I' to "\u0940", // ी
        'O' to "\u0913", // ओ
        'P' to "\u092B", // फ
        '{' to "\u0908", // ई

        // Row 2 (11 keys: a s d f g h j k l ; ') — Normal
        'a' to "\u093E", // ा
        's' to "\u0938", // स
        'd' to "\u0926", // द
        'f' to "\u0909", // उ
        'g' to "\u0917", // ग
        'h' to "\u0939", // ह
        'j' to "\u091C", // ज
        'k' to "\u0915", // क
        'l' to "\u0932", // ल
        ';' to "\u090F", // ए
        '\'' to "\u0950", // ॐ

        // Row 2 — Shift
        'A' to "\u0906", // आ
        'S' to "\u0936", // श
        'D' to "\u0927", // ध
        'F' to "\u090A", // ऊ
        'G' to "\u0918", // घ
        'H' to "\u0905", // अ
        'J' to "\u091D", // झ
        'K' to "\u0916", // ख
        'L' to "\u0965", // ॥
        ':' to "\u0910", // ऐ
        '"' to "\u0903", // ः

        // Row 3 (z x c v b n m + halanta / nga / danda) — Normal
        'z' to "\u0937", // ष
        'x' to "\u0921", // ड
        'c' to "\u091A", // च
        'v' to "\u0935", // व
        'b' to "\u092C", // ब
        'n' to "\u0928", // न
        'm' to "\u092E", // म
        '/' to "\u094D", // ् (MPP Nepali Unicode Romanized desktop halanta)
        '\\' to "\u094D", // ् (halanta alias)
        '.' to "\u0964", // ।

        // Row 3 — Shift
        'Z' to "\u090B", // ऋ
        'X' to "\u0922", // ढ
        'C' to "\u091B", // छ
        'V' to "\u0901", // ँ
        'B' to "\u092D", // भ
        'N' to "\u0923", // ण
        'M' to "\u0902", // ं
        '|' to "\u0919", // ङ
        '<' to "\u0919", // ङ
        '>' to "\u0965", // ॥
    )

    /**
     * Exact physical 4-row QWERTY mapping matching `nepali_alphabet.json` (10-10-9-8 rows)
     * plus Danda (`.` / `>`), backslash halanta (`\`), and joiners (`=` ZWJ / `+` ZWNJ).
     */
    private val DIRECT_ALPHABET_MAP: Map<Char, String> = mapOf(
        // Row 0 (1..0 / !..)) — क..ञ / ा..ौ
        '1' to "\u0915", // क
        '2' to "\u0916", // ख
        '3' to "\u0917", // ग
        '4' to "\u0918", // घ
        '5' to "\u0919", // ङ
        '6' to "\u091A", // च
        '7' to "\u091B", // छ
        '8' to "\u091C", // ज
        '9' to "\u091D", // झ
        '0' to "\u091E", // ञ
        '!' to "\u093E", // ा
        '@' to "\u093F", // ि
        '#' to "\u0940", // ी
        '$' to "\u0941", // ु
        '%' to "\u0942", // ू
        '^' to "\u0943", // ृ
        '&' to "\u0947", // े
        '*' to "\u0948", // ै
        '(' to "\u094B", // ो
        ')' to "\u094C", // ौ
        '=' to "\u200D", // ZWJ
        '+' to "\u200C", // ZWNJ

        // Row 1 (q..p / Q..P) — ट..न / अ..औ
        'q' to "\u091F", // ट
        'w' to "\u0920", // ठ
        'e' to "\u0921", // ड
        'r' to "\u0922", // ढ
        't' to "\u0923", // ण
        'y' to "\u0924", // त
        'u' to "\u0925", // थ
        'i' to "\u0926", // द
        'o' to "\u0927", // ध
        'p' to "\u0928", // न
        'Q' to "\u0905", // अ
        'W' to "\u0906", // आ
        'E' to "\u0907", // इ
        'R' to "\u0908", // ई
        'T' to "\u0909", // उ
        'Y' to "\u090A", // ऊ
        'U' to "\u090F", // ए
        'I' to "\u0910", // ऐ
        'O' to "\u0913", // ओ
        'P' to "\u0914", // औ

        // Row 2 (a..l / A..L) — प..व / ऋ..ऽ
        'a' to "\u092A", // प
        's' to "\u092B", // फ
        'd' to "\u092C", // ब
        'f' to "\u092D", // भ
        'g' to "\u092E", // म
        'h' to "\u092F", // य
        'j' to "\u0930", // र
        'k' to "\u0932", // ल
        'l' to "\u0935", // व
        'A' to "\u090B", // ऋ
        'S' to "\u0902", // ं
        'D' to "\u0901", // ँ
        'F' to "\u0903", // ः
        'G' to "\u0930\u094D", // र्
        'H' to "\u094D\u0930", // ्र
        'J' to "\u0936\u094D\u0930", // श्र
        'K' to "\u0950", // ॐ
        'L' to "\u093D", // ऽ

        // Row 3 (z.., / Z..<) — श..् / द्य..॥
        'z' to "\u0936", // श
        'x' to "\u0937", // ष
        'c' to "\u0938", // स
        'v' to "\u0939", // ह
        'b' to "\u0915\u094D\u0937", // क्ष
        'n' to "\u0924\u094D\u0930", // त्र
        'm' to "\u091C\u094D\u091E", // ज्ञ
        ',' to "\u094D", // ्
        'Z' to "\u0926\u094D\u092F", // द्य
        'X' to "\u0926\u094D\u0935", // द्व
        'C' to "\u0926\u094D\u0927", // द्ध
        'V' to "\u0924\u094D\u0924", // त्त
        'B' to "\u0930\u0941", // रु
        'N' to "\u0930\u0942", // रू
        'M' to "\u0930\u094D\u200D", // र्‍
        '<' to "\u0965", // ॥

        // Helpers
        '\\' to "\u094D", // ्
        '.' to "\u0964", // ।
        '>' to "\u0965", // ॥
    )

    /**
     * Maps a US-QWERTY ASCII [asciiKey] on a direct Devanagari [layout] to its Unicode Devanagari
     * string, or returns `null` when the key has no Devanagari override (or for [Layout.ROMANIZED]
     * / [Layout.PASSTHROUGH]).
     */
    fun mapDirectKey(layout: Layout, asciiKey: Char): String? = when (layout) {
        Layout.BAKAMAN_TRADITIONAL ->
            BakamanKeyMapper.mapAsciiKey(asciiKey, BakamanKeyMapper.Variant.MPP_TRADITIONAL)
        Layout.BAKAMAN_PREETI ->
            PreetiHalfShiftKeyMapper.mapAsciiKey(asciiKey)
        Layout.UNICODE_PHONETIC -> UNICODE_PHONETIC_MAP[asciiKey]
        Layout.DIRECT_ALPHABET -> DIRECT_ALPHABET_MAP[asciiKey]
        Layout.ROMANIZED,
        Layout.PASSTHROUGH,
        -> null
    }

    /**
     * Simulates typing a physical ASCII key sequence on a direct Devanagari [layout], applying
     * [DevanagariUnicodeComposer.compose] after each key. [Layout.BAKAMAN_PREETI] always runs in
     * full Preeti Half-Shift real-time mode; [Layout.BAKAMAN_TRADITIONAL] honours [preetiIkarReorder].
     */
    fun simulateDirectTyping(
        layout: Layout,
        asciiKeys: String,
        preetiIkarReorder: Boolean = false,
    ): String {
        val fullPreeti = layout == Layout.BAKAMAN_PREETI
        val allowPreeti = fullPreeti || (preetiIkarReorder && layout == Layout.BAKAMAN_TRADITIONAL)
        val sb = StringBuilder()
        for (key in asciiKeys) {
            val output = mapDirectKey(layout, key) ?: key.toString()
            val action = DevanagariUnicodeComposer.compose(
                precedingText = sb.toString(),
                toInsert = output,
                preetiIkarReorder = allowPreeti,
                preetiFullMode = fullPreeti,
            )
            if (action.deleteCharsBeforeCursor > 0) {
                sb.setLength((sb.length - action.deleteCharsBeforeCursor).coerceAtLeast(0))
            }
            sb.append(action.insertText)
        }
        return sb.toString()
    }
}

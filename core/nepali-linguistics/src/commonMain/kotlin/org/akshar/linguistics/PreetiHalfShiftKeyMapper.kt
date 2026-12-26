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
 * Authoritative 47-key physical (US-QWERTY) mapper for Akshar's **Preeti Half-Shift** layout
 * (`nepali_bakaman_preeti`), matching `specs/layouts/preeti_half_shift.json` verbatim.
 *
 * Unlike Traditional Unicode Bakaman ([BakamanKeyMapper.Variant.MPP_TRADITIONAL]), Preeti
 * Half-Shift reproduces authentic Remington / Preeti muscle memory:
 * - Shifted consonant keys emit half-consonants (`क्`, `ख्`, `ग्`, `च्`, `ज्`, `ञ्`, `त्`, `थ्`,
 *   `ध्`, `न्`, `प्`, `ब्`, `भ्`, `म्`, `ल्`, `व्`, `श्`, `स्`, `ह्`);
 * - `0` = `ण्`, `i` = `ष्`, `I` = `क्ष्` (completed to `ण`, `ष`, `क्ष` when followed by `f`/`ा`);
 * - Unshifted `1`–`9` emit traditional Preeti letters/conjuncts (`ज्ञ`, `द्द`, `घ`, `द्ध`, `छ`,
 *   `ट`, `ठ`, `ड`, `ढ`), while Shift+`1`–`0` emit Nepali numerals `१`–`०`;
 * - `q`/`Q` = `त्र`/`त्त`, `b`/`B` = `द`/`द्य`, `.`/`>` = `।`/`श्र`, `[`/`{` = `ृ`/`र्` (post-base
 *   reph), `\`/`|` = `्`/`्र` (paden), `m`/`M` = Preeti hook modifier / `ः`.
 *
 * Every key output is designed to flow through [DevanagariUnicodeComposer.compose] with
 * `preetiFullMode = true` so the editor always receives valid, canonical NFC Nepali Unicode
 * (never legacy Preeti font bytes and never internal sentinel characters).
 */
object PreetiHalfShiftKeyMapper {

    /**
     * Internal sentinel produced by physical unshifted `m` to trigger traditional Preeti hook
     * composition (`km` -> `फ`, `Km` -> `फ्`, `em` -> `झ`, `Em` -> `झ्`, `pm` -> `ऊ`, `qm` -> `क्र`,
     * `Qm` -> `क्त`). Swallowed by [DevanagariUnicodeComposer.compose] when no valid base precedes
     * it, so it never enters editor text.
     */
    const val HOOK_CHAR: Char = '\uE000'
    const val HOOK_STRING: String = "\uE000"

    /** Number of physical keys covered by the layout. */
    const val KEY_COUNT: Int = 47

    private val NORMAL: Map<Char, String> = mapOf(
        '`' to "\u091E", // ञ
        '1' to "\u091C\u094D\u091E", // ज्ञ
        '2' to "\u0926\u094D\u0926", // द्द
        '3' to "\u0918", // घ
        '4' to "\u0926\u094D\u0927", // द्ध
        '5' to "\u091B", // छ
        '6' to "\u091F", // ट
        '7' to "\u0920", // ठ
        '8' to "\u0921", // ड
        '9' to "\u0922", // ढ
        '0' to "\u0923\u094D", // ण्
        '-' to "(",
        '=' to ".",

        'q' to "\u0924\u094D\u0930", // त्र
        'w' to "\u0927", // ध
        'e' to "\u092D", // भ
        'r' to "\u091A", // च
        't' to "\u0924", // त
        'y' to "\u0925", // थ
        'u' to "\u0917", // ग
        'i' to "\u0937\u094D", // ष्
        'o' to "\u092F", // य
        'p' to "\u0909", // उ
        '[' to "\u0943", // ृ
        ']' to "\u0947", // े
        '\\' to "\u094D", // ्

        'a' to "\u092C", // ब
        's' to "\u0915", // क
        'd' to "\u092E", // म
        'f' to "\u093E", // ा
        'g' to "\u0928", // न
        'h' to "\u091C", // ज
        'j' to "\u0935", // व
        'k' to "\u092A", // प
        'l' to "\u093F", // ि
        ';' to "\u0938", // स
        '\'' to "\u0941", // ु

        'z' to "\u0936", // श
        'x' to "\u0939", // ह
        'c' to "\u0905", // अ
        'v' to "\u0916", // ख
        'b' to "\u0926", // द
        'n' to "\u0932", // ल
        'm' to HOOK_STRING, // Preeti right-side hook modifier
        ',' to ",",
        '.' to "\u0964", // ।
        '/' to "\u0930", // र
    )

    private val SHIFT: Map<Char, String> = mapOf(
        '~' to "\u091E\u094D", // ञ्
        '!' to "\u0967", // १
        '@' to "\u0968", // २
        '#' to "\u0969", // ३
        '$' to "\u096A", // ४
        '%' to "\u096B", // ५
        '^' to "\u096C", // ६
        '&' to "\u096D", // ७
        '*' to "\u096E", // ८
        '(' to "\u096F", // ९
        ')' to "\u0966", // ०
        '_' to ")",
        '+' to "\u0902", // ं

        'Q' to "\u0924\u094D\u0924", // त्त
        'W' to "\u0927\u094D", // ध्
        'E' to "\u092D\u094D", // भ्
        'R' to "\u091A\u094D", // च्
        'T' to "\u0924\u094D", // त्
        'Y' to "\u0925\u094D", // थ्
        'U' to "\u0917\u094D", // ग्
        'I' to "\u0915\u094D\u0937\u094D", // क्ष्
        'O' to "\u0907", // इ
        'P' to "\u090F", // ए
        '{' to "\u0930\u094D", // र् (post-base reph in preetiFullMode)
        '}' to "\u0948", // ै
        '|' to "\u094D\u0930", // ्र (paden)

        'A' to "\u092C\u094D", // ब्
        'S' to "\u0915\u094D", // क्
        'D' to "\u092E\u094D", // म्
        'F' to "\u0901", // ँ
        'G' to "\u0928\u094D", // न्
        'H' to "\u091C\u094D", // ज्
        'J' to "\u0935\u094D", // व्
        'K' to "\u092A\u094D", // प्
        'L' to "\u0940", // ी
        ':' to "\u0938\u094D", // स्
        '"' to "\u0942", // ू

        'Z' to "\u0936\u094D", // श्
        'X' to "\u0939\u094D", // ह्
        'C' to "\u090B", // ऋ
        'V' to "\u0916\u094D", // ख्
        'B' to "\u0926\u094D\u092F", // द्य
        'N' to "\u0932\u094D", // ल्
        'M' to "\u0903", // ः
        '<' to "?",
        '>' to "\u0936\u094D\u0930", // श्र
        '?' to "\u0930\u0941", // रु
    )

    /** All 47 unshifted physical ASCII keys in row order. */
    val normalKeys: List<Char> get() = NORMAL.keys.toList()

    /** All 47 shifted physical ASCII keys in row order. */
    val shiftKeys: List<Char> get() = SHIFT.keys.toList()

    /** Maps a US-QWERTY ASCII keycap (normal or shifted) to its Preeti Half-Shift key output. */
    fun mapAsciiKey(key: Char): String? = NORMAL[key] ?: SHIFT[key]

    /**
     * Simulates typing a Preeti Half-Shift physical key sequence, applying
     * [DevanagariUnicodeComposer.compose] in `preetiFullMode = true` after every keystroke.
     * Keys outside the 47-key block (such as space, newline, or already-composed Devanagari
     * long-press strings) pass through the composer verbatim.
     */
    fun typeSequence(keys: String): String {
        val sb = StringBuilder(keys.length * 2)
        for (key in keys) {
            val output = mapAsciiKey(key) ?: key.toString()
            val action = DevanagariUnicodeComposer.compose(
                precedingText = sb.toString(),
                toInsert = output,
                preetiIkarReorder = true,
                preetiFullMode = true,
            )
            if (action.deleteCharsBeforeCursor > 0) {
                sb.setLength((sb.length - action.deleteCharsBeforeCursor).coerceAtLeast(0))
            }
            sb.append(action.insertText)
        }
        return sb.toString()
    }

    /**
     * Simulates typing a sequence of discrete virtual key outputs (each string representing one
     * virtual key tap or long-press popup selection) through Preeti Half-Shift real-time composition.
     */
    fun typeKeyOutputs(outputs: List<String>): String {
        val sb = StringBuilder(outputs.size * 2)
        for (output in outputs) {
            val action = DevanagariUnicodeComposer.compose(
                precedingText = sb.toString(),
                toInsert = output,
                preetiIkarReorder = true,
                preetiFullMode = true,
            )
            if (action.deleteCharsBeforeCursor > 0) {
                sb.setLength((sb.length - action.deleteCharsBeforeCursor).coerceAtLeast(0))
            }
            sb.append(action.insertText)
        }
        return sb.toString()
    }

    /**
     * Spoken accessibility description for Devanagari half-consonants, reph, paden, halant, and
     * standalone matras so TalkBack and web screen readers announce e.g. `"आधा क"` instead of
     * reading raw code point sequences. Returns `null` when default platform announcement is best.
     */
    fun accessibleKeyDescription(rawLabel: String): String? {
        val label = rawLabel.replace("\u25CC", "")
        if (label.isEmpty()) return null
        return when (label) {
            "\u0930\u094D" -> "रेफ (र्)"
            "\u0930\u094D\u200D" -> "आधा र (र्‍)"
            "\u094D\u0930" -> "पदेन र (्र)"
            "\u094D" -> "हलन्त (्)"
            "\u093E" -> "आकार (ा)"
            "\u093F" -> "ह्रस्व इकार (ि)"
            "\u0940" -> "दीर्घ ईकार (ी)"
            "\u0941" -> "ह्रस्व उकार (ु)"
            "\u0942" -> "दीर्घ ऊकार (ू)"
            "\u0943" -> "ऋकार (ृ)"
            "\u0947" -> "एकार (े)"
            "\u0948" -> "ऐकार (ै)"
            "\u094B" -> "ओकार (ो)"
            "\u094C" -> "औकार (ौ)"
            "\u0901" -> "चन्द्रबिन्दु (ँ)"
            "\u0902" -> "अनुस्वार (ं)"
            "\u0903" -> "विसर्ग (ः)"
            "\u0964" -> "पूर्णविराम (।)"
            "\u0965" -> "दोहोरो पूर्णविराम (॥)"
            else -> {
                if (label.length >= 2 && label[label.length - 1] == DevanagariScript.VIRAMA &&
                    DevanagariScript.isConsonant(label[0])
                ) {
                    val base = label.substring(0, label.length - 1)
                    "आधा $base"
                } else {
                    null
                }
            }
        }
    }
}

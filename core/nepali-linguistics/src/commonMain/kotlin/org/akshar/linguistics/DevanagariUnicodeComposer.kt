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

import org.akshar.linguistics.DevanagariScript.NUKTA
import org.akshar.linguistics.DevanagariScript.VIRAMA
import org.akshar.linguistics.DevanagariScript.VOWEL_SIGN_I
import org.akshar.linguistics.DevanagariScript.ZWJ
import org.akshar.linguistics.DevanagariScript.ZWNJ
import org.akshar.linguistics.DevanagariScript.isCombiningMark
import org.akshar.linguistics.DevanagariScript.isConsonant
import org.akshar.linguistics.DevanagariScript.isDependentVowel
import org.akshar.linguistics.DevanagariScript.isVedicMark
import org.akshar.linguistics.DevanagariScript.isVowelModifier

/**
 * Stateless composer that turns key output into well-formed logical-order Unicode Devanagari.
 *
 * The composer never needs editor state beyond the text before the cursor: every call returns a
 * [ComposeAction] (delete N code units, then insert text) which the host applies atomically.
 *
 * Behaviour:
 * - **Logical Unicode entry** (default): text is appended in logical order (`क` + `ि` = `कि`,
 *   reph `र्` before its consonant, rakar `्र` after it, ZWJ/ZWNJ after a virama, `ँ`/`ं`/`ः` after the
 *   syllable). The trailing syllable is canonicalised with [normalizeDevanagari], so for example a
 *   nukta typed after a matra or an anusvara typed before a matra is put into canonical order.
 * - **Double-virama guard**: a virama typed directly after a virama is swallowed (a ZWJ/ZWNJ in
 *   between is respected); a rakar `्र` typed after a virama becomes a plain `र`, yielding `क्र`.
 * - **Preeti ikar reorder** (opt-in on Bakaman, always active in [compose] with
 *   `preetiFullMode = true`): users of legacy Preeti/visual-order typing press `ि` *before*
 *   the consonant (cluster) it belongs to. The composer then keeps a pending `ि` and moves it behind
 *   the consonant cluster as the cluster is typed:
 *   `"" + "ि" = "ि"`, `"ि" + "स" = "सि"`, `"सि" + "्" = "स्ि"`, `"स्ि" + "त" = "स्ति"`,
 *   `"ि" + "क्ष" = "क्षि"`. When `ि` is pressed directly after a consonant or matra it is held as a
 *   pending sign written as `ZWNJ + ि` (visibly detached) until the next consonant arrives:
 *   `"व्य" + "ि" = "व्य\u200Cि"`, `"व्य\u200Cि" + "क" = "व्यकि"`.
 * - **Preeti Half-Shift full mode** (`preetiFullMode = true`): additionally performs deterministic,
 *   O(syllable) real-time Preeti contextual transformations without full-text rewrites:
 *   half-consonant stem completion (`0f -> ण`, `if -> ष`, `If -> क्ष`, `lIf -> क्षि`), post-base
 *   reph (`धम + र् -> धर्म`, `इ + र् -> ई`), composite vowels (`अा -> आ`, `आे -> ओ`, `आै -> औ`,
 *   `एे -> ऐ`, `ाे -> ो`, `ाै -> ौ`), Preeti hook modifier (`km -> फ`, `Km -> फ्`, `em -> झ`,
 *   `Em -> झ्`, `pm -> ऊ`, `qm -> क्र`, `Qm -> क्त`), and double-danda (`।। -> ॥`).
 */
object DevanagariUnicodeComposer {

    fun compose(
        precedingText: String,
        toInsert: String,
        preetiIkarReorder: Boolean = false,
        preetiFullMode: Boolean = false,
    ): ComposeAction {
        if (toInsert.isEmpty()) return ComposeAction(0, "")
        val effectivePreetiIkar = preetiIkarReorder || preetiFullMode

        // Never let the internal Preeti hook sentinel enter an editor outside preetiFullMode.
        if (toInsert.length == 1 && toInsert[0] == PreetiHalfShiftKeyMapper.HOOK_CHAR) {
            return if (preetiFullMode) composePreetiHook(precedingText) else ComposeAction(0, "")
        }

        if (preetiFullMode) {
            val preetiAction = composePreetiFull(precedingText, toInsert)
            if (preetiAction != null) return preetiAction
        }

        var insert = toInsert

        // Double-virama guard: never stack two viramas unless a ZWJ/ZWNJ separates them.
        if (insert[0] == VIRAMA && endsWithVirama(precedingText, effectivePreetiIkar)) {
            insert = insert.substring(1)
            if (insert.isEmpty()) return ComposeAction(0, "")
        }

        if (effectivePreetiIkar) {
            val reordered = composePreeti(precedingText, insert, preetiFullMode)
            if (reordered != null) return reordered
        }
        return composeCanonical(precedingText, insert)
    }

    /**
     * Canonicalises Devanagari text without any dependency on platform normalizers:
     * - precomposed nukta letters U+0958..U+095F are decomposed (they are NFC composition
     *   exclusions), while NNNA/RRA/LLLA (U+0929/U+0931/U+0934) are composed as in NFC;
     * - inside every run of combining marks the nukta comes first, followed by virama and dependent
     *   vowel signs (relative order kept), then candrabindu/anusvara/visarga, then Vedic marks.
     *
     * Text without Devanagari is returned unchanged.
     */
    fun normalizeDevanagari(text: String): String {
        if (isAlreadyCanonical(text)) return text
        return normalizeDevanagariSlow(text)
    }

    /**
     * Single-pass allocation-free check for whether [normalizeDevanagari] would return [text]
     * unchanged. Non-Devanagari text and already-canonical Devanagari return `true`.
     */
    internal fun isAlreadyCanonical(text: String): Boolean {
        val len = text.length
        var prevRank = -1
        for (i in 0 until len) {
            val c = text[i]
            if (c < '\u0900') {
                prevRank = -1
                continue
            }
            if (c <= '\u097F') {
                if (c in '\u0958'..'\u095F') return false
                val rank = devanagariBlockMarkRank(c)
                if (rank < 0) {
                    prevRank = -1
                } else {
                    if (rank < prevRank) return false
                    if (rank == 0 && prevRank < 0 && i > 0 && isComposableNuktaBase(text[i - 1])) {
                        return false
                    }
                    prevRank = rank
                }
            } else if (c in '\uA8E0'..'\uA8F1') {
                // Vedic mark in Devanagari Extended (rank 3 >= any valid prevRank 0..3).
                prevRank = 3
            } else {
                prevRank = -1
            }
        }
        return true
    }

    private fun normalizeDevanagariSlow(text: String): String {
        val decomposed = StringBuilder(text.length + 4)
        for (c in text) {
            val base = nuktaDecomposition(c)
            if (base != null) {
                decomposed.append(base)
                decomposed.append(NUKTA)
            } else {
                decomposed.append(c)
            }
        }

        val chars = decomposed.toString().toCharArray()
        var i = 0
        while (i < chars.size) {
            if (isCombiningMark(chars[i])) {
                var j = i
                while (j < chars.size && isCombiningMark(chars[j])) j++
                if (j - i > 1) sortMarkRun(chars, i, j)
                i = j
            } else {
                i++
            }
        }

        val out = StringBuilder(chars.size)
        var k = 0
        while (k < chars.size) {
            val c = chars[k]
            if (k + 1 < chars.size && chars[k + 1] == NUKTA) {
                val composed = nuktaComposition(c)
                if (composed != null) {
                    out.append(composed)
                    k += 2
                    continue
                }
            }
            out.append(c)
            k++
        }
        return out.toString()
    }

    internal fun devanagariBlockMarkRank(c: Char): Int = when {
        c in '\u0904'..'\u0939' -> -1
        c in '\u093E'..'\u094F' -> 1
        c == NUKTA -> 0
        c <= '\u0903' -> 2
        c in '\u0951'..'\u0954' -> 3
        c in '\u0955'..'\u0957' || c == '\u093A' || c == '\u093B' || c == '\u0962' || c == '\u0963' -> 1
        else -> -1
    }

    internal fun isComposableNuktaBase(c: Char): Boolean =
        c == '\u0928' || c == '\u0930' || c == '\u0933'

    fun containsDevanagari(text: CharSequence): Boolean {
        for (i in 0 until text.length) {
            if (DevanagariScript.isDevanagari(text[i])) return true
        }
        return false
    }

    /**
     * Rewrites the alternate eyelash-ra encoding `ऱ्` (RRA + VIRAMA) into the preferred Nepali
     * encoding `र्‍` (RA + VIRAMA + ZWJ). Useful for search and de-duplication.
     */
    fun toPreferredEyelashRa(text: String): String {
        if (text.indexOf(DevanagariScript.LETTER_RRA) < 0) return text
        return text.replace(DevanagariScript.EYELASH_RA_ALTERNATE, DevanagariScript.EYELASH_RA)
    }

    // ---------------------------------------------------------------------------------------------

    private fun endsWithVirama(text: String, preeti: Boolean): Boolean {
        if (text.isEmpty()) return false
        val last = text[text.length - 1]
        if (last == VIRAMA) return true
        // Preeti pending state "C्ि": the virama is logically the last sign typed.
        return preeti && last == VOWEL_SIGN_I && text.length >= 2 && text[text.length - 2] == VIRAMA
    }

    private fun composeCanonical(precedingText: String, insert: String): ComposeAction {
        val tailStart = if (isCombiningMark(insert[0])) trailingSyllableStart(precedingText) else precedingText.length
        val tail = precedingText.substring(tailStart)
        val combined = tail + insert
        val normalized = normalizeDevanagari(combined)
        if (normalized == combined) return ComposeAction(0, insert)
        var p = 0
        val max = minOf(tail.length, normalized.length)
        while (p < max && tail[p] == normalized[p]) p++
        return ComposeAction(tail.length - p, normalized.substring(p))
    }

    /** Start index of the last base character plus its trailing combining marks. */
    private fun trailingSyllableStart(text: String): Int {
        var i = text.length
        while (i > 0 && isCombiningMark(text[i - 1])) i--
        if (i > 0) i--
        return i
    }

    private fun composePreeti(
        precedingText: String,
        insert: String,
        pendingAfterMarks: Boolean = false,
    ): ComposeAction? {
        val len = precedingText.length
        val last = if (len > 0) precedingText[len - 1] else null

        // (1) A pending ikar is waiting and a consonant (cluster) arrives: move ि behind it.
        if (last == VOWEL_SIGN_I && isConsonantCluster(insert)) {
            val beforeIkar = if (len >= 2) precedingText[len - 2] else null
            if (beforeIkar == null || !isAttachableBase(precedingText, len - 2)) {
                // ZWNJ + ि is our explicit pending marker unless the ZWNJ belongs to an explicit halanta.
                val removeMarker = beforeIkar == ZWNJ && !(len >= 3 && precedingText[len - 3] == VIRAMA)
                return ComposeAction(if (removeMarker) 2 else 1, insert + VOWEL_SIGN_I)
            }
            return null
        }

        // (2) ि bound to a consonant and a virama arrives: keep ि behind the growing cluster.
        if (last == VOWEL_SIGN_I && insert[0] == VIRAMA && len >= 2 && isAttachableBase(precedingText, len - 2)) {
            return ComposeAction(1, insert + VOWEL_SIGN_I)
        }

        // (3) ि pressed right after a consonant (or in full Preeti mode, also after a dependent
        // vowel / modifier): hold it as a visibly pending sign for the next consonant.
        if (insert.length == 1 && insert[0] == VOWEL_SIGN_I && len >= 1) {
            val holdPending = isAttachableBase(precedingText, len - 1) ||
                (pendingAfterMarks && last != null && (isDependentVowel(last) || isVowelModifier(last)))
            if (holdPending) {
                return ComposeAction(0, "$ZWNJ$VOWEL_SIGN_I")
            }
        }
        return null
    }

    /**
     * Real-time Preeti Half-Shift contextual transforms (strictly O(syllable), zero regexes):
     * - Half-consonant stem completion: `C् + ा -> C`, `C्ि + ा -> Cि` (`0f -> ण`, `if -> ष`, `If -> क्ष`, `lIf -> क्षि`).
     * - Composite vowels & matras: `अ+ा -> आ`, `आ+े -> ओ`, `आ+ै -> औ`, `ए+े -> ऐ`, `ा+े -> ो`, `ा+ै -> ौ`, `े+ा -> ो`, `ै+ा -> ौ`.
     * - Post-base reph (`toInsert == "र्"`): `इ+र् -> ई`, `...<syllable> + र् -> ...र्<syllable>`.
     * - Double danda: `। + । -> ॥`.
     */
    private fun composePreetiFull(precedingText: String, toInsert: String): ComposeAction? {
        val len = precedingText.length
        if (len == 0) return null
        val last = precedingText[len - 1]

        // 1. Half-consonant completion & vowel/matra combinations triggered by `ा` (f key).
        if (toInsert == "\u093E") {
            return when {
                // Half consonant + ा -> full consonant (0f=ण, if=ष, If=क्ष, Sf=क, ...).
                last == VIRAMA && len >= 2 && isAttachableBase(precedingText, len - 2) ->
                    ComposeAction(1, "")
                // Pending pre-base ikar on a half consonant + ा -> full consonant + ि (lIf=क्षि, l0f=णि, lif=षि).
                last == VOWEL_SIGN_I && len >= 3 && precedingText[len - 2] == VIRAMA &&
                    isAttachableBase(precedingText, len - 3) ->
                    ComposeAction(2, VOWEL_SIGN_I.toString())
                // अ + ा -> आ (cf)
                last == '\u0905' -> ComposeAction(1, "\u0906")
                // े + ा -> ो, ै + ा -> ौ
                last == '\u0947' -> ComposeAction(1, "\u094B")
                last == '\u0948' -> ComposeAction(1, "\u094C")
                else -> null
            }
        }

        // 2. Matra `े` (] key): आ+े -> ओ (cf]), ए+े -> ऐ (P]), ा+े -> ो (f]).
        if (toInsert == "\u0947") {
            return when (last) {
                '\u0906' -> ComposeAction(1, "\u0913") // ओ
                '\u090F' -> ComposeAction(1, "\u0910") // ऐ
                '\u093E' -> ComposeAction(1, "\u094B") // ो
                else -> null
            }
        }

        // 3. Matra `ै` (} key): आ+ै -> औ (cf}), ा+ै -> ौ (f}).
        if (toInsert == "\u0948") {
            return when (last) {
                '\u0906' -> ComposeAction(1, "\u0914") // औ
                '\u093E' -> ComposeAction(1, "\u094C") // ौ
                else -> null
            }
        }

        // 4. Double danda: । + । -> ॥ (..).
        if (toInsert == "\u0964" && last == '\u0964') {
            return ComposeAction(1, "\u0965")
        }

        // 5. Post-base reph `{` (`र्` = U+0930 U+094D).
        if (toInsert == "\u0930\u094D") {
            // O + { = इ + र् -> ई
            if (last == '\u0907') {
                return ComposeAction(1, "\u0908")
            }
            // Scan backwards across trailing combining marks and the consonant cluster of the last syllable.
            var pos = len
            while (pos > 0 && isCombiningMark(precedingText[pos - 1])) {
                // Do not jump backwards over a trailing bare virama (half consonant with no full consonant yet).
                if (precedingText[pos - 1] == VIRAMA && pos == len) return null
                pos--
            }
            if (pos == 0 || !isConsonant(precedingText[pos - 1])) {
                return null
            }
            // Walk across preceding consonants joined by virama (C + ् + C), stopping before an existing reph (र्).
            var clusterStart = pos - 1
            while (clusterStart >= 2 && precedingText[clusterStart - 1] == VIRAMA) {
                val prevIdx = if (precedingText[clusterStart - 2] == NUKTA && clusterStart >= 3) {
                    clusterStart - 3
                } else {
                    clusterStart - 2
                }
                if (prevIdx < 0 || !isConsonant(precedingText[prevIdx])) break
                // Stop if prevIdx is already a reph `र + ्` (so we don't jump before an existing reph).
                if (precedingText[prevIdx] == '\u0930' && prevIdx == clusterStart - 2) break
                clusterStart = prevIdx
            }
            val syllable = precedingText.substring(clusterStart)
            return ComposeAction(syllable.length, "\u0930\u094D$syllable")
        }

        return null
    }

    /**
     * Preeti right-side hook modifier (`m` key = `\uE000`):
     * `प -> फ`, `प् -> फ्`, `भ -> झ`, `भ् -> झ्`, `उ -> ऊ`, `त्र -> क्र`, `त्त -> क्त`,
     * preserving a trailing `ि` (or other dependent vowel sign) so `lkm -> फि`, `lem -> झि`,
     * `lqm -> क्रि`, `lQm -> क्ति` work seamlessly.
     */
    private fun composePreetiHook(precedingText: String): ComposeAction {
        val len = precedingText.length
        if (len == 0) return ComposeAction(0, "")

        // Peel optional trailing dependent vowel signs (e.g. `ि` from pre-base `l` before `k/e/q/Q`).
        var baseEnd = len
        while (baseEnd > 0 && isDependentVowel(precedingText[baseEnd - 1])) {
            baseEnd--
        }
        val trailingVowels = precedingText.substring(baseEnd)
        if (baseEnd == 0) return ComposeAction(0, "")

        // 3-char bases: त्र -> क्र (qm), त्त -> क्त (Qm)
        if (baseEnd >= 3) {
            val last3 = precedingText.substring(baseEnd - 3, baseEnd)
            val replaced3 = when (last3) {
                "\u0924\u094D\u0930" -> "\u0915\u094D\u0930" // त्र -> क्र
                "\u0924\u094D\u0924" -> "\u0915\u094D\u0924" // त्त -> क्त
                else -> null
            }
            if (replaced3 != null) {
                return ComposeAction(3 + trailingVowels.length, replaced3 + trailingVowels)
            }
        }

        // 2-char half bases: प् -> फ् (Km), भ् -> झ् (Em)
        if (baseEnd >= 2 && precedingText[baseEnd - 1] == VIRAMA) {
            val replaced2 = when (precedingText[baseEnd - 2]) {
                '\u092A' -> "\u092B\u094D" // प् -> फ्
                '\u092D' -> "\u091D\u094D" // भ् -> झ्
                else -> null
            }
            if (replaced2 != null) {
                return ComposeAction(2 + trailingVowels.length, replaced2 + trailingVowels)
            }
        }

        // 1-char bases: प -> फ (km), भ -> झ (em), उ -> ऊ (pm)
        val replaced1 = when (precedingText[baseEnd - 1]) {
            '\u092A' -> "\u092B" // प -> फ
            '\u092D' -> "\u091D" // भ -> झ
            '\u0909' -> "\u090A" // उ -> ऊ
            else -> null
        }
        if (replaced1 != null) {
            return ComposeAction(1 + trailingVowels.length, replaced1 + trailingVowels)
        }

        return ComposeAction(0, "")
    }

    /** True if [index] holds a consonant, optionally followed by a nukta at [index]. */
    private fun isAttachableBase(text: String, index: Int): Boolean {
        if (index < 0 || index >= text.length) return false
        val c = text[index]
        if (isConsonant(c)) return true
        return c == NUKTA && index >= 1 && isConsonant(text[index - 1])
    }

    /** Matches `C ़? (् (ZWJ|ZWNJ)? C ़?)* ्?` exactly, i.e. a bare consonant or conjunct key output. */
    private fun isConsonantCluster(s: String): Boolean {
        var i = 0
        if (i >= s.length || !isConsonant(s[i])) return false
        i++
        while (i < s.length) {
            val c = s[i]
            when {
                c == NUKTA && isConsonant(s[i - 1]) -> i++
                c == VIRAMA -> {
                    i++
                    if (i < s.length && (s[i] == ZWJ || s[i] == ZWNJ)) i++
                    if (i < s.length) {
                        if (!isConsonant(s[i])) return false
                        i++
                    }
                }
                else -> return false
            }
        }
        return true
    }

    private fun markRank(c: Char): Int = when {
        c == NUKTA -> 0
        c == VIRAMA || isDependentVowel(c) -> 1
        isVowelModifier(c) -> 2
        isVedicMark(c) -> 3
        else -> 1
    }

    /** Stable insertion sort of `chars[from until to]` by [markRank]. */
    private fun sortMarkRun(chars: CharArray, from: Int, to: Int) {
        for (i in from + 1 until to) {
            val c = chars[i]
            val rank = markRank(c)
            var j = i - 1
            while (j >= from && markRank(chars[j]) > rank) {
                chars[j + 1] = chars[j]
                j--
            }
            chars[j + 1] = c
        }
    }

    private fun nuktaDecomposition(c: Char): Char? = when (c) {
        '\u0929' -> '\u0928'
        '\u0931' -> '\u0930'
        '\u0934' -> '\u0933'
        '\u0958' -> '\u0915'
        '\u0959' -> '\u0916'
        '\u095A' -> '\u0917'
        '\u095B' -> '\u091C'
        '\u095C' -> '\u0921'
        '\u095D' -> '\u0922'
        '\u095E' -> '\u092B'
        '\u095F' -> '\u092F'
        else -> null
    }

    private fun nuktaComposition(c: Char): Char? = when (c) {
        '\u0928' -> '\u0929'
        '\u0930' -> '\u0931'
        '\u0933' -> '\u0934'
        else -> null
    }
}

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

import org.akshar.linguistics.DevanagariScript.VIRAMA
import org.akshar.linguistics.DevanagariScript.ZWJ
import org.akshar.linguistics.DevanagariScript.ZWNJ

/**
 * Repairs ill-formed Devanagari code-point sequences in text that was not typed key by key:
 * speech-recognition output (sub-word pieces glued together), pasted text and converted text.
 *
 * [DevanagariUnicodeComposer.normalizeDevanagari] only puts the marks of one syllable in canonical
 * order. This object additionally removes sequences that cannot be rendered or that have a single
 * well-formed reading:
 * - vowel written as a base plus a sign (`अ` + `ा` is `आ`, `ा` + `े` is `ो`, `ए` + `े` is `ऐ`);
 * - the alternate eyelash-ra `ऱ्` becomes the preferred Nepali `र्` + ZWJ;
 * - a doubled sign (two identical matras, two viramas, two candrabindu) is written once;
 * - a virama directly after a vowel sign (`रि्य`), which a recogniser emits when a whole-word piece
 *   ending in a matra is followed by a piece starting with a virama, keeps the conjunct and drops
 *   the vowel sign (`र्य`); [dropViramaAfterMatra] gives the other reading for callers that can
 *   check both against a lexicon;
 * - a vowel sign directly after a virama (`र्ि`) keeps the vowel and drops the virama;
 * - a combining sign with no base (at the start of a word, or after a digit or Latin letter) is
 *   turned into the independent vowel when it is a matra and dropped otherwise;
 * - ZWJ and ZWNJ that do not follow a virama have no effect and are removed.
 *
 * Nothing here consults a lexicon and no letter is ever replaced by a different letter, so the
 * result is safe for names, loanwords and mixed-script text. The functions are idempotent.
 */
object DevanagariTextNormalizer {

    /** Normalises one whitespace-free token. Tokens without Devanagari are returned unchanged. */
    fun normalizeWord(word: String): String = normalizeWord(word, keepMatraBeforeVirama = false)

    /**
     * Like [normalizeWord], but resolves `matra + virama` by keeping the vowel sign and dropping the
     * virama (`गरि्यो` becomes `गरियो` instead of `गर्यो`).
     */
    fun dropViramaAfterMatra(word: String): String = normalizeWord(word, keepMatraBeforeVirama = true)

    /** `true` when [word] contains a vowel sign that is directly followed by a virama. */
    fun hasViramaAfterMatra(word: String): Boolean {
        for (i in 1 until word.length) {
            if (word[i] == VIRAMA && DevanagariScript.isDependentVowel(word[i - 1])) return true
        }
        return false
    }

    /**
     * Normalises every token of [text], turns no-break and other Unicode spaces into a plain space,
     * collapses runs of spaces and trims both ends. Line breaks are kept.
     */
    fun normalizeText(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var i = 0
        val n = text.length
        var pendingSpace = false
        while (i < n) {
            val c = text[i]
            if (c == '\n') {
                out.append('\n')
                pendingSpace = false
                i++
                continue
            }
            if (isSpace(c)) {
                pendingSpace = out.isNotEmpty() && out[out.length - 1] != '\n'
                i++
                continue
            }
            var j = i
            while (j < n && !isSpace(text[j]) && text[j] != '\n') j++
            if (pendingSpace) out.append(' ')
            pendingSpace = false
            out.append(normalizeWord(text.substring(i, j)))
            i = j
        }
        return out.toString()
    }

    private fun isSpace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\r' || c == '\u00A0' || c == '\u2009' || c == '\u202F' || c == '\u3000'

    private fun normalizeWord(word: String, keepMatraBeforeVirama: Boolean): String {
        if (word.isEmpty() || !DevanagariUnicodeComposer.containsDevanagari(word)) return word
        val src = DevanagariUnicodeComposer.toPreferredEyelashRa(word)
        val out = StringBuilder(src.length)
        for (index in src.indices) {
            val raw = src[index]
            val c = if (raw == DevanagariScript.LETTER_RRA) DevanagariScript.LETTER_RA else raw
            val last = if (out.isEmpty()) NO_CHAR else out[out.length - 1]
            when {
                c == ZWJ || c == ZWNJ -> {
                    // A joiner only means something directly after a virama.
                    if (last == VIRAMA) out.append(c)
                }

                c == VIRAMA -> when {
                    last == VIRAMA -> Unit
                    DevanagariScript.isConsonant(last) || last == DevanagariScript.NUKTA -> out.append(c)
                    DevanagariScript.isDependentVowel(last) && hasConsonantBefore(out, out.length - 1) -> {
                        // Only a following consonant makes the virama part of a conjunct.
                        if (!keepMatraBeforeVirama && consonantFollows(src, index + 1)) {
                            out.setLength(out.length - 1)
                            out.append(c)
                        }
                    }
                    else -> Unit
                }

                DevanagariScript.isDependentVowel(c) -> appendMatra(out, c, last)

                DevanagariScript.isVowelModifier(c) -> when {
                    last == c -> Unit
                    DevanagariScript.isVowelModifier(last) && isNasalSign(last) && isNasalSign(c) -> Unit
                    last == NO_CHAR || !DevanagariScript.isDevanagari(last) -> Unit
                    last == VIRAMA -> Unit
                    else -> out.append(c)
                }

                c == DevanagariScript.NUKTA -> {
                    if (DevanagariScript.isConsonant(last)) out.append(c)
                }

                else -> out.append(c)
            }
        }
        // A joiner left at the very end, or one that no longer follows a virama, has no effect.
        while (out.isNotEmpty() && (out[out.length - 1] == ZWJ || out[out.length - 1] == ZWNJ)) {
            out.setLength(out.length - 1)
        }
        return DevanagariUnicodeComposer.normalizeDevanagari(out.toString())
    }

    private fun appendMatra(out: StringBuilder, c: Char, last: Char) {
        when {
            last == NO_CHAR || !DevanagariScript.isDevanagari(last) && last != ZWJ && last != ZWNJ -> {
                out.append(independentVowel(c) ?: return)
            }

            last == VIRAMA -> {
                // A dead consonant cannot carry a vowel: the vowel sign wins.
                out.setLength(out.length - 1)
                out.append(c)
            }

            last == ZWJ || last == ZWNJ -> {
                // "C + virama + joiner + matra": the joiner and the virama are both stray.
                out.setLength(out.length - 1)
                if (out.isNotEmpty() && out[out.length - 1] == VIRAMA) out.setLength(out.length - 1)
                out.append(c)
            }

            DevanagariScript.isDependentVowel(last) -> {
                val fused = fuseMatras(last, c)
                if (fused != null) {
                    out.setLength(out.length - 1)
                    out.append(fused)
                }
                // Otherwise the first sign is kept and the second one is dropped.
            }

            DevanagariScript.isIndependentVowel(last) -> {
                val fused = fuseVowelAndMatra(last, c)
                if (fused != null) {
                    out.setLength(out.length - 1)
                    out.append(fused)
                }
            }

            DevanagariScript.isVowelModifier(last) -> {
                // "consonant + candrabindu + matra": canonical order puts the matra first.
                if (out.length >= 2 && DevanagariScript.isConsonant(out[out.length - 2])) {
                    out.insert(out.length - 1, c)
                }
            }

            DevanagariScript.isConsonant(last) || last == DevanagariScript.NUKTA -> out.append(c)

            else -> out.append(independentVowel(c) ?: return)
        }
    }

    private fun consonantFollows(src: String, from: Int): Boolean {
        var i = from
        while (i < src.length && (src[i] == ZWJ || src[i] == ZWNJ || src[i] == VIRAMA)) i++
        return i < src.length && DevanagariScript.isConsonant(src[i])
    }

    private fun hasConsonantBefore(out: StringBuilder, matraIndex: Int): Boolean {
        if (matraIndex < 1) return false
        val before = out[matraIndex - 1]
        return DevanagariScript.isConsonant(before) || before == DevanagariScript.NUKTA
    }

    private fun isNasalSign(c: Char): Boolean = c == DevanagariScript.CANDRABINDU || c == DevanagariScript.ANUSVARA

    private fun fuseMatras(first: Char, second: Char): Char? = when {
        first == second -> first
        first == 'ा' && second == 'े' -> 'ो'
        first == 'ा' && second == 'ै' -> 'ौ'
        first == 'े' && second == 'ा' -> 'ो'
        first == 'ै' && second == 'ा' -> 'ौ'
        else -> null
    }

    private fun fuseVowelAndMatra(vowel: Char, matra: Char): Char? = when {
        vowel == 'अ' && matra == 'ा' -> 'आ'
        vowel == 'अ' && matra == 'ो' -> 'ओ'
        vowel == 'अ' && matra == 'ौ' -> 'औ'
        vowel == 'आ' && matra == 'े' -> 'ओ'
        vowel == 'आ' && matra == 'ै' -> 'औ'
        vowel == 'ए' && matra == 'े' -> 'ऐ'
        else -> null
    }

    private fun independentVowel(matra: Char): Char? = when (matra) {
        'ा' -> 'आ'
        'ि' -> 'इ'
        'ी' -> 'ई'
        'ु' -> 'उ'
        'ू' -> 'ऊ'
        'ृ' -> 'ऋ'
        'े' -> 'ए'
        'ै' -> 'ऐ'
        'ो' -> 'ओ'
        'ौ' -> 'औ'
        else -> null
    }

    private const val NO_CHAR: Char = '\u0000'
}

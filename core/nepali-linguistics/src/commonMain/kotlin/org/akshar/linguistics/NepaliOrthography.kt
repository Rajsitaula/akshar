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

/**
 * Context-free Nepali spelling conventions that are decided by morphology and the lexicon, not by
 * how a word sounds. They are safe to apply to any producer of Devanagari words: speech
 * recognition, Romanized transliteration candidates and suggestions.
 *
 * - [normalizeEyelashRa]: `र्` + `य` is written with the eyelash-ra (`र्` + ZWJ + `य`) in native
 *   Nepali words (`गर्‍यो`, `पर्‍यो`, `पुर्‍याउनु`) and with a reph in Sanskrit loans (`कार्य`, `धैर्य`,
 *   `सूर्य`). The two cannot be told apart by sound, and many sources cannot write the joiner.
 * - [normalizePluralSuffix]: the plural suffix is `हरू`, not `हरु`.
 * - [repairSequence]: Unicode sequence repair with the lexicon choosing between the two readings
 *   of an ill-formed `matra + virama`.
 */
object NepaliOrthography {

    private const val RA = DevanagariScript.LETTER_RA
    private const val YA = '\u092F'

    /** Simple-past endings that follow a verb stem and begin with `य`. */
    private val Y_PAST_TAILS: Set<String> = setOf("यो", "यौ", "यौँ", "यौं", "योस्")

    /**
     * Returns [word] with the eyelash-ra where Nepali spelling requires it, and with a reph where an
     * eyelash-ra was written inside a word the lexicon only knows with a reph.
     *
     * The eyelash form is chosen when
     * 1. the word is a verb stem ending in `र्` followed by a past ending in `य` (`गर्` + `यो`,
     *    `गर्नुपर्` + `यो`, `नगर्` + `यौँ`), decided by [NepaliVerbForms]; or
     * 2. the lexicon has the word, or the headword it is inflected from, with the eyelash spelling
     *    (`पुर्‍याउनु`, so `पुर्याउँछ` becomes `पुर्‍याउँछ`).
     *
     * `र` that is itself the second member of a conjunct (`भित्र्याउनु`) is never touched.
     */
    fun normalizeEyelashRa(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): String {
        var result = word
        var from = 0
        while (true) {
            val at = indexOfRaViramaYa(result, from)
            if (at < 0) break
            val hasJoiner = result[at + 2] == ZWJ
            if (!hasJoiner) {
                val candidate = result.substring(0, at + 2) + ZWJ + result.substring(at + 2)
                if (prefersEyelash(candidate, at, lexicon, overlay)) result = candidate
            } else {
                val plain = result.substring(0, at + 2) + result.substring(at + 3)
                if (!prefersEyelash(result, at, lexicon, overlay) &&
                    !NepaliWordForms.isKnown(result, lexicon, overlay) &&
                    NepaliWordForms.isKnown(plain, lexicon, overlay)
                ) {
                    result = plain
                }
            }
            from = at + 2
        }
        return result
    }

    /** `true` when [word] has a `र्` + `य` cluster written without the eyelash joiner. */
    fun hasPlainRaYa(word: String): Boolean {
        var from = 0
        while (true) {
            val at = indexOfRaViramaYa(word, from)
            if (at < 0) return false
            if (word[at + 2] != ZWJ) return true
            from = at + 2
        }
    }

    /**
     * Index of a `र` that starts `र्य` or `र्` + ZWJ + `य` and is not the subjoined member of a
     * conjunct, searching from [from]; `-1` when there is none.
     */
    private fun indexOfRaViramaYa(word: String, from: Int): Int {
        var i = from
        while (i + 2 < word.length) {
            if (word[i] == RA && word[i + 1] == VIRAMA) {
                val next = word[i + 2]
                val isCluster = next == YA || (next == ZWJ && i + 3 < word.length && word[i + 3] == YA)
                val subjoined = i > 0 && word[i - 1] == VIRAMA
                if (isCluster && !subjoined) return i
            }
            i++
        }
        return -1
    }

    /** [candidate] carries the joiner after the `र्` at [at]. */
    private fun prefersEyelash(
        candidate: String,
        at: Int,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): Boolean {
        val tail = candidate.substring(at + 3)
        if (tail in Y_PAST_TAILS) {
            val verb = NepaliVerbForms.analyze(candidate, lexicon)
            if (verb != null) return true
        }
        val info = NepaliWordForms.describe(candidate, lexicon, overlay)
        val lemma = info.lemma ?: return false
        return lemma.contains(DevanagariScript.EYELASH_RA)
    }

    /**
     * Rewrites the plural suffix `हरु` as `हरू` when it is a suffix: the part before it is a known
     * word, or the part after it is a chain of case markers.
     */
    fun normalizePluralSuffix(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): String {
        var from = 2
        while (true) {
            val at = word.indexOf("हरु", from)
            if (at < 0) return word
            val stem = word.substring(0, at)
            val rest = word.substring(at + 3)
            val restIsSuffixChain = rest.isEmpty() || isPostpositionChain(rest)
            if (restIsSuffixChain && NepaliWordForms.baseLetters(stem) >= 1) {
                val stemKnown = NepaliWordForms.isKnown(stem, lexicon, overlay)
                if (stemKnown || rest.isNotEmpty()) return stem + "हरू" + rest
            }
            from = at + 3
        }
    }

    /** `true` when [text] is one or more joined postpositions (`को`, `लाई`, `मध्येका`). */
    fun isPostpositionChain(text: String): Boolean {
        if (text.isEmpty()) return false
        var rest = text
        var layers = 0
        while (rest.isNotEmpty()) {
            val match = NepaliWordForms.POSTPOSITIONS.firstOrNull { rest.startsWith(it) } ?: return false
            rest = rest.substring(match.length)
            if (++layers > 3) return false
        }
        return true
    }

    /**
     * [DevanagariTextNormalizer.normalizeWord] with one lexicon-backed decision: for an ill-formed
     * `matra + virama + consonant` the conjunct reading is the default, and the reading that keeps
     * the vowel sign is used only when it alone gives a known word.
     */
    fun repairSequence(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): String {
        if (!DevanagariUnicodeComposer.containsDevanagari(word)) return word
        val conjunct = DevanagariTextNormalizer.normalizeWord(word)
        if (!DevanagariTextNormalizer.hasViramaAfterMatra(word)) return conjunct
        val conjunctFixed = normalizeEyelashRa(conjunct, lexicon, overlay)
        if (NepaliWordForms.isKnown(conjunctFixed, lexicon, overlay)) return conjunctFixed
        val vowel = DevanagariTextNormalizer.dropViramaAfterMatra(word)
        return if (NepaliWordForms.isKnown(vowel, lexicon, overlay)) vowel else conjunctFixed
    }

    /**
     * All context-free conventions in order: sequence repair, eyelash-ra, plural suffix. Tokens
     * that are not purely Devanagari are only sequence-repaired.
     */
    fun normalizeWord(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): String {
        if (word.isEmpty()) return word
        var w = repairSequence(word, lexicon, overlay)
        if (!NepaliWordForms.isDevanagariWord(w)) return w
        if (w.indexOf(RA) >= 0) w = normalizeEyelashRa(w, lexicon, overlay)
        if (w.contains("हरु")) w = normalizePluralSuffix(w, lexicon, overlay)
        return w
    }
}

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

/** What the capitals of a typed Roman word say about it. See [RomanWordCase]. */
internal enum class RomanCaseReading {
    /** The capitals carry no meaning: the word is read exactly as its lower-case form. */
    WORD,

    /**
     * A listed name with exactly its capitals (`eSewa`). The typed form stays first, whatever was
     * learned for the lower-case letters, and nothing is committed in its place.
     */
    NAME,

    /**
     * A capital inside a word that neither language knows, or inside an abbreviation. The candidates
     * of the lower-case form are offered, the typed form stays first and nothing is committed in its
     * place.
     */
    UNCERTAIN,

    /** Words joined by capitals (`getText`): an identifier, returned as typed. */
    IDENTIFIER,
}

/**
 * The one place that decides what letter case means in Romanized typing.
 *
 * Romanized Nepali gives no letter a second meaning by its case: every reading, table, cache of
 * readings and model works on [fold]. The typed form is kept only to be offered as typed. The start
 * of a sentence, caps lock and a stray Shift therefore change nothing about the Nepali candidates.
 *
 * Only a capital directly after a small letter ([hasInnerCapital]) can mean something else, an
 * identifier. The pattern alone cannot tell `getText` from a word with a stray Shift, so [read] asks
 * what is known about the letters: a Nepali reading makes it a word, parts that are all English
 * words make it an identifier.
 */
internal object RomanWordCase {
    enum class NepaliEvidence { NONE, LOOSE, EXACT }

    private const val LOOSE_QUALITY = 0.99

    /** The lower-case form. `String.lowercase` does not depend on the locale of the device. */
    fun fold(token: String): String = token.lowercase()

    fun hasInnerCapital(token: String): Boolean {
        for (i in 1 until token.length) {
            if (token[i] in 'A'..'Z' && token[i - 1] in 'a'..'z') return true
        }
        return false
    }

    /**
     * @param query [fold] of [token], after the chat normalization of the caller.
     * @param curatedAliases `true` when the caller also reads the curated conversational aliases.
     */
    fun read(
        token: String,
        query: String,
        lexicon: NepaliCoreLexicon,
        english: EnglishWordEngine?,
        overlay: UserLexiconOverlay?,
        curatedAliases: Boolean,
    ): RomanCaseReading {
        if (!hasInnerCapital(token)) return RomanCaseReading.WORD
        // Letters without a vowel and with such a capital are written so on purpose: `kW`, `dB`, `pH`.
        if (query.none { it in "aeiou" } && english != null) return RomanCaseReading.UNCERTAIN
        if (isEnglish(query, english)) return RomanCaseReading.WORD
        return when (nepaliEvidence(query, lexicon, overlay, curatedAliases)) {
            NepaliEvidence.EXACT -> RomanCaseReading.WORD
            NepaliEvidence.LOOSE ->
                if (isJoinedEnglish(token, english)) RomanCaseReading.UNCERTAIN else RomanCaseReading.WORD
            NepaliEvidence.NONE ->
                // Without an English word list there is nothing to tell the two apart by.
                if (english == null || isJoinedEnglish(token, english)) {
                    RomanCaseReading.IDENTIFIER
                } else {
                    RomanCaseReading.UNCERTAIN
                }
        }
    }

    /** What the lexicon, the word forms and the user's own words know about the lower-case [query]. */
    fun nepaliEvidence(
        query: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
        curatedAliases: Boolean,
    ): NepaliEvidence {
        if (curatedAliases && NikitInspiredEnhancements.directCandidates(query) != null) return NepaliEvidence.EXACT
        if (overlay != null) {
            if (overlay.prefersNepaliRoman(query)) return NepaliEvidence.EXACT
            if (overlay.personalWordsMatchingRoman(query).any { it.second >= 1.0 }) return NepaliEvidence.EXACT
        }
        val matches = lexicon.lookupRomanized(query)
        if (matches.any { it.isExact }) return NepaliEvidence.EXACT
        if (matches.any { it.quality >= LOOSE_QUALITY }) return NepaliEvidence.LOOSE
        val forms = NepaliMorphologyEngine.decomposeRomanizedInflection(query, lexicon, overlay)
        return if (forms.isEmpty()) NepaliEvidence.NONE else NepaliEvidence.LOOSE
    }

    private fun isEnglish(word: String, english: EnglishWordEngine?): Boolean =
        fold(word) in EnglishCodeSwitchWords.words || english?.isKnownEnglishWord(word) == true ||
            english?.isKnownEnglishWord(word.replaceFirstChar { it.uppercaseChar() }) == true

    /** `true` when every part of [token], split before its inner capitals, is an English word. */
    private fun isJoinedEnglish(token: String, english: EnglishWordEngine?): Boolean {
        var start = 0
        for (i in 1..token.length) {
            val atEnd = i == token.length
            if (!atEnd && !(token[i] in 'A'..'Z' && token[i - 1] in 'a'..'z')) continue
            if (!isEnglish(token.substring(start, i), english)) return false
            start = i
        }
        return true
    }
}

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
package org.akshar.linguistics.context

import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.morph.MorphTag
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.NominalMorphology
import org.akshar.linguistics.morph.RootClass
import org.akshar.linguistics.numbers.NepaliDigits
import org.akshar.linguistics.numbers.NepaliNumberEngine

/**
 * What kind of word stands before the word being typed, as far as the engine can tell without a
 * language model. The order is the column order of [RomanContextClassTable]: do not change it
 * without a new table version.
 */
enum class PreviousWordKind {
    /** A number in digits or words, or a quantifier (`धेरै`, `केही`, `कति`), standing alone. */
    NUMBER,

    /** A word that ends in a case marker, a postposition or the plural marker, or such a marker alone. */
    MARKED,

    /** A form of a verb, finite or not. */
    VERB,

    /** Everything else: bare nouns and names, adjectives, particles, pronouns, unknown words. */
    OTHER,
}

/**
 * The one classification of the previous word, used alike by the keyboard and by the tool that
 * counts the table ([PreviousWordKinds.of]). It asks the number engine and [NepaliMorphology] and
 * holds no word list of its own.
 */
object PreviousWordKinds {

    /** The class token the language-model pipeline writes for a number in running text. */
    const val NUMBER_TOKEN: String = "<num>"

    /**
     * The kind of [previous]. A token of digits and letters is read as running text is cut:
     * the digits are one token and the letters the next, so `१०मा` is the marker `मा`.
     */
    fun of(previous: String, lexicon: NepaliCoreLexicon): PreviousWordKind {
        val text = lettersOf(previous) ?: return PreviousWordKind.NUMBER
        return if (text.isEmpty()) PreviousWordKind.OTHER else ofWord(text, lexicon)
    }

    /**
     * `true` when [of] would answer [PreviousWordKind.NUMBER]. It needs no lexicon, because a
     * number is decided by the number engine and the numeral roots alone. The follower term of the
     * Romanized candidates asks this, and so does the tool that counts, for the dictionary build,
     * how often a word stands directly after a number: one definition for both.
     */
    fun isNumber(previous: String): Boolean {
        val text = lettersOf(previous) ?: return true
        if (text.isEmpty()) return false
        val word = NepaliWordForms.lookupKey(DevanagariUnicodeComposer.normalizeDevanagari(text))
        return DevanagariUnicodeComposer.containsDevanagari(word) && isNumberWord(word)
    }

    /**
     * The form under which a previous word is a context of a pair table
     * ([RomanContextClassTable.Rows.WORD_AFTER_WORD]): [NUMBER_TOKEN] for a number written in
     * digits, the normalised lookup form of a Devanagari word, and `null` for anything else (a
     * Latin word, punctuation, nothing). The keyboard and the tool that counts the table both
     * ask here, so they cannot drift apart.
     */
    fun contextToken(previous: String): String? {
        val text = lettersOf(previous) ?: return NUMBER_TOKEN
        if (text.isEmpty()) return null
        val word = NepaliWordForms.lookupKey(DevanagariUnicodeComposer.normalizeDevanagari(text))
        return if (DevanagariUnicodeComposer.containsDevanagari(word)) word else null
    }

    /**
     * The letters of [previous] that decide its kind, empty when there are none, or `null` when
     * the token is a number written in digits (or the class token of one).
     */
    private fun lettersOf(previous: String): String? {
        val text = previous.trim()
        if (text.isEmpty()) return ""
        if (text == NUMBER_TOKEN) return null
        var lastDigit = -1
        for (i in text.indices) if (NepaliDigits.isDigit(text[i])) lastDigit = i
        if (lastDigit < 0) return text
        var start = lastDigit + 1
        while (start < text.length && !isLetter(text[start])) start++
        return if (start >= text.length) null else text.substring(start)
    }

    private fun isLetter(c: Char): Boolean = c in '\u0900'..'\u097F' && !NepaliDigits.isDigit(c)

    /**
     * A numeral or quantifier, for a normalised Devanagari [word]. A word the morphology lists as
     * a particle or a copula is that first: `छ` is "is" far more often than "six", and the engine
     * cannot tell the two apart from one word.
     */
    private fun isNumberWord(word: String): Boolean =
        !NominalMorphology.isParticleOrCopula(word) &&
            (NominalMorphology.isNumeralRoot(word) || NepaliNumberEngine.valueOf(word) != null)

    private fun ofWord(text: String, lexicon: NepaliCoreLexicon): PreviousWordKind {
        val word = NepaliWordForms.lookupKey(DevanagariUnicodeComposer.normalizeDevanagari(text))
        if (!DevanagariUnicodeComposer.containsDevanagari(word)) return PreviousWordKind.OTHER
        if (NominalMorphology.isParticleOrCopula(word)) {
            val marker = NominalMorphology.BOUND_MARKERS.containsKey(word)
            return if (marker) PreviousWordKind.MARKED else PreviousWordKind.OTHER
        }
        if (isNumberWord(word)) return PreviousWordKind.NUMBER
        val analysis = NepaliMorphology.recognise(word, lexicon, analyseListed = true).analysis
            ?: return PreviousWordKind.OTHER
        if (analysis.rootClass == RootClass.MARKER) return PreviousWordKind.MARKED
        if (analysis.verb != null) return PreviousWordKind.VERB
        for (morph in analysis.morphs) {
            if (morph.tag == MorphTag.CASE || morph.tag == MorphTag.POSTPOSITION || morph.tag == MorphTag.PLURAL) {
                return PreviousWordKind.MARKED
            }
        }
        return PreviousWordKind.OTHER
    }
}

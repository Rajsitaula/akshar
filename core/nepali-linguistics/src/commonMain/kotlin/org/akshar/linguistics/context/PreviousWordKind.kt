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
        val text = previous.trim()
        if (text.isEmpty()) return PreviousWordKind.OTHER
        if (text == NUMBER_TOKEN) return PreviousWordKind.NUMBER
        var lastDigit = -1
        for (i in text.indices) if (NepaliDigits.isDigit(text[i])) lastDigit = i
        if (lastDigit >= 0) {
            var start = lastDigit + 1
            while (start < text.length && !isLetter(text[start])) start++
            return if (start >= text.length) PreviousWordKind.NUMBER else ofWord(text.substring(start), lexicon)
        }
        return ofWord(text, lexicon)
    }

    private fun isLetter(c: Char): Boolean = c in '\u0900'..'\u097F' && !NepaliDigits.isDigit(c)

    private fun ofWord(text: String, lexicon: NepaliCoreLexicon): PreviousWordKind {
        val word = NepaliWordForms.lookupKey(DevanagariUnicodeComposer.normalizeDevanagari(text))
        if (!DevanagariUnicodeComposer.containsDevanagari(word)) return PreviousWordKind.OTHER
        // A word the morphology lists as a particle or a copula is that first: `छ` is "is" far more
        // often than "six", and the engine cannot tell the two apart from one word.
        if (NominalMorphology.isParticleOrCopula(word)) {
            val marker = NominalMorphology.BOUND_MARKERS.containsKey(word)
            return if (marker) PreviousWordKind.MARKED else PreviousWordKind.OTHER
        }
        if (NominalMorphology.isNumeralRoot(word) || NepaliNumberEngine.valueOf(word) != null) {
            return PreviousWordKind.NUMBER
        }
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

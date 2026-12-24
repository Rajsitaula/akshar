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

import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.RootLexicon
import org.akshar.linguistics.morph.Spelling
import org.akshar.linguistics.morph.VerbMorphology
import org.akshar.linguistics.morph.VerbTense

/**
 * Recognises inflected Nepali verb forms written in Devanagari and says whether a form can end a
 * sentence.
 *
 * This is the sentence-level view of a verb form that punctuation restoration, agreement checks and
 * conservative correction need. The paradigm itself (tenses, persons, negatives, passives, compound
 * verbs, honorific `नु` + `हुनु` and obligation `नु` + `पर्नु`) lives in [NepaliMorphology], the one
 * morphological engine of the project; nothing about endings or stems is decided here.
 */
object NepaliVerbForms {

    /** Whether a verb form can close a sentence. */
    enum class Finiteness {
        /** A finite form: `गर्छ`, `गयो`, `आउनुहोस्`, `छैन`. */
        FINITE,

        /**
         * A form that is finite in one reading and dependent in another: `गए` (they went, or "if
         * one goes"), `गर` (do!, or a noun), `गइन` (she did not go).
         */
        WEAK,

        /** Participles, infinitives and converbs: `गरेको`, `गर्न`, `गरेर`, `जाँदै`. */
        NON_FINITE,
    }

    enum class Person { FIRST_SINGULAR, FIRST_PLURAL, SECOND, THIRD, HONORIFIC, UNKNOWN }

    class Analysis(
        /** The dictionary form (`गर्नु`) the word belongs to. */
        val infinitive: String,
        val finiteness: Finiteness,
        val person: Person,
        val isImperative: Boolean,
        val isNegative: Boolean,
    )

    /** Analyses [word] (canonical Devanagari, one token) or returns `null` when it is not a verb form. */
    fun analyze(word: String, lexicon: NepaliCoreLexicon): Analysis? {
        val reading = VerbMorphology.read(word, RootLexicon(lexicon, weakRoots = false)) ?: return null
        // गर्दैछ is two words; NepaliPadayog separates them.
        if (reading.spelling == Spelling.JOINED) return null
        val f = reading.features
        // A ranked headword is not re-read as a form of a verb that only the unranked extended
        // list knows: `माला`, `छाला` and `रेडियो` are nouns, not forms of `मानु`, `छानु`, `रेड्नु`.
        if (!reading.ranked) {
            val own = lexicon.entry(word)
            if (own != null && !own.isExtendedVocabulary) return null
        }
        return Analysis(reading.verbInfinitive, f.finiteness, f.person, f.isImperative, f.isNegative)
    }

    /** `true` when [word] is a finite verb form (strong reading only). */
    fun isFinite(word: String, lexicon: NepaliCoreLexicon): Boolean =
        analyze(word, lexicon)?.finiteness == Finiteness.FINITE

    /**
     * The infinitive in [lexicon] for a bare verb stem as it appears before a consonant-initial
     * ending (`गर्`, `खा`, `आउ`, `फर्क`), or `null`.
     */
    fun infinitiveOfStem(rawStem: String, lexicon: NepaliCoreLexicon): String? {
        val reading = VerbMorphology.read(rawStem + "नु", RootLexicon(lexicon, weakRoots = false)) ?: return null
        return reading.verbInfinitive.takeIf { reading.features.tense == VerbTense.INFINITIVE }
    }
}

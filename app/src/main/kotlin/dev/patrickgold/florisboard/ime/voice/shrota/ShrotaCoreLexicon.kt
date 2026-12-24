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


package dev.patrickgold.florisboard.ime.voice.shrota

import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine

/**
 * Backs the voice decoder's [ShrotaLexicon] with Akshar's own Nepali dictionary: a word counts as
 * known when the dictionary lists it or when the morphology engine recognizes it as a listed stem
 * plus a regular ending (postpositions, plural, verb endings).
 *
 * Words the dictionary flags as possibly offensive are reported as unknown. Dictation still
 * writes them when they are clearly spoken; the decoder just never prefers one over a similar
 * sounding word.
 *
 * [lexicon] is read on every call so the adapter follows the keyboard's dictionary as it loads.
 */
class ShrotaCoreLexicon(private val lexicon: () -> NepaliCoreLexicon) : ShrotaLexicon {
    private companion object {
        const val MIN_INFLECTED_LENGTH = 3

        // Lexicon frequencies run from 1 to 1000; the long tail of ordinary words sits near the middle.
        const val ORDINARY_FREQUENCY = 500
        const val TOP_FREQUENCY = 1000
    }

    override fun contains(word: String): Boolean {
        val current = lexicon()
        val entry = current.entry(word)
        if (entry != null) return !entry.isPossiblyOffensive
        return word.length >= MIN_INFLECTED_LENGTH &&
            NepaliMorphologyEngine.isValidInflectedDevanagari(word, current)
    }

    /** 0 for an ordinary or unknown word, rising to 1 for the most frequent dictionary words. */
    override fun commonness(word: String): Float {
        val current = lexicon()
        val entry = current.entry(word) ?: stemOf(word)?.let { current.entry(it) } ?: return 0f
        if (entry.isPossiblyOffensive) return 0f
        val above = (entry.frequency - ORDINARY_FREQUENCY).toFloat() / (TOP_FREQUENCY - ORDINARY_FREQUENCY)
        return above.coerceIn(0f, 1f)
    }

    /**
     * The listed stem of a regular inflected form (`काठमाडौंबाट` gives `काठमाडौं`), or null when [word]
     * has no such split or its stem is flagged as possibly offensive. A language model that has never
     * seen the inflected form can then score it through its stem.
     */
    override fun stemOf(word: String): String? {
        if (word.length < MIN_INFLECTED_LENGTH) return null
        val current = lexicon()
        val stem = NepaliMorphologyEngine.decomposeDevanagari(word, current)?.first ?: return null
        if (stem.isEmpty() || stem == word) return null
        return if (current.entry(stem)?.isPossiblyOffensive == true) null else stem
    }
}

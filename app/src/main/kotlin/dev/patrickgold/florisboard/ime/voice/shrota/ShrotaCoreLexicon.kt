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

import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology

/**
 * Backs the voice decoder's [ShrotaLexicon] with Akshar's own Nepali dictionary: a word counts as
 * known when the dictionary lists it or when the morphology engine recognizes it as a listed stem
 * plus a regular ending (postpositions, plural, verb endings).
 *
 * What the decoder may favour is not decided here. Every listed word is put to the lexicon's
 * eligibility policy for [LexiconFeature.VOICE_RECOGNITION] and [bonusShare] reports the answer:
 * the full known-word bonus for an ordinary word, a reduced one for a penalized word (rare,
 * regional, unverified), none for a word the decoder must not prefer (a fragment, a confirmed
 * misspelling, and by default a possibly offensive word).
 *
 * No answer is a ban. Dictation still writes any word that is clearly spoken, listed or not; the
 * decoder just never prefers an unfavoured word over a similar sounding one.
 *
 * [lexicon] is read on every call so the adapter follows the keyboard's dictionary as it loads.
 * [allowOffensive] is the user's setting for offensive suggestions, and [overlay] the words the
 * user has taught the keyboard, which count as ordinary known words whatever their tier.
 * [strictMorphology] asks the morphology engine's strict question for an unlisted word (standard
 * and accepted variant spellings of a form whose root is believed), instead of the lenient check
 * that also accepts joined and misspelt forms. The decoder remembers every answer for the length
 * of a dictation, so each word is analysed once.
 * [lexicon] is the last parameter so that `ShrotaCoreLexicon { dictionary }` keeps working.
 */
class ShrotaCoreLexicon(
    private val allowOffensive: () -> Boolean = { false },
    private val overlay: () -> UserLexiconOverlay? = { null },
    private val strictMorphology: Boolean = false,
    private val lexicon: () -> NepaliCoreLexicon,
) : ShrotaLexicon {
    private companion object {
        const val MIN_INFLECTED_LENGTH = 3

        // Lexicon frequencies run from 1 to 1000; the long tail of ordinary words sits near the middle.
        const val ORDINARY_FREQUENCY = 500
        const val TOP_FREQUENCY = 1000
    }

    /** True when the decoder may give [word] any known-word bonus. */
    override fun contains(word: String): Boolean = bonusShare(word) > 0f

    /**
     * Share of the known-word bonus the decoder should give [word]: `1` for an ordinary known
     * word, between `0` and `1` for a penalized one, `0` for a word that gets no bonus. `0` never
     * forbids the word.
     */
    override fun bonusShare(word: String): Float {
        if (word.isEmpty()) return 0f
        val current = lexicon()
        val personal = overlay()
        val eligibility = current.eligibilityOf(word, LexiconFeature.VOICE_RECOGNITION, allowOffensive(), personal)
        if (eligibility != null) {
            return when (eligibility.use) {
                CandidateUse.NORMAL -> 1f
                CandidateUse.PENALIZED -> current.eligibility.voicePenalizedBonus.toFloat()
                CandidateUse.EXACT_ONLY, CandidateUse.NEVER -> 0f
            }
        }
        if (personal?.isPersonalWord(word) == true) return 1f
        if (word.length < MIN_INFLECTED_LENGTH) return 0f
        val inflected = if (strictMorphology) {
            NepaliMorphology.isRecognised(word, current, personal)
        } else {
            NepaliMorphologyEngine.isValidInflectedDevanagari(word, current)
        }
        return if (inflected) 1f else 0f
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

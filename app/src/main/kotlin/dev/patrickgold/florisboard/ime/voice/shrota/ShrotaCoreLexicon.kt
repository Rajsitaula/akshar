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
import org.akshar.linguistics.morph.Spelling

/**
 * Backs the voice decoder's [ShrotaLexicon] with Akshar's own Nepali dictionary: a word counts as
 * known when the dictionary lists it or when the morphology engine recognizes it as a listed stem
 * plus a regular ending (postpositions, plural, verb endings). The answer is the one every other
 * feature gets, [NepaliMorphology.recognise].
 *
 * What the decoder may favour is not decided here. Every listed word, and every regular form with
 * the tier its root gives it, is put to the lexicon's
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
 * A word the policy has no answer for is put to the morphology engine's strict question (the one
 * `NepaliMorphology.isRecognised` answers: standard and accepted variant spellings of a form whose
 * root is believed). With [strictMorphology] off it is the older lenient check, which also accepts
 * joined and misspelt forms; the benchmark harness uses that to compare the two. Answers come from
 * the lexicon's shared recognition cache, so each word is analysed once.
 * [protectedWords] is read by the context repair only, which never changes a word in it; it gives
 * the decoder no preference.
 * [lexicon] is the last parameter so that `ShrotaCoreLexicon { dictionary }` keeps working.
 */
class ShrotaCoreLexicon(
    private val allowOffensive: () -> Boolean = { false },
    private val overlay: () -> UserLexiconOverlay? = { null },
    private val strictMorphology: Boolean = true,
    private val protectedWords: () -> UserLexiconOverlay? = overlay,
    private val lexicon: () -> NepaliCoreLexicon,
) : ShrotaLexicon {
    private companion object {
        const val MIN_INFLECTED_LENGTH = 3
    }

    /** True when the decoder may give [word] any known-word bonus. */
    override fun contains(word: String): Boolean = bonusShare(word) > 0f

    internal fun currentLexicon(): NepaliCoreLexicon = lexicon()

    /** The words the user taught the keyboard, which a later repair must leave alone. */
    internal fun currentProtectedWords(): UserLexiconOverlay? = protectedWords()

    internal fun allowsOffensive(): Boolean = allowOffensive()

    /**
     * Share of the known-word bonus the decoder should give [word]: `1` for an ordinary known
     * word, between `0` and `1` for a penalized one, `0` for a word that gets no bonus. `0` never
     * forbids the word.
     */
    override fun bonusShare(word: String): Float {
        if (word.isEmpty()) return 0f
        val current = lexicon()
        val personal = overlay()
        // One answer for a stored word, a personal word and a regular form of a stored root; it comes
        // from the lexicon's shared cache, so the decoder needs no memo of its own.
        val known = NepaliMorphology.recognise(word, current, personal, weakRoots = true)
        val stored = known.isListed || known.isPersonal
        if (!stored && word.length < MIN_INFLECTED_LENGTH) return 0f
        val eligibility = known.eligibility(LexiconFeature.VOICE_RECOGNITION, allowOffensive())
        if (eligibility != null) {
            return when (eligibility.use) {
                CandidateUse.NORMAL -> 1f
                CandidateUse.PENALIZED -> current.eligibility.voicePenalizedBonus.toFloat()
                CandidateUse.EXACT_ONLY, CandidateUse.NEVER -> 0f
            }
        }
        // Strict (the default, and the setting every reported voice number was measured with): standard
        // and accepted variant spellings of a form whose root is believed.
        if (strictMorphology) return if (known.isKnown(Spelling.VARIANT)) 1f else 0f
        // Lenient, for the benchmark harness: the older check, which also accepts two words spoken as
        // one (गर्दैछ) and misspelt forms.
        return if (NepaliMorphologyEngine.isValidInflectedDevanagari(word, current)) 1f else 0f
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

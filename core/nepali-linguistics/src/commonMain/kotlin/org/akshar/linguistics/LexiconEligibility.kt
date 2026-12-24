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

/**
 * What kind of entry a lexicon word is, stored in the high nibble of the entry flags byte
 * (`(flags shr 4) and 0x0F`). The low nibble keeps the [DictionaryRow] flag bits, so "offensive"
 * and "secondary variant" combine with any tier.
 *
 * A tier says how much the entry may be trusted and what it is. It does not say how frequent the
 * word is: that is the entry weight. What each keyboard feature may do with a tier is decided by
 * [LexiconEligibilityPolicy], never by the feature itself.
 */
enum class LexiconTier(val code: Int) {
    /** A file written before tiers existed. Read as [COMMON], or [RARE] for extended vocabulary. */
    UNCLASSIFIED(0),

    /** Verified common vocabulary. */
    COMMON(1),

    /** Valid rare or literary vocabulary. */
    RARE(2),

    /** A valid inflected form of a known word. */
    INFLECTED(3),

    /** Regional or colloquial vocabulary. */
    REGIONAL(4),

    /** A name of a person, a place or an organisation. */
    PROPER_NOUN(5),

    /** A postposition or other marker that is written attached and is not a free word. */
    BOUND_MARKER(6),

    /** No independent evidence either way. */
    UNVERIFIED(7),

    /** A suspected fragment: a bare stem, a cut word or two words glued together. */
    FRAGMENT(8),

    /** A confirmed incorrect spelling, kept only so that it can be corrected. */
    MISSPELLING(9);

    companion object {
        /** Bit position of the tier code inside the flags byte. */
        const val SHIFT: Int = 4

        /** Mask of the tier code after shifting. */
        const val MASK: Int = 0x0F

        private val byCode: Array<LexiconTier?> = arrayOfNulls<LexiconTier>(MASK + 1).also { table ->
            for (tier in entries) table[tier.code] = tier
        }

        /**
         * The tier written in [flags]. Old files (code 0) and codes this version does not know are
         * read conservatively: extended vocabulary becomes [RARE], an unknown code [UNVERIFIED].
         */
        fun ofFlags(flags: Int): LexiconTier {
            val code = (flags shr SHIFT) and MASK
            val tier = byCode[code] ?: return UNVERIFIED
            if (tier != UNCLASSIFIED) return tier
            return if ((flags and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0) RARE else COMMON
        }

        /** [flags] with its tier code replaced by [tier]; the low nibble is kept. */
        fun withTier(flags: Int, tier: LexiconTier): Int =
            (flags and (MASK shl SHIFT).inv()) or (tier.code shl SHIFT)
    }
}

/** The keyboard features that read the lexicon. Each has its own eligibility rules. */
enum class LexiconFeature {
    /** On-device speech recognition: which words the decoder may favour. */
    VOICE_RECOGNITION,

    /** Romanized Nepali typed on a Latin layout and turned into Devanagari. */
    TRANSLITERATION,

    /** Glide (swipe) typing: the word is decoded from a path, never spelled out. */
    GLIDE_TYPING,

    /** Replacing or flagging what the user typed. */
    AUTOCORRECTION,

    /** Suggesting a word the user has not started to type. */
    NEXT_WORD_PREDICTION,

    /** The user explicitly asks whether a word exists. */
    DICTIONARY_LOOKUP,
}

/**
 * How a feature may produce an entry as output when the user did not spell exactly that word.
 * The order is from least to most permissive, so two values can be compared.
 */
enum class CandidateUse {
    /** Never produced. The entry can still be [LexiconEligibility.recognized]. */
    NEVER,

    /** Produced only when the input maps to exactly this word, never through a fuzzy match. */
    EXACT_ONLY,

    /** Produced, but ranked below every [NORMAL] candidate of similar fit unless context favours it. */
    PENALIZED,

    /** Produced and ranked by weight and context like any ordinary word. */
    NORMAL,
}

/**
 * What one feature may do with one entry.
 *
 * @property recognized the entry counts as a known word for this feature: typed text that equals
 *   it is left alone, and speech that matches it is not pushed towards another word.
 * @property use whether and how the feature may offer the entry without it being spelled out.
 * @property correctable typed text that equals the entry may be replaced by its preferred form
 *   (a confirmed misspelling or a fragment). Never true together with [recognized].
 */
data class LexiconEligibility(
    val recognized: Boolean,
    val use: CandidateUse,
    val correctable: Boolean = false,
) {
    /** True when the feature may ever produce the entry without it being spelled out. */
    val isCandidate: Boolean get() = use != CandidateUse.NEVER
}

/**
 * The single place that decides what each feature may do with each kind of entry.
 *
 * Principles, in the order they are applied:
 * 1. A word the user deliberately typed or spoke is respected. Rare, regional and unverified
 *    words stay [LexiconEligibility.recognized], so they are never auto-corrected away.
 * 2. A valid dictionary word is not automatically a good correction. Only common, inflected and
 *    proper-noun entries are ordinary candidates. Rare and regional entries are penalized, and
 *    unverified entries are produced only on an exact match.
 * 3. Bound markers are tokens, not words: they are recognized and can be typed, but are never
 *    offered as a standalone correction or prediction.
 * 4. Fragments and confirmed misspellings are never produced. They are correctable, so a
 *    misspelling can lead to its preferred form through the alias table.
 * 5. Offensive words stay typable, speakable and findable, but are never offered unsolicited
 *    unless the user has turned that on.
 * 6. Explicit lookup finds everything that is a real word.
 *
 * Speech recognition is special: [CandidateUse.NEVER] only means "no lexicon bonus". The decoder
 * must stay able to output a word the lexicon does not favour or does not contain, because names
 * and new words must not be blocked by the vocabulary.
 */
object LexiconEligibilityPolicy {

    /**
     * Eligibility of an entry with the given [flags] for [feature].
     *
     * @param allowOffensive the user's "suggest offensive words" setting.
     */
    fun of(feature: LexiconFeature, flags: Int, allowOffensive: Boolean = false): LexiconEligibility {
        val base = ofTier(feature, LexiconTier.ofFlags(flags))
        val offensive = (flags and DictionaryRow.FLAG_POSSIBLY_OFFENSIVE) != 0
        if (!offensive || allowOffensive || !base.isCandidate) return base
        return base.copy(use = minOf(base.use, offensiveUse(feature)))
    }

    /** Eligibility of a non-offensive entry of [tier] for [feature]. */
    fun ofTier(feature: LexiconFeature, tier: LexiconTier): LexiconEligibility = when (tier) {
        LexiconTier.UNCLASSIFIED, LexiconTier.COMMON, LexiconTier.INFLECTED, LexiconTier.PROPER_NOUN -> TRUSTED
        LexiconTier.RARE, LexiconTier.REGIONAL -> when (feature) {
            LexiconFeature.DICTIONARY_LOOKUP -> TRUSTED
            LexiconFeature.NEXT_WORD_PREDICTION -> RECOGNIZED_ONLY
            else -> RECOGNIZED_PENALIZED
        }
        LexiconTier.BOUND_MARKER -> when (feature) {
            LexiconFeature.AUTOCORRECTION, LexiconFeature.NEXT_WORD_PREDICTION -> RECOGNIZED_ONLY
            LexiconFeature.GLIDE_TYPING -> RECOGNIZED_PENALIZED
            else -> TRUSTED
        }
        LexiconTier.UNVERIFIED -> when (feature) {
            LexiconFeature.DICTIONARY_LOOKUP, LexiconFeature.TRANSLITERATION -> RECOGNIZED_EXACT
            LexiconFeature.VOICE_RECOGNITION -> RECOGNIZED_PENALIZED
            else -> RECOGNIZED_ONLY
        }
        LexiconTier.FRAGMENT, LexiconTier.MISSPELLING -> when (feature) {
            LexiconFeature.AUTOCORRECTION -> CORRECTABLE
            else -> REJECTED
        }
    }

    /** The most an offensive entry may be used when the user has not allowed such suggestions. */
    private fun offensiveUse(feature: LexiconFeature): CandidateUse = when (feature) {
        // Spoken or spelled out exactly: the user asked for the word.
        LexiconFeature.VOICE_RECOGNITION,
        LexiconFeature.TRANSLITERATION,
        LexiconFeature.DICTIONARY_LOOKUP -> CandidateUse.EXACT_ONLY
        // Guessed from a path, a typo or the context: that would be an unsolicited suggestion.
        LexiconFeature.GLIDE_TYPING,
        LexiconFeature.AUTOCORRECTION,
        LexiconFeature.NEXT_WORD_PREDICTION -> CandidateUse.NEVER
    }

    private val TRUSTED = LexiconEligibility(recognized = true, use = CandidateUse.NORMAL)
    private val RECOGNIZED_PENALIZED = LexiconEligibility(recognized = true, use = CandidateUse.PENALIZED)
    private val RECOGNIZED_EXACT = LexiconEligibility(recognized = true, use = CandidateUse.EXACT_ONLY)
    private val RECOGNIZED_ONLY = LexiconEligibility(recognized = true, use = CandidateUse.NEVER)
    private val CORRECTABLE = LexiconEligibility(recognized = false, use = CandidateUse.NEVER, correctable = true)
    private val REJECTED = LexiconEligibility(recognized = false, use = CandidateUse.NEVER)
}

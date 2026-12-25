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

        /** [flags] without a tier code, as a file written before tiers would carry them. */
        fun withoutTierCode(flags: Int): Int = flags and LOW_NIBBLE

        /**
         * The tier code of one word that two sources list. Tier codes are numbers, not bits, so they
         * must never be OR-ed together. A source without a code (0) yields to the one that has one,
         * because a written code is a reviewed classification. When both carry a code, [primary] wins.
         * The result is already shifted into place.
         */
        fun mergedTierBits(primary: Int, secondary: Int): Int {
            val own = primary and (MASK shl SHIFT)
            return if (own != 0) own else secondary and (MASK shl SHIFT)
        }

        /**
         * Flags of one word that two sources list: the low bits other than "extended" are OR-ed,
         * the extended bit is set as the caller decided ([extended]), and the tier code follows
         * [mergedTierBits].
         */
        fun mergeFlags(primary: Int, secondary: Int, extended: Boolean): Int {
            val low = (primary or secondary) and LOW_NIBBLE and DictionaryRow.FLAG_EXTENDED_VOCABULARY.inv()
            val extendedBit = if (extended) DictionaryRow.FLAG_EXTENDED_VOCABULARY else 0
            return low or extendedBit or mergedTierBits(primary, secondary)
        }

        private const val LOW_NIBBLE: Int = 0x0F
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

    /** Finishing a word of which the user has typed the beginning (Devanagari or Romanized). */
    WORD_COMPLETION,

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

    /** True when the entry may be offered from partial or fuzzy evidence (penalized or ordinary). */
    val isSuggestible: Boolean get() = use >= CandidateUse.PENALIZED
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
 * 7. A word the user has taught the keyboard outranks its tier ([ofPersonal]).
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
    fun of(feature: LexiconFeature, flags: Int, allowOffensive: Boolean = false): LexiconEligibility =
        capOffensive(feature, ofTier(feature, LexiconTier.ofFlags(flags)), flags, allowOffensive)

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
            // The user has begun to type the marker, so it may be finished, after ordinary words.
            LexiconFeature.GLIDE_TYPING, LexiconFeature.WORD_COMPLETION -> RECOGNIZED_PENALIZED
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
        // Guessed from a path, a typo, a beginning or the context: that would be an unsolicited
        // suggestion.
        LexiconFeature.GLIDE_TYPING,
        LexiconFeature.AUTOCORRECTION,
        LexiconFeature.NEXT_WORD_PREDICTION,
        LexiconFeature.WORD_COMPLETION -> CandidateUse.NEVER
    }

    /**
     * Eligibility of a word the user has taught the keyboard (a personal dictionary word or a word
     * learned from the user's own typing). The user's own usage outranks the tier: the word is
     * recognized and an ordinary candidate whatever tier the lexicon gives it. The offensive rule
     * still applies, so such a word is not offered unsolicited unless the user allows that.
     */
    fun ofPersonal(feature: LexiconFeature, flags: Int, allowOffensive: Boolean = false): LexiconEligibility =
        capOffensive(feature, TRUSTED, flags, allowOffensive)

    /**
     * What the engine did before tiers existed, kept for ablation runs
     * ([LexiconEligibilityConfig.tierEligibility] off). Only three facts about an entry are read:
     * its weight, the extended-vocabulary bit and the offensive bit. Every entry is recognized,
     * extended vocabulary is penalized wherever a word is produced from fuzzy evidence, and
     * next-word prediction does not look at the bit at all.
     */
    fun withoutTiers(feature: LexiconFeature, flags: Int, allowOffensive: Boolean = false): LexiconEligibility {
        val extended = (flags and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0
        val base = when {
            !extended -> TRUSTED
            feature == LexiconFeature.NEXT_WORD_PREDICTION || feature == LexiconFeature.DICTIONARY_LOOKUP -> TRUSTED
            else -> RECOGNIZED_PENALIZED
        }
        return capOffensive(feature, base, flags, allowOffensive)
    }

    /**
     * A coarse, feature-independent order used only to cut long candidate pools (posting lists,
     * prefix ranges) before a feature applies its own eligibility: 0 for entries that are ordinary
     * candidates, then entries that are penalized, entries that are produced on an exact match
     * only, and last entries that are never produced. Within one class the weight decides.
     */
    fun rankClass(flags: Int): Int = when (LexiconTier.ofFlags(flags)) {
        LexiconTier.UNCLASSIFIED, LexiconTier.COMMON, LexiconTier.INFLECTED, LexiconTier.PROPER_NOUN,
        LexiconTier.BOUND_MARKER -> 0
        LexiconTier.RARE, LexiconTier.REGIONAL -> 1
        LexiconTier.UNVERIFIED -> 2
        LexiconTier.FRAGMENT, LexiconTier.MISSPELLING -> 3
    }

    private fun capOffensive(
        feature: LexiconFeature,
        base: LexiconEligibility,
        flags: Int,
        allowOffensive: Boolean,
    ): LexiconEligibility {
        val offensive = (flags and DictionaryRow.FLAG_POSSIBLY_OFFENSIVE) != 0
        if (!offensive || allowOffensive || !base.isCandidate) return base
        return base.copy(use = minOf(base.use, offensiveUse(feature)))
    }

    private val TRUSTED = LexiconEligibility(recognized = true, use = CandidateUse.NORMAL)
    private val RECOGNIZED_PENALIZED = LexiconEligibility(recognized = true, use = CandidateUse.PENALIZED)
    private val RECOGNIZED_EXACT = LexiconEligibility(recognized = true, use = CandidateUse.EXACT_ONLY)
    private val RECOGNIZED_ONLY = LexiconEligibility(recognized = true, use = CandidateUse.NEVER)
    private val CORRECTABLE = LexiconEligibility(recognized = false, use = CandidateUse.NEVER, correctable = true)
    private val REJECTED = LexiconEligibility(recognized = false, use = CandidateUse.NEVER)
}

/**
 * The one place for the numbers of tier eligibility, and its single switch. A lexicon carries one
 * instance ([NepaliCoreLexicon.eligibility], set with [NepaliCoreLexicon.withEligibility]) and every
 * engine built on that lexicon reads it from there, so there is no global state.
 *
 * A margin is what a [CandidateUse.PENALIZED] candidate must make up before it ranks level with a
 * [CandidateUse.NORMAL] candidate of the same fit: it is subtracted from the candidate's score.
 * Each engine has its own score scale, so each has its own margin. For scale: a correction one
 * phonetic slip away (`0.35` edit cost) scores `0.7` below an exact match, and the whole weight
 * range from the rarest to the most frequent word is worth `1.0` in the correction and
 * transliteration scores and `2.0` in the completion score.
 *
 * @property tierEligibility the switch. `true`: entries are judged by their tier
 *   ([LexiconEligibilityPolicy.of]). `false`: tier codes are ignored and the engine behaves as it
 *   did before tiers ([LexiconEligibilityPolicy.withoutTiers]), so "eligibility" can be measured
 *   apart from "vocabulary cleaning" and "frequency weighting" on the same lexicon file.
 * @property correctionMargin spelling corrections and the completions offered with them
 *   ([NepaliAutocorrectEngine]).
 * @property completionMargin completions of a Devanagari prefix ([NepaliWordPredictor]).
 * @property transliterationMargin Romanized lookup matches ([RomanizedNepaliTransliterator]).
 * @property transliterationLatticeMargin a spelling generated from the typed letters that turns
 *   out to be a penalized entry.
 * @property transliterationCompletionMargin completions of a Romanized prefix.
 * @property transliterationShortFormMargin extra margin for a penalized entry of one or two
 *   characters that only the large dictionary lists: such entries are mostly letters and fragments.
 * @property neuralFusionMargin a first-stage candidate that is not an ordinary lexicon candidate,
 *   when the optional neural transliterator re-ranks ([HybridNeuralTransliterator]).
 * @property voicePenalizedBonus share of the known-word bonus the speech decoder should give a
 *   penalized word (1 = the full bonus, 0 = none).
 * @property weakTypedWordMaxFrequency a typed word that is recognized but not an ordinary
 *   candidate, with at most this weight, may still be shown a much more common neighbour as a
 *   suggestion. It is never replaced automatically.
 * @property weakTypedWordMinNeighbourFrequency least weight of such a neighbour (and at least ten
 *   times the weight of the typed word).
 * @property weakTypedWordMaxEditCost greatest edit cost of such a neighbour.
 * @property weakFormMaxWeight a form that is not stored and whose derived weight
 *   ([org.akshar.linguistics.morph.MorphWeights]) is at most this is a weak form: it is read as an
 *   unverified word. It is left alone when typed and may be shown a much more common neighbour,
 *   and it is not preferred, completed or predicted. 0 turns the rule off. The number is an
 *   operating point on the curve in `docs/linguistics/MORPHOLOGY.md`, section 9.
 * @property recognitionTailRoots `false`: a word of the recognition tail
 *   ([NepaliCoreLexicon.isRecognitionOnly]) is known as itself and is the root of no form, so the
 *   tail adds exactly its own words. `true`: the analysers also read regular forms of a tail word.
 *   A file without a tail behaves the same either way.
 * @property recognitionOnlyNeighbourMaxEditCost a typed word that is known only through the
 *   recognition tail is a weak typed word: it is never replaced unasked. With a value above 0 it
 *   may be shown a much more common neighbour up to this edit cost, where another weak word stops
 *   at [weakTypedWordMaxEditCost]. The weight terms are the same
 *   ([weakTypedWordMinNeighbourFrequency]). 0 leaves the rule off.
 * @property recognitionOnlyMissingConjunctMember `true`: such a word may be shown a much more
 *   common neighbour that is the same word with one member of a conjunct more
 *   ([NepaliAutocorrectEngine.lacksOneConjunctMember]), whatever that edit costs. The same weight
 *   terms apply. `false` leaves the rule off.
 */
data class LexiconEligibilityConfig(
    val tierEligibility: Boolean = true,
    val correctionMargin: Double = 0.35,
    val completionMargin: Double = 0.55,
    val transliterationMargin: Double = 0.75,
    val transliterationLatticeMargin: Double = 0.45,
    val transliterationCompletionMargin: Double = 0.40,
    val transliterationShortFormMargin: Double = 1.0,
    val neuralFusionMargin: Double = 1.0,
    val voicePenalizedBonus: Double = 0.5,
    val weakTypedWordMaxFrequency: Int = 50,
    val weakTypedWordMinNeighbourFrequency: Int = 350,
    val weakTypedWordMaxEditCost: Double = 0.60,
    val weakFormMaxWeight: Int = 0,
    val recognitionTailRoots: Boolean = false,
    val recognitionOnlyNeighbourMaxEditCost: Double = 0.0,
    val recognitionOnlyMissingConjunctMember: Boolean = false,
) {
    private val rankClasses: IntArray = IntArray(FLAG_VALUES) { flags ->
        if (tierEligibility) {
            LexiconEligibilityPolicy.rankClass(flags)
        } else if ((flags and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0) {
            1
        } else {
            0
        }
    }

    private val wordFlags: BooleanArray = BooleanArray(FLAG_VALUES) { flags ->
        of(LexiconFeature.DICTIONARY_LOOKUP, flags, allowOffensive = true).recognized
    }

    /**
     * `true` when an entry with [flags] is a word at all: every tier except a fragment and a
     * confirmed misspelling (and every entry when [tierEligibility] is off). A table lookup, for
     * the hot loops of the morphology engine.
     */
    fun isWord(flags: Int): Boolean = wordFlags[flags and (FLAG_VALUES - 1)]

    /** What [feature] may do with an entry that carries [flags]. */
    fun of(feature: LexiconFeature, flags: Int, allowOffensive: Boolean = false): LexiconEligibility =
        if (tierEligibility) {
            LexiconEligibilityPolicy.of(feature, flags, allowOffensive)
        } else {
            LexiconEligibilityPolicy.withoutTiers(feature, flags, allowOffensive)
        }

    /** What [feature] may do with a word the user has taught the keyboard. */
    fun ofPersonal(feature: LexiconFeature, flags: Int, allowOffensive: Boolean = false): LexiconEligibility =
        LexiconEligibilityPolicy.ofPersonal(feature, flags, allowOffensive)

    /** The pool order of an entry, see [LexiconEligibilityPolicy.rankClass]. Smaller ranks first. */
    fun rankClass(flags: Int): Int = rankClasses[flags and (FLAG_VALUES - 1)]

    /** The tier this configuration reads from [flags]. */
    fun tierOf(flags: Int): LexiconTier =
        LexiconTier.ofFlags(if (tierEligibility) flags else LexiconTier.withoutTierCode(flags))

    companion object {
        private const val FLAG_VALUES = 256

        /** Tier eligibility on, with the margins the engine shipped with. */
        val DEFAULT: LexiconEligibilityConfig = LexiconEligibilityConfig()

        /** Tier eligibility off: the engine as it was before tiers. For ablation runs. */
        val TIERS_OFF: LexiconEligibilityConfig = LexiconEligibilityConfig(tierEligibility = false)
    }
}

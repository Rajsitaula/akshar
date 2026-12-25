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


package org.akshar.linguistics.morph

import org.akshar.linguistics.DictionaryRow
import org.akshar.linguistics.LexiconEligibility
import org.akshar.linguistics.LexiconEligibilityConfig
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.LexiconTier
import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Everything the keyboard knows about one word, from one place: whether the lexicon lists it,
 * whether the user taught it, whether it is a regular form of a listed root, what tier and weight
 * it has, and what each feature may do with it. Made by [NepaliMorphology.recognise]; typing,
 * transliteration, glide, autocorrection, prediction, lookup and voice all read this object and
 * none of them keeps its own idea of a "known word".
 *
 * A form that is not listed takes its tier from its root: a form of an ordinary word is
 * [LexiconTier.INFLECTED], a form of a rare, regional or unverified word keeps that tier, and a
 * word made by a derivation rule (`राष्ट्रवाद` from `राष्ट्र`) is at best [LexiconTier.RARE]. A
 * fragment or a confirmed misspelling is never a root, so nothing is built on it. A listed word
 * keeps its own record: a stored tier and a stored weight always win over derived ones.
 */
class WordRecognition internal constructor(
    /** The word that was asked about, in lookup form. */
    val word: String,
    /** `true` when the lexicon has a record for the word, whatever its tier. */
    val isListed: Boolean,
    /** `true` when the user taught the keyboard this word. */
    val isPersonal: Boolean,
    /**
     * The flags the eligibility policy reads: the entry's own, or for a form that is not listed the
     * tier described above with the root's "offensive" and "extended" bits.
     */
    val flags: Int,
    /**
     * The ranking weight on the lexicon scale (1 to 1000): the stored one for a listed word, a
     * derived one for a recognised form ([MorphWeights]), 0 for a word that is not known.
     */
    val weight: Int,
    /**
     * The reading as a form of a trusted root, at any [Spelling] level, or `null`. Not computed
     * for a listed word unless [NepaliMorphology.recognise] was asked to (`analyseListed`).
     */
    val analysis: MorphAnalysis?,
    /** A reading that needs one of the weak roots; only looked for when [analysis] is `null`. */
    val weakAnalysis: MorphAnalysis?,
    internal val analysisDone: Boolean,
    internal val weakDone: Boolean,
    private val config: LexiconEligibilityConfig,
) {
    /** `true` when the word is not listed and is a regular form, spelled no worse than a variant. */
    val isForm: Boolean
        get() = !isListed && !isPersonal && analysis != null && analysis.spelling <= Spelling.VARIANT

    /** The root of a recognised form; the word itself when it is listed or personal; else `null`. */
    val root: String?
        get() = when {
            isForm -> analysis?.root
            isListed || isPersonal -> word
            else -> null
        }

    /** The tier the policy applies, or `null` for a word that is neither listed nor a form. */
    val tier: LexiconTier?
        get() = if (isListed || isForm) config.tierOf(flags) else null

    /**
     * What [feature] may do with the word, or `null` when the word is unknown (not listed, not
     * personal and not a regular form). A personal word outranks its tier.
     */
    fun eligibility(feature: LexiconFeature, allowOffensive: Boolean = false): LexiconEligibility? = when {
        isPersonal -> config.ofPersonal(feature, flags, allowOffensive)
        isListed || isForm -> config.of(feature, flags, allowOffensive)
        else -> null
    }

    /**
     * `true` for a form that is recognised with little behind it: its derived weight is at most
     * [LexiconEligibilityConfig.weakFormMaxWeight], or it only has a reading from a rare short root.
     * Such a word is left alone when typed, but it is not evidence that the text is right.
     */
    val isWeakForm: Boolean
        get() = !isListed && !isPersonal && config.weakFormMaxWeight > 0 &&
            if (analysis != null) weight <= config.weakFormMaxWeight else weakAnalysis != null

    /**
     * `true` when the word counts as a known word: a personal word, a listed word of a tier that is
     * a word, or a regular form spelled no worse than [upTo]. With [weakRoots] a form of a rare
     * short root counts too: right for "leave this word alone", wrong for "prefer this word".
     */
    fun isKnown(upTo: Spelling = Spelling.VARIANT, weakRoots: Boolean = false): Boolean {
        if (isPersonal) return true
        if (isListed) return config.of(LexiconFeature.DICTIONARY_LOOKUP, flags, allowOffensive = true).recognized
        if (analysis != null && analysis.spelling <= upTo) return weakRoots || weight > config.weakFormMaxWeight
        return weakRoots && weakAnalysis != null && weakAnalysis.spelling <= upTo
    }

    internal fun with(analysis: MorphAnalysis?, flags: Int, weight: Int) = WordRecognition(
        word, isListed, isPersonal, flags, weight, analysis, weakAnalysis, true, weakDone, config,
    )

    internal fun withWeak(weak: MorphAnalysis?) = WordRecognition(
        word, isListed, isPersonal, flags, weight, analysis, weak, analysisDone, true, config,
    )

    internal companion object {
        /** Bits of a root that its forms inherit. */
        const val INHERITED_BITS: Int =
            DictionaryRow.FLAG_POSSIBLY_OFFENSIVE or DictionaryRow.FLAG_EXTENDED_VOCABULARY

        /**
         * The flags of a form that is not listed, from the flags of its root ([rootFlags], or -1
         * for a root the lexicon does not list: a pronoun stem, a number, a personal word).
         */
        fun formFlags(rootFlags: Int, derived: Boolean, config: LexiconEligibilityConfig): Int {
            if (rootFlags < 0) {
                return LexiconTier.withTier(0, if (derived) LexiconTier.RARE else LexiconTier.INFLECTED)
            }
            val tier = when (config.tierOf(rootFlags)) {
                LexiconTier.RARE -> LexiconTier.RARE
                LexiconTier.REGIONAL -> LexiconTier.REGIONAL
                LexiconTier.UNVERIFIED, LexiconTier.FRAGMENT, LexiconTier.MISSPELLING -> LexiconTier.UNVERIFIED
                else -> if (derived) LexiconTier.RARE else LexiconTier.INFLECTED
            }
            // With tier eligibility off the policy reads the extended bit only, as it did for the root.
            val bits = rootFlags and INHERITED_BITS
            val extended = if (derived) bits or DictionaryRow.FLAG_EXTENDED_VOCABULARY else bits
            return LexiconTier.withTier(extended, tier)
        }
    }
}

/**
 * The analyses of one lexicon, remembered: a fixed number of slots, each holding the last word
 * that hashed to it. Nothing grows, nothing is scanned, and a word that is asked about again and
 * again (the same words come back within a sentence, a beam and a suggestion strip) is answered
 * from its slot. Every feature that reads the lexicon shares this one table.
 *
 * Slots hold immutable [WordRecognition] objects, so a reader never sees a half-written answer;
 * when two threads fill one slot the later one wins, which is harmless.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class RecognitionCache(slots: Int = DEFAULT_SLOTS) {
    private val mask: Int
    private val table: AtomicArray<WordRecognition?>

    init {
        var size = 1
        while (size < slots) size = size shl 1
        mask = size - 1
        table = AtomicArray(arrayOfNulls<WordRecognition>(size))
    }

    val capacity: Int get() = mask + 1

    fun get(word: String): WordRecognition? {
        val found = table.loadAt(slotOf(word)) ?: return null
        return if (found.word == word) found else null
    }

    fun put(recognition: WordRecognition) {
        table.storeAt(slotOf(recognition.word), recognition)
    }

    /**
     * Forgets every answer. The table holds the words that were asked about, among them the
     * candidate words of what the user typed, so it is emptied when an input session ends.
     */
    fun clear() {
        for (slot in 0..mask) table.storeAt(slot, null)
    }

    /** The number of slots that hold an answer now. */
    fun size(): Int {
        var filled = 0
        for (slot in 0..mask) if (table.loadAt(slot) != null) filled++
        return filled
    }

    private fun slotOf(word: String): Int {
        val h = word.hashCode()
        return (h xor (h ushr 15)) and mask
    }

    companion object {
        /** Chosen by measurement, see `docs/linguistics/MORPHOLOGY.md` section 9. */
        const val DEFAULT_SLOTS: Int = 4096
    }
}

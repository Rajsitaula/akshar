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
import org.akshar.linguistics.numbers.NepaliNumberEngine

/**
 * How the kind of the previous word moves Romanized candidates. The values that ship were chosen
 * on development text; see `docs/linguistics/LANGUAGE_MODEL.md`, section 11.
 */
data class RomanContextConfig(
    /** Score per unit of table preference (natural log). 0 turns the table off. */
    val weight: Double = DEFAULT_WEIGHT,
    /** A preference is cut to this size in both directions, so one score moves by weight times cap at most. */
    val cap: Double = DEFAULT_CAP,
    /** The kinds of previous word the table is asked about. */
    val kinds: Set<PreviousWordKind> = ALL_KINDS,
    /**
     * Score added, after a number or a quantifier, to a candidate that is one of the number
     * engine's followers (classifiers and units, [NepaliNumberEngine.isFollower]). Needs no table.
     * 0 turns it off.
     *
     * The dictionary build weighs a follower by its uses that do not stand after a number
     * (`tools/dict-pipeline/number_context.py`), so that a classifier does not outrank an
     * everyday word of the same key where no number stands before it. This term is the other
     * half: after a number it gives back at least what the build took, because the build never
     * lowers a stored weight by more than this term is worth (`weighting.covered_min_weight`;
     * its test reads [DEFAULT_NUMBER_FOLLOWER_BOOST] and [FREQUENCY_SCORE_WEIGHT] from this file).
     */
    val numberFollowerBoost: Double = DEFAULT_NUMBER_FOLLOWER_BOOST,
    /**
     * Score per unit of preference of a pair table (a word after one previous word, natural
     * log). 0 turns that table off.
     */
    val pairWeight: Double = DEFAULT_PAIR_WEIGHT,
    /** A pair preference is cut to this size, so one score rises by pairWeight times pairCap at most. */
    val pairCap: Double = DEFAULT_PAIR_CAP,
) {
    /** `true` when the rule can change a score. */
    val isActive: Boolean get() = weight > 0.0 || numberFollowerBoost > 0.0 || pairWeight > 0.0

    companion object {
        const val DEFAULT_WEIGHT: Double = 0.0
        const val DEFAULT_CAP: Double = 2.0
        const val DEFAULT_NUMBER_FOLLOWER_BOOST: Double = 0.1
        const val DEFAULT_PAIR_WEIGHT: Double = 0.0
        const val DEFAULT_PAIR_CAP: Double = 2.0

        /**
         * The weight of `frequencyNorm` in the score of a Romanized candidate: the scale on which
         * [DEFAULT_NUMBER_FOLLOWER_BOOST] is stated.
         */
        const val FREQUENCY_SCORE_WEIGHT: Double = 1.2

        /**
         * The follower boost for a score that weighs `frequencyNorm` by [frequencyScoreWeight]:
         * the same share of a word's weight as [DEFAULT_NUMBER_FOLLOWER_BOOST] is for a Romanized
         * candidate, so every ranking that reads the lexicon weight gives a follower back, after
         * a number, what the dictionary build took.
         */
        fun numberFollowerBoostFor(frequencyScoreWeight: Double): Double =
            DEFAULT_NUMBER_FOLLOWER_BOOST * frequencyScoreWeight / FREQUENCY_SCORE_WEIGHT
        val ALL_KINDS: Set<PreviousWordKind> = PreviousWordKind.entries.toSet()
        val DEFAULT: RomanContextConfig = RomanContextConfig()
    }
}

/**
 * Context for a Romanized key with more than one reading, from the kind of the previous word
 * alone: no language model, no pair of words, no word named in code.
 *
 * One rule for every word: `score += weight * clamp(preference, -cap, +cap)`, where the
 * preference of a candidate after a previous word of some [PreviousWordKind] comes from the
 * [RomanContextClassTable]. A candidate without a row is not moved. The shift of one candidate is
 * bounded by `weight * cap`, so a candidate that leads another by more than twice that cannot be
 * overtaken, and a shipped or learned pair of words (worth 1.2 and more on the same scale)
 * outweighs the kind of the previous word.
 *
 * A second term needs no table and is on in the shipped configuration: after a number or a
 * quantifier, a candidate that is a follower of numbers (a classifier or a unit) gets
 * [RomanContextConfig.numberFollowerBoost].
 *
 * A third term reads a table of the other kind ([pairTable], rows for a word after one previous
 * word, counted among the readings of one key): `score += pairWeight * min(preference, pairCap)`
 * for a candidate with a row after the word before the cursor. It only raises a score, by
 * `pairWeight * pairCap` at most, and it is off in the shipped configuration: no such table is
 * bundled and the weight is 0.
 *
 * Nothing changes without a previous word: the ranking of a word typed alone, or first in a
 * sentence, is what it is without the rule.
 *
 * A table is counted from text, so a rule that holds one is for fields where suggestions may be
 * shown. For a password, PIN or email field callers take [forField], which is the shipped rule
 * without any table, as they pass no language model there.
 */
class RomanContextRule(
    val table: RomanContextClassTable?,
    val config: RomanContextConfig = RomanContextConfig.DEFAULT,
    val pairTable: RomanContextClassTable? = null,
) {
    /**
     * This rule where suggestions may be shown, and the rule without any table ([DEFAULT]) in a
     * field where they may not (the fields in which the keyboard gives no language model).
     */
    fun forField(suggestionsAllowed: Boolean): RomanContextRule = if (suggestionsAllowed) this else DEFAULT

    /** Adds the rule's shifts to [scores], in place. */
    fun apply(scores: MutableMap<String, Double>, previous: String?, lexicon: NepaliCoreLexicon) {
        if (previous == null || scores.size < 2 || !config.isActive) return
        val pairs = if (config.pairWeight > 0.0) pairTable else null
        val context = if (pairs != null) PreviousWordKinds.contextToken(previous) else null
        val useTable = config.weight > 0.0 && table != null
        // Without a table only "is it a number" is asked, which needs no analysis of the word.
        val kind = if (useTable) PreviousWordKinds.of(previous, lexicon) else null
        val asked = if (kind != null && kind in config.kinds) table else null
        val afterNumber = if (kind != null) kind == PreviousWordKind.NUMBER else PreviousWordKinds.isNumber(previous)
        val boostFollowers = config.numberFollowerBoost > 0.0 && afterNumber
        if (asked == null && !boostFollowers && context == null) return
        for (entry in scores.entries) {
            val word = entry.key
            if (!DevanagariUnicodeComposer.containsDevanagari(word)) continue
            var shift = 0.0
            if (asked != null && kind != null) {
                val preference = asked.preference(word, kind)
                if (preference != 0.0) shift += config.weight * preference.coerceIn(-config.cap, config.cap)
            }
            if (boostFollowers && NepaliNumberEngine.isFollower(word)) shift += config.numberFollowerBoost
            if (pairs != null && context != null) {
                val preference = pairs.pairPreference(context, word)
                if (preference > 0.0) shift += config.pairWeight * minOf(preference, config.pairCap)
            }
            if (shift != 0.0) entry.setValue(entry.value + shift)
        }
    }

    /** The shift [word] would get after [previous], for tools that explain a ranking. */
    fun shiftOf(word: String, previous: String, lexicon: NepaliCoreLexicon): Double {
        val scores = hashMapOf(word to 0.0, "" to 0.0)
        apply(scores, previous, lexicon)
        return scores.getValue(word)
    }

    companion object {
        /** The rule of the shipped configuration: no table, the follower term only. */
        val DEFAULT: RomanContextRule = RomanContextRule(null)
    }
}

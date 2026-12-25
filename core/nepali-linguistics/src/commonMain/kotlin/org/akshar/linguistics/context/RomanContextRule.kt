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
     * Score added, after a number, to a candidate that is one of the number engine's followers
     * (classifiers and units). Needs no table. 0 turns it off.
     */
    val numberFollowerBoost: Double = DEFAULT_NUMBER_FOLLOWER_BOOST,
) {
    /** `true` when the rule can change a score. */
    val isActive: Boolean get() = weight > 0.0 || numberFollowerBoost > 0.0

    companion object {
        const val DEFAULT_WEIGHT: Double = 0.0
        const val DEFAULT_CAP: Double = 2.0
        const val DEFAULT_NUMBER_FOLLOWER_BOOST: Double = 0.0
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
 * Nothing changes without a previous word: the ranking of a word typed alone, or first in a
 * sentence, is what it is without the rule.
 */
class RomanContextRule(
    val table: RomanContextClassTable?,
    val config: RomanContextConfig = RomanContextConfig.DEFAULT,
) {
    /** Adds the rule's shifts to [scores], in place. */
    fun apply(scores: MutableMap<String, Double>, previous: String?, lexicon: NepaliCoreLexicon) {
        if (previous == null || scores.size < 2 || !config.isActive) return
        val kind = PreviousWordKinds.of(previous, lexicon)
        val asked = if (config.weight > 0.0 && kind in config.kinds) table else null
        val followers = if (config.numberFollowerBoost > 0.0 && kind == PreviousWordKind.NUMBER) {
            NepaliNumberEngine.followers(previous, ALL_FOLLOWERS).ifEmpty {
                // A quantifier or a number the engine does not parse alone: the followers of a plain count.
                NepaliNumberEngine.followers(PLAIN_COUNT, ALL_FOLLOWERS)
            }
        } else {
            emptyList()
        }
        if (asked == null && followers.isEmpty()) return
        for (entry in scores.entries) {
            val word = entry.key
            if (!DevanagariUnicodeComposer.containsDevanagari(word)) continue
            var shift = 0.0
            if (asked != null) {
                val preference = asked.preference(word, kind)
                if (preference != 0.0) shift += config.weight * preference.coerceIn(-config.cap, config.cap)
            }
            if (followers.isNotEmpty() && word in followers) shift += config.numberFollowerBoost
            if (shift != 0.0) entry.setValue(entry.value + shift)
        }
    }

    /** The shift [word] would get after [previous], for tools that explain a ranking. */
    fun shiftOf(word: String, previous: String, lexicon: NepaliCoreLexicon): Double {
        val scores = hashMapOf(word to 0.0, "" to 0.0)
        apply(scores, previous, lexicon)
        return scores.getValue(word)
    }

    private companion object {
        const val ALL_FOLLOWERS = 64
        const val PLAIN_COUNT = "\u096B"
    }
}

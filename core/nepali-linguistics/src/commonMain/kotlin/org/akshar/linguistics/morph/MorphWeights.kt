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

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * The ranking weight of a form that the lexicon does not store, from the weight of its root and a
 * prior of the rule that made it. A stored record always wins: this is only asked for a form
 * without one.
 *
 * Weights are on the lexicon scale, 1 to 1000, and are compared on a logarithmic scale
 * (`ln(1 + weight)`), as every ranking score of the engine does.
 */
object MorphWeights {
    /** The largest weight a derived form may get: it never outranks the most frequent stored words. */
    const val MAX_DERIVED: Int = 600

    /**
     * The weight of a form of a root with weight [rootWeight] (0 for a root that is not listed)
     * whose analysis is [analysis].
     */
    fun derive(rootWeight: Int, analysis: MorphAnalysis): Int {
        val root = if (rootWeight > 0) rootWeight else UNLISTED_ROOT_WEIGHT
        val steps = RulePriors.stepsOf(analysis)
        val scaled = exp(ln(1.0 + root) - steps * RulePriors.STEP) - 1.0
        return scaled.roundToInt().coerceIn(1, MAX_DERIVED)
    }

    /** A pronoun stem or a number: common, but with no record to read a weight from. */
    private const val UNLISTED_ROOT_WEIGHT = 120
}

/**
 * How much rarer than its root a form made by one rule is, in steps of [STEP] on the scale
 * `ln(1 + weight)`. The table is filled from corpus counts (see `docs/linguistics/MORPHOLOGY.md`,
 * section 9) and holds four bits per rule.
 */
internal object RulePriors {
    /** One step on the logarithmic weight scale. */
    const val STEP: Double = 0.25

    /** The steps for [analysis]: the rule of its chain when the table has it, else by chain length. */
    fun stepsOf(analysis: MorphAnalysis): Int {
        val morphs = analysis.morphs
        val last = morphs.lastOrNull() ?: return DEFAULT_STEPS
        val own = BY_SUFFIX[last.surface] ?: BY_TAG[last.tag] ?: DEFAULT_STEPS
        val extra = (morphs.size - 1) * PER_EXTRA_MORPH
        val derived = if (analysis.isDerived) DERIVED_STEPS else 0
        return (own + extra + derived).coerceIn(0, MAX_STEPS)
    }

    private const val MAX_STEPS = 15
    private const val DEFAULT_STEPS = 6
    private const val PER_EXTRA_MORPH = 3
    private const val DERIVED_STEPS = 4

    private val BY_TAG: Map<MorphTag, Int> = mapOf(
        MorphTag.CASE to 4,
        MorphTag.PLURAL to 6,
        MorphTag.POSTPOSITION to 8,
        MorphTag.VERB_ENDING to 6,
    )

    private val BY_SUFFIX: Map<String, Int> = emptyMap()
}

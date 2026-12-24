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

/**
 * The ranking weight of a form that the lexicon does not store, from the weight of its root and a
 * prior of the rule that made it. A stored record always wins: this is only asked for a form
 * without one.
 *
 * Weights are on the lexicon scale, 1 to 1000. That scale is already linear in the logarithm of a
 * word's corpus frequency, so a rule that makes a form so many times rarer than its root is a fixed
 * number of weight steps below it: `weight(form) = weight(root) - steps * STEP`. The steps per rule
 * are fitted on the stored forms of the dictionary (`tools/dict-pipeline/fit_rule_priors.py`) and
 * how well they agree with the stored weights is in `docs/linguistics/MORPHOLOGY.md`, section 9.
 */
object MorphWeights {
    /** The largest weight a derived form may get: it never outranks the most frequent stored words. */
    const val MAX_DERIVED: Int = 700

    /** The smallest weight: that of a stored word that no corpus attests. */
    const val FLOOR: Int = 4

    /**
     * The weight of a form of a root with weight [rootWeight] (0 for a root that is not listed)
     * whose analysis is [analysis].
     */
    fun derive(rootWeight: Int, analysis: MorphAnalysis): Int {
        val root = if (rootWeight > 0) rootWeight else UNLISTED_ROOT_WEIGHT
        return (root - RulePriors.stepsOf(analysis) * RulePriors.STEP).coerceIn(FLOOR, MAX_DERIVED)
    }

    /** A pronoun stem or a number: common, but with no record to read a weight from. */
    private const val UNLISTED_ROOT_WEIGHT = 400
}

/**
 * How far below its root a form made by one rule lies, in steps of [STEP] weight units. The numbers
 * are in the generated [RulePriorTable]: by the whole rule (category and endings) when enough stored
 * forms show it, else by its category, else the default.
 */
internal object RulePriors {
    /** One step on the weight scale. */
    const val STEP: Int = 20

    /** The steps for [analysis]. */
    fun stepsOf(analysis: MorphAnalysis): Int {
        val category = RuleLabels.category(analysis)
        val rule = category + ":" + analysis.morphs.joinToString("+") { it.surface }
        return RulePriorTable.BY_RULE[rule] ?: RulePriorTable.BY_CATEGORY[category] ?: RulePriorTable.DEFAULT_STEPS
    }
}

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

package org.akshar.linguistics.lm

import kotlin.math.exp
import kotlin.math.ln

/**
 * Several model files used as one model: `P(w | h) = sum over models of weight * P_model(w | h)`.
 *
 * This is how data packs under different licences work together without being merged into one
 * file. Each pack ships its own model, built only from its own sources; the keyboard loads the
 * packs that are installed and mixes their probabilities here. Nothing of one file is copied into
 * another, and removing a pack only removes its term from the sum.
 *
 * - Weights: [of] takes them from the files ([AksharNgramLanguageModel.mixtureWeight], fitted on
 *   development text when the packs were built) or from the caller, and divides by their sum over
 *   the models that are present.
 * - Ids: the word ids of this model are its own (the specials 0..4, then the union of the
 *   vocabularies in code point order). Ids of the single models mean nothing here. The words
 *   themselves stay in the model files; this class holds two integer tables per model.
 * - A word that one model does not have is, for that model, an unknown word: it contributes
 *   `P(<unk> | h) * P(spelling)`, the same value its own `unknownWordLogProb` gives. Every model
 *   therefore describes the same set of words and the mixture is a proper distribution.
 * - A state holds the newest `order - 1` union ids, 21 bits each, like a single model's state.
 *
 * Instances may be shared between threads. The only thing that changes after construction is a
 * cache of spelling scores; a value is computed from immutable data, so two threads that fill
 * the same slot write the same number, and a thread that does not see another thread's table
 * yet only computes a value again.
 */
class AksharMixtureLanguageModel private constructor(
    private val models: Array<AksharNgramLanguageModel>,
    private val logWeights: FloatArray,
    /** `toModel[m][union id]`: the id in model m, 0 when model m does not have the word. */
    private val toModel: Array<IntArray>,
    /** `toUnion[m][model id]`: the union id. */
    private val toUnion: Array<IntArray>,
    override val vocabularySize: Int,
) : NepaliLanguageModel {

    override val order: Int = models.maxOf { it.order }
    override val startState: Long =
        if (models.any { it.startState != 0L }) (AksharNgramLanguageModel.BEGIN + 1).toLong() else 0L

    /**
     * Spelling scores of the words a model does not have, made when first needed: a model that
     * has nearly every word of the union never pays for the table. 0 means not computed yet: a
     * spelling score is the logarithm of a probability below one, and a file without a character
     * model answers 0 at once, so computing that again costs nothing.
     */
    private val spelling: Array<FloatArray?> = arrayOfNulls(models.size)
    private val historyMask: Long = if (order > 1) (1L shl (SLOT_BITS * (order - 1))) - 1 else 0L

    /** Number of models in the mixture. */
    val modelCount: Int get() = models.size

    /** The normalised weight of model [index]. */
    fun weight(index: Int): Float = exp(logWeights[index])

    override fun wordId(word: CharSequence): Int {
        for (m in models.indices) {
            val id = models[m].wordId(word)
            if (id >= SPECIAL_COUNT) return toUnion[m][id]
            if (id != NepaliLanguageModel.UNKNOWN) return id
        }
        return NepaliLanguageModel.UNKNOWN
    }

    override fun wordOf(id: Int): String? {
        if (id < SPECIAL_COUNT || id >= vocabularySize) return null
        for (m in models.indices) {
            val own = toModel[m][id]
            if (own != 0) return models[m].wordOf(own)
        }
        return null
    }

    /** The state of model [m] that holds the same words as [state]. */
    private fun stateOf(m: Int, state: Long): Long {
        if (state == 0L) return 0L
        val map = toModel[m]
        var out = 0L
        var shift = 0
        var rest = state
        while (rest != 0L) {
            val id = (rest and SLOT_MASK).toInt() - 1
            val own = if (id < SPECIAL_COUNT) (if (id < 0) 0 else id) else if (id < vocabularySize) map[id] else 0
            out = out or ((own + 1).toLong() shl shift)
            shift += SLOT_BITS
            rest = rest ushr SLOT_BITS
        }
        return out
    }

    private fun spellingOf(m: Int, id: Int): Float {
        var cache = spelling[m]
        if (cache == null) {
            cache = FloatArray(vocabularySize)
            spelling[m] = cache
        }
        var value = cache[id]
        if (value == 0f) {
            value = models[m].spellingLogProb(wordOf(id) ?: "")
            cache[id] = value
        }
        return value
    }

    override fun logProb(state: Long, wordId: Int): Float {
        val id = if (wordId < 0 || wordId >= vocabularySize) NepaliLanguageModel.UNKNOWN else wordId
        var total = Float.NEGATIVE_INFINITY
        for (m in models.indices) {
            val history = stateOf(m, state)
            val score = if (id < SPECIAL_COUNT) {
                models[m].logProb(history, id)
            } else {
                val own = toModel[m][id]
                if (own != 0) {
                    models[m].logProb(history, own)
                } else {
                    models[m].logProb(history, NepaliLanguageModel.UNKNOWN) + spellingOf(m, id)
                }
            }
            total = logAdd(total, logWeights[m] + score)
        }
        return total
    }

    override fun logProbEnd(state: Long): Float = logProb(state, AksharNgramLanguageModel.END)

    /**
     * Writes ln P([wordId] | [state]) of every single model, before weighting, into [out] (one
     * value a model, in the order given to [of]). This is what fitting the weights on text needs:
     * the mixture probability is the weighted sum of the exponentials.
     */
    fun modelLogProbs(state: Long, wordId: Int, out: FloatArray) {
        val id = if (wordId < 0 || wordId >= vocabularySize) NepaliLanguageModel.UNKNOWN else wordId
        for (m in models.indices) {
            val history = stateOf(m, state)
            val own = if (id < SPECIAL_COUNT) id else toModel[m][id]
            out[m] = if (id < SPECIAL_COUNT || own != 0) {
                models[m].logProb(history, own)
            } else {
                models[m].logProb(history, NepaliLanguageModel.UNKNOWN) + spellingOf(m, id)
            }
        }
    }

    /** Like [modelLogProbs] for a word that no model has: every model scores it as an unknown word. */
    fun modelUnknownWordLogProbs(state: Long, word: CharSequence, out: FloatArray) {
        for (m in models.indices) out[m] = models[m].unknownWordLogProb(stateOf(m, state), word)
    }

    override fun unknownWordLogProb(state: Long, word: CharSequence): Float {
        var total = Float.NEGATIVE_INFINITY
        for (m in models.indices) {
            total = logAdd(total, logWeights[m] + models[m].unknownWordLogProb(stateOf(m, state), word))
        }
        return total
    }

    /**
     * [state] followed by [wordId], shortened to the longest history that at least one model has
     * continuations for. Two histories that no model can tell apart give the same state.
     */
    override fun nextState(state: Long, wordId: Int): Long {
        if (order <= 1) return 0L
        val id = if (wordId < 0 || wordId >= vocabularySize) NepaliLanguageModel.UNKNOWN else wordId
        var keep = 0
        for (m in models.indices) {
            val own = if (id < SPECIAL_COUNT) id else toModel[m][id]
            val size = NgramTable.historySize(models[m].nextState(stateOf(m, state), own))
            if (size > keep) keep = size
        }
        if (keep == 0) return 0L
        val pushed = ((state shl SLOT_BITS) or (id + 1).toLong()) and historyMask
        return pushed and ((1L shl (SLOT_BITS * keep)) - 1)
    }

    /**
     * The most probable next words. Every model proposes its own best words (several times
     * [limit]); the proposals are scored with the mixture and the best [limit] returned. A word
     * that no model ranks among its proposals cannot appear, which is the price of not scanning
     * the union vocabulary; with one model the result is exactly that model's.
     */
    override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> {
        if (limit <= 0) return emptyList()
        val wanted = if (models.size == 1) limit else limit * PROPOSAL_FACTOR + PROPOSAL_EXTRA
        val ids = IntArray(wanted * models.size)
        var found = 0
        for (m in models.indices) {
            for (proposal in models[m].predict(stateOf(m, state), wanted)) {
                val id = toUnion[m][proposal.wordId]
                var known = false
                for (i in 0 until found) {
                    if (ids[i] == id) {
                        known = true
                        break
                    }
                }
                if (!known) ids[found++] = id
            }
        }
        val scores = FloatArray(found) { logProb(state, ids[it]) }
        val out = ArrayList<NepaliWordPrediction>(minOf(limit, found))
        val used = BooleanArray(found)
        for (round in 0 until found) {
            if (out.size == limit) break
            var best = -1
            for (i in 0 until found) {
                if (used[i]) continue
                if (best < 0 || scores[i] > scores[best] || (scores[i] == scores[best] && ids[i] < ids[best])) best = i
            }
            used[best] = true
            val word = wordOf(ids[best]) ?: continue
            out.add(NepaliWordPrediction(ids[best], word, scores[best]))
        }
        return out
    }

    companion object {
        private const val SPECIAL_COUNT = AksharNgramLanguageModel.SPECIAL_COUNT
        private const val SLOT_BITS = NgramTable.SLOT_BITS
        private const val SLOT_MASK = (1L shl SLOT_BITS) - 1
        private const val PROPOSAL_FACTOR = 4
        private const val PROPOSAL_EXTRA = 8

        /** Largest union vocabulary a state can address. */
        const val MAX_VOCABULARY: Int = (1 shl SLOT_BITS) - 2

        /**
         * Mixes [models]. [weights] gives one positive weight a model; when it is null the weights
         * stored in the files are used. They are divided by their sum, so the same call works for
         * any subset of the packs.
         *
         * @throws IllegalArgumentException for an empty list, a bad weight, or a union vocabulary
         *   that is too large.
         */
        fun of(models: List<AksharNgramLanguageModel>, weights: FloatArray? = null): AksharMixtureLanguageModel {
            require(models.isNotEmpty()) { "a mixture needs at least one model" }
            require(weights == null || weights.size == models.size) { "one weight a model is needed" }
            val raw = FloatArray(models.size) { weights?.get(it) ?: models[it].mixtureWeight }
            var sum = 0.0
            for (value in raw) {
                require(value > 0f && !value.isInfinite()) { "weights must be positive numbers" }
                sum += value
            }
            val logWeights = FloatArray(models.size) { ln(raw[it] / sum).toFloat() }

            // Merge the vocabularies. Every model lists its words in code point order of the key
            // (the word without joiners), so one pass over all of them gives the union in order.
            val count = models.size
            val next = IntArray(count) { SPECIAL_COUNT }
            val keys = arrayOfNulls<String>(count)
            val toUnion = Array(count) { m ->
                IntArray(models[m].vocabularySize) { id -> if (id < SPECIAL_COUNT) id else 0 }
            }
            val chunks = ArrayList<IntArray>()
            var union = SPECIAL_COUNT
            for (m in 0 until count) keys[m] = keyAt(models[m], next[m])
            while (true) {
                var smallest: String? = null
                for (m in 0 until count) {
                    val key = keys[m] ?: continue
                    if (smallest == null || key < smallest) smallest = key
                }
                if (smallest == null) break
                require(union <= MAX_VOCABULARY) { "the union vocabulary is too large" }
                val row = IntArray(count)
                for (m in 0 until count) {
                    if (keys[m] == smallest) {
                        row[m] = next[m]
                        toUnion[m][next[m]] = union
                        next[m]++
                        keys[m] = keyAt(models[m], next[m])
                    }
                }
                chunks.add(row)
                union++
            }
            val toModel = Array(count) { m ->
                IntArray(union) { id -> if (id < SPECIAL_COUNT) id else chunks[id - SPECIAL_COUNT][m] }
            }
            return AksharMixtureLanguageModel(models.toTypedArray(), logWeights, toModel, toUnion, union)
        }

        private fun keyAt(model: AksharNgramLanguageModel, id: Int): String? =
            if (id >= model.vocabularySize) null else model.wordOf(id)?.let { NepaliLmText.wordKey(it) }

        /** ln(exp(a) + exp(b)). */
        internal fun logAdd(a: Float, b: Float): Float {
            if (a == Float.NEGATIVE_INFINITY) return b
            if (b == Float.NEGATIVE_INFINITY) return a
            val high = if (a > b) a else b
            val low = if (a > b) b else a
            return high + ln(1.0 + exp((low - high).toDouble())).toFloat()
        }
    }
}

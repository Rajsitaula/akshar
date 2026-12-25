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
 *
 * ---
 * The tokenisation, beam search and teacher-forced scoring below follow the `Seq2Seq` class of
 * NikitHamal/transliteration (`docs/tlm.js`, commit `1ac0c857cf9f470beca1a90e70700f141c343bea`,
 * MIT License, Copyright (c) 2026 Nikit Hamal) step for step, so that the same model files give the
 * same candidates and scores here as in the upstream implementation.
 */

package org.akshar.linguistics.neural

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The two symbol tables of a model (`vocab.json`): Roman input symbols and Devanagari output symbols. */
class Seq2SeqVocabulary(
    val source: List<String>,
    val target: List<String>,
) {
    private val sourceIndex: Map<String, Int> = source.withIndex().associate { it.value to it.index }
    private val targetIndex: Map<String, Int> = target.withIndex().associate { it.value to it.index }

    /** A model whose input table has no capital letters reads lowercase only. */
    val lowercaseOnly: Boolean get() = source.size < LOWERCASE_ONLY_BELOW

    fun sourceId(symbol: String): Int? = sourceIndex[symbol]

    fun targetId(symbol: String): Int? = targetIndex[symbol]

    companion object {
        private const val LOWERCASE_ONLY_BELOW = 50

        /** Reads `{"src": [...], "tgt": [...]}`. */
        fun parse(json: String): Seq2SeqVocabulary {
            val root = Json.parseToJsonElement(json).jsonObject
            fun table(name: String): List<String> = root.getValue(name).jsonArray.map { it.jsonPrimitive.content }
            return Seq2SeqVocabulary(table("src"), table("tgt"))
        }
    }
}

/** One model output: a Devanagari spelling and its log-probability given the typed letters. */
data class NeuralHypothesis(
    val text: String,
    val logProbability: Double,
)

/**
 * EXPERIMENTAL. A character-level transliteration model on top of a [Seq2SeqStepRuntime]: turns typed
 * letters into token ids, searches the most probable spellings ([NeuralWord.beam]) and gives the
 * log-probability of spellings proposed by other sources ([NeuralWord.score]).
 *
 * Nothing here filters, rewrites or re-ranks a spelling: the output is the model's own.
 *
 * One model is used from one thread at a time.
 *
 * @param maxSourceLength longest input the model reads, the language tag included (`max_src`).
 * @param reverseTarget `true` for a model trained to write the word backwards (`rev`).
 * @param scoreCacheLimit how many `(typed word, spelling)` scores are remembered before the memory is
 *   emptied. The upstream implementation keeps 800,000, which is too much for a phone; a smaller number
 *   changes nothing but how often a spelling is scored again.
 */
class NeuralSeq2SeqModel(
    private val runtime: Seq2SeqStepRuntime,
    val vocabulary: Seq2SeqVocabulary,
    private val maxSourceLength: Int,
    private val reverseTarget: Boolean = false,
    private val scoreCacheLimit: Int = DEFAULT_SCORE_CACHE_LIMIT,
) {
    private val scored = HashMap<String, Double>()

    /** Forgets every remembered score. */
    fun clearScores() = scored.clear()

    /** Token ids of [roman] as the model reads them: the language tag, then every letter it knows. */
    fun sourceIds(roman: String, language: String = NEPALI): LongArray {
        val word = if (vocabulary.lowercaseOnly) roman.lowercase() else roman
        val ids = ArrayList<Long>(word.length + 1)
        ids.add((vocabulary.sourceId("<$language>") ?: error("language tag <$language> not in the model")).toLong())
        for (symbol in codePoints(word)) {
            val id = vocabulary.sourceId(symbol) ?: continue
            ids.add(id.toLong())
        }
        val kept = minOf(ids.size, maxSourceLength)
        return LongArray(kept) { ids[it] }
    }

    /**
     * Encodes [roman] once. The returned word is used for any number of [NeuralWord.beam] and
     * [NeuralWord.score] calls and then closed.
     *
     * @param shouldStop asked between decoder calls; when it answers `true` the running call returns
     *   nothing ([NeuralWord.beam]) or all-unscored ([NeuralWord.score]).
     */
    fun open(roman: String, language: String = NEPALI, shouldStop: () -> Boolean = { false }): NeuralWord =
        NeuralWord(runtime.encode(sourceIds(roman, language)), "$language\u0001$roman\u0001", shouldStop)

    /** The encoded typed word. Not thread safe; one word belongs to one request. */
    inner class NeuralWord internal constructor(
        private val encoded: EncodedSource,
        private val cachePrefix: String,
        private val shouldStop: () -> Boolean,
    ) {
        /**
         * Log-probability of each of [candidates] given the typed word, [UNSCORABLE] for a spelling the
         * model cannot write (a symbol outside its output table, or longer than it was trained for).
         *
         * A spelling is scored once per typed word, in one decoder call together with the other spellings
         * of the same request that have no score yet, and then remembered: the quantised models give
         * slightly different numbers for the same spelling in a different batch, and this is the
         * batching of the upstream implementation.
         */
        fun score(candidates: List<String>): DoubleArray {
            val missing = ArrayList<String>()
            val seen = HashSet<String>()
            for (candidate in candidates) {
                if (cachePrefix + candidate !in scored && seen.add(candidate)) missing.add(candidate)
            }
            if (missing.isNotEmpty()) {
                val fresh = scoreBatch(missing) ?: return DoubleArray(candidates.size) { UNSCORABLE }
                for (i in missing.indices) scored[cachePrefix + missing[i]] = fresh[i]
            }
            val out = DoubleArray(candidates.size) { scored[cachePrefix + candidates[it]] ?: UNSCORABLE }
            if (scored.size > scoreCacheLimit) scored.clear()
            return out
        }

        private fun scoreBatch(candidates: List<String>): DoubleArray? {
            val out = DoubleArray(candidates.size) { UNSCORABLE }
            val rowsOf = ArrayList<Int>()
            val idsOf = ArrayList<IntArray>()
            for (i in candidates.indices) {
                val written = if (reverseTarget) reversed(candidates[i]) else candidates[i]
                if (written.length > MAX_CANDIDATE_LENGTH) continue
                val ids = targetIds(written) ?: continue
                rowsOf.add(i)
                idsOf.add(ids)
            }
            if (rowsOf.isEmpty()) return out
            val rows = rowsOf.size
            val length = idsOf.maxOf { it.size } + 1
            val target = LongArray(rows * length)
            val label = IntArray(rows * length)
            for (a in 0 until rows) {
                val ids = idsOf[a]
                // Decoder input: start symbol then the spelling. Label: the spelling then the end symbol.
                target[a * length] = BOS.toLong()
                for (j in ids.indices) {
                    target[a * length + j + 1] = ids[j].toLong()
                    label[a * length + j] = ids[j]
                }
                label[a * length + ids.size] = EOS
            }
            if (shouldStop()) return null
            val result = runtime.decode(encoded, rows, length, target)
            result.state?.close()
            val logp = result.logProbabilities
            val width = runtime.targetVocabularySize
            for (a in 0 until rows) {
                var sum = 0.0
                for (j in 0 until length) {
                    val wanted = label[a * length + j]
                    if (wanted == PAD) break
                    sum += logp[(a * length + j) * width + wanted].toDouble()
                }
                out[rowsOf[a]] = sum
            }
            return out
        }

        /**
         * The [width] most probable spellings found by beam search, best first, without duplicates. Empty
         * when the request was stopped.
         */
        fun beam(width: Int): List<NeuralHypothesis> {
            require(width > 0) { "beam width must be positive" }
            val vocabularySize = runtime.targetVocabularySize
            var tokens = Array(width) { intArrayOf(BOS) }
            var score = FloatArray(width) { DEAD }
            score[0] = 0f
            var finished = BooleanArray(width)
            var state: DecoderState? = null
            var parents: IntArray? = null
            try {
                for (step in 0 until MAX_STEPS) {
                    if (shouldStop()) return emptyList()
                    val length = if (runtime.incremental) 1 else tokens[0].size
                    val target = LongArray(width * length)
                    for (k in 0 until width) {
                        val row = tokens[k]
                        if (runtime.incremental) {
                            target[k] = row[row.size - 1].toLong()
                        } else {
                            for (j in 0 until length) target[k * length + j] = row[j].toLong()
                        }
                    }
                    val result = runtime.decode(
                        encoded, width, length, target,
                        state = state, parents = parents, wantState = runtime.incremental,
                    )
                    state = result.state
                    val logp = result.logProbabilities
                    val top = TopRows(width, vocabularySize)
                    for (k in 0 until width) {
                        if (finished[k]) {
                            top.offer(score[k].toDouble(), k, PAD)
                            continue
                        }
                        val base = score[k]
                        if (base <= DEAD_BELOW) continue
                        val offset = (k * length + length - 1) * vocabularySize
                        for (v in FIRST_REAL_SYMBOL until vocabularySize) {
                            top.offer(base.toDouble() + logp[offset + v].toDouble(), k, v)
                        }
                    }
                    val nextTokens = Array(width) { j -> tokens[top.row[j]] + top.symbol[j] }
                    val nextFinished = BooleanArray(width) { j -> finished[top.row[j]] || top.symbol[j] == EOS }
                    score = FloatArray(width) { j -> top.score[j].toFloat() }
                    parents = top.row.copyOf()
                    tokens = nextTokens
                    finished = nextFinished
                    if (finished.all { it }) break
                }
            } finally {
                state?.close()
            }
            val out = ArrayList<NeuralHypothesis>(width)
            val seen = HashSet<String>()
            for (k in 0 until width) {
                val text = StringBuilder()
                for (i in 1 until tokens[k].size) {
                    val id = tokens[k][i]
                    if (id == PAD || id == EOS) break
                    text.append(vocabulary.target[id])
                }
                val word = if (reverseTarget) reversed(text.toString()) else text.toString()
                if (word.isNotEmpty() && score[k] > DEAD_BELOW && seen.add(word)) {
                    out.add(NeuralHypothesis(word, score[k].toDouble()))
                }
            }
            return out
        }

        fun close() = encoded.close()
    }

    private fun targetIds(written: String): IntArray? {
        val symbols = codePoints(written)
        val ids = IntArray(symbols.size)
        for (i in symbols.indices) ids[i] = vocabulary.targetId(symbols[i]) ?: return null
        return ids
    }

    /** The [width] best `(score, row, symbol)` of one beam step: higher score first, then the lower slot. */
    private class TopRows(private val width: Int, private val vocabularySize: Int) {
        val score = DoubleArray(width) { EMPTY_SLOT }
        val row = IntArray(width)
        val symbol = IntArray(width)

        fun offer(s: Double, k: Int, v: Int) {
            if (!before(s, k, v, width - 1)) return
            var p = width - 1
            while (p > 0 && before(s, k, v, p - 1)) {
                score[p] = score[p - 1]
                row[p] = row[p - 1]
                symbol[p] = symbol[p - 1]
                p--
            }
            score[p] = s
            row[p] = k
            symbol[p] = v
        }

        private fun before(s: Double, k: Int, v: Int, slot: Int): Boolean =
            s > score[slot] ||
                (s == score[slot] && k * vocabularySize + v < row[slot] * vocabularySize + symbol[slot])

        private companion object {
            const val EMPTY_SLOT = -1e30
        }
    }

    companion object {
        const val NEPALI = "ne"

        /** Score of a spelling the model cannot write. */
        const val UNSCORABLE = -1e9

        const val DEFAULT_SCORE_CACHE_LIMIT = 20_000

        private const val PAD = 0
        private const val BOS = 1
        private const val EOS = 2
        private const val FIRST_REAL_SYMBOL = 2
        private const val MAX_STEPS = 34
        private const val MAX_CANDIDATE_LENGTH = 32
        private const val DEAD = -1e9f
        private const val DEAD_BELOW = -1e8f

        /** The Unicode code points of [text], one string each. */
        internal fun codePoints(text: String): List<String> {
            val out = ArrayList<String>(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    out.add(text.substring(i, i + 2))
                    i += 2
                } else {
                    out.add(c.toString())
                    i++
                }
            }
            return out
        }

        internal fun reversed(text: String): String = codePoints(text).asReversed().joinToString("")
    }
}

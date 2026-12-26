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

package org.akshar.linguistics.neural

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import org.akshar.linguistics.NeuralFallbackEngine

/**
 * A model ready for use: the platform runtime and what [NeuralSeq2SeqModel] needs to drive it.
 *
 * @param maxSourceLength `max_src` of the model's `config.json`.
 * @param reverseTarget `rev` of the model's `config.json`.
 * @param memoryBytes what the loaded model holds in memory, as far as the platform can tell.
 */
class LoadedNeuralModel(
    val runtime: Seq2SeqStepRuntime,
    val vocabulary: Seq2SeqVocabulary,
    val maxSourceLength: Int,
    val reverseTarget: Boolean = false,
    val memoryBytes: Long = 0L,
)

/**
 * EXPERIMENTAL. The [NeuralFallbackEngine] of a model that runs through a [Seq2SeqStepRuntime]
 * (ONNX Runtime on Android and on the desktop). The platform supplies only [load]; candidate search and
 * scoring are those of [NeuralSeq2SeqModel], the same on every platform.
 *
 * Nothing typed is kept: the scores the model remembers while one word is ranked are dropped at the
 * end of every [beamSearch], [scoreCandidates], and [beamAndScore] call, so a result depends on its
 * arguments only and no input outlives the call.
 *
 * Threading: [ensureLoaded], [releaseMemory], [beamSearch], [scoreCandidates], and [beamAndScore]
 * are called from one worker thread, never at the same time. [cancelInFlight] and
 * [currentGeneration] may be called from any thread.
 *
 * @param load opens the model files and returns the loaded model, or `null` when the files are absent
 *   or fail their check. It is called on the worker thread, at most once per load.
 */
@OptIn(ExperimentalAtomicApi::class)
class StepRuntimeNeuralEngine(
    private val load: () -> LoadedNeuralModel?,
) : NeuralFallbackEngine {
    private var loaded: LoadedNeuralModel? = null
    private var model: NeuralSeq2SeqModel? = null

    private val generation = AtomicLong(1L)

    override val isLoaded: Boolean get() = model != null

    override fun ensureLoaded(): Boolean {
        if (model != null) return true
        val fresh = load() ?: return false
        loaded = fresh
        model = NeuralSeq2SeqModel(fresh.runtime, fresh.vocabulary, fresh.maxSourceLength, fresh.reverseTarget)
        return true
    }

    override fun releaseMemory() {
        val old = loaded
        model = null
        loaded = null
        old?.runtime?.close()
    }

    override fun estimatedMemoryBytes(): Long = loaded?.memoryBytes ?: 0L

    override fun cancelInFlight(): Long = generation.addAndFetch(1L)

    override fun currentGeneration(): Long = generation.load()

    override fun beamSearch(
        roman: String,
        beamSize: Int,
        maxResults: Int,
        cancelGen: Long,
    ): List<Pair<String, Double>> {
        val active = model ?: return emptyList()
        if (roman.isEmpty() || beamSize <= 0 || maxResults <= 0 || stale(cancelGen)) return emptyList()
        val word = active.open(roman) { stale(cancelGen) }
        try {
            return word.beam(beamSize).take(maxResults).map { it.text to it.logProbability }
        } finally {
            word.close()
            active.clearScores()
        }
    }

    override fun scoreCandidates(
        roman: String,
        candidates: List<String>,
        cancelGen: Long,
    ): DoubleArray {
        val active = model ?: return DoubleArray(0)
        if (roman.isEmpty() || candidates.isEmpty() || stale(cancelGen)) return DoubleArray(0)
        val word = active.open(roman) { stale(cancelGen) }
        try {
            val scores = word.score(candidates)
            return if (stale(cancelGen)) DoubleArray(0) else scores
        } finally {
            word.close()
            active.clearScores()
        }
    }

    override fun beamAndScore(
        roman: String,
        beamSize: Int,
        maxResults: Int,
        cancelGen: Long,
        candidatesToScore: (List<Pair<String, Double>>) -> List<String>,
    ): Pair<List<Pair<String, Double>>, DoubleArray> {
        val active = model ?: return emptyList<Pair<String, Double>>() to DoubleArray(0)
        if (roman.isEmpty() || beamSize <= 0 || maxResults <= 0 || stale(cancelGen)) {
            return emptyList<Pair<String, Double>>() to DoubleArray(0)
        }
        val word = active.open(roman) { stale(cancelGen) }
        try {
            val beam = word.beam(beamSize).take(maxResults).map { it.text to it.logProbability }
            if (beam.isEmpty() || stale(cancelGen)) {
                return emptyList<Pair<String, Double>>() to DoubleArray(0)
            }
            val extra = candidatesToScore(beam)
            if (extra.isEmpty() || stale(cancelGen)) {
                return beam to DoubleArray(0)
            }
            val scores = word.score(extra)
            return if (stale(cancelGen)) {
                emptyList<Pair<String, Double>>() to DoubleArray(0)
            } else {
                beam to scores
            }
        } finally {
            word.close()
            active.clearScores()
        }
    }

    private fun stale(cancelGen: Long): Boolean = cancelGen != 0L && cancelGen != generation.load()
}

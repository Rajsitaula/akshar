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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StepRuntimeNeuralEngineTest {
    private class Loader(private val available: Boolean = true) {
        var calls = 0
        var runtime: StandInSeq2SeqRuntime? = null
        fun load(): LoadedNeuralModel? {
            calls++
            if (!available) return null
            val fresh = StandInSeq2SeqRuntime(incremental = true)
            runtime = fresh
            return LoadedNeuralModel(fresh, StandInSeq2SeqRuntime.VOCABULARY, maxSourceLength = 34, memoryBytes = 4_096)
        }
    }

    @Test
    fun nothingIsLoadedUntilAsked() {
        val loader = Loader()
        val engine = StepRuntimeNeuralEngine(loader::load)
        assertFalse(engine.isLoaded)
        assertEquals(0L, engine.estimatedMemoryBytes())
        assertTrue(engine.beamSearch("nepal").isEmpty())
        assertEquals(0, engine.scoreCandidates("nepal", listOf("क")).size)
        assertEquals(0, loader.calls)
    }

    @Test
    fun missingFilesLeaveTheEngineUnloaded() {
        val loader = Loader(available = false)
        val engine = StepRuntimeNeuralEngine(loader::load)
        assertFalse(engine.ensureLoaded())
        assertFalse(engine.isLoaded)
        assertTrue(engine.beamSearch("nepal").isEmpty())
    }

    @Test
    fun aLoadedEngineSearchesAndScores() {
        val loader = Loader()
        val engine = StepRuntimeNeuralEngine(loader::load)
        assertTrue(engine.ensureLoaded())
        assertTrue(engine.ensureLoaded())
        assertEquals(1, loader.calls)
        assertEquals(4_096L, engine.estimatedMemoryBytes())
        val found = engine.beamSearch("nepal", beamSize = 5, maxResults = 2)
        assertEquals(2, found.size)
        assertEquals(StandInSeq2SeqRuntime.bestSpelling("nepal"), found[0].first)
        val scores = engine.scoreCandidates("nepal", listOf(found[0].first, "ॐ"))
        assertTrue(kotlin.math.abs(scores[0] - found[0].second) < 1e-4)
        assertEquals(NeuralSeq2SeqModel.UNSCORABLE, scores[1])
    }

    @Test
    fun aStaleRequestReturnsNothing() {
        val engine = StepRuntimeNeuralEngine(Loader()::load)
        engine.ensureLoaded()
        val old = engine.currentGeneration()
        val current = engine.cancelInFlight()
        assertEquals(current, engine.currentGeneration())
        assertTrue(engine.beamSearch("nepal", cancelGen = old).isEmpty())
        assertEquals(0, engine.scoreCandidates("nepal", listOf("क"), cancelGen = old).size)
        assertFalse(engine.beamSearch("nepal", cancelGen = current).isEmpty())
        assertFalse(engine.beamSearch("nepal", cancelGen = 0L).isEmpty())
    }

    @Test
    fun nothingIsRememberedBetweenCalls() {
        val loader = Loader()
        val engine = StepRuntimeNeuralEngine(loader::load)
        engine.ensureLoaded()
        val word = StandInSeq2SeqRuntime.bestSpelling("nepal")
        val first = engine.scoreCandidates("nepal", listOf(word))
        val calls = loader.runtime!!.decodeCalls
        val second = engine.scoreCandidates("nepal", listOf(word))
        assertTrue(loader.runtime!!.decodeCalls > calls)
        assertEquals(first[0], second[0])
    }

    @Test
    fun beamAndScoreEncodesOnceAndMatchesSeparateCalls() {
        val loader = Loader()
        val engine = StepRuntimeNeuralEngine(loader::load)
        assertTrue(engine.ensureLoaded())
        val runtime = loader.runtime!!
        val encodesBefore = runtime.encodeCalls
        val extras = listOf(StandInSeq2SeqRuntime.bestSpelling("nepal"), "ॐ")
        val (beam, scores) = engine.beamAndScore("nepal", beamSize = 5, maxResults = 2) { extras }
        assertEquals(encodesBefore + 1, runtime.encodeCalls, "beamAndScore must encode the source only once")
        assertEquals(2, beam.size)
        assertEquals(extras.size, scores.size)
        assertTrue(kotlin.math.abs(scores[0] - beam[0].second) < 1e-4)
        assertEquals(NeuralSeq2SeqModel.UNSCORABLE, scores[1])
    }

    @Test
    fun releasingClosesTheRuntimeAndAllowsALaterLoad() {
        val loader = Loader()
        val engine = StepRuntimeNeuralEngine(loader::load)
        engine.ensureLoaded()
        val first = loader.runtime!!
        engine.releaseMemory()
        assertTrue(first.closed)
        assertFalse(engine.isLoaded)
        assertEquals(0L, engine.estimatedMemoryBytes())
        assertTrue(engine.ensureLoaded())
        assertEquals(2, loader.calls)
    }
}

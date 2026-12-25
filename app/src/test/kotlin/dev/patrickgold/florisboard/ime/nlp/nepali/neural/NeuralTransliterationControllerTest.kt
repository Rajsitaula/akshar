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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The lifecycle of the transliteration model, with a model that has no weights: loading, reuse,
 * remembered words, stale requests, failures and giving memory back. No Android class is needed.
 */
class NeuralTransliterationControllerTest {
    private class Fixture(
        config: NeuralControllerConfig = NeuralControllerConfig(idleReleaseMillis = 0L),
        private val outcome: (attempt: Int, runtime: FakeSeq2SeqRuntime) -> NeuralLoad = { _, runtime ->
            NeuralLoad.Loaded(runtime.asLoaded())
        },
    ) {
        val loadCalls = AtomicInteger()
        val runtimes = ArrayList<FakeSeq2SeqRuntime>()
        val events = ArrayList<String>()
        val controller = NeuralTransliterationController(
            load = {
                val runtime = FakeSeq2SeqRuntime()
                synchronized(runtimes) { runtimes.add(runtime) }
                outcome(loadCalls.incrementAndGet(), runtime)
            },
            config = config,
            listener = { event, _, _ -> synchronized(events) { events.add(event) } },
        )

        fun ask(word: String, mayRemember: Boolean = true): NeuralBeam = runBlocking {
            controller.beam(word, controller.newRequest(), mayRemember)
        }

        fun close() = controller.shutdown()
    }

    private fun NeuralBeam.words(): List<String> = assertIs<NeuralBeam.Ready>(this).hypotheses.map { it.text }

    @Test
    fun `nothing is loaded until a word is asked, and the model is then reused`() {
        val f = Fixture()
        try {
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertEquals(0, f.loadCalls.get())
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("namaste"), f.ask("namaste").words().first())
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("ghar"), f.ask("ghar").words().first())
            assertEquals(1, f.loadCalls.get())
            assertEquals(NeuralState.READY, f.controller.state)
            val status = f.controller.status()
            assertEquals(1, status.loads)
            assertEquals(2L, status.inferences)
            assertEquals(1234L, status.modelBytes)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a beam holds at most the configured number of spellings, best first`() {
        val f = Fixture(NeuralControllerConfig(idleReleaseMillis = 0L, beamWidth = 4, maxResults = 3))
        try {
            val answer = assertIs<NeuralBeam.Ready>(f.ask("kalam"))
            assertTrue(answer.hypotheses.size in 1..3)
            assertEquals(answer.hypotheses.sortedByDescending { it.logProbability }, answer.hypotheses)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a remembered word is answered without running the model again`() {
        val f = Fixture()
        try {
            val first = f.ask("namaste").words()
            val encodesAfterFirst = f.runtimes.single().encodeCalls
            val again = assertIs<NeuralBeam.Ready>(f.ask("namaste"))
            assertEquals(first, again.hypotheses.map { it.text })
            assertEquals(0.0, again.inferenceMillis)
            assertEquals(encodesAfterFirst, f.runtimes.single().encodeCalls)
            assertEquals(first, f.controller.cached("namaste")?.map { it.text })
        } finally {
            f.close()
        }
    }

    @Test
    fun `a private session neither stores a word nor reads a stored one`() {
        val f = Fixture()
        try {
            f.ask("gopya", mayRemember = false)
            assertNull(f.controller.cached("gopya"))
            assertEquals(0, f.controller.status().cachedWords)

            f.ask("namaste", mayRemember = true)
            val encodes = f.runtimes.single().encodeCalls
            f.ask("namaste", mayRemember = false)
            assertEquals(encodes + 1, f.runtimes.single().encodeCalls, "the stored answer must not be used")
        } finally {
            f.close()
        }
    }

    @Test
    fun `remembered words are bounded and the least recently used one goes first`() {
        val f = Fixture(NeuralControllerConfig(idleReleaseMillis = 0L, beamCacheEntries = 3))
        try {
            for (word in listOf("ka", "kha", "ga", "gha", "ma")) f.ask(word)
            assertEquals(3, f.controller.status().cachedWords)
            assertNull(f.controller.cached("ka"))
            assertNull(f.controller.cached("kha"))
            assertNotNull(f.controller.cached("ma"))
        } finally {
            f.close()
        }
    }

    @Test
    fun `a request that is already stale is dropped before anything is loaded`() {
        val f = Fixture()
        try {
            val old = f.controller.newRequest()
            f.controller.newRequest()
            val answer = runBlocking { f.controller.beam("namaste", old, mayRemember = true) }
            assertIs<NeuralBeam.Cancelled>(answer)
            assertEquals(0, f.loadCalls.get())
            assertEquals(1L, f.controller.status().cancelled)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a running request stops when a newer one arrives and leaves nothing behind`() {
        val f = Fixture()
        try {
            f.ask("ghar")
            val runtime = f.runtimes.single()
            runtime.holdDecode = true
            var answer: NeuralBeam? = null
            val token = f.controller.newRequest()
            val worker = thread { answer = runBlocking { f.controller.beam("namaste", token, mayRemember = true) } }
            assertTrue(runtime.decodeEntered.await(10, TimeUnit.SECONDS), "the decoder was never called")
            f.controller.newRequest()
            runtime.letDecodeGo.countDown()
            worker.join(10_000)
            assertIs<NeuralBeam.Cancelled>(answer)
            assertNull(f.controller.cached("namaste"))
            // The model is still usable for the next word.
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("pani"), f.ask("pani").words().first())
            assertEquals(1, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `missing files switch the model off for good and are looked for only once`() {
        val f = Fixture(outcome = { _, _ ->
            NeuralLoad.Failed(NeuralUnavailable.NOT_BUNDLED, "no model file in this build", permanent = true)
        })
        try {
            val first = assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertEquals(NeuralUnavailable.NOT_BUNDLED, first.reason)
            assertIs<NeuralBeam.Unavailable>(f.ask("ghar"))
            assertEquals(1, f.loadCalls.get())
            assertEquals(NeuralState.UNAVAILABLE, f.controller.state)
            assertFalse(f.controller.isUsable)
            assertEquals(NeuralUnavailable.NOT_BUNDLED, f.controller.status().unavailable)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a load that fails once is tried again and then works`() {
        val f = Fixture(outcome = { attempt, runtime ->
            if (attempt == 1) {
                NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, "made for the test", permanent = false)
            } else {
                NeuralLoad.Loaded(runtime.asLoaded())
            }
        })
        try {
            assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertTrue(f.controller.isUsable)
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("namaste"), f.ask("namaste").words().first())
            assertEquals(2, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `repeated load failures end in giving up`() {
        val f = Fixture(
            config = NeuralControllerConfig(idleReleaseMillis = 0L, maxLoadAttempts = 2),
            outcome = { _, _ -> NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, "made for the test", false) },
        )
        try {
            repeat(4) { assertIs<NeuralBeam.Unavailable>(f.ask("namaste")) }
            assertEquals(2, f.loadCalls.get())
            assertEquals(NeuralState.UNAVAILABLE, f.controller.state)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a loader that throws is a failed load, not a crash`() {
        val f = Fixture(outcome = { _, _ -> throw IllegalStateException("made for the test") })
        try {
            val answer = assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertEquals(NeuralUnavailable.LOAD_FAILED, answer.reason)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a failing inference closes the model, the next word loads a fresh one`() {
        val f = Fixture()
        try {
            f.ask("ghar")
            val broken = f.runtimes.single()
            broken.failDecode = true
            assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertTrue(broken.closed)
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("namaste"), f.ask("namaste").words().first())
            assertEquals(2, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `inference that keeps failing ends in giving up`() {
        val f = Fixture(
            config = NeuralControllerConfig(idleReleaseMillis = 0L, maxInferenceFailures = 2),
            outcome = { _, runtime ->
                runtime.failDecode = true
                NeuralLoad.Loaded(runtime.asLoaded())
            },
        )
        try {
            repeat(3) { assertIs<NeuralBeam.Unavailable>(f.ask("namaste")) }
            assertEquals(NeuralState.UNAVAILABLE, f.controller.state)
            assertEquals(2, f.loadCalls.get())
            assertTrue(f.runtimes.all { it.closed })
        } finally {
            f.close()
        }
    }

    @Test
    fun `low memory drops remembered words, critical memory closes the model, and it comes back`() {
        val f = Fixture()
        try {
            f.ask("namaste")
            val first = f.runtimes.single()

            // The keyboard was hidden: nothing is given up for that alone.
            f.controller.trimMemory(TRIM_MEMORY_UI_HIDDEN)
            f.controller.awaitIdle()
            assertNotNull(f.controller.cached("namaste"))
            assertFalse(first.closed)

            f.controller.trimMemory(NeuralTransliterationController.TRIM_MEMORY_RUNNING_LOW)
            f.controller.awaitIdle()
            assertNull(f.controller.cached("namaste"))
            assertFalse(first.closed)
            assertEquals(NeuralState.READY, f.controller.state)

            f.controller.trimMemory(NeuralTransliterationController.TRIM_MEMORY_RUNNING_CRITICAL)
            f.controller.awaitIdle()
            assertTrue(first.closed)
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertEquals(0L, f.controller.status().modelBytes)

            assertEquals(FakeSeq2SeqRuntime.bestSpelling("namaste"), f.ask("namaste").words().first())
            assertEquals(2, f.loadCalls.get())

            f.controller.trimMemory(NeuralTransliterationController.TRIM_MEMORY_BACKGROUND)
            f.controller.awaitIdle()
            assertTrue(f.runtimes.all { it.closed })
            assertEquals(2, f.controller.status().releases)
            val events = synchronized(f.events) { f.events.toList() }
            assertEquals(listOf("loaded", "released", "loaded", "released"), events)
        } finally {
            f.close()
        }
    }

    @Test
    fun `the model is closed after the idle period and loads again on the next word`() {
        val f = Fixture(NeuralControllerConfig(idleReleaseMillis = 60L))
        try {
            f.ask("namaste")
            val first = f.runtimes.single()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!first.closed && System.nanoTime() < deadline) Thread.sleep(20)
            assertTrue(first.closed, "the idle model was not closed")
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("ghar"), f.ask("ghar").words().first())
            assertEquals(2, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `warm-up returns at once, loads in the background and happens once`() {
        val f = Fixture()
        try {
            f.controller.warmUp()
            f.controller.warmUp()
            f.controller.awaitIdle()
            assertEquals(NeuralState.READY, f.controller.state)
            assertEquals(1, f.loadCalls.get())
            assertTrue(f.runtimes.single().encodeCalls >= 1, "the warm-up word was not decoded")
            // The warm-up word is not a typed word: it is not remembered.
            assertEquals(0, f.controller.status().cachedWords)
            f.controller.warmUp()
            f.controller.awaitIdle()
            assertEquals(1, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `release stops work, closes the model and forgets the words`() {
        val f = Fixture()
        try {
            f.ask("namaste")
            f.controller.release("test")
            f.controller.awaitIdle()
            assertTrue(f.runtimes.single().closed)
            assertEquals(0, f.controller.status().cachedWords)
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
        } finally {
            f.close()
        }
    }

    @Test
    fun `the end of the input session forgets the remembered words and keeps the model loaded`() {
        val f = Fixture()
        try {
            f.ask("namaste")
            f.ask("ghar")
            assertEquals(2, f.controller.status().cachedWords)
            f.controller.endSession()
            assertEquals(0, f.controller.status().cachedWords)
            assertNull(f.controller.cached("namaste"))
            assertNull(f.controller.cached("ghar"))
            assertEquals(1L, f.controller.status().sessionsEnded)
            // Weights are not input: the model stays, and the next session uses it without a new load.
            f.controller.awaitIdle()
            assertEquals(NeuralState.READY, f.controller.state)
            assertFalse(f.runtimes.single().closed)
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("pani"), f.ask("pani").words().first())
            assertEquals(1, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `a request that is running when the session ends is stopped and stores nothing`() {
        val f = Fixture()
        try {
            f.ask("ghar")
            val runtime = f.runtimes.single()
            runtime.holdDecode = true
            var answer: NeuralBeam? = null
            val token = f.controller.newRequest()
            val worker = thread { answer = runBlocking { f.controller.beam("namaste", token, mayRemember = true) } }
            assertTrue(runtime.decodeEntered.await(10, TimeUnit.SECONDS), "the decoder was never called")
            f.controller.endSession()
            runtime.letDecodeGo.countDown()
            worker.join(10_000)
            assertIs<NeuralBeam.Cancelled>(answer)
            // Neither the word of the stopped request nor the one remembered before is left.
            assertNull(f.controller.cached("namaste"))
            assertNull(f.controller.cached("ghar"))
            assertEquals(0, f.controller.status().cachedWords)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a request made before the session ended is dropped before anything is loaded`() {
        val f = Fixture()
        try {
            val staleToken = f.controller.newRequest()
            f.controller.endSession()
            // The token was handed out before the session ended: nothing is loaded or decoded for it.
            val answer = runBlocking { f.controller.beam("namaste", staleToken, mayRemember = true) }
            assertIs<NeuralBeam.Cancelled>(answer)
            assertEquals(0, f.loadCalls.get())
            assertNull(f.controller.cached("namaste"))
        } finally {
            f.close()
        }
    }

    /** Rows of a ranker that are not there: counts what the controller tells it. */
    private class FakeRows : NeuralRowMemory {
        @Volatile
        var stored = 0

        @Volatile
        var sessionsEnded = 0

        override val rankerName: String get() = "fake"

        override fun endSession() {
            sessionsEnded++
            stored = 0
        }

        override fun clear() {
            stored = 0
        }

        override fun size(): Int = stored
    }

    @Test
    fun `work for a ranker runs on the model's thread with the model, and is timed as one word`() {
        val f = Fixture()
        try {
            val token = f.controller.newRequest()
            val engine = f.controller.rankingEngine
            val answer = runBlocking {
                f.controller.refine(token, mayRecord = true) {
                    check(engine.ensureLoaded())
                    val beam = engine.beamSearch("namaste", 5, 5, token)
                    engine.scoreCandidates("namaste", beam.map { it.first }, token).size
                }
            }
            assertFalse(answer.cancelled)
            assertNull(answer.unavailable)
            assertEquals(answer.beam.size, answer.value)
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("namaste"), answer.beam.first().text)
            val status = f.controller.status()
            assertEquals(1L, status.inferences)
            assertEquals(1, status.inferenceTimes.samples)
            assertEquals(1, status.waitTimes.samples)
            assertEquals(1, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `stale work for a ranker is not run at all`() {
        val f = Fixture()
        try {
            val old = f.controller.newRequest()
            f.controller.newRequest()
            var ran = false
            val answer = runBlocking { f.controller.refine(old, mayRecord = true) { ran = true } }
            assertTrue(answer.cancelled)
            assertNull(answer.value)
            assertFalse(ran)
            assertEquals(0, f.loadCalls.get())
            assertEquals(1L, f.controller.status().cancelled)
        } finally {
            f.close()
        }
    }

    @Test
    fun `work for a ranker that throws is a failed inference, not a crash`() {
        val f = Fixture()
        try {
            f.ask("ghar")
            val answer = runBlocking {
                f.controller.refine<String>(f.controller.newRequest(), mayRecord = true) {
                    throw IllegalStateException("made for the test")
                }
            }
            assertNull(answer.value)
            assertFalse(answer.cancelled)
            assertNotNull(answer.unavailable)
            // As after any failed inference: the model is closed and comes back with the next word.
            assertTrue(f.runtimes.single().closed)
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("pani"), f.ask("pani").words().first())
            assertEquals(2, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `work for a ranker in a private session leaves no duration behind`() {
        val f = Fixture()
        try {
            val token = f.controller.newRequest()
            val engine = f.controller.rankingEngine
            val answer = runBlocking {
                f.controller.refine(token, mayRecord = false) {
                    check(engine.ensureLoaded())
                    engine.beamSearch("gopya", 5, 5, token).size
                }
            }
            assertTrue(assertNotNull(answer.value) > 0)
            val status = f.controller.status()
            assertEquals(0, status.inferenceTimes.samples)
            assertEquals(0, status.waitTimes.samples)
            assertEquals(0.0, status.lastInferenceMillis)
        } finally {
            f.close()
        }
    }

    @Test
    fun `the controller forgets the ranker's rows whenever it forgets its own`() {
        val f = Fixture()
        val rows = FakeRows()
        f.controller.rowMemory = rows
        try {
            rows.stored = 3
            assertEquals(3, f.controller.status().cachedWords)
            assertEquals("fake", f.controller.status().ranker)

            f.controller.endSession()
            assertEquals(1, rows.sessionsEnded)
            assertEquals(0, rows.stored)

            rows.stored = 2
            f.controller.trimMemory(NeuralTransliterationController.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(0, rows.stored)

            rows.stored = 2
            f.controller.release("test")
            assertEquals(0, rows.stored)
            assertEquals(2, rows.sessionsEnded, "a release stops the ranker's work in flight as well")
        } finally {
            f.close()
        }
    }

    @Test
    fun `a row stored by work that was running while the session ended is forgotten again`() {
        val f = Fixture()
        val rows = FakeRows()
        f.controller.rowMemory = rows
        try {
            val token = f.controller.newRequest()
            val answer = runBlocking {
                f.controller.refine(token, mayRecord = true) {
                    // The session ends while the work runs, and the work stores its row after that:
                    // the order in which a ranker that checks first and stores later can be caught.
                    f.controller.endSession()
                    rows.stored = 1
                    "row"
                }
            }
            assertTrue(answer.cancelled)
            assertNull(answer.value)
            assertEquals(0, rows.stored, "nothing derived from the text of an ended session may stay")
        } finally {
            f.close()
        }
    }

    private companion object {
        // android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        const val TRIM_MEMORY_UI_HIDDEN = 20
    }
}

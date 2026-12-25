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
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.GateSkipReason
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.Stage1Result
import org.akshar.linguistics.Stage2Result
import org.akshar.linguistics.neural.NeuralRankingConfig
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The neural-primary ranker of the core on top of the keyboard's model controller, typed the way
 * `NepaliRomanizedProvider` types: stage 1 at once, stage 2 inside
 * [NeuralTransliterationController.refine]. The model has no weights ([FakeSeq2SeqRuntime]), so
 * the rows themselves mean nothing here; what is tested is who is asked, what is remembered and
 * that one call of the controller ends a session for the ranker too.
 */
class NeuralPrimaryRowsTest {
    private class Typed(val stage1: Stage1Result, val answer: NeuralRefinement<Stage2Result>)

    private class Fixture(
        softProperNouns: Boolean = false,
        private val outcome: (attempt: Int, runtime: FakeSeq2SeqRuntime) -> NeuralLoad = { _, runtime ->
            NeuralLoad.Loaded(runtime.asLoaded())
        },
    ) {
        val loadCalls = AtomicInteger()
        val runtimes = ArrayList<FakeSeq2SeqRuntime>()
        val controller = NeuralTransliterationController(
            load = {
                val runtime = FakeSeq2SeqRuntime()
                synchronized(runtimes) { runtimes.add(runtime) }
                outcome(loadCalls.incrementAndGet(), runtime)
            },
            config = NeuralControllerConfig(idleReleaseMillis = 0L, maxInferenceFailures = 2),
        )
        val rows = NeuralPrimaryRows(LEXICON, ENGLISH, softProperNouns, controller)

        fun stage1(word: String, private: Boolean = false): Stage1Result = rows.coordinator.stage1Immediate(
            romanizedWord = word,
            maxCandidates = ROW,
            isPrivateSession = private,
        )

        fun refine(word: String, stage1: Stage1Result, token: Long, private: Boolean = false) = runBlocking {
            controller.refine(token, mayRecord = !private) {
                rows.coordinator.stage2Refine(
                    romanizedWord = word,
                    stage1 = stage1,
                    maxCandidates = ROW,
                    isPrivateSession = private,
                    cancelGen = token,
                )
            }
        }

        /** One typed word: a new request, the immediate row, then the model's turn. */
        fun type(word: String, private: Boolean = false): Typed {
            val token = controller.newRequest()
            val first = stage1(word, private)
            return Typed(first, refine(word, first, token, private))
        }

        fun close() = controller.shutdown()
    }

    @Test
    fun `a typed word is ranked on the model's thread and the row is remembered`() {
        val f = Fixture()
        try {
            val typed = f.type("namaste")
            assertTrue(typed.stage1.shouldRunNeural)
            assertFalse(typed.stage1.servedFromCache)
            val refined = assertNotNull(typed.answer.value)
            assertTrue(refined.neuralExecuted)
            assertFalse(refined.cancelled)
            assertTrue(refined.candidates.isNotEmpty())
            // The model's own spellings come back with the answer, for the diagnostics.
            assertEquals(FakeSeq2SeqRuntime.bestSpelling("namaste"), typed.answer.beam.first().text)

            val status = f.controller.status()
            assertEquals(1, status.loads)
            assertEquals(1L, status.inferences, "one word is one request, however often the model is called for it")
            assertEquals(1, status.inferenceTimes.samples)
            assertEquals(NeuralPrimaryRows.RANKER, status.ranker)
            assertEquals(1, f.rows.size())
            assertEquals(1, status.cachedWords)

            // The same word again is answered at once from the ranker's memory: no model call.
            val encodes = f.runtimes.single().encodeCalls
            val again = f.stage1("namaste")
            assertTrue(again.servedFromCache)
            assertFalse(again.shouldRunNeural)
            assertEquals(GateSkipReason.CACHE_HIT, again.skipReason)
            assertEquals(refined.candidates.map { it.text }, again.candidates.map { it.text })
            assertEquals(encodes, f.runtimes.single().encodeCalls)
        } finally {
            f.close()
        }
    }

    @Test
    fun `the end of the input session reaches the ranker and its rows are gone`() {
        val f = Fixture()
        try {
            f.type("namaste")
            f.type("pani")
            assertEquals(2, f.rows.coordinator.cacheSize())
            val before = f.controller.rankingEngine.currentGeneration()

            // What NlpManager.onInputSessionEnded() calls, through NeuralTransliteration.endSession().
            f.controller.endSession()

            assertEquals(0, f.rows.coordinator.cacheSize(), "NeuralPrimaryCoordinator.endSession() was not reached")
            assertNotEquals(before, f.controller.rankingEngine.currentGeneration(), "work in flight was not stopped")
            assertEquals(0, f.controller.status().cachedWords)
            assertEquals(1L, f.controller.status().sessionsEnded)
            // The model stays loaded, and the word is asked anew in the next session.
            assertEquals(NeuralState.READY, f.controller.state)
            assertFalse(f.runtimes.single().closed)
            val again = f.stage1("namaste")
            assertFalse(again.servedFromCache)
            assertTrue(again.shouldRunNeural)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a word that is being ranked when the session ends is stopped and leaves no row`() {
        val f = Fixture()
        try {
            f.type("ghar")
            val runtime = f.runtimes.single()
            runtime.holdDecode = true
            val token = f.controller.newRequest()
            val first = f.stage1("namaste")
            var answer: NeuralRefinement<Stage2Result>? = null
            val worker = thread { answer = f.refine("namaste", first, token) }
            assertTrue(runtime.decodeEntered.await(10, TimeUnit.SECONDS), "the decoder was never called")
            f.controller.endSession()
            runtime.letDecodeGo.countDown()
            worker.join(10_000)
            val stopped = assertNotNull(answer)
            assertTrue(stopped.cancelled)
            assertNull(stopped.value, "a row for a word of the ended session must not reach the keyboard")
            // Neither the stopped word nor the one remembered before is left.
            assertEquals(0, f.rows.size())
            assertFalse(f.stage1("namaste").servedFromCache)
            assertFalse(f.stage1("ghar").servedFromCache)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a private session asks the model and neither stores a row nor reads a stored one`() {
        val f = Fixture()
        try {
            val secret = f.type("gopya", private = true)
            assertTrue(assertNotNull(secret.answer.value).neuralExecuted, "the model is asked in a private session")
            assertEquals(0, f.rows.size())
            // Not even a duration of the private word is kept.
            assertEquals(0, f.controller.status().inferenceTimes.samples)
            assertEquals(0, f.controller.status().waitTimes.samples)

            f.type("namaste")
            assertEquals(1, f.rows.size())
            val encodes = f.runtimes.single().encodeCalls
            val private = f.type("namaste", private = true)
            assertFalse(private.stage1.servedFromCache, "the stored row must not be read")
            assertTrue(private.stage1.shouldRunNeural)
            assertTrue(f.runtimes.single().encodeCalls > encodes, "the model must be asked again")
            assertEquals(1, f.rows.size())
        } finally {
            f.close()
        }
    }

    @Test
    fun `a word the first stage keeps for itself is not given to the model`() {
        val f = Fixture()
        try {
            // Whether the model is asked is the ranker's decision alone (shouldRunNeural). One letter
            // is a case it always keeps; which other words it keeps is its own business.
            val typed = f.type(KEPT_WORD)
            assertFalse(typed.stage1.shouldRunNeural)
            assertEquals(GateSkipReason.TOO_SHORT, typed.stage1.skipReason)
            val refined = assertNotNull(typed.answer.value)
            assertFalse(refined.neuralExecuted)
            assertSame(typed.stage1.candidates, refined.candidates)
            assertEquals(0, f.loadCalls.get(), "the model must not even be loaded for it")
            assertEquals(0, f.rows.size())
        } finally {
            f.close()
        }
    }

    @Test
    fun `an English word is given to the model and its first cell does not move`() {
        val f = Fixture()
        try {
            val typed = f.type(ENGLISH_WORD)
            assertEquals(ENGLISH_WORD, typed.stage1.candidates.first().text)
            assertTrue(typed.stage1.candidates.first().isVerbatim)
            // The ranker's default asks the model for the places behind the typed word.
            assertTrue(typed.stage1.shouldRunNeural)
            val refined = assertNotNull(typed.answer.value)
            assertTrue(refined.neuralExecuted)
            assertEquals(ENGLISH_WORD, refined.candidates.first().text, "the typed word must stay first")
            assertEquals(NeuralPrimaryRows.RowVerdict.REPLACE, f.rows.verdict(typed.stage1, refined))
            // The remembered row keeps it first as well.
            assertEquals(ENGLISH_WORD, f.stage1(ENGLISH_WORD).candidates.first().text)
        } finally {
            f.close()
        }
    }

    @Test
    fun `a ranked row that would move a typed English word out of the first cell is refused`() {
        val f = Fixture()
        try {
            val typed = f.type(ENGLISH_WORD)
            val refined = assertNotNull(typed.answer.value)
            // What a ranker that broke its own rule would return: the same row, another word first.
            val moved = Stage2Result(
                candidates = refined.candidates.drop(1) + refined.candidates.first(),
                neuralExecuted = true,
                cancelled = false,
                servedFromCache = false,
            )
            assertNotEquals(ENGLISH_WORD, moved.candidates.first().text)
            assertEquals(NeuralPrimaryRows.RowVerdict.REFUSED_FIRST_CELL, f.rows.verdict(typed.stage1, moved))

            // A Nepali word has no typed word in the first cell: its first candidate may change.
            val nepali = f.type("namaste")
            val ranked = assertNotNull(nepali.answer.value)
            assertFalse(nepali.stage1.candidates.first().isVerbatim)
            val reordered = Stage2Result(ranked.candidates.reversed(), true, false, false)
            assertEquals(NeuralPrimaryRows.RowVerdict.REPLACE, f.rows.verdict(nepali.stage1, reordered))

            // With the experiment on, the Devanagari spelling of a name is allowed to lead.
            val soft = NeuralPrimaryRows(LEXICON, ENGLISH, softProperNouns = true, f.controller)
            assertEquals(NeuralPrimaryRows.RowVerdict.REPLACE, soft.verdict(typed.stage1, moved))
        } finally {
            f.close()
        }
    }

    @Test
    fun `an answer that brings nothing new keeps the shown row`() {
        val f = Fixture()
        try {
            val token = f.controller.newRequest()
            val first = f.stage1("namaste")
            val keep = NeuralPrimaryRows.RowVerdict.KEEP
            assertEquals(keep, f.rows.verdict(first, null))
            assertEquals(keep, f.rows.verdict(first, Stage2Result(first.candidates, true, false, false)))
            assertEquals(keep, f.rows.verdict(first, Stage2Result(first.candidates.reversed(), false, true, false)))
            assertEquals(keep, f.rows.verdict(first, Stage2Result(first.candidates.reversed(), false, false, false)))
            assertEquals(keep, f.rows.verdict(first, Stage2Result(emptyList(), true, false, false)))
            assertEquals(0, f.loadCalls.get())
            assertEquals(token, f.controller.rankingEngine.currentGeneration())
        } finally {
            f.close()
        }
    }

    @Test
    fun `a password field is never given to the model`() {
        val f = Fixture()
        try {
            val first = f.rows.coordinator.stage1Immediate("namaste", maxCandidates = ROW, isSensitiveField = true)
            assertFalse(first.shouldRunNeural)
            assertEquals(GateSkipReason.PRIVACY_OR_SENSITIVE, first.skipReason)
            val answer = f.refine("namaste", first, f.controller.newRequest())
            assertFalse(assertNotNull(answer.value).neuralExecuted)
            assertEquals(0, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `a model that fails leaves the rule row, and the next word loads a fresh model`() {
        val f = Fixture()
        try {
            f.type("ghar")
            val broken = f.runtimes.single()
            broken.failDecode = true
            val failed = f.type("namaste")
            assertNull(failed.answer.value, "no row may come from a failed model")
            assertNotNull(failed.answer.unavailable)
            assertFalse(failed.answer.cancelled)
            assertTrue(broken.closed)
            assertEquals(0, f.rows.size(), "a failure forgets the remembered rows with the model")
            assertTrue(f.controller.isUsable)

            val next = f.type("namaste")
            assertTrue(assertNotNull(next.answer.value).neuralExecuted)
            assertEquals(2, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `a model that keeps failing is given up and typing goes on with the rule row`() {
        val f = Fixture(outcome = { _, runtime ->
            runtime.failDecode = true
            NeuralLoad.Loaded(runtime.asLoaded())
        })
        try {
            repeat(3) { assertNull(f.type("namaste").answer.value) }
            assertFalse(f.controller.isUsable)
            assertEquals(NeuralState.UNAVAILABLE, f.controller.state)
            assertEquals(2, f.loadCalls.get())
            // Stage 1 still answers: the rule row is what the keyboard shows from now on.
            assertTrue(f.stage1("namaste").candidates.isNotEmpty())
        } finally {
            f.close()
        }
    }

    @Test
    fun `a build without the model files answers with the rule row and looks only once`() {
        val f = Fixture(outcome = { _, _ ->
            NeuralLoad.Failed(NeuralUnavailable.NOT_BUNDLED, "no model file in this build", permanent = true)
        })
        try {
            val typed = f.type("namaste")
            assertTrue(typed.stage1.candidates.isNotEmpty())
            assertNull(typed.answer.value)
            assertEquals(NeuralUnavailable.NOT_BUNDLED, typed.answer.unavailable?.reason)
            assertNull(f.type("ghar").answer.value)
            assertEquals(1, f.loadCalls.get())
            assertFalse(f.controller.isUsable)
            assertEquals(0, f.rows.size())
        } finally {
            f.close()
        }
    }

    @Test
    fun `low memory forgets the rows, and releasing the model forgets them too`() {
        val f = Fixture()
        try {
            f.type("namaste")
            assertEquals(1, f.rows.size())
            f.controller.trimMemory(NeuralTransliterationController.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(0, f.rows.size())
            assertFalse(f.runtimes.single().closed)

            f.type("namaste")
            assertEquals(1, f.rows.size())
            f.controller.release("test")
            f.controller.awaitIdle()
            assertEquals(0, f.rows.size())
            assertTrue(f.runtimes.single().closed)
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
        } finally {
            f.close()
        }
    }

    @Test
    fun `the ranker's own release closes the model through the controller`() {
        val f = Fixture()
        try {
            f.type("namaste")
            f.rows.coordinator.releaseMemory()
            f.controller.awaitIdle()
            assertTrue(f.runtimes.single().closed)
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertEquals(0, f.rows.size())
            // And it comes back with the next word.
            assertTrue(assertNotNull(f.type("pani").answer.value).neuralExecuted)
            assertEquals(2, f.loadCalls.get())
        } finally {
            f.close()
        }
    }

    @Test
    fun `the experiment with proper names is off by default and has its own name when on`() {
        val f = Fixture()
        try {
            assertFalse(f.rows.softProperNouns)
            assertSame(NeuralRankingConfig.DEFAULT, f.rows.rankingConfig)
            assertFalse(f.rows.rankingConfig.softProperNouns)
            assertEquals("neural-primary", f.rows.rankerName)
            assertTrue(f.rows.isFor(LEXICON, ENGLISH, softProperNouns = false, f.controller))
            assertFalse(f.rows.isFor(LEXICON, ENGLISH, softProperNouns = true, f.controller))

            // Switching it on builds a new ranker; the controller then forgets with the new one.
            val soft = NeuralPrimaryRows(LEXICON, ENGLISH, softProperNouns = true, f.controller)
            assertEquals(NeuralRankingConfig.DEFAULT.copy(softProperNouns = true), soft.rankingConfig)
            assertEquals("neural-primary+soft-proper-nouns", soft.rankerName)
            assertSame(soft, f.controller.rowMemory)
            assertEquals(soft.rankerName, f.controller.status().ranker)
        } finally {
            f.close()
        }
    }

    private companion object {
        const val ROW = 8
        const val KEPT_WORD = "k"
        const val ENGLISH_WORD = "meeting"
        val LEXICON: NepaliCoreLexicon = NepaliCoreLexicon.default()
        val ENGLISH: EnglishWordEngine = EnglishWordEngine.builtIn()
    }
}

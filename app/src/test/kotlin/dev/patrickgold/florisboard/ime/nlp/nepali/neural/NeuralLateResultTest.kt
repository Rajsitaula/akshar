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
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A late answer of the neural model must never replace a row that is no longer the user's
 * business: not after newer input, not after the word was committed, and not after a candidate
 * was picked. The typing side is driven here exactly as the keyboard drives it (the same guard,
 * the same controller, the same order of calls), with a model that has no weights and a decoder
 * the test can hold.
 */
class NeuralLateResultTest {
    /** What `NlpManager` does around one row, reduced to the calls that matter here. */
    private class Keyboard {
        val runtime = FakeSeq2SeqRuntime()
        val controller = NeuralTransliterationController(
            load = { NeuralLoad.Loaded(runtime.asLoaded()) },
            config = NeuralControllerConfig(idleReleaseMillis = 0L),
        )
        val guard = NeuralRowGuard()

        /** The row on screen. A rule row is `rules:<word>`, a merged row `neural:<word>`. */
        @Volatile
        var row: String = ""

        class Pending(val word: String, val ticket: Long, val token: Long)

        /** `NlpManager.suggest`: a key was pressed and the rule row is shown at once. */
        fun type(word: String): Pending {
            val ticket = guard.begin()
            val token = controller.newRequest()
            row = "rules:$word"
            return Pending(word, ticket, token)
        }

        /** The model's part of the request, on the caller's thread. */
        fun askModel(pending: Pending): NeuralBeam = runBlocking {
            controller.beam(pending.word, pending.token, mayRemember = true)
        }

        /** The last step of `NlpManager.suggest`: replace the row if that is still allowed. */
        fun apply(pending: Pending, answer: NeuralBeam): Boolean {
            if (answer !is NeuralBeam.Ready || answer.hypotheses.isEmpty()) return false
            return guard.replaceIfCurrent(pending.ticket) { row = "neural:${pending.word}" }
        }

        /** `KeyboardManager.commitCandidate`: a tap on a candidate, or Space, Enter, punctuation. */
        fun commitCandidate(text: String) {
            guard.rowUsed()
            controller.cancel()
            committed += text
            row = ""
        }

        /** `NlpManager.clearSuggestions`: the cursor moved, the field changed, the word is gone. */
        fun clear() {
            guard.wordEnded()
            controller.cancel()
            row = ""
        }

        /**
         * `NlpManager.onInputSessionEnded`: the field lost focus, the keyboard was hidden or the
         * private mode was switched.
         */
        fun endSession() {
            guard.wordEnded()
            controller.endSession()
            row = ""
        }

        /** `NlpManager.suggestDirectly`: a glide row was put on screen. */
        fun showGlideRow() {
            guard.rowUsed()
            controller.cancel()
            row = "glide"
        }

        var committed: String = ""
    }

    private val keyboard = Keyboard()

    @AfterTest
    fun stop() {
        keyboard.runtime.letDecodeGo.countDown()
        keyboard.controller.shutdown()
    }

    /** Starts the model for [pending] on another thread and returns once the decoder is running. */
    private fun startHeld(pending: Keyboard.Pending): () -> NeuralBeam {
        keyboard.runtime.holdDecode = true
        var answer: NeuralBeam? = null
        val worker = thread { answer = keyboard.askModel(pending) }
        assertTrue(keyboard.runtime.decodeEntered.await(10, TimeUnit.SECONDS), "the decoder was never called")
        return {
            keyboard.runtime.letDecodeGo.countDown()
            worker.join(10_000)
            checkNotNull(answer) { "the model never answered" }
        }
    }

    @Test
    fun `control - with nothing in between the answer replaces the rule row`() {
        val pending = keyboard.type("namaste")
        assertEquals("rules:namaste", keyboard.row)
        assertTrue(keyboard.apply(pending, keyboard.askModel(pending)))
        assertEquals("neural:namaste", keyboard.row)
        assertEquals(1L, keyboard.guard.replacedCount())
    }

    @Test
    fun `newer input - an answer for the shorter word is dropped while the model was running`() {
        val old = keyboard.type("namast")
        val finish = startHeld(old)
        val newer = keyboard.type("namaste")
        val late = finish()
        assertIs<NeuralBeam.Cancelled>(late)
        assertFalse(keyboard.apply(old, late))
        assertEquals("rules:namaste", keyboard.row)
        // The newest word still gets its own answer.
        assertTrue(keyboard.apply(newer, keyboard.askModel(newer)))
        assertEquals("neural:namaste", keyboard.row)
    }

    @Test
    fun `newer input - a finished answer for the shorter word is dropped as well`() {
        val old = keyboard.type("namast")
        val finished = assertIs<NeuralBeam.Ready>(keyboard.askModel(old))
        keyboard.type("namaste")
        assertFalse(keyboard.apply(old, finished))
        assertEquals("rules:namaste", keyboard.row)
        assertEquals(1L, keyboard.guard.droppedCount())
    }

    @Test
    fun `committed text - Space commits while the model runs and the answer changes nothing`() {
        val pending = keyboard.type("namaste")
        val finish = startHeld(pending)
        keyboard.commitCandidate("rules:namaste")
        val late = finish()
        assertFalse(keyboard.apply(pending, late))
        assertEquals("", keyboard.row)
        assertEquals("rules:namaste", keyboard.committed)
    }

    @Test
    fun `committed text - an answer that was already finished cannot come back after the commit`() {
        val pending = keyboard.type("namaste")
        val finished = assertIs<NeuralBeam.Ready>(keyboard.askModel(pending))
        keyboard.commitCandidate("rules:namaste")
        assertFalse(keyboard.apply(pending, finished))
        assertEquals("", keyboard.row)
        assertEquals("rules:namaste", keyboard.committed)
    }

    @Test
    fun `committed text - cursor move, field change and clearing drop the answer`() {
        val pending = keyboard.type("namaste")
        val finished = assertIs<NeuralBeam.Ready>(keyboard.askModel(pending))
        keyboard.clear()
        assertFalse(keyboard.apply(pending, finished))
        assertEquals("", keyboard.row)
    }

    @Test
    fun `session end - an answer still being computed is dropped and nothing of the session is kept`() {
        val earlier = keyboard.type("ghar")
        assertTrue(keyboard.apply(earlier, keyboard.askModel(earlier)))
        assertNotNull(keyboard.controller.cached("ghar"))
        val pending = keyboard.type("namaste")
        val finish = startHeld(pending)
        keyboard.endSession()
        val answer = finish()
        assertIs<NeuralBeam.Cancelled>(answer)
        assertFalse(keyboard.apply(pending, answer))
        assertEquals("", keyboard.row)
        assertNull(keyboard.controller.cached("ghar"))
        assertNull(keyboard.controller.cached("namaste"))
        assertEquals(0, keyboard.controller.status().cachedWords)
    }

    @Test
    fun `session end - an answer that was already finished cannot come back in the next field`() {
        val pending = keyboard.type("namaste")
        val finished = assertIs<NeuralBeam.Ready>(keyboard.askModel(pending))
        keyboard.endSession()
        // The next field starts with its own word.
        val next = keyboard.type("pani")
        assertFalse(keyboard.apply(pending, finished))
        assertEquals("rules:pani", keyboard.row)
        assertNull(keyboard.controller.cached("namaste"))
        assertTrue(keyboard.apply(next, keyboard.askModel(next)))
        assertEquals("neural:pani", keyboard.row)
    }

    @Test
    fun `manually selected candidate - a row the user picked from is never replaced`() {
        val pending = keyboard.type("namaste")
        val finish = startHeld(pending)
        // The user taps the second candidate of the rule row while the model is still running.
        keyboard.commitCandidate("rules:namaste#2")
        assertFalse(keyboard.guard.isCurrent(pending.ticket))
        assertFalse(keyboard.apply(pending, finish()))
        assertEquals("rules:namaste#2", keyboard.committed)
        assertEquals("", keyboard.row)
    }

    @Test
    fun `a glide row is not replaced by an answer for the word typed before it`() {
        val pending = keyboard.type("namaste")
        val finished = assertIs<NeuralBeam.Ready>(keyboard.askModel(pending))
        keyboard.showGlideRow()
        assertFalse(keyboard.apply(pending, finished))
        assertEquals("glide", keyboard.row)
    }

    @Test
    fun `after a commit the next word starts clean and gets its own answer`() {
        val first = keyboard.type("namaste")
        val finished = assertIs<NeuralBeam.Ready>(keyboard.askModel(first))
        keyboard.commitCandidate("rules:namaste")
        val second = keyboard.type("ghar")
        assertFalse(keyboard.apply(first, finished), "the old answer must not land on the new word")
        assertEquals("rules:ghar", keyboard.row)
        assertTrue(keyboard.apply(second, keyboard.askModel(second)))
        assertEquals("neural:ghar", keyboard.row)
    }

    @Test
    fun `no ticket is valid before the first key and after the word ended`() {
        val guard = NeuralRowGuard()
        assertFalse(guard.isCurrent(0L))
        assertFalse(guard.replaceIfCurrent(0L) { error("must not run") })
        val ticket = guard.begin()
        assertTrue(guard.isCurrent(ticket))
        guard.wordEnded()
        assertFalse(guard.isCurrent(ticket))
        assertFalse(guard.replaceIfCurrent(ticket) { error("must not run") })
        assertFalse(guard.replaceIfCurrent(ticket + 1) { error("must not run") })
    }
}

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
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The failure nobody can catch: the native runtime takes the keyboard process down. A new
 * [NeuralStartGuard] on the same file stands for the next process here.
 *
 * The second half is about the other failures that are not a failed load: a ranker that throws
 * outside the model's thread, and a diagnostics listener that throws.
 */
class NeuralLoadGuardTest {
    private val folder: File = Files.createTempDirectory("akshar-start-guard").toFile()
    private val file = File(File(folder, "neural"), NeuralStartGuard.FILE_NAME)

    private fun nextProcess(version: Long = VERSION): NeuralStartGuard = NeuralStartGuard(file, version)

    /** A process that begins to load the model and is never heard of again. */
    private fun processThatDies(version: Long = VERSION) {
        assertTrue(nextProcess(version).enter())
    }

    @Test
    fun `a first start is allowed and a finished one leaves nothing to count`() {
        val guard = nextProcess()
        assertEquals(0, guard.unfinishedStarts())
        assertTrue(guard.enter())
        guard.finished()
        assertEquals(0, nextProcess().unfinishedStarts())
        assertTrue(nextProcess().enter())
    }

    @Test
    fun `two starts in a row that ended with the process stop the model, and the third process types on`() {
        processThatDies()
        val second = nextProcess()
        assertEquals(1, second.unfinishedStarts())
        assertTrue(second.enter(), "one unfinished start is not enough to stop the model")
        // The second process dies too.
        val third = nextProcess()
        assertEquals(NeuralStartGuard.DEFAULT_LIMIT, third.unfinishedStarts())
        assertFalse(third.enter())
        assertFalse(third.enter(), "asking again in the same process changes nothing")
        // And it stays stopped in every later process: nothing loads, so nothing can count further.
        val fourth = nextProcess()
        assertFalse(fourth.enter())
        assertEquals(NeuralStartGuard.DEFAULT_LIMIT, fourth.unfinishedStarts())
    }

    @Test
    fun `one finished start forgets an earlier unfinished one`() {
        processThatDies()
        val second = nextProcess()
        assertTrue(second.enter())
        second.finished()
        processThatDies()
        val fourth = nextProcess()
        assertEquals(1, fourth.unfinishedStarts())
        assertTrue(fourth.enter())
    }

    @Test
    fun `a start that ended with a caught failure or a release is not counted, and forgives nothing`() {
        processThatDies()
        val second = nextProcess()
        assertTrue(second.enter())
        second.abandoned()
        assertEquals(1, second.unfinishedStarts())
        val third = nextProcess()
        assertEquals(1, third.unfinishedStarts(), "the abandoned start added nothing")
        assertTrue(third.enter())
        third.abandoned()
        assertTrue(nextProcess().enter())
    }

    @Test
    fun `finished and abandoned without a start change nothing`() {
        val guard = nextProcess()
        guard.finished()
        guard.abandoned()
        assertFalse(file.exists())
        assertTrue(guard.enter())
    }

    @Test
    fun `switching the setting off and on gives a stopped model another try`() {
        processThatDies()
        processThatDies()
        val stopped = nextProcess()
        assertFalse(stopped.enter())
        stopped.reset()
        assertEquals(0, stopped.unfinishedStarts())
        assertTrue(stopped.enter())
        stopped.finished()
        assertTrue(nextProcess().enter())
    }

    @Test
    fun `an update of the app starts from zero`() {
        processThatDies()
        processThatDies()
        assertFalse(nextProcess().enter())
        val updated = nextProcess(version = VERSION + 1)
        assertEquals(0, updated.unfinishedStarts())
        assertTrue(updated.enter())
    }

    @Test
    fun `the file holds four numbers and nothing else`() {
        val guard = nextProcess()
        guard.enter()
        assertEquals("1 $VERSION 0 1\n", file.readText())
        guard.finished()
        assertEquals("1 $VERSION 0 0\n", file.readText())
    }

    @Test
    fun `a file that cannot be understood is ignored`() {
        val unreadable = listOf(
            "", "garbage", "1 x 0 1", "2 $VERSION 5 1", "1 $VERSION 1", "1 $VERSION 99999999999999999999 1",
        )
        for (content in unreadable) {
            file.parentFile.mkdirs()
            file.writeText(content)
            val guard = nextProcess()
            assertEquals(0, guard.unfinishedStarts(), content)
            assertTrue(guard.enter(), content)
        }
        // Numbers outside the range are brought into it and never unlock or overflow anything.
        file.writeText("1 $VERSION -7 0")
        assertEquals(0, nextProcess().unfinishedStarts())
        file.writeText("1 $VERSION 500 0")
        assertFalse(nextProcess().enter())
    }

    @Test
    fun `without storage the guard allows the load and never throws`() {
        // A folder where the file should be: nothing can be read from it or written to it.
        file.mkdirs()
        val guard = nextProcess()
        assertTrue(guard.enter())
        guard.finished()
        guard.abandoned()
        guard.reset()
        assertEquals(0, guard.unfinishedStarts())
        assertTrue(nextProcess().enter())
    }

    // The controller and the guard together.

    private class Recorder(private val allow: Boolean = true, private val broken: Boolean = false) : NeuralLoadGuard {
        val calls = ArrayList<String>()

        private fun note(call: String) {
            synchronized(calls) { calls.add(call) }
            if (broken) throw IllegalStateException("guard failure made for the test")
        }

        override fun enter(): Boolean {
            note("enter")
            return allow
        }

        override fun finished() = note("finished")

        override fun abandoned() = note("abandoned")

        override fun reset() = note("reset")

        override fun unfinishedStarts(): Int = 0
    }

    private class Fixture(
        guard: NeuralLoadGuard?,
        config: NeuralControllerConfig = NeuralControllerConfig(idleReleaseMillis = 0L),
        listener: NeuralLifecycleListener? = null,
        private val outcome: (FakeSeq2SeqRuntime) -> NeuralLoad = { NeuralLoad.Loaded(it.asLoaded()) },
    ) {
        val loadCalls = AtomicInteger()
        val runtimes = ArrayList<FakeSeq2SeqRuntime>()
        val controller = NeuralTransliterationController(
            load = {
                loadCalls.incrementAndGet()
                val runtime = FakeSeq2SeqRuntime()
                synchronized(runtimes) { runtimes.add(runtime) }
                outcome(runtime)
            },
            config = config,
            listener = listener,
            guard = guard,
        )

        fun ask(word: String): NeuralBeam = runBlocking { controller.beam(word, controller.newRequest(), true) }
    }

    @Test
    fun `a start is open from the load until the model has run its first word`() {
        val guard = Recorder()
        val f = Fixture(guard)
        try {
            assertIs<NeuralBeam.Ready>(f.ask("namaste"))
            assertEquals(listOf("enter", "finished"), guard.calls)
            assertIs<NeuralBeam.Ready>(f.ask("ghar"))
            assertEquals(listOf("enter", "finished"), guard.calls, "the second word of a loaded model is no start")
            // A released model starts again with its next word.
            f.controller.release("test")
            assertIs<NeuralBeam.Ready>(f.ask("pani"))
            assertEquals(listOf("enter", "finished", "enter", "finished"), guard.calls)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `the warm-up word closes the start as well`() {
        val guard = Recorder()
        val f = Fixture(guard)
        try {
            f.controller.warmUp()
            f.controller.awaitIdle()
            assertEquals(listOf("enter", "finished"), guard.calls)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a model the guard has stopped is never loaded and typing goes on without it`() {
        val guard = Recorder(allow = false)
        val events = ArrayList<String>()
        val listener = NeuralLifecycleListener { event, detail, _ ->
            synchronized(events) { events.add("$event $detail") }
        }
        val f = Fixture(guard, listener = listener)
        try {
            val answer = assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertEquals(NeuralUnavailable.UNSTABLE, answer.reason)
            assertEquals(0, f.loadCalls.get(), "the loader must not run: loading is what ended the process")
            assertFalse(f.controller.isUsable)
            assertEquals(NeuralState.UNAVAILABLE, f.controller.state)
            assertIs<NeuralBeam.Unavailable>(f.ask("ghar"))
            assertEquals(listOf("enter"), guard.calls, "asked once; a stopped model opens no start")
            val text = NeuralDeviceReport.formatStatus(f.controller.status(), f.controller.config, "Test Runtime")
            val line = "state: unavailable: unstable (the last starts of the model ended with the keyboard process"
            assertTrue(line in text, text)
            assertTrue("switched off and on" in text, text)
            assertTrue(events.any { it.startsWith("load-refused UNSTABLE") }, events.toString())
            // The warm-up at the keyboard's start must not load it either.
            f.controller.warmUp()
            f.controller.awaitIdle()
            assertEquals(0, f.loadCalls.get())
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `switching the setting off and on lets a stopped model try again in the same process`() {
        var allow = false
        val guard = object : NeuralLoadGuard {
            override fun enter(): Boolean = allow
            override fun finished() = Unit
            override fun abandoned() = Unit
            override fun reset() {
                allow = true
            }
            override fun unfinishedStarts(): Int = 0
        }
        val f = Fixture(guard)
        try {
            assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertFalse(f.controller.isUsable)
            // NeuralTransliteration.switchedOff(): release, then another try.
            f.controller.release("switched-off")
            f.controller.retryUnstable()
            f.controller.awaitIdle()
            assertTrue(f.controller.isUsable)
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertIs<NeuralBeam.Ready>(f.ask("namaste"))
            assertEquals(1, f.loadCalls.get())
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `another try is only for a model the guard stopped`() {
        val f = Fixture(Recorder(), outcome = {
            NeuralLoad.Failed(NeuralUnavailable.CHECKSUM_MISMATCH, "made for the test", permanent = true)
        })
        try {
            assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            f.controller.retryUnstable()
            f.controller.awaitIdle()
            assertFalse(f.controller.isUsable, "altered files stay refused for the process")
            assertEquals(NeuralUnavailable.CHECKSUM_MISMATCH, f.controller.status().unavailable)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a load that fails and is caught closes the start without counting it`() {
        val guard = Recorder()
        val failed = NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, "test", permanent = false)
        val f = Fixture(guard, outcome = { failed })
        try {
            assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertEquals(listOf("enter", "abandoned"), guard.calls)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a model released before its first word closes the start without counting it`() {
        val guard = Recorder()
        val f = Fixture(guard)
        try {
            // Loaded, and no word is run with it.
            val token = f.controller.newRequest()
            runBlocking {
                f.controller.refine(token, mayRecord = true) {
                    f.controller.rankingEngine.ensureLoaded()
                }
            }
            assertEquals(listOf("enter"), guard.calls)
            f.controller.release("test")
            f.controller.awaitIdle()
            assertEquals(listOf("enter", "abandoned"), guard.calls)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a first word that fails and is caught closes the start without counting it`() {
        val guard = Recorder()
        val f = Fixture(guard, outcome = {
            it.failDecode = true
            NeuralLoad.Loaded(it.asLoaded())
        })
        try {
            assertIs<NeuralBeam.Unavailable>(f.ask("namaste"))
            assertEquals(listOf("enter", "abandoned"), guard.calls)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a guard that fails itself protects nothing and forbids nothing`() {
        val guard = Recorder(broken = true)
        val f = Fixture(guard)
        try {
            assertIs<NeuralBeam.Ready>(f.ask("namaste"))
            f.controller.retryUnstable()
            f.controller.release("test")
            assertIs<NeuralBeam.Ready>(f.ask("ghar"))
            assertTrue(f.controller.isUsable)
        } finally {
            f.controller.shutdown()
        }
    }

    // Failures around the model that are not a failed load.

    @Test
    fun `a failing step of the ranker is answered with nothing and reported, and cancellation passes through`() {
        val f = Fixture(guard = null)
        try {
            assertEquals(7, f.controller.guarded("test") { 7 })
            assertNull(f.controller.guarded<Int>("test") { null })
            assertNull(f.controller.guarded<Int>("stage-1") { throw IllegalStateException("made for the test") })
            assertNull(f.controller.guarded<Int>("stage-1") { throw StackOverflowError("made for the test") })
            assertTrue(f.controller.isUsable, "two failures are below the limit of three")
            assertFailsWith<CancellationException> {
                f.controller.guarded<Int>("stage-2") { throw CancellationException("made for the test") }
            }
            f.controller.awaitIdle()
            assertTrue(f.controller.isUsable, "a cancelled coroutine is not a failure of the ranker")
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a ranker that keeps failing is given up, the model is closed, and the status says why`() {
        val events = ArrayList<String>()
        val listener = NeuralLifecycleListener { event, detail, _ ->
            synchronized(events) { events.add("$event $detail") }
        }
        val f = Fixture(guard = null, listener = listener)
        try {
            assertIs<NeuralBeam.Ready>(f.ask("namaste"))
            repeat(f.controller.config.maxInferenceFailures) {
                val answer = f.controller.guarded<Int>("stage-1") {
                    throw IllegalArgumentException("made for the test")
                }
                assertNull(answer)
            }
            f.controller.awaitIdle()
            assertFalse(f.controller.isUsable)
            assertEquals(NeuralState.UNAVAILABLE, f.controller.state)
            assertTrue(f.runtimes.single().closed)
            val status = f.controller.status()
            assertEquals(NeuralUnavailable.RANKER_FAILED, status.unavailable)
            assertEquals("ranker failed (stage-1): IllegalArgumentException", status.detail)
            assertFalse("made for the test" in events.toString(), "an event names a class, never a message")
            assertEquals(3, events.count { it.startsWith("ranker-failed") })
            assertIs<NeuralBeam.Unavailable>(f.ask("ghar"))
            assertEquals(1, f.loadCalls.get())
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a listener that throws disturbs neither the model nor the typing`() {
        val listener = NeuralLifecycleListener { _, _, _ -> throw IllegalStateException("made for the test") }
        val f = Fixture(guard = null, listener = listener)
        try {
            assertIs<NeuralBeam.Ready>(f.ask("namaste"))
            f.controller.release("test")
            f.controller.awaitIdle()
            assertEquals(NeuralState.NOT_LOADED, f.controller.state)
            assertIs<NeuralBeam.Ready>(f.ask("ghar"))
            f.controller.rankerFailed("test", IllegalStateException("made for the test"))
            assertTrue(f.controller.isUsable)
            assertEquals(2, f.controller.status().loads)
        } finally {
            f.controller.shutdown()
        }
    }

    private companion object {
        const val VERSION = 10L
    }
}

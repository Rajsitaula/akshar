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


package dev.patrickgold.florisboard.ime.voice.shrota

import dev.patrickgold.florisboard.ime.voice.VoiceState
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShrotaDictationCoreTest {
    private companion object {
        const val RATE = ShrotaFeatures.SAMPLE_RATE
        const val VOCAB = 4
        const val WORD = 3
        const val MAIN = "fake-main"
        val CMVN = "{\"mean\": [${List(80) { "0" }.joinToString()}], \"std\": [${List(80) { "1" }.joinToString()}]}"
    }

    /** Emits one word per decode and records how much audio each decode covered. */
    private class FakeModel : ShrotaAcousticModel {
        val decodedFrames = CopyOnWriteArrayList<Int>()
        val closed = AtomicBoolean(false)

        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            check(!closed.get()) { "inference on a closed model" }
            decodedFrames.add(frames)
            val out = frames / 4
            val data = FloatArray(out * VOCAB) { -10f }
            for (t in 0 until out) data[t * VOCAB + if (t == 1) WORD else 0] = -0.1f
            return ShrotaLogProbs(data, out, VOCAB)
        }

        override fun close() {
            closed.set(true)
        }
    }

    /** Hands out [pcm] as fast as it is read, then waits for stop like a quiet microphone would. */
    private class FakeMicrophone(private val pcm: ShortArray, private val endsByItself: Boolean) : ShrotaAudioSource {
        val stopped = AtomicBoolean(false)
        val closed = AtomicBoolean(false)
        val drained = CountDownLatch(1)
        private val stopSignal = CountDownLatch(1)
        private var offset = 0

        override fun read(buffer: ShortArray): Int {
            if (stopped.get()) return 0
            if (offset >= pcm.size) {
                drained.countDown()
                if (!endsByItself) stopSignal.await()
                return 0
            }
            val n = minOf(buffer.size, pcm.size - offset)
            System.arraycopy(pcm, offset, buffer, 0, n)
            offset += n
            return n
        }

        override fun stop() {
            stopped.set(true)
            stopSignal.countDown()
        }

        override fun close() {
            closed.set(true)
        }
    }

    private class FakeTimers {
        private val pending = CopyOnWriteArrayList<Pair<Long, () -> Unit>>()

        val schedule: (Long, () -> Unit) -> (() -> Unit) = { delayMs, block ->
            val entry = delayMs to block
            pending.add(entry)
            val cancel: () -> Unit = { pending.remove(entry) }
            cancel
        }

        val delays: List<Long> get() = pending.map { it.first }

        fun fireAll() {
            val due = ArrayList(pending)
            pending.clear()
            for ((_, block) in due) block()
        }
    }

    private inner class FakeHost : ShrotaDictationHost {
        val executor = Executors.newSingleThreadExecutor { Thread(it, MAIN) }
        val models = CopyOnWriteArrayList<FakeModel>()
        val microphones = CopyOnWriteArrayList<FakeMicrophone>()
        val loads = AtomicInteger(0)

        @Volatile var loadGate: CountDownLatch? = null

        @Volatile var loadFailure: Throwable? = null

        @Volatile var microphoneFails = false

        @Volatile var audio = ShortArray(0)

        @Volatile var audioEndsByItself = false

        @Volatile var supported = true

        @Volatile var languageModel: NepaliLanguageModel? = null

        /** Counts how often the decoder asks the look-ahead index of the engine. */
        val lookAheads = AtomicInteger(0)

        override val isSupported: Boolean get() = supported

        override fun loadEngine(): ShrotaEngine {
            loads.incrementAndGet()
            loadGate?.await()
            loadFailure?.let { throw it }
            val model = FakeModel()
            models.add(model)
            val tokenizer = ShrotaTokenizer(listOf("<blank>", "<unk>", "\u2581", "\u2581शब्द"))
            val lookAhead = ShrotaPrefixBound { _ ->
                lookAheads.incrementAndGet()
                ShrotaPrefixBound.NONE
            }
            return ShrotaEngine(
                model, CMVN, tokenizer, ShrotaBoundaryRules.NONE, null, { languageModel }, lookAhead = lookAhead,
            )
        }

        override fun openMicrophone(): ShrotaAudioSource {
            if (microphoneFails) error("microphone is busy")
            return FakeMicrophone(audio, audioEndsByItself).also { microphones.add(it) }
        }

        override fun isMainThread(): Boolean = Thread.currentThread().name == MAIN

        override fun postToMain(block: () -> Unit) {
            executor.execute(block)
        }
    }

    private class Recorder : ShrotaDictationListener {
        val segments = CopyOnWriteArrayList<ShrotaSegment>()
        val ends = CopyOnWriteArrayList<ShrotaEndReason>()
        val threads = CopyOnWriteArrayList<String>()
        val segmentsAfterEnd = AtomicInteger(0)

        override fun onSegment(segment: ShrotaSegment) {
            if (ends.isNotEmpty()) segmentsAfterEnd.incrementAndGet()
            segments.add(segment)
            threads.add(Thread.currentThread().name)
        }

        override fun onEnd(reason: ShrotaEndReason) {
            ends.add(reason)
            threads.add(Thread.currentThread().name)
        }
    }

    private val host = FakeHost()
    private val timers = FakeTimers()
    private val engines = ShrotaEngineCache(45_000L, timers.schedule, closeAsync = { it.model.close() })
    private val core = ShrotaDictationCore(host, engines)
    private var phase = 0

    @AfterTest
    fun shutDown() {
        core.cancel()
        host.executor.shutdown()
    }

    private fun speech(seconds: Double): ShortArray = ShortArray((seconds * RATE).toInt()) {
        val envelope = 0.55 + 0.45 * sin(2.0 * PI * 4.0 * phase / RATE)
        (9000 * envelope * sin(2.0 * PI * 300.0 * phase++ / RATE)).toInt().toShort()
    }

    private fun silence(seconds: Double) = ShortArray((seconds * RATE).toInt())

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "timed out waiting for: $what" }
            Thread.sleep(5)
        }
    }

    /** Lets everything already queued on the fake main thread run. */
    private fun settle() {
        repeat(3) {
            val done = CountDownLatch(1)
            host.executor.execute { done.countDown() }
            check(done.await(10, TimeUnit.SECONDS))
            Thread.sleep(30)
        }
    }

    @Test
    fun `words spoken while the model is still loading are not lost`() {
        val gate = CountDownLatch(1)
        host.loadGate = gate
        // The user starts talking at once: no silence before the first word.
        host.audio = speech(1.5) + silence(1.0)
        val recorder = Recorder()
        core.startDictation(recorder)

        await("microphone opened") { host.microphones.size == 1 }
        assertTrue(host.microphones[0].drained.await(10, TimeUnit.SECONDS), "audio was not read during loading")
        await("listening state") { core.state.value == VoiceState.Listening }
        // Loading runs on its own thread, which may start after the state changes.
        await("model load started") { host.loads.get() == 1 }
        assertTrue(host.models.isEmpty(), "the model must still be loading")
        assertTrue(recorder.segments.isEmpty())

        gate.countDown()
        await("first segment") { recorder.segments.size == 1 }
        assertEquals(ShrotaSegment("शब्द", 0, false), recorder.segments[0])
        // The decode covered the speech from its very first sample.
        assertTrue(host.models[0].decodedFrames.max() >= ShrotaFeatures.frameCount((1.5 * RATE).toInt()))

        core.stopListening()
        await("end") { recorder.ends.isNotEmpty() }
        assertEquals(listOf(ShrotaEndReason.STOPPED), recorder.ends.toList())
        assertEquals(VoiceState.Idle, core.state.value)
    }

    @Test
    fun `stop pressed during loading still transcribes what was said`() {
        val gate = CountDownLatch(1)
        host.loadGate = gate
        host.audio = speech(1.2)
        val recorder = Recorder()
        core.startDictation(recorder)
        await("microphone opened") { host.microphones.size == 1 }
        assertTrue(host.microphones[0].drained.await(10, TimeUnit.SECONDS))
        core.stopListening()
        await("microphone closed") { host.microphones[0].closed.get() }
        assertTrue(recorder.ends.isEmpty())
        gate.countDown()
        await("end") { recorder.ends.isNotEmpty() }
        assertEquals(listOf("शब्द"), recorder.segments.map { it.text })
        assertEquals(listOf(ShrotaEndReason.STOPPED), recorder.ends.toList())
    }

    @Test
    fun `the level follows the captured audio and returns to zero`() {
        assertEquals(0f, core.level.value)
        val gate = CountDownLatch(1)
        host.loadGate = gate
        host.audio = speech(2.0)
        core.startDictation(Recorder())
        // The meter moves while the model is still loading: it shows what the microphone hears.
        await("level rises") { core.level.value > 0.5f }
        assertTrue(core.level.value <= 1f)
        gate.countDown()
        core.stopListening()
        await("idle") { core.state.value == VoiceState.Idle }
        settle()
        assertEquals(0f, core.level.value)
    }

    @Test
    fun `the level stays low for silence and is zero after cancel`() {
        host.audio = silence(1.0)
        core.startDictation(Recorder())
        await("microphone read") { host.microphones.size == 1 && host.microphones[0].drained.count == 0L }
        settle()
        assertEquals(0f, core.level.value)
        core.cancel()
        settle()
        assertEquals(0f, core.level.value)
        assertEquals(0f, ShrotaDictationCore.levelOf(ShortArray(800), 800))
        assertEquals(1f, ShrotaDictationCore.levelOf(ShortArray(800) { 30000 }, 800))
        // -36 dBFS sits in the middle of the scale.
        val mid = ShrotaDictationCore.levelOf(ShortArray(800) { 519 }, 800)
        assertTrue(abs(mid - 0.5f) < 0.02f, "got $mid")
    }

    @Test
    fun `segments carry their pause and the end is reported once on the main thread`() {
        host.audio = silence(0.3) + speech(1.2) + silence(2.0) + speech(1.2) + silence(1.0)
        host.audioEndsByItself = true
        val recorder = Recorder()
        core.startDictation(recorder)
        await("end") { recorder.ends.isNotEmpty() }
        settle()
        assertEquals(listOf("शब्द", "शब्द"), recorder.segments.map { it.text })
        assertEquals(0, recorder.segments[0].silenceBeforeMs)
        val pause = recorder.segments[1].silenceBeforeMs
        assertTrue(abs(pause - 2000) <= 60, "got $pause")
        assertFalse(recorder.segments[1].forcedSplit)
        assertEquals(listOf(ShrotaEndReason.STOPPED), recorder.ends.toList())
        assertTrue(recorder.threads.all { it == MAIN }, "callbacks ran on ${recorder.threads}")
        assertEquals(0, recorder.segmentsAfterEnd.get())
        assertEquals(VoiceState.Idle, core.state.value)
    }

    @Test
    fun `startListening still delivers the text of every segment`() {
        host.audio = speech(1.2) + silence(1.0) + speech(1.2) + silence(1.0)
        host.audioEndsByItself = true
        val texts = CopyOnWriteArrayList<String>()
        core.startListening { texts.add(it) }
        await("idle after two segments") { texts.size == 2 && core.state.value == VoiceState.Idle }
        assertEquals(listOf("शब्द", "शब्द"), texts.toList())
    }

    @Test
    fun `cancel ends the dictation without committing anything`() {
        host.audio = speech(1.5)
        val recorder = Recorder()
        core.startDictation(recorder)
        await("audio read") { host.microphones.size == 1 && host.microphones[0].drained.count == 0L }
        core.cancel()
        await("cancelled") { recorder.ends.isNotEmpty() }
        await("microphone closed") { host.microphones[0].closed.get() }
        settle()
        assertEquals(listOf(ShrotaEndReason.CANCELLED), recorder.ends.toList())
        assertTrue(recorder.segments.isEmpty())
        assertEquals(VoiceState.Idle, core.state.value)
    }

    @Test
    fun `a new dictation cancels the one before it and stale results never arrive`() {
        val gate = CountDownLatch(1)
        host.loadGate = gate
        host.audio = speech(1.5) + silence(1.0)
        val first = Recorder()
        core.startDictation(first)
        await("first microphone") { host.microphones.size == 1 }
        assertTrue(host.microphones[0].drained.await(10, TimeUnit.SECONDS))

        host.audio = speech(1.5) + silence(1.0)
        host.audioEndsByItself = true
        val second = Recorder()
        core.startDictation(second)
        await("first cancelled") { first.ends.isNotEmpty() }
        gate.countDown()
        await("second ended") { second.ends.isNotEmpty() }
        settle()
        assertEquals(listOf(ShrotaEndReason.CANCELLED), first.ends.toList())
        assertTrue(first.segments.isEmpty(), "the cancelled dictation still delivered text")
        assertEquals(listOf("शब्द"), second.segments.map { it.text })
        assertEquals(listOf(ShrotaEndReason.STOPPED), second.ends.toList())
        assertTrue(host.microphones.all { it.closed.get() })
        // Both dictations shared one load.
        assertEquals(1, host.loads.get())
    }

    @Test
    fun `long silence ends the dictation by itself`() {
        host.audio = silence(10.0)
        val recorder = Recorder()
        core.startDictation(recorder)
        await("end") { recorder.ends.isNotEmpty() }
        assertEquals(listOf(ShrotaEndReason.SILENCE_TIMEOUT), recorder.ends.toList())
        await("microphone closed") { host.microphones[0].closed.get() }
        assertTrue(recorder.segments.isEmpty())
        assertTrue(host.models[0].decodedFrames.isEmpty(), "silence must never reach the model")
    }

    @Test
    fun `a microphone that cannot be opened is reported as an error`() {
        host.microphoneFails = true
        val recorder = Recorder()
        core.startDictation(recorder)
        await("error") { recorder.ends.isNotEmpty() }
        assertEquals(listOf(ShrotaEndReason.ERROR), recorder.ends.toList())
        assertEquals(VoiceState.Error(ShrotaDictationCore.MESSAGE_MIC_FAILED), core.state.value)
        core.clearError()
        await("cleared") { core.state.value == VoiceState.Idle }
    }

    @Test
    fun `a model that cannot be loaded is reported and the microphone is closed`() {
        host.loadFailure = IllegalStateException("out of memory")
        host.audio = speech(1.0)
        val recorder = Recorder()
        core.startDictation(recorder)
        await("error") { recorder.ends.isNotEmpty() }
        assertEquals(listOf(ShrotaEndReason.ERROR), recorder.ends.toList())
        assertEquals(VoiceState.Error(ShrotaDictationCore.MESSAGE_MODEL_MISSING), core.state.value)
        await("microphone closed") { host.microphones.all { it.closed.get() } }
        assertFalse(engines.isLoaded)
    }

    @Test
    fun `an edition without voice typing never touches the microphone`() {
        host.supported = false
        val recorder = Recorder()
        core.startDictation(recorder)
        await("error") { recorder.ends.isNotEmpty() }
        assertEquals(listOf(ShrotaEndReason.ERROR), recorder.ends.toList())
        assertEquals(VoiceState.Error(ShrotaDictationCore.MESSAGE_UNSUPPORTED), core.state.value)
        assertTrue(host.microphones.isEmpty())
        assertEquals(0, host.loads.get())
    }

    private fun dictateOnce(core: ShrotaDictationCore = this.core): Recorder {
        host.audio = speech(1.2) + silence(1.0)
        host.audioEndsByItself = true
        val recorder = Recorder()
        core.startDictation(recorder)
        await("end") { recorder.ends.isNotEmpty() }
        await("microphone closed") { host.microphones.all { it.closed.get() } }
        return recorder
    }

    @Test
    fun `the model is loaded once for repeated dictations and nothing runs while it is cached`() {
        assertEquals(listOf("शब्द"), dictateOnce().segments.map { it.text })
        await("idle timer") { timers.delays == listOf(45_000L) }
        assertEquals(listOf("शब्द"), dictateOnce().segments.map { it.text })
        assertEquals(listOf("शब्द"), dictateOnce().segments.map { it.text })
        assertEquals(1, host.loads.get(), "the model was reloaded")
        await("idle timer") { timers.delays == listOf(45_000L) }

        // Idle: the model stays in memory, with no microphone and no inference.
        val model = host.models.single()
        val decodes = model.decodedFrames.size
        Thread.sleep(150)
        assertTrue(engines.isLoaded)
        assertFalse(model.closed.get())
        assertEquals(decodes, model.decodedFrames.size)
        assertEquals(3, host.microphones.size)
        assertTrue(host.microphones.all { it.stopped.get() && it.closed.get() })
        assertEquals(VoiceState.Idle, core.state.value)
        assertEquals(0f, core.level.value)

        // The idle period passes: the model is released, and the next dictation loads it again.
        timers.fireAll()
        assertTrue(model.closed.get())
        assertFalse(engines.isLoaded)
        assertEquals(listOf("शब्द"), dictateOnce().segments.map { it.text })
        assertEquals(2, host.loads.get())
    }

    /** Knows no word and counts how often it is asked. */
    private class CountingLanguageModel(
        override val vocabularySize: Int = ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS,
    ) : NepaliLanguageModel {
        val lookups = AtomicInteger(0)
        override val order = 2
        override val startState = 0L
        override fun wordId(word: CharSequence) = NepaliLanguageModel.UNKNOWN
        override fun wordOf(id: Int): String? = null
        override fun nextState(state: Long, wordId: Int) = 0L
        override fun logProbEnd(state: Long) = -1f
        override fun predict(state: Long, limit: Int) = emptyList<NepaliWordPrediction>()

        override fun logProb(state: Long, wordId: Int): Float {
            lookups.incrementAndGet()
            return -3f
        }
    }

    @Test
    fun `a language model is used from the dictation that finds it loaded and not before`() {
        val fused = ShrotaDecoderConfig(lmWeight = 0.5f, wordInsertion = 1f)
        val subject = ShrotaDictationCore(host, engines, languageModelDecoderConfig = fused)
        try {
            // No model yet: the dictation runs exactly as before, on the engine that stays cached.
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            val model = CountingLanguageModel()
            host.languageModel = model
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            assertTrue(model.lookups.get() > 0, "the decoder never asked the language model")
            assertEquals(1, host.loads.get(), "the engine was reloaded to pick the model up")

            // The model goes away again (memory pressure): the next dictation does not touch it.
            host.languageModel = null
            val before = model.lookups.get()
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            assertEquals(before, model.lookups.get())
        } finally {
            subject.cancel()
        }
    }

    @Test
    fun `a language model with a small vocabulary is not used`() {
        assertTrue(ShrotaDecoderConfig.LANGUAGE_MODEL.lmWeight > 0f)
        assertEquals(0f, ShrotaDecoderConfig().lmWeight)
        val subject = ShrotaDictationCore(host, engines)
        try {
            val small = CountingLanguageModel(ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS - 1)
            host.languageModel = small
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            assertEquals(0, small.lookups.get())
            val large = CountingLanguageModel()
            host.languageModel = large
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            assertTrue(large.lookups.get() > 0)
        } finally {
            subject.cancel()
        }
    }

    @Test
    fun `the look-ahead index of the engine is asked only in a dictation that uses the language model`() {
        assertEquals(ShrotaPartialWord.LOOK_AHEAD, ShrotaDecoderConfig.LANGUAGE_MODEL.partialWord)
        val subject = ShrotaDictationCore(host, engines)
        try {
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            host.languageModel = CountingLanguageModel(ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS - 1)
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            assertEquals(0, host.lookAheads.get(), "no model in use, so nothing to look ahead in")
            host.languageModel = CountingLanguageModel()
            assertEquals(listOf("शब्द"), dictateOnce(subject).segments.map { it.text })
            assertTrue(host.lookAheads.get() > 0, "the decoder never asked the look-ahead index")
        } finally {
            subject.cancel()
        }
    }

    @Test
    fun `destroy keeps the model cached and trimMemory frees it at once`() {
        dictateOnce()
        core.destroy()
        settle()
        assertTrue(engines.isLoaded)
        core.trimMemory()
        assertFalse(engines.isLoaded)
        assertTrue(host.models.single().closed.get())
        assertTrue(timers.delays.isEmpty(), "a timer was left behind")
    }

    @Test
    fun `trimMemory during a dictation frees the model when the dictation ends`() {
        host.audio = speech(1.2)
        val recorder = Recorder()
        core.startDictation(recorder)
        // The model is made inside the load; the cache holds it only after the load has returned.
        await("model loaded") { engines.isLoaded }
        assertTrue(host.microphones[0].drained.await(10, TimeUnit.SECONDS))
        core.trimMemory()
        assertTrue(engines.isLoaded, "a running dictation must keep its model")
        core.stopListening()
        await("end") { recorder.ends.isNotEmpty() }
        assertEquals(listOf("शब्द"), recorder.segments.map { it.text })
        await("released") { !engines.isLoaded }
        assertTrue(host.models.single().closed.get())
        assertTrue(timers.delays.isEmpty())
    }

    @Test
    fun `context repair runs on the worker thread when a large language model is loaded`() {
        val observedThreads = CopyOnWriteArrayList<String>()
        val lexicon = AksharDictionaryLoader.mergeIntoNepaliLexicon(
            NepaliCoreLexicon.default(),
            AksharDictionaryLoader.parseTsv("धैर्य\t400\nधार्य\t300\n"),
        )
        val lm = object : NepaliLanguageModel {
            private val vocab = listOf("<unk>", "उनले", "धैर्य", "धार्य", "राख्नुपर्छ")
            override val order = 2
            override val vocabularySize = ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS
            override val startState = 1L
            override fun wordId(word: CharSequence): Int {
                observedThreads.add(Thread.currentThread().name)
                return vocab.indexOf(word.toString()).coerceAtLeast(0)
            }
            override fun wordOf(id: Int): String? = if (id in 1 until vocab.size) vocab[id] else null
            override fun nextState(state: Long, wordId: Int): Long =
                if (wordId in 1 until vocab.size) wordId.toLong() + 10L else 0L
            override fun logProb(state: Long, wordId: Int): Float {
                if (wordId == NepaliLanguageModel.UNKNOWN) return -14f
                val w = vocab[wordId]
                val prev = if (state >= 10L) vocab.getOrNull((state - 10L).toInt()) else null
                if (prev == "धैर्य" && w == "राख्नुपर्छ") return -1.0f
                if (prev == "धार्य" && w == "राख्नुपर्छ") return -7.5f
                return -6.0f
            }
            override fun unknownWordLogProb(state: Long, word: CharSequence): Float = -14f
            override fun logProbEnd(state: Long): Float = -3f
            override fun predict(state: Long, limit: Int) = emptyList<NepaliWordPrediction>()
        }

        // Emits the three words `उनले धर्य राख्नुपर्छ` with high confidence.
        val phraseTokenizer = ShrotaTokenizer(
            listOf("<blank>", "<unk>", "\u2581", "\u2581उनले", "\u2581धर्य", "\u2581राख्नुपर्छ"),
        )
        val phraseModel = object : ShrotaAcousticModel {
            override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
                val out = frames / 4
                val v = phraseTokenizer.size
                val data = FloatArray(out * v) { -12f }
                for (t in 0 until out) {
                    val tok = when (t) {
                        1 -> 3
                        3 -> 4
                        5 -> 5
                        else -> 0
                    }
                    data[t * v + tok] = -0.05f
                }
                return ShrotaLogProbs(data, out, v)
            }
            override fun close() = Unit
        }

        val executor = Executors.newSingleThreadExecutor { Thread(it, MAIN) }
        var activeLm: NepaliLanguageModel? = lm
        val customHost = object : ShrotaDictationHost {
            override val isSupported = true
            override fun loadEngine() = ShrotaEngine(
                phraseModel,
                CMVN,
                phraseTokenizer,
                ShrotaBoundaryRules.NONE,
                ShrotaCoreLexicon { lexicon },
                languageModel = { activeLm },
            )
            override fun openMicrophone() = FakeMicrophone(speech(1.2) + silence(1.0), endsByItself = true)
            override fun isMainThread() = Thread.currentThread().name == MAIN
            override fun postToMain(block: () -> Unit) = executor.execute(block)
        }
        val customEngines = ShrotaEngineCache(45_000L, timers.schedule, closeAsync = { it.model.close() })
        val subject = ShrotaDictationCore(customHost, customEngines)
        try {
            val recWithLm = Recorder()
            subject.startDictation(recWithLm)
            await("with-lm end") { recWithLm.ends.isNotEmpty() }
            assertEquals(listOf("उनले धैर्य राख्नुपर्छ"), recWithLm.segments.map { it.text })
            assertTrue(observedThreads.isNotEmpty())
            assertTrue(observedThreads.none { it == MAIN }, "context repair must run on worker thread, not main")

            // Off when no language model is loaded.
            activeLm = null
            val recNoLm = Recorder()
            subject.startDictation(recNoLm)
            await("no-lm end") { recNoLm.ends.isNotEmpty() }
            assertEquals(listOf("उनले धर्य राख्नुपर्छ"), recNoLm.segments.map { it.text })
        } finally {
            subject.cancel()
            executor.shutdown()
        }
    }
}

class ShrotaEngineCacheTest {
    private class CountingModel : ShrotaAcousticModel {
        var closes = 0

        override fun logProbs(features: FloatArray, frames: Int) = ShrotaLogProbs(FloatArray(4), 1, 4)

        override fun close() {
            closes++
        }
    }

    private val scheduled = ArrayList<() -> Unit>()
    private var cancelled = 0
    private val cache = ShrotaEngineCache(
        idleReleaseMs = 45_000L,
        schedule = { _, block ->
            scheduled.add(block)
            val cancel: () -> Unit = {
                scheduled.remove(block)
                cancelled++
            }
            cancel
        },
        closeAsync = { it.model.close() },
    )
    private val model = CountingModel()
    private var loads = 0

    private fun load(): ShrotaEngine {
        loads++
        val tokenizer = ShrotaTokenizer(listOf("<blank>", "<unk>", "\u2581", "\u2581क"))
        return ShrotaEngine(model, "{}", tokenizer, ShrotaBoundaryRules.NONE, null)
    }

    @Test
    fun `an engine in use is never closed by the idle timer`() {
        cache.acquire(::load)
        cache.release()
        assertEquals(1, scheduled.size)
        val staleTimer = scheduled[0]
        // A new dictation starts before the timer fires.
        cache.acquire(::load)
        assertEquals(1, loads)
        assertTrue(scheduled.isEmpty())
        staleTimer() // even a timer that fires late must not close a model that is in use
        assertEquals(0, model.closes)
        assertTrue(cache.isLoaded)
        cache.release()
        scheduled.single()()
        assertEquals(1, model.closes)
        assertFalse(cache.isLoaded)
    }

    @Test
    fun `overlapping users keep the engine until the last one is done`() {
        cache.acquire(::load)
        cache.acquire(::load)
        cache.release()
        assertTrue(scheduled.isEmpty())
        cache.release()
        assertEquals(1, scheduled.size)
        assertEquals(1, loads)
    }

    @Test
    fun `a failed load leaves the cache empty and usable`() {
        val failure = runCatching { cache.acquire { error("no memory") } }
        assertTrue(failure.isFailure)
        assertFalse(cache.isLoaded)
        cache.trim()
        cache.acquire(::load)
        assertTrue(cache.isLoaded)
        cache.release()
        cache.trim()
        assertEquals(1, model.closes)
    }

    @Test
    fun `a trim that waited for a load that failed does not close the next engine early`() {
        val failure = runCatching {
            cache.acquire {
                cache.trim()
                error("no memory")
            }
        }
        assertTrue(failure.isFailure)
        cache.acquire(::load)
        cache.release()
        // Kept for the idle period as usual.
        assertTrue(cache.isLoaded)
        assertEquals(0, model.closes)
        assertEquals(1, scheduled.size)
    }

    @Test
    fun `trim on an empty cache does nothing`() {
        cache.trim()
        cache.release()
        assertFalse(cache.isLoaded)
        assertTrue(scheduled.isEmpty())
        assertEquals(0, model.closes)
    }
}

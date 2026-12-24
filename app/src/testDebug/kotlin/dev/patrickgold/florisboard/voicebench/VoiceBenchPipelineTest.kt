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

package dev.patrickgold.florisboard.voicebench

import dev.patrickgold.florisboard.ime.voice.VoiceDictationWriter
import dev.patrickgold.florisboard.ime.voice.VoiceState
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAcousticModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAudioSource
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDictationCore
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDictationHost
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDictationListener
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEndReason
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEngine
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEngineCache
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaFeatures
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLogProbs
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaTokenizer
import dev.patrickgold.florisboard.ime.voice.text.NepaliSpeechPostProcessor
import dev.patrickgold.florisboard.ime.voice.text.VoiceCommitComposer
import org.akshar.linguistics.NepaliCoreLexicon
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Runs the production dictation core and the production writer behind the bench's tap, with a
 * scripted microphone and a scripted model in place of the phone's. This is the arrangement of
 * the utility: the only bench code between the microphone and the committed text is the tee.
 */
class VoiceBenchPipelineTest {
    private companion object {
        const val RATE = ShrotaFeatures.SAMPLE_RATE
        const val VOCAB = 4
        const val WORD = 3
        const val MAIN = "bench-fake-main"
        val CMVN = "{\"mean\": [${List(80) { "0" }.joinToString()}], \"std\": [${List(80) { "1" }.joinToString()}]}"
    }

    /** Emits one word per decode, as the fake model of the production core's own test does. */
    private class FakeModel : ShrotaAcousticModel {
        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            val out = frames / 4
            val data = FloatArray(out * VOCAB) { -10f }
            for (t in 0 until out) data[t * VOCAB + if (t == 1) WORD else 0] = -0.1f
            return ShrotaLogProbs(data, out, VOCAB)
        }

        override fun close() = Unit
    }

    /** A microphone that plays [pcm] once and then reports the end of the audio. */
    private class ScriptedMicrophone(private val pcm: ShortArray) : ShrotaAudioSource {
        @Volatile var stopped = false

        @Volatile var closed = false
        private var offset = 0

        override fun read(buffer: ShortArray): Int {
            if (stopped || offset >= pcm.size) return 0
            val n = minOf(buffer.size, pcm.size - offset)
            System.arraycopy(pcm, offset, buffer, 0, n)
            offset += n
            return n
        }

        override fun stop() {
            stopped = true
        }

        override fun close() {
            closed = true
        }
    }

    private val tap = VoiceBenchTap(replayRealTime = false)
    private val executor = Executors.newSingleThreadExecutor { Thread(it, MAIN) }
    private val microphones = CopyOnWriteArrayList<ScriptedMicrophone>()
    private val loads = AtomicInteger(0)

    @Volatile private var audio = ShortArray(0)

    /** What `ShrotaVoiceController` does with a `VoiceBenchRuntime`, minus Android. */
    private val host = object : ShrotaDictationHost {
        override val isSupported = true

        override fun loadEngine(): ShrotaEngine {
            loads.incrementAndGet()
            val tokenizer = ShrotaTokenizer(listOf("<blank>", "<unk>", "\u2581", "\u2581शब्द"))
            return ShrotaEngine(tap.openModel { FakeModel() }, CMVN, tokenizer, ShrotaBoundaryRules.NONE, null)
        }

        override fun openMicrophone(): ShrotaAudioSource =
            tap.openSource { ScriptedMicrophone(audio).also { microphones.add(it) } }

        override fun isMainThread(): Boolean = Thread.currentThread().name == MAIN

        override fun postToMain(block: () -> Unit) {
            executor.execute(block)
        }
    }

    private val engines = ShrotaEngineCache(45_000L, { _, _ -> {} }, closeAsync = { it.model.close() })
    private val core = ShrotaDictationCore(host, engines)
    private val processor = NepaliSpeechPostProcessor(NepaliCoreLexicon.default())
    private var phase = 0

    @AfterTest
    fun shutDown() {
        core.cancel()
        executor.shutdown()
    }

    private fun speech(seconds: Double): ShortArray = ShortArray((seconds * RATE).toInt()) {
        val envelope = 0.55 + 0.45 * sin(2.0 * PI * 4.0 * phase / RATE)
        (9000 * envelope * sin(2.0 * PI * 300.0 * phase++ / RATE)).toInt().toShort()
    }

    private fun silence(seconds: Double) = ShortArray((seconds * RATE).toInt())

    private class Outcome(
        val tracker: VoiceBenchAttemptTracker,
        val ends: List<ShrotaEndReason>,
        val finalState: VoiceState,
    )

    /** One attempt, wired the way the utility wires it. */
    private fun attempt(probe: VoiceBenchProbe): Outcome {
        tap.current = probe
        val tracker = VoiceBenchAttemptTracker(System::nanoTime, probe)
        val ends = CopyOnWriteArrayList<ShrotaEndReason>()
        val field = StringBuilder()
        val writer = VoiceDictationWriter(
            textBeforeCursor = { field.toString() },
            newComposer = { before -> VoiceCommitComposer(processor, before) },
            commit = { text ->
                field.append(text)
                tracker.onCommitted(text)
                true
            },
        )
        core.startDictation(object : ShrotaDictationListener {
            override fun onSegment(segment: ShrotaSegment) {
                tracker.onSegment(BenchSegment(segment.text, segment.silenceBeforeMs, segment.forcedSplit))
                writer.onSegment(segment)
            }

            override fun onEnd(reason: ShrotaEndReason) {
                // The writer appends the closing mark before the attempt is closed.
                writer.onEnd(reason)
                tracker.onEnd(reason.name, (core.state.value as? VoiceState.Error)?.message)
                ends.add(reason)
            }
        })
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (ends.isEmpty()) {
            check(System.nanoTime() < deadline) { "the dictation did not end" }
            Thread.sleep(5)
        }
        tap.current = null
        return Outcome(tracker, ends.toList(), core.state.value)
    }

    @Test
    fun `a kept live attempt and its replay give the pipeline the same audio and get the same text`() {
        audio = speech(1.2) + silence(1.5) + speech(1.0) + silence(0.4)

        val liveProbe = VoiceBenchProbe(System::nanoTime, keepAudio = true)
        val live = attempt(liveProbe)
        assertEquals(listOf(ShrotaEndReason.STOPPED), live.ends)
        assertEquals(AttemptPhase.DONE, live.tracker.phase)
        assertEquals(1, microphones.size)
        assertTrue(microphones[0].closed, "the microphone is released when the attempt ends")
        assertTrue(liveProbe.sourceClosed)
        // The tee kept exactly what the microphone produced.
        assertContentEquals(audio, liveProbe.audio!!.toShortArray())
        assertEquals(audio.size.toLong(), liveProbe.samples)
        assertEquals(2, live.tracker.segments.size, "two utterances separated by a long pause")
        assertEquals("शब्द शब्द", live.tracker.rawText)
        assertTrue(live.tracker.liveText.endsWith(" "), "the writer ends a dictation with one space")
        // The committed text is what the production composer makes of those segments, no more and no less.
        val composer = VoiceCommitComposer(processor, "")
        val composed = live.tracker.segments.joinToString("") {
            composer.onSegment(it.text, it.silenceBeforeMs, it.forcedSplit)
        }
        assertEquals(composed + composer.onEnd(cancelled = false) + " ", live.tracker.liveText)
        assertTrue(liveProbe.modelOpened, "the first attempt loads the model")
        assertTrue(liveProbe.inferCalls >= 2)
        val timing = live.tracker.timing()
        assertEquals(audio.size.toDouble() / RATE, timing.audioSec)
        assertTrue(timing.modelCold)
        assertNotNull(timing.sourceOpenMs)
        assertNotNull(timing.firstAudioMs)
        assertNotNull(timing.firstSegmentMs)
        assertNotNull(timing.totalMs)
        assertNotNull(timing.inferMs)
        assertNull(timing.stopToFinalMs, "nobody tapped Stop: the audio ended by itself")

        val kept = assertNotNull(liveProbe.audio).toShortArray()
        val replayProbe = VoiceBenchProbe(System::nanoTime, replay = kept)
        val replay = attempt(replayProbe)
        assertEquals(listOf(ShrotaEndReason.STOPPED), replay.ends)
        assertEquals(1, microphones.size, "a replay must not open the microphone")
        assertEquals(kept.size.toLong(), replayProbe.samples)
        assertNull(replayProbe.audio)
        assertEquals(live.tracker.segments, replay.tracker.segments)
        assertEquals(live.tracker.rawText, replay.tracker.rawText)
        assertEquals(live.tracker.liveText, replay.tracker.liveText)
        assertFalse(replayProbe.modelOpened, "the model stays loaded between attempts")
        assertEquals(1, loads.get())
        assertTrue(replayProbe.inferCalls >= 2)
        assertEquals(VoiceState.Idle, replay.finalState)
    }

    @Test
    fun `without the keep switch the attempt holds no audio at all`() {
        audio = speech(1.0) + silence(0.5)
        val probe = VoiceBenchProbe(System::nanoTime, keepAudio = false)
        val outcome = attempt(probe)
        assertEquals(listOf(ShrotaEndReason.STOPPED), outcome.ends)
        assertNull(probe.audio)
        assertEquals(audio.size.toLong(), probe.samples)
        assertEquals("शब्द", outcome.tracker.rawText)
    }

    @Test
    fun `a dictation started by anything but the bench gets no audio and fails cleanly`() {
        audio = speech(1.0)
        tap.current = null
        val ends = CopyOnWriteArrayList<ShrotaEndReason>()
        val segments = AtomicInteger(0)
        core.startDictation(object : ShrotaDictationListener {
            override fun onSegment(segment: ShrotaSegment) {
                segments.incrementAndGet()
            }

            override fun onEnd(reason: ShrotaEndReason) {
                ends.add(reason)
            }
        })
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (ends.isEmpty()) {
            check(System.nanoTime() < deadline) { "the dictation did not end" }
            Thread.sleep(5)
        }
        assertEquals(listOf(ShrotaEndReason.ERROR), ends.toList())
        assertEquals(0, segments.get())
        assertTrue(microphones.isEmpty())
        val state = core.state.value
        assertTrue(state is VoiceState.Error && state.message == ShrotaDictationCore.MESSAGE_MIC_FAILED)
    }

    @Test
    fun `cancelling an attempt keeps nothing of it`() {
        audio = speech(1.0) + silence(1.5) + speech(1.0)
        val probe = VoiceBenchProbe(System::nanoTime, keepAudio = true)
        tap.current = probe
        val tracker = VoiceBenchAttemptTracker(System::nanoTime, probe)
        val ends = CopyOnWriteArrayList<ShrotaEndReason>()
        core.startDictation(object : ShrotaDictationListener {
            override fun onSegment(segment: ShrotaSegment) = Unit

            override fun onEnd(reason: ShrotaEndReason) {
                tracker.onEnd(reason.name)
                ends.add(reason)
            }
        })
        core.cancel()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (ends.isEmpty()) {
            check(System.nanoTime() < deadline) { "the dictation did not end" }
            Thread.sleep(5)
        }
        assertEquals(listOf(ShrotaEndReason.CANCELLED), ends.toList())
        assertEquals(AttemptPhase.CANCELLED, tracker.phase)
        assertEquals("", tracker.liveText)
    }
}

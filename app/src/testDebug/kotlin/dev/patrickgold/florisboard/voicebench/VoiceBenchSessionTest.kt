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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceBenchSessionTest {
    private class Clock(var now: Long = 1_000_000_000L) {
        fun advance(ms: Long) {
            now += ms * 1_000_000L
        }
    }

    private val clock = Clock()

    /** Plays the audio thread's part: the source opens and samples arrive at the current time. */
    private fun probe(replay: ShortArray? = null) = VoiceBenchProbe({ clock.now }, replay = replay)

    private fun openAndFeed(tap: VoiceBenchTap, probe: VoiceBenchProbe, samples: Int) {
        tap.current = probe
        val source = tap.openSource {
            object : dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAudioSource {
                private var left = samples

                override fun read(buffer: ShortArray): Int = minOf(left, buffer.size).also { left -= it }

                override fun stop() = Unit

                override fun close() = Unit
            }
        }
        source.read(ShortArray(samples))
    }

    // Attempt state machine -----------------------------------------------------------------------

    @Test
    fun `a normal attempt goes from starting to done and every time is taken from one clock`() {
        val tap = VoiceBenchTap(nanoTime = { clock.now }, replayRealTime = false)
        val probe = probe()
        val tracker = VoiceBenchAttemptTracker({ clock.now }, probe)
        assertEquals(AttemptPhase.STARTING, tracker.phase)
        assertTrue(tracker.phase.isRunning)

        tracker.onEngineState(EngineSignal.PREPARING)
        assertEquals(AttemptPhase.STARTING, tracker.phase)
        clock.advance(40)
        openAndFeed(tap, probe, 800)
        tracker.onEngineState(EngineSignal.LISTENING)
        assertEquals(AttemptPhase.LISTENING, tracker.phase)

        clock.advance(600)
        tracker.onEngineState(EngineSignal.PARTIAL, "म भो")
        assertEquals("म भो", tracker.preview)
        clock.advance(300)
        tracker.onEngineState(EngineSignal.PARTIAL, "म भोली")
        clock.advance(500)
        tracker.onSegment(BenchSegment("म भोली घर", 0, false))
        assertEquals("", tracker.preview, "a finished segment replaces its preview")
        tracker.onCommitted("म भोलि घर")
        tracker.addTextStageNanos(2_500_000L)

        clock.advance(1000)
        tracker.onStopRequested()
        clock.advance(30)
        tracker.onStopRequested() // an impatient second tap changes nothing
        tracker.onEngineState(EngineSignal.FINISHING)
        assertEquals(AttemptPhase.FINISHING, tracker.phase)
        clock.advance(150)
        tracker.onSegment(BenchSegment("जान्छु", 700, false))
        tracker.onCommitted(" जान्छु")
        tracker.onCommitted("। ")
        tracker.onMemorySample(40L * 1024 * 1024, 300L * 1024 * 1024)
        tracker.onMemorySample(30L * 1024 * 1024, 310L * 1024 * 1024)
        tracker.onEnd("STOPPED")

        assertEquals(AttemptPhase.DONE, tracker.phase)
        assertFalse(tracker.phase.isRunning)
        assertEquals("म भोली घर जान्छु", tracker.rawText)
        assertEquals("म भोलि घर जान्छु। ", tracker.liveText)
        val timing = tracker.timing()
        assertEquals(40.0, timing.sourceOpenMs)
        assertEquals(40.0, timing.firstAudioMs)
        assertEquals(640.0, timing.firstPreviewMs)
        assertEquals(1440.0, timing.firstSegmentMs)
        assertEquals(180.0, timing.stopToFinalMs)
        assertEquals(150.0, timing.finalizeMs)
        assertEquals(2620.0, timing.totalMs)
        assertEquals(0.05, timing.audioSec)
        assertEquals(2.5, timing.textStageMs)
        assertEquals(40.0, timing.javaHeapPeakMb)
        assertEquals(310.0, timing.nativeHeapPeakMb)
        assertFalse(timing.modelCold)
        assertNull(timing.modelOpenMs)
        assertNull(timing.inferMs, "no model call was seen, so there is no number")
        assertNull(timing.modelRealTimeFactor)
        assertEquals(2620.0, tracker.elapsedMs)

        // Nothing that arrives after the end changes the attempt.
        clock.advance(500)
        tracker.onSegment(BenchSegment("ढिलो", 0, false))
        tracker.onCommitted("ढिलो")
        tracker.onEngineState(EngineSignal.PARTIAL, "ढिलो")
        tracker.onEnd("CANCELLED")
        assertEquals(AttemptPhase.DONE, tracker.phase)
        assertEquals("STOPPED", tracker.endReason)
        assertEquals("म भोलि घर जान्छु। ", tracker.liveText)
        assertEquals(2620.0, tracker.elapsedMs)
    }

    @Test
    fun `an attempt that ends by itself has no stop-to-final time`() {
        val tracker = VoiceBenchAttemptTracker({ clock.now }, probe())
        tracker.onEngineState(EngineSignal.LISTENING)
        clock.advance(9000)
        tracker.onEnd("SILENCE_TIMEOUT")
        assertEquals(AttemptPhase.DONE, tracker.phase)
        val timing = tracker.timing()
        assertNull(timing.stopToFinalMs)
        assertNull(timing.finalizeMs, "the finishing state was not observed")
        assertNull(timing.firstPreviewMs)
        assertNull(timing.firstSegmentMs)
        assertNull(timing.sourceOpenMs)
        assertNull(timing.javaHeapPeakMb)
        assertEquals(9000.0, timing.totalMs)

        // Stop was tapped, but the silence timeout ended the dictation first: still no number.
        val late = VoiceBenchAttemptTracker({ clock.now }, probe())
        late.onStopRequested()
        clock.advance(10)
        late.onEnd("MAX_DURATION")
        assertNull(late.timing().stopToFinalMs)
    }

    @Test
    fun `cancel and error end the attempt in their own states`() {
        val cancelled = VoiceBenchAttemptTracker({ clock.now }, probe())
        cancelled.onEnd("CANCELLED")
        assertEquals(AttemptPhase.CANCELLED, cancelled.phase)

        val failed = VoiceBenchAttemptTracker({ clock.now }, probe())
        failed.onEngineState(EngineSignal.ERROR)
        assertTrue(failed.phase.isRunning, "the end is reported by the listener, not by the state")
        failed.onEnd("ERROR", "the microphone could not be opened")
        assertEquals(AttemptPhase.FAILED, failed.phase)
        assertEquals("the microphone could not be opened", failed.errorMessage)
    }

    @Test
    fun `a preview seen before the listening state still starts the listening phase`() {
        val tracker = VoiceBenchAttemptTracker({ clock.now }, probe())
        clock.advance(70)
        tracker.onEngineState(EngineSignal.PARTIAL, "क")
        assertEquals(AttemptPhase.LISTENING, tracker.phase)
        tracker.onEnd("STOPPED")
        assertEquals(70.0, tracker.timing().firstPreviewMs)
    }

    @Test
    fun `model time and audio length give the model real-time factor`() {
        val timing = VoiceBenchFixtures.timing(inferMs = 500.0, audioSec = 2.0)
        assertEquals(0.25, timing.modelRealTimeFactor)
        assertNull(VoiceBenchFixtures.timing(inferMs = null).modelRealTimeFactor)
        assertNull(VoiceBenchFixtures.timing(audioSec = 0.0).modelRealTimeFactor)
    }

    // Scores --------------------------------------------------------------------------------------

    @Test
    fun `an attempt is scored in both views and shows what the text stage did`() {
        val session = VoiceBenchSession("TEST1")
        val attempt = VoiceBenchFixtures.attempt(session)
        val scores = assertNotNull(attempt.scores)
        // Reference: म भोलि घर जान्छु।
        assertEquals(ErrorCounts(1, 0, 0, 4), scores.rawNormalized.words)
        assertEquals(ErrorCounts(2, 0, 0, 4), scores.rawStrict.words, "strict also counts the missing mark")
        assertEquals(0, scores.liveNormalized.words.errors)
        assertEquals(0, scores.liveStrict.words.errors, "the trailing space is not an error in any view")
        assertEquals(1, scores.stage.count(StageEffect.FIXED))
        assertEquals(0, scores.stage.count(StageEffect.BROKEN))
        assertEquals(-1, scores.stage.errorChange)
        assertTrue(attempt.isScored)
    }

    @Test
    fun `attempts without text are not scored`() {
        val session = VoiceBenchSession("TEST1")
        val collected = VoiceBenchFixtures.attempt(session, raw = null, live = null, collection = true)
        assertNull(collected.scores)
        assertFalse(collected.isScored)
        val cancelled = VoiceBenchFixtures.attempt(session, raw = "", live = "", status = AttemptStatus.CANCELLED)
        assertNull(cancelled.scores)
        assertFalse(cancelled.isScored)
        val failed = VoiceBenchFixtures.attempt(session, raw = "", live = "", status = AttemptStatus.ERROR)
        assertNull(failed.scores)
        // Silence is a result: nothing recognised is scored as every word missing.
        val silent = VoiceBenchFixtures.attempt(session, raw = "", live = "")
        assertTrue(silent.isScored)
        assertEquals(ErrorCounts(0, 0, 4, 4), silent.scores!!.liveNormalized.words)
    }

    // Session -------------------------------------------------------------------------------------

    @Test
    fun `attempt numbers count live readings per prompt and condition`() {
        val session = VoiceBenchSession("TEST1")
        val other = VoiceBenchFixtures.prompt.copy(id = "rw-test-0002")
        val first = VoiceBenchFixtures.attempt(session)
        val second = VoiceBenchFixtures.attempt(session)
        val fan = VoiceBenchFixtures.attempt(session, condition = BenchCondition.C1)
        val replay = VoiceBenchFixtures.attempt(session, source = AttemptSource.REPLAY, replayOf = first.seq)
        val third = VoiceBenchFixtures.attempt(session)
        val elsewhere = VoiceBenchFixtures.attempt(session, prompt = other)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), session.attempts.map { it.seq })
        assertEquals(listOf(1, 2, 1, 1, 3, 1), listOf(first, second, fan, replay, third, elsewhere).map { it.attempt })
        assertEquals(4, session.attemptsFor(VoiceBenchFixtures.prompt.id, BenchCondition.C0).size)
        assertEquals(replay, session.find(4))
        assertNull(session.find(99))
        assertFailsWith<IllegalArgumentException> { session.add(first) }
    }

    @Test
    fun `repeats report mean spread and how often the text differed`() {
        val session = VoiceBenchSession("TEST1")
        val id = VoiceBenchFixtures.prompt.id
        assertNull(session.repeatSummary(id, BenchCondition.C0, AttemptSource.LIVE))

        // Reference has 4 words. Live errors: 0, 1, 0 (differs only in punctuation), 2.
        VoiceBenchFixtures.attempt(session, live = "म भोलि घर जान्छु। ", timing = VoiceBenchFixtures.timing(100.0))
        VoiceBenchFixtures.attempt(session, live = "म भोली घर जान्छु। ", timing = VoiceBenchFixtures.timing(200.0))
        VoiceBenchFixtures.attempt(session, live = "म भोलि घर जान्छु ", timing = VoiceBenchFixtures.timing(null))
        VoiceBenchFixtures.attempt(session, live = "म घर जान्छ। ", timing = VoiceBenchFixtures.timing(300.0))
        // None of these belong in the summary.
        VoiceBenchFixtures.attempt(session, live = "अर्कै कुरा", status = AttemptStatus.VOID)
        VoiceBenchFixtures.attempt(session, live = "", status = AttemptStatus.CANCELLED)
        VoiceBenchFixtures.attempt(session, live = "अर्कै", condition = BenchCondition.C2)
        VoiceBenchFixtures.attempt(session, live = "म भोलि घर जान्छु। ", source = AttemptSource.REPLAY, replayOf = 2)

        val summary = assertNotNull(session.repeatSummary(id, BenchCondition.C0, AttemptSource.LIVE))
        assertEquals(4, summary.attempts)
        val wer = assertNotNull(summary.liveWerNormalized)
        assertEquals(4, wer.n)
        assertEquals((0.0 + 0.25 + 0.0 + 0.5) / 4, wer.mean, 1e-12)
        assertEquals(0.0, wer.min)
        assertEquals(0.5, wer.max)
        assertNotNull(wer.stdDev)
        // Strict also counts the missing closing mark of the third attempt.
        assertEquals((0.0 + 0.25 + 0.25 + 0.5) / 4, summary.liveWerStrict!!.mean, 1e-12)
        assertEquals(Spread(3, 200.0, 100.0, 300.0, 100.0), summary.stopToFinalMs)
        assertEquals(4, summary.firstAudioMs!!.n)
        // Four different strings; without punctuation the first and third are the same.
        assertEquals(Consistency(4, 4, 6, 6, 1), summary.liveTextStrict)
        assertEquals(Consistency(4, 3, 6, 5, 2), summary.liveTextNormalized)
        assertEquals(Consistency(4, 1, 6, 0, 4), summary.rawTextStrict)

        val replays = assertNotNull(session.repeatSummary(id, BenchCondition.C0, AttemptSource.REPLAY))
        assertEquals(1, replays.attempts)
        assertNull(replays.liveWerNormalized!!.stdDev)
        assertEquals(1, session.repeatSummary(id, BenchCondition.C2, AttemptSource.LIVE)!!.attempts)
    }

    @Test
    fun `a void attempt is kept and listed but not scored and can be restored`() {
        val session = VoiceBenchSession("TEST1")
        val attempt = VoiceBenchFixtures.attempt(session)
        val cancelled = VoiceBenchFixtures.attempt(session, raw = "", live = "", status = AttemptStatus.CANCELLED)
        session.setVoid(attempt.seq, true)
        assertEquals(AttemptStatus.VOID, session.find(attempt.seq)!!.status)
        assertFalse(session.find(attempt.seq)!!.isScored)
        assertEquals(2, session.attempts.size)
        assertNull(session.repeatSummary(attempt.prompt.id, BenchCondition.C0, AttemptSource.LIVE))
        // The next reading still gets a new number: the void one happened.
        assertEquals(3, session.nextAttemptNumber(attempt.prompt.id, BenchCondition.C0))
        session.setVoid(attempt.seq, false)
        assertEquals(AttemptStatus.OK, session.find(attempt.seq)!!.status)
        session.setVoid(cancelled.seq, true)
        assertEquals(AttemptStatus.CANCELLED, session.find(cancelled.seq)!!.status)
        session.setVoid(99, true)
    }

    @Test
    fun `session codes are short random labels`() {
        val codes = (1..50).map { VoiceBenchSession.newCode() }
        assertTrue(codes.all { Regex("[A-HJ-NP-Z2-9]{5}").matches(it) })
        assertTrue(codes.toSet().size > 40)
        assertEquals(VoiceBenchSession.newCode(java.util.Random(7)), VoiceBenchSession.newCode(java.util.Random(7)))
    }
}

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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShrotaRecognizerTest {
    /** Emits one word per decode and records how much audio each decode covered. */
    private class FakeModel : ShrotaAcousticModel {
        val decodedFrames = ArrayList<Int>()
        var closed = false

        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            decodedFrames.add(frames)
            val data = FloatArray(frames * VOCAB) { -10f }
            for (t in 0 until frames) data[t * VOCAB + if (t == 1) WORD else 0] = -0.1f
            return ShrotaLogProbs(data, frames, VOCAB)
        }

        override fun close() {
            closed = true
        }
    }

    private companion object {
        const val VOCAB = 4
        const val WORD = 3
        const val RATE = ShrotaFeatures.SAMPLE_RATE
        const val CHUNK = RATE / 10
    }

    private val model = FakeModel()
    private val tokenizer = ShrotaTokenizer(listOf("<blank>", "<unk>", "\u2581", "\u2581शब्द"))
    private val recognizer = ShrotaRecognizer(
        model = model,
        features = ShrotaFeatures(FloatArray(80), FloatArray(80) { 1f }),
        tokenizer = tokenizer,
        boundaryRules = ShrotaBoundaryRules.NONE,
    )
    private var phase = 0

    /**
     * A 300 Hz tone whose loudness rises and falls four times a second, as syllables do. A tone of
     * constant loudness would rightly be taken for steady noise.
     */
    private fun speech(amplitude: Int = 9000): ShortArray = ShortArray(CHUNK) {
        val envelope = 0.55 + 0.45 * sin(2.0 * PI * 4.0 * phase / RATE)
        (amplitude * envelope * sin(2.0 * PI * 300.0 * phase++ / RATE)).toInt().toShort()
    }

    private fun silence(): ShortArray = ShortArray(CHUNK)

    /** Feeds [chunks] 100 ms chunks and returns every non-empty result. */
    private fun feed(chunks: Int, source: () -> ShortArray): List<ShrotaResult> {
        val results = ArrayList<ShrotaResult>()
        repeat(chunks) {
            val chunk = source()
            recognizer.accept(chunk, chunk.size)
            val result = recognizer.step()
            if (result != ShrotaResult.None) results.add(result)
        }
        return results
    }

    @Test
    fun `silence alone never reaches the model and never produces text`() {
        val results = feed(100) { silence() }
        assertTrue(results.isEmpty())
        assertTrue(model.decodedFrames.isEmpty())
        assertTrue(recognizer.samplesSinceSpeech >= 9L * RATE)
        assertEquals("", recognizer.finish().text)
        assertTrue(model.decodedFrames.isEmpty())
    }

    @Test
    fun `speech followed by a pause is previewed and then finalized exactly once`() {
        val during = feed(20) { speech() }
        assertTrue(during.isNotEmpty() && during.all { it is ShrotaResult.Partial })
        val after = feed(10) { silence() }
        assertEquals(1, after.count { it is ShrotaResult.Final })
        assertEquals(ShrotaResult.Final("शब्द"), after.first { it is ShrotaResult.Final })
        // The finalized segment is gone: more silence and stop produce nothing further.
        assertTrue(feed(20) { silence() }.isEmpty())
        assertEquals("", recognizer.finish().text)
    }

    @Test
    fun `previews are throttled and can be suppressed when the caller is behind`() {
        feed(20) { speech() }
        val previews = model.decodedFrames.size
        assertTrue(previews in 1..3, "expected a few previews in two seconds but got $previews")
        repeat(20) {
            val chunk = speech()
            recognizer.accept(chunk, chunk.size)
            assertEquals(ShrotaResult.None, recognizer.step(allowPartial = false))
        }
        assertEquals(previews, model.decodedFrames.size)
    }

    @Test
    fun `stop finalizes the words spoken so far`() {
        feed(15) { speech() }
        assertEquals("शब्द", recognizer.finish().text)
        assertEquals("", recognizer.finish().text)
    }

    @Test
    fun `cancel discards buffered speech without decoding it`() {
        feed(5) { speech() }
        val decodes = model.decodedFrames.size
        recognizer.reset()
        assertEquals(decodes, model.decodedFrames.size)
        assertEquals("", recognizer.finish().text)
        assertEquals(decodes, model.decodedFrames.size)
    }

    @Test
    fun `a very short noise burst is not treated as speech`() {
        val click = ShortArray(CHUNK) { if (it < 640) 12000 else 0 }
        recognizer.accept(click, click.size)
        recognizer.step()
        val results = feed(12) { silence() }
        assertEquals(listOf("") , results.map { (it as ShrotaResult.Final).text })
        assertTrue(model.decodedFrames.isEmpty())
    }

    @Test
    fun `continuous speech is split so memory and decode size stay bounded`() {
        val maxFrames = ShrotaFeatures.frameCount(ShrotaRecognizerConfig().maxSegmentSamples + CHUNK)
        val results = feed(500) { speech() }
        val finals = results.filterIsInstance<ShrotaResult.Final>()
        assertTrue(finals.size >= 2, "50 s of speech should be split several times, got ${finals.size}")
        assertTrue(model.decodedFrames.all { it <= maxFrames })
    }

    @Test
    fun `two utterances separated by a pause produce two final segments in order`() {
        val results = feed(12) { speech() } + feed(10) { silence() } + feed(12) { speech() } + feed(10) { silence() }
        assertEquals(2, results.count { it is ShrotaResult.Final && it.text.isNotEmpty() })
    }

    @Test
    fun `speech in the very first block is detected and decoded from its first sample`() {
        // No silence at all before the speech: the user spoke the moment capture started.
        feed(10) { speech() }
        val result = recognizer.finish()
        assertEquals("शब्द", result.text)
        assertEquals(0, result.silenceBeforeMs)
        assertEquals(ShrotaFeatures.frameCount(10 * CHUNK), model.decodedFrames.last())
    }

    @Test
    fun `quiet speech far below the old fixed threshold is still recognized`() {
        // Peaks near -44 dBFS, RMS about -49 dBFS: a soft voice on a phone with a low microphone gain.
        feed(10) { silence() }
        feed(15) { speech(amplitude = 220) }
        val finals = feed(10) { silence() }.filterIsInstance<ShrotaResult.Final>()
        assertEquals(listOf("शब्द"), finals.map { it.text })
    }

    @Test
    fun `a whisper level voice 43 dB below normal is still recognized`() {
        // Peaks near -58 dBFS. The model understands speech this quiet, so the detector must too.
        feed(10) { silence() }
        feed(15) { speech(amplitude = 60) }
        val finals = feed(10) { silence() }.filterIsInstance<ShrotaResult.Final>()
        assertEquals(listOf("शब्द"), finals.map { it.text })
    }

    @Test
    fun `speech only a little louder than steady noise is kept whole and its end is found`() {
        val random = java.util.Random(11)
        val noise = { ShortArray(CHUNK) { (random.nextGaussian() * 1000).toInt().toShort() } }
        // Loud steady noise (-30 dBFS), then two seconds of speech about 5 dB above it.
        feed(30, noise)
        val decodesOnNoise = model.decodedFrames.size
        val results = feed(20) {
            val n = noise()
            val v = speech(amplitude = 4000)
            ShortArray(CHUNK) { (n[it] + v[it]).toShort() }
        } + feed(20, noise)
        val finals = results.filterIsInstance<ShrotaResult.Final>().filter { it.text.isNotEmpty() }
        assertEquals(1, finals.size, "the end of speech was not found in the noise")
        // The final decode saw all two seconds of speech, not just its loudest parts.
        val decodes = model.decodedFrames.drop(decodesOnNoise)
        assertTrue(decodes.max() >= ShrotaFeatures.frameCount(20 * CHUNK), "speech was cut: $decodes")
        assertEquals("", recognizer.finish().text)
    }

    @Test
    fun `steady background noise is not mistaken for endless speech`() {
        val random = java.util.Random(7)
        val noise = { ShortArray(CHUNK) { (random.nextGaussian() * 330).toInt().toShort() } }
        // Ten seconds of a fan-like noise at about -40 dBFS, starting abruptly.
        feed(100, noise)
        assertTrue(recognizer.samplesSinceSpeech >= 5L * RATE, "noise was still counted as speech")
        val decodesOnNoise = model.decodedFrames.size
        // Speech on top of the noise is found, and its end is found too.
        val spoken = feed(15) {
            val n = noise()
            val v = speech()
            ShortArray(CHUNK) { (n[it] + v[it]).toShort() }
        } + feed(12, noise)
        assertEquals(1, spoken.count { it is ShrotaResult.Final && it.text.isNotEmpty() })
        assertTrue(model.decodedFrames.size > decodesOnNoise)
    }

    @Test
    fun `the pause before a segment is reported and the first segment reports none`() {
        feed(3) { silence() }
        val first = (feed(12) { speech() } + feed(25) { silence() }).filterIsInstance<ShrotaResult.Final>().single()
        val second = (feed(12) { speech() } + feed(10) { silence() }).filterIsInstance<ShrotaResult.Final>().single()
        assertEquals(0, first.silenceBeforeMs)
        assertEquals(false, first.forcedSplit)
        assertTrue(abs(second.silenceBeforeMs - 2500) <= 40, "pause was 2.5 s, reported ${second.silenceBeforeMs} ms")
        assertEquals(false, second.forcedSplit)
    }

    @Test
    fun `a slow decode makes previews rarer instead of falling behind`() {
        var now = 0L
        val slowModel = object : ShrotaAcousticModel {
            var decodes = 0

            override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
                decodes++
                now += 1_000_000_000L // every decode takes one second
                return model.logProbs(features, frames)
            }

            override fun close() = Unit
        }
        val slow = ShrotaRecognizer(
            slowModel, ShrotaFeatures(FloatArray(80), FloatArray(80) { 1f }), tokenizer, ShrotaBoundaryRules.NONE,
            nanoTime = { now },
        )
        repeat(100) {
            val chunk = speech()
            slow.accept(chunk, chunk.size)
            slow.step()
        }
        // Ten seconds of speech: at one second per decode and a cost factor of three, a preview
        // is allowed every three seconds at most, where a fast model would have produced twelve.
        assertTrue(slowModel.decodes in 2..4, "got ${slowModel.decodes} previews")
    }

    @Test
    fun `the decoder is told what kind of text is asked for and what was said before`() {
        val requests = ArrayList<ShrotaDecodeRequest>()
        val listening = ShrotaRecognizer(
            model = FakeModel(),
            features = ShrotaFeatures(FloatArray(80), FloatArray(80) { 1f }),
            tokenizer = tokenizer,
            boundaryRules = ShrotaBoundaryRules.NONE,
            decoder = { request ->
                requests.add(request)
                if (request.isFinal) "शब्द ${requests.count { it.isFinal }}" else "शब्द"
            },
        )
        fun feedTo(chunks: Int, source: () -> ShortArray): List<ShrotaResult> = (0 until chunks).mapNotNull {
            val chunk = source()
            listening.accept(chunk, chunk.size)
            listening.step().takeIf { it != ShrotaResult.None }
        }
        val first = feedTo(20) { speech() } + feedTo(10) { silence() }
        assertTrue(first.any { it is ShrotaResult.Partial })
        assertEquals("शब्द 1", (first.last() as ShrotaResult.Final).text)
        assertTrue(requests.dropLast(1).all { !it.isFinal && !it.endsWithPause && it.previousText.isEmpty() })
        requests.last().let {
            assertTrue(it.isFinal && it.endsWithPause && !it.continuation)
            assertEquals("", it.previousText)
            assertEquals(0, it.silenceBeforeMs)
            assertEquals(it.logProbs.frames, it.frames)
        }
        // A second utterance after a long pause: the decoder gets the pause and the text before it.
        val seen = requests.size
        feedTo(20) { silence() }
        val second = feedTo(20) { speech() } + feedTo(10) { silence() }
        val final = second.last() as ShrotaResult.Final
        assertEquals("शब्द 2", final.text)
        for (request in requests.drop(seen)) {
            assertEquals("शब्द 1", request.previousText)
            assertEquals(final.silenceBeforeMs, request.silenceBeforeMs)
            assertTrue(!request.continuation)
        }
        assertTrue(final.silenceBeforeMs >= 2000)
        // Stop starts a new dictation: nothing is carried over.
        listening.finish()
        feedTo(15) { speech() }
        assertEquals("", requests.last().previousText)
    }

    @Test
    fun `a segment cut out of continuous speech is marked as going on`() {
        val requests = ArrayList<ShrotaDecodeRequest>()
        val listening = ShrotaRecognizer(
            model = FakeModel(),
            features = ShrotaFeatures(FloatArray(80), FloatArray(80) { 1f }),
            tokenizer = tokenizer,
            boundaryRules = ShrotaBoundaryRules.NONE,
            config = ShrotaRecognizerConfig(maxSegmentSamples = 4 * RATE),
            decoder = { request ->
                requests.add(request)
                "शब्द"
            },
        )
        var cuts = 0
        repeat(90) {
            val chunk = speech()
            listening.accept(chunk, chunk.size)
            val result = listening.step(allowPartial = false)
            if (result is ShrotaResult.Final) cuts++
        }
        assertTrue(cuts >= 1)
        // The cut segment itself did not end with a pause; what follows continues it with its text as context.
        assertTrue(requests.first().isFinal && !requests.first().endsWithPause && !requests.first().continuation)
        assertTrue(requests.drop(1).all { it.continuation && it.previousText == "शब्द" && it.silenceBeforeMs == 0 })
        val last = listening.finish()
        assertTrue(last.forcedSplit)
        assertTrue(requests.last().endsWithPause && requests.last().continuation)
    }
}

/**
 * Forced splits on real word positions. The fake model "hears" tone bursts: every burst is one
 * word, low tones are one word and high tones another, and the word is emitted where the burst
 * starts. Bursts alternate, so the transcript must alternate too. A word cut in half, lost or
 * written twice at a split breaks the alternation.
 */
class ShrotaForcedSplitTest {
    private companion object {
        const val RATE = ShrotaFeatures.SAMPLE_RATE
        const val LOW = 3
        const val HIGH = 4
        const val BURST = 200 * RATE / 1000
        const val GAP = 120 * RATE / 1000
    }

    private val tokenizer = ShrotaTokenizer(listOf("<blank>", "<unk>", "\u2581", "\u2581क", "\u2581ख"))

    private class ToneModel : ShrotaAcousticModel {
        var maxFrames = 0
        var decodedFrameTotal = 0L

        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            maxFrames = maxOf(maxFrames, frames)
            decodedFrameTotal += frames
            val out = frames / 4
            val data = FloatArray(out * 5) { -10f }
            var wasActive = false
            for (t in 0 until out) {
                var low = -100f
                var high = -100f
                for (f in t * 4 until t * 4 + 4) {
                    for (m in 0 until 20) low = maxOf(low, features[f * 80 + m])
                    for (m in 40 until 70) high = maxOf(high, features[f * 80 + m])
                }
                val active = maxOf(low, high) > -6f
                val token = if (active && !wasActive) (if (low > high) LOW else HIGH) else 0
                data[t * 5 + token] = -0.1f
                wasActive = active
            }
            return ShrotaLogProbs(data, out, 5)
        }

        override fun close() = Unit
    }

    /** [bursts] words with no pause long enough to end a segment. */
    private fun audio(bursts: Int): ShortArray {
        val out = ShortArray(bursts * (BURST + GAP))
        for (b in 0 until bursts) {
            val hz = if (b % 2 == 0) 300.0 else 3000.0
            val start = b * (BURST + GAP)
            for (i in 0 until BURST) out[start + i] = (9000 * sin(2.0 * PI * hz * i / RATE)).toInt().toShort()
        }
        return out
    }

    private fun run(config: ShrotaRecognizerConfig, bursts: Int, model: ToneModel): List<ShrotaResult.Final> {
        val recognizer = ShrotaRecognizer(
            model, ShrotaFeatures(FloatArray(80), FloatArray(80) { 1f }), tokenizer, ShrotaBoundaryRules.NONE, config,
        )
        val pcm = audio(bursts)
        val finals = ArrayList<ShrotaResult.Final>()
        var offset = 0
        while (offset < pcm.size) {
            val n = minOf(ShrotaRecognizer.CAPTURE_CHUNK, pcm.size - offset)
            recognizer.accept(pcm.copyOfRange(offset, offset + n), n)
            offset += n
            (recognizer.step(allowPartial = false) as? ShrotaResult.Final)?.let { finals.add(it) }
        }
        finals.add(recognizer.finish())
        return finals.filter { it.text.isNotEmpty() }
    }

    private fun expected(bursts: Int): String = (0 until bursts).joinToString(" ") { if (it % 2 == 0) "क" else "ख" }

    @Test
    fun `every word of a long unbroken utterance is written exactly once`() {
        val model = ToneModel()
        val bursts = 150 // 48 seconds without a pause
        val finals = run(ShrotaRecognizerConfig(), bursts, model)
        assertTrue(finals.size >= 3, "expected several forced splits, got ${finals.size} segments")
        assertEquals(expected(bursts), finals.joinToString(" ") { it.text })
        assertEquals(false, finals.first().forcedSplit)
        assertTrue(finals.drop(1).all { it.forcedSplit && it.silenceBeforeMs == 0 })
    }

    @Test
    fun `splits stay exact for other segment lengths`() {
        for (seconds in listOf(5, 8, 13)) {
            val bursts = 120
            val config = ShrotaRecognizerConfig(maxSegmentSamples = seconds * RATE, splitSearchSamples = 3 * RATE)
            val finals = run(config, bursts, ToneModel())
            assertEquals(expected(bursts), finals.joinToString(" ") { it.text }, "segment length $seconds s")
        }
    }

    @Test
    fun `no audio is decoded into text twice and segments stay bounded`() {
        val model = ToneModel()
        val bursts = 150
        val config = ShrotaRecognizerConfig()
        run(config, bursts, model)
        val audioFrames = ShrotaFeatures.frameCount(bursts * (BURST + GAP))
        // Without previews each stretch of audio is decoded once for its own segment, plus once
        // more for the part behind a cut (it is decoded again as the start of the next segment).
        assertTrue(model.decodedFrameTotal < 2L * audioFrames, "decoded ${model.decodedFrameTotal} of $audioFrames")
        val longest = config.maxSegmentSamples + ShrotaRecognizer.CAPTURE_CHUNK
        assertTrue(model.maxFrames <= ShrotaFeatures.frameCount(longest))
    }

    @Test
    fun `a short last word after a split is not dropped`() {
        // One word arrives just after the split and then the speaker stops.
        val config = ShrotaRecognizerConfig(maxSegmentSamples = 5 * RATE, splitSearchSamples = 3 * RATE)
        val bursts = 17 // 5.44 s: the split leaves one or two words for the last segment
        val finals = run(config, bursts, ToneModel())
        assertEquals(expected(bursts), finals.joinToString(" ") { it.text })
    }
}

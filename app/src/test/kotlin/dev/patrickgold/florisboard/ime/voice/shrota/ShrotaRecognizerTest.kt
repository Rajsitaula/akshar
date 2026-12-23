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

    private fun speech(): ShortArray = ShortArray(CHUNK) {
        (9000 * sin(2.0 * PI * 300.0 * phase++ / RATE)).toInt().toShort()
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
        assertEquals(ShrotaResult.Final(""), recognizer.finish())
        assertTrue(model.decodedFrames.isEmpty())
        assertTrue(recognizer.samplesSinceSpeech >= 9L * RATE)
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
        assertEquals(ShrotaResult.Final(""), recognizer.finish())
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
        assertEquals(ShrotaResult.Final("शब्द"), recognizer.finish())
        assertEquals(ShrotaResult.Final(""), recognizer.finish())
    }

    @Test
    fun `cancel discards buffered speech without decoding it`() {
        feed(5) { speech() }
        val decodes = model.decodedFrames.size
        recognizer.reset()
        assertEquals(decodes, model.decodedFrames.size)
        assertEquals(ShrotaResult.Final(""), recognizer.finish())
        assertEquals(decodes, model.decodedFrames.size)
    }

    @Test
    fun `a very short noise burst is not treated as speech`() {
        val click = ShortArray(CHUNK) { if (it < 640) 12000 else 0 }
        recognizer.accept(click, click.size)
        recognizer.step()
        val results = feed(12) { silence() }
        assertEquals(listOf<ShrotaResult>(ShrotaResult.Final("")), results)
        assertTrue(model.decodedFrames.isEmpty())
    }

    @Test
    fun `continuous speech is split so memory and decode size stay bounded`() {
        val maxFrames = ShrotaFeatures.frameCount(ShrotaRecognizerConfig().maxSegmentSamples + CHUNK)
        val results = feed(400) { speech() }
        val finals = results.filterIsInstance<ShrotaResult.Final>()
        assertTrue(finals.size >= 3, "40 s of speech should be split several times, got ${finals.size}")
        assertTrue(finals.all { it.text == "शब्द" })
        assertTrue(model.decodedFrames.all { it <= maxFrames })
    }

    @Test
    fun `two utterances separated by a pause produce two final segments in order`() {
        val results = feed(12) { speech() } + feed(10) { silence() } + feed(12) { speech() } + feed(10) { silence() }
        assertEquals(2, results.count { it is ShrotaResult.Final && it.text.isNotEmpty() })
    }
}

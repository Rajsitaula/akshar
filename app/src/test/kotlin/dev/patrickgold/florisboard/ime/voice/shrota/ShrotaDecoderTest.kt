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

import org.akshar.linguistics.NepaliCoreLexicon
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShrotaDecoderTest {
    private companion object {
        const val K = 3 // ▁क
        const val M = 4
        const val L = 5
        const val CHA = 6 // ▁छ
        const val I = 7 // vowel sign i
        const val VIRAMA = 8
        const val Y = 9
    }

    private val tokenizer = ShrotaTokenizer(
        listOf("<blank>", "<unk>", "\u2581", "\u2581क", "म", "ल", "\u2581छ", "ि", "्", "य"),
    )

    /** One frame per map: piece id to probability. Everything else shares what is left. */
    private fun logProbs(vararg frames: Map<Int, Double>): ShrotaLogProbs {
        val vocab = tokenizer.size
        val data = FloatArray(frames.size * vocab)
        for ((t, frame) in frames.withIndex()) {
            val rest = (1.0 - frame.values.sum()).coerceAtLeast(1e-6) / (vocab - frame.size)
            for (v in 0 until vocab) data[t * vocab + v] = ln(frame[v] ?: rest).toFloat()
        }
        return ShrotaLogProbs(data, frames.size, vocab)
    }

    private val blank = mapOf(0 to 0.98)
    private val kamal = ShrotaLexicon { it == "कमल" }

    private fun decoder(lexicon: ShrotaLexicon?, config: ShrotaDecoderConfig = ShrotaDecoderConfig()) =
        ShrotaLexiconDecoder(tokenizer, lexicon, config)

    @Test
    fun `without a lexicon clear audio decodes exactly as greedy does`() {
        val clear = logProbs(
            mapOf(K to 0.97), blank, mapOf(M to 0.97), mapOf(M to 0.97), blank, mapOf(L to 0.97), mapOf(CHA to 0.97),
        )
        assertEquals(tokenizer.greedyText(clear), decoder(null).decode(clear))
        assertEquals("कमल छ", decoder(null).decode(clear))
    }

    @Test
    fun `a known word wins when the audio barely prefers a non-word`() {
        // Second letter: 55 percent for one consonant, 43 percent for the other.
        val close = logProbs(mapOf(K to 0.97), blank, mapOf(L to 0.55, M to 0.43), blank, mapOf(L to 0.97))
        assertEquals("कलल", tokenizer.greedyText(close))
        assertEquals("कलल", decoder(null).decode(close))
        assertEquals("कमल", decoder(kamal).decode(close))
    }

    @Test
    fun `a word the lexicon favours less gets only its share of the bonus`() {
        val close = logProbs(mapOf(K to 0.97), blank, mapOf(L to 0.55, M to 0.43), blank, mapOf(L to 0.97))
        fun shared(share: Float) = object : ShrotaLexicon {
            override fun contains(word: String) = word == "कमल"
            override fun bonusShare(word: String) = if (contains(word)) share else 0f
        }
        assertEquals("कमल", decoder(shared(1f)).decode(close))
        // 0.4 of the bonus is 0.18 for three letters, less than what the audio prefers by: ln(0.55 / 0.43) = 0.25.
        assertEquals("कलल", decoder(shared(0.4f)).decode(close))
        assertEquals("कलल", decoder(shared(0f)).decode(close))
    }

    @Test
    fun `a known word never overrides clear audio`() {
        val clear = logProbs(mapOf(K to 0.97), blank, mapOf(L to 0.93, M to 0.05), blank, mapOf(L to 0.97))
        assertEquals("कलल", decoder(kamal).decode(clear))
    }

    @Test
    fun `an impossible vowel sign before a virama is dropped when a valid reading is close`() {
        val frames = logProbs(mapOf(K to 0.97), mapOf(I to 0.55, 0 to 0.43), mapOf(VIRAMA to 0.97), mapOf(Y to 0.97))
        assertEquals("कि्य", tokenizer.greedyText(frames))
        assertEquals("क्य", decoder(null).decode(frames))
        // With the penalty switched off the decoder is plain beam search and keeps the best path.
        assertEquals("कि्य", decoder(null, ShrotaDecoderConfig(illFormedPenalty = 0f)).decode(frames))
    }

    @Test
    fun `clear audio is written even when it is not well formed`() {
        val frames = logProbs(mapOf(K to 0.97), mapOf(I to 0.97), mapOf(VIRAMA to 0.97), mapOf(Y to 0.97))
        assertEquals("कि्य", decoder(null).decode(frames))
    }

    @Test
    fun `ill formed sequences are counted and valid Nepali is not flagged`() {
        assertEquals(1, ShrotaLexiconDecoder.illFormedCount("कि्य"))
        assertEquals(1, ShrotaLexiconDecoder.illFormedCount("जस्तैै"))
        assertEquals(1, ShrotaLexiconDecoder.illFormedCount("ाम"))
        assertEquals(2, ShrotaLexiconDecoder.illFormedCount("्ँ"))
        val validWords = listOf(
            "कार्य", "हुन्", "गर्\u200Dयो", "सँग", "दुःख", "अँध्यारो", "hello", "२०८२", "हिमशृङ्खला", "",
        )
        for (valid in validWords) {
            assertEquals(0, ShrotaLexiconDecoder.illFormedCount(valid), valid)
        }
    }

    @Test
    fun `a frame range decodes like the same frames on their own`() {
        val whole = logProbs(
            mapOf(K to 0.97), blank, mapOf(M to 0.97), blank, mapOf(L to 0.97), mapOf(CHA to 0.97), blank,
        )
        val tail = logProbs(mapOf(L to 0.97), mapOf(CHA to 0.97), blank)
        assertEquals(decoder(null).decode(tail), decoder(null).decode(whole, 4, 7))
        assertEquals("कम", decoder(null).decode(whole, 0, 4))
        assertEquals("", decoder(null).decode(whole, 3, 3))
        assertEquals(tokenizer.greedyText(tail), tokenizer.greedyText(whole, 4, 7))
    }

    @Test
    fun `one decoder gives the same answer when it is reused`() {
        val close = logProbs(mapOf(K to 0.97), blank, mapOf(L to 0.55, M to 0.43), blank, mapOf(L to 0.97))
        val clear = logProbs(mapOf(K to 0.97), blank, mapOf(M to 0.97), blank, mapOf(L to 0.97), mapOf(CHA to 0.97))
        val reused = decoder(kamal)
        repeat(3) {
            assertEquals("कमल", reused.decode(close))
            assertEquals("कमल छ", reused.decode(clear))
        }
    }

    @Test
    fun `greedy alignment reports the frame where each piece first appears`() {
        val frames = logProbs(
            blank, mapOf(K to 0.97), mapOf(K to 0.97), blank, mapOf(M to 0.97), blank, blank, mapOf(CHA to 0.97),
        )
        val ids = IntArray(frames.frames)
        val at = IntArray(frames.frames)
        val count = tokenizer.greedyAlignment(frames, ids, at)
        assertEquals(3, count)
        assertContentEquals(intArrayOf(K, M, CHA), ids.copyOf(count))
        assertContentEquals(intArrayOf(1, 4, 7), at.copyOf(count))
        assertTrue(tokenizer.startsWord(K) && tokenizer.startsWord(CHA) && !tokenizer.startsWord(M))
        assertEquals("क", tokenizer.bareText(K))
    }

    @Test
    fun `the dictionary adapter knows listed words and regular inflections only`() {
        val lexicon = ShrotaCoreLexicon { NepaliCoreLexicon.default() }
        assertTrue(lexicon.contains("नेपाल"))
        assertTrue(lexicon.contains("नेपालको"))
        assertFalse(lexicon.contains("नपलक"))
        assertFalse(lexicon.contains("कि्य"))
        assertFalse(lexicon.contains(""))
    }
}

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

import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals

/** The two number settings of the decoder: what each does alone, and that neither overrides clear audio. */
class ShrotaNumberDecoderTest {
    private companion object {
        const val E = 3 // ▁ए
        const val GHAR = 4 // घार
        const val ONE = 5 // १
        const val PACHA = 6 // ▁पचा
        const val SA = 7 // स
        const val ZERO = 8 // ०
        const val TWENTY = 9 // ▁२०
        const val MA = 10 // मा
        const val M = 11 // म
        const val K = 12 // क
    }

    private val tokenizer = ShrotaTokenizer(
        listOf(
            "<blank>", "<unk>", "\u2581", "\u2581ए", "घार", "१", "\u2581पचा", "स", "०", "\u2581२०", "मा", "म", "क",
        ),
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

    private fun decode(frames: ShrotaLogProbs, config: ShrotaDecoderConfig = ShrotaDecoderConfig()) =
        ShrotaLexiconDecoder(tokenizer, null, config).decode(frames)

    // The audio prefers the digit by ln(0.55 / 0.43) = 0.25.
    private val elevenHalfInDigits = logProbs(mapOf(E to 0.97), mapOf(ONE to 0.55, GHAR to 0.43))
    private val fiftyHalfInDigits = logProbs(mapOf(PACHA to 0.97), mapOf(ZERO to 0.55, SA to 0.43))

    private fun settings(numberWordBonus: Float = 0f, mixedDigitPenalty: Float = 0f) =
        ShrotaDecoderConfig(numberWordBonus = numberWordBonus, mixedDigitPenalty = mixedDigitPenalty)

    @Test
    fun `the shipped values are the measured ones and off means plain decoding`() {
        assertEquals(0.4f, ShrotaDecoderConfig().numberWordBonus)
        assertEquals(4f, ShrotaDecoderConfig().mixedDigitPenalty)
        // Measured with a language model: any bonus costs words on one FLEURS dev half, so off there.
        assertEquals(0f, ShrotaDecoderConfig.LANGUAGE_MODEL.numberWordBonus)
        assertEquals(0f, ShrotaDecoderConfig.LANGUAGE_MODEL.mixedDigitPenalty)
        assertEquals("ए१", decode(elevenHalfInDigits, settings()))
        assertEquals("पचा०", decode(fiftyHalfInDigits, settings()))
        assertEquals("एघार", decode(elevenHalfInDigits))
        assertEquals("पचास", decode(fiftyHalfInDigits))
    }

    @Test
    fun `a digit glued to letters loses to a close reading without it`() {
        assertEquals("एघार", decode(elevenHalfInDigits, settings(mixedDigitPenalty = 1f)))
        assertEquals("पचास", decode(fiftyHalfInDigits, settings(mixedDigitPenalty = 1f)))
    }

    @Test
    fun `a number word gets its bonus without a lexicon`() {
        // Four characters at 0.1 each are more than the 0.25 the audio prefers the digit by.
        assertEquals("पचास", decode(fiftyHalfInDigits, settings(numberWordBonus = 0.1f)))
        assertEquals("एघार", decode(elevenHalfInDigits, settings(numberWordBonus = 0.1f)))
        // Too small a bonus changes nothing.
        assertEquals("पचा०", decode(fiftyHalfInDigits, settings(numberWordBonus = 0.02f)))
    }

    @Test
    fun `neither setting overrides clear audio`() {
        val clear = logProbs(mapOf(E to 0.97), mapOf(ONE to 0.97, GHAR to 0.01))
        assertEquals("ए१", decode(clear, settings(numberWordBonus = 0.1f, mixedDigitPenalty = 1f)))
        // The shipped values are scores too, not a ban: when the audio leaves no other reading in reach,
        // the mixed form is written.
        val only = logProbs(mapOf(E to 0.97), mapOf(ONE to 0.9995))
        assertEquals("ए१", decode(only))
    }

    @Test
    fun `digits with an ending Nepali writes after them are not penalized`() {
        // `२०मा` is preferred by the audio by 0.25 over `२०म`; the penalty must not turn that round.
        val yearIn = logProbs(mapOf(TWENTY to 0.97), mapOf(MA to 0.55, M to 0.43))
        assertEquals("२०मा", decode(yearIn, settings(mixedDigitPenalty = 1f)))
        // The other way round the penalty does decide: `२०म` is not a way to write anything.
        val unclear = logProbs(mapOf(TWENTY to 0.97), mapOf(M to 0.55, MA to 0.43))
        assertEquals("२०म", decode(unclear, settings()))
        assertEquals("२०मा", decode(unclear, settings(mixedDigitPenalty = 1f)))
    }

    @Test
    fun `a number that another number comes close to is left as the plain decoder wrote it`() {
        // Plain decoding writes `ए१`. With the number settings `एघार` (11) wins, and `एक` (1) is the next
        // number: ln(0.30 / 0.24) of audio and two characters of bonus behind, 1.02 in all.
        val unsure = logProbs(mapOf(E to 0.97), mapOf(ONE to 0.45, GHAR to 0.30, K to 0.24))
        assertEquals("ए१", decode(unsure, settings()))
        assertEquals("एघार", decode(unsure))
        assertEquals("एघार", decode(unsure, ShrotaDecoderConfig(numberRivalMargin = 0.5f)))
        assertEquals("ए१", decode(unsure, ShrotaDecoderConfig(numberRivalMargin = 2f)))
        // When the audio decides between the two numbers the number is written.
        val sure = logProbs(mapOf(E to 0.97), mapOf(ONE to 0.45, GHAR to 0.50, K to 0.03))
        assertEquals("एघार", decode(sure, ShrotaDecoderConfig(numberRivalMargin = 2f)))
        // A reading that is no number is not a rival: without `एक` in reach nothing is contested.
        assertEquals("एघार", decode(elevenHalfInDigits, ShrotaDecoderConfig(numberRivalMargin = 2f)))
    }

    @Test
    fun `the rival test is off by default and does nothing without the number settings`() {
        assertEquals(0f, ShrotaDecoderConfig().numberRivalMargin)
        assertEquals(0f, ShrotaDecoderConfig.LANGUAGE_MODEL.numberRivalMargin)
        val unsure = logProbs(mapOf(E to 0.97), mapOf(ONE to 0.45, GHAR to 0.30, K to 0.24))
        val plain = ShrotaDecoderConfig(numberWordBonus = 0f, mixedDigitPenalty = 0f, numberRivalMargin = 2f)
        assertEquals("ए१", decode(unsure, plain))
        // One decoder gives the same answers when it is used again.
        val decoder = ShrotaLexiconDecoder(tokenizer, null, ShrotaDecoderConfig(numberRivalMargin = 2f))
        assertEquals("ए१", decoder.decode(unsure))
        assertEquals("एघार", decoder.decode(elevenHalfInDigits))
        assertEquals("ए१", decoder.decode(unsure))
    }
}

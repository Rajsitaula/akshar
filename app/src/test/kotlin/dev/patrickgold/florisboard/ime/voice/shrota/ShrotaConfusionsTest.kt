/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShrotaConfusionsTest {
    private companion object {
        const val K = 3 // ▁क
        const val SHORT_I = 4
        const val LONG_I = 5
        const val N = 6
        const val WORD_N = 7 // ▁न
    }

    private val tokenizer = ShrotaTokenizer(
        listOf("<blank>", "<unk>", "\u2581", "\u2581क", "ि", "ी", "न", "\u2581न"),
    )
    private val pass = ShrotaConfusionPass(tokenizer)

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

    /** The vowel is undecided: 55 percent short, 43 percent long. */
    private val undecidedVowel = logProbs(
        mapOf(K to 0.97), blank, mapOf(SHORT_I to 0.55, LONG_I to 0.43), blank, mapOf(N to 0.97),
    )
    private val clearVowel = logProbs(
        mapOf(K to 0.97), blank, mapOf(SHORT_I to 0.99, LONG_I to 0.002), blank, mapOf(N to 0.97),
    )

    /** The second piece starts a new word with 50 percent and continues the first with 47 percent. */
    private val undecidedSpace = logProbs(mapOf(K to 0.97), blank, mapOf(WORD_N to 0.5, N to 0.47), blank)

    /** Knows the words of [known] and gives each of them [bonus]. No language model. */
    private class Words(private val known: Set<String>, private val bonus: Float) : ShrotaWordScorer {
        override fun isKnown(word: String) = word in known
        override fun lexical(word: String) = if (word in known) bonus else 0f
        override fun start(context: String) = 0L
        override fun wordScore(state: Long, word: String) = 0f
        override fun next(state: Long, word: String) = state
    }

    private fun improve(
        text: String,
        frames: ShrotaLogProbs,
        kinds: Int,
        scorer: ShrotaWordScorer,
        margin: Float = 0f,
    ) = pass.improve(text, frames, 0, frames.frames, kinds, margin, scorer, "")

    @Test
    fun `every kind gives the spellings one sound away and nothing else`() {
        assertEquals(listOf("कीन"), ShrotaConfusions.neighbours("किन", ShrotaConfusions.VOWEL_LENGTH))
        assertEquals(listOf("चरण"), ShrotaConfusions.neighbours("चरन", ShrotaConfusions.DENTAL_RETROFLEX_NASAL))
        assertEquals(listOf("वन"), ShrotaConfusions.neighbours("बन", ShrotaConfusions.BA_VA))
        assertEquals(listOf("खर"), ShrotaConfusions.neighbours("कर", ShrotaConfusions.ASPIRATION))
        assertEquals(
            setOf("सेष", "षेष", "शेस", "शेश"), ShrotaConfusions.neighbours("शेष", ShrotaConfusions.SIBILANT).toSet(),
        )
        val nasal = ShrotaConfusions.neighbours("गंगा", ShrotaConfusions.NASAL_SPELLING)
        assertEquals(setOf("गँगा", "गङ्गा"), nasal.toSet())
        assertTrue("गंगा" in ShrotaConfusions.neighbours("गङ्गा", ShrotaConfusions.NASAL_SPELLING))
        assertTrue(ShrotaConfusions.neighbours("शेष", 0).isEmpty())
        assertTrue(ShrotaConfusions.neighbours("गंगा", ShrotaConfusions.SIBILANT).isEmpty())
        // Latin text and digits have no neighbours.
        assertTrue(ShrotaConfusions.neighbours("wifi", ShrotaConfusions.ALL).isEmpty())
    }

    @Test
    fun `words are written with the longest pieces`() {
        assertContentEquals(intArrayOf(K, SHORT_I, N), pass.encode("किन"))
        assertContentEquals(intArrayOf(WORD_N, SHORT_I), pass.encode("नि"))
        // No piece starts a word with this sign: the bare word start piece does.
        assertContentEquals(intArrayOf(2, SHORT_I, N), pass.encode("िन"))
        assertNull(pass.encode("x"))
    }

    @Test
    fun `a known neighbour replaces an unknown word only when the audio is nearly as good for it`() {
        val scorer = Words(setOf("कीन"), bonus = 0.45f)
        // ln(0.43 / 0.55) = -0.25 for the audio, +0.45 for the known word.
        assertEquals("कीन", improve("किन", undecidedVowel, ShrotaConfusions.VOWEL_LENGTH, scorer))
        assertEquals("किन", improve("किन", undecidedVowel, ShrotaConfusions.VOWEL_LENGTH, scorer, margin = 0.5f))
        assertEquals("किन", improve("किन", undecidedVowel, ShrotaConfusions.SIBILANT, scorer))
        assertEquals("किन", improve("किन", clearVowel, ShrotaConfusions.VOWEL_LENGTH, scorer))
        // A neighbour nobody knows is never proposed, whatever the audio says.
        assertEquals("किन", improve("किन", undecidedVowel, ShrotaConfusions.ALL, Words(emptySet(), 0.45f)))
    }

    @Test
    fun `two words become one and one becomes two when the lexicon and the audio agree`() {
        val joined = Words(setOf("कन"), bonus = 0.3f)
        assertEquals("कन", improve("क न", undecidedSpace, ShrotaConfusions.MERGE, joined))
        assertEquals("क न", improve("क न", undecidedSpace, ShrotaConfusions.SPLIT, joined))
        val apart = Words(setOf("क", "न"), bonus = 0.3f)
        assertEquals("क न", improve("कन", undecidedSpace, ShrotaConfusions.SPLIT, apart))
        assertEquals("कन", improve("कन", undecidedSpace, ShrotaConfusions.MERGE, apart))
    }

    @Test
    fun `text that cannot be aligned is returned as it is`() {
        val scorer = Words(setOf("कीन"), bonus = 5f)
        assertEquals("x", improve("x", undecidedVowel, ShrotaConfusions.ALL, scorer))
        assertEquals("", improve("", undecidedVowel, ShrotaConfusions.ALL, scorer))
        // More pieces than frames.
        val short = logProbs(mapOf(K to 0.97))
        assertEquals("किन", improve("किन", short, ShrotaConfusions.ALL, scorer))
    }

    @Test
    fun `the decoder runs the pass on final text only and only when it is switched on`() {
        val lexicon = ShrotaLexicon { it == "कीन" }
        val narrow = ShrotaDecoderConfig(beamWidth = 1)
        // One beam follows the likelier vowel and never sees the known word.
        assertEquals("किन", ShrotaLexiconDecoder(tokenizer, lexicon, narrow).decode(undecidedVowel))
        val withPass = ShrotaLexiconDecoder(
            tokenizer, lexicon, narrow.copy(confusionKinds = ShrotaConfusions.VOWEL_LENGTH),
        )
        assertEquals("कीन", withPass.decode(undecidedVowel))
        assertEquals("किन", withPass.decode(clearVowel))
        val preview = ShrotaDecodeRequest(undecidedVowel, undecidedVowel.frames, isFinal = false)
        assertEquals("किन", withPass.decode(preview))
    }
}

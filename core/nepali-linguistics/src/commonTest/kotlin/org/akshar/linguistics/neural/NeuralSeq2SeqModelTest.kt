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

package org.akshar.linguistics.neural

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NeuralSeq2SeqModelTest {
    private fun model(incremental: Boolean, maxSource: Int = 34, reverse: Boolean = false): NeuralSeq2SeqModel =
        NeuralSeq2SeqModel(StandInSeq2SeqRuntime(incremental), StandInSeq2SeqRuntime.VOCABULARY, maxSource, reverse)

    private fun close(a: Double, b: Double) = assertTrue(abs(a - b) < 1e-4, "$a is not $b")

    @Test
    fun vocabularyIsReadFromItsFile() {
        val v = Seq2SeqVocabulary.parse("""{"src": ["<pad>", "<ne>", "a"], "tgt": ["<pad>", "<bos>", "<eos>", "अ"]}""")
        assertEquals(1, v.sourceId("<ne>"))
        assertEquals(3, v.targetId("अ"))
        assertEquals(null, v.targetId("ॐ"))
        assertTrue(v.lowercaseOnly)
    }

    @Test
    fun typedLettersAreLowercasedUnknownOnesDroppedAndTheInputCut() {
        val m = model(incremental = false, maxSource = 5)
        // tag, then k a t h; the digit and the apostrophe are not in the table, the rest is cut
        assertContentEquals(longArrayOf(1, 13, 3, 22, 10), m.sourceIds("Ka9T'hmandu"))
    }

    @Test
    fun beamFindsThePreferredSpellingWithItsScore() {
        for (incremental in listOf(false, true)) {
            val word = model(incremental).open("namaste")
            val found = word.beam(5)
            word.close()
            assertEquals(StandInSeq2SeqRuntime.bestSpelling("namaste"), found.first().text)
            close(StandInSeq2SeqRuntime.bestScore(7), found.first().logProbability)
            assertTrue(found.size in 2..5)
            assertEquals(found.size, found.map { it.text }.toSet().size)
            assertEquals(found.map { it.logProbability }.sortedDescending(), found.map { it.logProbability })
        }
    }

    @Test
    fun bothDecoderLayoutsGiveTheSameCandidates() {
        for (roman in listOf("a", "ma", "kathmandu", "pradhanmantri", "zzzz")) {
            for (width in listOf(1, 3, 5, 8)) {
                val whole = model(incremental = false).open(roman).let { w -> w.beam(width).also { w.close() } }
                val cached = model(incremental = true).open(roman).let { w -> w.beam(width).also { w.close() } }
                assertEquals(whole.map { it.text }, cached.map { it.text }, "$roman width $width")
                for (i in whole.indices) close(whole[i].logProbability, cached[i].logProbability)
            }
        }
    }

    @Test
    fun scoringASpellingGivesWhatTheBeamGaveIt() {
        for (incremental in listOf(false, true)) {
            val word = model(incremental).open("pokhara")
            val found = word.beam(5)
            val scores = word.score(found.map { it.text })
            word.close()
            for (i in found.indices) close(found[i].logProbability, scores[i])
        }
    }

    @Test
    fun aSpellingTheModelCannotWriteIsUnscorableAndDoesNotDisturbTheOthers() {
        val word = model(incremental = true).open("ma")
        val good = StandInSeq2SeqRuntime.bestSpelling("ma")
        val scores = word.score(listOf("ॐ", good, "क".repeat(33), ""))
        word.close()
        assertEquals(NeuralSeq2SeqModel.UNSCORABLE, scores[0])
        close(StandInSeq2SeqRuntime.bestScore(2), scores[1])
        assertEquals(NeuralSeq2SeqModel.UNSCORABLE, scores[2])
        assertTrue(scores[3] > NeuralSeq2SeqModel.UNSCORABLE, "the empty spelling has a score")
    }

    @Test
    fun aSpellingIsScoredOncePerTypedWord() {
        val runtime = StandInSeq2SeqRuntime(incremental = false)
        val m = NeuralSeq2SeqModel(runtime, StandInSeq2SeqRuntime.VOCABULARY, 34)
        val word = m.open("ma")
        val first = word.score(listOf("मा", "म"))
        assertEquals(1, runtime.decodeCalls)
        assertEquals(2, runtime.lastRows)
        val again = word.score(listOf("म", "मा", "मम"))
        assertEquals(2, runtime.decodeCalls)
        assertEquals(1, runtime.lastRows, "only the new spelling is sent to the decoder")
        assertEquals(first[0], again[1])
        assertEquals(first[1], again[0])
        word.close()
        // the same typed word asked again later still remembers; another typed word does not share scores
        val later = m.open("ma")
        later.score(listOf("मा"))
        later.close()
        assertEquals(2, runtime.decodeCalls)
        val other = m.open("na")
        other.score(listOf("मा"))
        other.close()
        assertEquals(3, runtime.decodeCalls)
        m.clearScores()
        val cleared = m.open("ma")
        cleared.score(listOf("मा"))
        cleared.close()
        assertEquals(4, runtime.decodeCalls)
    }

    @Test
    fun aStoppedRequestGivesNothingAndRemembersNothing() {
        val runtime = StandInSeq2SeqRuntime(incremental = true)
        val m = NeuralSeq2SeqModel(runtime, StandInSeq2SeqRuntime.VOCABULARY, 34)
        var stop = true
        val word = m.open("nepal") { stop }
        assertTrue(word.beam(5).isEmpty())
        assertTrue(word.score(listOf("नल")).all { it == NeuralSeq2SeqModel.UNSCORABLE })
        assertEquals(0, runtime.decodeCalls)
        stop = false
        assertFalse(word.beam(5).isEmpty())
        assertTrue(word.score(listOf("नल"))[0] > NeuralSeq2SeqModel.UNSCORABLE, "the stopped call left no score behind")
        word.close()
        assertEquals(0, runtime.openEncodings)
        assertEquals(0, runtime.openStates)
    }

    @Test
    fun aBackwardsModelIsReadAndScoredBackwards() {
        val word = model(incremental = true, reverse = true).open("kam")
        val found = word.beam(3)
        val expected = StandInSeq2SeqRuntime.bestSpelling("kam").reversed()
        assertEquals(expected, found.first().text)
        close(found.first().logProbability, word.score(listOf(expected))[0])
        word.close()
    }

    @Test
    fun everyEncodingAndDecoderStateIsReleased() {
        for (incremental in listOf(false, true)) {
            val runtime = StandInSeq2SeqRuntime(incremental)
            val m = NeuralSeq2SeqModel(runtime, StandInSeq2SeqRuntime.VOCABULARY, 34)
            val word = m.open("biratnagar")
            word.beam(5)
            word.score(listOf("क"))
            word.close()
            assertEquals(0, runtime.openEncodings)
            assertEquals(0, runtime.openStates)
        }
    }
}

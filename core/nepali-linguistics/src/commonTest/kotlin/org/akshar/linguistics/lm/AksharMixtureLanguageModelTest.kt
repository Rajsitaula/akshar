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

package org.akshar.linguistics.lm

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AksharMixtureLanguageModelTest {
    private val first = Fixture(seed = 11, order = 3, wordCount = 40, layout = 1, probBits = 8, bowBits = 8)
    private val second = Fixture(seed = 12, order = 4, wordCount = 70, layout = 2, probBits = 16, bowBits = 8)
    private val weights = floatArrayOf(3f, 1f)
    private val mixture = AksharMixtureLanguageModel.of(listOf(first.model, second.model), weights)
    private val parts = listOf(first.model, second.model)

    private fun withWeight(fixture: Fixture, section: ByteArray): ByteArray {
        val unigrams = fixture.ngrams.filter { it.ids.size == 1 }.sortedBy { it.ids[0] }.map { it.logProb }
        return AklmTestWriter.file(
            AklmTestWriter.vocabulary(fixture.keys, fixture.forms),
            AklmTestWriter.table(fixture.ngrams, fixture.order, fixture.size, fixture.layout, 8, 8),
            AklmTestWriter.topUnigrams(unigrams, 12),
            null,
            0,
            fixture.size,
            fixture.layout,
            fixture.order,
            "{}",
            listOf("MIXW" to section),
        )
    }

    private fun floatBytes(value: Float): ByteArray = AklmTestWriter.Bytes().int(value.toRawBits()).toByteArray()

    /** The mixture probability computed from the single models and the words as text. */
    private fun expected(history: List<String>, word: String?, share: FloatArray = floatArrayOf(0.75f, 0.25f)): Double {
        var total = 0.0
        for ((index, model) in parts.withIndex()) {
            var state = model.startState
            for (previous in history) state = model.nextState(state, model.wordId(previous))
            val score = when (word) {
                null -> model.logProbEnd(state)
                else -> {
                    val id = model.wordId(word)
                    if (id == NepaliLanguageModel.UNKNOWN) {
                        model.unknownWordLogProb(state, word)
                    } else {
                        model.logProb(state, id)
                    }
                }
            }
            total += share[index] * exp(score.toDouble())
        }
        return ln(total)
    }

    private fun stateAfter(model: NepaliLanguageModel, history: List<String>): Long {
        var state = model.startState
        for (word in history) state = model.nextState(state, model.wordId(word))
        return state
    }

    private fun randomHistories(count: Int): List<List<String>> {
        val random = Random(5)
        val words = (first.keys + second.keys).distinct()
        return List(count) { List(random.nextInt(5)) { words[random.nextInt(words.size)] } }
    }

    @Test
    fun vocabularyIsTheSortedUnionWithoutDuplicates() {
        val union = (first.keys + second.keys).distinct().sorted()
        assertEquals(union.size + 5, mixture.vocabularySize)
        assertEquals(4, mixture.order)
        assertEquals(2, mixture.modelCount)
        for ((index, key) in union.withIndex()) {
            val id = index + 5
            assertEquals(id, mixture.wordId(key), "id of $key")
            assertEquals(key, NepaliLmText.wordKey(mixture.wordOf(id)!!))
        }
        assertTrue(first.keys.toSet().intersect(second.keys.toSet()).size >= 2, "the fixtures must share words")
        assertEquals(mixture.wordId("गर्यो"), mixture.wordId("गर्\u200Dयो"))
        assertEquals("गर्\u200Dयो", mixture.wordOf(mixture.wordId("गर्यो")))
        for (special in 0 until 5) assertNull(mixture.wordOf(special))
        assertNull(mixture.wordOf(mixture.vocabularySize))
        assertEquals(AksharNgramLanguageModel.NUMBER, mixture.wordId("२०८२"))
        assertEquals(AksharNgramLanguageModel.FOREIGN, mixture.wordId("keyboard"))
        assertEquals(NepaliLanguageModel.UNKNOWN, mixture.wordId("अआइईउऊएऐ"))
    }

    @Test
    fun weightsAreNormalised() {
        assertTrue(abs(mixture.weight(0) - 0.75f) < 1e-6f)
        assertTrue(abs(mixture.weight(1) - 0.25f) < 1e-6f)
    }

    @Test
    fun probabilityIsTheWeightedSumOfTheModels() {
        val words = (first.keys + second.keys).distinct()
        val random = Random(6)
        for (history in randomHistories(120)) {
            val state = stateAfter(mixture, history)
            repeat(6) {
                val word = words[random.nextInt(words.size)]
                val got = mixture.logProb(state, mixture.wordId(word))
                assertTrue(abs(got - expected(history, word)) < 2e-4, "P($word | $history) = $got")
            }
            assertTrue(abs(mixture.logProbEnd(state) - expected(history, null)) < 2e-4)
            for (classWord in listOf("१२", "hello")) {
                assertTrue(abs(mixture.logProb(state, mixture.wordId(classWord)) - expected(history, classWord)) < 2e-4)
            }
        }
    }

    @Test
    fun wordOfOneModelIsAnUnknownWordForTheOther() {
        val onlyFirst = first.keys.first { it !in second.keys }
        val state = mixture.startState
        val own = first.model.logProb(first.model.startState, first.model.wordId(onlyFirst))
        val other = second.model.unknownWordLogProb(second.model.startState, onlyFirst)
        val want = ln(0.75 * exp(own.toDouble()) + 0.25 * exp(other.toDouble()))
        assertTrue(abs(mixture.logProb(state, mixture.wordId(onlyFirst)) - want) < 1e-4)
    }

    @Test
    fun unknownWordsAreScoredByEveryModel() {
        for (history in randomHistories(30)) {
            val state = stateAfter(mixture, history)
            for (word in listOf("कखगघङ", "मममम", "ॐ", "")) {
                val got = mixture.unknownWordLogProb(state, word)
                assertTrue(got.isFinite())
                assertTrue(abs(got - expected(history, word)) < 2e-4, "unknown '$word' after $history")
            }
            assertTrue(mixture.logProb(state, NepaliLanguageModel.UNKNOWN).isFinite())
            assertTrue(mixture.logProb(state, -3).isFinite())
            assertTrue(mixture.logProb(state, mixture.vocabularySize + 9).isFinite())
        }
    }

    @Test
    fun stateKeepsTheLongestHistoryAnyModelCanUse() {
        for (history in randomHistories(200)) {
            val state = stateAfter(mixture, history)
            var longest = 0
            for (model in parts) {
                longest = maxOf(longest, NgramTable.historySize(stateAfter(model, history)))
            }
            assertEquals(longest, NgramTable.historySize(state), "history $history")
            // The newest words of the state are the newest words of the history.
            var rest = state
            var position = history.size - 1
            while (rest != 0L) {
                val id = (rest and ((1L shl NgramTable.SLOT_BITS) - 1)).toInt() - 1
                val word = if (position >= 0) mixture.wordId(history[position]) else AksharNgramLanguageModel.BEGIN
                assertEquals(word, id)
                rest = rest ushr NgramTable.SLOT_BITS
                position--
            }
        }
    }

    @Test
    fun mixingAModelWithItselfChangesNothing() {
        val twice = AksharMixtureLanguageModel.of(listOf(second.model, second.model), floatArrayOf(1f, 4f))
        val once = AksharMixtureLanguageModel.of(listOf(second.model))
        assertEquals(second.model.vocabularySize, twice.vocabularySize)
        val random = Random(7)
        var a = second.model.startState
        var b = twice.startState
        var c = once.startState
        repeat(300) {
            val word = random.nextInt(second.size)
            if (word != AksharNgramLanguageModel.BEGIN) {
                val want = second.model.logProb(a, word)
                assertTrue(abs(twice.logProb(b, word) - want) < 1e-4)
                assertEquals(want, once.logProb(c, word))
            }
            assertEquals(second.model.predict(a, 5), once.predict(c, 5))
            assertEquals(second.model.predict(a, 5).map { it.wordId }, twice.predict(b, 5).map { it.wordId })
            val next = if (word == AksharNgramLanguageModel.BEGIN || word == AksharNgramLanguageModel.END) 7 else word
            a = second.model.nextState(a, next)
            b = twice.nextState(b, next)
            c = once.nextState(c, next)
            assertEquals(a, b)
            assertEquals(a, c)
        }
    }

    @Test
    fun predictionsAreTheBestWordsOfTheMixture() {
        // With this limit every model proposes its whole vocabulary, so the result must be exact.
        val limit = 20
        for (history in randomHistories(60)) {
            val state = stateAfter(mixture, history)
            val got = mixture.predict(state, limit)
            val want = (5 until mixture.vocabularySize)
                .map { it to mixture.logProb(state, it) }
                .sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
                .take(limit)
            assertEquals(want.map { it.first }, got.map { it.wordId }, "predictions after $history")
            for ((index, prediction) in got.withIndex()) {
                assertEquals(mixture.wordOf(prediction.wordId), prediction.word)
                assertEquals(want[index].second, prediction.logProb)
            }
        }
        assertEquals(3, mixture.predict(mixture.startState, 3).size)
        assertTrue(mixture.predict(mixture.startState, 0).isEmpty())
    }

    @Test
    fun weightsComeFromTheFilesAndAreRenormalisedOverTheModelsPresent() {
        val a = AksharNgramLanguageModel.load(withWeight(first, floatBytes(6f)))
        val b = AksharNgramLanguageModel.load(withWeight(second, floatBytes(2f)))
        assertEquals(6f, a.mixtureWeight)
        assertEquals(1f, first.model.mixtureWeight)
        val both = AksharMixtureLanguageModel.of(listOf(a, b))
        assertTrue(abs(both.weight(0) - 0.75f) < 1e-6f)
        val alone = AksharMixtureLanguageModel.of(listOf(b))
        assertTrue(abs(alone.weight(0) - 1f) < 1e-6f)
        val explicit = AksharMixtureLanguageModel.of(listOf(a, b), floatArrayOf(1f, 1f))
        assertTrue(abs(explicit.weight(1) - 0.5f) < 1e-6f)
    }

    @Test
    fun badWeightsAndEmptyMixturesAreRefused() {
        assertFailsWith<IllegalArgumentException> { AksharMixtureLanguageModel.of(emptyList()) }
        assertFailsWith<IllegalArgumentException> { AksharMixtureLanguageModel.of(parts, floatArrayOf(1f)) }
        assertFailsWith<IllegalArgumentException> { AksharMixtureLanguageModel.of(parts, floatArrayOf(1f, 0f)) }
        assertFailsWith<IllegalArgumentException> { AksharMixtureLanguageModel.of(parts, floatArrayOf(1f, Float.NaN)) }
        for (bad in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).map { floatBytes(it) }) {
            assertFailsWith<AksharLmFormatException> { AksharNgramLanguageModel.load(withWeight(first, bad)) }
        }
        assertFailsWith<AksharLmFormatException> { AksharNgramLanguageModel.load(withWeight(first, ByteArray(3))) }
    }

    @Test
    fun logAddIsExactAtTheEdges() {
        val minus = Float.NEGATIVE_INFINITY
        assertEquals(-2f, AksharMixtureLanguageModel.logAdd(minus, -2f))
        assertEquals(-2f, AksharMixtureLanguageModel.logAdd(-2f, minus))
        assertTrue(abs(AksharMixtureLanguageModel.logAdd(-1f, -1f) - (-1f + ln(2f))) < 1e-6f)
        assertEquals(-1f, AksharMixtureLanguageModel.logAdd(-1f, -200f))
    }
}

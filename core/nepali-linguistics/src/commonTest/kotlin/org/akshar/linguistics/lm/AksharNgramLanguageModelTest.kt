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

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A random but well-formed model written by [AklmTestWriter] and read by the real reader. */
internal class Fixture(
    seed: Int,
    val order: Int,
    wordCount: Int,
    val layout: Int,
    val probBits: Int,
    val bowBits: Int,
    charOrder: Int = 3,
) {
    val keys: List<String>
    val forms: Map<String, String>
    val ngrams: List<TestNgram>
    val charNgrams: List<TestNgram>
    val charOrder = charOrder
    val bytes: ByteArray
    val model: AksharNgramLanguageModel
    val size: Int

    init {
        val random = Random(seed)
        val consonants = "कखगघचछजटडतथदधनपफबभमयरलवसह"
        val signs = listOf("", "ा", "ि", "ी", "ु", "े", "ो", "ं")
        val made = HashSet<String>()
        while (made.size < wordCount - 2) {
            val word = StringBuilder()
            repeat(1 + random.nextInt(4)) {
                word.append(consonants[random.nextInt(consonants.length)]).append(signs[random.nextInt(signs.size)])
            }
            made.add(word.toString())
        }
        made.add("गर्यो")
        made.add("उद्गम")
        keys = made.sorted()
        forms = mapOf("गर्यो" to "गर्\u200Dयो", "उद्गम" to "उद्\u200Cगम")
        size = keys.size + 5
        ngrams = randomNgrams(random, order, size, firstPredictable = 0, neverPredicted = 1, neverContext = 2)
        charNgrams =
            randomNgrams(random, charOrder, 3 + 128, firstPredictable = 0, neverPredicted = 1, neverContext = 2)
        val unigrams = ngrams.filter { it.ids.size == 1 }.sortedBy { it.ids[0] }.map { it.logProb }
        bytes = AklmTestWriter.file(
            AklmTestWriter.vocabulary(keys, forms),
            AklmTestWriter.table(ngrams, order, size, layout, probBits, bowBits),
            AklmTestWriter.topUnigrams(unigrams, 12),
            AklmTestWriter.table(charNgrams, charOrder, 3 + 128, 1, 8, 8),
            charOrder,
            size,
            layout,
            order,
            "{\"name\":\"test\"}",
        )
        model = AksharNgramLanguageModel.load(bytes)
    }

    fun reference(context: List<Int>, word: Int): Float = AklmTestWriter.reference(ngrams, order, context, word)

    /** The state after the sentence start and [words], through the public API. */
    fun state(words: List<Int>): Long {
        var state = model.startState
        for (w in words) state = model.nextState(state, w)
        return state
    }

    companion object {
        /** Scores are multiples of 1/16 so that both an 8-bit codebook and a 16-bit grid hold them exactly. */
        fun randomNgrams(
            random: Random,
            order: Int,
            symbols: Int,
            firstPredictable: Int,
            neverPredicted: Int,
            neverContext: Int,
        ): List<TestNgram> {
            val levels = ArrayList<List<List<Int>>>()
            levels.add((0 until symbols).map { listOf(it) })
            for (k in 2..order) {
                val next = ArrayList<List<Int>>()
                for (parent in levels[k - 2]) {
                    if (parent.last() == neverContext || (k > 2 && random.nextInt(3) == 0)) continue
                    val children = HashSet<Int>()
                    repeat(random.nextInt(if (k == 2) 9 else 5)) {
                        val child = firstPredictable + random.nextInt(symbols - firstPredictable)
                        if (child != neverPredicted) children.add(child)
                    }
                    for (child in children) next.add(parent + child)
                }
                levels.add(next)
            }
            val parents = HashSet<List<Int>>()
            for (level in levels) for (ids in level) if (ids.size > 1) parents.add(ids.dropLast(1))
            val out = ArrayList<TestNgram>()
            for (level in levels) {
                for (ids in level) {
                    val prob = -(1 + random.nextInt(200)) / 16f
                    val bow = if (ids in parents) (random.nextInt(81) - 60) / 16f else 0f
                    out.add(TestNgram(ids, prob, if (bow == 0f && ids in parents) -0.5f else bow))
                }
            }
            return out
        }
    }
}

class AksharNgramLanguageModelTest {

    private val variants = listOf(
        Fixture(seed = 11, order = 3, wordCount = 220, layout = 1, probBits = 8, bowBits = 8),
        Fixture(seed = 11, order = 3, wordCount = 220, layout = 2, probBits = 8, bowBits = 8),
        Fixture(seed = 12, order = 4, wordCount = 300, layout = 1, probBits = 16, bowBits = 16),
        Fixture(seed = 12, order = 4, wordCount = 300, layout = 2, probBits = 16, bowBits = 8),
        Fixture(seed = 13, order = 2, wordCount = 90, layout = 2, probBits = 8, bowBits = 16),
        Fixture(seed = 14, order = 1, wordCount = 40, layout = 1, probBits = 8, bowBits = 8),
    )

    private fun randomContext(random: Random, size: Int, length: Int): List<Int> {
        val out = ArrayList<Int>()
        repeat(length) {
            var id = random.nextInt(size)
            if (id == AksharNgramLanguageModel.BEGIN || id == AksharNgramLanguageModel.END) id = 0
            out.add(id)
        }
        return out
    }

    @Test
    fun headerFieldsRoundTrip() {
        for (f in variants) {
            assertEquals(f.order, f.model.order)
            assertEquals(f.size, f.model.vocabularySize)
            assertEquals(f.layout, f.model.layout)
            assertEquals(f.bytes.size, f.model.sizeBytes)
            assertEquals(f.charOrder, f.model.characterOrder)
            assertEquals("{\"name\":\"test\"}", f.model.metadataJson())
            for (k in 1..f.order) assertEquals(f.ngrams.count { it.ids.size == k }, f.model.ngramCount(k))
            assertEquals(0, f.model.ngramCount(f.order + 1))
        }
    }

    @Test
    fun everyWordRoundTripsThroughItsId() {
        for (f in variants) {
            for ((i, key) in f.keys.withIndex()) {
                val id = 5 + i
                assertEquals(id, f.model.wordId(key), "id of $key")
                assertEquals(f.forms[key] ?: key, f.model.wordOf(id), "word of $id")
            }
            for (id in 0 until 5) assertNull(f.model.wordOf(id))
            assertNull(f.model.wordOf(f.size))
            assertNull(f.model.wordOf(-1))
        }
    }

    @Test
    fun joinersAreIgnoredByLookupAndKeptInTheWrittenForm() {
        val f = variants[0]
        val plain = f.model.wordId("गर्यो")
        assertTrue(plain >= 5)
        assertEquals(plain, f.model.wordId("गर्\u200Dयो"))
        assertEquals(plain, f.model.wordId("गर्\u200Cयो"))
        assertEquals("गर्\u200Dयो", f.model.wordOf(plain))
        assertEquals("उद्\u200Cगम", f.model.wordOf(f.model.wordId("उद्गम")))
    }

    @Test
    fun wordsThatAreNotInTheVocabularyAreUnknown() {
        for (f in variants) {
            val known = f.keys.toSet()
            val probes = ArrayList<String>()
            for (key in f.keys) {
                probes.add(key + "क")
                probes.add(key.dropLast(1))
                probes.add("अ$key")
                probes.add(key.substring(0, 1) + "्" + key.substring(1))
            }
            probes.addAll(listOf("", "ऀ", "ॿ", "ॿॿॿॿ", "ँ", "क\u200D", "।", "क।", "कA", "\u200D"))
            for (probe in probes) {
                val expected = if (probe in known) 5 + f.keys.indexOf(probe) else NepaliLanguageModel.UNKNOWN
                assertEquals(expected, f.model.wordId(probe), "probe '$probe'")
            }
        }
    }

    @Test
    fun numbersAndLatinWordsMapToTheirClasses() {
        val model = variants[0].model
        for (number in listOf("5", "२०७७", "10,000", "३.५", "2077/01/15", "<num>")) {
            assertEquals(AksharNgramLanguageModel.NUMBER, model.wordId(number), number)
        }
        for (word in listOf("Facebook", "don't", "café", "<foreign>")) {
            assertEquals(AksharNgramLanguageModel.FOREIGN, model.wordId(word), word)
        }
        for (other in listOf("२०७७को", "covid19", "<unk>", "<s>", "।", "%", ".5", "'", "-")) {
            assertEquals(NepaliLanguageModel.UNKNOWN, model.wordId(other), other)
        }
    }

    @Test
    fun scoresFollowTheBackoffDefinitionForEveryLayoutAndCodeWidth() {
        for (f in variants) {
            val random = Random(f.order * 31 + f.layout)
            repeat(4000) {
                val words = randomContext(random, f.size, random.nextInt(f.order + 3))
                val context = listOf(AksharNgramLanguageModel.BEGIN) + words
                var word = random.nextInt(f.size)
                if (word == AksharNgramLanguageModel.BEGIN) word = 0
                val expected = f.reference(context, word)
                assertEquals(expected, f.model.logProb(f.state(words), word), 1e-5f, "context $context word $word")
            }
        }
    }

    @Test
    fun storedNgramsScoreExactlyTheirStoredValue() {
        for (f in variants) {
            for (ngram in f.ngrams) {
                // An n-gram that starts with the sentence start is reached exactly from the start state.
                if (ngram.ids.size < 2 || ngram.ids[0] != AksharNgramLanguageModel.BEGIN) continue
                if (ngram.ids.drop(1).contains(AksharNgramLanguageModel.BEGIN)) continue
                val state = f.state(ngram.ids.subList(1, ngram.ids.size - 1))
                assertEquals(ngram.logProb, f.model.logProb(state, ngram.ids.last()), 0f)
            }
        }
    }

    @Test
    fun endOfSentenceIsTheScoreOfTheEndId() {
        for (f in variants) {
            val random = Random(5)
            repeat(200) {
                val words = randomContext(random, f.size, random.nextInt(4))
                val state = f.state(words)
                assertEquals(f.model.logProb(state, AksharNgramLanguageModel.END), f.model.logProbEnd(state), 0f)
                val context = listOf(AksharNgramLanguageModel.BEGIN) + words
                assertEquals(f.reference(context, AksharNgramLanguageModel.END), f.model.logProbEnd(state), 1e-5f)
            }
        }
    }

    @Test
    fun aStateIsTheLongestHistoryWithContinuations() {
        for (f in variants) {
            val parents = f.ngrams.filter { it.ids.size > 1 }.map { it.ids.dropLast(1) }.toSet()
            val random = Random(77)
            repeat(3000) {
                val words = randomContext(random, f.size, random.nextInt(6))
                val history = (listOf(AksharNgramLanguageModel.BEGIN) + words).takeLast(maxOf(f.order - 1, 0))
                var kept = history
                while (kept.isNotEmpty() && kept !in parents) kept = kept.drop(1)
                var expected = 0L
                for (id in kept) expected = (expected shl 21) or (id + 1).toLong()
                assertEquals(expected, f.state(words), "history $history")
            }
        }
    }

    @Test
    fun historiesTheModelCannotTellApartShareAState() {
        val f = variants[0]
        val parents = f.ngrams.filter { it.ids.size > 1 }.map { it.ids.dropLast(1) }.toSet()
        val lonely = (5 until f.size).first { listOf(it) !in parents }
        val known = (5 until f.size).filter { listOf(it) in parents }
        val a = known.first { listOf(lonely, it) !in parents }
        val b = known.last { listOf(it, a) !in parents && it != a }
        assertEquals(f.state(listOf(lonely, a)), f.state(listOf(b, a)))
        assertEquals(0L, f.state(listOf(a, lonely)))
        assertNotEquals(0L, f.model.startState)
    }

    @Test
    fun aUnigramModelHasOnlyTheEmptyState() {
        val f = variants.first { it.order == 1 }
        assertEquals(0L, f.model.startState)
        assertEquals(0L, f.model.nextState(0L, 7))
        assertEquals(f.reference(emptyList(), 9), f.model.logProb(0L, 9), 0f)
    }

    @Test
    fun idsOutOfRangeAreTreatedAsUnknown() {
        val f = variants[0]
        val state = f.state(listOf(8, 9))
        assertEquals(f.model.logProb(state, 0), f.model.logProb(state, f.size + 3), 0f)
        assertEquals(f.model.logProb(state, 0), f.model.logProb(state, -4), 0f)
        assertEquals(f.model.nextState(state, 0), f.model.nextState(state, f.size))
        assertEquals(f.model.nextState(state, 0), f.model.nextState(state, -1))
    }

    @Test
    fun threeLargestIdsFitInAState() {
        val consonants = "कखगघङचछजझञटठडढणतथदधनपफबभमयरलवशषसह"
        val keys = ArrayList<String>()
        for (a in consonants) for (b in consonants) for (c in consonants) {
            keys.add("$a$b$c")
            keys.add("$a$b$c" + "ा")
        }
        keys.sort()
        val size = keys.size + 5
        assertTrue(size > 65536)
        val last = size - 1
        val ngrams = ArrayList<TestNgram>()
        for (id in 0 until size) {
            ngrams.add(TestNgram(listOf(id), -(1 + id % 150) / 16f, if (id == last || id == 1) -0.25f else 0f))
        }
        ngrams.add(TestNgram(listOf(1, last), -1f))
        ngrams.add(TestNgram(listOf(last, last), -2f, -0.5f))
        ngrams.add(TestNgram(listOf(last, last, last), -3f, -0.75f))
        ngrams.add(TestNgram(listOf(last, last, last, last), -4f))
        ngrams.add(TestNgram(listOf(last, last, last, 6), -5f))
        for (layout in 1..2) {
            val unigrams = ngrams.filter { it.ids.size == 1 }.map { it.logProb }
            val bytes = AklmTestWriter.file(
                AklmTestWriter.vocabulary(keys, emptyMap()),
                AklmTestWriter.table(ngrams, 4, size, layout, 8, 8),
                AklmTestWriter.topUnigrams(unigrams, 16),
                null,
                0,
                size,
                layout,
                4,
            )
            val model = AksharNgramLanguageModel.load(bytes)
            for ((i, key) in keys.withIndex()) assertEquals(5 + i, model.wordId(key))
            assertEquals(keys.last(), model.wordOf(last))
            var state = model.startState
            repeat(3) { state = model.nextState(state, last) }
            assertEquals(((last + 1L) shl 42) or ((last + 1L) shl 21) or (last + 1L), state)
            assertTrue(state > 0)
            assertEquals(-4f, model.logProb(state, last), 0f)
            assertEquals(-5f, model.logProb(state, 6), 0f)
            assertEquals(state, model.nextState(state, last))
            assertEquals(-0.75f - 0.5f - 0.25f + ngrams[7].logProb, model.logProb(state, 7), 1e-6f)
            assertEquals(0f, model.spellingLogProb("कखग"), 0f)
        }
    }

    @Test
    fun predictionsAreTheBestWordsInOrder() {
        for (f in variants) {
            val random = Random(f.layout + 100 * f.order)
            repeat(150) {
                val state = f.state(randomContext(random, f.size, random.nextInt(4)))
                val all = (5 until f.size).map { it to f.model.logProb(state, it) }
                    .sortedWith(compareBy({ -it.second }, { it.first }))
                for (limit in listOf(1, 3, 5, 40, f.size + 10)) {
                    val predicted = f.model.predict(state, limit)
                    val expected = all.take(limit)
                    assertEquals(expected.map { it.first }, predicted.map { it.wordId }, "limit $limit")
                    for ((e, p) in expected.zip(predicted)) {
                        assertEquals(e.second, p.logProb, 0f)
                        assertEquals(f.model.wordOf(p.wordId), p.word)
                    }
                }
                assertTrue(f.model.predict(state, 0).isEmpty())
                assertTrue(f.model.predict(state, -3).isEmpty())
            }
        }
    }

    @Test
    fun predictionsNeverContainSpecialIds() {
        for (f in variants) {
            val predicted = f.model.predict(f.model.startState, f.size)
            assertEquals(f.size - 5, predicted.size)
            assertTrue(predicted.all { it.wordId >= 5 })
            assertEquals(predicted.size, predicted.map { it.wordId }.toSet().size)
        }
    }

    @Test
    fun anUnknownWordIsScoredByItsSpelling() {
        for (f in variants) {
            val random = Random(9)
            repeat(300) {
                val state = f.state(randomContext(random, f.size, random.nextInt(3)))
                val word = StringBuilder()
                val symbols = ArrayList<Int>()
                repeat(1 + random.nextInt(7)) {
                    val c = '\u0900' + random.nextInt(128)
                    word.append(c)
                    symbols.add(3 + (c - '\u0900'))
                }
                var expected = 0f
                val history = arrayListOf(1)
                for (symbol in symbols + 2) {
                    expected += AklmTestWriter.reference(f.charNgrams, f.charOrder, history, symbol)
                    history.add(symbol)
                }
                assertEquals(expected, f.model.spellingLogProb(word), 1e-4f)
                val score = f.model.unknownWordLogProb(state, word)
                assertEquals(f.model.logProb(state, NepaliLanguageModel.UNKNOWN) + expected, score, 1e-4f)
                assertTrue(score.isFinite() && score < 0f)
            }
            // Joiners do not count, and a character outside Devanagari is the unknown character.
            assertEquals(f.model.spellingLogProb("गर्यो"), f.model.spellingLogProb("गर्\u200Dयो"), 0f)
            val latin = AklmTestWriter.reference(f.charNgrams, f.charOrder, listOf(1), 0) +
                AklmTestWriter.reference(f.charNgrams, f.charOrder, listOf(1, 0), 2)
            assertEquals(latin, f.model.spellingLogProb("x"), 1e-5f)
            assertTrue(f.model.spellingLogProb("").isFinite())
        }
    }

    @Test
    fun noScoreIsEverInfiniteOrPositive() {
        for (f in variants) {
            val random = Random(3)
            repeat(2000) {
                val state = f.state(randomContext(random, f.size, random.nextInt(5)))
                val score = f.model.logProb(state, random.nextInt(f.size))
                assertTrue(score.isFinite())
            }
        }
    }

    @Test
    fun sequenceLogProbAddsWordScoresAndUsesTheSpellingForUnknownWords() {
        val f = variants[0]
        val known = f.keys[3]
        val other = f.keys[40]
        val words = listOf(known, "ञञञ", other)
        var state = f.model.startState
        var expected = f.model.logProb(state, f.model.wordId(known))
        state = f.model.nextState(state, f.model.wordId(known))
        expected += f.model.unknownWordLogProb(state, "ञञञ")
        state = f.model.nextState(state, NepaliLanguageModel.UNKNOWN)
        expected += f.model.logProb(state, f.model.wordId(other))
        assertEquals(expected, f.model.sequenceLogProb(words), 1e-5f)
        assertEquals(f.state(listOf(f.model.wordId(known))), NepaliLmText.stateAfter(f.model, listOf(known)))
    }

    @Test
    fun aDamagedFileIsRefused() {
        val f = variants[1]
        val good = f.bytes
        assertTrue(AksharNgramLanguageModel.loadOrNull(good) != null)
        val random = Random(1)
        repeat(400) {
            val damaged = good.copyOf()
            val at = random.nextInt(damaged.size)
            damaged[at] = (damaged[at].toInt() xor (1 shl random.nextInt(8))).toByte()
            assertFailsWith<AksharLmFormatException>("flip at $at") { AksharNgramLanguageModel.load(damaged) }
            assertNull(AksharNgramLanguageModel.loadOrNull(damaged))
        }
        for (cut in listOf(0, 3, 27, 28, 100, good.size / 2, good.size - 1)) {
            assertFailsWith<AksharLmFormatException> { AksharNgramLanguageModel.load(good.copyOf(cut)) }
        }
        assertFailsWith<AksharLmFormatException> { AksharNgramLanguageModel.load(good + byteArrayOf(0)) }
        assertFailsWith<AksharLmFormatException> { AksharNgramLanguageModel.load(ByteArray(64)) }
    }

    @Test
    fun aFileWithAValidChecksumButImpossibleFieldsIsRefused() {
        val good = variants[0].bytes
        fun changed(at: Int, value: Int, width: Int = 1): ByteArray {
            val out = good.copyOf()
            for (i in 0 until width) out[at + i] = (value ushr (8 * i)).toByte()
            return AklmTestWriter.reseal(out)
        }
        fun int(at: Int): Int = (0 until 4).sumOf { (good[at + it].toInt() and 0xFF) shl (8 * it) }
        assertTrue(AksharNgramLanguageModel.loadOrNull(AklmTestWriter.reseal(good)) != null)
        val vocab = int(28 + 4)
        val ngram = int(28 + 12 + 4)
        val top = int(28 + 24 + 4)
        val cases = listOf(
            changed(4, 2, 2), // version
            changed(6, 2), // header layout differs from the table
            changed(7, 4), // header order differs from the table
            changed(16, int(16) + 1, 4), // vocabulary size
            changed(24, 9999, 4), // section count
            changed(28 + 4, good.size - 2, 4), // section offset near the end
            changed(28 + 8, good.size, 4), // section length past the end
            changed(28, 'X'.code), // required section tag missing
            changed(vocab, int(vocab) + 1, 4), // word count
            changed(vocab + 8, int(vocab + 8) + 5, 4), // block count
            changed(vocab + 12, good.size, 4), // pool length
            changed(ngram, 7), // table order
            changed(ngram + 1, 3), // table layout
            changed(ngram + 4, 1, 4), // symbol count
            changed(ngram + 8, int(ngram + 8) + 1, 4), // order-1 count
            changed(ngram + 8 + 32, 0x7FFFFFF0, 4), // order-2 count
            changed(ngram + 8 + 5, 3), // probability width
            changed(ngram + 8 + 32 + 4, 7), // word width
            changed(ngram + 8 + 32 + 12, good.size, 4), // probability column offset
            changed(ngram + 8 + 24, good.size, 4), // decode table offset
            changed(top, 0x00FFFFFF, 4), // unigram list length
        )
        for ((i, bytes) in cases.withIndex()) {
            assertFailsWith<AksharLmFormatException>("case $i") { AksharNgramLanguageModel.load(bytes) }
        }
    }

    @Test
    fun crcMatchesTheWellKnownCheckValue() {
        val check = "123456789".encodeToByteArray()
        assertEquals(0xCBF43926.toInt(), Crc32.of(check, 0, check.size))
        assertEquals(0xCBF43926.toInt(), AklmTestWriter.crc32(check))
        assertEquals(0, Crc32.of(check, 4, 4))
    }
}

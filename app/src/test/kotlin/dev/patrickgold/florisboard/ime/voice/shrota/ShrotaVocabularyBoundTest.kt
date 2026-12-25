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

import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** The look-ahead index against a plain scan of the vocabulary, on the models of `tools/lm/fixture/`. */
class ShrotaVocabularyBoundTest {
    private fun fixture(name: String): AksharNgramLanguageModel {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val file = File(dir, "tools/lm/fixture/$name")
            if (file.isFile) return AksharNgramLanguageModel.load(file.readBytes())
            dir = dir.parentFile
        }
        fail("Could not locate tools/lm/fixture/$name from ${System.getProperty("user.dir")}")
    }

    private fun wordsOf(model: NepaliLanguageModel): Map<String, Float> {
        val out = HashMap<String, Float>()
        for (id in 0 until model.vocabularySize) {
            val word = model.wordOf(id) ?: continue
            out[word] = model.logProb(model.startState, id)
        }
        return out
    }

    private fun scan(words: Map<String, Float>, prefix: String): Float =
        words.entries.filter { it.key.startsWith(prefix) }.maxOfOrNull { it.value } ?: ShrotaPrefixBound.NONE

    private fun checkAgainstScan(model: NepaliLanguageModel) {
        val words = wordsOf(model)
        val bound = ShrotaVocabularyBound.of(model)
        assertEquals(words.size, bound.size)
        assertTrue(words.size >= 20, "the fixture should have a vocabulary, has ${words.size}")
        val prefixes = HashSet<String>()
        for (word in words.keys) for (length in 0..word.length) prefixes.add(word.substring(0, length))
        // Strings that are not the start of any word: one letter more, and another last letter.
        for (word in words.keys.take(300)) {
            prefixes.add(word + "\u0915")
            prefixes.add(word.dropLast(1) + "\u0001")
            prefixes.add(word.dropLast(1) + "\uffff")
        }
        var none = 0
        for (prefix in prefixes) {
            val expected = scan(words, prefix)
            if (expected == ShrotaPrefixBound.NONE) none++
            assertEquals(expected, bound.bound(prefix), "prefix '$prefix'")
        }
        assertTrue(none >= 20, "prefixes without a word must be covered, $none are")
        assertEquals(words.values.max(), bound.bound(""))
    }

    @Test
    fun `the bound of every prefix is the best word that starts with it`() {
        checkAgainstScan(fixture("tiny-columns.aklm"))
        checkAgainstScan(fixture("tiny-bits.aklm"))
    }

    @Test
    fun `a mixture is indexed by its union vocabulary`() {
        checkAgainstScan(AksharMixtureLanguageModel.of(listOf(fixture("tiny-columns.aklm"), fixture("tiny-bits.aklm"))))
    }

    @Test
    fun `a model without words gives no bound`() {
        val empty = object : NepaliLanguageModel {
            override val order = 1
            override val vocabularySize = 1
            override val startState = 0L
            override fun wordId(word: CharSequence) = NepaliLanguageModel.UNKNOWN
            override fun wordOf(id: Int): String? = null
            override fun logProb(state: Long, wordId: Int) = -1f
            override fun nextState(state: Long, wordId: Int) = 0L
            override fun logProbEnd(state: Long) = -1f
            override fun predict(state: Long, limit: Int) = emptyList<NepaliWordPrediction>()
        }
        val bound = ShrotaVocabularyBound.of(empty)
        assertEquals(0, bound.size)
        assertEquals(ShrotaPrefixBound.NONE, bound.bound(""))
        assertEquals(ShrotaPrefixBound.NONE, bound.bound("\u0915"))
    }

    @Test
    fun `no index is built without a model or for a model too small to be used`() {
        val tiny = fixture("tiny-columns.aklm")
        assertTrue(tiny.vocabularySize < ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS)
        assertNull(ShrotaVocabularyBound.forDictation(null))
        assertNull(ShrotaVocabularyBound.forDictation(tiny))
        val built = assertNotNull(ShrotaVocabularyBound.forDictation(tiny, minWords = 1))
        assertEquals(wordsOf(tiny).size, built.size)
        val failing = object : NepaliLanguageModel by tiny {
            override fun wordOf(id: Int): String? = throw OutOfMemoryError("test")
        }
        assertNull(ShrotaVocabularyBound.forDictation(failing, minWords = 1))
    }
}

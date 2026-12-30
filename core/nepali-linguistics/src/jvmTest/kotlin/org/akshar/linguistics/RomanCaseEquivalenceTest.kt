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

package org.akshar.linguistics

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Letter case must not change what a Roman word means. The words are drawn from the lexicon and the
 * alias tables of the engine itself, and every word is typed in several case patterns.
 */
class RomanCaseEquivalenceTest {

    private companion object {
        const val SEED = 20261229
        val ROOT = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val DICTIONARIES = File(ROOT, "app/src/main/assets/ime/dict")
        val LEXICON = AksharDictionaryLoader.attachAliases(
            AksharDictionaryLoader.loadNepaliBinaryLexicon(File(DICTIONARIES, "ne_NP/akshar_ne_v1.akd").readBytes()),
            File(DICTIONARIES, "ne_NP/akshar_ne_aliases_v1.tsv").readText(),
            File(DICTIONARIES, "ne_NP/akshar_ne_roman_v1.tsv").readText(),
        )
        val ENGLISH = EnglishWordEngine.fromTsv(File(DICTIONARIES, "en_US/akshar_en_v1.tsv").readText())
        val ENGINE = RomanizedNepaliTransliterator(LEXICON, ENGLISH, TransliterationEnhancementConfig.ARCHITECTURE_A)

        /** Romanizations of common words, of words from the whole lexicon, and conversational spellings. */
        val WORDS: List<String> by lazy {
            val listed = File(DICTIONARIES, "ne_NP/akshar_ne_v1.tsv").readLines().drop(1)
                .map { RomanizedNepaliTransliterator.romanizeDevanagari(it.substringBefore('\t')) }
            val aliases = RomanizedNepaliTransliterator.curatedRomanizedAliases().sorted()
            (listed.take(300) + listed.shuffled(Random(SEED)).take(400) + aliases.shuffled(Random(SEED)).take(200))
                .filter { word -> word.length in 2..20 && word.all { it in 'a'..'z' } }
                .filter { word -> word.any { it in "aeiou" } }
                .distinct()
        }

        fun String.capitalAt(index: Int) = replaceRange(index, index + 1, this[index].uppercase())

        fun patterns(word: String): Map<String, String> {
            val random = Random(SEED + word.hashCode())
            return linkedMapOf(
                "initial" to word.capitalAt(0),
                "all caps" to word.uppercase(),
                "stray" to word.capitalAt(random.nextInt(1, word.length)),
                "last" to word.capitalAt(word.length - 1),
                "alternating" to word.mapIndexed { i, c -> if (i % 2 == 1) c.uppercaseChar() else c }.joinToString(""),
                "caps lock left on" to word.take(1) + word.drop(1).uppercase(),
            )
        }

        fun asTyped(row: List<TransliterationCandidate>, typed: String) =
            row.map { if (it.isVerbatim) it.copy(text = typed) else it }
    }

    @Test
    fun everyCasePatternGivesTheRowOfTheLowerCaseWord() {
        assertTrue(WORDS.size > 600, "only ${WORDS.size} words")
        val different = ArrayList<String>()
        for (word in WORDS) {
            val expected = ENGINE.transliterate(word, maxCandidates = 8)
            for ((name, typed) in patterns(word)) {
                val row = ENGINE.transliterate(typed, maxCandidates = 8)
                if (row != asTyped(expected, typed)) different += "$name $typed: ${row.map { it.text }}"
            }
        }
        assertEquals(emptyList(), different.take(20), "${different.size} of ${WORDS.size * 6} rows differ")
    }

    @Test
    fun theRowIsTheSameInContext() {
        for (word in WORDS.take(150)) {
            val expected = ENGINE.transliterate(word, "मेरो", 5)
            for (typed in patterns(word).values) {
                assertEquals(asTyped(expected, typed), ENGINE.transliterate(typed, "मेरो", 5), typed)
            }
        }
    }

    /** Words nobody listed: the Nepali candidates are there whatever the case. */
    @Test
    fun unlistedWordsKeepTheirCandidates() {
        val random = Random(SEED)
        val onsets = listOf("k", "kh", "g", "ch", "j", "t", "d", "n", "p", "b", "bh", "m", "y", "r", "l", "s", "h")
        val vowels = listOf("a", "aa", "i", "u", "e", "o")
        val invented = List(300) { List(4) { onsets.random(random) + vowels.random(random) }.joinToString("") }
        for (word in invented) {
            val expected = ENGINE.transliterate(word, maxCandidates = 6).filter { !it.isVerbatim }.map { it.text }
            for (typed in patterns(word).values) {
                if (ENGINE.isBypassedToken(typed)) {
                    // Only when its parts are all English words, which these can be by chance.
                    val parts = typed.split(Regex("(?<=[a-z])(?=[A-Z])"))
                    assertTrue(parts.size > 1 && parts.all { ENGLISH.frequencyOf(it) > 0 }, typed)
                    continue
                }
                val row = ENGINE.transliterate(typed, maxCandidates = 6)
                assertEquals(expected, row.filter { !it.isVerbatim }.map { it.text }, typed)
                assertEquals(typed, row.single { it.isVerbatim }.text)
            }
        }
    }

    @Test
    fun identifiersStayAsTyped() {
        for (token in listOf("camelCase", "getText", "openFile", "xmlNode", "keyboardLayout", "windowManager")) {
            assertTrue(ENGINE.isBypassedToken(token), token)
            assertEquals(listOf(token), ENGINE.transliterate(token).map { it.text })
        }
        // Not made of English words only: offered in Nepali too, but never committed over what was typed.
        for (token in listOf("ctxView", "btnLabel", "kW", "dB", "pH")) {
            val row = ENGINE.transliterate(token)
            val lower = ENGINE.transliterate(token.lowercase())
            assertEquals(lower.first { !it.isVerbatim }.text, row.first { !it.isVerbatim }.text)
            assertEquals(token, row.first().text)
            assertTrue(row.none { it.isAutoCommit }, token)
        }
    }

    @Test
    fun englishKeepsItsCapitals() {
        for (token in listOf("GitHub", "iPhone", "Office", "OFFICE", "WhatsApp", "userName", "PDF")) {
            val row = ENGINE.transliterate(token)
            assertEquals(token, row.first().text)
            assertTrue(row.first().isVerbatim && row.none { it.isAutoCommit }, token)
        }
        assertEquals(1, ENGINE.transliterate("HAMRO").count { it.isVerbatim && it.text == "HAMRO" })
    }

    /** A remembered row must not bring back the capitals of an earlier typing of the word. */
    @Test
    fun rememberedRowsKeepTheTypedForm() {
        val model = object : NeuralFallbackEngine {
            override val isLoaded = true
            override fun ensureLoaded() = true
            override fun releaseMemory() = Unit
            override fun estimatedMemoryBytes() = 0L
            override fun cancelInFlight() = 0L
            override fun currentGeneration() = 0L
            override fun beamSearch(roman: String, beamSize: Int, maxResults: Int, cancelGen: Long) =
                listOf("\u0928\u092E\u0928" to -0.5)
            override fun scoreCandidates(roman: String, candidates: List<String>, cancelGen: Long) =
                DoubleArray(candidates.size) { -1.0 }
        }
        val word = WORDS.first { typed ->
            HybridTransliterationCoordinator(LEXICON, ENGLISH, neuralEngine = model)
                .stage1Immediate(typed).shouldRunNeural
        }
        val hybrid = HybridTransliterationCoordinator(LEXICON, ENGLISH, neuralEngine = model)
        val primary = NeuralPrimaryCoordinator(LEXICON, ENGLISH, neuralEngine = model)
        val lower = listOf(
            hybrid.stage2Refine(word, hybrid.stage1Immediate(word)).candidates,
            primary.stage2Refine(word, primary.stage1Immediate(word)).candidates,
        )
        for (typed in patterns(word).values) {
            val rows = listOf(
                hybrid.stage2Refine(typed, hybrid.stage1Immediate(typed)).candidates,
                primary.stage2Refine(typed, primary.stage1Immediate(typed)).candidates,
            )
            assertEquals(lower.map { asTyped(it, typed) }, rows, typed)
        }
    }

    @Test
    fun aDefaultLocaleWithOtherCaseRulesChangesNothing() {
        val before = java.util.Locale.getDefault()
        val expected = WORDS.take(100).map { ENGINE.transliterate(it.uppercase()) }
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals(expected, WORDS.take(100).map { ENGINE.transliterate(it.uppercase()) })
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun learningUsesTheLowerCaseFormOfWordsTheEngineKnows() {
        for (word in WORDS.take(200)) for (typed in patterns(word).values) {
            assertEquals(word, ENGINE.learningInputOf(typed), typed)
        }
        // Letters that mean nothing here may be a secret: they are not made to look like a word.
        for (token in listOf("qXzWvKp", "XKQZWVTP")) assertEquals(token, ENGINE.learningInputOf(token))
        assertFalse(SensitiveTokenFilter.isLearnable(ENGINE.learningInputOf("qXzWvKp")))
    }
}

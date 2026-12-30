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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A Roman spelling with a consonant missing or wrong still leads to the common word. */
class MisspelledWordTest {
    private val words = RomanizedNepaliTransliterator(
        NepaliCoreLexicon.default(),
        EnglishWordEngine.builtIn(),
        TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    private fun row(roman: String): List<String> = words.transliterate(roman, maxCandidates = 8).map { it.text }

    @Test
    fun namasteIsFoundFromManySpellings() {
        for (roman in listOf("namaste", "nmste", "nmaste", "namste", "namsta", "namasthe", "nmst", "namte")) {
            assertEquals("नमस्ते", row(roman).first(), roman)
        }
        assertTrue("नमस्ते" in row("maste").take(3))
    }

    @Test
    fun aMissingConsonantOffersTheCommonWord() {
        for ((roman, word) in listOf("dhanbad" to "धन्यवाद", "dhanyaad" to "धन्यवाद")) {
            assertTrue(word in row(roman).take(3), "$roman: ${row(roman)}")
        }
    }

    @Test
    fun namesAreNotTurnedIntoCommonWords() {
        for (roman in listOf("bhimsen", "tanis", "simori")) {
            val first = words.transliterate(roman).first().text
            assertFalse(first in setOf("बिर्सेँ", "मानिस", "तिम्री"), "$roman: $first")
        }
    }

    @Test
    fun aWordThatIsSpelledCorrectlyGetsNoGuess() {
        assertEquals("हामी", row("hami").first())
        assertEquals("तिमी", row("timi").first())
        assertFalse("तिम्री" in row("timi").take(2))
        // Every consonant of क्षेत्र is typed, so it is a vowel question and not a guess for this index.
        assertFalse(NepaliCoreLexicon.default().misspelledWords("xetri").any { it.entry.word == "क्षेत्र" })
    }

    @Test
    fun onlyClearCasesAreConfident() {
        val lexicon = NepaliCoreLexicon.default()
        assertTrue(lexicon.misspelledWords("namte").first().isConfident)
        // The beginning of the word is missing: offered, not leading.
        assertFalse(lexicon.misspelledWords("maste").any { it.isConfident })
        assertTrue(lexicon.misspelledWords("ma").isEmpty())
        assertTrue(lexicon.misspelledWords("").isEmpty())
    }
}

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
import kotlin.test.assertTrue

/** Help with misspellings never replaces a word that was typed correctly (bundled dictionaries). */
class CorrectWordKeepsItsPlaceTest {
    private val engine = BundledNamesTest.ENGINE

    private fun row(roman: String) = engine.transliterate(roman).filter { !it.isVerbatim }.map { it.text }

    /** तपाई and तपाईं are one word; the engine prefers the standard spelling. */
    private fun withoutNasal(word: String) = word.filter { it != 'ँ' && it != 'ं' }

    @Test
    fun aWordOneLetterFromACommonWordStays() {
        for (roman in listOf("masta", "mast", "maasta")) assertEquals("मस्त", row(roman).first(), roman)
        assertEquals("नमस्ते", row("namaste").first())
        assertEquals("नमस्ते", row("namte").first())
    }

    @Test
    fun aGuessNeverLeadsOverTheTypedWord() {
        val listed = File(BundledNamesTest.DICTIONARIES, "ne_NP/akshar_ne_v1.tsv").readLines().drop(1)
            .map { it.substringBefore('\t') }
        val replaced = ArrayList<String>()
        var guessed = 0
        for (word in listed.take(1500) + listed.shuffled(Random(7)).take(1500)) {
            val roman = RomanizedNepaliTransliterator.romanizeDevanagari(word)
            val guesses = BundledNamesTest.LEXICON.misspelledWords(roman).map { it.entry.word }
                .filter { withoutNasal(it) != withoutNasal(word) }
            if (guesses.isEmpty()) continue
            guessed++
            val row = row(roman)
            if (word in row && row.first() in guesses) replaced.add("$roman: $word -> ${row.first()}")
        }
        assertTrue(guessed > 50, "only $guessed words were near another word")
        assertEquals(emptyList(), replaced)
    }
}

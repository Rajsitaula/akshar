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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bundled list of names with the bundled dictionaries. */
class BundledNamesTest {
    /** Shared with [BundledRomanSpellingsTest]: reading the files takes seconds. */
    internal companion object {
        val DICTIONARIES = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }.resolve("app/src/main/assets/ime/dict")
        val LEXICON = AksharDictionaryLoader.attachAliases(
            AksharDictionaryLoader.loadNepaliBinaryLexicon(DICTIONARIES.resolve("ne_NP/akshar_ne_v1.akd").readBytes()),
            DICTIONARIES.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(),
            DICTIONARIES.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText(),
        )
        val TEXT = DICTIONARIES.resolve("names/akshar_names_v1.txt").readText()
        val ENGLISH = EnglishWordEngine.fromTsv(
            DICTIONARIES.resolve("en_US/akshar_en_v1.tsv").readText(),
            namesText = TEXT,
        )
        val ENGINE = RomanizedNepaliTransliterator(LEXICON, ENGLISH, TransliterationEnhancementConfig.ARCHITECTURE_A)
    }

    @Test
    fun everyListedNameIsFound() {
        val names = TEXT.lines().filter { it.isNotEmpty() && it[0] != '#' }
        assertTrue(names.size > 50_000, "only ${names.size}")
        assertEquals(emptyList(), names.filter { it !in ENGLISH.names })
    }

    @Test
    fun namesPeopleTypeStayAsTyped() {
        val typed = listOf(
            "eSewa", "ESewa", "connectIPS", "WorldLink", "DishHome", "FonePay", "ShareSansar", "YouTube", "TikTok",
            "WhatsApp", "PhonePe", "iPhone", "PayPal", "LinkedIn", "GitHub", "PlayStation", "McDonald", "OpenAI",
        )
        for (name in typed) {
            val row = ENGINE.transliterate(name)
            assertEquals(name, row.first().text)
            assertTrue(row.none { it.isAutoCommit }, name)
        }
    }

    /** A Shift pressed by accident inside a Nepali word must not make it a name. */
    @Test
    fun aStrayShiftInACommonNepaliWordIsNoName() {
        val words = DICTIONARIES.resolve("ne_NP/akshar_ne_v1.tsv").useLines { lines ->
            lines.drop(1).take(10_000).map { RomanizedNepaliTransliterator.romanizeDevanagari(it.substringBefore('\t')) }
                .filter { word -> word.length >= 2 && word.all { it in 'a'..'z' } }.distinct().toList()
        }
        var typed = 0
        val caught = ArrayList<String>()
        for (word in words) for (i in 1 until word.length) for (first in listOf(word[0], word[0].uppercaseChar())) {
            typed++
            val form = first + word.substring(1, i) + word[i].uppercaseChar() + word.substring(i + 1)
            if (form in ENGLISH.names) caught += form
        }
        println("stray Shift: ${caught.size} of $typed forms of ${words.size} words are listed names: $caught")
        assertTrue(caught.size * 1000 < typed, "${caught.size} of $typed")
    }
}

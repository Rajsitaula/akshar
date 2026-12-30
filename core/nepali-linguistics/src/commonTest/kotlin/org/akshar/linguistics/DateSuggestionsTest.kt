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
import kotlin.test.assertTrue

class DateSuggestionsTest {
    private val today = AdDate(2026, 12, 30)

    @Test
    fun englishWordsGiveTheGregorianDate() {
        val dates = listOf(
            "2026-12-30",
            "30 December 2026",
            "December 30, 2026",
            "Wednesday, 30 December 2026",
            "30/12/2026",
            "30 Dec 2026",
        )
        for (word in listOf("today", "Today", "TODAY", "date", "Date")) {
            assertEquals(dates, DateSuggestions.forWord(word, today), word)
        }
        assertEquals("05/03/2027", DateSuggestions.forWord("date", AdDate(2027, 3, 5))[4])
    }

    @Test
    fun aMonthWithAThreeLetterNameIsNotOfferedTwice() {
        val dates = DateSuggestions.forWord("today", AdDate(2027, 5, 9))
        assertEquals(dates.distinct(), dates)
        assertEquals(5, dates.size)
    }

    @Test
    fun nepaliWordsGiveTheBikramSambatDate() {
        val dates = listOf(
            "२०८३ पुस १५",
            "२०८३/०९/१५",
            "पुस १५ गते",
            "बुधबार, २०८३ पुस १५",
            "2083-09-15",
            "2083 Poush 15",
        )
        for (word in listOf("मिति", "आज", "गते", "miti", "aaja", "aja", "Aja", "gate", "gatey")) {
            assertEquals(dates, DateSuggestions.forWord(word, today), word)
        }
    }

    @Test
    fun everySpellingReadAsTodayGivesTheDate() {
        val words = RomanizedNepaliTransliterator(NepaliCoreLexicon.default(), EnglishWordEngine.builtIn())
        for (word in listOf("aaja", "aja", "aaj", "aj", "Aaj", "aajaa", "ajaa")) {
            val reading = words.transliterate(word).first().text
            assertEquals("२०८३ पुस १५", DateSuggestions.forWord(word, today, reading = reading).firstOrNull(), word)
        }
        assertTrue(DateSuggestions.forWord("aajako", today, reading = "आजको").isEmpty())
        assertEquals("2026-12-30", DateSuggestions.forWord("date", today, reading = "डेट").first())
    }

    @Test
    fun otherWordsGiveNothing() {
        for (word in listOf("", " ", "dat", "dates", "todays", "आजको", "mitini", "gates")) {
            assertTrue(DateSuggestions.forWord(word, today).isEmpty(), word)
        }
    }

    @Test
    fun gateIsAnEnglishWordOnAnEnglishLayout() {
        assertTrue(DateSuggestions.forWord("gate", today, englishOnly = true).isEmpty())
        assertEquals("२०८३ पुस १५", DateSuggestions.forWord("miti", today, englishOnly = true).first())
        assertEquals("2026-12-30", DateSuggestions.forWord("date", today, englishOnly = true).first())
    }

    @Test
    fun aClockOutsideTheCalendarGivesNoNepaliDate() {
        assertTrue(DateSuggestions.forWord("आज", AdDate(1900, 1, 1)).isEmpty())
        assertEquals("1900-01-01", DateSuggestions.forWord("today", AdDate(1900, 1, 1)).first())
    }

    @Test
    fun theFirstWordOfTheRowStaysFirst() {
        assertEquals(listOf("आज", "x", "y", "आजा"), DateSuggestions.insertInto(listOf("आज", "आजा"), listOf("x", "y")))
        assertEquals(listOf("आज"), DateSuggestions.insertInto(listOf("आज"), emptyList()))
    }
}

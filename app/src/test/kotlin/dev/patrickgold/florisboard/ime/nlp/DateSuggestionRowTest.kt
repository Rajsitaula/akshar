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

package dev.patrickgold.florisboard.ime.nlp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DateSuggestionRowTest {
    /** 2026-12-30, पुस १५, २०८३ */
    private val today = 20_817L

    private fun word(text: String, autoCommit: Boolean = false) =
        WordSuggestionCandidate(text = text, isEligibleForAutoCommit = autoCommit)

    private fun row(typed: String, words: List<String>, isTransliterated: Boolean = false) = DateSuggestionRow.build(
        typed = typed,
        words = words.map { word(it) },
        dates = DateSuggestionRow.candidatesFor(
            word = typed,
            epochDay = today,
            englishOnly = !isTransliterated,
            reading = words.firstOrNull()?.takeIf { isTransliterated },
        ),
        emoji = listOf(word("E")),
        isTransliterated = isTransliterated,
    ).map { it.text.toString() }

    @Test
    fun `the typed English word is first and the date follows`() {
        val row = row("Today", listOf("Today's", "Today"))
        assertEquals(listOf("Today", "2026-12-30", "30 December 2026"), row.take(3))
        assertEquals(listOf("Today's", "E"), row.takeLast(2))
    }

    @Test
    fun `the Nepali word of a Roman spelling is first and the Nepali date follows`() {
        val row = row("aaja", listOf("आज", "aaja"), isTransliterated = true)
        assertEquals(listOf("आज", "२०८३ पुस १५"), row.take(2))
        assertEquals(listOf("aaja", "E"), row.takeLast(2))
    }

    @Test
    fun `every spelling that is read as the Nepali word gives the date`() {
        for (typed in listOf("aaj", "aj", "aja", "Aaj")) {
            assertEquals(listOf("आज", "२०८३ पुस १५"), row(typed, listOf("आज", typed), true).take(2), typed)
        }
        assertEquals(listOf("E", "आजको"), row("aajako", listOf("आजको"), isTransliterated = true))
    }

    @Test
    fun `the typed word is there even when the engine has none`() {
        assertEquals(listOf("मिति", "२०८३ पुस १५"), row("मिति", emptyList()).take(2))
    }

    @Test
    fun `every other word keeps its row`() {
        assertEquals(listOf("E", "hello"), row("hello", listOf("hello")))
        assertEquals(listOf("E", "gate"), row("gate", listOf("gate")))
    }

    @Test
    fun `a date is never committed by Space, removed or learned`() {
        for (date in DateSuggestionRow.candidatesFor("today", today, englishOnly = true)) {
            assertTrue(!date.isEligibleForAutoCommit && !date.isEligibleForUserRemoval)
            assertNull(date.sourceProvider)
        }
    }
}

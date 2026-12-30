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

import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.DateSuggestions

/** Puts today's date into the suggestion row of a word such as `today` or `आज`. */
internal object DateSuggestionRow {
    /**
     * @param epochDay today, as days since 1970-01-01 AD in the time zone of the device.
     * @param reading the Nepali word that is first for [word], when the engine transliterates it.
     */
    fun candidatesFor(
        word: String,
        epochDay: Long,
        englishOnly: Boolean,
        reading: String? = null,
    ): List<DateSuggestionCandidate> =
        DateSuggestions.forWord(word, BikramSambatCalendar.adFromEpochDay(epochDay), englishOnly, reading)
            .map { DateSuggestionCandidate(it) }

    /**
     * The whole row. Without [dates] it is the emoji followed by the words, as for every other word.
     * With dates the word comes first, then the dates, the other words and the emoji.
     *
     * @param isTransliterated the engine decides which word is first (`aaja` gives `आज`). Otherwise
     *   it is the word as [typed].
     */
    fun build(
        typed: String,
        words: List<SuggestionCandidate>,
        dates: List<DateSuggestionCandidate>,
        emoji: List<SuggestionCandidate>,
        isTransliterated: Boolean,
    ): List<SuggestionCandidate> {
        if (dates.isEmpty()) return emoji + words
        val first = words.firstOrNull { isTransliterated || it.text.toString() == typed }
            ?: WordSuggestionCandidate(text = typed, isEligibleForUserRemoval = false)
        return DateSuggestions.insertInto(listOf(first) + words.filter { it !== first }, dates) + emoji
    }
}

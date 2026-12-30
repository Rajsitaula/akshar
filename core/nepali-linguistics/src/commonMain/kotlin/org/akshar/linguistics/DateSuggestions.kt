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

/**
 * Today's date as suggestions, for the words people type when they are about to write one.
 *
 * `today` and `date` give the Gregorian date; `मिति`, `आज`, `गते` and their usual Roman spellings
 * give the Bikram Sambat date, and so does every other spelling that the engine reads as one of
 * them (`aaj`, `aj`, `mitee`). The caller passes the day, because which day it is depends on the
 * clock of the device. Nothing here is a word: a date is never committed on Space and never learned.
 */
object DateSuggestions {
    private val GREGORIAN_WORDS = setOf("today", "date")

    private val NEPALI_WORDS = setOf(
        "मिति", "आज", "गते",
        "miti", "aaja", "aja", "gate", "gatey",
    )

    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    /**
     * The ways to write [today] for the typed [word], best first. Empty for every other word, and
     * for a day outside the Bikram Sambat table when [word] asks for a Nepali date.
     *
     * @param englishOnly the user types on an English layout, where `gate` is the English word.
     * @param reading the Nepali word the engine puts first for [word], if it transliterates.
     */
    fun forWord(
        word: String,
        today: AdDate,
        englishOnly: Boolean = false,
        reading: String? = null,
    ): List<String> {
        val typed = word.trim().lowercase()
        val key = if (typed in GREGORIAN_WORDS || typed in NEPALI_WORDS || reading == null) typed else reading
        return when {
            key in GREGORIAN_WORDS -> gregorian(today)
            key !in NEPALI_WORDS || (englishOnly && key == "gate") -> emptyList()
            today !in BikramSambatCalendar.SUPPORTED_AD_RANGE -> emptyList()
            else -> bikramSambat(BikramSambatCalendar.adToBs(today))
        }
    }

    /** The suggestion [row] with [dates] behind its first word, which stays first. */
    fun <T> insertInto(row: List<T>, dates: List<T>): List<T> =
        if (dates.isEmpty()) row else row.take(1) + dates + row.drop(1)

    private fun gregorian(date: AdDate): List<String> {
        val month = MONTHS[date.month - 1]
        val weekday = BikramSambatCalendar.WEEKDAY_NAMES_ENGLISH[BikramSambatCalendar.dayOfWeek(date)]
        val day = date.day.toString().padStart(2, '0')
        val monthNumber = date.month.toString().padStart(2, '0')
        return listOf(
            date.toString(),
            "${date.day} $month ${date.year}",
            "$month ${date.day}, ${date.year}",
            "$weekday, ${date.day} $month ${date.year}",
            "$day/$monthNumber/${date.year}",
            "${date.day} ${month.take(3)} ${date.year}",
        ).distinct()
    }

    private fun bikramSambat(date: BsDate): List<String> {
        val month = BikramSambatCalendar.MONTH_NAMES_NEPALI[date.month - 1]
        val day = DevanagariScript.toNepaliDigits(date.day.toString())
        return listOf(
            BikramSambatCalendar.formatNepali(date),
            BikramSambatCalendar.formatNepaliNumeric(date),
            "$month $day गते",
            BikramSambatCalendar.formatNepaliWithWeekday(date),
            date.toString(),
            BikramSambatCalendar.formatEnglish(date),
        )
    }
}

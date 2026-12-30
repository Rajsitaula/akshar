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

@file:OptIn(ExperimentalJsExport::class)

package org.akshar.linguistics.web

import org.akshar.linguistics.AdDate
import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.BsDate
import org.akshar.linguistics.DateSuggestions
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.NepaliSnippets
import org.akshar.linguistics.PreetiUnicodeConverter
import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.NepaliDigits

// The keyboard's tools: calendar, Preeti, snippets, digits. No state and no dictionary.

/** A calendar day. [weekday]: 0 is Sunday. */
@JsExport
external interface CalendarDate {
    var year: Int
    var month: Int
    var day: Int
    var weekday: Int
}

/** A Bikram Sambat day with the texts the app shows for it. */
@JsExport
external interface BsCalendarDate : CalendarDate {
    var monthNepali: String
    var monthEnglish: String
    var weekdayNepali: String
    var weekdayEnglish: String
    var formattedNepali: String
    var formattedNepaliNumeric: String
    var formattedEnglish: String
}

@JsExport
external interface BsMonthDay {
    var day: Int
    var dayNepali: String
    var weekday: Int
    var ad: CalendarDate
}

/** One month to draw: [firstWeekday] empty cells (0 is Sunday), then [days]. */
@JsExport
external interface BsMonthGrid {
    var year: Int
    var month: Int
    var monthNepali: String
    var monthEnglish: String
    var firstWeekday: Int
    var days: Array<BsMonthDay>
}

@JsExport
external interface Snippet {
    var text: String
    var hint: String
    var category: String
}

private fun adDateOf(date: AdDate): CalendarDate = plain {
    year = date.year
    month = date.month
    day = date.day
    weekday = BikramSambatCalendar.dayOfWeek(date)
}

private fun bsDateOf(date: BsDate): BsCalendarDate = plain {
    year = date.year
    month = date.month
    day = date.day
    weekday = BikramSambatCalendar.dayOfWeek(date)
    monthNepali = BikramSambatCalendar.MONTH_NAMES_NEPALI[date.month - 1]
    monthEnglish = BikramSambatCalendar.MONTH_NAMES_ENGLISH[date.month - 1]
    weekdayNepali = BikramSambatCalendar.weekdayNepali(date)
    weekdayEnglish = BikramSambatCalendar.weekdayEnglish(date)
    formattedNepali = BikramSambatCalendar.formatNepali(date)
    formattedNepaliNumeric = BikramSambatCalendar.formatNepaliNumeric(date)
    formattedEnglish = BikramSambatCalendar.formatEnglish(date)
}

/** The Bikram Sambat date of a Gregorian day, or `null` for a day that does not exist or is outside BS 1970 to 2100. */
@JsExport
fun adToBs(year: Int, month: Int, day: Int): BsCalendarDate? {
    if (month !in 1..12 || day !in 1..BikramSambatCalendar.daysInGregorianMonth(year, month)) return null
    val date = AdDate(year, month, day)
    if (date !in BikramSambatCalendar.SUPPORTED_AD_RANGE) return null
    return bsDateOf(BikramSambatCalendar.adToBs(date))
}

/** The Gregorian date of a Bikram Sambat day, or `null` for a day that does not exist or is outside BS 1970 to 2100. */
@JsExport
fun bsToAd(year: Int, month: Int, day: Int): CalendarDate? {
    val date = BsDate(year, month, day)
    return if (BikramSambatCalendar.isValid(date)) adDateOf(BikramSambatCalendar.bsToAd(date)) else null
}

/**
 * Today's Bikram Sambat date. The page passes its own Gregorian date (`getFullYear()`,
 * `getMonth() + 1`, `getDate()`), because which day it is depends on the visitor's clock.
 */
@JsExport
fun bsCalendarToday(adYear: Int, adMonth: Int, adDay: Int): BsCalendarDate? = adToBs(adYear, adMonth, adDay)

/**
 * The ways to write the visitor's own day (Gregorian, as for [bsCalendarToday]) that belong to the
 * typed [word], best first: `today` gives `2026-12-30`, `aaja` gives `२०८३ पुस १५`. Empty for other words.
 * [reading] is the first word of the row for [word], so that every spelling of `आज` gets the date.
 */
@JsExport
fun dateSuggestions(word: String, adYear: Int, adMonth: Int, adDay: Int, reading: String? = null): Array<String> =
    DateSuggestions.forWord(word, AdDate(adYear, adMonth, adDay), reading = reading).toTypedArray()

/** One Bikram Sambat month, or `null` outside BS 1970 to 2100. */
@JsExport
fun bsMonthGrid(bsYear: Int, bsMonth: Int): BsMonthGrid? {
    if (!BikramSambatCalendar.isValid(BsDate(bsYear, bsMonth, 1))) return null
    return plain {
        year = bsYear
        month = bsMonth
        monthNepali = BikramSambatCalendar.MONTH_NAMES_NEPALI[bsMonth - 1]
        monthEnglish = BikramSambatCalendar.MONTH_NAMES_ENGLISH[bsMonth - 1]
        firstWeekday = BikramSambatCalendar.dayOfWeek(BsDate(bsYear, bsMonth, 1))
        days = Array(BikramSambatCalendar.daysInMonth(bsYear, bsMonth)) { index ->
            val gregorian = BikramSambatCalendar.bsToAd(BsDate(bsYear, bsMonth, index + 1))
            plain {
                day = index + 1
                dayNepali = DevanagariScript.toNepaliDigits((index + 1).toString())
                weekday = BikramSambatCalendar.dayOfWeek(gregorian)
                ad = adDateOf(gregorian)
            }
        }
    }
}

/** Text typed for the Preeti font, as Unicode. */
@JsExport
fun preetiToUnicode(text: String): String = PreetiUnicodeConverter.preetiToUnicode(text)

/** Unicode text for the Preeti font. Latin letters and ASCII digits have no place in that font. */
@JsExport
fun unicodeToPreeti(text: String): String = PreetiUnicodeConverter.unicodeToPreeti(text)

private fun snippetsOf(items: List<NepaliSnippets.Snippet>): Array<Snippet> = Array(items.size) { index ->
    plain {
        text = items[index].text
        hint = items[index].hint
        category = items[index].category.name.lowercase()
    }
}

@JsExport
fun getSnippets(): Array<Snippet> = snippetsOf(NepaliSnippets.all)

/** Snippets whose text or Romanized hint contains [query]; all of them for a blank query. */
@JsExport
fun searchSnippets(query: String): Array<Snippet> = snippetsOf(NepaliSnippets.search(query))

/** Rewrites the digits of [text] as `०` to `९` ([toNepali]) or as `0` to `9`. */
@JsExport
fun convertNumerals(text: String, toNepali: Boolean): String =
    NepaliDigits.convert(text, if (toNepali) DigitSystem.DEVANAGARI else DigitSystem.INTERNATIONAL)

/**
 * A number in Devanagari digits with Nepali grouping: `1234567.5` gives `१२,३४,५६७.५`. Takes digits
 * as text, so no figure is lost to floating point. `null` when [value] is not a written number.
 */
@JsExport
fun formatNepaliNumber(value: String): String? =
    NepaliDigits.parse(value.trim())?.let { NepaliDigits.format(it, DigitSystem.DEVANAGARI, grouping = true) }

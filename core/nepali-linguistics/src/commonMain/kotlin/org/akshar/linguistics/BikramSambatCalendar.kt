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

/** A Bikram Sambat (BS) date: [month] 1..12 (1 = Baisakh), [day] 1..32. */
data class BsDate(val year: Int, val month: Int, val day: Int) : Comparable<BsDate> {
    override fun compareTo(other: BsDate): Int =
        compareValuesBy(this, other, BsDate::year, BsDate::month, BsDate::day)

    override fun toString(): String =
        "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
}

/** A proleptic Gregorian (AD) date: [month] 1..12, [day] 1..31. */
data class AdDate(val year: Int, val month: Int, val day: Int) : Comparable<AdDate> {
    override fun compareTo(other: AdDate): Int =
        compareValuesBy(this, other, AdDate::year, AdDate::month, AdDate::day)

    override fun toString(): String =
        "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
}

/**
 * Bikram Sambat ↔ Gregorian conversion and Nepali date formatting, in pure Kotlin (no `java.time`),
 * so Android and iOS share exactly the same calendar.
 *
 * Supported range: BS [SUPPORTED_RANGE] (1970-01-01 BS = 1913-04-13 AD, the epoch, up to the end of
 * 2100 BS = 2044-04-12 AD).
 *
 * Month lengths: Nepali month lengths are set by the official panchang (Nepal Panchang Nirnayak
 * Samiti) and cannot be computed by a simple rule. The table below was reconciled from four
 * independent open-source datasets (the `bikram-sambat` npm package, `nepali-datetime`/OpenSource
 * Nepal, `pyBSDate` and the `bikram_sambat` PyPI package) by per-year majority vote, ties resolved in
 * favour of `nepali-datetime`. All four agree on every *year length* for 1970–2091, so year
 * boundaries are robust; a handful of past years differ only in how days are split between months.
 * Years after ~2090 BS are projections and may be revised when official calendars are published.
 * The table is verified against well-known dates (e.g. 2072-01-12 BS = 2015-04-25 AD, the Gorkha
 * earthquake) in `BikramSambatCalendarTest`.
 */
object BikramSambatCalendar {

    /** Supported Bikram Sambat years. */
    val SUPPORTED_RANGE: IntRange = 1970..2100

    /** 1970-01-01 BS. */
    val EPOCH_BS: BsDate = BsDate(1970, 1, 1)

    /** 1913-04-13 AD, the Gregorian date of [EPOCH_BS]. */
    val EPOCH_AD: AdDate = AdDate(1913, 4, 13)

    /** Nepali month names as used on Nepal's official calendar (बैशाख … चैत). */
    val MONTH_NAMES_NEPALI: List<String> = listOf(
        "बैशाख", "जेठ", "असार", "साउन", "भदौ", "असोज", "कात्तिक", "मंसिर", "पुस", "माघ", "फागुन", "चैत",
    )

    /** Common English spellings of the month names. */
    val MONTH_NAMES_ENGLISH: List<String> = listOf(
        "Baisakh", "Jestha", "Asar", "Shrawan", "Bhadra", "Ashwin", "Kartik", "Mangsir", "Poush", "Magh", "Falgun", "Chaitra",
    )

    /** Weekday names, Sunday first (आइतबार … शनिबार). */
    val WEEKDAY_NAMES_NEPALI: List<String> = listOf(
        "आइतबार", "सोमबार", "मंगलबार", "बुधबार", "बिहीबार", "शुक्रबार", "शनिबार",
    )

    val WEEKDAY_NAMES_ENGLISH: List<String> = listOf(
        "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
    )

    /**
     * Month lengths per BS year from 1970: one digit per month, value = days − 29
     * (`0` = 29 … `3` = 32), Baisakh first.
     */
    private val MONTH_TABLE: Array<String> = arrayOf(
        "223222101011", "223231101011", "232321110012", "132321110102", "223222101011", // 1970–1974
        "223321101011", "232321110012", "132321110102", "223222101011", "223321101011", // 1975–1979
        "232321110012", "222322011011", "223222101011", "223321101011", "232321110012", // 1980–1984
        "222322011011", "223222101011", "232321101011", "232321110012", "222322011011", // 1985–1989
        "223222101011", "232321110011", "232321110102", "223222101011", "223222101011", // 1990–1994
        "232321110011", "232321110102", "223222101011", "223222101011", "232321110012", // 1995–1999
        "132321110102", "223222101011", "223321101011", "232321110012", "132321110102", // 2000–2004
        "223222101011", "223321101011", "232321110012", "222322011002", "223222101011", // 2005–2009
        "223321101011", "232321110012", "222322011011", "223222101011", "223321101011", // 2010–2014
        "232321110012", "222322011011", "223222101011", "232321101011", "232321110102", // 2015–2019
        "222322101011", "223222101011", "232321110011", "232321110102", "222322101011", // 2020–2024
        "223222101011", "232321110012", "132321110102", "223222101011", "223231101011", // 2025–2029
        "232321110012", "132321110102", "223222101011", "223321101011", "232321110012", // 2030–2034
        "132322011002", "223222101011", "223321101011", "232321110012", "222322011011", // 2035–2039
        "223222101011", "223321101011", "232321110012", "222322011011", "223222101011", // 2040–2044
        "232321101011", "232321110012", "222322101011", "223222101011", "232321110011", // 2045–2049
        "232321110102", "222322101011", "223222101011", "232321110011", "232321110102", // 2050–2054
        "223222101011", "223231101011", "232321110012", "132321110102", "223222101011", // 2055–2059
        "223321101011", "232321110012", "132322010102", "223222101011", "223321101011", // 2060–2064
        "232321110012", "222322011002", "223222101011", "223321101011", "232321110012", // 2065–2069
        "222322011011", "223222101011", "232321101011", "232321110012", "222322101011", // 2070–2074
        "223222101011", "232321110011", "232321110102", "222322101011", "223222101011", // 2075–2079
        "232321110011", "232321110102", "223222101011", "223222101011", "223221110111", // 2080–2084
        "232312110111", "132321110111", "223222110111", "123312110111", "132321110111", // 2085–2089
        "132321110111", "223222110111", "123321110111", "132321110111", "223221110111", // 2090–2094
        "223222101111", "123321101011", "232321110111", "223222010102", "223222100111", // 2095–2099
        "232312101011", // 2100
    )

    /** Day offset (from the epoch) of Baisakh 1 of each year, plus one sentinel at the end. */
    private val YEAR_START: IntArray = IntArray(MONTH_TABLE.size + 1).also { starts ->
        for (i in MONTH_TABLE.indices) {
            var total = 0
            for (c in MONTH_TABLE[i]) total += 29 + (c - '0')
            starts[i + 1] = starts[i] + total
        }
    }

    /** Days since 1970-01-01 AD of [EPOCH_AD]. */
    private val EPOCH_AD_EPOCH_DAY: Long = epochDayOf(EPOCH_AD)

    init {
        check(MONTH_TABLE.size == SUPPORTED_RANGE.last - SUPPORTED_RANGE.first + 1)
    }

    fun isSupportedYear(year: Int): Boolean = year in SUPPORTED_RANGE

    /** Number of days in BS [month] (1..12) of [year]. */
    fun daysInMonth(year: Int, month: Int): Int {
        require(year in SUPPORTED_RANGE) { "BS year $year outside $SUPPORTED_RANGE" }
        require(month in 1..12) { "Invalid month $month" }
        return 29 + (MONTH_TABLE[year - SUPPORTED_RANGE.first][month - 1] - '0')
    }

    fun daysInYear(year: Int): Int {
        require(year in SUPPORTED_RANGE) { "BS year $year outside $SUPPORTED_RANGE" }
        val i = year - SUPPORTED_RANGE.first
        return YEAR_START[i + 1] - YEAR_START[i]
    }

    fun isValid(date: BsDate): Boolean =
        date.year in SUPPORTED_RANGE && date.month in 1..12 && date.day in 1..daysInMonth(date.year, date.month)

    /** First and last convertible Gregorian dates. */
    val SUPPORTED_AD_RANGE: ClosedRange<AdDate>
        get() = EPOCH_AD..adFromEpochDay(EPOCH_AD_EPOCH_DAY + YEAR_START.last() - 1)

    /** Days between [EPOCH_BS] and [date]. */
    private fun daysFromEpoch(date: BsDate): Int {
        require(isValid(date)) { "Invalid or unsupported BS date $date" }
        val yi = date.year - SUPPORTED_RANGE.first
        var days = YEAR_START[yi]
        for (m in 1 until date.month) days += daysInMonth(date.year, m)
        return days + date.day - 1
    }

    private fun bsFromEpochOffset(offset: Int): BsDate {
        require(offset >= 0 && offset < YEAR_START.last()) { "Date outside the supported range" }
        // Binary search for the year.
        var lo = 0
        var hi = MONTH_TABLE.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (YEAR_START[mid] <= offset) lo = mid else hi = mid - 1
        }
        val year = SUPPORTED_RANGE.first + lo
        var rest = offset - YEAR_START[lo]
        var month = 1
        while (true) {
            val len = daysInMonth(year, month)
            if (rest < len) break
            rest -= len
            month++
        }
        return BsDate(year, month, rest + 1)
    }

    /** Converts a BS date to the Gregorian calendar. */
    fun bsToAd(date: BsDate): AdDate = adFromEpochDay(EPOCH_AD_EPOCH_DAY + daysFromEpoch(date))

    /** Converts a Gregorian date to Bikram Sambat. */
    fun adToBs(date: AdDate): BsDate {
        val offset = epochDayOf(date) - EPOCH_AD_EPOCH_DAY
        require(offset >= 0 && offset < YEAR_START.last()) { "AD date $date outside the supported range" }
        return bsFromEpochOffset(offset.toInt())
    }

    /** BS date of the given day count since 1970-01-01 AD (e.g. from the platform clock). */
    fun bsFromEpochDay(epochDay: Long): BsDate = adToBs(adFromEpochDay(epochDay))

    /** Day of week of [date]: 0 = Sunday (आइतबार) … 6 = Saturday (शनिबार). */
    fun dayOfWeek(date: BsDate): Int = dayOfWeek(bsToAd(date))

    /** Day of week of a Gregorian [date]: 0 = Sunday … 6 = Saturday. */
    fun dayOfWeek(date: AdDate): Int = (((epochDayOf(date) + 4) % 7 + 7) % 7).toInt() // 1970-01-01 was a Thursday

    fun weekdayNepali(date: BsDate): String = WEEKDAY_NAMES_NEPALI[dayOfWeek(date)]

    fun weekdayEnglish(date: BsDate): String = WEEKDAY_NAMES_ENGLISH[dayOfWeek(date)]

    /** `२०८३ पुस ४` */
    fun formatNepali(date: BsDate): String =
        "${DevanagariScript.toNepaliDigits(date.year.toString())} ${MONTH_NAMES_NEPALI[date.month - 1]} " +
            DevanagariScript.toNepaliDigits(date.day.toString())

    /** `२०८३/०९/०४` */
    fun formatNepaliNumeric(date: BsDate): String = DevanagariScript.toNepaliDigits(
        "${date.year}/${date.month.toString().padStart(2, '0')}/${date.day.toString().padStart(2, '0')}",
    )

    /** `2083 Poush 4` */
    fun formatEnglish(date: BsDate): String = "${date.year} ${MONTH_NAMES_ENGLISH[date.month - 1]} ${date.day}"

    /** `शनिबार, २०८३ पुस ४` */
    fun formatNepaliWithWeekday(date: BsDate): String = "${weekdayNepali(date)}, ${formatNepali(date)}"

    // ------------------------------------------------------------ Gregorian arithmetic (proleptic)

    /** Days since 1970-01-01 AD (Howard Hinnant's `days_from_civil`). */
    fun epochDayOf(date: AdDate): Long {
        require(date.month in 1..12 && date.day in 1..daysInGregorianMonth(date.year, date.month)) { "Invalid AD date $date" }
        val y = (if (date.month <= 2) date.year - 1 else date.year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (date.month + 9) % 12
        val doy = (153 * mp + 2) / 5 + date.day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    /** Gregorian date of the given day count since 1970-01-01 AD (`civil_from_days`). */
    fun adFromEpochDay(epochDay: Long): AdDate {
        val z = epochDay + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val year = (yoe + era * 400 + if (month <= 2) 1 else 0).toInt()
        return AdDate(year, month, day)
    }

    fun isGregorianLeapYear(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

    fun daysInGregorianMonth(year: Int, month: Int): Int = when (month) {
        2 -> if (isGregorianLeapYear(year)) 29 else 28
        4, 6, 9, 11 -> 30
        in 1..12 -> 31
        else -> throw IllegalArgumentException("Invalid month $month")
    }
}

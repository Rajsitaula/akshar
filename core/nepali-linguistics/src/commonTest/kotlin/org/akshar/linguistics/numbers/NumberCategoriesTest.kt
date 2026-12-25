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


package org.akshar.linguistics.numbers

import org.akshar.linguistics.AdDate
import org.akshar.linguistics.BsDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every typed category: its parser, its formatter in words and in digits, and the round trip between them. */
class NumberCategoriesTest {

    private val engine = NepaliNumberEngine
    private val international = NumberOptions(digits = DigitSystem.INTERNATIONAL)
    private val symbols = NumberOptions(
        currency = CurrencyForm.SYMBOL, percent = PercentForm.SYMBOL, time = TimeForm.CLOCK,
    )

    /** Words and digits of [expression] must both read back as [expression]. */
    private fun roundTrip(expression: NumberExpression) {
        val words = engine.words(expression)
        assertEquals(expression, engine.parse(words), "words: $words")
        for (options in listOf(NumberOptions.DEFAULT, international, symbols)) {
            val digits = engine.digits(expression, options)
            assertEquals(expression, engine.parse(digits), "digits: $digits")
        }
    }

    private fun parses(text: String, expected: NumberExpression) = assertEquals(expected, engine.parse(text), text)

    @Test
    fun plainNumbers() {
        parses("पाँच सय", NumberExpression.Plain(500))
        parses("५००", NumberExpression.Plain(500))
        parses("500", NumberExpression.Plain(500))
        parses("१,२३,४५,६७८", NumberExpression.Plain(12_345_678))
        parses("२ लाख", NumberExpression.Plain(200_000))
        parses("२ लाख ५० हजार", NumberExpression.Plain(250_000))
        parses("२.५ करोड", NumberExpression.Plain(25_000_000))
        parses("५ हजार ५ सय ५०", NumberExpression.Plain(5_550))
        parses("माइनस पाँच", NumberExpression.Plain(5, negative = true))
        parses("-५", NumberExpression.Plain(5, negative = true))
        parses("माइनस ५", NumberExpression.Plain(5, negative = true))
        assertEquals("१२,३४५", engine.digits(NumberExpression.Plain(12_345)))
        assertEquals("12,345", engine.digits(NumberExpression.Plain(12_345), international))
        assertEquals("12345", engine.digits(NumberExpression.Plain(12_345), international.copy(grouping = false)))
        assertEquals("बाह्र हजार तीन सय पैँतालीस", engine.words(NumberExpression.Plain(12_345)))
        assertEquals("माइनस बीस", engine.words(NumberExpression.Plain(20, negative = true)))
        for (value in listOf(
            0L, 7L, 99L, 100L, 2_081L, 100_000L, 98_76_54_321L,
        )) roundTrip(NumberExpression.Plain(value))
        roundTrip(NumberExpression.Plain(42, negative = true))
        for (bad in listOf(
            "", "पानी", "पाँच जना मान्छे", "२ लाख ५० करोड", "५ ५", "abc", "१2",
        )) assertNull(engine.parse(bad), bad)
    }

    @Test
    fun decimals() {
        parses("तीन दशमलव एक चार", NumberExpression.Decimal(NepaliDecimal(3, "14")))
        parses("शून्य दशमलव पाँच", NumberExpression.Decimal(NepaliDecimal(0, "5")))
        parses("तीन दशमलव पच्चीस", NumberExpression.Decimal(NepaliDecimal(3, "25")))
        parses("तीन पोइन्ट पाँच", NumberExpression.Decimal(NepaliDecimal(3, "5")))
        parses("एक सय दशमलव शून्य पाँच", NumberExpression.Decimal(NepaliDecimal(100, "05")))
        parses("३.१४", NumberExpression.Decimal(NepaliDecimal(3, "14")))
        parses("-0.5", NumberExpression.Decimal(NepaliDecimal(0, "5", negative = true)))
        assertEquals("तीन दशमलव एक चार", engine.words(NumberExpression.Decimal(NepaliDecimal(3, "14"))))
        assertEquals("३.१४", engine.digits(NumberExpression.Decimal(NepaliDecimal(3, "14"))))
        assertEquals("3.14", engine.digits(NumberExpression.Decimal(NepaliDecimal(3, "14")), international))
        roundTrip(NumberExpression.Decimal(NepaliDecimal(12_345, "678")))
        roundTrip(NumberExpression.Decimal(NepaliDecimal(0, "05")))
        roundTrip(NumberExpression.Decimal(NepaliDecimal(7, "50", negative = true)))
    }

    @Test
    fun fractionsAndMultiples() {
        parses("आधा", NumberExpression.Fraction(1, 2))
        parses("डेढ", NumberExpression.Fraction(3, 2))
        parses("अढाई", NumberExpression.Fraction(5, 2))
        parses("अढाइ", NumberExpression.Fraction(5, 2))
        parses("साढे पाँच", NumberExpression.Fraction(11, 2))
        parses("सवा दुई", NumberExpression.Fraction(9, 4))
        parses("पौने तीन", NumberExpression.Fraction(11, 4))
        parses("तिहाइ", NumberExpression.Fraction(1, 3))
        parses("दुई तिहाइ", NumberExpression.Fraction(2, 3))
        parses("चौथाइ", NumberExpression.Fraction(1, 4))
        parses("तीन चौथाइ", NumberExpression.Fraction(3, 4))
        parses("दुई चौथाइ", NumberExpression.Fraction(1, 2))
        parses("२/३", NumberExpression.Fraction(2, 3))
        parses("4/6", NumberExpression.Fraction(2, 3))
        assertEquals("साढे पाँच", engine.words(NumberExpression.Fraction(11, 2)))
        assertEquals("पौने तीन", engine.words(NumberExpression.Fraction(11, 4)))
        assertEquals("५.५", engine.digits(NumberExpression.Fraction(11, 2)))
        assertEquals("२/३", engine.digits(NumberExpression.Fraction(2, 3)))
        assertEquals(NepaliDecimal(2, "75"), NumberExpression.Fraction(11, 4).toDecimal())
        assertNull(NumberExpression.Fraction(2, 3).toDecimal())
        val fractions = listOf(
            1L to 2L, 3L to 2L, 5L to 2L, 7L to 2L, 41L to 2L, 1L to 4L, 3L to 4L, 5L to 4L, 7L to 4L,
            1L to 3L, 2L to 3L, 4L to 3L,
        )
        for (fraction in fractions) {
            val expression = NumberExpression.Fraction(fraction.first, fraction.second)
            assertEquals(expression, engine.parse(engine.words(expression)), engine.words(expression))
        }
        // A fraction that is a whole number is a plain number.
        parses("साढे तीन सय", NumberExpression.Plain(350))
    }

    @Test
    fun ordinals() {
        parses("पहिलो", NumberExpression.Ordinal(1))
        parses("पाँचौँ", NumberExpression.Ordinal(5))
        parses("एक सय एकौँ", NumberExpression.Ordinal(101))
        parses("१२औँ", NumberExpression.Ordinal(12))
        parses("5औं", NumberExpression.Ordinal(5))
        assertEquals("पहिलो", engine.digits(NumberExpression.Ordinal(1)))
        assertEquals("१२औँ", engine.digits(NumberExpression.Ordinal(12)))
        assertEquals("12औँ", engine.digits(NumberExpression.Ordinal(12), international))
        for (rank in listOf(
            1L, 4L, 5L, 6L, 9L, 10L, 21L, 60L, 99L, 100L, 256L,
        )) roundTrip(NumberExpression.Ordinal(rank))
    }

    @Test
    fun percentages() {
        parses("पचास प्रतिशत", NumberExpression.Percentage(NepaliDecimal(50)))
        parses("५० प्रतिशत", NumberExpression.Percentage(NepaliDecimal(50)))
        parses("५०%", NumberExpression.Percentage(NepaliDecimal(50)))
        parses("50 %", NumberExpression.Percentage(NepaliDecimal(50)))
        parses("बाह्र दशमलव पाँच प्रतिशत", NumberExpression.Percentage(NepaliDecimal(12, "5")))
        parses("सय प्रतिशत", NumberExpression.Percentage(NepaliDecimal(100)))
        assertEquals("पचास प्रतिशत", engine.words(NumberExpression.Percentage(NepaliDecimal(50))))
        assertEquals("५० प्रतिशत", engine.digits(NumberExpression.Percentage(NepaliDecimal(50))))
        assertEquals("५०%", engine.digits(NumberExpression.Percentage(NepaliDecimal(50)), symbols))
        roundTrip(NumberExpression.Percentage(NepaliDecimal(7, "25")))
        roundTrip(NumberExpression.Percentage(NepaliDecimal(100)))
    }

    @Test
    fun currencies() {
        val fiveHundred = NumberExpression.Currency(NepaliDecimal(500), CurrencyUnit.NPR)
        val forms = listOf(
            "पाँच सय रुपैयाँ", "५०० रुपैयाँ", "रु. ५००", "रु ५००", "रु.५००", "Rs 500", "Rs. 500", "NPR 500",
            "५०० रुपियाँ",
        )
        for (text in forms) {
            parses(text, fiveHundred)
        }
        parses("पाँच सय रुपैयाँ पचास पैसा", NumberExpression.Currency(NepaliDecimal(500, "50"), CurrencyUnit.NPR))
        parses("रु. ५००.५०", NumberExpression.Currency(NepaliDecimal(500, "50"), CurrencyUnit.NPR))
        parses("पचास पैसा", NumberExpression.Currency(NepaliDecimal(0, "50"), CurrencyUnit.NPR))
        parses("दश डलर", NumberExpression.Currency(NepaliDecimal(10), CurrencyUnit.USD))
        parses("$10", NumberExpression.Currency(NepaliDecimal(10), CurrencyUnit.USD))
        parses("दुई लाख रुपैयाँ", NumberExpression.Currency(NepaliDecimal(200_000), CurrencyUnit.NPR))
        parses("साढे तीन लाख रुपैयाँ", NumberExpression.Currency(NepaliDecimal(350_000), CurrencyUnit.NPR))
        assertEquals("पाँच सय रुपैयाँ", engine.words(fiveHundred))
        assertEquals("५०० रुपैयाँ", engine.digits(fiveHundred))
        assertEquals("रु. ५००", engine.digits(fiveHundred, symbols))
        assertEquals("रु. 1,25,000", engine.digits(NumberExpression.Currency(NepaliDecimal(125_000), CurrencyUnit.NPR),
            symbols.copy(digits = DigitSystem.INTERNATIONAL)))
        assertEquals("पाँच सय रुपैयाँ पचास पैसा",
            engine.words(NumberExpression.Currency(NepaliDecimal(500, "50"), CurrencyUnit.NPR)))
        roundTrip(fiveHundred)
        roundTrip(NumberExpression.Currency(NepaliDecimal(1_234, "05"), CurrencyUnit.NPR))
        roundTrip(NumberExpression.Currency(NepaliDecimal(0, "75"), CurrencyUnit.NPR))
        roundTrip(NumberExpression.Currency(NepaliDecimal(99), CurrencyUnit.USD))
    }

    @Test
    fun dates() {
        val full = NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, 2081, 1, 15)
        parses("दुई हजार एकासी साल वैशाख पन्ध्र गते", full)
        parses("२०८१ साल वैशाख १५ गते", full)
        parses("२०८१ बैशाख १५", full)
        parses("वि.सं. २०८१ वैशाख १५ गते", full)
        parses("वैशाख पन्ध्र गते", NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, null, 1, 15))
        parses("पन्ध्र गते", NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, null, null, 15))
        parses("२०८१ साल", NumberExpression.Date(CalendarKind.UNKNOWN, 2081, null, null))
        parses("वि.सं. २०८०", NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, 2080, null, null))
        parses("सन् दुई हजार चौबीस", NumberExpression.Date(CalendarKind.GREGORIAN, 2024, null, null))
        parses("१५ जनवरी २०२४", NumberExpression.Date(CalendarKind.GREGORIAN, 2024, 1, 15))
        parses("जनवरी १५", NumberExpression.Date(CalendarKind.GREGORIAN, null, 1, 15))
        parses("पन्ध्र तारिख", NumberExpression.Date(CalendarKind.GREGORIAN, null, null, 15))
        parses("२०८१/०१/१५", NumberExpression.Date(CalendarKind.UNKNOWN, 2081, 1, 15))
        parses("2024-12-24", NumberExpression.Date(CalendarKind.UNKNOWN, 2024, 12, 24))
        assertEquals("२०८१ साल बैशाख १५ गते", engine.digits(full))
        assertEquals("2081 साल बैशाख 15 गते", engine.digits(full, international))
        assertEquals("दुई हजार एकासी साल बैशाख पन्ध्र गते", engine.words(full))
        assertEquals("२०८१/०१/१५", engine.digits(NumberExpression.Date(CalendarKind.UNKNOWN, 2081, 1, 15)))
        // The calendar that already exists in the module does the conversion.
        assertEquals(AdDate(2024, 4, 27), full.toGregorian())
        assertEquals(BsDate(2081, 1, 15), NumberExpression.Date(CalendarKind.GREGORIAN, 2024, 4, 27).toBikramSambat())
        assertNull(NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, null, 1, 15).toGregorian())
        // Days that the month does not have are not dates.
        assertNull(engine.parse("२०८१ साल वैशाख ३२ गते"))
        assertNull(engine.parse("३१ फेब्रुअरी २०२४"))
        assertNull(engine.parse("चालीस गते"))
        for (month in 1..12) {
            roundTrip(NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, 2082, month, 1))
            roundTrip(NumberExpression.Date(CalendarKind.GREGORIAN, 2025, month, 28))
            roundTrip(NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, null, month, 29))
        }
        // Digits alone do not say which calendar: the written form reads back, the words name a month.
        val unknown = NumberExpression.Date(CalendarKind.UNKNOWN, 2081, 12, 30)
        assertEquals(unknown, engine.parse(engine.digits(unknown)))
        assertEquals("दुई हजार एकासी साल चैत तीस गते", engine.words(unknown))
        roundTrip(NumberExpression.Date(CalendarKind.BIKRAM_SAMBAT, null, null, 7))
    }

    @Test
    fun times() {
        parses("पाँच बजे", NumberExpression.Time(5, 0))
        parses("५ बजे", NumberExpression.Time(5, 0))
        parses("साढे पाँच बजे", NumberExpression.Time(5, 30))
        parses("सवा पाँच बजे", NumberExpression.Time(5, 15))
        parses("पौने छ बजे", NumberExpression.Time(5, 45))
        parses("डेढ बजे", NumberExpression.Time(1, 30))
        parses("पाँच बजेर तीस मिनेट", NumberExpression.Time(5, 30))
        parses("५:३०", NumberExpression.Time(5, 30))
        parses("५:३० बजे", NumberExpression.Time(5, 30))
        parses("बिहान सात बजे", NumberExpression.Time(7, 0, DayPeriod.MORNING))
        parses("बेलुका साढे छ बजे", NumberExpression.Time(6, 30, DayPeriod.EVENING))
        parses("राति १०:१५", NumberExpression.Time(10, 15, DayPeriod.NIGHT))
        assertEquals(18, NumberExpression.Time(6, 30, DayPeriod.EVENING).hour24)
        assertEquals(7, NumberExpression.Time(7, 0, DayPeriod.MORNING).hour24)
        assertEquals(14, NumberExpression.Time(2, 0, DayPeriod.DAY).hour24)
        assertEquals(22, NumberExpression.Time(10, 0, DayPeriod.NIGHT).hour24)
        assertEquals(2, NumberExpression.Time(2, 0, DayPeriod.NIGHT).hour24)
        assertEquals("साढे पाँच बजे", engine.words(NumberExpression.Time(5, 30)))
        assertEquals("पौने छ बजे", engine.words(NumberExpression.Time(5, 45)))
        assertEquals("पाँच बजेर बीस मिनेट", engine.words(NumberExpression.Time(5, 20)))
        assertEquals("५ बजेर ३० मिनेट", engine.digits(NumberExpression.Time(5, 30)))
        assertEquals("५:३० बजे", engine.digits(NumberExpression.Time(5, 30), symbols))
        assertEquals("बिहान 7 बजे", engine.digits(NumberExpression.Time(7, 0, DayPeriod.MORNING), international))
        assertNull(engine.parse("पच्चीस बजे"))
        assertNull(engine.parse("पाँच बजेर सत्तरी मिनेट"))
        for (hour in 1..12) for (minute in listOf(0, 5, 15, 30, 45, 59)) {
            roundTrip(NumberExpression.Time(hour, minute))
            roundTrip(NumberExpression.Time(hour, minute, DayPeriod.EVENING))
        }
    }

    @Test
    fun phoneNumbers() {
        val mobile = NumberExpression.Phone("9841234567", PhoneKind.MOBILE)
        parses("९८४१२३४५६७", mobile)
        parses("9841234567", mobile)
        parses("९८४१-२३४५६७", mobile)
        parses("+977 9841234567", mobile)
        parses("नौ आठ चार एक दुई तीन चार पाँच छ सात", mobile)
        parses("नौ आठ चार एक डबल दुई तीन चार पाँच छ", NumberExpression.Phone("9841223456", PhoneKind.MOBILE))
        parses("०१-४४१२३४५", NumberExpression.Phone("014412345", PhoneKind.LANDLINE))
        parses("+977-1-4412345", NumberExpression.Phone("014412345", PhoneKind.LANDLINE))
        parses("एक दुई तीन चार पाँच छ", NumberExpression.Phone("123456", PhoneKind.UNKNOWN))
        // A phone number is written digit by digit and is never grouped like an amount.
        assertEquals("९८४१२३४५६७", engine.digits(mobile))
        assertEquals("9841234567", engine.digits(mobile, international))
        assertEquals("नौ आठ चार एक दुई तीन चार पाँच छ सात", engine.words(mobile))
        assertTrue(',' !in engine.digits(mobile, NumberOptions(grouping = true)))
        roundTrip(mobile)
        roundTrip(NumberExpression.Phone("014412345", PhoneKind.LANDLINE))
        // Ten digits that are not a Nepali mobile number are an ordinary number.
        parses("१२३४५६७८९०", NumberExpression.Plain(1_234_567_890))
    }

    @Test
    fun measurements() {
        val kilo = assertNotNull(NepaliNumberMarkers.unitOf("किलो"))
        val ropani = assertNotNull(NepaliNumberMarkers.unitOf("रोपनी"))
        parses("पाँच किलो", NumberExpression.Measurement(NepaliDecimal(5), kilo))
        parses("५ किलो", NumberExpression.Measurement(NepaliDecimal(5), kilo))
        parses("साढे पाँच किलो", NumberExpression.Measurement(NepaliDecimal(5, "5"), kilo))
        parses("डेढ किलो", NumberExpression.Measurement(NepaliDecimal(1, "5"), kilo))
        parses("तीन रोपनी", NumberExpression.Measurement(NepaliDecimal(3), ropani))
        assertTrue(ropani.traditional)
        assertEquals(MeasureKind.AREA, ropani.kind)
        assertEquals("पाँच किलो", engine.words(NumberExpression.Measurement(NepaliDecimal(5), kilo)))
        assertEquals("५.५ किलो", engine.digits(NumberExpression.Measurement(NepaliDecimal(5, "5"), kilo)))
        val squareFeet = engine.parse("पाँच सय वर्ग फिट") as NumberExpression.Measurement
        assertEquals("वर्ग फिट", squareFeet.unit.word)
        assertEquals(NepaliDecimal(500), squareFeet.amount)
        roundTrip(squareFeet)
        val named = listOf(
            "किलो", "ग्राम", "मिटर", "किलोमिटर", "लिटर", "घण्टा", "रोपनी", "आना", "तोला", "धुर", "कट्ठा", "बिघा",
            "पाथी", "माना", "मिनेट", "दिन", "वर्ष", "डिग्री",
        )
        for (word in named) {
            val unit = assertNotNull(NepaliNumberMarkers.unitOf(word), word)
            roundTrip(NumberExpression.Measurement(NepaliDecimal(12), unit))
            roundTrip(NumberExpression.Measurement(NepaliDecimal(2, "5"), unit))
        }
        // `वाट` is a unit; `बाट` is the postposition "from" and must not be read as one.
        assertNotNull(NepaliNumberMarkers.unitOf("वाट"))
        assertNull(NepaliNumberMarkers.unitOf("बाट"))
        assertNull(engine.parse("पाँच बाट"))
    }
}

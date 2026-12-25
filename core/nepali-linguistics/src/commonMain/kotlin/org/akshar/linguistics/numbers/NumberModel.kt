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
import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.BsDate

/** How much of the spoken or typed number words becomes digits. */
enum class NumberStyle {
    /** Number words stay words. Digits that are already there stay digits. */
    KEEP_WORDS,

    /** Digits where the form is clearly numeric, words where the word reads as a word. The default. */
    DIGITS_WHERE_NUMERIC,

    /** Every quantity becomes digits. Fixed expressions and an indefinite `एक` still stay words. */
    ALWAYS_DIGITS,
}

/** Which digits a converted number is written with. A single number never mixes the two. */
enum class DigitSystem {
    /** `०` to `९`. */
    DEVANAGARI,

    /** `0` to `9`. */
    INTERNATIONAL,

    /** The digits the nearest number of the same text already uses, Devanagari when there is none. */
    FOLLOW_TEXT,
}

/** `५०० रुपैयाँ` or `रु. ५००`. */
enum class CurrencyForm { WORD, SYMBOL }

/** `५० प्रतिशत` or `५०%`. */
enum class PercentForm { WORD, SYMBOL }

/** `साढे ५ बजे` and `५ बजेर ३० मिनेट`, or `५:३० बजे` and `५:३०`. */
enum class TimeForm { WORDS, CLOCK }

/** `२,००,०००` or `२ लाख` for an exact multiple of लाख, करोड, अर्ब or खर्ब. */
enum class LargeNumberForm { DIGITS, SCALE_WORD }

/** Everything the caller can choose. The defaults are the conservative behaviour described in NUMBERS.md. */
data class NumberOptions(
    val style: NumberStyle = NumberStyle.DIGITS_WHERE_NUMERIC,
    val digits: DigitSystem = DigitSystem.FOLLOW_TEXT,
    /** Nepali grouping (`1,23,45,678`) for whole parts of five digits and more. Never for phone numbers. */
    val grouping: Boolean = true,
    val currency: CurrencyForm = CurrencyForm.WORD,
    val percent: PercentForm = PercentForm.WORD,
    val time: TimeForm = TimeForm.WORDS,
    val large: LargeNumberForm = LargeNumberForm.SCALE_WORD,
    /** Rewrite digits that are already in the text into [digits]. Off: existing digits are never touched. */
    val convertExistingDigits: Boolean = false,
) {
    companion object {
        val DEFAULT: NumberOptions = NumberOptions()
        val KEEP_WORDS: NumberOptions = NumberOptions(style = NumberStyle.KEEP_WORDS)
        val ALWAYS_DIGITS: NumberOptions = NumberOptions(style = NumberStyle.ALWAYS_DIGITS)
    }
}

/** The typed categories. Each has a parser and a formatter in [NepaliNumberEngine]. */
enum class NumberCategory { PLAIN, DECIMAL, FRACTION, ORDINAL, PERCENTAGE, CURRENCY, DATE, TIME, PHONE, MEASUREMENT }

/**
 * The named rules. Every decision the normalizer takes about a number in a text carries one of them, so that
 * a wrong conversion can be traced to the rule that made it.
 */
enum class NumberRule(val converts: Boolean) {
    // Rules that write digits.
    /** A number of two or more words: `एक हजार पाँच सय`. */
    COMPOUND_NUMBER(true),

    /** An amount with a currency word or sign: `पाँच सय रुपैयाँ`. */
    CURRENCY_AMOUNT(true),

    /** `पचास प्रतिशत`. */
    PERCENTAGE(true),

    /** A number with a unit of measurement: `पाँच किलो`, `तीन रोपनी`. */
    MEASUREMENT(true),

    /** `पाँच बजे`, `साढे पाँच बजे`, `पाँच बजेर तीस मिनेट`. */
    CLOCK_TIME(true),

    /** A day with `गते` or `तारिख`, or next to a month name. */
    DATE(true),

    /** `तीन दशमलव एक चार`. */
    DECIMAL(true),

    /** `माइनस पाँच`. */
    NEGATIVE_NUMBER(true),

    /** Six or more digit words in a row that match a Nepali phone number. Never grouped. */
    PHONE_NUMBER(true),

    /** Six or more digit words in a row that are not a phone number. Never grouped. */
    DIGIT_SEQUENCE(true),

    /** A quantity that only [NumberStyle.ALWAYS_DIGITS] writes as digits. */
    ALWAYS_DIGITS_STYLE(true),

    /** Existing digits rewritten into the requested digit system. */
    DIGIT_SYSTEM(true),

    // Rules that keep the words.
    /** The caller asked for words. */
    KEEP_WORDS_STYLE(false),

    /** A number of one word in running text: `बीस जना`, `सात दिन`. */
    SINGLE_WORD_NUMBER(false),

    /** `एक` as "a, some": `एक दिन`, `एक जना मान्छे`. */
    EK_INDEFINITE(false),

    /** A fixed expression or idiom: `एक आपसमा`, `सात समुद्र पारि`. */
    FIXED_EXPRESSION(false),

    /** Two neighbouring numbers that mean "about": `दुई चार कुरा`, `चार पाँच दिन`, and `एक एक`. */
    APPROXIMATE_PAIR(false),

    /** `सयौँ`, `हजारौँ`, `लाखौँ`: an indefinite large number. */
    APPROXIMATE_PLURAL(false),

    /** `पहिलो`, `दोस्रो`, `पाँचौँ` in running text. */
    ORDINAL_IN_PROSE(false),

    /** A number word inside a name or title: `सात दोबाटो`. */
    NAME_OR_TITLE(false),

    /** `छ` as the verb "is", not the number six. */
    CHA_COPULA(false),

    /** `आधा`, `डेढ`, `साढे तीन`, `दुई तिहाइ` without a unit that asks for digits. */
    FRACTION_WORD(false),

    /** A scale word after digits or a word in front of digits: `२ लाख`, `साढे ५ बजे`. Already written. */
    WRITTEN_WITH_DIGITS(false),

    /** Number words that do not make one well-formed number. Left as they were. */
    UNSURE(false),
}

/** One decision of [NepaliNumberEngine.analyze]: the span `[start, end)` of the input and what happened to it. */
data class NumberDecision(
    val start: Int,
    val end: Int,
    val category: NumberCategory,
    val rule: NumberRule,
    /** The text written in place of the span, or `null` when the span was kept. */
    val replacement: String?,
)

/** The output text and the decisions that produced it. Nothing here is stored by the engine. */
data class NumberNormalization(val text: String, val decisions: List<NumberDecision>) {
    val changed: Boolean get() = decisions.any { it.replacement != null }
}

/**
 * An exact decimal amount: a sign, a whole part and the digits after the decimal point.
 * `fraction` keeps what was said or typed, so `3.50` stays `3.50`.
 */
data class NepaliDecimal(val whole: Long, val fraction: String = "", val negative: Boolean = false) {
    val isWhole: Boolean get() = fraction.isEmpty()

    /** `-3.14` with international digits and no grouping. */
    fun toPlainString(): String = buildString {
        if (negative) append('-')
        append(whole)
        if (fraction.isNotEmpty()) append('.').append(fraction)
    }

    /** `true` when both amounts are the same number: `3.5` and `3.50` are, `3.5` and `3.05` are not. */
    fun sameValue(other: NepaliDecimal): Boolean =
        whole == other.whole && fraction.trimEnd('0') == other.fraction.trimEnd('0') &&
            (negative == other.negative || (whole == 0L && fraction.trimEnd('0').isEmpty()))

    companion object {
        /** `quarters / 4` as a decimal: 22 is `5.5`, 7 is `1.75`. */
        fun ofQuarters(quarters: Long): NepaliDecimal = NepaliDecimal(
            quarters / 4,
            when ((quarters % 4).toInt()) {
                1 -> "25"
                2 -> "5"
                3 -> "75"
                else -> ""
            },
        )
    }
}

enum class CurrencyUnit(val word: String, val symbol: String, val minorWord: String?) {
    NPR("रुपैयाँ", "रु.", "पैसा"),
    INR("भारु", "भारु", "पैसा"),
    USD("डलर", "$", "सेन्ट"),
    EUR("युरो", "€", null),
    GBP("पाउन्ड", "£", null),
}

enum class CalendarKind { BIKRAM_SAMBAT, GREGORIAN, UNKNOWN }

/** बिहान, दिउँसो, बेलुका, राति. */
enum class DayPeriod(val word: String) { MORNING("बिहान"), DAY("दिउँसो"), EVENING("बेलुका"), NIGHT("राति") }

enum class PhoneKind { MOBILE, LANDLINE, UNKNOWN }

/** A number with its category, as [NepaliNumberEngine.parse] returns it. */
sealed class NumberExpression {
    abstract val category: NumberCategory

    /** A whole number. */
    data class Plain(val value: Long, val negative: Boolean = false) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.PLAIN
    }

    /** A number with digits after the decimal point. */
    data class Decimal(val value: NepaliDecimal) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.DECIMAL
    }

    /** `आधा` is 1/2, `साढे पाँच` is 11/2, `दुई तिहाइ` is 2/3. Always in lowest terms. */
    data class Fraction(val numerator: Long, val denominator: Long) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.FRACTION

        /** The decimal form when it is exact (denominator 2 or 4), otherwise `null`. */
        fun toDecimal(): NepaliDecimal? = when (denominator) {
            1L -> NepaliDecimal(numerator)
            2L -> NepaliDecimal.ofQuarters(numerator * 2)
            4L -> NepaliDecimal.ofQuarters(numerator)
            else -> null
        }
    }

    /** `पहिलो` is rank 1. */
    data class Ordinal(val rank: Long) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.ORDINAL
    }

    data class Percentage(val amount: NepaliDecimal) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.PERCENTAGE
    }

    /** The minor unit is folded into [amount]: `पाँच रुपैयाँ पचास पैसा` is 5.50. */
    data class Currency(val amount: NepaliDecimal, val unit: CurrencyUnit) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.CURRENCY
    }

    /** A date or a part of one. `month` is 1 to 12 in its own calendar. */
    data class Date(val calendar: CalendarKind, val year: Int?, val month: Int?, val day: Int?) :
        NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.DATE

        val isComplete: Boolean get() = year != null && month != null && day != null

        /** The Gregorian date of a complete Bikram Sambat date in the supported range, otherwise `null`. */
        fun toGregorian(): AdDate? {
            if (!isComplete) return null
            if (calendar == CalendarKind.GREGORIAN) return AdDate(year!!, month!!, day!!)
            if (calendar != CalendarKind.BIKRAM_SAMBAT) return null
            val bs = BsDate(year!!, month!!, day!!)
            return if (BikramSambatCalendar.isValid(bs)) BikramSambatCalendar.bsToAd(bs) else null
        }

        /** The Bikram Sambat date of a complete Gregorian date in the supported range, otherwise `null`. */
        fun toBikramSambat(): BsDate? {
            if (!isComplete) return null
            if (calendar == CalendarKind.BIKRAM_SAMBAT) return BsDate(year!!, month!!, day!!)
            if (calendar != CalendarKind.GREGORIAN) return null
            val ad = AdDate(year!!, month!!, day!!)
            val range = BikramSambatCalendar.SUPPORTED_AD_RANGE
            return if (ad >= range.start && ad <= range.endInclusive) BikramSambatCalendar.adToBs(ad) else null
        }
    }

    /** A clock time as spoken: `hour` is 1 to 12 with a [period], or 0 to 24 without one. */
    data class Time(val hour: Int, val minute: Int, val period: DayPeriod? = null) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.TIME

        /** The hour on a 24 hour clock when [period] settles it, otherwise [hour] unchanged. */
        val hour24: Int
            get() = when (period) {
                null -> hour
                DayPeriod.MORNING -> if (hour == 12) 0 else hour
                DayPeriod.DAY -> if (hour in 1..5) hour + 12 else hour
                DayPeriod.EVENING -> if (hour in 1..11) hour + 12 else hour
                DayPeriod.NIGHT -> if (hour in 6..11) hour + 12 else if (hour == 12) 0 else hour
            }
    }

    /** Digits only, international, without spaces or a country code. Never an amount. */
    data class Phone(val digits: String, val kind: PhoneKind) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.PHONE
    }

    data class Measurement(val amount: NepaliDecimal, val unit: MeasureUnit) : NumberExpression() {
        override val category: NumberCategory get() = NumberCategory.MEASUREMENT
    }
}

/** What a unit measures. */
enum class MeasureKind { WEIGHT, LENGTH, AREA, VOLUME, DURATION, TEMPERATURE, POWER, DATA, COUNT }

/**
 * A unit of measurement. [soft] units (घण्टा, दिन, वर्ष) do not by themselves turn a one-word number into
 * digits, because `दुई दिन` reads as words; `दुई किलो` does not.
 */
data class MeasureUnit(val word: String, val kind: MeasureKind, val traditional: Boolean, val soft: Boolean)

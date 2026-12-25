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

import org.akshar.linguistics.BikramSambatCalendar

/**
 * Writes a typed number in words or in digits. Both forms are read back by [NepaliNumberEngine.parse] to an
 * equal value, which the tests check for every category.
 */
object NepaliNumberFormatter {

    /** The spoken form: `पाँच सय रुपैयाँ`, `साढे पाँच बजे`, `नौ आठ चार एक ...`. */
    fun words(expression: NumberExpression): String = when (expression) {
        is NumberExpression.Plain ->
            (if (expression.negative) "माइनस " else "") + NepaliNumberWords.cardinalWords(expression.value)
        is NumberExpression.Decimal -> amountWords(expression.value)
        is NumberExpression.Fraction -> fractionWords(expression)
        is NumberExpression.Ordinal -> NepaliNumberWords.ordinalWords(expression.rank)
        is NumberExpression.Percentage -> amountWords(expression.amount) + " प्रतिशत"
        is NumberExpression.Currency -> currencyWords(expression)
        is NumberExpression.Date -> dateText(expression, null)
        is NumberExpression.Time -> timeWords(expression)
        is NumberExpression.Phone -> digitWords(expression.digits)
        is NumberExpression.Measurement -> amountWords(expression.amount) + " " + expression.unit.word
    }

    /** The written form with digits, following [options] for digit system, grouping and the choice of signs. */
    fun digits(expression: NumberExpression, options: NumberOptions = NumberOptions.DEFAULT): String {
        val system = options.digits
        return when (expression) {
            is NumberExpression.Plain -> amount(NepaliDecimal(expression.value, "", expression.negative), options)
            is NumberExpression.Decimal -> amount(expression.value, options)
            is NumberExpression.Fraction -> expression.toDecimal()?.let { amount(it, options) }
                ?: (NepaliDigits.format(expression.numerator, system) + "/" +
                    NepaliDigits.format(expression.denominator, system))
            is NumberExpression.Ordinal -> ordinalDigits(expression.rank, system)
            is NumberExpression.Percentage -> percent(amount(expression.amount, options), options)
            is NumberExpression.Currency -> currency(amount(expression.amount, options), expression.unit, options)
            is NumberExpression.Date -> dateText(expression, system)
            is NumberExpression.Time -> timeDigits(expression, options)
            is NumberExpression.Phone -> NepaliDigits.formatSequence(expression.digits, system)
            is NumberExpression.Measurement -> amount(expression.amount, options) + " " + expression.unit.word
        }
    }

    /** `५औँ`, `१२औँ`; पहिलो to चौथो have no digit form and stay words. */
    fun ordinalDigits(rank: Long, system: DigitSystem = DigitSystem.DEVANAGARI): String =
        if (rank in 1..4) NepaliNumberWords.ordinalWords(rank) else NepaliDigits.format(rank, system) + "औँ"

    /** A plain amount in digits: sign, grouped whole part, decimal part. */
    internal fun amount(value: NepaliDecimal, options: NumberOptions): String =
        NepaliDigits.format(value, options.digits, options.grouping)

    internal fun percent(amount: String, options: NumberOptions): String =
        if (options.percent == PercentForm.SYMBOL) "$amount%" else "$amount प्रतिशत"

    internal fun currency(amount: String, unit: CurrencyUnit, options: NumberOptions): String = when {
        options.currency != CurrencyForm.SYMBOL -> amount + " " + unit.word
        unit == CurrencyUnit.NPR || unit == CurrencyUnit.INR -> unit.symbol + " " + amount
        else -> unit.symbol + amount
    }

    /**
     * `२ लाख`, `१२ करोड`, `२.५ लाख`: the amount and the scale word when [value] is an exact multiple of लाख,
     * करोड, अर्ब or खर्ब, or (with [viaFraction]) a multiple of a quarter of it. `null` otherwise.
     */
    internal fun scaleWordForm(value: Long, viaFraction: Boolean, options: NumberOptions): String? {
        if (value < NepaliNumberWords.LAKH) return null
        for (scale in NepaliNumberWords.SCALES) {
            if (scale.rare || scale.value > value) continue
            val count = if (value % scale.value == 0L) {
                NepaliDecimal(value / scale.value)
            } else if (viaFraction && value % (scale.value / 4) == 0L) {
                NepaliDecimal.ofQuarters(value / (scale.value / 4))
            } else {
                return null
            }
            if (count.whole > MAX_SCALE_COUNT) return null
            return NepaliDigits.format(count, options.digits, false) + " " + scale.word
        }
        return null
    }

    /** `पाँच सय`, `तीन दशमलव एक चार`, `माइनस पाँच`. */
    fun amountWords(value: NepaliDecimal): String = buildString {
        if (value.negative) append("माइनस ")
        append(NepaliNumberWords.cardinalWords(value.whole))
        if (!value.isWhole) append(" दशमलव ").append(digitWords(value.fraction))
    }

    /** Digit by digit: `९८४१` is `नौ आठ चार एक`. */
    fun digitWords(digits: String): String = buildString {
        for (c in digits) {
            val value = NepaliDigits.digitValue(c)
            if (value < 0) continue
            if (isNotEmpty()) append(' ')
            append(NepaliNumberWords.cardinal(value))
        }
    }

    private fun fractionWords(fraction: NumberExpression.Fraction): String {
        val n = fraction.numerator
        val whole = n / fraction.denominator
        val rest = n % fraction.denominator
        return when (fraction.denominator) {
            1L -> NepaliNumberWords.cardinalWords(n)
            2L -> when (n) {
                1L -> "आधा"
                3L -> "डेढ"
                5L -> "अढाई"
                else -> "साढे " + NepaliNumberWords.cardinalWords(whole)
            }
            4L -> when {
                whole == 0L -> NepaliNumberWords.cardinalWords(n) + " चौथाइ"
                rest == 1L -> "सवा " + NepaliNumberWords.cardinalWords(whole)
                else -> "पौने " + NepaliNumberWords.cardinalWords(whole + 1)
            }
            3L -> NepaliNumberWords.cardinalWords(n) + " तिहाइ"
            else -> NepaliNumberWords.cardinalWords(n) + " भाग " + NepaliNumberWords.cardinalWords(fraction.denominator)
        }
    }

    private fun currencyWords(currency: NumberExpression.Currency): String {
        val amount = currency.amount
        val minorWord = currency.unit.minorWord
        val sign = if (amount.negative) "माइनस " else ""
        val major = NepaliNumberWords.cardinalWords(amount.whole) + " " + currency.unit.word
        if (amount.isWhole) return sign + major
        if (minorWord == null || amount.fraction.length > 2) {
            return amountWords(amount) + " " + currency.unit.word
        }
        val minor = amount.fraction.padEnd(2, '0').toInt()
        val minorText = NepaliNumberWords.cardinal(minor) + " " + minorWord
        return if (amount.whole == 0L) sign + minorText else "$sign$major $minorText"
    }

    /** Words when [system] is `null`, digits otherwise. */
    private fun dateText(date: NumberExpression.Date, system: DigitSystem?): String {
        fun number(value: Int): String =
            if (system == null) NepaliNumberWords.cardinalWords(value.toLong())
            else NepaliDigits.format(value.toLong(), system)
        val year = date.year
        val month = date.month
        val day = date.day
        if (date.calendar == CalendarKind.UNKNOWN && month != null && system != null) {
            val parts = ArrayList<String>(3)
            if (year != null) parts.add(number(year))
            parts.add(NepaliDigits.convert(month.toString().padStart(2, '0'), resolve(system)))
            if (day != null) parts.add(NepaliDigits.convert(day.toString().padStart(2, '0'), resolve(system)))
            return parts.joinToString("/")
        }
        val gregorian = date.calendar == CalendarKind.GREGORIAN
        val monthName = when {
            month == null -> null
            gregorian -> NepaliNumberMarkers.GREGORIAN_MONTHS[month - 1]
            else -> BikramSambatCalendar.MONTH_NAMES_NEPALI[month - 1]
        }
        return buildString {
            if (gregorian) {
                if (year != null) append("सन् ").append(number(year))
                if (monthName != null) append(if (isEmpty()) "" else " ").append(monthName)
                if (day != null) append(if (isEmpty()) "" else " ").append(number(day)).append(" तारिख")
            } else {
                if (year != null) append(number(year)).append(" साल")
                if (monthName != null) append(if (isEmpty()) "" else " ").append(monthName)
                if (day != null) append(if (isEmpty()) "" else " ").append(number(day)).append(" गते")
            }
        }
    }

    private fun resolve(system: DigitSystem): DigitSystem =
        if (system == DigitSystem.FOLLOW_TEXT) DigitSystem.DEVANAGARI else system

    private fun timeWords(time: NumberExpression.Time): String = buildString {
        if (time.period != null) append(time.period.word).append(' ')
        val hour = NepaliNumberWords.cardinal(time.hour)
        when (time.minute) {
            0 -> append(hour).append(" बजे")
            15 -> append("सवा ").append(hour).append(" बजे")
            30 -> append("साढे ").append(hour).append(" बजे")
            45 -> append("पौने ").append(NepaliNumberWords.cardinal(if (time.hour == 12) 1 else time.hour + 1))
                .append(" बजे")
            else -> append(hour).append(" बजेर ").append(NepaliNumberWords.cardinal(time.minute)).append(" मिनेट")
        }
    }

    private fun timeDigits(time: NumberExpression.Time, options: NumberOptions): String = buildString {
        if (time.period != null) append(time.period.word).append(' ')
        val hour = NepaliDigits.format(time.hour.toLong(), options.digits)
        val minute = NepaliDigits.format(time.minute.toLong(), options.digits)
        if (options.time == TimeForm.CLOCK) {
            append(clock(time.hour, time.minute, options.digits)).append(" बजे")
        } else if (time.minute == 0) {
            append(hour).append(" बजे")
        } else {
            append(hour).append(" बजेर ").append(minute).append(" मिनेट")
        }
    }

    /** `५:३०`, `१२:०५`. */
    internal fun clock(hour: Int, minute: Int, system: DigitSystem): String =
        NepaliDigits.convert("$hour:${minute.toString().padStart(2, '0')}", resolve(system))

    /** The count before a scale word in [scaleWordForm] stays short: `९९९९९ लाख` at most. */
    private const val MAX_SCALE_COUNT = 99_999L
}

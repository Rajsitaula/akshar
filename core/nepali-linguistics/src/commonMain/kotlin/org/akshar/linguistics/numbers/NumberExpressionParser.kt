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
import org.akshar.linguistics.BsDate
import org.akshar.linguistics.numbers.NepaliNumberMarkers.Marker
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_SCALE

/**
 * Reads a whole string as one typed number, in words, in digits of either system, or mixed (`२ लाख`,
 * `रु. ५००`, `५ बजे`). A string that is not exactly one number gives `null`.
 */
internal object NumberExpressionParser {

    /** One piece of the string: an amount or a marker word. */
    private class Item(
        val run: NumberRun?,
        val marker: Marker?,
        val sign: Char,
        /** A written clock (`५:३०`) as hour * 100 + minute, or -1. */
        val clock: Int,
    )

    fun parse(text: String): NumberExpression? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_LENGTH) return null
        if (trimmed[0] == '-' || trimmed[0] == '\u2212') return negate(parse(trimmed.substring(1)))
        phoneLiteral(trimmed)?.let { return it }
        numericDate(trimmed)?.let { return it }
        val tokens = NumberTokens(trimmed)
        if (tokens.count == 0 || tokens.start(0) != 0) return null
        // Only the full stop of an abbreviation (`वि.सं.`) may stand after the last token.
        val tail = trimmed.substring(tokens.end(tokens.count - 1))
        if (tail.isNotEmpty() && tail != ".") return null
        val items = items(tokens) ?: return null
        return match(items)
    }

    private fun negate(expression: NumberExpression?): NumberExpression? = when (expression) {
        is NumberExpression.Plain -> if (expression.negative) null else expression.copy(negative = true)
        is NumberExpression.Decimal -> negative(expression.value)?.let { NumberExpression.Decimal(it) }
        is NumberExpression.Percentage -> negative(expression.amount)?.let { NumberExpression.Percentage(it) }
        is NumberExpression.Currency -> negative(expression.amount)?.let { expression.copy(amount = it) }
        is NumberExpression.Measurement -> negative(expression.amount)?.let { expression.copy(amount = it) }
        else -> null
    }

    private fun negative(value: NepaliDecimal): NepaliDecimal? =
        if (value.negative) null else value.copy(negative = true)

    private fun items(tokens: NumberTokens): List<Item>? {
        val items = ArrayList<Item>(8)
        var i = 0
        var eraStart = ' '
        var negateNext = false
        while (i < tokens.count) {
            if (i > 0 && tokens.gap(i) == NumberTokens.GAP_OTHER) return null
            when (tokens.type(i)) {
                NumberTokens.TYPE_LITERAL -> {
                    val token = tokens.string(i)
                    val clock = clockLiteral(token)
                    val run = NumberRun()
                    if (clock >= 0) {
                        items.add(Item(null, null, ' ', clock))
                        i++
                    } else if (fractionLiteral(token, run)) {
                        items.add(Item(run, null, ' ', -1))
                        i++
                    } else {
                        i = mixedAmount(tokens, i, run)
                        if (i < 0) return null
                        if (negateNext) run.negative = true
                        negateNext = false
                        if (i < tokens.count && tokens.gap(i) == NumberTokens.GAP_NONE &&
                            isOrdinalSuffix(tokens.string(i))
                        ) {
                            if (run.kind != NumberRun.CARDINAL || run.negative || run.value < 1) return null
                            run.kind = NumberRun.ORDINAL
                            i++
                        }
                        items.add(Item(run, null, ' ', -1))
                    }
                    continue
                }
                NumberTokens.TYPE_SIGN -> items.add(Item(null, null, tokens.text[tokens.start(i)], -1))
                NumberTokens.TYPE_LATIN -> items.add(Item(null, tokens.marker(i) ?: return null, ' ', -1))
                else -> {
                    val word = tokens.word(i)
                    val marker = tokens.marker(i)
                    val token = tokens.string(i)
                    if (word != null && word.kind == NepaliNumberWords.KIND_NEGATIVE && i + 1 < tokens.count &&
                        tokens.type(i + 1) == NumberTokens.TYPE_LITERAL && tokens.joined(i + 1)
                    ) {
                        negateNext = true
                    } else if (word != null) {
                        var j = i + 1
                        while (j < tokens.count && tokens.joined(j) && tokens.type(j) == NumberTokens.TYPE_WORD &&
                            tokens.word(j) != null && !tokens.hasSuffix(j - 1)
                        ) {
                            j++
                        }
                        val run = NumberRunParser.parse(tokens, i, j, strict = true)
                        if (run.kind == NumberRun.NONE || tokens.hasSuffix(j - 1)) return null
                        items.add(Item(run, null, ' ', -1))
                        i = j
                        continue
                    } else if (marker != null) {
                        if (tokens.markerStemEnd(i) != tokens.end(i)) return null
                        items.add(Item(null, marker, ' ', -1))
                    } else if (token == "वि" || token == "बि" || token == "ई") {
                        eraStart = token[0]
                    } else if (token == "सं" && eraStart != ' ') {
                        val era = NepaliNumberMarkers.lookup(if (eraStart == 'ई') "सन्" else "संवत्")
                        items.add(Item(null, era, ' ', -1))
                        eraStart = ' '
                    } else {
                        return null
                    }
                }
            }
            i++
        }
        return if (negateNext || eraStart != ' ') null else items
    }

    /** `औँ` written after digits: `५औँ`. */
    private fun isOrdinalSuffix(token: String): Boolean = token == "औँ" || token == "औं"

    /** `२/३` as a fraction in lowest terms. */
    private fun fractionLiteral(token: String, run: NumberRun): Boolean {
        val slash = token.indexOf('/')
        if (slash <= 0 || slash != token.lastIndexOf('/') || slash == token.length - 1) return false
        val numerator = NepaliDigits.parse(token, 0, slash) ?: return false
        val denominator = NepaliDigits.parse(token, slash + 1, token.length) ?: return false
        if (!numerator.isWhole || !denominator.isWhole || denominator.whole == 0L || numerator.whole == 0L) return false
        var x = numerator.whole
        var y = denominator.whole
        while (y != 0L) {
            val r = x % y
            x = y
            y = r
        }
        run.kind = NumberRun.FRACTION
        run.numerator = numerator.whole / x
        run.denominator = denominator.whole / x
        return true
    }

    /**
     * A written number, optionally followed by scale words and further written groups: `२ लाख`,
     * `२ लाख ५० हजार`, `२.५ करोड`. Returns the index after the amount, or -1.
     */
    private fun mixedAmount(tokens: NumberTokens, from: Int, run: NumberRun): Int {
        val first = NepaliDigits.parse(tokens.text, tokens.start(from), tokens.end(from)) ?: return -1
        var i = from + 1
        if (i >= tokens.count || !tokens.joined(i) || tokens.word(i)?.kind != KIND_SCALE) {
            run.kind = if (first.isWhole) NumberRun.CARDINAL else NumberRun.DECIMAL
            run.value = first.whole
            run.digits = first.fraction
            run.negative = first.negative
            return i
        }
        var total = 0L
        var group: NepaliDecimal? = first
        var lowest = Long.MAX_VALUE
        while (group != null) {
            val scale = tokens.word(i)
            if (i >= tokens.count || !tokens.joined(i) || scale == null || scale.kind != KIND_SCALE) {
                if (!group.isWhole || group.whole >= lowest) return -1
                total += group.whole
                break
            }
            if (scale.value >= lowest) return -1
            val scaled = scaleUp(group, scale.value) ?: return -1
            if (total > Long.MAX_VALUE - scaled) return -1
            total += scaled
            lowest = scale.value
            i++
            group = if (i < tokens.count && tokens.joined(i) && tokens.type(i) == NumberTokens.TYPE_LITERAL) {
                NepaliDigits.parse(tokens.text, tokens.start(i), tokens.end(i))?.also { i++ }
            } else {
                null
            }
        }
        run.kind = NumberRun.CARDINAL
        run.value = total
        run.negative = first.negative
        return i
    }

    /** `2.5` times लाख is 250000. `null` when the product is not a whole number or does not fit. */
    private fun scaleUp(value: NepaliDecimal, scale: Long): Long? {
        if (value.whole > Long.MAX_VALUE / scale) return null
        var result = value.whole * scale
        var unit = scale
        for (c in value.fraction) {
            val digit = c - '0'
            if (unit % 10 != 0L) {
                if (digit != 0) return null
                continue
            }
            unit /= 10
            result += digit * unit
        }
        return result
    }

    private fun match(items: List<Item>): NumberExpression? {
        val n = items.size
        if (n == 0) return null
        val first = items[0]
        val last = items[n - 1]
        if (n == 1) return if (first.run != null) plain(first.run) else clockOnly(first, null)
        // Dates are recognized by their markers and may have up to three amounts.
        if (items.any { isDateMarker(it.marker) }) return date(items)
        val firstKind = first.marker?.kind ?: 0
        val lastKind = last.marker?.kind ?: 0
        var from = 0
        var period: DayPeriod? = null
        if (firstKind == NepaliNumberMarkers.PERIOD) {
            period = DayPeriod.entries[first.marker!!.index]
            from = 1
            if (n == 1) return null
        }
        if (lastKind == NepaliNumberMarkers.CLOCK || items[from].clock >= 0) return time(items, from, period)
        if (lastKind == NepaliNumberMarkers.MINUTE && n - from == 4) return time(items, from, period)
        if (period != null) return null
        val amount = first.run?.decimal()
        if (n == 2 && amount != null) {
            if (lastKind == NepaliNumberMarkers.PERCENT || last.sign == '%') return NumberExpression.Percentage(amount)
            if (lastKind == NepaliNumberMarkers.CURRENCY) return NumberExpression.Currency(
                amount, last.marker!!.currency!!,
            )
            if (lastKind == NepaliNumberMarkers.CURRENCY_MINOR) return minorOnly(amount, last.marker!!)
            val unit = last.marker?.unit
            if (unit != null) return NumberExpression.Measurement(amount, unit)
        }
        if (n == 2 && last.run != null) {
            val value = last.run.decimal() ?: return null
            if (firstKind == NepaliNumberMarkers.CURRENCY) return NumberExpression.Currency(
                value, first.marker!!.currency!!,
            )
            if (first.sign == '$') return NumberExpression.Currency(value, CurrencyUnit.USD)
            if (first.sign == '\u20AC') return NumberExpression.Currency(value, CurrencyUnit.EUR)
            if (first.sign == '\u00A3') return NumberExpression.Currency(value, CurrencyUnit.GBP)
            if ((first.sign == '-' || first.sign == '\u2212') && !value.negative) return plain(last.run, negate = true)
        }
        if (n == 3 && amount != null && items[1].marker?.kind == NepaliNumberMarkers.UNIT_PREFIX) {
            val unit = last.marker?.unit ?: return null
            val area = MeasureUnit(
                items[1].marker!!.canonical + " " + unit.word, MeasureKind.AREA, unit.traditional, false,
            )
            return NumberExpression.Measurement(amount, area)
        }
        if (n == 4 && amount != null && items[1].marker?.kind == NepaliNumberMarkers.CURRENCY &&
            lastKind == NepaliNumberMarkers.CURRENCY_MINOR
        ) {
            val minor = items[2].run?.takeIf { it.kind == NumberRun.CARDINAL && it.value in 0..99 } ?: return null
            if (!amount.isWhole) return null
            val fraction = minor.value.toString().padStart(2, '0')
            return NumberExpression.Currency(amount.copy(fraction = fraction), items[1].marker!!.currency!!)
        }
        return null
    }

    private fun plain(run: NumberRun, negate: Boolean = false): NumberExpression? = when (run.kind) {
        NumberRun.CARDINAL -> NumberExpression.Plain(run.value, run.negative || negate)
        NumberRun.DECIMAL -> NumberExpression.Decimal(NepaliDecimal(run.value, run.digits, run.negative || negate))
        NumberRun.QUARTERS -> {
            val even = run.numerator % 2 == 0L
            NumberExpression.Fraction(if (even) run.numerator / 2 else run.numerator, if (even) 2 else 4)
        }
        NumberRun.FRACTION -> NumberExpression.Fraction(run.numerator, run.denominator)
        NumberRun.ORDINAL -> NumberExpression.Ordinal(run.value)
        NumberRun.SEQUENCE -> if (run.digits.length >= MIN_SEQUENCE) {
            NumberExpression.Phone(run.digits, NepaliDigits.phoneKind(run.digits) ?: PhoneKind.UNKNOWN)
        } else {
            null
        }
        else -> null
    }

    private fun minorOnly(amount: NepaliDecimal, marker: Marker): NumberExpression? {
        if (!amount.isWhole || amount.whole > 99) return null
        val fraction = amount.whole.toString().padStart(2, '0')
        return NumberExpression.Currency(NepaliDecimal(0, fraction, amount.negative), marker.currency!!)
    }

    private fun clockOnly(item: Item, period: DayPeriod?): NumberExpression? =
        if (item.clock >= 0) NumberExpression.Time(item.clock / 100, item.clock % 100, period) else null

    /** `[period] amount बजे`, `[period] amount बजेर amount मिनेट`, `[period] ५:३० [बजे]`. */
    private fun time(items: List<Item>, from: Int, period: DayPeriod?): NumberExpression? {
        val n = items.size - from
        val head = items[from]
        if (head.clock >= 0) {
            val ok = n == 1 || (n == 2 && items[from + 1].marker?.kind == NepaliNumberMarkers.CLOCK)
            return if (ok) clockOnly(head, period) else null
        }
        val run = head.run ?: return null
        if (n == 2 && items[from + 1].marker?.kind == NepaliNumberMarkers.CLOCK) {
            if (run.kind == NumberRun.CARDINAL && !run.negative && run.value in 0..24) {
                return NumberExpression.Time(run.value.toInt(), 0, period)
            }
            if (run.kind == NumberRun.QUARTERS && run.numerator in 3..99) {
                // साढे पाँच is 5:30, सवा पाँच 5:15, पौने छ 5:45.
                val hour = (run.numerator / 4).toInt()
                return NumberExpression.Time(if (hour == 0) 12 else hour, (run.numerator % 4).toInt() * 15, period)
            }
            return null
        }
        if (n == 4 && items[from + 1].marker?.kind == NepaliNumberMarkers.CLOCK_PAST &&
            items[from + 3].marker?.kind == NepaliNumberMarkers.MINUTE
        ) {
            val minute = items[from + 2].run ?: return null
            if (run.kind != NumberRun.CARDINAL || minute.kind != NumberRun.CARDINAL) return null
            if (run.value !in 0..24 || minute.value !in 0..59) return null
            return NumberExpression.Time(run.value.toInt(), minute.value.toInt(), period)
        }
        return null
    }

    private fun isDateMarker(marker: Marker?): Boolean = when (marker?.kind) {
        NepaliNumberMarkers.DAY_OF_MONTH, NepaliNumberMarkers.MONTH_BS, NepaliNumberMarkers.MONTH_AD,
        NepaliNumberMarkers.YEAR_WORD, NepaliNumberMarkers.ERA,
        -> true
        else -> false
    }

    /** Year, month name and day in the orders Nepali uses, with `साल`, `गते`, `तारिख`, `सन्` and `वि.सं.`. */
    private fun date(items: List<Item>): NumberExpression? {
        var calendar = CalendarKind.UNKNOWN
        var year: Int? = null
        var month: Int? = null
        var day: Int? = null
        var monthAt = -1
        for ((index, item) in items.withIndex()) {
            val marker = item.marker ?: continue
            when (marker.kind) {
                NepaliNumberMarkers.MONTH_BS, NepaliNumberMarkers.MONTH_AD -> {
                    if (month != null) return null
                    month = marker.index
                    monthAt = index
                    val gregorian = marker.kind == NepaliNumberMarkers.MONTH_AD
                    calendar = if (gregorian) CalendarKind.GREGORIAN else CalendarKind.BIKRAM_SAMBAT
                }
                NepaliNumberMarkers.ERA, NepaliNumberMarkers.DAY_OF_MONTH -> if (calendar == CalendarKind.UNKNOWN) {
                    calendar = if (marker.gregorian) CalendarKind.GREGORIAN else CalendarKind.BIKRAM_SAMBAT
                }
                NepaliNumberMarkers.YEAR_WORD -> Unit
                else -> return null
            }
        }
        for ((index, item) in items.withIndex()) {
            if (item.marker != null) continue
            val run = item.run ?: return null
            if (run.kind != NumberRun.CARDINAL || run.negative || run.value !in 1..9999) return null
            val value = run.value.toInt()
            val before = items.getOrNull(index - 1)?.marker?.kind
            val after = items.getOrNull(index + 1)?.marker?.kind
            val isYear = when {
                before == NepaliNumberMarkers.ERA -> true
                after == NepaliNumberMarkers.YEAR_WORD -> if (value >= 1000) true else return null
                after == NepaliNumberMarkers.DAY_OF_MONTH -> false
                monthAt < 0 -> return null
                calendar == CalendarKind.BIKRAM_SAMBAT -> index < monthAt && value > 32
                else -> value > 31 || day != null
            }
            if (isYear) {
                if (year != null) return null
                year = value
            } else {
                if (day != null || value > 32) return null
                day = value
            }
        }
        if (year == null && month == null && day == null) return null
        if (calendar == CalendarKind.BIKRAM_SAMBAT && year != null && month != null && day != null &&
            BikramSambatCalendar.isSupportedYear(year) && !BikramSambatCalendar.isValid(BsDate(year, month, day))
        ) {
            return null
        }
        if (calendar == CalendarKind.GREGORIAN && month != null && day != null &&
            day > BikramSambatCalendar.daysInGregorianMonth(year ?: 2024, month)
        ) {
            return null
        }
        return NumberExpression.Date(calendar, year, month, day)
    }

    /** `२०८१/०१/१५`, `2081-01-15`, `२०८१.०१.१५`: year, month, day. The calendar is not known from digits. */
    private fun numericDate(text: String): NumberExpression? {
        if (text.length !in 8..10) return null
        var parts = 0
        val values = IntArray(3)
        var digits = 0
        var separator = ' '
        for (c in text) {
            val value = NepaliDigits.digitValue(c)
            if (value >= 0) {
                values[parts] = values[parts] * 10 + value
                digits++
            } else if ((c == '/' || c == '-' || c == '.') && digits > 0 && parts < 2 &&
                (separator == ' ' || separator == c)
            ) {
                separator = c
                parts++
                digits = 0
            } else {
                return null
            }
        }
        if (parts != 2 || digits == 0 || values[0] < 1000 || values[1] !in 1..12 || values[2] !in 1..32) return null
        return NumberExpression.Date(CalendarKind.UNKNOWN, values[0], values[1], values[2])
    }

    /** `५:३०` as 530, or -1. */
    private fun clockLiteral(token: String): Int {
        val colon = token.indexOf(':')
        if (colon !in 1..2 || token.length - colon - 1 != 2) return -1
        var hour = 0
        var minute = 0
        for (i in token.indices) {
            if (i == colon) continue
            val value = NepaliDigits.digitValue(token[i])
            if (value < 0) return -1
            if (i < colon) hour = hour * 10 + value else minute = minute * 10 + value
        }
        return if (hour <= 24 && minute <= 59) hour * 100 + minute else -1
    }

    /**
     * A phone number written with digits, spaces, hyphens, brackets and an optional `+977`. Only strings that
     * are a Nepali mobile or landline number are phones; any other digit string is left to the other parsers.
     */
    private fun phoneLiteral(text: String): NumberExpression? {
        for (c in text) {
            if (!NepaliDigits.isDigit(c) && c != ' ' && c != '-' && c != '+' && c != '(' && c != ')') return null
        }
        var digits = NepaliDigits.digitsOnly(text)
        if (text.startsWith("+")) {
            if (!digits.startsWith("977")) return null
            digits = digits.substring(3)
            if (digits.length == 8 && digits[0] != '9') digits = "0$digits"
        }
        val kind = NepaliDigits.phoneKind(digits) ?: return null
        return NumberExpression.Phone(digits, kind)
    }

    private const val MAX_LENGTH = 200
    private const val MIN_SEQUENCE = 6
}

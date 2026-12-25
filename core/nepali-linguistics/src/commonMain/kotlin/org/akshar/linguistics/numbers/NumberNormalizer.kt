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

import org.akshar.linguistics.numbers.NepaliNumberMarkers.Marker
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_HALF_PREFIX
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_PLURAL
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_POINT
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_SCALE
import org.akshar.linguistics.numbers.NepaliNumberWords.KIND_UNIT

/**
 * The one pass over a text that decides, number by number, whether the words become digits.
 *
 * The text is tokenized once. At each number word the pass collects the run of number words that follow it
 * (never past a postposition, punctuation or a word that is not a number word), reads the run as one number,
 * looks at one word before it and at most four after it, and applies the first rule that fits. Nothing is
 * revisited: the cost is linear in the length of the text. A run that is not one well-formed number is left
 * exactly as it was.
 *
 * An instance lives for one call and holds nothing afterwards.
 */
internal class NumberNormalizer(private val text: String, private val options: NumberOptions) {

    private val tokens = NumberTokens(text)
    private val decisions = ArrayList<NumberDecision>()
    private var out: StringBuilder? = null
    private var copied = 0
    private var lastSystem: DigitSystem? = null
    private var firstSystemKnown = false
    private var firstSystem: DigitSystem? = null

    fun run(): NumberNormalization {
        var i = 0
        while (i < tokens.count) {
            i = when (tokens.type(i)) {
                NumberTokens.TYPE_LITERAL -> literal(i)
                NumberTokens.TYPE_WORD -> word(i)
                else -> i + 1
            }
        }
        val result = out?.appendRange(text, copied, text.length)?.toString() ?: text
        return NumberNormalization(result, decisions)
    }

    /** Digits that are already there: left alone, or rewritten into the requested digit system. */
    private fun literal(i: Int): Int {
        val start = tokens.start(i)
        val end = tokens.end(i)
        val system = NepaliDigits.systemOf(text, start, end)
        val wanted = options.digits
        if (options.convertExistingDigits && wanted != DigitSystem.FOLLOW_TEXT) {
            val converted = NepaliDigits.convert(text.substring(start, end), wanted)
            if (converted != text.substring(start, end)) {
                replace(start, end, converted, NumberCategory.PLAIN, NumberRule.DIGIT_SYSTEM)
            }
            lastSystem = wanted
        } else {
            lastSystem = system
        }
        return i + 1
    }

    private fun word(i: Int): Int {
        val first = tokens.word(i) ?: return i + 1
        if (first.kind == KIND_PLURAL) {
            keep(i, i + 1, NumberCategory.PLAIN, NumberRule.APPROXIMATE_PLURAL)
            return i + 1
        }
        val end = runEnd(i)
        if (end == i) return i + 1
        return decide(i, end)
    }

    /** The token index after the run of number words that starts at [from]. `from` itself for a lone `छ`. */
    private fun runEnd(from: Int): Int {
        var j = from
        var sawPoint = false
        while (true) {
            val word = tokens.word(j) ?: break
            if (isCha(j) && !chaIsNumber(from, j, sawPoint)) break
            if (word.kind == KIND_POINT) sawPoint = true
            j++
            if (tokens.hasSuffix(j - 1) || j >= tokens.count || !tokens.joined(j)) break
            if (tokens.type(j) != NumberTokens.TYPE_WORD || tokens.word(j)?.kind == KIND_PLURAL) break
        }
        return j
    }

    /** The bare word `छ`, which is the verb "is" far more often than the number six. */
    private fun isCha(i: Int): Boolean = tokens.end(i) - tokens.start(i) == 1 && text[tokens.start(i)] == '\u091B'

    /**
     * `छ` at token [at] of a run that started at [from] is the number six when a scale word follows it
     * (`छ सय`), when it is a digit after `दशमलव`, when it stands in a row of six or more single digits, or when
     * the next word says what is counted (`छ जना`, `छ बजे`, `छ किलो`).
     */
    private fun chaIsNumber(from: Int, at: Int, sawPoint: Boolean): Boolean {
        if (sawPoint) return true
        val next = at + 1
        val joinedNext = next < tokens.count && tokens.joined(next)
        if (joinedNext && tokens.word(next)?.kind == KIND_SCALE) return true
        var digitsAround = 1
        var k = at - 1
        while (k >= from && isDigitWord(k)) {
            digitsAround++
            k--
        }
        val allDigitsBefore = k < from
        k = next
        while (allDigitsBefore && k < tokens.count && tokens.joined(k) && isDigitWord(k) &&
            digitsAround < MIN_SEQUENCE
        ) {
            digitsAround++
            k++
        }
        if (allDigitsBefore && digitsAround >= MIN_SEQUENCE) return true
        if (!joinedNext || tokens.word(next) != null) return false
        return when (tokens.marker(next)?.kind) {
            null, NepaliNumberMarkers.MONTH_BS, NepaliNumberMarkers.MONTH_AD, NepaliNumberMarkers.ERA,
            NepaliNumberMarkers.PERIOD,
            -> false
            else -> true
        }
    }

    private fun isDigitWord(i: Int): Boolean {
        val word = tokens.word(i) ?: return false
        if (word.kind == NepaliNumberWords.KIND_REPEAT) return true
        return word.kind == KIND_UNIT && word.value <= 9 && !tokens.hasSuffix(i)
    }

    /** Applies the rules to the run `[from, to)` and returns the index of the next token to look at. */
    private fun decide(from: Int, to: Int): Int {
        val count = to - from
        val suffixed = tokens.hasSuffix(to - 1)
        val next = if (!suffixed && to < tokens.count && tokens.joined(to)) to else -1
        val marker = if (next >= 0 && tokens.word(next) == null) tokens.marker(next) else null
        val category = categoryOf(marker)
        if (options.style == NumberStyle.KEEP_WORDS) return keep(from, to, category, NumberRule.KEEP_WORDS_STYLE)
        // A scale word after digits (`२ लाख`) or words in front of digits (`साढे ५`) are already written.
        val afterLiteral = from > 0 && tokens.type(from - 1) == NumberTokens.TYPE_LITERAL &&
            tokens.gap(from) != NumberTokens.GAP_OTHER
        val beforeLiteral = to < tokens.count && tokens.type(to) == NumberTokens.TYPE_LITERAL &&
            tokens.gap(to) != NumberTokens.GAP_OTHER
        if (afterLiteral || beforeLiteral) return keep(from, to, category, NumberRule.WRITTEN_WITH_DIGITS)

        val run = NumberRunParser.parse(tokens, from, to, strict = false)
        val always = options.style == NumberStyle.ALWAYS_DIGITS
        when (run.kind) {
            NumberRun.NONE -> {
                if (always && count == 2 && run.sideBySide) range(from, to)?.let { return it }
                val rule = if (run.sideBySide) NumberRule.APPROXIMATE_PAIR else NumberRule.UNSURE
                return keep(from, to, category, rule)
            }
            NumberRun.SEQUENCE -> {
                if (run.digits.length >= MIN_SEQUENCE) {
                    val phone = NepaliDigits.phoneKind(run.digits) != null
                    val rule = if (phone) NumberRule.PHONE_NUMBER else NumberRule.DIGIT_SEQUENCE
                    replace(
                        tokens.start(from), tokens.stemEnd(to - 1), sequence(run.digits), NumberCategory.PHONE, rule,
                    )
                    return to
                }
                if (always && count == 2) range(from, to)?.let { return it }
                return keep(from, to, category, NumberRule.APPROXIMATE_PAIR)
            }
            NumberRun.ORDINAL -> {
                if (always && run.value >= 5 && !suffixed) {
                    val written = NepaliNumberFormatter.ordinalDigits(run.value, system())
                    replace(
                        tokens.start(from), tokens.end(to - 1), written, NumberCategory.ORDINAL,
                        NumberRule.ALWAYS_DIGITS_STYLE,
                    )
                    return to
                }
                return keep(from, to, NumberCategory.ORDINAL, NumberRule.ORDINAL_IN_PROSE)
            }
            NumberRun.FRACTION -> return keep(from, to, NumberCategory.FRACTION, NumberRule.FRACTION_WORD)
        }

        if (count == 1 && next >= 0) {
            val fixed = fixedRule(from, next)
            if (fixed != null) return keep(from, to, category, fixed)
        }
        val monthBefore = monthBefore(from)
        return when {
            marker?.kind == NepaliNumberMarkers.CLOCK -> clock(from, to, next, run)
            marker?.kind == NepaliNumberMarkers.CLOCK_PAST -> clockPast(from, to, next, run)
            else -> amount(from, to, next, marker, monthBefore, run)
        }
    }

    private fun categoryOf(marker: Marker?): NumberCategory = when (marker?.kind) {
        NepaliNumberMarkers.CURRENCY, NepaliNumberMarkers.CURRENCY_MINOR -> NumberCategory.CURRENCY
        NepaliNumberMarkers.PERCENT -> NumberCategory.PERCENTAGE
        NepaliNumberMarkers.UNIT, NepaliNumberMarkers.UNIT_PREFIX, NepaliNumberMarkers.MINUTE,
        -> NumberCategory.MEASUREMENT
        NepaliNumberMarkers.CLOCK, NepaliNumberMarkers.CLOCK_PAST -> NumberCategory.TIME
        NepaliNumberMarkers.DAY_OF_MONTH, NepaliNumberMarkers.YEAR_WORD, NepaliNumberMarkers.MONTH_AD,
        -> NumberCategory.DATE
        else -> NumberCategory.PLAIN
    }

    /** The month name directly in front of the number, when it is one that marks a date by itself. */
    private fun monthBefore(from: Int): Marker? {
        if (from == 0 || !tokens.joined(from) || tokens.word(from - 1) != null) return null
        val marker = tokens.marker(from - 1) ?: return null
        val month = marker.kind == NepaliNumberMarkers.MONTH_BS || marker.kind == NepaliNumberMarkers.MONTH_AD
        val bare = tokens.markerStemEnd(from - 1) == tokens.end(from - 1)
        return if (month && !marker.ambiguous && bare) marker else null
    }

    /** A number word and the word after it that together are a fixed expression or a name. */
    private fun fixedRule(at: Int, next: Int): NumberRule? {
        if (tokens.type(next) != NumberTokens.TYPE_WORD) return null
        val canonical = tokens.word(at)?.canonical ?: return null
        val following = tokens.string(next)
        var key = NepaliNumberMarkers.fold("$canonical $following")
        if (key in NepaliNumberMarkers.FIXED_EXPRESSIONS) return NumberRule.FIXED_EXPRESSION
        if (key in NepaliNumberMarkers.NAMES) return NumberRule.NAME_OR_TITLE
        for (suffix in NepaliNumberMarkers.SUFFIXES) {
            if (following.length <= suffix.length || !following.endsWith(suffix)) continue
            key = NepaliNumberMarkers.fold(canonical + " " + following.substring(0, following.length - suffix.length))
            if (key in NepaliNumberMarkers.FIXED_EXPRESSIONS) return NumberRule.FIXED_EXPRESSION
            if (key in NepaliNumberMarkers.NAMES) return NumberRule.NAME_OR_TITLE
        }
        return null
    }

    /** A cardinal, a decimal or a number with साढे, सवा, पौने, डेढ or अढाई, and what stands next to it. */
    private fun amount(from: Int, to: Int, next: Int, marker: Marker?, monthBefore: Marker?, run: NumberRun): Int {
        val count = to - from
        val always = options.style == NumberStyle.ALWAYS_DIGITS
        var category = categoryOf(marker)
        var rule: NumberRule? = null
        val whole = run.kind == NumberRun.CARDINAL && !run.negative
        when (marker?.kind) {
            NepaliNumberMarkers.CURRENCY, NepaliNumberMarkers.CURRENCY_MINOR -> rule = NumberRule.CURRENCY_AMOUNT
            NepaliNumberMarkers.PERCENT -> rule = NumberRule.PERCENTAGE
            NepaliNumberMarkers.UNIT -> if (!marker.unit!!.soft) rule = NumberRule.MEASUREMENT
            NepaliNumberMarkers.UNIT_PREFIX ->
                if (tokens.joined(next + 1) && tokens.marker(next + 1)?.unit != null) rule = NumberRule.MEASUREMENT
            NepaliNumberMarkers.DAY_OF_MONTH -> if (whole && run.value in 1..32) rule = NumberRule.DATE
            NepaliNumberMarkers.MONTH_AD -> if (whole && run.value in 1..31 && !marker.ambiguous) rule = NumberRule.DATE
            else -> Unit
        }
        val plainAfter = marker == null || marker.kind == NepaliNumberMarkers.DAY_OF_MONTH ||
            marker.kind == NepaliNumberMarkers.YEAR_WORD
        if (rule == null && monthBefore != null && whole && count == 1 && run.value in 1..32 && plainAfter) {
            rule = NumberRule.DATE
            category = NumberCategory.DATE
        }
        if (run.kind == NumberRun.DECIMAL && category == NumberCategory.PLAIN) category = NumberCategory.DECIMAL
        if (run.kind == NumberRun.QUARTERS) {
            if (category == NumberCategory.PLAIN) category = NumberCategory.FRACTION
            // आधा stays a word everywhere; the others become decimals only next to a unit, a currency or a percent.
            val half = run.numerator == 2L && count == 1
            if (half || (rule == null && !always)) return keep(from, to, category, NumberRule.FRACTION_WORD)
            if (rule == null) rule = NumberRule.ALWAYS_DIGITS_STYLE
        }
        if (rule == null) {
            rule = when {
                run.kind == NumberRun.DECIMAL -> NumberRule.DECIMAL
                run.negative -> NumberRule.NEGATIVE_NUMBER
                count >= 2 -> NumberRule.COMPOUND_NUMBER
                else -> null
            }
        }
        if (rule == null) {
            // One number word with nothing that asks for digits.
            val one = run.value == 1L && tokens.word(from)?.kind == KIND_UNIT
            val kept = when {
                tokens.hasSuffix(from) -> NumberRule.SINGLE_WORD_NUMBER
                one -> NumberRule.EK_INDEFINITE
                !always -> NumberRule.SINGLE_WORD_NUMBER
                else -> null
            }
            if (kept != null) return keep(from, to, category, kept)
            rule = NumberRule.ALWAYS_DIGITS_STYLE
        }

        val system = system()
        val value = run.decimal()!!
        val grouped = options.grouping && category != NumberCategory.DATE
        var written = NepaliDigits.format(value, system, grouped)
        if (run.kind == NumberRun.CARDINAL && !run.negative && options.large == LargeNumberForm.SCALE_WORD &&
            category != NumberCategory.DATE
        ) {
            written = NepaliNumberFormatter.scaleWordForm(
                run.value, run.viaFraction, options.copy(digits = system),
            ) ?: written
        }
        val start = tokens.start(from)
        if (marker?.kind == NepaliNumberMarkers.PERCENT && options.percent == PercentForm.SYMBOL) {
            replace(start, tokens.markerStemEnd(next), "$written%", category, rule)
            return next + 1
        }
        if (marker?.kind == NepaliNumberMarkers.CURRENCY && options.currency == CurrencyForm.SYMBOL) {
            return currencySymbol(from, next, marker, value, written, system)
        }
        replace(start, tokens.stemEnd(to - 1), written, category, rule)
        return to
    }

    /** `रु. ५००` and, with a minor amount after it, `रु. ५००.५०`. */
    private fun currencySymbol(
        from: Int, at: Int, marker: Marker, value: NepaliDecimal, written: String, system: DigitSystem,
    ): Int {
        val unit = marker.currency!!
        var amount = written
        var endToken = at
        val minorFrom = at + 1
        if (value.isWhole && tokens.markerStemEnd(at) == tokens.end(at) && minorFrom < tokens.count &&
            tokens.joined(minorFrom) && tokens.word(minorFrom) != null
        ) {
            val minorTo = runEnd(minorFrom)
            val minorMarker = if (minorTo < tokens.count && tokens.joined(minorTo)) tokens.marker(minorTo) else null
            if (minorTo > minorFrom && minorMarker?.kind == NepaliNumberMarkers.CURRENCY_MINOR &&
                !tokens.hasSuffix(minorTo - 1)
            ) {
                val minor = NumberRunParser.parse(tokens, minorFrom, minorTo, strict = false)
                if (minor.kind == NumberRun.CARDINAL && !minor.negative && minor.value in 0..99) {
                    val fraction = minor.value.toString().padStart(2, '0')
                    amount = NepaliDigits.format(value.copy(fraction = fraction), system, options.grouping)
                    endToken = minorTo
                }
            }
        }
        val text = NepaliNumberFormatter.currency(amount, unit, options)
        replace(
            tokens.start(from), tokens.markerStemEnd(endToken), text, NumberCategory.CURRENCY,
            NumberRule.CURRENCY_AMOUNT,
        )
        return endToken + 1
    }

    /** `पाँच बजे`, `साढे पाँच बजे`, `डेढ बजे`. */
    private fun clock(from: Int, to: Int, next: Int, run: NumberRun): Int {
        val system = system()
        val start = tokens.start(from)
        if (run.kind == NumberRun.CARDINAL && !run.negative && run.value in 0..24) {
            replace(
                start, tokens.stemEnd(to - 1), NepaliDigits.format(run.value, system), NumberCategory.TIME,
                NumberRule.CLOCK_TIME,
            )
            return next
        }
        if (run.kind != NumberRun.QUARTERS || run.negative || run.numerator !in 3..51) {
            return keep(from, to, NumberCategory.TIME, NumberRule.UNSURE)
        }
        val hour = (run.numerator / 4).toInt()
        val minute = (run.numerator % 4).toInt() * 15
        if (options.time == TimeForm.CLOCK) {
            val written = NepaliNumberFormatter.clock(if (hour == 0) 12 else hour, minute, system)
            replace(start, tokens.stemEnd(to - 1), written, NumberCategory.TIME, NumberRule.CLOCK_TIME)
            return next
        }
        // साढे पाँच बजे is written साढे ५ बजे: the word stays, the hour becomes a digit.
        val prefixed = to - from == 2 && tokens.word(from)?.kind == KIND_HALF_PREFIX
        if (!prefixed) return keep(from, to, NumberCategory.TIME, NumberRule.FRACTION_WORD)
        val unit = tokens.word(from + 1)!!.value
        replace(
            tokens.start(from + 1), tokens.stemEnd(from + 1), NepaliDigits.format(unit, system), NumberCategory.TIME,
            NumberRule.CLOCK_TIME,
        )
        return next
    }

    /** `पाँच बजेर तीस मिनेट`. */
    private fun clockPast(from: Int, to: Int, next: Int, run: NumberRun): Int {
        if (run.kind != NumberRun.CARDINAL || run.negative || run.value !in 0..24) {
            return keep(from, to, NumberCategory.TIME, NumberRule.UNSURE)
        }
        val system = system()
        val hour = NepaliDigits.format(run.value, system)
        val minuteFrom = next + 1
        var minuteTo = -1
        var minute: NumberRun? = null
        if (tokens.markerStemEnd(next) == tokens.end(next) && minuteFrom < tokens.count && tokens.joined(minuteFrom) &&
            tokens.type(minuteFrom) == NumberTokens.TYPE_WORD && tokens.word(minuteFrom) != null
        ) {
            minuteTo = runEnd(minuteFrom)
            val after = if (minuteTo < tokens.count && tokens.joined(minuteTo)) tokens.marker(minuteTo) else null
            if (minuteTo > minuteFrom && after?.kind == NepaliNumberMarkers.MINUTE && !tokens.hasSuffix(minuteTo - 1)) {
                val parsed = NumberRunParser.parse(tokens, minuteFrom, minuteTo, strict = false)
                if (parsed.kind == NumberRun.CARDINAL && !parsed.negative && parsed.value in 0..59) minute = parsed
            }
        }
        if (minute == null) {
            replace(tokens.start(from), tokens.stemEnd(to - 1), hour, NumberCategory.TIME, NumberRule.CLOCK_TIME)
            return next + 1
        }
        if (options.time == TimeForm.CLOCK) {
            val written = NepaliNumberFormatter.clock(run.value.toInt(), minute.value.toInt(), system)
            replace(
                tokens.start(from), tokens.markerStemEnd(minuteTo), written, NumberCategory.TIME,
                NumberRule.CLOCK_TIME,
            )
        } else {
            replace(tokens.start(from), tokens.stemEnd(to - 1), hour, NumberCategory.TIME, NumberRule.CLOCK_TIME)
            val minutes = NepaliDigits.format(minute.value, system)
            replace(
                tokens.start(minuteFrom), tokens.stemEnd(minuteTo - 1), minutes, NumberCategory.TIME,
                NumberRule.CLOCK_TIME,
            )
        }
        return minuteTo + 1
    }

    /** `दुई चार` as `२-४` for [NumberStyle.ALWAYS_DIGITS]: two rising numbers of one word each. */
    private fun range(from: Int, to: Int): Int? {
        val a = tokens.word(from) ?: return null
        val b = tokens.word(from + 1) ?: return null
        if (a.kind != KIND_UNIT || b.kind != KIND_UNIT || a.value >= b.value || a.value == 0L) return null
        if (tokens.hasSuffix(from)) return null
        val pair = NepaliNumberMarkers.fold(a.canonical + " " + b.canonical)
        if (pair in NepaliNumberMarkers.FIXED_EXPRESSIONS) return null
        val system = system()
        val written = NepaliDigits.format(a.value, system) + "-" + NepaliDigits.format(b.value, system)
        replace(
            tokens.start(from), tokens.stemEnd(to - 1), written, NumberCategory.PLAIN, NumberRule.ALWAYS_DIGITS_STYLE,
        )
        return to
    }

    private fun sequence(digits: String): String = NepaliDigits.formatSequence(digits, system())

    /** The digit system to write with: the requested one, or the one the text already uses. */
    private fun system(): DigitSystem {
        if (options.digits != DigitSystem.FOLLOW_TEXT) return options.digits
        lastSystem?.let { return it }
        if (!firstSystemKnown) {
            firstSystem = NepaliDigits.systemOf(text)
            firstSystemKnown = true
        }
        return firstSystem ?: DigitSystem.DEVANAGARI
    }

    private fun keep(from: Int, to: Int, category: NumberCategory, rule: NumberRule): Int {
        decisions.add(NumberDecision(tokens.start(from), tokens.end(to - 1), category, rule, null))
        return to
    }

    private fun replace(start: Int, end: Int, replacement: String, category: NumberCategory, rule: NumberRule) {
        val builder = out ?: StringBuilder(text.length + 16).also { out = it }
        builder.appendRange(text, copied, start).append(replacement)
        copied = end
        decisions.add(NumberDecision(start, end, category, rule, replacement))
    }

    private companion object {
        /** Fewer single digits in a row are not written as one digit string: they may be "two or four". */
        const val MIN_SEQUENCE = 6
    }
}

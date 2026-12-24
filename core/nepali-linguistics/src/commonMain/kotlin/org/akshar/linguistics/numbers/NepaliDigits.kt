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

/** Devanagari and international digits: conversion, Nepali grouping, reading of written numbers. */
object NepaliDigits {

    private const val DEVANAGARI_ZERO = '\u0966'

    fun isDevanagariDigit(c: Char): Boolean = c in '\u0966'..'\u096F'

    fun isInternationalDigit(c: Char): Boolean = c in '0'..'9'

    fun isDigit(c: Char): Boolean = isInternationalDigit(c) || isDevanagariDigit(c)

    /** 0 to 9 for a digit of either system, -1 for anything else. */
    fun digitValue(c: Char): Int = when {
        isInternationalDigit(c) -> c - '0'
        isDevanagariDigit(c) -> c - DEVANAGARI_ZERO
        else -> -1
    }

    /**
     * Rewrites every digit of [text] into [system]; all other characters are kept.
     * [DigitSystem.FOLLOW_TEXT] returns [text] unchanged.
     */
    fun convert(text: String, system: DigitSystem): String {
        if (system == DigitSystem.FOLLOW_TEXT) return text
        var out: StringBuilder? = null
        for (i in text.indices) {
            val c = text[i]
            val wrong = if (system == DigitSystem.DEVANAGARI) isInternationalDigit(c) else isDevanagariDigit(c)
            if (wrong) {
                if (out == null) out = StringBuilder(text.length).appendRange(text, 0, i)
                out.append(digit(digitValue(c), system))
            } else {
                out?.append(c)
            }
        }
        return out?.toString() ?: text
    }

    /** The digit system of the first digit in [text], or `null` when it has none. */
    fun systemOf(text: CharSequence, start: Int = 0, end: Int = text.length): DigitSystem? {
        for (i in start until end) {
            val c = text[i]
            if (isDevanagariDigit(c)) return DigitSystem.DEVANAGARI
            if (isInternationalDigit(c)) return DigitSystem.INTERNATIONAL
        }
        return null
    }

    internal fun digit(value: Int, system: DigitSystem): Char =
        if (system == DigitSystem.INTERNATIONAL) '0' + value else DEVANAGARI_ZERO + value

    /**
     * A non-negative whole number in [system]. With [grouping] a number of five or more digits gets Nepali
     * separators: the last three digits, then groups of two (`1,23,45,678`).
     */
    fun format(value: Long, system: DigitSystem = DigitSystem.DEVANAGARI, grouping: Boolean = false): String {
        require(value >= 0) { "non-negative expected: $value" }
        val plain = value.toString()
        val grouped = if (grouping && plain.length >= GROUPING_MIN_DIGITS) group(plain) else plain
        return convert(grouped, resolved(system))
    }

    /** A decimal amount in [system]: sign, whole part (grouped on request), point, fraction digits. */
    fun format(value: NepaliDecimal, system: DigitSystem = DigitSystem.DEVANAGARI, grouping: Boolean = false): String {
        val whole = format(value.whole, system, grouping)
        val sign = if (value.negative) "-" else ""
        if (value.isWhole) return sign + whole
        return sign + whole + "." + convert(value.fraction, resolved(system))
    }

    /** A digit string exactly as given, in [system], never grouped: phone numbers, codes, years. */
    fun formatSequence(digits: String, system: DigitSystem = DigitSystem.DEVANAGARI): String =
        convert(digits, resolved(system))

    private fun resolved(system: DigitSystem): DigitSystem =
        if (system == DigitSystem.FOLLOW_TEXT) DigitSystem.DEVANAGARI else system

    /** Nepali grouping of a string of international digits. */
    internal fun group(digits: String): String {
        if (digits.length <= 3) return digits
        val out = StringBuilder(digits.length + digits.length / 2)
        val head = digits.length - 3
        var i = 0
        val first = if (head % 2 == 0) 2 else 1
        out.appendRange(digits, 0, first)
        i = first
        while (i < head) {
            out.append(',').appendRange(digits, i, i + 2)
            i += 2
        }
        out.append(',').appendRange(digits, head, digits.length)
        return out.toString()
    }

    /**
     * Reads a written number: digits of either system, grouping commas in any position between digits, and at
     * most one decimal point. Returns `null` for anything else, for mixed digit systems and for a whole part
     * that does not fit a `Long`.
     */
    fun parse(text: CharSequence, start: Int = 0, end: Int = text.length): NepaliDecimal? {
        var i = start
        var negative = false
        if (i < end && (text[i] == '-' || text[i] == '\u2212')) {
            negative = true
            i++
        }
        var whole = 0L
        var wholeDigits = 0
        var fraction: StringBuilder? = null
        var devanagari = false
        var international = false
        var previousDigit = false
        while (i < end) {
            val c = text[i]
            val value = digitValue(c)
            if (value >= 0) {
                if (isDevanagariDigit(c)) devanagari = true else international = true
                if (fraction != null) {
                    fraction.append('0' + value)
                } else {
                    if (whole > (Long.MAX_VALUE - value) / 10) return null
                    whole = whole * 10 + value
                    wholeDigits++
                }
                previousDigit = true
            } else if (c == ',' && previousDigit && fraction == null && i + 1 < end && isDigit(text[i + 1])) {
                previousDigit = false
            } else if (c == '.' && previousDigit && fraction == null && i + 1 < end && isDigit(text[i + 1])) {
                fraction = StringBuilder()
                previousDigit = false
            } else {
                return null
            }
            i++
        }
        if (wholeDigits == 0 || (devanagari && international)) return null
        return NepaliDecimal(whole, fraction?.toString() ?: "", negative)
    }

    /** The digits of [text] as international digits, everything else dropped. */
    fun digitsOnly(text: CharSequence, start: Int = 0, end: Int = text.length): String {
        val out = StringBuilder(end - start)
        for (i in start until end) {
            val value = digitValue(text[i])
            if (value >= 0) out.append('0' + value)
        }
        return out.toString()
    }

    /**
     * The kind of Nepali phone number that [digits] (international digits, no country code) is, or `null`
     * when it is not one: a mobile number has ten digits and starts with 96, 97 or 98; a landline number with
     * its area code has nine digits and starts with 0.
     */
    fun phoneKind(digits: String): PhoneKind? = when {
        digits.length == 10 && digits[0] == '9' && digits[1] in '6'..'8' -> PhoneKind.MOBILE
        digits.length == 9 && digits[0] == '0' && digits[1] != '0' -> PhoneKind.LANDLINE
        else -> null
    }

    private const val GROUPING_MIN_DIGITS = 5
}

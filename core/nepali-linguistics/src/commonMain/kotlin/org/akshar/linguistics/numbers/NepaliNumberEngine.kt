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

/**
 * The shared Nepali number engine: one object, one set of tables, used by voice typing, Romanized typing,
 * autocorrection and prediction alike.
 *
 * It is deterministic (the same input and options always give the same output), works fully offline, loads
 * nothing, and keeps nothing: no text that passes through it is logged, stored or learned. Phone numbers and
 * amounts are handled like any other number and leave no trace.
 *
 * - [normalize] and [analyze] decide, number by number, whether the number words of a text become digits.
 *   Text without a number is returned as the same instance; running the result through again changes nothing.
 * - [parse], [words] and [digits] read and write a single typed number: plain numbers, decimals, fractions,
 *   ordinals, percentages, currencies, dates, times, phone numbers and measurements.
 * - [isProtected], [digitForm] and [followers] are what autocorrection, the Romanized candidates and the
 *   prediction row ask.
 */
object NepaliNumberEngine {

    /** [text] with its numbers written the way [options] asks. */
    fun normalize(text: String, options: NumberOptions = NumberOptions.DEFAULT): String = analyze(text, options).text

    /** As [normalize], with every decision and the rule that made it. */
    fun analyze(text: String, options: NumberOptions = NumberOptions.DEFAULT): NumberNormalization {
        if (!mayHoldNumber(text)) return NumberNormalization(text, emptyList())
        return NumberNormalizer(text, options).run()
    }

    /** The typed number that the whole of [text] is, in words or digits, or `null`. */
    fun parse(text: String): NumberExpression? = NumberExpressionParser.parse(text)

    /** The spoken form of [expression]. */
    fun words(expression: NumberExpression): String = NepaliNumberFormatter.words(expression)

    /** The written form of [expression] with digits. */
    fun digits(expression: NumberExpression, options: NumberOptions = NumberOptions.DEFAULT): String =
        NepaliNumberFormatter.digits(expression, options)

    /** The whole number that [text] is, in words (`एक सय पाँच`) or digits (`१०५`, `105`, `1,05`), or `null`. */
    fun valueOf(text: String): Long? {
        val plain = parse(text) as? NumberExpression.Plain ?: return null
        return if (plain.negative) -plain.value else plain.value
    }

    /** `true` for a number word in any accepted spelling: `पच्चीस`, `पच्चिस`, `सय`, `साढे`, `पाँचौँ`. */
    fun isNumberWord(word: String): Boolean = NepaliNumberWords.isNumberWord(word)

    /**
     * `true` for a token that must never be autocorrected into something else: a number word, or anything
     * written with a digit of either system (a digit string, an amount, a date, a time, a phone number).
     */
    fun isProtected(token: String): Boolean {
        for (c in token) if (NepaliDigits.isDigit(c)) return true
        return NepaliNumberWords.isNumberWord(token)
    }

    /**
     * The digits for a single cardinal word (`पचास` gives `५०`, `सय` gives `१००`), or `null` when [word] is
     * not one. For the candidate row: the word stays the first candidate, this may be offered below it.
     */
    fun digitForm(word: String, system: DigitSystem = DigitSystem.DEVANAGARI): String? {
        val value = NepaliNumberWords.valueOfWord(word) ?: return null
        return NepaliDigits.format(value, system)
    }

    /**
     * The classifiers and units that Nepali puts after a number, most likely first, for the word typed or
     * spoken just before the cursor. Empty when [previous] is not a number. The list is a small fixed table:
     * a caller ranks it below a strong learned prediction.
     */
    fun followers(previous: String, limit: Int = DEFAULT_FOLLOWERS): List<String> {
        val value = when (val parsed = parse(previous)) {
            is NumberExpression.Plain -> if (parsed.negative) return emptyList() else parsed.value
            is NumberExpression.Decimal -> -1L
            else -> return emptyList()
        }
        val out = ArrayList<String>(limit)
        fun offer(word: String) {
            if (out.size < limit && word !in out) out.add(word)
        }
        if (value in YEAR_RANGE) offer("साल")
        if (value in 1..12) offer("बजे")
        if (value in 1..32) offer("गते")
        if (value in 1..100) offer("प्रतिशत")
        for (word in FOLLOWERS) offer(word)
        return out
    }

    private fun mayHoldNumber(text: String): Boolean {
        for (c in text) if (c in '\u0900'..'\u097F' || c in '0'..'9') return true
        return false
    }

    /** जना and वटा first: they follow a number more often than any unit. बजे and गते are offered by value only. */
    private val FOLLOWERS: List<String> = listOf(
        "जना", "वटा", "रुपैयाँ", "प्रतिशत", "वर्ष", "दिन", "किलो", "महिना", "पटक", "घण्टा", "मिनेट",
        "हजार", "लाख", "करोड", "मिटर", "लिटर",
    )

    private val YEAR_RANGE = 1900L..2200L
    private const val DEFAULT_FOLLOWERS = 8
}

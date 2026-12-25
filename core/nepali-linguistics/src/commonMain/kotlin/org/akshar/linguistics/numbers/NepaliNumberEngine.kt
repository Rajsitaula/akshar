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
     * [typed] with its international digits written as Devanagari digits (`2081` gives `२०८१`, `12:30` gives
     * `१२:३०`), or `null` when [typed] is not a plain number: it must hold a digit and nothing but digits
     * and the marks that stand inside numbers. For the candidate row of a Latin layout, by setting: what was
     * typed stays the first candidate.
     */
    fun devanagariDigits(typed: String): String? {
        var digits = 0
        for (c in typed) {
            when {
                c in '0'..'9' -> digits++
                c !in NUMBER_MARKS -> return null
            }
        }
        return if (digits == 0) null else NepaliDigits.convert(typed, DigitSystem.DEVANAGARI)
    }

    /**
     * Number of places in [word] where a digit and a letter meet in a way Nepali writing does not use: a
     * digit right after a letter (`ए१`, `पचा०`), or a letter right after a digit when what follows is not an
     * ordinal ending, a postposition, a unit or a classifier (`८सी`, but not `५औँ`, `२०८१मा`, `१०वटा`).
     * 0 for a word without a digit, for a plain digit string and for digits next to Latin letters (`5kg`).
     * A speech decoder uses it: such a word is a recogniser writing half of a number in digits.
     */
    fun digitLetterBreaks(word: String): Int {
        var breaks = 0
        for (i in 1 until word.length) {
            val digit = NepaliDigits.isDigit(word[i])
            val digitBefore = NepaliDigits.isDigit(word[i - 1])
            if (digit && !digitBefore && isLetter(word[i - 1])) {
                breaks++
            } else if (!digit && digitBefore && isLetter(word[i]) && !isNumberEnding(word.substring(i))) {
                breaks++
            }
        }
        return breaks
    }

    /** Devanagari only: Latin letters next to digits (`5kg`, `mp3`, `4G`) are ordinary writing. */
    private fun isLetter(c: Char): Boolean = c in '\u0900'..'\u097F' && !NepaliDigits.isDigit(c)

    /** What may be written right after digits without a space: `औँ`, `मा`, `वटा`, `जनाले`. */
    private fun isNumberEnding(tail: String): Boolean {
        if (isBareNumberEnding(tail)) return true
        for (suffix in NepaliNumberMarkers.SUFFIXES) {
            if (tail == suffix) return true
            if (tail.length > suffix.length && tail.endsWith(suffix) &&
                isBareNumberEnding(tail.substring(0, tail.length - suffix.length))
            ) {
                return true
            }
        }
        return false
    }

    private fun isBareNumberEnding(tail: String): Boolean =
        tail in ORDINAL_ENDINGS || tail in NepaliNumberMarkers.CLASSIFIERS || NepaliNumberMarkers.lookup(tail) != null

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
        if (value in YEAR_RANGE) offer(YEAR_FOLLOWER)
        if (value in 1..12) offer(HOUR_FOLLOWER)
        if (value in 1..32) offer(DAY_FOLLOWER)
        if (value in 1..100) offer(PERCENT_FOLLOWER)
        for (word in FOLLOWERS) offer(word)
        return out
    }

    /**
     * `true` for a word that [followers] offers after some number: the classifiers, the units of
     * the fixed table and the words offered by value. The follower term of the Romanized candidates
     * and the number-context discount of the dictionary build both ask this one function, so the
     * build takes weight only from words that the keyboard lifts again after a number.
     */
    fun isFollower(word: String): Boolean = word in FOLLOWER_SET

    /** Every word for which [isFollower] holds, sorted: for tools and tests that check the whole class. */
    fun followerWords(): List<String> = FOLLOWER_SET.sorted()

    private fun mayHoldNumber(text: String): Boolean {
        for (c in text) if (c in '\u0900'..'\u097F' || c in '0'..'9') return true
        return false
    }

    /** जना and वटा first: they follow a number more often than any unit. बजे and गते are offered by value only. */
    private val FOLLOWERS: List<String> = listOf(
        "जना", "वटा", "रुपैयाँ", "प्रतिशत", "वर्ष", "दिन", "किलो", "महिना", "पटक", "घण्टा", "मिनेट",
        "हजार", "लाख", "करोड", "मिटर", "लिटर",
    )

    private const val YEAR_FOLLOWER = "साल"
    private const val HOUR_FOLLOWER = "बजे"
    private const val DAY_FOLLOWER = "गते"
    private const val PERCENT_FOLLOWER = "प्रतिशत"

    private val FOLLOWER_SET: Set<String> = HashSet<String>().apply {
        addAll(FOLLOWERS)
        addAll(NepaliNumberMarkers.CLASSIFIERS)
        add(YEAR_FOLLOWER)
        add(HOUR_FOLLOWER)
        add(DAY_FOLLOWER)
        add(PERCENT_FOLLOWER)
    }

    private val YEAR_RANGE = 1900L..2200L
    private const val NUMBER_MARKS = ",.:/-+%"
    private val ORDINAL_ENDINGS: Set<String> = setOf("औँ", "औं", "ौँ", "ौं")
    private const val DEFAULT_FOLLOWERS = 8
}

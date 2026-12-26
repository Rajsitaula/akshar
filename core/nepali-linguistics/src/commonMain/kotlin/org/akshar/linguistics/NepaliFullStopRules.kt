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

/**
 * The rules of the full stop on Nepali layouts, without state: what the key inserts, when a second
 * tap swaps the mark, when a `।` is repaired to `.`, and what a double space inserts.
 * [NepaliFullStopSession] is the stateful form an editor drives.
 */
object NepaliFullStopRules {
    const val DANDA: String = "\u0964"
    const val PERIOD: String = "."

    private val SENTENCE_END_CHARS: Set<Char> = setOf('.', '!', '?', '\u203D', '\u0964', '\u0965')

    /**
     * Field types, by the names HTML and the keyboard use for them, that take no Nepali
     * punctuation: a full stop typed there is always a literal period.
     */
    private val TECHNICAL_FIELD_TYPES: Set<String> = setOf(
        "password", "email", "url", "uri", "number", "tel", "phone",
        "date", "time", "datetime", "datetime-local", "month", "week",
    )

    /**
     * One tap of the full stop key.
     *
     * @param swappable the mark the previous tap inserted, when this tap follows it quickly and the
     *   cursor has not moved since; `null` for an ordinary tap.
     */
    fun tap(textBefore: CharSequence, isProseField: Boolean, swappable: String?): NepaliFullStopSession.Step {
        if (swappable != null) {
            val tail = if (textBefore.endsWith(" ")) " " else ""
            val marked = swappable + tail
            // The second and later periods of an ellipsis are not swapped back to a danda.
            val inPeriodRun = swappable == PERIOD && textBefore.dropLast(marked.length).endsWith(PERIOD)
            if (textBefore.endsWith(marked) && !inPeriodRun) {
                val other = if (swappable == DANDA) PERIOD else DANDA
                return NepaliFullStopSession.Step(marked.length, other, isSwap = true)
            }
        }
        return NepaliFullStopSession.Step(0, if (isLiteralPeriod(textBefore, isProseField)) PERIOD else DANDA)
    }

    /**
     * Returns `true` when the key must insert a literal period: a technical field, directly
     * after an ASCII digit or another period, or at the end of a token that is visibly an
     * address, host name or identifier. An ordinary Latin word (a loanword ending a sentence) is not one.
     */
    fun isLiteralPeriod(textBefore: CharSequence, isProseField: Boolean): Boolean {
        if (!isProseField) return true
        val last = textBefore.lastOrNull() ?: return false
        // A period directly before the cursor continues a run of periods (an ellipsis).
        if (last in '0'..'9' || last == '.') return true
        val token = textBefore.takeLastWhile(::isRomanizedTokenChar)
        return token.indexOf('@') > 0 ||
            token.contains("://") ||
            token.contains('_') && token.any(::isAsciiLetter) ||
            token.toString().equals("www", ignoreCase = true) ||
            hasDottedPart(token)
    }

    /**
     * Returns `true` when the `।` at the end of [textBefore], which the full stop key has just
     * inserted, must become `.` because [typed] shows it was a decimal point or part of a host name.
     */
    fun shouldRestorePeriod(textBefore: CharSequence, typed: String): Boolean {
        if (textBefore.length < 2 || textBefore.last() != DevanagariScript.DANDA) return false
        val next = typed.firstOrNull() ?: return false
        val prior = textBefore[textBefore.length - 2]
        return when {
            isAsciiLetter(prior) -> isAsciiLetter(next) || next in '0'..'9'
            isDigit(prior) -> isDigit(next)
            else -> false
        }
    }

    /**
     * What replaces the last space when space is tapped twice, or `null` to type a plain space.
     *
     * Handles words ending in a matra (`"नेपाली "`), gives `"। "` on Nepali layouts (also after a
     * Latin word or a number, which is a sentence end once a space follows) and `". "` on other
     * layouts and in technical fields, and adds nothing after an existing sentence end.
     */
    fun doubleSpaceReplacement(textBefore: String, languageCode: String, isProseField: Boolean): String? {
        if (textBefore.length < 2 || textBefore.last() != ' ') return null
        val preceding = textBefore[textBefore.length - 2]
        if (preceding.isWhitespace() || preceding in SENTENCE_END_CHARS) return null
        return if (languageCode.equals("ne", ignoreCase = true) && isProseField) "$DANDA " else "$PERIOD "
    }

    /** `false` for the technical field types (`email`, `url`, `password`, `number`, ...), else `true`. */
    fun isProseFieldType(fieldType: String): Boolean = fieldType.trim().lowercase() !in TECHNICAL_FIELD_TYPES

    /**
     * Returns `true` for characters that can belong inside an in-progress Romanized Nepali token
     * (including Latin letters, digits, Romanized markers, and URL/email/handle chars so English
     * and structured tokens remain intact instead of splitting mid-token).
     */
    fun isRomanizedTokenChar(ch: Char): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "'*^@#._-:/"

    /** `true` when [token] has a period between two ASCII letters or digits, as in `example.com`. */
    private fun hasDottedPart(token: CharSequence): Boolean = (1 until token.length - 1).any { i ->
        token[i] == '.' && isAsciiAlphanumeric(token[i - 1]) && isAsciiAlphanumeric(token[i + 1])
    }

    private fun isAsciiAlphanumeric(ch: Char): Boolean = isAsciiLetter(ch) || ch in '0'..'9'

    private fun isAsciiLetter(ch: Char): Boolean = ch in 'a'..'z' || ch in 'A'..'Z'

    private fun isDigit(ch: Char): Boolean = ch in '0'..'9' || DevanagariScript.isNepaliDigit(ch)
}

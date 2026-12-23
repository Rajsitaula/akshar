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

package dev.patrickgold.florisboard.ime.nlp

import org.akshar.linguistics.DevanagariScript

/**
 * Decides what the Romanized Nepali full stop key inserts: the पूर्णविराम (`।`) by default, or a
 * literal period where the text is clearly technical. Pure Kotlin so every rule is JVM-testable.
 *
 * One instance keeps the little state needed for two follow-ups:
 * - a quick second tap swaps the mark the first tap inserted (`।` and `.`);
 * - a `।` that turns out to sit inside `example.com` or `३.५` becomes `.` when the next
 *   letter or digit is typed directly after it.
 *
 * Both only apply while the cursor is still exactly where the key left it. Nothing typed is
 * stored: the state is the inserted mark, the cursor position and a flag.
 */
class NepaliFullStopSession {
    /**
     * What to do for one tap of the key: delete [deleteBefore] characters, then insert [insert].
     * [isSwap] marks the replacement made by a quick second tap.
     */
    data class Step(val deleteBefore: Int, val insert: String, val isSwap: Boolean = false)

    private var lastStep: Step? = null
    private var lastCursor: Int = -1

    /**
     * Returns the edit for a tap of the key.
     *
     * @param textBefore Text before the cursor (or the composing token on raw editors).
     * @param cursor Current cursor position, `-1` when the editor does not report one.
     * @param isProseField `false` in password, email, URI, number, phone and date fields.
     * @param isConsecutiveTap `true` when the previous key release was this same key, within
     *   the double tap timeout.
     */
    fun onFullStopTap(
        textBefore: CharSequence,
        cursor: Int,
        isProseField: Boolean,
        isConsecutiveTap: Boolean,
    ): Step {
        val previous = lastStep
        if (previous != null && !previous.isSwap && isConsecutiveTap && cursor == lastCursor) {
            val tail = if (textBefore.endsWith(" ")) " " else ""
            val marked = previous.insert + tail
            // The second and later periods of an ellipsis are not swapped back to a danda.
            val inPeriodRun = previous.insert == PERIOD && textBefore.dropLast(marked.length).endsWith(PERIOD)
            if (textBefore.endsWith(marked) && !inPeriodRun) {
                val other = if (previous.insert == DANDA) PERIOD else DANDA
                return Step(previous.insert.length + tail.length, other, isSwap = true)
            }
        }
        return Step(0, if (isLiteralPeriod(textBefore, isProseField)) PERIOD else DANDA)
    }

    /** Records that [step] was applied and left the cursor at [cursorAfter]. */
    fun onStepApplied(step: Step, cursorAfter: Int) {
        lastStep = step
        lastCursor = cursorAfter
    }

    /**
     * Returns `true` when the `।` this key just inserted must become `.` before [typed] is
     * committed. A mark the user chose with a second tap is never changed.
     */
    fun shouldRestorePeriod(textBefore: CharSequence, cursor: Int, typed: String): Boolean {
        val previous = lastStep ?: return false
        lastStep = null
        if (previous.isSwap || previous.insert != DANDA || cursor != lastCursor) return false
        if (textBefore.length < 2 || textBefore.last() != DevanagariScript.DANDA) return false
        val next = typed.firstOrNull() ?: return false
        val prior = textBefore[textBefore.length - 2]
        return when {
            isAsciiLetter(prior) -> isAsciiLetter(next) || next in '0'..'9'
            isDigit(prior) -> isDigit(next)
            else -> false
        }
    }

    companion object {
        const val DANDA: String = "\u0964"
        const val PERIOD: String = "."

        private val DOTTED_TOKEN = Regex("[A-Za-z0-9]\\.[A-Za-z0-9]")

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
            val token = textBefore.takeLastWhile(AksharInputPolicy::isRomanizedTokenChar)
            return token.indexOf('@') > 0 ||
                token.contains("://") ||
                token.contains('_') && token.any(::isAsciiLetter) ||
                token.toString().equals("www", ignoreCase = true) ||
                DOTTED_TOKEN.containsMatchIn(token)
        }

        private fun isAsciiLetter(ch: Char): Boolean = ch in 'a'..'z' || ch in 'A'..'Z'

        private fun isDigit(ch: Char): Boolean = ch in '0'..'9' || DevanagariScript.isNepaliDigit(ch)
    }
}

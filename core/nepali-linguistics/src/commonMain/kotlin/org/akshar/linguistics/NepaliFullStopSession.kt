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
 * Decides what the Romanized Nepali full stop key inserts: the पूर्णविराम (`।`) by default, or a
 * literal period where the text is clearly technical. The rules are in [NepaliFullStopRules]; this
 * class adds the little state an editor needs for two follow-ups:
 * - a quick second tap swaps the mark the first tap inserted (`।` and `.`);
 * - a `।` that turns out to sit inside `example.com` or `३.५` becomes `.` when the next
 *   letter or digit is typed directly after it.
 *
 * Both only apply while the cursor is still exactly where the key left it. Nothing typed is
 * stored: the state is the inserted mark, the cursor position and a flag.
 *
 * Shared by the Android keyboard and the website, so both type the same marks.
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
        val previous = lastStep?.takeIf { !it.isSwap && isConsecutiveTap && cursor == lastCursor }
        return NepaliFullStopRules.tap(textBefore, isProseField, swappable = previous?.insert)
    }

    /** Records that [step] was applied and left the cursor at [cursorAfter]. */
    fun onStepApplied(step: Step, cursorAfter: Int) {
        lastStep = step
        lastCursor = cursorAfter
    }

    /**
     * `true` when the last applied full-stop tap inserted an automatic `।` that might need to be
     * restored to `.` on the next character (fast O(1) guard to avoid editor IPC on every keystroke).
     */
    fun hasPendingDanda(): Boolean {
        val previous = lastStep ?: return false
        return !previous.isSwap && previous.insert == DANDA
    }

    /**
     * Returns `true` when the `।` this key just inserted must become `.` before [typed] is
     * committed. A mark the user chose with a second tap is never changed.
     */
    fun shouldRestorePeriod(textBefore: CharSequence, cursor: Int, typed: String): Boolean {
        val previous = lastStep ?: return false
        lastStep = null
        if (previous.isSwap || previous.insert != DANDA || cursor != lastCursor) return false
        return NepaliFullStopRules.shouldRestorePeriod(textBefore, typed)
    }

    companion object {
        const val DANDA: String = NepaliFullStopRules.DANDA
        const val PERIOD: String = NepaliFullStopRules.PERIOD

        /** See [NepaliFullStopRules.isLiteralPeriod]. */
        fun isLiteralPeriod(textBefore: CharSequence, isProseField: Boolean): Boolean =
            NepaliFullStopRules.isLiteralPeriod(textBefore, isProseField)
    }
}

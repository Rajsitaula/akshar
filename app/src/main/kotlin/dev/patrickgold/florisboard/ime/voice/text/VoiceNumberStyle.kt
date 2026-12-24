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

package dev.patrickgold.florisboard.ime.voice.text

import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.NumberOptions
import org.akshar.linguistics.numbers.NumberStyle

/**
 * How dictated numbers are written (`voice__number_style`). The choice is the user's; the rules behind
 * each value are those of the shared number engine (`docs/linguistics/NUMBERS.md`).
 */
enum class VoiceNumberStyle {
    /** Numbers stay as they were spoken: `पाँच सय रुपैयाँ`. */
    WORDS,

    /** Digits where the form is clearly numeric (amounts, compounds, dates, hours), words elsewhere. */
    SMART,

    /** Every quantity becomes digits; idioms and an indefinite `एक` still stay words. */
    DIGITS;

    /**
     * The engine options for this style, or `null` when the engine does not run. [internationalDigits]
     * writes `0` to `9` instead of `०` to `९`.
     */
    fun options(internationalDigits: Boolean = false): NumberOptions? {
        val style = when (this) {
            WORDS -> return null
            SMART -> NumberStyle.DIGITS_WHERE_NUMERIC
            DIGITS -> NumberStyle.ALWAYS_DIGITS
        }
        return NumberOptions(
            style = style,
            digits = if (internationalDigits) DigitSystem.INTERNATIONAL else DigitSystem.DEVANAGARI,
        )
    }
}

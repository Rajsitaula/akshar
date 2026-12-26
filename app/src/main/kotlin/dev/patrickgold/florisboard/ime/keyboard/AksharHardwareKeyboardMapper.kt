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

package dev.patrickgold.florisboard.ime.keyboard

import android.view.KeyEvent
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import org.akshar.linguistics.NepaliHardwareKeyMapper

/**
 * Pure decision and keycode-mapping layer for physical (Bluetooth / USB / Chromebook) keyboards
 * across all Akshar layouts.
 *
 * Keeps all Android framework [KeyEvent] instance dependencies out of the decision logic so every
 * layout, modifier, and sensitive-field guard is directly unit-tested on JVM.
 */
object AksharHardwareKeyboardMapper {

    sealed interface HardwareKeyAction {
        /** Do not intercept; let Android handle the hardware key natively. */
        data object Passthrough : HardwareKeyAction

        /** Consume the key without modifying text (for example, repeated language-switch hold). */
        data object ConsumeNoOp : HardwareKeyAction

        /** Switch to the next enabled Akshar layout (physical Globe / Language Switch key). */
        data object LanguageSwitch : HardwareKeyAction

        /** Run Akshar's Devanagari-aware / 1-tap-revert Backspace handler. */
        data object Backspace : HardwareKeyAction

        /** Route [text] through Akshar's composing, Unicode composition, and auto-commit pipeline. */
        data class CommitText(val text: String) : HardwareKeyAction
    }

    /**
     * Converts a physical US-QWERTY Android [keyCode] plus [isShiftPressed] (and optional
     * [isCapsLockOn] for A..Z letter keys) into the corresponding ASCII keycap character, or
     * `null` for non-character keys (arrows, navigation, function keys).
     */
    fun keyCodeToUsAscii(keyCode: Int, isShiftPressed: Boolean, isCapsLockOn: Boolean = false): Char? {
        val letterShifted = isShiftPressed xor isCapsLockOn
        return when (keyCode) {
            KeyEvent.KEYCODE_GRAVE -> if (isShiftPressed) '~' else '`'
            KeyEvent.KEYCODE_1 -> if (isShiftPressed) '!' else '1'
            KeyEvent.KEYCODE_2 -> if (isShiftPressed) '@' else '2'
            KeyEvent.KEYCODE_3 -> if (isShiftPressed) '#' else '3'
            KeyEvent.KEYCODE_4 -> if (isShiftPressed) '$' else '4'
            KeyEvent.KEYCODE_5 -> if (isShiftPressed) '%' else '5'
            KeyEvent.KEYCODE_6 -> if (isShiftPressed) '^' else '6'
            KeyEvent.KEYCODE_7 -> if (isShiftPressed) '&' else '7'
            KeyEvent.KEYCODE_8 -> if (isShiftPressed) '*' else '8'
            KeyEvent.KEYCODE_9 -> if (isShiftPressed) '(' else '9'
            KeyEvent.KEYCODE_0 -> if (isShiftPressed) ')' else '0'
            KeyEvent.KEYCODE_MINUS -> if (isShiftPressed) '_' else '-'
            KeyEvent.KEYCODE_EQUALS -> if (isShiftPressed) '+' else '='

            KeyEvent.KEYCODE_Q -> if (letterShifted) 'Q' else 'q'
            KeyEvent.KEYCODE_W -> if (letterShifted) 'W' else 'w'
            KeyEvent.KEYCODE_E -> if (letterShifted) 'E' else 'e'
            KeyEvent.KEYCODE_R -> if (letterShifted) 'R' else 'r'
            KeyEvent.KEYCODE_T -> if (letterShifted) 'T' else 't'
            KeyEvent.KEYCODE_Y -> if (letterShifted) 'Y' else 'y'
            KeyEvent.KEYCODE_U -> if (letterShifted) 'U' else 'u'
            KeyEvent.KEYCODE_I -> if (letterShifted) 'I' else 'i'
            KeyEvent.KEYCODE_O -> if (letterShifted) 'O' else 'o'
            KeyEvent.KEYCODE_P -> if (letterShifted) 'P' else 'p'
            KeyEvent.KEYCODE_LEFT_BRACKET -> if (isShiftPressed) '{' else '['
            KeyEvent.KEYCODE_RIGHT_BRACKET -> if (isShiftPressed) '}' else ']'
            KeyEvent.KEYCODE_BACKSLASH -> if (isShiftPressed) '|' else '\\'

            KeyEvent.KEYCODE_A -> if (letterShifted) 'A' else 'a'
            KeyEvent.KEYCODE_S -> if (letterShifted) 'S' else 's'
            KeyEvent.KEYCODE_D -> if (letterShifted) 'D' else 'd'
            KeyEvent.KEYCODE_F -> if (letterShifted) 'F' else 'f'
            KeyEvent.KEYCODE_G -> if (letterShifted) 'G' else 'g'
            KeyEvent.KEYCODE_H -> if (letterShifted) 'H' else 'h'
            KeyEvent.KEYCODE_J -> if (letterShifted) 'J' else 'j'
            KeyEvent.KEYCODE_K -> if (letterShifted) 'K' else 'k'
            KeyEvent.KEYCODE_L -> if (letterShifted) 'L' else 'l'
            KeyEvent.KEYCODE_SEMICOLON -> if (isShiftPressed) ':' else ';'
            KeyEvent.KEYCODE_APOSTROPHE -> if (isShiftPressed) '"' else '\''

            KeyEvent.KEYCODE_Z -> if (letterShifted) 'Z' else 'z'
            KeyEvent.KEYCODE_X -> if (letterShifted) 'X' else 'x'
            KeyEvent.KEYCODE_C -> if (letterShifted) 'C' else 'c'
            KeyEvent.KEYCODE_V -> if (letterShifted) 'V' else 'v'
            KeyEvent.KEYCODE_B -> if (letterShifted) 'B' else 'b'
            KeyEvent.KEYCODE_N -> if (letterShifted) 'N' else 'n'
            KeyEvent.KEYCODE_M -> if (letterShifted) 'M' else 'm'
            KeyEvent.KEYCODE_COMMA -> if (isShiftPressed) '<' else ','
            KeyEvent.KEYCODE_PERIOD -> if (isShiftPressed) '>' else '.'
            KeyEvent.KEYCODE_SLASH -> if (isShiftPressed) '?' else '/'

            else -> null
        }
    }

    /**
     * Resolves what Akshar should do for a physical keyboard `ACTION_DOWN` event.
     *
     * Safety invariants:
     * - Shortcut chords (`Ctrl`, `Alt`, `Meta`, `Sym`, `Fn`) ALWAYS pass through untouched.
     * - English QWERTY (`qwerty`) and unknown non-Nepali layouts ALWAYS pass through untouched.
     * - Password, Email, Numeric, and Phone fields NEVER remap physical keys into Devanagari or
     *   Romanized transliteration.
     * - URI fields pass through on `nepali_romanized` so URLs are never mangled.
     */
    fun resolveKeyAction(
        keyCode: Int,
        unicodeChar: Int,
        isShiftPressed: Boolean,
        hasShortcutModifier: Boolean,
        repeatCount: Int,
        charactersLayoutId: String,
        keyboardMode: KeyboardMode,
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        isCapsLockOn: Boolean = false,
    ): HardwareKeyAction {
        if (hasShortcutModifier) {
            return HardwareKeyAction.Passthrough
        }

        if (keyCode == KeyEvent.KEYCODE_LANGUAGE_SWITCH) {
            return if (repeatCount == 0) {
                HardwareKeyAction.LanguageSwitch
            } else {
                HardwareKeyAction.ConsumeNoOp
            }
        }

        val layout = NepaliHardwareKeyMapper.layoutForCharactersId(charactersLayoutId)
        if (layout == NepaliHardwareKeyMapper.Layout.PASSTHROUGH) {
            return HardwareKeyAction.Passthrough
        }

        // Never remap sensitive or non-text numeric/phone fields.
        if (AksharInputPolicy.isPasswordField(keyVariation, inputVariation) ||
            AksharInputPolicy.isEmailField(keyVariation, inputVariation) ||
            keyboardMode == KeyboardMode.NUMERIC ||
            keyboardMode == KeyboardMode.PHONE ||
            keyboardMode == KeyboardMode.PHONE2
        ) {
            return HardwareKeyAction.Passthrough
        }
        if (layout == NepaliHardwareKeyMapper.Layout.ROMANIZED &&
            AksharInputPolicy.isUriField(keyVariation, inputVariation)
        ) {
            return HardwareKeyAction.Passthrough
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            return HardwareKeyAction.Backspace
        }

        if (NepaliHardwareKeyMapper.isDirectDevanagariLayout(layout)) {
            val ascii = keyCodeToUsAscii(keyCode, isShiftPressed, isCapsLockOn) ?: return HardwareKeyAction.Passthrough
            val mapped = NepaliHardwareKeyMapper.mapDirectKey(layout, ascii) ?: ascii.toString()
            return HardwareKeyAction.CommitText(mapped)
        }

        // Romanized Nepali: route printable characters through Akshar's composing + transliteration pipeline.
        val printable = when {
            unicodeChar >= 0x20 && unicodeChar != 0x7F -> unicodeChar.toChar()
            else -> keyCodeToUsAscii(keyCode, isShiftPressed, isCapsLockOn)
        } ?: return HardwareKeyAction.Passthrough

        return HardwareKeyAction.CommitText(printable.toString())
    }
}

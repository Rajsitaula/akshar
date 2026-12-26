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
import dev.patrickgold.florisboard.ime.keyboard.AksharHardwareKeyboardMapper.HardwareKeyAction
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import kotlin.test.Test
import kotlin.test.assertEquals

class AksharHardwareKeyboardMapperTest {

    private fun resolve(
        keyCode: Int,
        unicodeChar: Int = 0,
        isShiftPressed: Boolean = false,
        isCapsLockOn: Boolean = false,
        hasShortcutModifier: Boolean = false,
        repeatCount: Int = 0,
        charactersLayoutId: String,
        keyboardMode: KeyboardMode = KeyboardMode.CHARACTERS,
        keyVariation: KeyVariation = KeyVariation.NORMAL,
        inputVariation: InputAttributes.Variation = InputAttributes.Variation.NORMAL,
    ): HardwareKeyAction = AksharHardwareKeyboardMapper.resolveKeyAction(
        keyCode = keyCode,
        unicodeChar = unicodeChar,
        isShiftPressed = isShiftPressed,
        isCapsLockOn = isCapsLockOn,
        hasShortcutModifier = hasShortcutModifier,
        repeatCount = repeatCount,
        charactersLayoutId = charactersLayoutId,
        keyboardMode = keyboardMode,
        keyVariation = keyVariation,
        inputVariation = inputVariation,
    )

    @Test
    fun englishQwertyAlwaysPassesThrough() {
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(KeyEvent.KEYCODE_A, unicodeChar = 'a'.code, charactersLayoutId = "qwerty"),
        )
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(KeyEvent.KEYCODE_DEL, charactersLayoutId = "qwerty"),
        )
    }

    @Test
    fun bakamanTraditionalMapsDevanagariCharactersAndConjuncts() {
        // a -> ब, s -> क, d -> म, f -> ा, g -> न
        assertEquals(HardwareKeyAction.CommitText("ब"), resolve(KeyEvent.KEYCODE_A, charactersLayoutId = "nepali_bakaman"))
        assertEquals(HardwareKeyAction.CommitText("क"), resolve(KeyEvent.KEYCODE_S, charactersLayoutId = "nepali_bakaman"))
        assertEquals(HardwareKeyAction.CommitText("म"), resolve(KeyEvent.KEYCODE_D, charactersLayoutId = "nepali_bakaman"))
        assertEquals(HardwareKeyAction.CommitText("ा"), resolve(KeyEvent.KEYCODE_F, charactersLayoutId = "nepali_bakaman"))
        assertEquals(HardwareKeyAction.CommitText("न"), resolve(KeyEvent.KEYCODE_G, charactersLayoutId = "nepali_bakaman"))
        // Shift+S on MPP Traditional = ङ्क
        assertEquals(
            HardwareKeyAction.CommitText("ङ्क"),
            resolve(KeyEvent.KEYCODE_S, isShiftPressed = true, charactersLayoutId = "nepali_bakaman"),
        )
        // Period = ।, Equals = ZWJ, Shift+Equals = ZWNJ
        assertEquals(HardwareKeyAction.CommitText("।"), resolve(KeyEvent.KEYCODE_PERIOD, charactersLayoutId = "nepali_bakaman"))
        assertEquals(HardwareKeyAction.CommitText("\u200D"), resolve(KeyEvent.KEYCODE_EQUALS, charactersLayoutId = "nepali_bakaman"))
        assertEquals(
            HardwareKeyAction.CommitText("\u200C"),
            resolve(KeyEvent.KEYCODE_EQUALS, isShiftPressed = true, charactersLayoutId = "nepali_bakaman"),
        )
    }

    @Test
    fun bakamanPreetiMapsAllHalfConsonantsSpecialKeysConjunctsAndCapsLock() {
        // Direct Shift half-consonants
        val shiftHalfConsonants = listOf(
            KeyEvent.KEYCODE_S to "क्",
            KeyEvent.KEYCODE_V to "ख्",
            KeyEvent.KEYCODE_U to "ग्",
            KeyEvent.KEYCODE_R to "च्",
            KeyEvent.KEYCODE_H to "ज्",
            KeyEvent.KEYCODE_GRAVE to "ञ्",
            KeyEvent.KEYCODE_T to "त्",
            KeyEvent.KEYCODE_Y to "थ्",
            KeyEvent.KEYCODE_W to "ध्",
            KeyEvent.KEYCODE_G to "न्",
            KeyEvent.KEYCODE_K to "प्",
            KeyEvent.KEYCODE_A to "ब्",
            KeyEvent.KEYCODE_E to "भ्",
            KeyEvent.KEYCODE_D to "म्",
            KeyEvent.KEYCODE_N to "ल्",
            KeyEvent.KEYCODE_J to "व्",
            KeyEvent.KEYCODE_Z to "श्",
            KeyEvent.KEYCODE_SEMICOLON to "स्",
            KeyEvent.KEYCODE_X to "ह्",
        )
        for ((code, expected) in shiftHalfConsonants) {
            assertEquals(
                HardwareKeyAction.CommitText(expected),
                resolve(code, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"),
                "Preeti Shift half-consonant mismatch for keyCode=$code",
            )
        }

        // Special half-consonants, conjuncts, number row, reph, paden, halant, and hook
        assertEquals(HardwareKeyAction.CommitText("ण्"), resolve(KeyEvent.KEYCODE_0, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("ष्"), resolve(KeyEvent.KEYCODE_I, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("क्ष्"), resolve(KeyEvent.KEYCODE_I, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("त्त"), resolve(KeyEvent.KEYCODE_Q, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("द्य"), resolve(KeyEvent.KEYCODE_B, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("श्र"), resolve(KeyEvent.KEYCODE_PERIOD, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("द्द"), resolve(KeyEvent.KEYCODE_2, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("द्ध"), resolve(KeyEvent.KEYCODE_4, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("१"), resolve(KeyEvent.KEYCODE_1, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("०"), resolve(KeyEvent.KEYCODE_0, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("र्"), resolve(KeyEvent.KEYCODE_LEFT_BRACKET, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("्"), resolve(KeyEvent.KEYCODE_BACKSLASH, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("्र"), resolve(KeyEvent.KEYCODE_BACKSLASH, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))
        assertEquals(HardwareKeyAction.CommitText("इ"), resolve(KeyEvent.KEYCODE_O, isShiftPressed = true, charactersLayoutId = "nepali_bakaman_preeti"))

        // Caps Lock inverts Shift on letter keys A..Z ONLY (never digits or punctuation)
        assertEquals(
            HardwareKeyAction.CommitText("क्"),
            resolve(KeyEvent.KEYCODE_S, isShiftPressed = false, isCapsLockOn = true, charactersLayoutId = "nepali_bakaman_preeti"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("क"),
            resolve(KeyEvent.KEYCODE_S, isShiftPressed = true, isCapsLockOn = true, charactersLayoutId = "nepali_bakaman_preeti"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("ज्ञ"),
            resolve(KeyEvent.KEYCODE_1, isShiftPressed = false, isCapsLockOn = true, charactersLayoutId = "nepali_bakaman_preeti"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("।"),
            resolve(KeyEvent.KEYCODE_PERIOD, isShiftPressed = false, isCapsLockOn = true, charactersLayoutId = "nepali_bakaman_preeti"),
        )
        // Hardware Backspace is routed through Akshar IME deletion engine
        assertEquals(
            HardwareKeyAction.Backspace,
            resolve(KeyEvent.KEYCODE_DEL, charactersLayoutId = "nepali_bakaman_preeti"),
        )
    }

    @Test
    fun unicodePhoneticAndDirectAlphabetMapHardwareKeys() {
        assertEquals(HardwareKeyAction.CommitText("क"), resolve(KeyEvent.KEYCODE_K, charactersLayoutId = "nepali_unicode_phonetic"))
        assertEquals(
            HardwareKeyAction.CommitText("ख"),
            resolve(KeyEvent.KEYCODE_K, isShiftPressed = true, charactersLayoutId = "nepali_unicode_phonetic"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("्"),
            resolve(KeyEvent.KEYCODE_SLASH, charactersLayoutId = "nepali_unicode_phonetic"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("क"),
            resolve(KeyEvent.KEYCODE_1, charactersLayoutId = "nepali_alphabet"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("अ"),
            resolve(KeyEvent.KEYCODE_Q, isShiftPressed = true, charactersLayoutId = "nepali_alphabet"),
        )
    }

    @Test
    fun romanizedNepaliRoutesPrintableKeysAndBackspaceThroughImePipeline() {
        assertEquals(
            HardwareKeyAction.CommitText("n"),
            resolve(KeyEvent.KEYCODE_N, unicodeChar = 'n'.code, charactersLayoutId = "nepali_romanized"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("N"),
            resolve(KeyEvent.KEYCODE_N, unicodeChar = 'N'.code, isShiftPressed = true, charactersLayoutId = "nepali_romanized"),
        )
        assertEquals(
            HardwareKeyAction.CommitText("."),
            resolve(KeyEvent.KEYCODE_PERIOD, unicodeChar = '.'.code, charactersLayoutId = "nepali_romanized"),
        )
        assertEquals(
            HardwareKeyAction.Backspace,
            resolve(KeyEvent.KEYCODE_DEL, charactersLayoutId = "nepali_romanized"),
        )
        // Navigation keys (arrows, escape) must pass through untouched
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(KeyEvent.KEYCODE_DPAD_LEFT, charactersLayoutId = "nepali_romanized"),
        )
    }

    @Test
    fun shortcutModifiersAndSensitiveFieldsAlwaysPassThrough() {
        // Ctrl+C / Alt+S / Meta+A must never be hijacked
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(KeyEvent.KEYCODE_C, hasShortcutModifier = true, charactersLayoutId = "nepali_bakaman"),
        )
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(KeyEvent.KEYCODE_A, hasShortcutModifier = true, charactersLayoutId = "nepali_romanized"),
        )
        // Password fields must never remap physical keys
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(
                KeyEvent.KEYCODE_S,
                charactersLayoutId = "nepali_bakaman",
                keyVariation = KeyVariation.PASSWORD,
            ),
        )
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(
                KeyEvent.KEYCODE_N,
                unicodeChar = 'n'.code,
                charactersLayoutId = "nepali_romanized",
                inputVariation = InputAttributes.Variation.WEB_PASSWORD,
            ),
        )
        // Email fields pass through on all Nepali layouts; URI fields pass through on Romanized
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(
                KeyEvent.KEYCODE_A,
                unicodeChar = 'a'.code,
                charactersLayoutId = "nepali_romanized",
                keyVariation = KeyVariation.EMAIL_ADDRESS,
            ),
        )
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(
                KeyEvent.KEYCODE_H,
                unicodeChar = 'h'.code,
                charactersLayoutId = "nepali_romanized",
                keyVariation = KeyVariation.URI,
            ),
        )
        // Numeric / Phone fields pass through
        assertEquals(
            HardwareKeyAction.Passthrough,
            resolve(
                KeyEvent.KEYCODE_1,
                charactersLayoutId = "nepali_bakaman",
                keyboardMode = KeyboardMode.NUMERIC,
            ),
        )
    }

    @Test
    fun languageSwitchKeyFiresOnceAndSwallowsRepeats() {
        assertEquals(
            HardwareKeyAction.LanguageSwitch,
            resolve(KeyEvent.KEYCODE_LANGUAGE_SWITCH, repeatCount = 0, charactersLayoutId = "qwerty"),
        )
        assertEquals(
            HardwareKeyAction.ConsumeNoOp,
            resolve(KeyEvent.KEYCODE_LANGUAGE_SWITCH, repeatCount = 1, charactersLayoutId = "qwerty"),
        )
    }
}

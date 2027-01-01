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

package dev.patrickgold.florisboard.ime.text.keyboard

import dev.patrickgold.florisboard.ime.editor.ImeOptions
import dev.patrickgold.florisboard.ime.input.InputShiftState
import dev.patrickgold.florisboard.ime.keyboard.SpaceBarMode
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AksharKeyAccessibilityTest {

    private fun resolve(
        keyCode: Int,
        label: String? = null,
        hasIcon: Boolean = true,
        isNepaliJoinerKey: Boolean = false,
        shiftState: InputShiftState = InputShiftState.UNSHIFTED,
        imeAction: ImeOptions.Action = ImeOptions.Action.UNSPECIFIED,
        flagNoEnterAction: Boolean = false,
        isMultiLine: Boolean = false,
        spaceBarMode: SpaceBarMode = SpaceBarMode.BRAND_WATERMARK,
        isIncognitoMode: Boolean = false,
        isKanaKata: Boolean = false,
        isCharHalfWidth: Boolean = false,
    ): KeyA11yTarget? = AksharKeyAccessibility.resolveTarget(
        keyCode = keyCode,
        label = label,
        hasIcon = hasIcon,
        isNepaliJoinerKey = isNepaliJoinerKey,
        shiftState = shiftState,
        imeAction = imeAction,
        flagNoEnterAction = flagNoEnterAction,
        isMultiLine = isMultiLine,
        spaceBarMode = spaceBarMode,
        isIncognitoMode = isIncognitoMode,
        isKanaKata = isKanaKata,
        isCharHalfWidth = isCharHalfWidth,
    )

    @Test
    fun `shift states map to distinct static labels`() {
        assertEquals(KeyA11yTarget.SHIFT, resolve(KeyCode.SHIFT, shiftState = InputShiftState.UNSHIFTED))
        assertEquals(KeyA11yTarget.SHIFT_ACTIVE, resolve(KeyCode.SHIFT, shiftState = InputShiftState.SHIFTED_MANUAL))
        assertEquals(KeyA11yTarget.SHIFT_ACTIVE, resolve(KeyCode.SHIFT, shiftState = InputShiftState.SHIFTED_AUTOMATIC))
        assertEquals(KeyA11yTarget.CAPS_LOCK, resolve(KeyCode.SHIFT, shiftState = InputShiftState.CAPS_LOCK))
    }

    @Test
    fun `enter respects ime actions, multiline, and flagNoEnterAction`() {
        assertEquals(KeyA11yTarget.ENTER_SEARCH, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.SEARCH))
        assertEquals(KeyA11yTarget.ENTER_SEND, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.SEND))
        assertEquals(KeyA11yTarget.ENTER_DONE, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.DONE))
        assertEquals(KeyA11yTarget.ENTER_GO, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.GO))
        assertEquals(KeyA11yTarget.ENTER_NEXT, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.NEXT))
        assertEquals(KeyA11yTarget.ENTER_PREVIOUS, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.PREVIOUS))
        assertEquals(KeyA11yTarget.ENTER, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.SEND, isMultiLine = true))
        assertEquals(KeyA11yTarget.ENTER, resolve(KeyCode.ENTER, imeAction = ImeOptions.Action.SEARCH, flagNoEnterAction = true))
    }

    @Test
    fun `spacebar gets static Space label when blank, icon-only, watermarked, or symbol`() {
        assertEquals(KeyA11yTarget.SPACE, resolve(KeyCode.SPACE, label = null, hasIcon = false, spaceBarMode = SpaceBarMode.NOTHING))
        assertEquals(KeyA11yTarget.SPACE, resolve(KeyCode.SPACE, label = "AKSHAR", hasIcon = false, spaceBarMode = SpaceBarMode.BRAND_WATERMARK))
        assertEquals(KeyA11yTarget.SPACE, resolve(KeyCode.SPACE, label = "␣", hasIcon = false, spaceBarMode = SpaceBarMode.SPACE_BAR_KEY))
        assertEquals(KeyA11yTarget.SPACE, resolve(KeyCode.SPACE, label = null, hasIcon = true, spaceBarMode = SpaceBarMode.CURRENT_LANGUAGE))
        assertEquals(KeyA11yTarget.SPACE, resolve(KeyCode.CJK_SPACE, label = "", hasIcon = false, spaceBarMode = SpaceBarMode.CURRENT_LANGUAGE))
        assertNull(resolve(KeyCode.SPACE, label = "English", hasIcon = false, spaceBarMode = SpaceBarMode.CURRENT_LANGUAGE))
    }

    @Test
    fun `joiner, language switch, and stateful toggles resolve accurately`() {
        assertEquals(KeyA11yTarget.LANGUAGE_SWITCH, resolve(KeyCode.LANGUAGE_SWITCH, hasIcon = false))
        assertEquals(KeyA11yTarget.ZWJ, resolve(KeyCode.ZERO_WIDTH_JOINER, isNepaliJoinerKey = true, hasIcon = false))
        assertEquals(KeyA11yTarget.ZWNJ, resolve(KeyCode.HALF_SPACE, isNepaliJoinerKey = true, hasIcon = false))
        assertNull(resolve(KeyCode.HALF_SPACE, isNepaliJoinerKey = false, hasIcon = false))
        assertEquals(KeyA11yTarget.INCOGNITO_ON, resolve(KeyCode.TOGGLE_INCOGNITO_MODE, isIncognitoMode = true))
        assertEquals(KeyA11yTarget.INCOGNITO_OFF, resolve(KeyCode.TOGGLE_INCOGNITO_MODE, isIncognitoMode = false))
        assertEquals(KeyA11yTarget.KANA_SWITCH_TO_HIRA, resolve(KeyCode.KANA_SWITCHER, isKanaKata = true))
        assertEquals(KeyA11yTarget.KANA_SWITCH_TO_KATA, resolve(KeyCode.KANA_SWITCHER, isKanaKata = false))
        assertEquals(KeyA11yTarget.CHAR_WIDTH_TO_FULL, resolve(KeyCode.CHAR_WIDTH_SWITCHER, isCharHalfWidth = true))
        assertEquals(KeyA11yTarget.CHAR_WIDTH_TO_HALF, resolve(KeyCode.CHAR_WIDTH_SWITCHER, isCharHalfWidth = false))
    }

    @Test
    fun `character keys return null so they defer to visible keycap or Preeti mapper`() {
        assertNull(resolve('a'.code, label = "a", hasIcon = false))
        assertNull(resolve('क'.code, label = "क", hasIcon = false))
        assertNull(resolve(KeyCode.VIEW_SYMBOLS, label = "?123", hasIcon = false))
        assertEquals(KeyA11yTarget.BACKSPACE, resolve(KeyCode.DELETE))
        assertEquals(KeyA11yTarget.FORWARD_DELETE, resolve(KeyCode.FORWARD_DELETE))
        assertEquals(KeyA11yTarget.HIDE_KEYBOARD, resolve(KeyCode.IME_HIDE_UI))
        assertEquals(KeyA11yTarget.VOICE_INPUT, resolve(KeyCode.VOICE_INPUT))
        assertEquals(KeyA11yTarget.SETTINGS, resolve(KeyCode.SETTINGS))
    }
}

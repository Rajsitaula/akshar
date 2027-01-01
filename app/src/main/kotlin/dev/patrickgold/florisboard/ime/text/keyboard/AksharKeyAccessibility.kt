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

/**
 * Pure-Kotlin accessibility label resolver for non-character and icon-only keyboard keys.
 *
 * Returned targets map strictly to static localized descriptions so TalkBack never reads
 * typed input, clipboard previews, or sensitive field contents.
 */
enum class KeyA11yTarget {
    LANGUAGE_SWITCH,
    ZWJ,
    ZWNJ,
    SPACE,
    ENTER,
    ENTER_DONE,
    ENTER_GO,
    ENTER_NEXT,
    ENTER_PREVIOUS,
    ENTER_SEARCH,
    ENTER_SEND,
    SHIFT,
    SHIFT_ACTIVE,
    CAPS_LOCK,
    BACKSPACE,
    FORWARD_DELETE,
    ARROW_LEFT,
    ARROW_RIGHT,
    ARROW_UP,
    ARROW_DOWN,
    CLIPBOARD_COPY,
    CLIPBOARD_CUT,
    CLIPBOARD_PASTE,
    CLIPBOARD_SELECT_ALL,
    CLIPBOARD_CLEAR_PRIMARY_CLIP,
    ONE_HANDED_MODE,
    FLOATING_WINDOW_MODE,
    RESIZE_MODE,
    VOICE_INPUT,
    HIDE_KEYBOARD,
    EMOJI_PANEL,
    STICKERS_PANEL,
    CLIPBOARD_PANEL,
    HANDWRITING_PANEL,
    TEXT_EDITING_PANEL,
    NEPALI_UTILITIES_PANEL,
    SETTINGS,
    UNDO,
    REDO,
    MORE_ACTIONS,
    INCOGNITO_ON,
    INCOGNITO_OFF,
    TOGGLE_AUTOCORRECT,
    KANA_SWITCH_TO_HIRA,
    KANA_SWITCH_TO_KATA,
    CHAR_WIDTH_TO_HALF,
    CHAR_WIDTH_TO_FULL,
}

object AksharKeyAccessibility {
    /**
     * Resolves a static accessibility target for special or icon-only keyboard keys, or `null`
     * when the key should rely on its visible label or a specialized mapper (such as Preeti
     * half-shift descriptions).
     */
    fun resolveTarget(
        keyCode: Int,
        label: String?,
        hasIcon: Boolean,
        isNepaliJoinerKey: Boolean,
        shiftState: InputShiftState,
        imeAction: ImeOptions.Action,
        flagNoEnterAction: Boolean,
        isMultiLine: Boolean,
        spaceBarMode: SpaceBarMode,
        isIncognitoMode: Boolean,
        isKanaKata: Boolean,
        isCharHalfWidth: Boolean,
    ): KeyA11yTarget? = when (keyCode) {
        KeyCode.LANGUAGE_SWITCH -> KeyA11yTarget.LANGUAGE_SWITCH
        KeyCode.ZERO_WIDTH_JOINER -> KeyA11yTarget.ZWJ
        KeyCode.HALF_SPACE -> if (isNepaliJoinerKey) KeyA11yTarget.ZWNJ else null
        KeyCode.SPACE, KeyCode.CJK_SPACE -> {
            if (hasIcon || label.isNullOrBlank() || spaceBarMode != SpaceBarMode.CURRENT_LANGUAGE) {
                KeyA11yTarget.SPACE
            } else {
                null
            }
        }
        KeyCode.SHIFT -> when (shiftState) {
            InputShiftState.CAPS_LOCK -> KeyA11yTarget.CAPS_LOCK
            InputShiftState.SHIFTED_MANUAL, InputShiftState.SHIFTED_AUTOMATIC -> KeyA11yTarget.SHIFT_ACTIVE
            InputShiftState.UNSHIFTED -> KeyA11yTarget.SHIFT
        }
        KeyCode.DELETE -> KeyA11yTarget.BACKSPACE
        KeyCode.FORWARD_DELETE -> KeyA11yTarget.FORWARD_DELETE
        KeyCode.ENTER -> if (flagNoEnterAction || isMultiLine) {
            KeyA11yTarget.ENTER
        } else {
            when (imeAction) {
                ImeOptions.Action.DONE -> KeyA11yTarget.ENTER_DONE
                ImeOptions.Action.GO -> KeyA11yTarget.ENTER_GO
                ImeOptions.Action.NEXT -> KeyA11yTarget.ENTER_NEXT
                ImeOptions.Action.PREVIOUS -> KeyA11yTarget.ENTER_PREVIOUS
                ImeOptions.Action.SEARCH -> KeyA11yTarget.ENTER_SEARCH
                ImeOptions.Action.SEND -> KeyA11yTarget.ENTER_SEND
                ImeOptions.Action.NONE, ImeOptions.Action.UNSPECIFIED -> KeyA11yTarget.ENTER
            }
        }
        KeyCode.ARROW_LEFT -> KeyA11yTarget.ARROW_LEFT
        KeyCode.ARROW_RIGHT -> KeyA11yTarget.ARROW_RIGHT
        KeyCode.ARROW_UP -> KeyA11yTarget.ARROW_UP
        KeyCode.ARROW_DOWN -> KeyA11yTarget.ARROW_DOWN
        KeyCode.CLIPBOARD_COPY -> KeyA11yTarget.CLIPBOARD_COPY
        KeyCode.CLIPBOARD_CUT -> KeyA11yTarget.CLIPBOARD_CUT
        KeyCode.CLIPBOARD_PASTE -> KeyA11yTarget.CLIPBOARD_PASTE
        KeyCode.CLIPBOARD_SELECT_ALL -> KeyA11yTarget.CLIPBOARD_SELECT_ALL
        KeyCode.CLIPBOARD_CLEAR_PRIMARY_CLIP -> KeyA11yTarget.CLIPBOARD_CLEAR_PRIMARY_CLIP
        KeyCode.COMPACT_LAYOUT_TO_LEFT,
        KeyCode.COMPACT_LAYOUT_TO_RIGHT,
        KeyCode.TOGGLE_COMPACT_LAYOUT -> KeyA11yTarget.ONE_HANDED_MODE
        KeyCode.TOGGLE_FLOATING_WINDOW -> KeyA11yTarget.FLOATING_WINDOW_MODE
        KeyCode.TOGGLE_RESIZE_MODE -> KeyA11yTarget.RESIZE_MODE
        KeyCode.VOICE_INPUT -> KeyA11yTarget.VOICE_INPUT
        KeyCode.IME_HIDE_UI -> KeyA11yTarget.HIDE_KEYBOARD
        KeyCode.IME_UI_MODE_MEDIA -> KeyA11yTarget.EMOJI_PANEL
        KeyCode.IME_UI_MODE_STICKERS -> KeyA11yTarget.STICKERS_PANEL
        KeyCode.IME_UI_MODE_CLIPBOARD -> KeyA11yTarget.CLIPBOARD_PANEL
        KeyCode.IME_UI_MODE_HANDWRITING -> KeyA11yTarget.HANDWRITING_PANEL
        KeyCode.IME_UI_MODE_TEXT_EDITING -> KeyA11yTarget.TEXT_EDITING_PANEL
        KeyCode.IME_UI_MODE_NEPALI_UTILITIES -> KeyA11yTarget.NEPALI_UTILITIES_PANEL
        KeyCode.SETTINGS -> KeyA11yTarget.SETTINGS
        KeyCode.UNDO -> KeyA11yTarget.UNDO
        KeyCode.REDO -> KeyA11yTarget.REDO
        KeyCode.TOGGLE_ACTIONS_OVERFLOW -> KeyA11yTarget.MORE_ACTIONS
        KeyCode.TOGGLE_INCOGNITO_MODE -> if (isIncognitoMode) KeyA11yTarget.INCOGNITO_ON else KeyA11yTarget.INCOGNITO_OFF
        KeyCode.TOGGLE_AUTOCORRECT -> KeyA11yTarget.TOGGLE_AUTOCORRECT
        KeyCode.KANA_SWITCHER -> if (isKanaKata) KeyA11yTarget.KANA_SWITCH_TO_HIRA else KeyA11yTarget.KANA_SWITCH_TO_KATA
        KeyCode.CHAR_WIDTH_SWITCHER -> if (isCharHalfWidth) KeyA11yTarget.CHAR_WIDTH_TO_FULL else KeyA11yTarget.CHAR_WIDTH_TO_HALF
        else -> null
    }
}

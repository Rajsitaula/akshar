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

package dev.patrickgold.florisboard.ime.smartbar

import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.utilities.NepaliStickerPacks
import dev.patrickgold.florisboard.ime.utilities.StylishTextConverter
import dev.patrickgold.florisboard.ime.utilities.StylishTextStyle
import org.akshar.linguistics.PreetiUnicodeConverter

/**
 * One-tap contextual actions offered in the Smartbar while the user has text selected.
 */
enum class SelectionAction {
    STICKER,
    STYLE,
    SMART_PHRASE,
    CONVERT;

    companion object {
        /** Order in which the action chips appear in the Selection Actions bar. */
        val ordered: List<SelectionAction> = listOf(STICKER, STYLE, SMART_PHRASE, CONVERT)
    }
}

/**
 * Result of [SelectionActionsPolicy.evaluate]. Anything other than [ALLOWED] keeps the
 * Selection Actions bar hidden so the normal Smartbar is shown.
 */
enum class SelectionActionsGate {
    ALLOWED,
    NO_SELECTION,
    SELECTION_TOO_LONG,
    RAW_INPUT_EDITOR,
    SENSITIVE_FIELD,
    NON_TEXT_FIELD,
    INCOGNITO,
}

/**
 * Android-free snapshot of everything [SelectionActionsPolicy] needs to decide whether the
 * Selection Actions bar may be shown for the current editor.
 *
 * @property selectedText The currently selected text (empty when the cursor is collapsed).
 * @property isRawInputEditor `true` for `TYPE_NULL` raw editors (terminals, games).
 * @property isPasswordField `true` for any password / PIN variation or a password key variation.
 * @property isNonTextField `true` for number, phone and date/time editors (PINs, OTPs, amounts).
 * @property isIncognito `true` when the keyboard is in Incognito mode.
 * @property noPersonalizedLearning `true` when the app set `IME_FLAG_NO_PERSONALIZED_LEARNING`
 *   (for example private browser tabs), regardless of the user's Incognito preference.
 */
data class SelectionActionsContext(
    val selectedText: String,
    val isRawInputEditor: Boolean = false,
    val isPasswordField: Boolean = false,
    val isNonTextField: Boolean = false,
    val isIncognito: Boolean = false,
    val noPersonalizedLearning: Boolean = false,
)

/**
 * Privacy-first eligibility policy for the Smartbar Selection Actions bar.
 *
 * Privacy gates are evaluated **before** looking at the selection so that sensitive editors never
 * have their content inspected. The bar only offers previews: text in the editor is rewritten
 * only after an explicit user tap, and every transformation runs 100% offline.
 */
object SelectionActionsPolicy {
    /** Larger selections are ignored to keep previews instant and avoid jank on the UI thread. */
    const val MAX_SELECTION_CHARS = 2000

    fun evaluate(context: SelectionActionsContext): SelectionActionsGate {
        return when {
            context.isRawInputEditor -> SelectionActionsGate.RAW_INPUT_EDITOR
            context.isPasswordField -> SelectionActionsGate.SENSITIVE_FIELD
            context.isNonTextField -> SelectionActionsGate.NON_TEXT_FIELD
            context.isIncognito || context.noPersonalizedLearning -> SelectionActionsGate.INCOGNITO
            context.selectedText.isBlank() -> SelectionActionsGate.NO_SELECTION
            context.selectedText.length > MAX_SELECTION_CHARS -> SelectionActionsGate.SELECTION_TOO_LONG
            else -> SelectionActionsGate.ALLOWED
        }
    }

    fun isAllowed(context: SelectionActionsContext): Boolean {
        return evaluate(context) == SelectionActionsGate.ALLOWED
    }

    /** `true` for every password / PIN input variation (text, number, web and visible passwords). */
    fun isPasswordVariation(variation: InputAttributes.Variation): Boolean {
        return when (variation) {
            InputAttributes.Variation.PASSWORD,
            InputAttributes.Variation.VISIBLE_PASSWORD,
            InputAttributes.Variation.WEB_PASSWORD,
            -> true
            else -> false
        }
    }

    /** `true` for number, phone and date/time editors (PINs, OTPs, amounts, dates). */
    fun isNonTextType(type: InputAttributes.Type): Boolean {
        return when (type) {
            InputAttributes.Type.NUMBER,
            InputAttributes.Type.PHONE,
            InputAttributes.Type.DATETIME,
            -> true
            else -> false
        }
    }
}

/**
 * Direction of an offline Preeti <-> Unicode conversion of the selected text.
 */
enum class PreetiConvertDirection {
    PREETI_TO_UNICODE,
    UNICODE_TO_PREETI;

    fun toggled(): PreetiConvertDirection = when (this) {
        PREETI_TO_UNICODE -> UNICODE_TO_PREETI
        UNICODE_TO_PREETI -> PREETI_TO_UNICODE
    }
}

/**
 * Pure offline transformation helpers used by the Selection Actions bar.
 */
object SelectionTransforms {
    /** Maximum characters shown inside a single preview chip before truncating with an ellipsis. */
    const val DEFAULT_PREVIEW_CHARS = 28

    private const val ELLIPSIS = "\u2026"

    fun isDevanagari(ch: Char): Boolean = ch in '\u0900'..'\u097F'

    /**
     * Auto-detects the conversion direction: text that is mostly Devanagari is converted to
     * Preeti, anything else (legacy Preeti glyph text typed with Latin keys) to Unicode.
     */
    fun detectConvertDirection(text: String): PreetiConvertDirection {
        var devanagari = 0
        var latinOrSymbol = 0
        for (ch in text) {
            when {
                isDevanagari(ch) -> devanagari++
                ch.isWhitespace() -> Unit
                ch.code in 0x21..0x7E -> latinOrSymbol++
            }
        }
        return if (devanagari > 0 && devanagari >= latinOrSymbol) {
            PreetiConvertDirection.UNICODE_TO_PREETI
        } else {
            PreetiConvertDirection.PREETI_TO_UNICODE
        }
    }

    fun convert(text: String, direction: PreetiConvertDirection): String {
        if (text.isEmpty()) return text
        return when (direction) {
            PreetiConvertDirection.PREETI_TO_UNICODE -> PreetiUnicodeConverter.preetiToUnicode(text)
            PreetiConvertDirection.UNICODE_TO_PREETI -> PreetiUnicodeConverter.unicodeToPreeti(text)
        }
    }

    /**
     * Stylish previews for [text]. Only styles that actually change the text are returned, so a
     * pure Devanagari selection (which [StylishTextConverter] never touches) yields an empty list.
     */
    fun styleOptions(text: String): List<Pair<StylishTextStyle, String>> {
        if (text.isEmpty() || !StylishTextConverter.hasTransformableAscii(text)) return emptyList()
        return StylishTextConverter.convertAll(text).filter { (_, converted) -> converted != text }
    }

    /** `true` when [replacement] is non-blank and actually differs from [original]. */
    fun isMeaningfulReplacement(original: String, replacement: String): Boolean {
        return replacement.isNotBlank() && replacement != original
    }

    /** Normalized sticker text for the selection (whitespace collapsed, safely length-clamped). */
    fun stickerText(text: String): String = NepaliStickerPacks.normalizeStickerText(text)

    /**
     * Single-line preview label: whitespace collapsed and truncated with an ellipsis without
     * splitting a UTF-16 surrogate pair.
     */
    fun previewLabel(text: String, maxChars: Int = DEFAULT_PREVIEW_CHARS): String {
        val collapsed = text.trim().replace(Regex("\\s+"), " ")
        if (maxChars <= 0) return ""
        if (collapsed.length <= maxChars) return collapsed
        var end = maxChars
        if (collapsed[end - 1].isHighSurrogate()) end -= 1
        return collapsed.substring(0, end).trimEnd() + ELLIPSIS
    }
}

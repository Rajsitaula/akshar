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

@file:OptIn(ExperimentalJsExport::class)

package org.akshar.linguistics.web

import org.akshar.linguistics.ComposeAction
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.NepaliFullStopRules
import org.akshar.linguistics.NepaliHardwareKeyMapper
import org.akshar.linguistics.PreetiHalfShiftKeyMapper

// The part of the facade a key press needs at once. It keeps no state and reads no dictionary, so
// the page can call it on its main thread. Everything crossing to JavaScript is a plain object.

/** Delete [deleteBefore] UTF-16 units before the cursor, then insert [insert]. */
@JsExport
external interface TextEdit {
    var deleteBefore: Int
    var insert: String
}

/** A [TextEdit] of the full stop key. [isSwap]: it replaced the mark of the tap before. */
@JsExport
external interface FullStopEdit : TextEdit {
    var isSwap: Boolean
}

internal fun <T : Any> plain(init: T.() -> Unit): T = js("{}").unsafeCast<T>().apply(init)

private fun edit(deleteBefore: Int, insert: String): TextEdit = plain {
    this.deleteBefore = deleteBefore
    this.insert = insert
}

/** Composes [insert] with the Devanagari text before the cursor. */
@JsExport
fun composeDevanagari(
    textBefore: String,
    insert: String,
    preetiReorder: Boolean = false,
    preetiFullMode: Boolean = false,
): TextEdit {
    val action: ComposeAction = DevanagariUnicodeComposer.compose(
        precedingText = textBefore,
        toInsert = insert,
        preetiIkarReorder = preetiReorder,
        preetiFullMode = preetiFullMode,
    )
    return edit(action.deleteCharsBeforeCursor, action.insertText)
}

/** Accessible spoken Nepali description for half-consonants, reph, paden, halant, and matras. */
@JsExport
fun accessibleKeyDescription(label: String): String? =
    PreetiHalfShiftKeyMapper.accessibleKeyDescription(label)

/**
 * How many UTF-16 units one backspace deletes, or `null` when the last grapheme cluster goes.
 *
 * [preetiReorder] is accepted for symmetry with [composeDevanagari] and changes nothing: a waiting
 * Preeti ikar is recognised by its own marker, in the app as here.
 */
@JsExport
@Suppress("UNUSED_PARAMETER")
fun deleteDevanagari(textBefore: String, preetiReorder: Boolean = false): Int? =
    DevanagariDeletionEngine.charsToDeleteBeforeCursor(textBefore)

/**
 * One tap of the full stop key.
 *
 * @param fieldType an HTML input type or the keyboard's own name; `email`, `url`, `password`,
 *   `number`, `tel` and the date types take a literal period, everything else is prose.
 * @param prevWasAutoFullStop `true` when the previous key was this same key within the double tap
 *   time, its edit was not itself a swap, and the cursor has not moved since.
 */
@JsExport
fun applyFullStop(textBefore: String, fieldType: String, prevWasAutoFullStop: Boolean): FullStopEdit {
    val mark = textBefore.removeSuffix(" ").takeLast(1)
        .takeIf { prevWasAutoFullStop && (it == NepaliFullStopRules.DANDA || it == NepaliFullStopRules.PERIOD) }
    val step = NepaliFullStopRules.tap(textBefore, NepaliFullStopRules.isProseFieldType(fieldType), swappable = mark)
    return plain {
        deleteBefore = step.deleteBefore
        insert = step.insert
        isSwap = step.isSwap
    }
}

/**
 * The edit to make before [typed] is inserted when it shows that the `।` just typed was a decimal
 * point or part of a host name (`३।` + `५`, `example।` + `com`), else `null`.
 *
 * @param prevWasAutoFullStop `true` when the previous key was the full stop key, its edit was not a
 *   swap, and the cursor has not moved since. However long ago that was does not matter.
 */
@JsExport
fun repairFullStop(textBefore: String, typed: String, prevWasAutoFullStop: Boolean): TextEdit? =
    if (prevWasAutoFullStop && NepaliFullStopRules.shouldRestorePeriod(textBefore, typed)) {
        edit(1, NepaliFullStopRules.PERIOD)
    } else {
        null
    }

/**
 * The edit for a quick second space, or `null` when it is an ordinary space.
 *
 * @param language `ne` for the Nepali layouts, `en` for the others.
 */
@JsExport
fun applyDoubleSpace(textBefore: String, language: String, fieldType: String): TextEdit? =
    NepaliFullStopRules
        .doubleSpaceReplacement(textBefore, language, NepaliFullStopRules.isProseFieldType(fieldType))
        ?.let { edit(1, it) }

/**
 * What a physical key types on a Devanagari layout, or `null` when the layout leaves the key alone
 * (and always for `nepali_romanized` and English, whose letters go through [transliterateWord]).
 *
 * @param layoutId the app's layout id, for example `nepali_bakaman`.
 * @param keyCode `KeyboardEvent.code`, the position of the key on a US keyboard.
 */
@JsExport
fun mapHardwareKey(layoutId: String, keyCode: String, shift: Boolean): String? {
    val ascii = usAsciiOf(keyCode, shift) ?: return null
    return NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.layoutForCharactersId(layoutId), ascii)
}

private fun usAsciiOf(code: String, shift: Boolean): Char? {
    if (code.length == 4 && code.startsWith("Key") && code[3] in 'A'..'Z') {
        return if (shift) code[3] else code[3].lowercaseChar()
    }
    if (code.length == 6 && code.startsWith("Digit") && code[5] in '0'..'9') {
        return if (shift) SHIFTED_DIGITS[code[5] - '0'] else code[5]
    }
    return PUNCTUATION_KEYS[code]?.get(if (shift) 1 else 0)
}

private const val SHIFTED_DIGITS = ")!@#$%^&*("

/** The other character keys of a US keyboard: plain and shifted. */
private val PUNCTUATION_KEYS: Map<String, String> = mapOf(
    "Backquote" to "`~",
    "Minus" to "-_",
    "Equal" to "=+",
    "BracketLeft" to "[{",
    "BracketRight" to "]}",
    "Backslash" to "\\|",
    "Semicolon" to ";:",
    "Quote" to "'\"",
    "Comma" to ",<",
    "Period" to ".>",
    "Slash" to "/?",
)

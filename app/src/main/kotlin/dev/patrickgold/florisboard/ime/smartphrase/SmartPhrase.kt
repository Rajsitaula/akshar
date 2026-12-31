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
package dev.patrickgold.florisboard.ime.smartphrase

import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

/** A text the user saved, with the shortcuts that offer it. At least one shortcut is set. */
@Serializable
data class SmartPhrase(
    val id: Long,
    /** Inserted exactly as saved: never corrected, transliterated or trimmed. */
    val text: String,
    val nepaliShortcut: String? = null,
    val romanShortcut: String? = null,
) {
    val shortcuts: List<String> get() = listOfNotNull(nepaliShortcut, romanShortcut)
}

/** What the user entered in the form. */
data class SmartPhraseDraft(
    val text: String,
    val nepaliShortcut: String = "",
    val romanShortcut: String = "",
)

enum class SmartPhraseField { TEXT, NEPALI_SHORTCUT, ROMAN_SHORTCUT }

sealed interface SmartPhraseError {
    data object EmptyText : SmartPhraseError
    data object TextTooLong : SmartPhraseError
    data object NoShortcut : SmartPhraseError
    data object TooManyPhrases : SmartPhraseError
    data object NotSaved : SmartPhraseError

    /** The phrase to edit was deleted in the meantime. */
    data object NotFound : SmartPhraseError
    data class ShortcutHasSpace(val field: SmartPhraseField) : SmartPhraseError
    data class ShortcutTooLong(val field: SmartPhraseField) : SmartPhraseError

    /** Another phrase already has this shortcut. Nothing was changed. */
    data class ShortcutTaken(val field: SmartPhraseField, val owner: SmartPhrase) : SmartPhraseError
}

object SmartPhraseRules {
    const val MAX_TEXT_CHARS = 10_000
    const val MAX_SHORTCUT_CHARS = 32
    const val MAX_PHRASES = 2_000

    /** The form under which a shortcut is looked up: NFC, no joiners, no difference in case. */
    fun shortcutKey(shortcut: String): String {
        val visible = if (shortcut.any(::isJoiner)) shortcut.filterNot(::isJoiner) else shortcut
        return Normalizer.normalize(visible, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }

    /** The shortcut as it is shown: NFC without outer white space, or null when nothing is left. */
    fun cleanShortcut(shortcut: String): String? =
        Normalizer.normalize(shortcut.trim(), Normalizer.Form.NFC).takeIf { shortcutKey(it).isNotEmpty() }

    /** The first problem of [draft] on its own, without looking at other phrases. */
    fun check(draft: SmartPhraseDraft): SmartPhraseError? {
        if (draft.text.isBlank()) return SmartPhraseError.EmptyText
        if (draft.text.length > MAX_TEXT_CHARS) return SmartPhraseError.TextTooLong
        val fields = listOf(
            SmartPhraseField.NEPALI_SHORTCUT to cleanShortcut(draft.nepaliShortcut),
            SmartPhraseField.ROMAN_SHORTCUT to cleanShortcut(draft.romanShortcut),
        )
        for ((field, shortcut) in fields) {
            if (shortcut == null) continue
            if (shortcut.any { it.isWhitespace() }) return SmartPhraseError.ShortcutHasSpace(field)
            if (shortcut.length > MAX_SHORTCUT_CHARS) return SmartPhraseError.ShortcutTooLong(field)
        }
        return if (fields.all { it.second == null }) SmartPhraseError.NoShortcut else null
    }

    private fun isJoiner(ch: Char): Boolean = ch == '\u200C' || ch == '\u200D'
}

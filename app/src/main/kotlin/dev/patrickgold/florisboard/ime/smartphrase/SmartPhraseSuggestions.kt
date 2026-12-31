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

import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyDecision
import org.akshar.linguistics.DevanagariScript

/** Decision for how a tapped Smart Phrase should replace text in the active editor. */
sealed interface SmartPhraseCommitTarget {
    /** Replace [deleteLength] UTF-16 code units before the cursor in a rich editor. */
    data class RichEditor(val deleteLength: Int) : SmartPhraseCommitTarget

    /** Replace [deleteLength] UTF-16 code units via the shadow buffer on a raw/selection-less editor. */
    data class ShadowBuffer(val deleteLength: Int) : SmartPhraseCommitTarget

    /** Current editor text does not match the tapped shortcut; insert nothing. */
    data object Rejected : SmartPhraseCommitTarget
}

/**
 * Pure-Kotlin rules for Smart Phrase suggestion matching, preview formatting, tap validation,
 * and inline menu layout. Kept free of Android and Compose types for fast JVM unit tests.
 */
object SmartPhraseSuggestions {
    const val DEFAULT_PREVIEW_MAX_CHARS: Int = 32
    const val UNDO_TIMEOUT_MS: Long = 6_000L
    const val FULL_MENU_MIN_WIDTH_DP: Int = 340

    private const val ELLIPSIS = "\u2026"
    private val WHITESPACE_RUN = Regex("\\s+")

    /**
     * Returns `true` when Smart Phrase suggestions may be offered in the current input field.
     *
     * Suppressed in incognito, when personal data is forbidden (sensitive hints), where the app asks
     * keyboards not to learn, and in password or non-text (number, phone, date/time) fields. Email
     * and web address fields teach the keyboard nothing, but a phrase the user saved may be typed
     * there, so [PersonalizationPrivacyDecision.canLearn] does not count.
     */
    fun canSuggest(
        decision: PersonalizationPrivacyDecision,
        isPasswordField: Boolean,
        isNonTextField: Boolean,
        isNoLearningField: Boolean,
    ): Boolean = decision.canUsePersonalData &&
        !isNoLearningField &&
        !isPasswordField &&
        !isNonTextField

    /**
     * Looks up a matching phrase for [content] when privacy rules allow and the editor is in cursor
     * mode. Uses `currentWordText` only as a fallback when `composingText` is empty (for example
     * when composing spans are disabled), so bracketed shortcuts such as `(ias` still match.
     */
    fun match(
        index: SmartPhraseIndex,
        content: EditorContent,
        decision: PersonalizationPrivacyDecision,
        isPasswordField: Boolean,
        isNonTextField: Boolean,
        isNoLearningField: Boolean,
    ): SmartPhraseMatch? {
        if (!canSuggest(decision, isPasswordField, isNonTextField, isNoLearningField)) return null
        if (!content.selection.isCursorMode) return null
        val composing = content.composingText.ifEmpty { content.currentWordText }
        return index.match(content.textBeforeSelection, content.textAfterSelection, composing)
    }

    /**
     * Validates a tapped Smart Phrase against the CURRENT editor state so a stale suggestion row
     * can never delete unrelated text or corrupt a selection.
     */
    fun resolveCommitTarget(
        content: EditorContent,
        isRawInputEditor: Boolean,
        isShadowFallbackActive: Boolean,
        shadowToken: String,
        typed: String,
        text: String,
    ): SmartPhraseCommitTarget {
        if (typed.isEmpty() || text.isEmpty()) return SmartPhraseCommitTarget.Rejected
        if (isRawInputEditor || !content.selection.isValid) {
            if (!isShadowFallbackActive) return SmartPhraseCommitTarget.Rejected
            return if (shadowToken.endsWith(typed)) {
                SmartPhraseCommitTarget.ShadowBuffer(typed.length)
            } else {
                SmartPhraseCommitTarget.Rejected
            }
        }
        if (!content.selection.isCursorMode) return SmartPhraseCommitTarget.Rejected
        // Match SmartPhraseIndex: never replace while the cursor has moved into the middle of a word.
        if (content.textAfterSelection.isNotEmpty() && isWordChar(content.textAfterSelection[0])) {
            return SmartPhraseCommitTarget.Rejected
        }
        return if (content.textBeforeSelection.endsWith(typed)) {
            SmartPhraseCommitTarget.RichEditor(typed.length)
        } else {
            SmartPhraseCommitTarget.Rejected
        }
    }

    /** Single-line form with every run of white space collapsed to one space and trimmed. */
    fun collapseWhitespace(text: String): String = text.trim().replace(WHITESPACE_RUN, " ")

    /**
     * Single-line preview for a Smart Phrase chip: collapses white space and cuts at most
     * [maxChars] UTF-16 code units (including the trailing ellipsis) without ever splitting a
     * UTF-16 surrogate pair, flag/emoji ZWJ cluster, or Devanagari akshara cluster.
     */
    fun previewLabel(text: String, maxChars: Int = DEFAULT_PREVIEW_MAX_CHARS): String {
        val collapsed = collapseWhitespace(text)
        if (maxChars <= 0 || collapsed.isEmpty()) return ""
        if (collapsed.length <= maxChars) return collapsed
        val budget = (maxChars - 1).coerceAtLeast(1)
        var pos = 0
        var lastFit = 0
        while (pos < collapsed.length) {
            val next = nextClusterEnd(collapsed, pos)
            if (next > budget) {
                // Keep the first cluster whole rather than splitting it or returning an empty label.
                if (lastFit == 0) lastFit = next
                break
            }
            lastFit = next
            pos = next
        }
        if (lastFit >= collapsed.length) return collapsed
        val prefix = collapsed.substring(0, lastFit).trimEnd()
        val cut = prefix.ifEmpty { collapsed.substring(0, lastFit) }
        return cut + ELLIPSIS
    }

    /** Whether the inline long-press menu has room for full Edit/Delete Smart Phrase labels. */
    fun shouldUseFullMenuLabels(availableWidthDp: Int): Boolean = availableWidthDp >= FULL_MENU_MIN_WIDTH_DP

    private fun nextClusterEnd(text: String, start: Int): Int {
        val len = text.length
        if (start >= len) return len
        val firstCp = Character.codePointAt(text, start)
        var i = start + Character.charCount(firstCp)
        // Regional indicator pairs (country flags such as Nepal's flag).
        if (firstCp in 0x1F1E6..0x1F1FF && i < len) {
            val secondCp = Character.codePointAt(text, i)
            if (secondCp in 0x1F1E6..0x1F1FF) {
                i += Character.charCount(secondCp)
            }
        }
        while (i < len) {
            val cp = Character.codePointAt(text, i)
            val charLen = Character.charCount(cp)
            val ch = text[i]
            when {
                // Devanagari virama binds the following consonant (with optional joiner) into one akshara.
                ch == DevanagariScript.VIRAMA -> {
                    i += charLen
                    if (i < len && DevanagariScript.isJoiner(text[i])) i++
                    if (i < len && DevanagariScript.isConsonant(text[i])) {
                        i++
                        if (i < len && text[i] == DevanagariScript.NUKTA) i++
                    }
                }
                DevanagariScript.isCombiningMark(ch) || isCombiningCodePoint(cp) -> {
                    i += charLen
                }
                // Emoji skin-tone modifiers stay attached to their base emoji.
                cp in 0x1F3FB..0x1F3FF -> {
                    i += charLen
                }
                // ZWJ binds the next code point (emoji ZWJ sequences, eyelash-ra, half-forms).
                ch == DevanagariScript.ZWJ -> {
                    i += charLen
                    if (i < len) {
                        val nextCp = Character.codePointAt(text, i)
                        i += Character.charCount(nextCp)
                    }
                }
                ch == DevanagariScript.ZWNJ -> {
                    i += charLen
                }
                else -> break
            }
        }
        return i
    }

    private fun isCombiningCodePoint(cp: Int): Boolean {
        if (cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3) return true
        return when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> false
        }
    }

    private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || when (ch.category) {
        CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK -> true
        else -> ch == '\u200C' || ch == '\u200D'
    }
}

/**
 * Thread-safe state tracker for the post-delete Undo window in the Smartbar row.
 *
 * Monotonic generation tokens prevent a slow delete coroutine or an older 6-second timer from
 * re-showing or clearing Undo after the user has already typed a key or triggered another action.
 */
class SmartPhraseUndoTracker {
    private data class Pending(val token: Long, val phrase: SmartPhrase)

    private val lock = Any()
    private var nextToken: Long = 0L
    private var current: Pending? = null

    val pendingPhrase: SmartPhrase?
        get() = synchronized(lock) { current?.phrase }

    /** Stages [phrase] before deletion writes to disk so the Smartbar keeps the row open. */
    fun stage(phrase: SmartPhrase): Long = synchronized(lock) {
        val token = ++nextToken
        current = Pending(token, phrase)
        token
    }

    /** Confirms the deleted [phrase] for [token]; returns `false` if already superseded/dismissed. */
    fun confirm(token: Long, phrase: SmartPhrase): Boolean = synchronized(lock) {
        if (current?.token != token) return@synchronized false
        current = Pending(token, phrase)
        true
    }

    /** Clears pending Undo only if [token] is still the active one (timeout or failed delete). */
    fun expire(token: Long): Boolean = synchronized(lock) {
        if (current?.token != token) return@synchronized false
        current = null
        true
    }

    /** Consumes the pending phrase for Undo and invalidates its timeout token. */
    fun takeForUndo(): SmartPhrase? = synchronized(lock) {
        val phrase = current?.phrase ?: return@synchronized null
        nextToken++
        current = null
        phrase
    }

    /** Dismisses any pending Undo (next key press, explicit close, subtype switch, session end). */
    fun dismiss(): Boolean = synchronized(lock) {
        nextToken++
        val hadPending = current != null
        current = null
        hadPending
    }
}

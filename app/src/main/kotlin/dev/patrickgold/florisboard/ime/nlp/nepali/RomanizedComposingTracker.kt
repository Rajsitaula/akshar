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

package dev.patrickgold.florisboard.ime.nlp.nepali

import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.editor.OperationUnit
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import kotlin.math.abs

/**
 * Lightweight, bounded, pure-Kotlin shadow composing buffer for Romanized Nepali transliteration.
 *
 * Used strictly as a fallback when the host Android editor does not expose a usable rich text
 * window or selection state (for example `TYPE_NULL` raw editors, WebViews, or custom search
 * widgets returning `initialSelStart = -1` / `null` from `getTextBeforeCursor()`).
 *
 * Keeping this tracker pure Kotlin without Android framework dependencies allows deterministic
 * JVM unit tests of multi-word typing, deletion, punctuation, search submission, and layout
 * switching across composition-disabled and selection-less editors.
 */
class RomanizedComposingTracker {
    companion object {
        const val MAX_TOKEN_LENGTH: Int = 64
        private const val MAX_CLOSED_LENGTH: Int = 128
        private val SENTENCE_BREAK_CHARS = charArrayOf('.', '।', '॥', '?', '!', '\n')
    }

    private val tokenBuffer = StringBuilder()
    private var prevCommittedWord: String? = null

    /** The known text directly before the active token, for returning into a finished Latin word. */
    private val closedText = StringBuilder()

    /** Cursor distance of the last own replacement, until the editor has reported it. */
    private var ownCursorJump: Int? = null

    @get:Synchronized
    val currentToken: String
        get() = tokenBuffer.toString()

    @get:Synchronized
    val previousCommittedWord: String?
        get() = prevCommittedWord

    @Synchronized
    fun hasActiveToken(): Boolean = tokenBuffer.isNotEmpty()

    /**
     * Records committed text from a key press when operating in shadow fallback mode.
     *
     * Token characters (Latin letters, digits, Romanized markers) extend the active Romanized
     * token; whitespace, punctuation, newlines, or non-token scripts terminate the active token.
     */
    @Synchronized
    fun onTextCommitted(text: String) {
        if (text.isEmpty()) return
        val allTokenChars = text.all { AksharInputPolicy.isRomanizedTokenChar(it) }
        if (allTokenChars) {
            // Letters added to a finished Latin word: all of it is one word again.
            if (tokenBuffer.isEmpty() && text[0].isLetterOrDigit()) reopenClosedWord()
            if (tokenBuffer.length + text.length <= MAX_TOKEN_LENGTH) {
                tokenBuffer.append(text)
            } else {
                // Exceeded reasonable single-word length; stop tracking to avoid unsafe deletions.
                tokenBuffer.setLength(0)
                closedText.setLength(0)
                prevCommittedWord = null
            }
        } else {
            if (tokenBuffer.isNotEmpty()) {
                closedText.append(tokenBuffer)
                prevCommittedWord = tokenBuffer.toString().takeIf { it.isNotBlank() }
                tokenBuffer.setLength(0)
            }
            if (text.any { it in SENTENCE_BREAK_CHARS }) {
                prevCommittedWord = null
            }
            appendClosed(text)
        }
    }

    private fun appendClosed(text: String) {
        closedText.append(text)
        if (closedText.length > MAX_CLOSED_LENGTH) closedText.delete(0, closedText.length - MAX_CLOSED_LENGTH)
    }

    /** Makes the Latin word at the end of the closed text, if there is one, the active token. */
    private fun reopenClosedWord() {
        var start = closedText.length
        while (start > 0 && AksharInputPolicy.isRomanizedTokenChar(closedText[start - 1])) start--
        if (start == closedText.length) return
        if (closedText.length - start <= MAX_TOKEN_LENGTH) tokenBuffer.append(closedText, start, closedText.length)
        closedText.setLength(start)
        prevCommittedWord = null
    }

    /**
     * Records that the active shadow token was replaced with [committedText] (for example `नमस्ते`).
     *
     * @param replacedLength number of characters deleted from the editor for it.
     */
    @Synchronized
    fun onCandidateCommitted(committedText: String, replacedLength: Int = committedText.length) {
        tokenBuffer.setLength(0)
        appendClosed(committedText)
        ownCursorJump = (committedText.length - replacedLength).takeIf { abs(it) > 1 }
        prevCommittedWord = committedText.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Updates the shadow buffer when Backspace is pressed in shadow fallback mode.
     */
    @Synchronized
    fun onBackspace(unit: OperationUnit) {
        when (unit) {
            OperationUnit.CHARACTERS -> {
                if (tokenBuffer.isNotEmpty()) {
                    tokenBuffer.setLength(tokenBuffer.length - 1)
                } else {
                    prevCommittedWord = null
                    deleteFromClosedText()
                }
            }
            OperationUnit.WORDS -> {
                tokenBuffer.setLength(0)
                closedText.setLength(0)
                prevCommittedWord = null
            }
        }
    }

    private fun deleteFromClosedText() {
        val last = closedText.lastOrNull() ?: return
        if (last.code !in 0x20..0x7E) {
            // How much the editor deletes for one key press is only known for plain ASCII.
            closedText.setLength(0)
            return
        }
        closedText.setLength(closedText.length - 1)
        if (AksharInputPolicy.isRomanizedTokenChar(last)) reopenClosedWord()
    }

    /**
     * The editor reported that the cursor went from [oldEnd] to [newStart]. Typing and deleting
     * move it by one and an own replacement by a known distance, which can be reported after the
     * next letter was typed. Any other movement is the user's and ends the token.
     */
    @Synchronized
    fun onCursorMoved(oldEnd: Int, newStart: Int) {
        val distance = newStart - oldEnd
        if (abs(distance) <= 1) return
        if (distance == ownCursorJump) {
            ownCursorJump = null
            return
        }
        onReset()
    }

    /**
     * Clears both the active token and previous-word context (called on input session change,
     * cursor movement, selection change, layout switch, or Enter/Search submission).
     */
    @Synchronized
    fun onReset() {
        tokenBuffer.setLength(0)
        closedText.setLength(0)
        ownCursorJump = null
        prevCommittedWord = null
    }

    /**
     * Builds a synthetic [EditorContent] representing the current shadow token (and preceding
     * committed word for bigram context, if any), or `null` when no token is active.
     */
    @Synchronized
    fun syntheticEditorContent(): EditorContent? {
        if (tokenBuffer.isEmpty()) return null
        val token = tokenBuffer.toString()
        val prev = prevCommittedWord
        val fullText = if (prev != null) "$prev $token" else token
        val tokenStart = fullText.length - token.length
        val tokenEnd = fullText.length
        val range = EditorRange(tokenStart, tokenEnd)
        return EditorContent(
            text = fullText,
            offset = 0,
            localSelection = EditorRange.cursor(tokenEnd),
            localComposing = range,
            localCurrentWord = range,
        )
    }
}

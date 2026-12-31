/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

package dev.patrickgold.florisboard.ime.editor

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.TextUtils
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.BreakIteratorGroup
import dev.patrickgold.florisboard.ime.text.composing.Composer
import dev.patrickgold.florisboard.ime.text.composing.DevanagariUnicodeComposer
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariUnicodeComposer as CoreDevanagariComposer
import org.akshar.linguistics.PreetiHalfShiftKeyMapper
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

enum class OperationUnit {
    CHARACTERS,
    WORDS;
}

enum class OperationScope {
    BEFORE_CURSOR,
    AFTER_CURSOR;
}

@Suppress("BlockingMethodInNonBlockingContext")
abstract class AbstractEditorInstance(private val host: EditorHost) {
    companion object {
        private const val NumCharsBeforeCursor: Int = 256
        private const val NumCharsAfterCursor: Int = 128
        private const val NumCharsSafeMarginBeforeCursor: Int = 128
        //private const val NumCharsSafeMarginAfterCursor: Int = 0

        private const val CursorUpdateAll: Int =
            InputConnection.CURSOR_UPDATE_MONITOR or InputConnection.CURSOR_UPDATE_IMMEDIATE
        private const val CursorUpdateNone: Int = 0
    }

    private val scope = MainScope()
    protected val breakIterators = BreakIteratorGroup()

    private val _activeInfoFlow = MutableStateFlow(FlorisEditorInfo.Unspecified)
    val activeInfoFlow = _activeInfoFlow.asStateFlow()
    inline var activeInfo: FlorisEditorInfo
        get() = activeInfoFlow.value
        private set(v) {
            _activeInfoFlow.value = v
        }

    private val _activeCursorCapsModeFlow = MutableStateFlow(InputAttributes.CapsMode.NONE)
    val activeCursorCapsModeFlow = _activeCursorCapsModeFlow.asStateFlow()
    inline var activeCursorCapsMode: InputAttributes.CapsMode
        get() = activeCursorCapsModeFlow.value
        private set(v) {
            _activeCursorCapsModeFlow.value = v
        }

    private val _activeContentFlow = MutableStateFlow(EditorContent.Unspecified)
    val activeContentFlow = _activeContentFlow.asStateFlow()
    inline var activeContent: EditorContent
        get() = expectedContent() ?: activeContentFlow.value
        private set(v) {
            _activeContentFlow.value = v
        }
    private val expectedContentQueue = ExpectedContentQueue()
    private val _lastCommitPosition = LastCommitPosition()
    val lastCommitPosition
        get() = LastCommitPosition(_lastCommitPosition)
    @Volatile
    private var lastObservedEditorComposing: EditorRange = EditorRange.Unspecified
    @Volatile
    private var lastStartInputHydrateMs: Long = 0L

    fun expectedContent(): EditorContent? {
        return expectedContentQueue.peekNewestOrNull()
    }

    private fun currentInputConnection() = host.currentInputConnection()

    open fun handleStartInput(editorInfo: FlorisEditorInfo) {
        expectedContentQueue.reset()
        _lastCommitPosition.reset()
        lastObservedEditorComposing = EditorRange.Unspecified
        activeInfo = editorInfo
        currentInputConnection()?.requestCursorUpdates(CursorUpdateAll)
        hydrateContentFromInputConnection(editorInfo, sync = true)
        lastStartInputHydrateMs = SystemClock.uptimeMillis()
    }

    open fun handleStartInputView(editorInfo: FlorisEditorInfo, isRestart: Boolean) {
        if (isRestart) {
            reset() // Just to make sure our state is correct after a restart
        }
        val recentlyHydratedSameField = !isRestart &&
            activeInfo == editorInfo &&
            activeContent != EditorContent.Unspecified &&
            (SystemClock.uptimeMillis() - lastStartInputHydrateMs) < 250L
        activeInfo = editorInfo
        if (!recentlyHydratedSameField) {
            hydrateContentFromInputConnection(editorInfo, sync = false)
        }
    }

    private fun hydrateContentFromInputConnection(editorInfo: FlorisEditorInfo, sync: Boolean) {
        val ic = currentInputConnection()
        var selection = editorInfo.initialSelection
        if (ic == null || editorInfo.isRawInputEditor) {
            activeCursorCapsMode = if (sync) editorInfo.initialCapsMode else InputAttributes.CapsMode.NONE
            activeContent = EditorContent.Unspecified
            host.reevaluateInputShiftState()
            return
        }

        // Get text (ignore initial text of EditorInfo because some apps like to provide an old or invalid state)
        val rawBefore = ic.getTextBeforeCursor(NumCharsBeforeCursor, 0)
        val rawAfter = ic.getTextAfterCursor(NumCharsAfterCursor, 0)
        val rawSelected = ic.getSelectedText(0)
        if (selection.isNotValid && rawBefore == null && rawAfter == null) {
            activeCursorCapsMode = if (sync) editorInfo.initialCapsMode else InputAttributes.CapsMode.NONE
            activeContent = EditorContent.Unspecified
            host.reevaluateInputShiftState()
            return
        }
        val textBeforeSelection = rawBefore ?: ""
        val textAfterSelection = rawAfter ?: ""
        val selectedText = rawSelected ?: ""

        // Adjust initial selection issues as some apps (including WebViews and custom search inputs)
        // omit initialSelStart/initialSelEnd (-1) or report an outdated initial selection.
        if (selection.isNotValid || selection.length != selectedText.length) {
            selection = EditorRange(textBeforeSelection.length, textBeforeSelection.length + selectedText.length)
        } else if (selection.start > 0 || selection.end > 0) {
            if (textBeforeSelection.isEmpty() && textAfterSelection.isEmpty() && selectedText.isEmpty()) {
                selection = EditorRange(0, 0)
            }
        }

        if (sync) {
            val content = generateContent(
                editorInfo,
                selection,
                textBeforeSelection,
                textAfterSelection,
                selectedText,
            )
            activeCursorCapsMode = content.cursorCapsMode()
            activeContent = content
            host.reevaluateInputShiftState()
            ic.applyEditorComposingRegion(content.composing)
        } else {
            scope.launch {
                val content = generateContent(
                    editorInfo,
                    selection,
                    textBeforeSelection,
                    textAfterSelection,
                    selectedText,
                )
                activeCursorCapsMode = content.cursorCapsMode()
                activeContent = content
                host.reevaluateInputShiftState()
                ic.applyEditorComposingRegion(content.composing)
            }
        }
    }

    protected fun handleMassSelectionUpdate(newSelection: EditorRange, composing: EditorRange) {
        lastObservedEditorComposing = composing
        // The cursor is being moved: a state expected before that must not hide the new position.
        expectedContentQueue.clear()
        activeCursorCapsMode = InputAttributes.CapsMode.NONE
        activeContent = EditorContent.selectionOnly(newSelection)
        if (composing.isValid) {
            currentInputConnection()?.applyEditorComposingRegion(EditorRange.Unspecified)
        }
        _lastCommitPosition.handleUpdateSelection(newSelection)
    }

    open fun handleSelectionUpdate(oldSelection: EditorRange, newSelection: EditorRange, composing: EditorRange) {
        lastObservedEditorComposing = composing
        val ic = currentInputConnection()
        val editorInfo = activeInfo
        if (ic == null || newSelection.isNotValid || editorInfo.isRawInputEditor) {
            activeCursorCapsMode = InputAttributes.CapsMode.NONE
            activeContent = EditorContent.Unspecified
            host.reevaluateInputShiftState()
            return
        }

        _lastCommitPosition.handleUpdateSelection(newSelection)
        val useEditorSpan = shouldSendEditorComposingSpan(editorInfo)
        val expected = expectedContentQueue.confirm(
            selection = newSelection,
            composing = composing,
            sendsSpan = useEditorSpan,
            minTextLength = NumCharsSafeMarginBeforeCursor,
        )
        if (expected != null) {
            activeCursorCapsMode = expected.cursorCapsMode()
            activeContent = expected
            host.reevaluateInputShiftState()
            return
        }

        // Get Text
        // While own edits are unconfirmed, a report of the start of the text can be an outdated one.
        val textBeforeSelection = if (newSelection.start > 0 || !expectedContentQueue.isEmpty()) {
            ic.getTextBeforeCursor(NumCharsBeforeCursor, 0) ?: ""
        } else {
            ""
        }
        val textAfterSelection = ic.getTextAfterCursor(NumCharsAfterCursor, 0) ?: ""
        val selectedText = if (newSelection.isSelectionMode) ic.getSelectedText(0) ?: "" else ""

        // The text is the current one, but the update can be older than the last key presses. If the
        // editor already holds what was typed since, that is the state to go on from.
        // With no own edit unconfirmed the report is about a cursor the user moved, and equal text
        // before it, as in a long run of the same letters, says nothing about the position.
        val last = if (selectedText.isEmpty() && !expectedContentQueue.isEmpty()) {
            expectedContentQueue.lastIfTextIs(textBeforeSelection)
        } else {
            null
        }
        if (last != null) {
            activeCursorCapsMode = last.cursorCapsMode()
            activeContent = last
            host.reevaluateInputShiftState()
            return
        }
        expectedContentQueue.clear()
        // The whole text before the cursor is known and longer than the reported position allows:
        // the position is outdated and the text tells the right one.
        val isOutdated = newSelection.isCursorMode && textBeforeSelection.length < NumCharsBeforeCursor &&
            textBeforeSelection.length > newSelection.start
        val selection = if (isOutdated) EditorRange.cursor(textBeforeSelection.length) else newSelection

        // Applied at once and not posted: a posted result would overwrite the state of a later update.
        val content = generateContent(editorInfo, selection, textBeforeSelection, textAfterSelection, selectedText)
        activeCursorCapsMode = content.cursorCapsMode()
        activeContent = content
        host.reevaluateInputShiftState()
        if (useEditorSpan && content.composing != composing) {
            ic.applyEditorComposingRegion(content.composing)
        }
    }

    open fun handleFinishInputView() {
        reset()
    }

    open fun handleFinishInput() {
        reset()
        currentInputConnection()?.requestCursorUpdates(CursorUpdateNone)
    }

    protected open fun reset() {
        activeInfo = FlorisEditorInfo.Unspecified
        activeCursorCapsMode = InputAttributes.CapsMode.NONE
        activeContent = EditorContent.Unspecified
        lastObservedEditorComposing = EditorRange.Unspecified
        lastStartInputHydrateMs = 0L
        expectedContentQueue.reset()
        _lastCommitPosition.reset()
    }

    private fun generateContent(
        editorInfo: FlorisEditorInfo,
        selection: EditorRange,
        textBeforeSelection: CharSequence,
        textAfterSelection: CharSequence,
        selectedText: CharSequence,
    ): EditorContent {
        // Calculate offset and local selection
        val offset = selection.start - textBeforeSelection.length
        val localSelection = EditorRange(
            start = textBeforeSelection.length,
            end = textBeforeSelection.length + selectedText.length,
        )

        // Check consistency and exit if necessary
        if (offset < 0 || selection.translatedBy(-offset) != localSelection) {
            return EditorContent.Unspecified
        }

        // Determine local composing word range, if any
        val localCurrentWord =
            if (shouldDetermineComposingRegion(editorInfo) && localSelection.isCursorMode && textBeforeSelection.isNotEmpty()) {
                determineLocalComposing(textBeforeSelection, _lastCommitPosition.pos - offset)
            } else {
                EditorRange.Unspecified
            }
        val localComposing = if (determineComposingEnabled()) localCurrentWord else EditorRange.Unspecified

        // Build and publish text and content
        val text = buildString {
            append(textBeforeSelection)
            append(selectedText)
            append(textAfterSelection)
        }
        return EditorContent(text, offset, localSelection, localComposing, localCurrentWord)
    }

    private fun EditorContent.generateCopy(
        editorInfo: FlorisEditorInfo = activeInfo,
        selection: EditorRange = this.selection,
        textBeforeSelection: CharSequence = this.textBeforeSelection,
        textAfterSelection: CharSequence = this.textAfterSelection,
        selectedText: CharSequence = this.selectedText,
    ): EditorContent {
        return generateContent(
            editorInfo, selection, textBeforeSelection, textAfterSelection, selectedText
        )
    }

    private fun EditorContent.cursorCapsMode(): InputAttributes.CapsMode {
        return when {
            localSelection.isNotValid -> InputAttributes.CapsMode.NONE
            else -> {
                InputAttributes.CapsMode.fromFlags(
                    TextUtils.getCapsMode(text, localSelection.start, activeInfo.inputAttributes.raw)
                )
            }
        }
    }

    abstract fun determineComposingEnabled(): Boolean

    abstract fun determineComposer(composerName: ExtensionComponentName): Composer

    protected open fun shouldDetermineComposingRegion(editorInfo: FlorisEditorInfo): Boolean {
        return editorInfo.isRichInputEditor && !editorInfo.inputAttributes.flagTextNoSuggestions
    }

    protected open fun shouldSendEditorComposingSpan(editorInfo: FlorisEditorInfo): Boolean {
        return AksharInputPolicy.shouldSendEditorComposingSpan(
            isRichInputEditor = editorInfo.isRichInputEditor,
            flagTextNoSuggestions = editorInfo.inputAttributes.flagTextNoSuggestions,
        )
    }

    private fun determineLocalComposing(
        textBeforeSelection: CharSequence, localLastCommitPosition: Int
    ): EditorRange {
        return host.determineLocalComposing(textBeforeSelection, breakIterators, localLastCommitPosition)
    }

    private fun InputConnection.applyEditorComposingRegion(composing: EditorRange) {
        if (!shouldSendEditorComposingSpan(activeInfo)) {
            if (lastObservedEditorComposing.isValid) {
                this.finishComposingText()
                lastObservedEditorComposing = EditorRange.Unspecified
            }
            return
        }
        if (composing.isValid) {
            this.setComposingRegion(composing.start, composing.end)
            lastObservedEditorComposing = composing
        } else {
            this.finishComposingText()
            lastObservedEditorComposing = EditorRange.Unspecified
        }
    }

    protected fun setSelection(selection: EditorRange): Boolean {
        if (activeInfo.isRawInputEditor) return false
        val content = activeContent
        if (content.selection == selection) return true
        val ic = currentInputConnection() ?: return false
        ic.beginBatchEdit()
        _lastCommitPosition.handleUpdateSelection(selection)
        val newContent = content
            .copy(localSelection = selection.translatedBy(-content.offset))
            .generateCopy(selection = selection)
        expectedContentQueue.push(newContent)
        ic.setSelection(selection.start, selection.end)
        ic.applyEditorComposingRegion(newContent.composing)
        ic.endBatchEdit()
        return true
    }

    open fun commitChar(char: String): Boolean {
        return commitChar(
            char = char,
            deletePreviousSpace = false,
            insertSpaceBeforeChar = false,
            insertSpaceAfterChar = false,
        )
    }

    protected fun commitChar(
        char: String,
        deletePreviousSpace: Boolean,
        insertSpaceBeforeChar: Boolean,
        insertSpaceAfterChar: Boolean,
    ): Boolean {
        val content = activeContent
        val selection = content.selection
        val isSingleChar = (char.length == 1 && !char[0].isSurrogate()) ||
            breakIterators.measureUCharsSync(char, 1, host.activeSubtype.primaryLocale) == char.length
        val composer = determineComposer(host.activeSubtype.composer)
        val allowMultiCharComposer = composer is DevanagariUnicodeComposer &&
            CoreDevanagariComposer.containsDevanagari(char)
        if ((!isSingleChar && !allowMultiCharComposer) || selection.isNotValid || selection.isSelectionMode || activeInfo.isRawInputEditor) {
            if (char == PreetiHalfShiftKeyMapper.HOOK_STRING) return true
            return commitTextInternal(char)
        }
        val ic = currentInputConnection() ?: return false
        val previous = content.textBeforeSelection.takeLast(composer.toRead.coerceAtLeast(if (deletePreviousSpace) 1 else 0))
        val composerPrevious = if (insertSpaceBeforeChar) "" else previous
        val (tempRm, tempText) = if (composer is DevanagariUnicodeComposer) {
            composer.getActionsForLayout(
                precedingText = composerPrevious,
                toInsert = char,
                charactersLayoutId = host.activeSubtype.layoutMap.characters.componentId,
            )
        } else {
            composer.getActions(composerPrevious, char)
        }
        val rm = if (deletePreviousSpace && previous.isNotEmpty() && previous.last() == ' ') tempRm + 1 else tempRm
        val finalText = buildString(tempText.length + 2) {
            if (insertSpaceBeforeChar) append(' ')
            append(tempText)
            if (insertSpaceAfterChar) append(' ')
        }
        if (rm <= 0) {
            commitTextInternal(finalText)
        } else {
            ic.beginBatchEdit()
            val newSelection = EditorRange.cursor(selection.start - rm + finalText.length)
            val newContent = content.generateCopy(
                selection = newSelection,
                textBeforeSelection = buildString {
                    append(content.textBeforeSelection.dropLast(rm))
                    append(finalText)
                },
                selectedText = "",
            )
            expectedContentQueue.push(newContent)
            if (shouldSendEditorComposingSpan(activeInfo)) {
                // Utilize composing region to replace previous chars without using delete. This avoids flickering in the
                // target editor and improves the UX
                ic.setComposingRegion(content.selection.start - rm, content.selection.start)
                ic.setComposingText(finalText, 1)
                lastObservedEditorComposing = EditorRange(
                    content.selection.start - rm,
                    content.selection.start - rm + finalText.length,
                )
                // Now set the proper composing region we expect
                ic.applyEditorComposingRegion(newContent.composing)
            } else {
                ic.finishComposingText()
                lastObservedEditorComposing = EditorRange.Unspecified
                ic.deleteSurroundingText(rm, 0)
                if (finalText.isNotEmpty()) {
                    ic.commitText(finalText, 1)
                }
            }
            ic.endBatchEdit()
        }
        return true
    }

    open fun commitText(text: String): Boolean = commitTextInternal(text)

    protected fun commitTextInternal(text: String, markCommitted: Boolean = false): Boolean {
        val ic = currentInputConnection() ?: return false
        val content = activeContent
        val selection = content.selection
        ic.beginBatchEdit()
        ic.finishComposingText()
        lastObservedEditorComposing = EditorRange.Unspecified
        if (activeInfo.isRawInputEditor || selection.isNotValid) {
            ic.commitText(text, 1)
        } else {
            // Replacing a selection deletes it: the commit position must not stay behind the cursor.
            if (selection.isSelectionMode) _lastCommitPosition.handleUpdateSelection(selection)
            val newSelection = EditorRange.cursor(selection.start + text.length)
            if (markCommitted) _lastCommitPosition.handleCommit(newSelection)
            val baseContent = content.generateCopy(
                selection = newSelection,
                textBeforeSelection = buildString {
                    append(content.textBeforeSelection)
                    append(text)
                },
                selectedText = "",
            )
            val newContent = if (markCommitted) {
                baseContent.copy(
                    localComposing = EditorRange.Unspecified,
                    localCurrentWord = EditorRange.Unspecified,
                )
            } else {
                baseContent
            }
            expectedContentQueue.push(newContent)
            ic.commitText(text, 1)
            if (!markCommitted) {
                ic.applyEditorComposingRegion(newContent.composing)
            }
        }
        ic.endBatchEdit()
        return true
    }

    open fun finalizeComposingText(text: String): Boolean {
        val ic = currentInputConnection() ?: return false
        val content = activeContent
        val composing = content.composing
        if (activeInfo.isRawInputEditor || composing.isNotValid) {
            return false
        }
        val rawComposingText = content.composingText
        // Setting a span is only a request. In an editor that has never reported one, replacing "the
        // span" would insert the text next to the typed letters, so the letters are deleted instead.
        val editorHoldsMatchingSpan = shouldSendEditorComposingSpan(activeInfo) &&
            expectedContentQueue.editorReportsSpans &&
            lastObservedEditorComposing == composing
        ic.beginBatchEdit()
        try {
            val newSelection = EditorRange.cursor(composing.end + (text.length - rawComposingText.length))
            val newContent = content.generateCopy(
                selection = newSelection,
                textBeforeSelection = buildString {
                    append(content.textBeforeSelection.removeSuffix(rawComposingText))
                    append(text)
                },
                selectedText = "",
            )
            expectedContentQueue.push(newContent)
            if (editorHoldsMatchingSpan) {
                ic.setComposingText(text, 1)
                ic.finishComposingText()
            } else {
                ic.finishComposingText()
                if (rawComposingText.isNotEmpty() && content.textBeforeSelection.endsWith(rawComposingText)) {
                    ic.deleteSurroundingText(rawComposingText.length, 0)
                }
                ic.commitText(text, 1)
            }
            lastObservedEditorComposing = EditorRange.Unspecified
            _lastCommitPosition.handleCommit(newContent.selection)
        } finally {
            ic.endBatchEdit()
        }
        return true
    }

    /**
     * Replaces [rawTokenLength] Romanized characters immediately before the cursor with
     * [replacement] on raw (`TYPE_NULL`) or selection-less editors via [RomanizedComposingTracker].
     * Uses `deleteSurroundingText` first and falls back to `KEYCODE_DEL` events if the editor
     * rejects surrounding deletion.
     */
    protected fun replaceViaShadowBuffer(rawTokenLength: Int, replacement: String): Boolean {
        val ic = currentInputConnection() ?: return false
        if (rawTokenLength <= 0 || replacement.isEmpty()) return false
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            lastObservedEditorComposing = EditorRange.Unspecified
            val deleted = ic.deleteSurroundingText(rawTokenLength, 0)
            if (!deleted) {
                sendDownUpKeyEvent(KeyEvent.KEYCODE_DEL, count = rawTokenLength)
            }
            ic.commitText(replacement, 1)
        } finally {
            ic.endBatchEdit()
        }
        return true
    }

    protected fun deleteAroundCursor(unit: OperationUnit, scope: OperationScope, n: Int = 0): Boolean {
        val ic = currentInputConnection()
        if (ic == null || n < 1) return false
        val content = activeContent
        // Cannot perform below check due to editors which lie about their correct selection
        //if (content.selection.isValid && content.selection.start == 0) return true
        val scopeText = when (scope) {
            OperationScope.BEFORE_CURSOR -> content.textBeforeSelection
            OperationScope.AFTER_CURSOR -> content.textAfterSelection
        }
        return (if (activeInfo.isRawInputEditor || scopeText.isEmpty()) {
            // If editor is rich and text before selection is empty we seem to have an invalid state here, so we fall
            // back to emulating a hardware backspace/forward delete.
            val keyEventCode = when (scope) {
                OperationScope.BEFORE_CURSOR -> KeyEvent.KEYCODE_DEL
                OperationScope.AFTER_CURSOR -> KeyEvent.KEYCODE_FORWARD_DEL
            }
            val metaState = when (unit) {
                OperationUnit.CHARACTERS -> meta()
                OperationUnit.WORDS -> meta(ctrl = true)
            }
            sendDownUpKeyEvent(keyEventCode, metaState, count = n)
        } else {
            val locale = host.activeSubtype.primaryLocale
            when (scope) {
                OperationScope.BEFORE_CURSOR -> {
                    val length = when (unit) {
                        OperationUnit.CHARACTERS -> {
                            if (n == 1) {
                                DevanagariDeletionEngine.charsToDeleteBeforeCursor(scopeText)
                                    ?: breakIterators.measureLastUCharsSync(scopeText, n, locale)
                            } else {
                                breakIterators.measureLastUCharsSync(scopeText, n, locale)
                            }
                        }
                        OperationUnit.WORDS -> breakIterators.measureLastUWordsSync(scopeText, n, locale)
                    }.coerceIn(1, scopeText.length)
                    val selection = content.selection
                    val newSelection = selection.translatedBy(-length)
                    // Before the new content is built: the commit position decides what the word is.
                    _lastCommitPosition.handleDelete(newSelection, host.activeSubtype.reopensWordOnDelete)
                    val newContent = content.generateCopy(
                        selection = newSelection,
                        textBeforeSelection = scopeText.dropLast(length),
                    )
                    expectedContentQueue.push(newContent)
                    ic.beginBatchEdit()
                    ic.finishComposingText()
                    lastObservedEditorComposing = EditorRange.Unspecified
                    ic.deleteSurroundingText(length, 0)
                    ic.applyEditorComposingRegion(newContent.composing)
                    ic.endBatchEdit()
                }
                OperationScope.AFTER_CURSOR -> {
                    val length = when (unit) {
                        OperationUnit.CHARACTERS -> breakIterators.measureUCharsSync(scopeText, n, locale)
                        OperationUnit.WORDS -> breakIterators.measureUWordsSync(scopeText, n, locale)
                    }.coerceIn(1, scopeText.length)
                    val selection = content.selection
                    val newContent = content.generateCopy(
                        selection = selection,
                        textAfterSelection = scopeText.drop(length),
                    )
                    expectedContentQueue.push(newContent)
                    ic.beginBatchEdit()
                    ic.finishComposingText()
                    lastObservedEditorComposing = EditorRange.Unspecified
                    ic.deleteSurroundingText(0, length)
                    ic.applyEditorComposingRegion(newContent.composing)
                    ic.endBatchEdit()
                }
            }
            true
        }).also {
            deleteMoveLastCommitPosition()
        }
    }

    fun refreshComposing() {
        val content = activeContent
        val ic = currentInputConnection()
        if (activeInfo.isRawInputEditor || ic == null) return
        val newContent = content.generateCopy()
        if (newContent.composing != content.composing) {
            expectedContentQueue.push(newContent)
            ic.applyEditorComposingRegion(newContent.composing)
        }
    }

    /**
     * Atomically replaces [charsToDelete] UTF-16 code units immediately preceding the cursor
     * with [replacement] and updates the expected editor state + composing region.
     * Used for 1-tap correction / transliteration undo and verbatim Smart Phrase expansion.
     *
     * @param markCommitted When `true`, keeps the replacement finalized (no composing span on its
     *   tail) so pressing Space afterwards never transliterates or autocorrects the inserted text.
     */
    protected fun replaceTextBeforeCursor(
        charsToDelete: Int,
        replacement: String,
        markCommitted: Boolean = false,
    ): Boolean {
        val ic = currentInputConnection() ?: return false
        val content = activeContent
        if (activeInfo.isRawInputEditor || content.selection.isNotValid || content.selection.isSelectionMode) {
            return false
        }
        if (charsToDelete <= 0 || charsToDelete > content.textBeforeSelection.length) {
            return false
        }
        val newTextBefore = buildString {
            append(content.textBeforeSelection.dropLast(charsToDelete))
            append(replacement)
        }
        val newSelection = EditorRange.cursor(content.selection.start - charsToDelete + replacement.length)
        if (markCommitted) {
            _lastCommitPosition.handleCommit(newSelection)
        } else {
            // The committed text is taken back, so no commit position may remain inside the replacement.
            _lastCommitPosition.handleDelete(EditorRange.cursor(content.selection.start - charsToDelete))
        }
        val baseContent = content.generateCopy(
            selection = newSelection,
            textBeforeSelection = newTextBefore,
            selectedText = "",
        )
        val newContent = if (markCommitted) {
            baseContent.copy(
                localComposing = EditorRange.Unspecified,
                localCurrentWord = EditorRange.Unspecified,
            )
        } else {
            baseContent
        }
        expectedContentQueue.push(newContent)
        ic.beginBatchEdit()
        ic.finishComposingText()
        lastObservedEditorComposing = EditorRange.Unspecified
        ic.deleteSurroundingText(charsToDelete, 0)
        if (replacement.isNotEmpty()) {
            ic.commitText(replacement, 1)
        }
        if (!markCommitted) {
            ic.applyEditorComposingRegion(newContent.composing)
        }
        ic.endBatchEdit()
        return true
    }

    /**
     * Gets [n] characters before the cursor's current position. The resulting string may be any
     * length ranging from 0 to n.
     *
     * @param n The number of characters to get before the cursor. Must be greater than 0 or this
     *  method will fail. This number indicates the number of Unicode chars, so the returned string
     *  length may be greater than n, due to Java char encoding.
     *
     * @return [n] or less characters before the cursor.
     */
    fun EditorContent.getTextBeforeCursor(n: Int): String {
        if (n < 1 || text.isEmpty()) return ""
        val text = textBeforeSelection
        val length = breakIterators.measureLastUCharsSync(text, n, host.activeSubtype.primaryLocale)
        return text.takeLast(length)
    }

    /**
     * Gets [n] characters after the cursor's current position. The resulting string may be any
     * length ranging from 0 to n.
     *
     * @param n The number of characters to get after the cursor. Must be greater than 0 or this
     *  method will fail. This number indicates the number of Unicode chars, so the returned string
     *  length may be greater than n, due to Java char encoding.
     *
     * @return [n] or less characters after the cursor.
     */
    fun EditorContent.getTextAfterCursor(n: Int): String {
        if (n < 1 || text.isEmpty()) return ""
        val text = textAfterSelection
        val length = breakIterators.measureUCharsSync(text, n, host.activeSubtype.primaryLocale)
        return text.take(length)
    }

    /**
     * Constructs a meta state integer flag which can be used for setting the `metaState` field when sending a KeyEvent
     * to the input connection. If this method is called without a meta modifier set to true, the default value `0` is
     * returned.
     *
     * @param ctrl Set to true to enable the CTRL meta modifier. Defaults to false.
     * @param alt Set to true to enable the ALT meta modifier. Defaults to false.
     * @param shift Set to true to enable the SHIFT meta modifier. Defaults to false.
     *
     * @return An integer containing all meta flags passed and formatted for use in a [KeyEvent].
     */
    fun meta(
        ctrl: Boolean = false,
        alt: Boolean = false,
        shift: Boolean = false,
    ): Int {
        var metaState = 0
        if (ctrl) {
            metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        }
        if (alt) {
            metaState = metaState or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        }
        if (shift) {
            metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        }
        return metaState
    }

    private fun InputConnection.sendDownKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int, repeat: Int = 0): Boolean {
        return this.sendKeyEvent(
            KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_DOWN,
                keyEventCode,
                repeat,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            )
        )
    }

    private fun InputConnection.sendUpKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int): Boolean {
        return this.sendKeyEvent(
            KeyEvent(
                eventTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            )
        )
    }

    /**
     * Same as [InputMethodService.sendDownUpKeyEvents] but also allows to set meta state.
     *
     * @param keyEventCode The key code to send, use a key code defined in Android's [KeyEvent].
     * @param metaState Flags indicating which meta keys are currently pressed.
     * @param count How often the key is pressed while the meta keys passed are down. Must be greater than or equal to
     *  `1`, else this method will immediately return false.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun sendDownUpKeyEvent(keyEventCode: Int, metaState: Int = meta(), count: Int = 1): Boolean {
        if (count < 1) return false
        val ic = currentInputConnection() ?: return false
        ic.beginBatchEdit()
        val eventTime = SystemClock.uptimeMillis()
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            ic.sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT, 0)
        }
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            ic.sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT, 0)
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            ic.sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
        }
        for (n in 0 until count) {
            ic.sendDownKeyEvent(eventTime, keyEventCode, metaState, n)
        }
        ic.sendUpKeyEvent(eventTime, keyEventCode, metaState)
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            ic.sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
        }
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            ic.sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT, 0)
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            ic.sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT, 0)
        }
        ic.endBatchEdit()
        return true
    }

    fun updateLastCommitPosition() = _lastCommitPosition.handleCommit(activeContent.selection)
    fun deleteMoveLastCommitPosition() =
        _lastCommitPosition.handleDelete(activeContent.selection, host.activeSubtype.reopensWordOnDelete)

    /**
     * Class for handling history of last commit position.
     */
    data class LastCommitPosition(var pos: Int = -1) {

        constructor(other: LastCommitPosition): this(other.pos)

        fun reset() {
            pos = -1
        }

        fun handleCommit(selection: EditorRange) {
            if (selection.isValid) {
                pos = max(selection.start, selection.end)
            } else {
                reset()
            }
        }

        fun handleUpdateSelection(selection: EditorRange) {
            val start = min(selection.start, selection.end)
            if (start < pos) {
                reset()
            }
        }

        /**
         * Text before the commit position was deleted. The position moves to the cursor, or is
         * forgotten if [reopensWord], so that the rest of the word can be edited like typed text.
         */
        fun handleDelete(selection: EditorRange, reopensWord: Boolean = false) {
            val start = min(selection.start, selection.end)
            if (start < pos) {
                pos = if (reopensWord) -1 else start
            }
        }
    }
}

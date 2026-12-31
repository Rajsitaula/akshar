/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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

import android.content.ClipDescription
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.view.KeyEvent
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardFileStorage
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import dev.patrickgold.florisboard.ime.input.InputShiftState
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.nepali.RomanizedComposingTracker
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseCommitTarget
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestions
import dev.patrickgold.florisboard.ime.text.composing.Appender
import dev.patrickgold.florisboard.ime.text.composing.Composer
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.florisboard.lib.android.showShortToastSync

class EditorInstance(context: Context) : AbstractEditorInstance(FlorisEditorHost(context)) {
    companion object {
        private const val SPACE = " "
    }

    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()
    private val clipboardManager by context.clipboardManager()
    private val keyboardManager by context.keyboardManager()
    private val subtypeManager by context.subtypeManager()
    private val nlpManager by context.nlpManager()

    private val activeState get() = keyboardManager.activeState
    val autoSpace = AutoSpaceState()
    val phantomSpace = PhantomSpaceState()
    val massSelection = MassSelectionState()
    val romanizedShadowTracker = RomanizedComposingTracker()

    /**
     * Tracks the most recent suggestion/transliteration/autocorrection commit so an immediate
     * Backspace can atomically revert the committed text (plus any immediately appended space
     * or punctuation) back to the raw typed text.
     */
    data class LastCommittedCandidate(
        val rawTypedText: String,
        val committedText: String,
        val trailingText: String,
        val expectedCursorEnd: Int,
        val candidate: SuggestionCandidate,
        val isAutoCommitted: Boolean,
    )

    private data class LastGestureCommit(
        val committedText: String,
        val leadingSpaceInserted: Boolean,
        val expectedCursorEnd: Int,
    )

    @Volatile
    private var lastGestureCommit: LastGestureCommit? = null

    private val _lastCommittedCandidateFlow = MutableStateFlow<LastCommittedCandidate?>(null)
    val lastCommittedCandidateFlow: StateFlow<LastCommittedCandidate?> = _lastCommittedCandidateFlow.asStateFlow()

    var lastCommittedCandidate: LastCommittedCandidate?
        get() = _lastCommittedCandidateFlow.value
        private set(value) {
            _lastCommittedCandidateFlow.value = value
        }

    fun clearLastCommittedCandidate() {
        lastCommittedCandidate = null
    }

    private fun currentInputConnection() = FlorisImeService.currentInputConnection()

    override fun handleStartInput(editorInfo: FlorisEditorInfo) {
        lastCommittedCandidate = null
        lastGestureCommit = null
        romanizedShadowTracker.onReset()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        activeState.batchEdit {
            activeState.isSelectionMode = editorInfo.initialSelection.isSelectionMode
            applyEditorInfoState(editorInfo)
        }
        super.handleStartInput(editorInfo)
    }

    override fun handleStartInputView(editorInfo: FlorisEditorInfo, isRestart: Boolean) {
        if (!prefs.correction.rememberCapsLockState.get()) {
            activeState.inputShiftState = InputShiftState.UNSHIFTED
        }
        activeState.isActionsOverflowVisible = false
        activeState.isActionsEditorVisible = false
        applyEditorInfoState(editorInfo)
        super.handleStartInputView(editorInfo, isRestart)
    }

    private fun applyEditorInfoState(editorInfo: FlorisEditorInfo) {
        val keyboardMode = when (editorInfo.inputAttributes.type) {
            InputAttributes.Type.NUMBER -> {
                activeState.keyVariation = KeyVariation.NORMAL
                KeyboardMode.NUMERIC
            }
            InputAttributes.Type.PHONE -> {
                activeState.keyVariation = KeyVariation.NORMAL
                KeyboardMode.PHONE
            }
            InputAttributes.Type.TEXT -> {
                activeState.keyVariation = when (editorInfo.inputAttributes.variation) {
                    InputAttributes.Variation.EMAIL_ADDRESS,
                    InputAttributes.Variation.WEB_EMAIL_ADDRESS,
                    -> {
                        KeyVariation.EMAIL_ADDRESS
                    }
                    InputAttributes.Variation.PASSWORD,
                    InputAttributes.Variation.VISIBLE_PASSWORD,
                    InputAttributes.Variation.WEB_PASSWORD,
                    -> {
                        KeyVariation.PASSWORD
                    }
                    InputAttributes.Variation.URI -> {
                        KeyVariation.URI
                    }
                    else -> {
                        KeyVariation.NORMAL
                    }
                }
                KeyboardMode.CHARACTERS
            }
            else -> {
                activeState.keyVariation = KeyVariation.NORMAL
                KeyboardMode.CHARACTERS
            }
        }
        activeState.keyboardMode = keyboardMode
        activeState.isComposingEnabled = when (keyboardMode) {
            KeyboardMode.NUMERIC,
            KeyboardMode.PHONE,
            KeyboardMode.PHONE2,
            -> false
            else -> !AksharInputPolicy.isNonTextField(editorInfo.inputAttributes.type) &&
                activeState.keyVariation != KeyVariation.PASSWORD
        }
        activeState.isIncognitoMode = when (prefs.suggestion.incognitoMode.get()) {
            IncognitoMode.FORCE_OFF -> false
            IncognitoMode.FORCE_ON -> true
            IncognitoMode.DYNAMIC_ON_OFF -> {
                editorInfo.imeOptions.flagNoPersonalizedLearning || prefs.suggestion.forceIncognitoModeFromDynamic.get()
            }
        }
    }

    override fun handleSelectionUpdate(oldSelection: EditorRange, newSelection: EditorRange, composing: EditorRange) {
        autoSpace.setInactiveFromUpdate()
        phantomSpace.setInactiveFromUpdate()
        val last = lastCommittedCandidate
        if (last != null && (newSelection.isSelectionMode || (expectedContent() == null && newSelection.end != last.expectedCursorEnd))) {
            lastCommittedCandidate = null
        }
        val gesture = lastGestureCommit
        if (gesture != null && (newSelection.isSelectionMode || (expectedContent() == null && newSelection.end != gesture.expectedCursorEnd))) {
            lastGestureCommit = null
        }
        if (activeInfo.isRichInputEditor && newSelection.isValid) {
            romanizedShadowTracker.onReset()
        } else if (newSelection.isSelectionMode) {
            romanizedShadowTracker.onReset()
        } else if (oldSelection.isValid && newSelection.isValid) {
            romanizedShadowTracker.onCursorMoved(oldSelection.end, newSelection.start)
        }
        if (massSelection.isActive) {
            super.handleMassSelectionUpdate(newSelection, composing)
        } else {
            super.handleSelectionUpdate(oldSelection, newSelection, composing)
        }
    }

    override fun determineComposingEnabled(): Boolean {
        return activeState.isComposingEnabled && nlpManager.isSuggestionOn()
    }

    override fun determineComposer(composerName: ExtensionComponentName): Composer {
        return keyboardManager.resources.composers.value[composerName] ?: Appender
    }

    override fun shouldDetermineComposingRegion(editorInfo: FlorisEditorInfo): Boolean {
        if (!(phantomSpace.isInactive || phantomSpace.showComposingRegion)) return false
        return AksharInputPolicy.shouldTrackComposingWord(
            isRichInputEditor = editorInfo.isRichInputEditor,
            flagTextNoSuggestions = editorInfo.inputAttributes.flagTextNoSuggestions,
            inputType = editorInfo.inputAttributes.type,
            keyVariation = activeState.keyVariation,
            inputVariation = editorInfo.inputAttributes.variation,
            suggestionProviderId = subtypeManager.activeSubtype.nlpProviders.suggestion,
        )
    }

    private fun isShadowComposingFallbackActive(): Boolean {
        return AksharInputPolicy.shouldUseShadowComposingFallback(
            isRichInputEditor = activeInfo.isRichInputEditor,
            hasValidSelection = activeContent.selection.isValid,
            inputType = activeInfo.inputAttributes.type,
            keyVariation = activeState.keyVariation,
            inputVariation = activeInfo.inputAttributes.variation,
            suggestionProviderId = subtypeManager.activeSubtype.nlpProviders.suggestion,
        )
    }

    /**
     * Returns the effective [EditorContent] for NLP transliteration and candidate resolution.
     *
     * On normal rich editors (including search fields with `TYPE_TEXT_FLAG_NO_SUGGESTIONS`),
     * returns [activeContent]. On raw (`TYPE_NULL`) or selection-less editors where the host app
     * provides no text window, falls back to [romanizedShadowTracker] so Romanized Nepali typing
     * still transliterates reliably.
     */
    fun effectiveContentForNlp(): EditorContent {
        val current = activeContent
        if (current.composing.isValid || !isShadowComposingFallbackActive()) {
            return current
        }
        return romanizedShadowTracker.syntheticEditorContent() ?: current
    }

    /**
     * Sets the selection of the input editor to the specified [start] and [end] values. This method does nothing if
     * the input connection is not valid or if the input editor is raw.
     *
     * @param start The start of the selection (inclusive). May be any value ranging from -1 to positive infinity.
     * @param end The end of the selection (exclusive). May be any value ranging from -1 to positive infinity.
     *
     * @return True on success or if the selection is already at specified position, false otherwise.
     */
    fun setSelection(start: Int, end: Int): Boolean {
        nlpManager.dismissSmartPhraseUndo()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        lastGestureCommit = null
        romanizedShadowTracker.onReset()
        val selection = EditorRange.normalized(start, end)
        return super.setSelection(selection)
    }

    private fun shouldInsertAutoSpaceBefore(text: String): Boolean {
        if (!prefs.correction.autoSpacePunctuation.get() || text.isEmpty()) return false
        if (activeInfo.isRawInputEditor) return false
        if (activeState.keyVariation != KeyVariation.NORMAL) return false

        val punctuationRule = nlpManager.getActivePunctuationRule()
        val textBefore = activeContent.getTextBeforeCursor(1)
        return textBefore.isNotEmpty() && !textBefore.last().isWhitespace() &&
            punctuationRule.symbolsFollowingAutoSpace.contains(text.first())
    }

    private fun shouldInsertAutoSpaceAfter(text: String): Boolean {
        if (!prefs.correction.autoSpacePunctuation.get() || text.isEmpty()) return false
        if (activeInfo.isRawInputEditor) return false
        if (activeState.keyVariation != KeyVariation.NORMAL) return false

        val punctuationRule = nlpManager.getActivePunctuationRule()
        val content = activeContent
        val textBefore = content.getTextBeforeCursor(3).let { textBefore ->
            if (autoSpace.isActive && textBefore.isNotEmpty() && textBefore.last() == ' ') {
                textBefore.dropLast(1)
            } else {
                textBefore
            }
        }
        return textBefore.isNotEmpty() && !textBefore.last().isWhitespace() &&
            content.currentWordText.all { !it.isDigit() } &&
            punctuationRule.symbolsPrecedingAutoSpace.contains(text.first())
    }

    override fun commitChar(char: String): Boolean {
        nlpManager.onTextEdited()
        lastCommittedCandidate = null
        lastGestureCommit = null
        val isInsertAutoSpaceBeforeChar = shouldInsertAutoSpaceBefore(char)
        val isInsertAutoSpaceAfterChar = shouldInsertAutoSpaceAfter(char)
        val isDeletePreviousSpace = isInsertAutoSpaceAfterChar && autoSpace.isActive
        if (isInsertAutoSpaceAfterChar) {
            autoSpace.setActive()
        } else {
            autoSpace.setInactive()
        }
        val isPhantomSpaceActive = phantomSpace.determine(char)
        phantomSpace.setInactive()
        val useShadow = isShadowComposingFallbackActive()
        val committed = super.commitChar(
            char = char,
            deletePreviousSpace = isDeletePreviousSpace,
            insertSpaceBeforeChar = isInsertAutoSpaceBeforeChar || isPhantomSpaceActive,
            insertSpaceAfterChar = isInsertAutoSpaceAfterChar,
        )
        if (committed && useShadow) {
            romanizedShadowTracker.onTextCommitted(char)
            nlpManager.suggest(subtypeManager.activeSubtype, effectiveContentForNlp())
        }
        return committed
    }

    /**
     * Commits a separator/punctuation character immediately after an auto-committed candidate
     * while preserving [lastCommittedCandidate] so 1-tap Backspace can revert both.
     */
    fun commitCharPreservingRevert(char: String): Boolean {
        val prevUndo = lastCommittedCandidate
        val prevBefore = activeContent.textBeforeSelection
        val ok = commitChar(char)
        if (ok && prevUndo != null) {
            val afterBefore = activeContent.textBeforeSelection
            if (afterBefore.startsWith(prevBefore)) {
                val appended = afterBefore.substring(prevBefore.length)
                lastCommittedCandidate = prevUndo.copy(
                    trailingText = prevUndo.trailingText + appended,
                    expectedCursorEnd = activeContent.selection.end,
                )
            }
        }
        return ok
    }

    /**
     * Commits the given [text] to this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * This method overwrites any selected text and replaces it with given [text]. If there is no
     * text selected (selection is in cursor mode), then this method will insert the [text] after
     * the cursor, then set the cursor position to the first character after the inserted text.
     *
     * @param text The text to commit.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    override fun commitText(text: String): Boolean {
        nlpManager.onTextEdited()
        lastCommittedCandidate = null
        lastGestureCommit = null
        val isPhantomSpaceActive = phantomSpace.determine(text)
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val useShadow = isShadowComposingFallbackActive()
        val committed = if (isPhantomSpaceActive) {
            super.commitText("$SPACE$text")
        } else {
            super.commitText(text)
        }
        if (committed && useShadow) {
            romanizedShadowTracker.onTextCommitted(text)
            nlpManager.suggest(subtypeManager.activeSubtype, effectiveContentForNlp())
        }
        return committed
    }

    /**
     * Commits trailing text (such as a Space) immediately after an auto-committed candidate
     * while preserving [lastCommittedCandidate] so 1-tap Backspace can revert both.
     */
    fun commitTextPreservingRevert(text: String): Boolean {
        val prevUndo = lastCommittedCandidate
        val prevBefore = activeContent.textBeforeSelection
        val ok = commitText(text)
        if (ok && prevUndo != null) {
            val afterBefore = activeContent.textBeforeSelection
            if (afterBefore.startsWith(prevBefore)) {
                val appended = afterBefore.substring(prevBefore.length)
                lastCommittedCandidate = prevUndo.copy(
                    trailingText = prevUndo.trailingText + appended,
                    expectedCursorEnd = activeContent.selection.end,
                )
            }
        }
        return ok
    }

    /**
     * Completes the given [candidate] in the current composing region. Does nothing if the current
     * input editor is not rich or if the input connection is invalid.
     *
     * Current phantom space state is respected and a space char will be inserted accordingly.
     * Phantom space will be activated if the text is committed.
     *
     * @param candidate The candidate to complete in this editor.
     * @param isAutoCommitted True when triggered automatically on space/punctuation rather than tap.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun commitCompletion(candidate: SuggestionCandidate, isAutoCommitted: Boolean = false): Boolean {
        val text = candidate.text.toString()
        if (text.isEmpty()) return false
        nlpManager.onTextEdited()
        val content = activeContent
        if (!content.composing.isValid && isShadowComposingFallbackActive()) {
            val shadowToken = romanizedShadowTracker.currentToken
            if (shadowToken.isNotEmpty()) {
                lastGestureCommit = null
                lastCommittedCandidate = null
                phantomSpace.setInactive()
                val replaced = super.replaceViaShadowBuffer(shadowToken.length, text)
                if (replaced) {
                    romanizedShadowTracker.onCandidateCommitted(text, replacedLength = shadowToken.length)
                }
                return replaced
            }
        }
        if (activeInfo.isRawInputEditor) return false
        val rawTyped = if (content.composing.isValid) content.composingText else ""
        val activeGesture = lastGestureCommit
        val committed = if (content.composing.isValid) {
            lastGestureCommit = null
            phantomSpace.setActive(showComposingRegion = false, candidate = candidate)
            super.finalizeComposingText(text)
        } else if (activeGesture != null &&
            content.selection.isCursorMode &&
            content.selection.end == activeGesture.expectedCursorEnd &&
            content.textBeforeSelection.endsWith(activeGesture.committedText)
        ) {
            phantomSpace.setActive(showComposingRegion = false, candidate = candidate)
            replaceTextBeforeCursor(
                charsToDelete = activeGesture.committedText.length,
                replacement = text,
            ).also { replaced ->
                lastGestureCommit = if (replaced) {
                    activeGesture.copy(
                        committedText = text,
                        expectedCursorEnd = activeContent.selection.end,
                    )
                } else {
                    null
                }
                updateLastCommitPosition()
            }
        } else {
            lastGestureCommit = null
            val isPhantomSpaceActive = phantomSpace.determine(text)
            phantomSpace.setActive(showComposingRegion = false, candidate = candidate)
            if (isPhantomSpaceActive) {
                super.commitText("$SPACE$text")
            } else {
                super.commitText(text)
            }.also {
                // handled in finalizeComposingText if content.composing.isValid
                updateLastCommitPosition()
            }
        }
        lastCommittedCandidate = if (committed && rawTyped.isNotEmpty() && rawTyped != text) {
            LastCommittedCandidate(
                rawTypedText = rawTyped,
                committedText = text,
                trailingText = "",
                expectedCursorEnd = activeContent.selection.end,
                candidate = candidate,
                isAutoCommitted = isAutoCommitted,
            )
        } else {
            null
        }
        return committed
    }

    /**
     * Replaces the typed Smart Phrase shortcut [typed] immediately before the cursor with the
     * exact saved [text]. Verified against the CURRENT editor state so a stale suggestion row
     * can never eat unrelated text: returns `false` and changes nothing when it no longer matches.
     *
     * Adds no phantom space before or automatic space after, applies no case change, sets no
     * auto-commit undo chip, resets gesture state, and leaves no composing span on the tail.
     */
    fun commitSmartPhrase(typed: String, text: String): Boolean {
        val content = activeContent
        val useShadow = isShadowComposingFallbackActive()
        val target = SmartPhraseSuggestions.resolveCommitTarget(
            content = content,
            isRawInputEditor = activeInfo.isRawInputEditor,
            isShadowFallbackActive = useShadow,
            shadowToken = romanizedShadowTracker.currentToken,
            typed = typed,
            text = text,
        )
        return when (target) {
            SmartPhraseCommitTarget.Rejected -> false
            is SmartPhraseCommitTarget.ShadowBuffer -> {
                nlpManager.onTextEdited()
                autoSpace.setInactive()
                phantomSpace.setInactive()
                lastCommittedCandidate = null
                lastGestureCommit = null
                val replaced = super.replaceViaShadowBuffer(target.deleteLength, text)
                if (replaced) {
                    romanizedShadowTracker.onCandidateCommitted(text, replacedLength = target.deleteLength)
                    nlpManager.suggest(subtypeManager.activeSubtype, effectiveContentForNlp())
                }
                replaced
            }
            is SmartPhraseCommitTarget.RichEditor -> {
                nlpManager.onTextEdited()
                autoSpace.setInactive()
                phantomSpace.setInactive()
                lastCommittedCandidate = null
                lastGestureCommit = null
                val replaced = super.replaceTextBeforeCursor(
                    charsToDelete = target.deleteLength,
                    replacement = text,
                    markCommitted = true,
                )
                if (replaced) {
                    nlpManager.clearSuggestions()
                }
                replaced
            }
        }
    }

    /**
     * Inserts a saved Smart Phrase [text] verbatim at the cursor (replacing any active selection),
     * with no phantom space, no automatic space, no case change, no undo chip, and no composing
     * span on the inserted text. Used by the Smart Phrase panel on tap.
     */
    fun insertSmartPhrase(text: String): Boolean {
        if (text.isEmpty()) return false
        nlpManager.onTextEdited()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        lastGestureCommit = null
        val useShadow = isShadowComposingFallbackActive()
        val committed = super.commitTextInternal(text, markCommitted = true)
        if (committed && useShadow) {
            romanizedShadowTracker.onCandidateCommitted(text, replacedLength = 0)
            nlpManager.suggest(subtypeManager.activeSubtype, effectiveContentForNlp())
        }
        return committed
    }

    /**
     * Attempts a 1-tap revert of the most recently committed correction or transliteration
     * (including any immediately appended space/punctuation) back to the original typed text.
     *
     * @return The reverted [LastCommittedCandidate] if reverted, or null if no revert applied.
     */
    fun tryRevertLastCommittedCandidate(): LastCommittedCandidate? {
        val last = lastCommittedCandidate ?: return null
        lastCommittedCandidate = null
        val content = activeContent
        if (activeInfo.isRawInputEditor || content.selection.isSelectionMode) {
            return null
        }
        val expectedSuffix = last.committedText + last.trailingText
        if (expectedSuffix.isEmpty() || !content.textBeforeSelection.endsWith(expectedSuffix)) {
            return null
        }
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val reverted = replaceTextBeforeCursor(
            charsToDelete = expectedSuffix.length,
            replacement = last.rawTypedText,
        )
        return if (reverted) last else null
    }

    /**
     * Commit a word generated by a gesture.
     *
     * Ignores the current phantom space state and will insert a space depending on the character
     * before selection start. Phantom space will be activated if the text is committed.
     *
     * @param text The text to commit in this editor.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun commitGesture(text: String): Boolean {
        if (text.isEmpty() || activeInfo.isRawInputEditor) return false
        nlpManager.onTextEdited()
        lastCommittedCandidate = null
        val isPhantomSpaceActive = phantomSpace.determine(text, forceActive = true)
        phantomSpace.setActive(showComposingRegion = true)
        return if (isPhantomSpaceActive) {
            super.commitText("$SPACE$text")
        } else {
            super.commitText(text)
        }.also { committed ->
            lastGestureCommit = if (committed) {
                LastGestureCommit(
                    committedText = text,
                    leadingSpaceInserted = isPhantomSpaceActive,
                    expectedCursorEnd = activeContent.selection.end,
                )
            } else {
                null
            }
            updateLastCommitPosition()
        }
    }

    /**
     * Commits the given [ClipboardItem]. If the clip data is text (incl. HTML), it delegates to [commitText].
     * If the item has a content URI (and the EditText supports it), the item is committed as rich data.
     * This allows for committing (e.g) images.
     *
     * @param item The ClipboardItem to commit
     *
     * @return True on success, false if something went wrong.
     */
    fun commitClipboardItem(item: ClipboardItem?): Boolean {
        if (item == null) return false
        val mimeTypes = item.mimeTypes
        return when (item.type) {
            ItemType.TEXT -> {
                commitText(item.text.toString()).also {
                    updateLastCommitPosition()
                }
            }
            ItemType.IMAGE, ItemType.VIDEO -> {
                item.uri ?: return false
                val id = ContentUris.parseId(item.uri)
                val file = ClipboardFileStorage.getFileForId(appContext, id)
                if (!file.exists()) return false
                val inputContentInfo = InputContentInfoCompat(
                    item.uri,
                    ClipDescription("clipboard media file", mimeTypes.toTypedArray()),
                    null,
                )
                val ic = currentInputConnection() ?: return false
                ic.finishComposingText()
                val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
                InputConnectionCompat.commitContent(ic, activeInfo.base, inputContentInfo, flags, null)
            }
        }.also {
            if (prefs.clipboard.historyHideOnPaste.get()) {
                keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
            }
        }
    }

    /**
     * Replaces the currently selected text with [replacement], used by the Smartbar Selection
     * Actions bar (Style / Translate / Convert) after an explicit user tap.
     *
     * Safety: nothing is written unless the editor is a rich (non-raw) editor, a non-empty
     * selection is active, and the selected text still equals [expectedSelectedText]. This guards
     * against rewriting different text if the selection changed between preview and tap.
     * Auto-space and phantom-space are suppressed so the replacement is inserted verbatim.
     *
     * @return True if the replacement was committed, false otherwise.
     */
    fun replaceSelectedText(expectedSelectedText: String, replacement: String): Boolean {
        if (replacement.isEmpty() || activeInfo.isRawInputEditor) return false
        val content = activeContent
        if (!content.selection.isSelectionMode) return false
        if (expectedSelectedText.isEmpty() || content.selectedText != expectedSelectedText) return false
        nlpManager.onTextEdited()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        lastGestureCommit = null
        return super.commitText(replacement)
    }

    /**
     * The preferred sticker delivery format for the active editor (the first entry of
     * [stickerDeliveryPlan]), or `null` when the editor accepts no sticker format.
     */
    fun supportedStickerDeliveryFormat(
        preferAnimated: Boolean = true,
    ): dev.patrickgold.florisboard.ime.utilities.StickerDeliveryFormat? {
        return stickerDeliveryPlan(preferAnimated).firstOrNull()
    }

    /**
     * Sticker formats to try for the active editor, best first: a real WhatsApp sticker
     * (`image/webp.wasticker`) in WhatsApp chat boxes, then `image/gif` or `image/png`.
     * Empty when the editor accepts no sticker format.
     */
    fun stickerDeliveryPlan(
        preferAnimated: Boolean = true,
    ): List<dev.patrickgold.florisboard.ime.utilities.StickerDeliveryFormat> {
        val info = activeInfo.base
        return dev.patrickgold.florisboard.ime.utilities.NepaliStickerPacks.deliveryPlan(
            supportedMimeTypes = EditorInfoCompat.getContentMimeTypes(info),
            preferAnimated = preferAnimated,
            packageName = info.packageName,
        )
    }

    /**
     * Returns true when the active editor declares support for sticker image content
     * (`image/gif` or `image/png` via `commitContent`).
     */
    fun acceptsImageStickers(): Boolean {
        return supportedStickerDeliveryFormat(preferAnimated = true) != null
    }

    /**
     * Commits an offline generated sticker image (static PNG, animated GIF or a WhatsApp WebP
     * sticker) via [InputConnectionCompat.commitContent].
     *
     * Returns false gracefully when the active editor does not declare support for [mimeType]
     * or no input connection is attached.
     */
    fun commitStickerContent(
        uri: Uri,
        mimeType: String,
        description: String,
    ): Boolean {
        val supportedMimeTypes = EditorInfoCompat.getContentMimeTypes(activeInfo.base)
        if (!dev.patrickgold.florisboard.ime.utilities.NepaliStickerPacks.supportsMimeType(supportedMimeTypes, mimeType)) {
            return false
        }
        val ic = currentInputConnection() ?: return false
        val inputContentInfo = InputContentInfoCompat(
            uri,
            ClipDescription(description, arrayOf(mimeType)),
            null,
        )
        ic.finishComposingText()
        val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
        return InputConnectionCompat.commitContent(ic, activeInfo.base, inputContentInfo, flags, null)
    }

    /**
     * Executes a backward delete on this editor's text. If a text selection is active, all
     * characters inside this selection will be removed, else only the left-most character from
     * the cursor's position.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun deleteBackwards(unit: OperationUnit): Boolean {
        nlpManager.onTextEdited()
        val content = activeContent
        val gesture = lastGestureCommit
        if (unit == OperationUnit.CHARACTERS) {
            if (gesture != null &&
                prefs.glide.immediateBackspaceDeletesWord.get() &&
                content.selection.isCursorMode &&
                content.selection.end == gesture.expectedCursorEnd &&
                content.textBeforeSelection.endsWith(gesture.committedText)
            ) {
                val deleteLen = gesture.committedText.length + if (
                    gesture.leadingSpaceInserted &&
                    content.textBeforeSelection.endsWith("$SPACE${gesture.committedText}")
                ) {
                    1
                } else {
                    0
                }
                autoSpace.setInactive()
                phantomSpace.setInactive()
                lastCommittedCandidate = null
                lastGestureCommit = null
                return replaceTextBeforeCursor(charsToDelete = deleteLen, replacement = "")
            }
            if (phantomSpace.isActive && content.currentWord.isValid && prefs.glide.immediateBackspaceDeletesWord.get()) {
                lastGestureCommit = null
                return deleteBackwards(OperationUnit.WORDS)
            }
        }
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        lastGestureCommit = null
        val useShadow = isShadowComposingFallbackActive()
        return if (content.selection.isSelectionMode) {
            commitText("")
        } else {
            deleteAroundCursor(unit, OperationScope.BEFORE_CURSOR, n = 1)
        }.also { deleted ->
            if (deleted && useShadow) {
                romanizedShadowTracker.onBackspace(unit)
                nlpManager.suggest(subtypeManager.activeSubtype, effectiveContentForNlp())
            }
        }
    }

    /**
     * Executes a backward delete on this editor's text. If a text selection is active, all
     * characters inside this selection will be removed, else only the left-most character from
     * the cursor's position.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun deleteForwards(unit: OperationUnit): Boolean {
        nlpManager.onTextEdited()
        val content = activeContent
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        lastGestureCommit = null
        return if (content.selection.isSelectionMode) {
            commitText("")
        } else {
            deleteAroundCursor(unit, OperationScope.AFTER_CURSOR, n = 1)
        }
    }

    fun setSelectionSurrounding(n: Int, unit: OperationUnit, scope: OperationScope): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val content = activeContent
        val selection = content.selection
        val safeEditorBounds = content.safeEditorBounds
        if (selection.isNotValid) return false
        when (scope) {
            OperationScope.BEFORE_CURSOR -> {
                if (n <= 0) {
                    return setSelection(selection.end, selection.end)
                }
                val textToAnalyze = content.text.substring(0, content.localSelection.end)
                val length = when (unit) {
                    OperationUnit.CHARACTERS -> breakIterators.measureLastUCharsSync(textToAnalyze, n)
                    OperationUnit.WORDS -> breakIterators.measureLastUWordsSync(textToAnalyze, n)
                }
                return setSelection((selection.end - length).coerceAtLeast(safeEditorBounds.start), selection.end)
            }
            OperationScope.AFTER_CURSOR -> {
                if (n <= 0) {
                    return setSelection(selection.start, selection.start)
                }
                val textToAnalyze = content.text.substring(content.localSelection.start)
                val length = when (unit) {
                    OperationUnit.CHARACTERS -> breakIterators.measureUCharsSync(textToAnalyze, n)
                    OperationUnit.WORDS -> breakIterators.measureUWordsSync(textToAnalyze, n)
                }
                return setSelection(selection.start, (selection.start + length).coerceAtMost(safeEditorBounds.end))
            }
        }
    }

    /**
     * Performs a cut command on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardCut(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val text = activeContent.selectedText.ifBlank { currentInputConnection()?.getSelectedText(0) }
        if (text != null) {
            clipboardManager.addNewPlaintext(text.toString())
        } else {
            appContext.showShortToastSync("Failed to retrieve selected text requested to cut: Eiter selection state is invalid or an error occurred within the input connection.")
        }
        return deleteBackwards(OperationUnit.CHARACTERS)
    }

    /**
     * Performs a copy command on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardCopy(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val text = activeContent.selectedText.ifBlank { currentInputConnection()?.getSelectedText(0) }
        if (text != null) {
            clipboardManager.addNewPlaintext(text.toString())
        } else {
            appContext.showShortToastSync("Failed to retrieve selected text requested to copy: Eiter selection state is invalid or an error occurred within the input connection.")
        }
        val activeSelection = activeContent.selection
        return setSelection(activeSelection.end, activeSelection.end)
    }

    /**
     * Performs a paste command on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardPaste(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return commitClipboardItem(clipboardManager.primaryClip).also { result ->
            if (!result) {
                appContext.showShortToastSync("Failed to paste item.")
            }
        }
    }

    /**
     * Performs a select all on this editor instance and adjusts both the cursor position and
     * composing region, if any.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performClipboardSelectAll(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        val ic = currentInputConnection() ?: return false
        ic.finishComposingText()
        return if (activeInfo.isRawInputEditor) {
            sendDownUpKeyEvent(KeyEvent.KEYCODE_A, meta(ctrl = true))
        } else {
            ic.performContextMenuAction(android.R.id.selectAll)
        }
    }

    /**
     * Performs an enter key press on the current input editor.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performEnter(): Boolean {
        nlpManager.dismissSmartPhraseUndo()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        romanizedShadowTracker.onReset()
        return if (activeInfo.isRawInputEditor) {
            currentInputConnection()?.finishComposingText()
            sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER)
        } else {
            commitText("\n")
        }
    }

    /**
     * Performs a Shift+Enter (soft line break) key press, mirroring desktop word-processor
     * behavior (Microsoft Word, Google Docs, rich-text editors, and chat apps).
     *
     * Finishes any active composing span first, then dispatches a hardware-style
     * [KeyEvent.KEYCODE_ENTER] with Shift modifier state so word processors insert a soft
     * line break inside the current paragraph/list item and chat apps insert a newline
     * without triggering Send.
     */
    fun performShiftEnter(): Boolean {
        nlpManager.dismissSmartPhraseUndo()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        val ic = currentInputConnection() ?: return false
        ic.finishComposingText()
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER, meta(shift = true))
    }

    fun tryPerformEnterCommitRaw(): Boolean {
        return if (subtypeManager.activeSubtype.primaryLocale.language.startsWith("zh") && activeContent.composing.length > 0) {
            finalizeComposingText(activeContent.composingText)
        } else {
            false
        }
    }

    /**
     * Performs a given [action] on the current input editor.
     *
     * @param action The action to be performed on this editor instance.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performEnterAction(action: ImeOptions.Action): Boolean {
        nlpManager.dismissSmartPhraseUndo()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        romanizedShadowTracker.onReset()
        val ic = currentInputConnection() ?: return false
        ic.finishComposingText()
        return ic.performEditorAction(action.toInt())
    }

    /**
     * Undoes the last action.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performUndo(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_Z, meta(ctrl = true))
    }

    /**
     * Redoes the last Undo action.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun performRedo(): Boolean {
        autoSpace.setInactive()
        phantomSpace.setInactive()
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_Z, meta(ctrl = true, shift = true))
    }

    override fun reset() {
        super.reset()
        autoSpace.setInactive()
        phantomSpace.setInactive()
        lastCommittedCandidate = null
        romanizedShadowTracker.onReset()
        massSelection.reset()
    }

    private fun PhantomSpaceState.determine(text: String, forceActive: Boolean = false): Boolean {
         val content = activeContent
         val selection = content.selection
         if (!(isActive || forceActive) || selection.isNotValid || selection.start <= 0 || text.isEmpty()) return false
         val textBefore = content.getTextBeforeCursor(1)
         val punctuationRule = nlpManager.getActivePunctuationRule()
         if (!subtypeManager.activeSubtype.primaryLocale.supportsAutoSpace) return false;
         return textBefore.isNotEmpty() &&
             (punctuationRule.symbolsPrecedingPhantomSpace.contains(textBefore[textBefore.length - 1]) ||
                 textBefore[textBefore.length - 1].let {
                     it.isLetterOrDigit() ||
                         it.category == CharCategory.NON_SPACING_MARK ||
                         it.category == CharCategory.COMBINING_SPACING_MARK
                 }) &&
             (punctuationRule.symbolsFollowingPhantomSpace.contains(text[0]) || text[0].isLetterOrDigit())
    }

    class AutoSpaceState {
        companion object {
            private const val F_IS_ACTIVE = 0x1
            private const val F_STAY_ACTIVE_NEXT_UPDATE = 0x4
        }

        private val state = AtomicInteger(0)

        val isActive: Boolean
            get() = state.get() and F_IS_ACTIVE != 0

        val isInactive: Boolean
            get() = !isActive

        fun setActive(stayActiveNextUpdate: Boolean = true) {
            state.set(F_IS_ACTIVE or (if (stayActiveNextUpdate) F_STAY_ACTIVE_NEXT_UPDATE else 0))
        }

        fun setInactive() {
            state.set(0)
        }

        fun setInactiveFromUpdate() {
            state.updateAndGet { state ->
                if ((state and F_STAY_ACTIVE_NEXT_UPDATE) != 0) (state and F_STAY_ACTIVE_NEXT_UPDATE.inv()) else 0
            }
        }
    }

    class PhantomSpaceState {
        companion object {
            private const val F_IS_ACTIVE = 0x1
            private const val F_SHOW_COMPOSING_REGION = 0x2
            private const val F_STAY_ACTIVE_NEXT_UPDATE = 0x4
        }

        private val state = AtomicInteger(0)
        var candidateForRevert: SuggestionCandidate? = null
            private set

        val isActive: Boolean
            get() = state.get() and F_IS_ACTIVE != 0

        val isInactive: Boolean
            get() = !isActive

        val showComposingRegion: Boolean
            get() = state.get() and F_SHOW_COMPOSING_REGION != 0

        fun setActive(
            showComposingRegion: Boolean,
            stayActiveNextUpdate: Boolean = true,
            candidate: SuggestionCandidate? = null,
        ) {
            state.set(
                F_IS_ACTIVE
                    or (if (showComposingRegion) F_SHOW_COMPOSING_REGION else 0)
                    or (if (stayActiveNextUpdate) F_STAY_ACTIVE_NEXT_UPDATE else 0)
            )
            candidateForRevert = candidate
        }

        fun setInactive() {
            state.set(0)
            candidateForRevert = null
        }

        fun setInactiveFromUpdate() {
            val prevStateValue = state.getAndUpdate { state ->
                if ((state and F_STAY_ACTIVE_NEXT_UPDATE) != 0) (state and F_STAY_ACTIVE_NEXT_UPDATE.inv()) else 0
            }
            if ((prevStateValue and F_STAY_ACTIVE_NEXT_UPDATE) == 0) {
                candidateForRevert = null
            }
        }
    }

    inner class MassSelectionState {
        private val state = AtomicInteger(0)

        val isActive: Boolean
            get() = state.get() > 0

        val isInactive: Boolean
            get() = !isActive

        fun begin() {
            state.incrementAndGet()
        }

        fun end() {
            if (state.decrementAndGet() == 0) {
                // We need to emulate a selection update to update the content if mass selection has ended
                handleSelectionUpdate(EditorRange.Unspecified, activeContent.selection, EditorRange.Unspecified)
            }
        }

        fun reset() {
            state.set(0)
        }
    }
}

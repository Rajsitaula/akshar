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

package dev.patrickgold.florisboard.ime.editor

/**
 * The editor states Akshar expects after its own edits, oldest first, until the editor confirms
 * them with a selection update.
 *
 * Many editors never report a composing span, although they accept one. Their updates are matched
 * by the selection alone. As soon as an editor has reported a span in the current field, a
 * missing span means that something else changed the text, and the text is read again.
 */
internal class ExpectedContentQueue {
    companion object {
        private const val MAX_PENDING = 64

        /** Text windows of at least this length are compared by their end only. */
        private const val COMPARED_WINDOW = 128
    }

    private val lock = Any()
    private val list = ArrayDeque<EditorContent>()

    /** The state after the last own edit, also when the editor has confirmed it already. */
    private var last: EditorContent? = null

    /** `true` once the editor of this field has reported a composing span. */
    @Volatile
    var editorReportsSpans: Boolean = false
        private set

    /**
     * Returns the expected state that an update with [selection] and [composing] confirms and
     * forgets it and everything older. Returns `null` and changes nothing when there is none.
     *
     * @param sendsSpan whether Akshar attaches composing spans in this field.
     * @param minTextLength shortest text window that may still be used without reading the editor.
     */
    fun confirm(
        selection: EditorRange,
        composing: EditorRange,
        sendsSpan: Boolean,
        minTextLength: Int,
    ): EditorContent? = synchronized(lock) {
        if (composing.isValid) editorReportsSpans = true
        val index = list.indexOfFirst { expected ->
            val expectedSpan = if (sendsSpan) expected.composing else EditorRange.Unspecified
            val spanMatches = expectedSpan == composing || (composing.isNotValid && !editorReportsSpans)
            expected.selection == selection && spanMatches &&
                expected.textBeforeSelection.length >= minTextLength.coerceAtMost(expected.selection.start)
        }
        if (index < 0) return@synchronized null
        repeat(index) { list.removeFirst() }
        list.removeFirst()
    }

    /**
     * The state after the last own edit if [textBeforeCursor], the text the editor holds right now,
     * is the text of that state. An update that matches nothing is then only an outdated or
     * intermediate report: its position is wrong, and what was typed since must not be lost.
     */
    fun lastIfTextIs(textBeforeCursor: CharSequence): EditorContent? {
        val state = synchronized(lock) { last } ?: return null
        val expected = state.textBeforeSelection
        val isSame = if (minOf(expected.length, textBeforeCursor.length) < COMPARED_WINDOW) {
            expected.contentEquals(textBeforeCursor)
        } else {
            expected.takeLast(COMPARED_WINDOW).contentEquals(textBeforeCursor.takeLast(COMPARED_WINDOW))
        }
        return state.takeIf { isSame && it.selection.isCursorMode }
    }

    fun isEmpty(): Boolean = synchronized(lock) { list.isEmpty() }

    fun push(item: EditorContent) = synchronized(lock) {
        if (list.size >= MAX_PENDING) list.removeFirst()
        list.addLast(item)
        last = item
    }

    fun peekNewestOrNull(): EditorContent? = synchronized(lock) { list.lastOrNull() }

    fun clear() = synchronized(lock) {
        list.clear()
        last = null
    }

    /** Another field: nothing is pending and nothing is known about its editor. */
    fun reset() = synchronized(lock) {
        clear()
        editorReportsSpans = false
    }
}

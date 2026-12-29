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

import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import java.lang.reflect.Proxy

/** How a simulated editor treats and reports composing spans. */
enum class SpanBehaviour {
    /** Like a plain text field. */
    REPORTS,

    /** Applies the spans but always reports "no span". */
    HIDES,

    /** Accepts the calls and does nothing with them. */
    IGNORES,
}

/**
 * A text editor on the other side of an [InputConnection], with only the behaviour that matters for
 * typing: text, cursor, composing span and the selection updates it owes the keyboard.
 *
 * @param honoursBatches `false`: every single call is reported, as some web views do.
 */
class SimulatedEditor(
    private val spans: SpanBehaviour = SpanBehaviour.REPORTS,
    private val honoursBatches: Boolean = true,
) {
    data class Update(val old: EditorRange, val new: EditorRange, val composing: EditorRange)

    val text = StringBuilder()
    var selection = EditorRange.cursor(0)
        private set
    private var span = EditorRange.Unspecified
    private var batchDepth = 0
    private var reported = Update(selection, selection, EditorRange.Unspecified)

    /** Updates the keyboard has not received yet, oldest first. */
    val updates = ArrayDeque<Update>()

    val connection: InputConnection = Proxy.newProxyInstance(
        InputConnection::class.java.classLoader,
        arrayOf(InputConnection::class.java),
    ) { _, method, args -> call(method.name, args ?: emptyArray()) } as InputConnection

    /** The user taps somewhere else in the text. */
    fun tapAt(position: Int) {
        selection = EditorRange.cursor(position)
        span = EditorRange.Unspecified
        report()
    }

    fun select(start: Int, end: Int) {
        selection = EditorRange(start, end)
        span = EditorRange.Unspecified
        report()
    }

    private fun call(name: String, args: Array<Any?>): Any? {
        val result: Any? = when (name) {
            "beginBatchEdit" -> true.also { batchDepth++ }
            "endBatchEdit" -> true.also { batchDepth-- }
            "getTextBeforeCursor" -> return text.substring(0, selection.start).takeLast(args[0] as Int)
            "getTextAfterCursor" -> return text.substring(selection.end).take(args[0] as Int)
            "getSelectedText" -> return text.substring(selection.start, selection.end).ifEmpty { null }
            "requestCursorUpdates" -> return true
            "finishComposingText" -> true.also { span = EditorRange.Unspecified }
            "setComposingRegion" -> true.also {
                if (spans != SpanBehaviour.IGNORES) span = EditorRange(args[0] as Int, args[1] as Int)
            }
            "setComposingText" -> true.also {
                val start = write(args[0].toString())
                if (spans != SpanBehaviour.IGNORES) span = EditorRange(start, selection.end)
            }
            "commitText" -> true.also {
                write(args[0].toString())
                span = EditorRange.Unspecified
            }
            "deleteSurroundingText" -> true.also {
                val start = (selection.start - args[0] as Int).coerceAtLeast(0)
                text.delete(selection.end, (selection.end + args[1] as Int).coerceAtMost(text.length))
                text.delete(start, selection.start)
                selection = EditorRange.cursor(start)
            }
            "setSelection" -> true.also { selection = EditorRange(args[0] as Int, args[1] as Int) }
            "sendKeyEvent" -> true.also {
                val event = args[0] as KeyEvent
                val isDelete = event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DEL
                if (isDelete && selection.end > 0) {
                    text.deleteCharAt(selection.end - 1)
                    selection = EditorRange.cursor(selection.end - 1)
                }
            }
            "toString" -> return "SimulatedEditor($text)"
            else -> error("Not simulated: $name")
        }
        if (batchDepth == 0 || !honoursBatches) report()
        return result
    }

    /** Replaces the span, or else the selection, and returns where the new text starts. */
    private fun write(newText: String): Int {
        val target = if (span.isValid) span else selection
        text.replace(target.start, target.end, newText)
        selection = EditorRange.cursor(target.start + newText.length)
        return target.start
    }

    private fun report() {
        val composing = if (spans == SpanBehaviour.REPORTS) span else EditorRange.Unspecified
        if (reported.new == selection && reported.composing == composing) return
        reported = Update(reported.new, selection, composing)
        updates.addLast(reported)
    }
}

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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

/**
 * The one place that decides whether a late answer of the neural model may still replace the
 * candidate row on screen.
 *
 * The model answers after the rule-based row is shown, so its answer can arrive when the row it
 * was computed for is no longer the user's business. The answer is dropped, and the row left
 * exactly as it is, in each of these cases:
 *
 * - **Newer input.** A key was pressed or deleted after the request: [begin] was called again.
 * - **Committed text.** The word was committed with Space, Enter or punctuation, the cursor
 *   moved, the field changed or the row was cleared: [wordEnded].
 * - **A manually selected candidate.** The user picked from the row, or a row was put on screen
 *   by something else (glide typing): [rowUsed].
 *
 * A ticket is valid only while it is the newest one and none of the above happened since it was
 * handed out. [replaceIfCurrent] checks and replaces under one lock, so a row cannot be replaced
 * after [wordEnded] or [rowUsed] has returned.
 *
 * The answer of the model never touches the text of the editor: it can only replace the row.
 */
class NeuralRowGuard {
    private val lock = Any()
    private var serial = 0L
    private var open = false
    private var dropped = 0L
    private var replaced = 0L

    /** New input for which a row is being built. Every earlier ticket becomes invalid. */
    fun begin(): Long = synchronized(lock) {
        open = true
        ++serial
    }

    /** The composing word is gone: committed, cleared, cursor moved or field changed. */
    fun wordEnded() = close()

    /** The row was picked from, or was replaced by a row that is not the model's business. */
    fun rowUsed() = close()

    private fun close() {
        synchronized(lock) {
            open = false
            ++serial
        }
    }

    fun isCurrent(ticket: Long): Boolean = synchronized(lock) { open && ticket == serial }

    /**
     * Runs [replace] if [ticket] is still valid and returns whether it did. [replace] must only
     * swap the row: it runs under the lock of this guard.
     */
    fun replaceIfCurrent(ticket: Long, replace: () -> Unit): Boolean = synchronized(lock) {
        if (open && ticket == serial) {
            replace()
            replaced++
            true
        } else {
            dropped++
            false
        }
    }

    /** Late answers that were dropped, for the diagnostics and the tests. */
    fun droppedCount(): Long = synchronized(lock) { dropped }

    fun replacedCount(): Long = synchronized(lock) { replaced }
}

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

package dev.patrickgold.florisboard.ime.nlp

/**
 * Remembers the one word the user has just turned back from a committed candidate into the typed
 * letters, with the candidate of type [T] that was turned back.
 *
 * Backspace after a committed word brings the typed letters back for two different reasons, and
 * only what follows tells them apart:
 *
 * - The user commits the letters as they are. That is a rejection: the letters stay, and
 *   [takeRejection] hands out the rejected candidate once, for learning.
 * - The user edits the letters. That is a correction of the typing and no rejection: [onTextEdited]
 *   forgets the word, and the edited or retyped word is converted as usual.
 *
 * Without a candidate the letters are only kept: the rejection was recorded already.
 *
 * The memory belongs to a position in the text, not to a spelling: the same letters typed
 * elsewhere are not affected. It is cleared by the edit itself and never by an asynchronous
 * suggestion request, which can still be about older text.
 */
class RevertedWordGuard<T : Any> {
    private data class Reverted<T>(val word: String, val start: Int, val candidate: T?)

    private var reverted: Reverted<T>? = null

    @Synchronized
    fun onReverted(word: String, start: Int, candidate: T?) {
        reverted = if (word.isEmpty()) null else Reverted(word, start, candidate)
    }

    @Synchronized
    fun onTextEdited() {
        reverted = null
    }

    /** `true` when the word at [start] has to stay as typed. */
    @Synchronized
    fun isKept(word: String, start: Int): Boolean = reverted?.let { it.word == word && it.start == start } == true

    /** The rejected candidate of the word that [isKept], once. */
    @Synchronized
    fun takeRejection(): T? {
        val candidate = reverted?.candidate
        reverted = reverted?.copy(candidate = null)
        return candidate
    }
}

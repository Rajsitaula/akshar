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

import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import org.akshar.linguistics.NepaliTypingContext

/** Pure rules that find the Romanized word at the cursor and the words before it. */
internal object RomanizedWordBoundary {
    /**
     * The Romanized word that ends at the end of [textBeforeSelection].
     *
     * Directly after a commit, at [localLastCommitPosition], there is no such word: a Latin word the
     * user picked stays as it is. Once letters are added to that word, all of it is one word again.
     */
    fun composingRange(textBeforeSelection: CharSequence, localLastCommitPosition: Int): EditorRange {
        val end = textBeforeSelection.length
        val floor = localLastCommitPosition.coerceIn(0, end)
        var start = end
        while (start > floor && AksharInputPolicy.isRomanizedTokenChar(textBeforeSelection[start - 1])) start--
        if (start == end) return EditorRange.Unspecified
        if (start == floor && textBeforeSelection[floor].isLetterOrDigit()) {
            while (start > 0 && AksharInputPolicy.isRomanizedTokenChar(textBeforeSelection[start - 1])) start--
        }
        return EditorRange(start, end)
    }

    /**
     * The two words before the word [composing] that ends [textBeforeSelection]. Devanagari letters
     * directly before it are the rest of a partly deleted word: they belong to the word being
     * typed and are not the word before it.
     */
    fun previousTwoWords(textBeforeSelection: String, composing: String): Pair<String?, String?> {
        val before = textBeforeSelection.removeSuffix(composing)
        if (composing.isEmpty() || before.isEmpty() || !AksharInputPolicy.isDevanagariWordChar(before.last())) {
            return NepaliTypingContext.previousTwoWords(textBeforeSelection, composing)
        }
        return NepaliTypingContext.previousTwoWords(before.dropLastWhile { AksharInputPolicy.isDevanagariWordChar(it) })
    }
}

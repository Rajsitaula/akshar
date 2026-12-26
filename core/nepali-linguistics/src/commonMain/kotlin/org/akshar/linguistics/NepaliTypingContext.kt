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

package org.akshar.linguistics

/**
 * The words before the cursor that give a typed word its context. Shared by the Android keyboard
 * and the website, so both ask the engine the same question for the same text.
 */
object NepaliTypingContext {
    private val BREAKS = charArrayOf(' ', '\n', '\t', '.', '\u0964', '\u0965', ',', '?', '!')
    private val SENTENCE_BREAKS = charArrayOf('.', '\u0964', '\u0965', '?', '!', '\n')

    /**
     * The word before the one being typed and the word before that, or `null` where there is none.
     * Context stops at punctuation: directly after a mark there is no previous word.
     *
     * @param textBeforeCursor text before the cursor, including [composing].
     * @param composing the word being typed, or `""` when it is not part of [textBeforeCursor].
     */
    fun previousTwoWords(textBeforeCursor: String, composing: String = ""): Pair<String?, String?> {
        val prefix = textBeforeCursor.removeSuffix(composing).trimEnd()
        if (prefix.isEmpty()) return null to null
        val lastBreak = prefix.lastIndexOfAny(BREAKS)
        val previous = prefix.substring(lastBreak + 1).takeIf { it.isNotBlank() }
        if (previous == null || lastBreak <= 0) return previous to null
        if (prefix[lastBreak] in SENTENCE_BREAKS) return previous to null
        val before = prefix.substring(0, lastBreak).trimEnd()
        if (before.isEmpty()) return previous to null
        val beforePrevious = before.substring(before.lastIndexOfAny(BREAKS) + 1).takeIf { it.isNotBlank() }
        return previous to beforePrevious
    }
}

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
 * Transliterates running Romanized text word by word, the way the keyboard does when every word is
 * followed by a space: each word is asked for with the two words before it as context, and the
 * candidate that Space would commit is taken. Whitespace, punctuation, web addresses, e-mail
 * addresses, handles, version numbers and Devanagari text are kept as they are.
 */
class RomanizedSentenceTransliterator(private val words: RomanizedNepaliTransliterator) {

    /**
     * @property raw the piece of the input; the pieces joined give the input back.
     * @property isWord `false` for whitespace and punctuation, which have no candidates.
     * @property selected what stands in the output for [raw].
     */
    data class Token(
        val raw: String,
        val isWord: Boolean,
        val selected: String,
        val candidates: List<TransliterationCandidate>,
    )

    data class Result(val output: String, val tokens: List<Token>)

    /**
     * @param choices text to use for a piece in place of the engine's own choice, by index in
     *   [Result.tokens]. A choice is also the context of the words after it.
     */
    fun transliterate(input: String, choices: Map<Int, String> = emptyMap(), maxCandidates: Int = 5): Result {
        val output = StringBuilder(input.length)
        val tokens = TOKEN.findAll(input).mapIndexed { index, match ->
            val raw = match.value
            val token = if (SEPARATOR.matches(raw)) {
                Token(raw, isWord = false, selected = raw, candidates = emptyList())
            } else {
                val (previous, beforePrevious) = NepaliTypingContext.previousTwoWords(output.toString())
                val candidates = words.transliterate(
                    romanizedWord = raw,
                    previousNepaliWord = previous,
                    maxCandidates = maxCandidates,
                    previousPreviousNepaliWord = beforePrevious,
                )
                val selected = choices[index] ?: candidates.firstOrNull { it.isAutoCommit }?.text ?: raw
                Token(raw, isWord = true, selected = selected, candidates = candidates)
            }
            output.append(token.selected)
            token
        }.toList()
        return Result(output.toString(), tokens)
    }

    private companion object {
        /** The whitespace of JavaScript's `\s`, written out: the JVM's `\s` is ASCII only. */
        const val SPACE = " \t\n\r\u000B\u000C\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF"

        /** Punctuation that ends a word. */
        const val MARK = ".,!?;:()\"'\u0964"

        /** Up to closing punctuation at the end of a piece, which does not belong to an address. */
        const val ADDRESS_END = "(?=[.,!?;:)\\]\"']*(?:[$SPACE]|$))"

        val SEPARATOR = Regex("[$SPACE]+|[$MARK]+")

        val TOKEN = Regex(
            listOf(
                "[$SPACE]+",
                "https?://[^$SPACE\"'<>]+?$ADDRESS_END",
                "www\\.[^$SPACE\"'<>]+?$ADDRESS_END",
                "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}",
                "[@#][A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*",
                "v?[0-9]+(?:\\.[0-9]+)+(?:-[A-Za-z0-9.-]+)?",
                "[0-9]+:[0-9]+",
                "[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+(?:/[^$SPACE\"'<>]*?)?$ADDRESS_END",
                "[^$SPACE$MARK]+",
                "[$MARK]+",
            ).joinToString("|"),
        )
    }
}

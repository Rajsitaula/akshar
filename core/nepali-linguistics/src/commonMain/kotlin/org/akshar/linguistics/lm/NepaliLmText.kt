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

package org.akshar.linguistics.lm

import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.DevanagariTextNormalizer

/**
 * Turns running text into the words a [NepaliLanguageModel] was trained on. This is the runtime
 * twin of `tools/lm/lmtext.py`; the two are tested against each other.
 *
 * Rules, in order:
 * 1. A sentence ends at danda, double danda, `?`, `!`, `|` and at a line break. A Latin full stop
 *    does not end a sentence (abbreviations and decimal numbers use it).
 * 2. Tokens are maximal runs of one class. Everything else (punctuation, symbols, spaces, hyphens,
 *    other scripts) separates tokens and is dropped.
 *    - Devanagari word: U+0900..U+0963 and U+0971..U+097F plus ZWJ and ZWNJ.
 *    - Number: ASCII or Devanagari digits with single `. , : / -` between digit groups.
 *    - Foreign word: Latin letters (ASCII and U+00C0..U+024F) with `'` between letter groups.
 * 3. A Devanagari token is repaired by [DevanagariTextNormalizer.normalizeWord]. A token longer
 *    than [MAX_WORD_CHARS] or without a base letter becomes [UNKNOWN_TOKEN].
 * 4. A number becomes [NUMBER_TOKEN], a foreign word [FOREIGN_TOKEN]; a run of the same class
 *    token is written once.
 *
 * No spelling is changed and no dictionary is consulted. The text is expected in Unicode NFC,
 * which is what Android editors deliver; for Devanagari the normaliser of step 3 already applies
 * the NFC rules.
 */
object NepaliLmText {
    const val UNKNOWN_TOKEN: String = "<unk>"
    const val NUMBER_TOKEN: String = "<num>"
    const val FOREIGN_TOKEN: String = "<foreign>"
    const val MAX_WORD_CHARS: Int = 32

    /** The tokens of every sentence of [text]; sentences without tokens are left out. */
    fun sentences(text: CharSequence): List<List<String>> {
        val out = ArrayList<List<String>>()
        var current = ArrayList<String>()
        scan(text) { token ->
            if (token == null) {
                if (current.isNotEmpty()) {
                    out.add(current)
                    current = ArrayList()
                }
            } else {
                current.add(token)
            }
        }
        if (current.isNotEmpty()) out.add(current)
        return out
    }

    /** The tokens of [text] as one sequence, sentence ends ignored. */
    fun tokenize(text: CharSequence): List<String> {
        val out = ArrayList<String>()
        scan(text) { token -> if (token != null) out.add(token) }
        return out
    }

    /**
     * The tokens of the sentence that is being written at the end of [textBeforeCursor]: the
     * history for predicting the next word. Empty when the text ends with a sentence end.
     */
    fun contextTokens(textBeforeCursor: CharSequence): List<String> {
        var current = ArrayList<String>()
        scan(textBeforeCursor) { token ->
            if (token == null) current = ArrayList() else current.add(token)
        }
        return current
    }

    /** The key a model stores for [word]: the word without ZWJ and ZWNJ. */
    fun wordKey(word: CharSequence): String {
        var joiners = 0
        for (i in 0 until word.length) if (DevanagariScript.isJoiner(word[i])) joiners++
        if (joiners == 0) return word.toString()
        val out = StringBuilder(word.length - joiners)
        for (i in 0 until word.length) if (!DevanagariScript.isJoiner(word[i])) out.append(word[i])
        return out.toString()
    }

    /** Repairs one Devanagari token; [UNKNOWN_TOKEN] when the result cannot be a model word. */
    fun normalizeToken(raw: String): String {
        val word = DevanagariTextNormalizer.normalizeWord(raw)
        return if (isModelWord(word)) word else UNKNOWN_TOKEN
    }

    /** `true` for a normalised token that may be a vocabulary word. */
    fun isModelWord(word: CharSequence): Boolean {
        if (word.isEmpty() || word.length > MAX_WORD_CHARS) return false
        var hasBase = false
        for (i in 0 until word.length) {
            val c = word[i]
            if (DevanagariScript.isJoiner(c)) continue
            if (!isWordLetter(c)) return false
            if (DevanagariScript.isConsonant(c) || DevanagariScript.isIndependentVowel(c) || c == DevanagariScript.OM) {
                hasBase = true
            }
        }
        return hasBase
    }

    /** The state after the words of [tokens], starting at the sentence start. */
    fun stateAfter(model: NepaliLanguageModel, tokens: List<String>): Long {
        var state = model.startState
        for (token in tokens) state = model.nextState(state, model.wordId(token))
        return state
    }

    internal fun isDigit(c: Char): Boolean = c in '0'..'9' || c in '\u0966'..'\u096F'

    internal fun isNumberSeparator(c: Char): Boolean = c == '.' || c == ',' || c == ':' || c == '/' || c == '-'

    internal fun isForeignLetter(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || (c in '\u00C0'..'\u024F' && c != '\u00D7' && c != '\u00F7')

    private fun isWordLetter(c: Char): Boolean = c in '\u0900'..'\u0963' || c in '\u0971'..'\u097F'

    private fun isWordChar(c: Char): Boolean = isWordLetter(c) || DevanagariScript.isJoiner(c)

    private fun isSentenceEnd(c: Char): Boolean =
        c == DevanagariScript.DANDA || c == DevanagariScript.DOUBLE_DANDA || c == '?' || c == '!' || c == '|' ||
            c == '\n' || c == '\r'

    /** Calls [emit] with every token and with null at every sentence end. */
    private inline fun scan(text: CharSequence, emit: (String?) -> Unit) {
        val n = text.length
        var i = 0
        var last: String? = null
        while (i < n) {
            val c = text[i]
            when {
                isSentenceEnd(c) -> {
                    emit(null)
                    last = null
                    i++
                }

                isWordChar(c) -> {
                    var j = i + 1
                    var letters = if (isWordLetter(c)) 1 else 0
                    while (j < n && isWordChar(text[j])) {
                        if (isWordLetter(text[j])) letters++
                        j++
                    }
                    if (letters > 0) {
                        val token = normalizeToken(text.subSequence(i, j).toString())
                        emit(token)
                        last = token
                    }
                    i = j
                }

                isDigit(c) -> {
                    var j = i + 1
                    while (j < n) {
                        if (isDigit(text[j])) {
                            j++
                        } else if (isNumberSeparator(text[j]) && j + 1 < n && isDigit(text[j + 1])) {
                            j += 2
                        } else {
                            break
                        }
                    }
                    if (last !== NUMBER_TOKEN) emit(NUMBER_TOKEN)
                    last = NUMBER_TOKEN
                    i = j
                }

                isForeignLetter(c) -> {
                    var j = i + 1
                    while (j < n) {
                        if (isForeignLetter(text[j])) {
                            j++
                        } else if (text[j] == '\'' && j + 1 < n && isForeignLetter(text[j + 1])) {
                            j += 2
                        } else {
                            break
                        }
                    }
                    if (last !== FOREIGN_TOKEN) emit(FOREIGN_TOKEN)
                    last = FOREIGN_TOKEN
                    i = j
                }

                else -> i++
            }
        }
    }
}

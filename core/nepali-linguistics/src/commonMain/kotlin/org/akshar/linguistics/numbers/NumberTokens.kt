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

package org.akshar.linguistics.numbers

import org.akshar.linguistics.numbers.NepaliNumberMarkers.Marker
import org.akshar.linguistics.numbers.NepaliNumberWords.Word

/**
 * The tokens of one text, made in a single pass: Devanagari words, written numbers, Latin words and the few
 * signs that belong to a number. Everything else is a gap. Number-word and marker lookups are done on demand
 * and remembered for the life of this object, which is one call of the engine.
 */
internal class NumberTokens(val text: String) {

    var count: Int = 0
        private set
    private var starts = IntArray(16)
    private var ends = IntArray(16)
    private var types = ByteArray(16)
    private var gaps = ByteArray(16)

    private var words: Array<Word?> = emptyArray()
    private var markers: Array<Marker?> = emptyArray()
    private var stemEnds: IntArray = IntArray(0)
    private var markerStemEnds: IntArray = IntArray(0)
    private var looked: ByteArray = ByteArray(0)

    init {
        scan()
        words = arrayOfNulls(count)
        markers = arrayOfNulls(count)
        stemEnds = IntArray(count)
        markerStemEnds = IntArray(count)
        looked = ByteArray(count)
    }

    fun start(i: Int): Int = starts[i]
    fun end(i: Int): Int = ends[i]
    fun type(i: Int): Int = types[i].toInt()

    /** What stands between token `i - 1` and token [i]: one of the `GAP_` values. */
    fun gap(i: Int): Int = gaps[i].toInt()

    fun string(i: Int): String = text.substring(starts[i], ends[i])

    /** `true` when token [i] follows token `i - 1` after spaces only. */
    fun joined(i: Int): Boolean = i in 1 until count && gaps[i].toInt() == GAP_SPACE

    /** The number word of token [i], with a postposition removed when needed, or `null`. */
    fun word(i: Int): Word? {
        if (i < 0 || i >= count) return null
        lookUp(i)
        return words[i]
    }

    /** The marker of token [i], with a postposition removed when needed, or `null`. */
    fun marker(i: Int): Marker? {
        if (i < 0 || i >= count) return null
        lookUp(i)
        return markers[i]
    }

    /** Where the number word of token [i] ends and its postposition starts; the token end without one. */
    fun stemEnd(i: Int): Int = stemEnds[i]

    fun markerStemEnd(i: Int): Int = markerStemEnds[i]

    /** `true` when the number word of token [i] carries a postposition. */
    fun hasSuffix(i: Int): Boolean = stemEnds[i] < ends[i]

    private fun lookUp(i: Int) {
        if (looked[i].toInt() != 0) return
        looked[i] = 1
        stemEnds[i] = ends[i]
        markerStemEnds[i] = ends[i]
        val type = types[i].toInt()
        if (type == TYPE_LATIN) {
            markers[i] = NepaliNumberMarkers.lookup(string(i))
            return
        }
        if (type != TYPE_WORD) return
        val token = string(i)
        words[i] = NepaliNumberWords.lookup(token)
        markers[i] = NepaliNumberMarkers.lookup(token)
        if (words[i] != null && markers[i] != null) return
        if (token in NepaliNumberMarkers.SUFFIX_COLLISIONS) return
        for (suffix in NepaliNumberMarkers.SUFFIXES) {
            if (token.length <= suffix.length || !token.endsWith(suffix)) continue
            val stem = token.substring(0, token.length - suffix.length)
            if (words[i] == null) {
                val word = NepaliNumberWords.lookup(stem)
                if (word != null) {
                    words[i] = word
                    stemEnds[i] = ends[i] - suffix.length
                }
            }
            if (markers[i] == null) {
                val marker = NepaliNumberMarkers.lookup(stem)
                if (marker != null) {
                    markers[i] = marker
                    markerStemEnds[i] = ends[i] - suffix.length
                }
            }
            if (words[i] != null || markers[i] != null) return
        }
    }

    private fun add(start: Int, end: Int, type: Int, gap: Int) {
        if (count == starts.size) {
            val size = count * 2
            starts = starts.copyOf(size)
            ends = ends.copyOf(size)
            types = types.copyOf(size)
            gaps = gaps.copyOf(size)
        }
        starts[count] = start
        ends[count] = end
        types[count] = type.toByte()
        gaps[count] = gap.toByte()
        count++
    }

    private fun scan() {
        val n = text.length
        var i = 0
        var gap = GAP_OTHER
        while (i < n) {
            val c = text[i]
            val start = i
            when {
                isWordChar(c) -> {
                    i++
                    while (i < n && (isWordChar(text[i]) || text[i] == '\u200D' || text[i] == '\u200C')) i++
                    add(start, i, TYPE_WORD, gap)
                }
                NepaliDigits.isDigit(c) -> {
                    i++
                    while (i < n) {
                        val d = text[i]
                        if (NepaliDigits.isDigit(d)) {
                            i++
                        } else if (isLiteralJoiner(d) && i + 1 < n && NepaliDigits.isDigit(text[i + 1])) {
                            i += 2
                        } else {
                            break
                        }
                    }
                    add(start, i, TYPE_LITERAL, gap)
                }
                (c in 'a'..'z') || (c in 'A'..'Z') -> {
                    i++
                    while (i < n && ((text[i] in 'a'..'z') || (text[i] in 'A'..'Z'))) i++
                    add(start, i, TYPE_LATIN, gap)
                }
                c == '%' || c == '$' || c == '+' || c == '\u20AC' || c == '\u00A3' || c == '\u2212' -> {
                    i++
                    add(start, i, TYPE_SIGN, gap)
                }
                else -> {
                    // A gap character. Spaces keep neighbours joined; one full stop is remembered for `रु.`.
                    val space = c == ' ' || c == '\u00A0' || c == '\t'
                    gap = when (gap) {
                        GAP_NONE -> if (space) GAP_SPACE else if (c == '.') GAP_DOT else GAP_OTHER
                        GAP_SPACE -> if (space) GAP_SPACE else GAP_OTHER
                        GAP_DOT -> if (space) GAP_DOT else GAP_OTHER
                        else -> GAP_OTHER
                    }
                    i++
                    continue
                }
            }
            gap = GAP_NONE
        }
    }

    private fun isWordChar(c: Char): Boolean =
        c in '\u0900'..'\u097F' && c != '\u0964' && c != '\u0965' && c !in '\u0966'..'\u0970'

    private fun isLiteralJoiner(c: Char): Boolean = c == ',' || c == '.' || c == ':' || c == '/' || c == '-'

    companion object {
        const val TYPE_WORD = 1
        const val TYPE_LITERAL = 2
        const val TYPE_LATIN = 3
        const val TYPE_SIGN = 4

        const val GAP_NONE = 0
        const val GAP_SPACE = 1
        const val GAP_OTHER = 2

        /** One full stop, with spaces after it at most: the gap after an abbreviation such as `रु.`. */
        const val GAP_DOT = 3
    }
}

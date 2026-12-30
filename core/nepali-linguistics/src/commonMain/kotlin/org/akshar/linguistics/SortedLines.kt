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
 * A text file of sorted lines, kept as the bytes it was read from and searched in place. It costs
 * its own size, whatever the number of lines. The key of a line is all of it, or what stands before
 * its first tab; keys are ASCII and sorted by code.
 */
internal class SortedLines private constructor(private val text: ByteArray, private val start: Int) {
    val isEmpty: Boolean get() = start >= text.size

    operator fun contains(key: String): Boolean = lineOf(key) >= 0

    /** What stands after the tab in the line of [key], or `null` when no line has that key. */
    fun valueOf(key: String): String? {
        val line = lineOf(key)
        if (line < 0) return null
        val from = line + key.length + 1
        return text.decodeToString(from, endOf(from))
    }

    private fun endOf(from: Int): Int {
        var end = from
        while (end < text.size && text[end] != NEW_LINE) end++
        return end
    }

    private fun lineOf(key: String): Int {
        var low = start
        var high = text.size
        while (low < high) {
            var line = (low + high) ushr 1
            while (line > low && text[line - 1] != NEW_LINE) line--
            val order = compare(line, key)
            if (order == 0) return line
            if (order < 0) low = endOf(line) + 1 else high = line
        }
        return -1
    }

    private fun compare(line: Int, key: String): Int {
        for (i in key.indices) {
            val at = line + i
            if (at >= text.size || text[at] == NEW_LINE || text[at] == TAB) return -1
            val difference = text[at] - key[i].code
            if (difference != 0) return difference
        }
        val at = line + key.length
        return if (at >= text.size || text[at] == NEW_LINE || text[at] == TAB) 0 else 1
    }

    companion object {
        private const val NEW_LINE = '\n'.code.toByte()
        private const val TAB = '\t'.code.toByte()

        val EMPTY = SortedLines(ByteArray(0), 0)

        /** Leading lines that start with `#` are comments. */
        fun of(content: String): SortedLines {
            val text = content.encodeToByteArray()
            var start = 0
            while (start < text.size && text[start] == '#'.code.toByte()) {
                while (start < text.size && text[start] != NEW_LINE) start++
                start++
            }
            return if (start >= text.size) EMPTY else SortedLines(text, start)
        }
    }
}

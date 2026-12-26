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

package org.akshar.linguistics.neural

import kotlin.math.ln

/**
 * A tiny deterministic stand-in for a transliteration model, for tests without any weights.
 *
 * Every typed letter has a first and a second spelling. The decoder gives the first 0.60 and the second
 * 0.25, and swaps the two when the symbol just written was the second spelling of its own letter, so
 * the output depends on the prefix and a wrong cache row shows up as a wrong result. After the last
 * letter the end symbol gets 0.90.
 *
 * @param incremental `true` imitates the cached decoder layout, `false` the whole-prefix layout.
 */
class StandInSeq2SeqRuntime(override val incremental: Boolean) : Seq2SeqStepRuntime {
    var encodeCalls = 0
    var decodeCalls = 0
    var lastRows = 0
    var openEncodings = 0
    var openStates = 0
    var closed = false

    override val targetVocabularySize: Int get() = TARGET.size

    private inner class Encoded(val letters: IntArray) : EncodedSource {
        override val sourceLength: Int get() = letters.size + 1
        override fun close() {
            openEncodings--
        }
    }

    private inner class State(val prefixes: List<LongArray>) : DecoderState {
        override fun close() {
            openStates--
        }
    }

    override fun encode(sourceIds: LongArray): EncodedSource {
        encodeCalls++
        openEncodings++
        return Encoded(IntArray(sourceIds.size - 1) { (sourceIds[it + 1] - FIRST_LETTER_ID).toInt() })
    }

    override fun decode(
        encoded: EncodedSource,
        rows: Int,
        length: Int,
        targetIds: LongArray,
        state: DecoderState?,
        parents: IntArray?,
        wantState: Boolean,
    ): DecoderOutput {
        check(!closed) { "runtime used after close" }
        check(state == null || incremental) { "a whole-prefix runtime was given a state" }
        check(targetIds.size == rows * length) { "target size" }
        decodeCalls++
        lastRows = rows
        val letters = (encoded as Encoded).letters
        val before = (state as State?)?.prefixes
        val width = TARGET.size
        val out = FloatArray(rows * length * width)
        val after = ArrayList<LongArray>(rows)
        for (row in 0 until rows) {
            val head = before?.get(parents?.get(row) ?: row) ?: LongArray(0)
            val tokens = head + targetIds.copyOfRange(row * length, (row + 1) * length)
            after.add(tokens)
            for (j in 0 until length) {
                val position = head.size + j
                fill(out, (row * length + j) * width, letters, position, tokens[position].toInt())
            }
        }
        state?.close()
        val next = if (incremental && wantState) State(after).also { openStates++ } else null
        return DecoderOutput(out, next)
    }

    private fun fill(out: FloatArray, at: Int, letters: IntArray, position: Int, previous: Int) {
        val width = TARGET.size
        if (position >= letters.size) {
            val rest = ln(0.10f / (width - 3))
            for (v in 0 until width) out[at + v] = rest
            out[at + EOS] = ln(0.90f)
        } else {
            var first = firstSymbol(letters[position])
            var second = secondSymbol(letters[position])
            if (position > 0 && previous == secondSymbol(letters[position - 1])) {
                val swap = first
                first = second
                second = swap
            }
            val rest = ln(0.10f / (width - 5))
            for (v in 0 until width) out[at + v] = rest
            out[at + first] = ln(0.60f)
            out[at + second] = ln(0.25f)
            out[at + EOS] = ln(0.05f)
        }
        out[at + PAD] = IMPOSSIBLE
        out[at + BOS] = IMPOSSIBLE
    }

    override fun close() {
        closed = true
    }

    companion object {
        private const val PAD = 0
        private const val BOS = 1
        private const val EOS = 2
        private const val FIRST_LETTER_ID = 3
        private const val FIRST_SYMBOL_ID = 3
        private const val IMPOSSIBLE = -50f

        private val SYMBOLS = listOf(
            "क", "ख", "ग", "घ", "म", "न", "र", "ल", "ा", "ि", "ु", "े", "ो", "स", "त", "द",
        )
        val SOURCE: List<String> = listOf("<pad>", "<ne>", "<hi>") + ('a'..'z').map { it.toString() }
        val TARGET: List<String> = listOf("<pad>", "<bos>", "<eos>") + SYMBOLS

        val VOCABULARY = Seq2SeqVocabulary(SOURCE, TARGET)

        private fun firstSymbol(letter: Int): Int = FIRST_SYMBOL_ID + letter % SYMBOLS.size

        private fun secondSymbol(letter: Int): Int = FIRST_SYMBOL_ID + (letter * 7 + 3) % SYMBOLS.size

        /** The spelling the stand-in prefers for [roman] (lowercase letters only). */
        fun bestSpelling(roman: String): String =
            roman.map { TARGET[firstSymbol(it - 'a')] }.joinToString("")

        /** Log-probability the stand-in gives to [bestSpelling] of a word of [letters] letters. */
        fun bestScore(letters: Int): Double = letters * ln(0.60f).toDouble() + ln(0.90f).toDouble()
    }
}

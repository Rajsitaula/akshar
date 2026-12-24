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


package dev.patrickgold.florisboard.ime.voice.shrota

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Frame-level log probabilities returned by the acoustic model: [frames] rows of [vocab] floats. */
class ShrotaLogProbs(val data: FloatArray, val frames: Int, val vocab: Int) {
    init {
        require(frames >= 0 && vocab > 0 && data.size >= frames * vocab) { "Malformed log-prob tensor" }
    }
}

/**
 * Shrota's 512-piece subword vocabulary plus greedy CTC decoding (`js/ctc.js`). Index 0 is the CTC
 * blank and the U+2581 marker starts a new word.
 */
class ShrotaTokenizer(private val pieces: List<String>) {
    companion object {
        const val BLANK = 0
        private const val WORD_START = '\u2581'
        private val WHITESPACE = Regex("\\s+")

        /** Parses upstream `tokenizer.json` (`{"pieces": [...]}`). */
        fun fromJson(json: String): ShrotaTokenizer {
            val array = Json.parseToJsonElement(json).jsonObject.getValue("pieces").jsonArray
            return ShrotaTokenizer(array.map { it.jsonPrimitive.content })
        }
    }

    val size: Int get() = pieces.size

    private val wordStart = BooleanArray(pieces.size) { pieces[it].startsWith(WORD_START) }
    private val bare = Array(pieces.size) { if (wordStart[it]) pieces[it].substring(1) else pieces[it] }

    init {
        require(pieces.size >= 2) { "Tokenizer has no pieces" }
    }

    /** True when piece [id] begins a new word (it carries the U+2581 marker). */
    fun startsWord(id: Int): Boolean = wordStart[id]

    /** Piece [id] without its word-start marker. Empty for the bare marker piece. */
    fun bareText(id: Int): String = bare[id]

    /**
     * Greedy decoding that also reports where each piece was emitted. On return the first
     * `count` entries of [idsOut] and [framesOut] hold the piece ids and the output frame index
     * at which each one first won. Both arrays need room for `logProbs.frames` entries.
     */
    fun greedyAlignment(logProbs: ShrotaLogProbs, idsOut: IntArray, framesOut: IntArray): Int {
        require(logProbs.vocab == pieces.size) { "Model vocab ${logProbs.vocab} != tokenizer ${pieces.size}" }
        require(idsOut.size >= logProbs.frames && framesOut.size >= logProbs.frames) { "Output too small" }
        var count = 0
        var previous = -1
        val data = logProbs.data
        val vocab = logProbs.vocab
        for (t in 0 until logProbs.frames) {
            val base = t * vocab
            var best = 0
            var bestValue = data[base]
            for (v in 1 until vocab) {
                val value = data[base + v]
                if (value > bestValue) {
                    bestValue = value
                    best = v
                }
            }
            if (best != previous && best != BLANK) {
                idsOut[count] = best
                framesOut[count] = t
                count++
            }
            previous = best
        }
        return count
    }

    /** Collapses repeats and blanks along the best path and returns the emitted piece ids. */
    fun greedyIds(logProbs: ShrotaLogProbs): IntArray = greedyIds(logProbs, 0, logProbs.frames)

    /** Greedy decoding of output frames `[fromFrame, toFrame)` only. */
    fun greedyIds(logProbs: ShrotaLogProbs, fromFrame: Int, toFrame: Int): IntArray {
        require(logProbs.vocab == pieces.size) { "Model vocab ${logProbs.vocab} != tokenizer ${pieces.size}" }
        require(fromFrame >= 0 && toFrame <= logProbs.frames) { "Frame range outside the tensor" }
        val ids = IntArray(maxOf(toFrame - fromFrame, 0))
        var count = 0
        var previous = -1
        val data = logProbs.data
        val vocab = logProbs.vocab
        for (t in fromFrame until toFrame) {
            val base = t * vocab
            var best = 0
            var bestValue = data[base]
            for (v in 1 until vocab) {
                val value = data[base + v]
                if (value > bestValue) {
                    bestValue = value
                    best = v
                }
            }
            if (best != previous && best != BLANK) ids[count++] = best
            previous = best
        }
        return ids.copyOf(count)
    }

    fun textOf(ids: IntArray): String = textOf(ids, 0, ids.size)

    /** Text of `ids[from until to]`. */
    fun textOf(ids: IntArray, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (i in from until to) sb.append(pieces[ids[i]])
        return sb.toString().replace(WORD_START, ' ').trim().replace(WHITESPACE, " ")
    }

    fun greedyText(logProbs: ShrotaLogProbs): String = textOf(greedyIds(logProbs))

    fun greedyText(logProbs: ShrotaLogProbs, fromFrame: Int, toFrame: Int): String =
        textOf(greedyIds(logProbs, fromFrame, toFrame))
}

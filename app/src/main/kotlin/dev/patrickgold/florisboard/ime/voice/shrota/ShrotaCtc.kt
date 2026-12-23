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

    init {
        require(pieces.size >= 2) { "Tokenizer has no pieces" }
    }

    /** Collapses repeats and blanks along the best path and returns the emitted piece ids. */
    fun greedyIds(logProbs: ShrotaLogProbs): IntArray {
        require(logProbs.vocab == pieces.size) { "Model vocab ${logProbs.vocab} != tokenizer ${pieces.size}" }
        val ids = IntArray(logProbs.frames)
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
            if (best != previous && best != BLANK) ids[count++] = best
            previous = best
        }
        return ids.copyOf(count)
    }

    fun textOf(ids: IntArray): String {
        val sb = StringBuilder()
        for (id in ids) sb.append(pieces[id])
        return sb.toString().replace(WORD_START, ' ').trim().replace(WHITESPACE, " ")
    }

    fun greedyText(logProbs: ShrotaLogProbs): String = textOf(greedyIds(logProbs))
}

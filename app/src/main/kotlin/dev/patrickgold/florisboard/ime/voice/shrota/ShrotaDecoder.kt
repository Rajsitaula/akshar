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

import kotlin.math.exp
import kotlin.math.ln

/**
 * Word knowledge the decoder may consult. The keyboard backs this with its own Nepali dictionary
 * (see `ShrotaAksharLexicon`); the decoder itself knows nothing about where the words come from.
 */
fun interface ShrotaLexicon {
    /** True when [word] is a Nepali word the keyboard knows, in any inflected form. */
    fun contains(word: String): Boolean
}

/**
 * Settings of [ShrotaLexiconDecoder]. The two weights were tuned on the FLEURS Nepali `dev` split
 * only and checked on its held-out `test` split (`benchmarks/reports/shrota-asr-accuracy.md`).
 */
data class ShrotaDecoderConfig(
    /** Prefixes kept after every frame. */
    val beamWidth: Int = 8,
    /** Non-blank pieces expanded per frame, most likely first. */
    val maxTokensPerFrame: Int = 5,
    /** Pieces with a log-probability below this are never expanded. */
    val tokenFloor: Float = -7.0f,
    /** A frame whose blank log-probability is above this only extends the blank path. */
    val blankSkip: Float = -0.002f,
    /** Score added per character of a word the lexicon knows. */
    val knownWordBonus: Float = 0.15f,
    /** Score removed for every place where a word breaks Devanagari syllable structure. */
    val illFormedPenalty: Float = 2.0f,
)

/**
 * CTC prefix beam search that scores whole words while it searches.
 *
 * Greedy decoding picks the single most likely piece per frame and so writes whatever the
 * acoustic model found most likely, even a string that is not a word and even a sequence that is
 * not valid Devanagari (a vowel sign followed by a virama, two vowel signs in a row). This decoder
 * keeps several alternative transcripts alive, adds a small bonus for every word the lexicon
 * knows and a penalty for impossible character sequences, and returns the best total. Nothing is
 * ever replaced blindly: an alternative can only win if the per-frame acoustic evidence for it is
 * nearly as strong as for the greedy path.
 *
 * Not thread-safe: use one instance per worker thread.
 */
class ShrotaLexiconDecoder(
    private val tokenizer: ShrotaTokenizer,
    private val lexicon: ShrotaLexicon?,
    val config: ShrotaDecoderConfig = ShrotaDecoderConfig(),
) {
    companion object {
        private const val NEG = -1e30
        private const val MEMO_LIMIT = 16_384

        private fun logSumExp(a: Double, b: Double): Double {
            if (a <= NEG) return b
            if (b <= NEG) return a
            return if (a > b) a + ln(1.0 + exp(b - a)) else b + ln(1.0 + exp(a - b))
        }

        private const val OTHER = 0
        private const val CONSONANT = 1
        private const val VOWEL = 2
        private const val SIGN = 3
        private const val VIRAMA = 4
        private const val NUKTA = 5
        private const val BINDU = 6

        private fun classOf(c: Char): Int = when (c) {
            '\u094D' -> VIRAMA
            '\u093C' -> NUKTA
            '\u0901', '\u0902', '\u0903' -> BINDU
            in '\u0915'..'\u0939', in '\u0958'..'\u095F', in '\u0978'..'\u097F' -> CONSONANT
            in '\u0904'..'\u0914', '\u0960', '\u0961', in '\u0972'..'\u0977' -> VOWEL
            in '\u093A'..'\u093B', in '\u093E'..'\u094C', '\u094E', '\u094F', '\u0962', '\u0963' -> SIGN
            else -> OTHER
        }

        /**
         * Number of places where [word] breaks Devanagari syllable structure: a vowel sign, virama
         * or nukta that does not follow a consonant, or a nasal or visarga mark that follows
         * nothing it can sit on. Latin letters, digits and well-formed words score 0.
         */
        fun illFormedCount(word: String): Int {
            var bad = 0
            var previous = OTHER
            for (c in word) {
                val current = classOf(c)
                val ok = when (current) {
                    SIGN -> previous == CONSONANT || previous == NUKTA
                    VIRAMA -> previous == CONSONANT || previous == NUKTA
                    NUKTA -> previous == CONSONANT
                    BINDU -> previous == CONSONANT || previous == VOWEL || previous == SIGN || previous == NUKTA
                    else -> true
                }
                if (!ok) bad++
                previous = current
            }
            return bad
        }
    }

    private val vocab = tokenizer.size
    private val scoring = lexicon != null || config.illFormedPenalty != 0f
    private val beamCap = config.beamWidth.coerceAtLeast(1)
    private val tokenCap = config.maxTokensPerFrame.coerceIn(1, vocab - 1)

    // Prefix trie. Node 0 is the empty prefix; every other node is its parent plus one piece.
    private var nodeParent = IntArray(1024)
    private var nodeToken = IntArray(1024)
    private var nodeChild = IntArray(1024)
    private var nodeSibling = IntArray(1024)
    private var nodeSeen = IntArray(1024)
    private var nodeSlot = IntArray(1024)

    /** Bonus of the finished words of a prefix, and of its last (possibly unfinished) word. */
    private var nodeDone = FloatArray(1024)
    private var nodeCurrent = FloatArray(1024)
    private var nodeCount = 0

    private val beamNode = IntArray(beamCap)
    private val beamBlank = DoubleArray(beamCap)
    private val beamNonBlank = DoubleArray(beamCap)

    private val candCap = beamCap * (tokenCap + 1) + 1
    private val candNode = IntArray(candCap)
    private val candBlank = DoubleArray(candCap)
    private val candNonBlank = DoubleArray(candCap)
    private var candCount = 0

    private val topToken = IntArray(tokenCap)
    private val topValue = FloatArray(tokenCap)
    private val pickSlot = IntArray(beamCap)
    private val pickScore = DoubleArray(beamCap)

    private val wordMemo = HashMap<String, Float>()
    private val wordBuilder = StringBuilder()
    private var pieceStack = IntArray(32)

    /** Decodes all frames of [logProbs]. Returns normalized text with single spaces. */
    fun decode(logProbs: ShrotaLogProbs): String = decode(logProbs, 0, logProbs.frames)

    /** Decodes output frames `[fromFrame, toFrame)` only. */
    fun decode(logProbs: ShrotaLogProbs, fromFrame: Int, toFrame: Int): String {
        require(logProbs.vocab == vocab) { "Model vocab ${logProbs.vocab} != tokenizer $vocab" }
        require(fromFrame >= 0 && toFrame <= logProbs.frames) { "Frame range outside the tensor" }
        val data = logProbs.data
        nodeCount = 0
        newNode(parent = -1, token = -1)
        beamNode[0] = 0
        beamBlank[0] = 0.0
        beamNonBlank[0] = NEG
        var beams = 1

        for (t in fromFrame until toFrame) {
            val base = t * vocab
            val blank = data[base + ShrotaTokenizer.BLANK]
            if (blank > config.blankSkip) {
                // Certain silence between pieces: no prefix can change or overtake another.
                for (i in 0 until beams) {
                    beamBlank[i] = logSumExp(beamBlank[i], beamNonBlank[i]) + blank
                    beamNonBlank[i] = NEG
                }
                continue
            }
            val tokens = selectTokens(data, base)
            val stamp = t + 1
            candCount = 0
            for (i in 0 until beams) {
                val node = beamNode[i]
                val pBlank = beamBlank[i]
                val pNonBlank = beamNonBlank[i]
                val total = logSumExp(pBlank, pNonBlank)
                val last = nodeToken[node]
                val stay = slotOf(node, stamp)
                candBlank[stay] = logSumExp(candBlank[stay], total + blank)
                for (k in 0 until tokens) {
                    val token = topToken[k]
                    val value = topValue[k].toDouble()
                    val child = slotOf(childOf(node, token), stamp)
                    if (token == last) {
                        // A repeat without a blank in between extends the same piece.
                        candNonBlank[stay] = logSumExp(candNonBlank[stay], pNonBlank + value)
                        candNonBlank[child] = logSumExp(candNonBlank[child], pBlank + value)
                    } else {
                        candNonBlank[child] = logSumExp(candNonBlank[child], total + value)
                    }
                }
            }
            beams = keepBest()
        }

        var best = 0
        var bestScore = NEG * 2
        for (i in 0 until beams) {
            val node = beamNode[i]
            val score = logSumExp(beamBlank[i], beamNonBlank[i]) + nodeDone[node] + nodeCurrent[node]
            if (score > bestScore) {
                bestScore = score
                best = node
            }
        }
        if (wordMemo.size > MEMO_LIMIT) wordMemo.clear()
        return textOfNode(best)
    }

    /** Fills [topToken] and [topValue] with the most likely non-blank pieces of one frame. */
    private fun selectTokens(data: FloatArray, base: Int): Int {
        var count = 0
        val floor = config.tokenFloor
        for (v in 1 until vocab) {
            val value = data[base + v]
            if (value <= floor) continue
            if (count == tokenCap && value <= topValue[count - 1]) continue
            var pos = if (count < tokenCap) count++ else tokenCap - 1
            while (pos > 0 && value > topValue[pos - 1]) {
                topValue[pos] = topValue[pos - 1]
                topToken[pos] = topToken[pos - 1]
                pos--
            }
            topValue[pos] = value
            topToken[pos] = v
        }
        return count
    }

    private fun slotOf(node: Int, stamp: Int): Int {
        if (nodeSeen[node] == stamp) return nodeSlot[node]
        val slot = candCount++
        nodeSeen[node] = stamp
        nodeSlot[node] = slot
        candNode[slot] = node
        candBlank[slot] = NEG
        candNonBlank[slot] = NEG
        return slot
    }

    private fun keepBest(): Int {
        var kept = 0
        for (slot in 0 until candCount) {
            val node = candNode[slot]
            val score = logSumExp(candBlank[slot], candNonBlank[slot]) + nodeDone[node] + nodeCurrent[node]
            if (kept == beamCap && score <= pickScore[kept - 1]) continue
            var pos = if (kept < beamCap) kept++ else beamCap - 1
            while (pos > 0 && score > pickScore[pos - 1]) {
                pickScore[pos] = pickScore[pos - 1]
                pickSlot[pos] = pickSlot[pos - 1]
                pos--
            }
            pickScore[pos] = score
            pickSlot[pos] = slot
        }
        for (i in 0 until kept) {
            val slot = pickSlot[i]
            beamNode[i] = candNode[slot]
            beamBlank[i] = candBlank[slot]
            beamNonBlank[i] = candNonBlank[slot]
        }
        return kept
    }

    private fun childOf(node: Int, token: Int): Int {
        var child = nodeChild[node]
        while (child != -1) {
            if (nodeToken[child] == token) return child
            child = nodeSibling[child]
        }
        child = newNode(node, token)
        nodeSibling[child] = nodeChild[node]
        nodeChild[node] = child
        if (scoring) {
            nodeDone[child] = if (tokenizer.startsWord(token)) nodeDone[node] + nodeCurrent[node] else nodeDone[node]
            nodeCurrent[child] = wordBonus(currentWord(child))
        }
        return child
    }

    private fun newNode(parent: Int, token: Int): Int {
        if (nodeCount == nodeParent.size) grow()
        val id = nodeCount++
        nodeParent[id] = parent
        nodeToken[id] = token
        nodeChild[id] = -1
        nodeSibling[id] = -1
        nodeSeen[id] = 0
        nodeDone[id] = 0f
        nodeCurrent[id] = 0f
        return id
    }

    private fun grow() {
        val size = nodeParent.size * 2
        nodeParent = nodeParent.copyOf(size)
        nodeToken = nodeToken.copyOf(size)
        nodeChild = nodeChild.copyOf(size)
        nodeSibling = nodeSibling.copyOf(size)
        nodeSeen = nodeSeen.copyOf(size)
        nodeSlot = nodeSlot.copyOf(size)
        nodeDone = nodeDone.copyOf(size)
        nodeCurrent = nodeCurrent.copyOf(size)
    }

    /** The last word of the prefix ending at [node], which may still be growing. */
    private fun currentWord(node: Int): String {
        var depth = 0
        var cursor = node
        while (cursor > 0) {
            if (depth == pieceStack.size) pieceStack = pieceStack.copyOf(depth * 2)
            val token = nodeToken[cursor]
            pieceStack[depth++] = token
            if (tokenizer.startsWord(token)) break
            cursor = nodeParent[cursor]
        }
        wordBuilder.setLength(0)
        for (i in depth - 1 downTo 0) wordBuilder.append(tokenizer.bareText(pieceStack[i]))
        return wordBuilder.toString()
    }

    private fun wordBonus(word: String): Float {
        if (word.isEmpty()) return 0f
        wordMemo[word]?.let { return it }
        val bad = illFormedCount(word)
        var bonus = -config.illFormedPenalty * bad
        if (bad == 0 && lexicon != null && lexicon.contains(word)) bonus += config.knownWordBonus * word.length
        wordMemo[word] = bonus
        return bonus
    }

    private fun textOfNode(node: Int): String {
        var depth = 0
        var cursor = node
        while (cursor > 0) {
            depth++
            cursor = nodeParent[cursor]
        }
        val ids = IntArray(depth)
        cursor = node
        for (i in depth - 1 downTo 0) {
            ids[i] = nodeToken[cursor]
            cursor = nodeParent[cursor]
        }
        return tokenizer.textOf(ids)
    }
}

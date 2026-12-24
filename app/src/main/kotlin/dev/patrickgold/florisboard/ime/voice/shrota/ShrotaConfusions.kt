/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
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
 * The spelling differences the recogniser most often gets wrong as the only mistake in a word
 * (`docs/linguistics/PHONETIC_CONFUSIONS.md`). They are general sound and spelling classes; no
 * word is listed anywhere.
 */
object ShrotaConfusions {
    /** Short against long vowel: `ि`/`ी`, `ु`/`ू`, `इ`/`ई`, `उ`/`ऊ`. */
    const val VOWEL_LENGTH = 1

    /** `ं` against `ँ`, and `ं` against the nasal letter of the following stop with a virama. */
    const val NASAL_SPELLING = 2

    /** `न` against `ण`. */
    const val DENTAL_RETROFLEX_NASAL = 4

    /** `श`, `स` and `ष` against each other. */
    const val SIBILANT = 8

    /** `ब` against `व`. */
    const val BA_VA = 16

    /** A stop against its aspirated partner (`क`/`ख`, `त`/`थ`, ...). */
    const val ASPIRATION = 32

    /** Two neighbouring words written as one. */
    const val MERGE = 64

    /** One word written as two. */
    const val SPLIT = 128

    const val ALL = 255

    private const val ANUSVARA = '\u0902'
    private const val CANDRABINDU = '\u0901'
    private const val VIRAMA = '\u094D'

    private val swaps: Map<Char, List<Pair<Int, Char>>> = HashMap<Char, ArrayList<Pair<Int, Char>>>().also { map ->
        fun both(kind: Int, a: Char, b: Char) {
            map.getOrPut(a) { ArrayList() }.add(kind to b)
            map.getOrPut(b) { ArrayList() }.add(kind to a)
        }
        both(VOWEL_LENGTH, 'ि', 'ी')
        both(VOWEL_LENGTH, 'ु', 'ू')
        both(VOWEL_LENGTH, 'इ', 'ई')
        both(VOWEL_LENGTH, 'उ', 'ऊ')
        both(NASAL_SPELLING, ANUSVARA, CANDRABINDU)
        both(DENTAL_RETROFLEX_NASAL, 'न', 'ण')
        both(SIBILANT, 'श', 'स')
        both(SIBILANT, 'श', 'ष')
        both(SIBILANT, 'स', 'ष')
        both(BA_VA, 'ब', 'व')
        for (pair in listOf("कख", "गघ", "चछ", "जझ", "टठ", "डढ", "तथ", "दध", "पफ", "बभ")) {
            both(ASPIRATION, pair[0], pair[1])
        }
    }

    /** The nasal letter that is written before [stop] instead of an anusvara, or 0 when there is none. */
    private fun nasalBefore(stop: Char): Char = when (stop) {
        'क', 'ख', 'ग', 'घ' -> 'ङ'
        'च', 'छ', 'ज', 'झ' -> 'ञ'
        'ट', 'ठ', 'ड', 'ढ' -> 'ण'
        'त', 'थ', 'द', 'ध' -> 'न'
        'प', 'फ', 'ब', 'भ' -> 'म'
        else -> 0.toChar()
    }

    /**
     * Every spelling that differs from [word] in exactly one place by one of the [kinds] of
     * difference, in a fixed order. [MERGE] and [SPLIT] concern more than one word and are not
     * produced here.
     */
    fun neighbours(word: String, kinds: Int): List<String> {
        val out = ArrayList<String>()
        for (i in word.indices) {
            val c = word[i]
            swaps[c]?.forEach { (kind, other) ->
                if (kinds and kind != 0) out.add(word.substring(0, i) + other + word.substring(i + 1))
            }
            if (kinds and NASAL_SPELLING == 0) continue
            if (c == ANUSVARA && i + 1 < word.length) {
                val nasal = nasalBefore(word[i + 1])
                if (nasal != 0.toChar()) out.add(word.substring(0, i) + nasal + VIRAMA + word.substring(i + 1))
            }
            if (i + 2 < word.length && word[i + 1] == VIRAMA && nasalBefore(word[i + 2]) == c) {
                out.add(word.substring(0, i) + ANUSVARA + word.substring(i + 2))
            }
        }
        return out
    }
}

/** What [ShrotaConfusionPass] needs to know about words. The decoder supplies it. */
internal interface ShrotaWordScorer {
    /** True when the lexicon or the language model knows [word]. */
    fun isKnown(word: String): Boolean

    /** The lexicon bonus and well-formedness penalty of [word]. */
    fun lexical(word: String): Float

    /** Language model state after [context]. */
    fun start(context: String): Long

    /** Weighted language model score of [word] after [state], 0 without a model. */
    fun wordScore(state: Long, word: String): Float

    fun next(state: Long, word: String): Long
}

/**
 * A second look at the words of the best transcript: for every word, the spellings one confusable
 * sound away from it ([ShrotaConfusions]) that are known words are scored against it, with the
 * acoustic model's own probability for each spelling on the frames where the word was heard, the
 * lexicon and the language model. A neighbour replaces the word only when its total is higher by
 * more than a margin. The beam search often never sees these neighbours, because eight beams are
 * spent on differences elsewhere in the sentence.
 */
internal class ShrotaConfusionPass(private val tokenizer: ShrotaTokenizer) {
    private companion object {
        const val NEG = -1e30
        const val TAIL_WORDS = 2

        fun logSumExp(a: Double, b: Double): Double {
            if (a <= NEG) return b
            if (b <= NEG) return a
            return if (a > b) a + ln(1.0 + exp(b - a)) else b + ln(1.0 + exp(a - b))
        }
    }

    private val startPieces = HashMap<String, Int>()
    private val innerPieces = HashMap<String, Int>()
    private var bareStart = -1
    private var longest = 1

    init {
        for (id in 1 until tokenizer.size) {
            val text = tokenizer.bareText(id)
            if (tokenizer.startsWord(id)) {
                if (text.isEmpty()) bareStart = id else startPieces[text] = id
            } else if (text.isNotEmpty()) {
                innerPieces[text] = id
            }
            if (text.length > longest) longest = text.length
        }
    }

    /** The pieces of [word], longest match first, or null when it cannot be written with the pieces. */
    fun encode(word: String): IntArray? {
        val out = ArrayList<Int>()
        var at = 0
        while (at < word.length) {
            val pieces = if (at == 0) startPieces else innerPieces
            var length = minOf(longest, word.length - at)
            var found = -1
            while (length > 0) {
                val id = pieces[word.substring(at, at + length)]
                if (id != null) {
                    found = id
                    break
                }
                length--
            }
            if (found < 0) {
                // A word may also start with the bare word-start piece followed by inner pieces.
                if (at != 0 || bareStart < 0 || out.isNotEmpty()) return null
                out.add(bareStart)
                length = minOf(longest, word.length)
                while (length > 0 && innerPieces[word.substring(0, length)] == null) length--
                if (length == 0) return null
                found = innerPieces.getValue(word.substring(0, length))
            }
            out.add(found)
            at += length
        }
        return if (out.isEmpty()) null else out.toIntArray()
    }

    /**
     * Most likely alignment of [pieces] with the frames `[from, to)`. Writes the first and last
     * frame of every piece and returns false when the pieces do not fit.
     */
    private fun align(
        logProbs: ShrotaLogProbs,
        from: Int,
        to: Int,
        pieces: IntArray,
        first: IntArray,
        last: IntArray,
    ): Boolean {
        val frames = to - from
        val states = 2 * pieces.size + 1
        if (pieces.isEmpty() || frames < pieces.size) return false
        val vocab = logProbs.vocab
        val data = logProbs.data
        var previous = DoubleArray(states) { NEG }
        var current = DoubleArray(states)
        val back = ByteArray(frames * states)
        previous[0] = data[from * vocab + ShrotaTokenizer.BLANK].toDouble()
        previous[1] = data[from * vocab + pieces[0]].toDouble()
        for (t in 1 until frames) {
            val base = (from + t) * vocab
            for (s in 0 until states) {
                var bestScore = previous[s]
                var step = 0
                if (s > 0 && previous[s - 1] > bestScore) {
                    bestScore = previous[s - 1]
                    step = 1
                }
                val skip = s > 1 && s % 2 == 1 && pieces[s / 2] != pieces[s / 2 - 1]
                if (skip && previous[s - 2] > bestScore) {
                    bestScore = previous[s - 2]
                    step = 2
                }
                val piece = if (s % 2 == 0) ShrotaTokenizer.BLANK else pieces[s / 2]
                current[s] = if (bestScore <= NEG) NEG else bestScore + data[base + piece]
                back[t * states + s] = step.toByte()
            }
            val swap = previous
            previous = current
            current = swap
        }
        var state = if (previous[states - 1] >= previous[states - 2]) states - 1 else states - 2
        if (previous[state] <= NEG) return false
        first.fill(-1, 0, pieces.size)
        for (t in frames - 1 downTo 0) {
            if (state % 2 == 1) {
                val index = state / 2
                if (last[index] < 0 || first[index] < 0) last[index] = from + t
                first[index] = from + t
            }
            state -= back[t * states + state]
        }
        return first.take(pieces.size).none { it < 0 }
    }

    /** `ln P` that exactly [pieces] are heard in the frames `[from, to]`, summed over alignments. */
    private fun windowScore(logProbs: ShrotaLogProbs, from: Int, to: Int, pieces: IntArray): Double {
        val frames = to - from + 1
        if (frames < pieces.size) return NEG
        val states = 2 * pieces.size + 1
        val vocab = logProbs.vocab
        val data = logProbs.data
        var previous = DoubleArray(states) { NEG }
        var current = DoubleArray(states)
        previous[0] = data[from * vocab + ShrotaTokenizer.BLANK].toDouble()
        previous[1] = data[from * vocab + pieces[0]].toDouble()
        for (t in 1 until frames) {
            val base = (from + t) * vocab
            for (s in 0 until states) {
                var sum = previous[s]
                if (s > 0) sum = logSumExp(sum, previous[s - 1])
                if (s > 1 && s % 2 == 1 && pieces[s / 2] != pieces[s / 2 - 1]) sum = logSumExp(sum, previous[s - 2])
                val piece = if (s % 2 == 0) ShrotaTokenizer.BLANK else pieces[s / 2]
                current[s] = if (sum <= NEG) NEG else sum + data[base + piece]
            }
            val swap = previous
            previous = current
            current = swap
        }
        return logSumExp(previous[states - 1], previous[states - 2])
    }

    private class Option(val words: List<String>, val pieces: IntArray)

    /**
     * [text] with every word replaced by a confusable neighbour that scores more than [margin]
     * higher, or [text] itself when nothing does or the text cannot be aligned.
     */
    fun improve(
        text: String,
        logProbs: ShrotaLogProbs,
        from: Int,
        to: Int,
        kinds: Int,
        margin: Float,
        scorer: ShrotaWordScorer,
        context: String,
    ): String {
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || kinds == 0) return text
        val encoded = Array(words.size) { encode(words[it]) ?: return text }
        val all = IntArray(encoded.sumOf { it.size })
        val offset = IntArray(words.size + 1)
        for (i in words.indices) {
            encoded[i].copyInto(all, offset[i])
            offset[i + 1] = offset[i] + encoded[i].size
        }
        val first = IntArray(all.size)
        val last = IntArray(all.size) { -1 }
        if (!align(logProbs, from, to, all, first, last)) return text

        val out = ArrayList<String>(words.size)
        var state = scorer.start(context)
        var changed = false
        var i = 0
        while (i < words.size) {
            val windowStart = if (i == 0) from else last[offset[i] - 1] + 1
            var bestGain = margin.toDouble()
            var best: Option? = null
            var bestSpan = 1
            for (span in 1..2) {
                if (i + span > words.size) break
                val options = optionsFor(words, i, span, kinds, scorer)
                if (options.isEmpty()) continue
                val windowEnd = if (i + span < words.size) first[offset[i + span]] - 1 else to - 1
                if (windowEnd < windowStart) continue
                val originalPieces = all.copyOfRange(offset[i], offset[i + span])
                val original = Option(words.subList(i, i + span), originalPieces)
                val tail = words.subList(i + span, minOf(words.size, i + span + TAIL_WORDS))
                val baseTotal = total(original, logProbs, windowStart, windowEnd, scorer, state, tail)
                for (option in options) {
                    val gain = total(option, logProbs, windowStart, windowEnd, scorer, state, tail) - baseTotal
                    if (gain > bestGain) {
                        bestGain = gain
                        best = option
                        bestSpan = span
                    }
                }
            }
            val chosen = best?.words ?: words.subList(i, i + 1)
            if (best != null) changed = true
            for (word in chosen) {
                out.add(word)
                state = scorer.next(state, word)
            }
            i += if (best != null) bestSpan else 1
        }
        return if (changed) out.joinToString(" ") else text
    }

    private fun optionsFor(
        words: List<String>,
        index: Int,
        span: Int,
        kinds: Int,
        scorer: ShrotaWordScorer,
    ): List<Option> {
        val out = ArrayList<Option>()
        if (span == 2) {
            if (kinds and ShrotaConfusions.MERGE == 0) return out
            val joined = words[index] + words[index + 1]
            if (scorer.isKnown(joined)) encode(joined)?.let { out.add(Option(listOf(joined), it)) }
            return out
        }
        val word = words[index]
        for (neighbour in ShrotaConfusions.neighbours(word, kinds)) {
            if (scorer.isKnown(neighbour)) encode(neighbour)?.let { out.add(Option(listOf(neighbour), it)) }
        }
        if (kinds and ShrotaConfusions.SPLIT != 0) {
            for (cut in 1 until word.length) {
                val head = word.substring(0, cut)
                val rest = word.substring(cut)
                if (!scorer.isKnown(head) || !scorer.isKnown(rest)) continue
                val headPieces = encode(head) ?: continue
                val restPieces = encode(rest) ?: continue
                out.add(Option(listOf(head, rest), headPieces + restPieces))
            }
        }
        return out
    }

    private fun total(
        option: Option,
        logProbs: ShrotaLogProbs,
        from: Int,
        to: Int,
        scorer: ShrotaWordScorer,
        startState: Long,
        tail: List<String>,
    ): Double {
        var sum = windowScore(logProbs, from, to, option.pieces)
        if (sum <= NEG) return NEG * 2
        var state = startState
        for (word in option.words) {
            sum += scorer.lexical(word) + scorer.wordScore(state, word)
            state = scorer.next(state, word)
        }
        // The words after it are the same on both sides, but what the language model thinks of them is not.
        for (word in tail) {
            sum += scorer.wordScore(state, word)
            state = scorer.next(state, word)
        }
        return sum
    }
}

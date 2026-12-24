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

/*
 * A stand-in word n-gram model for decoder experiments, built from the counts that
 * tools/standin_lm_counts.py writes. It implements the same interface as the keyboard's real
 * language model so that the decoder code under test is the shipped code. Benchmark only: it is
 * slow to load, large in memory and never compiled into the app.
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPrefixBound
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import java.io.File
import kotlin.math.ln
import kotlin.math.max

/** Open-addressing map from a non-negative long key to a count and one float of side data. */
private class LongCountMap(expected: Int) {
    private val size = Integer.highestOneBit(max(expected, 16) * 2) * 2
    private val mask = size - 1
    private val keys = LongArray(size) { -1L }
    val counts = IntArray(size)
    val extra = FloatArray(size)

    private fun slot(key: Long): Int {
        var h = key * -0x61c8864680b583ebL
        h = h xor (h ushr 32)
        var at = h.toInt() and mask
        while (keys[at] != -1L && keys[at] != key) at = (at + 1) and mask
        return at
    }

    fun put(key: Long, count: Int) {
        val at = slot(key)
        keys[at] = key
        counts[at] = count
    }

    /** Index of [key] in [counts] and [extra], or -1. */
    fun find(key: Long): Int {
        val at = slot(key)
        return if (keys[at] == key) at else -1
    }
}

/**
 * Trigram model with interpolated absolute discounting. The state is the last two word ids.
 * [order] may be lowered to 1 or 2 to measure what the longer context adds.
 *
 * An unknown word is charged the unknown-word mass of its context times the probability of its
 * spelling under a character bigram model of the rare words of the corpus, so a plausible name
 * costs less than a random string, and no word is impossible.
 */
class StandInLanguageModel private constructor(
    private val words: Array<String>,
    private val unigram: FloatArray,
    private val contextCount: IntArray,
    private val contextKept: FloatArray,
    private val bigrams: LongCountMap,
    private val trigrams: LongCountMap,
    private val beginId: Int,
    private val endId: Int,
    private val spelling: HashMap<Int, Float>,
    private val spellingFloor: Float,
    override val order: Int,
) : NepaliLanguageModel {
    companion object {
        private const val SHIFT = 21
        private const val MASK = (1L shl SHIFT) - 1
        private const val DISCOUNT = 0.75f
        private const val WORD_END = 0

        /** Loads the counts written by `tools/standin_lm_counts.py`. */
        fun load(dir: File, order: Int = 3): StandInLanguageModel {
            val vocabLines = File(dir, "vocab.tsv").readLines().filter { it.isNotEmpty() }
            val size = vocabLines.size
            require(size + 2 < (1 shl SHIFT)) { "vocabulary too large for the state encoding" }
            val words = Array(size) { vocabLines[it].substringBefore('\t') }
            val counts = IntArray(size) { vocabLines[it].substringAfter('\t').toInt() }
            val begin = size
            val end = size + 1
            var bigramLines = 0
            File(dir, "bigrams.tsv").forEachLine { bigramLines++ }
            var trigramLines = 0
            File(dir, "trigrams.tsv").forEachLine { trigramLines++ }
            val bigrams = LongCountMap(bigramLines)
            val trigrams = LongCountMap(trigramLines)
            // Times each word (or the sentence start) was followed by something, and how much of
            // that is still explained by its kept bigrams after discounting.
            val contextCount = IntArray(size + 2)
            val contextKept = FloatArray(size + 2)
            var sentences = 0L
            File(dir, "bigrams.tsv").forEachLine { line ->
                val parts = line.split('\t')
                val a = parts[0].toInt()
                val b = parts[1].toInt()
                val count = parts[2].toInt()
                bigrams.put(a.toLong() shl SHIFT or b.toLong(), count)
                contextKept[a] += count - DISCOUNT
                if (b == end) sentences += count
            }
            for (id in 0 until size) contextCount[id] = counts[id]
            // Every sentence starts once; pruned sentence ends are not in the table, so use the larger count.
            var starts = 0L
            File(dir, "trigrams.tsv").forEachLine { line ->
                val parts = line.split('\t')
                val a = parts[0].toInt()
                val b = parts[1].toInt()
                val c = parts[2].toInt()
                val count = parts[3].toInt()
                if (a == begin && b == begin) {
                    starts += count
                    return@forEachLine
                }
                trigrams.put(a.toLong() shl (2 * SHIFT) or (b.toLong() shl SHIFT) or c.toLong(), count)
                val context = bigrams.find(a.toLong() shl SHIFT or b.toLong())
                if (context >= 0) bigrams.extra[context] += count - DISCOUNT
            }
            val metaSentences = Regex("\"sentences\": (\\d+)").find(File(dir, "meta.json").readText())
                ?.groupValues?.get(1)?.toLong() ?: max(sentences, starts)
            contextCount[begin] = metaSentences.toInt()
            val tokens = counts.sumOf { it.toLong() } + metaSentences
            val unigram = FloatArray(size + 2)
            for (id in 0 until size) unigram[id] = ln(max(counts[id], 1).toDouble() / tokens).toFloat()
            unigram[end] = ln(metaSentences.toDouble() / tokens).toFloat()
            unigram[begin] = unigram[end]

            // Character bigram model of rare words: what an unseen word is likely to look like.
            val pairCount = HashMap<Int, Int>()
            val firstCount = HashMap<Int, Int>()
            val alphabet = HashSet<Char>()
            File(dir, "rare.tsv").forEachLine { line ->
                val word = line.substringBefore('\t')
                var previous = WORD_END
                for (c in word) {
                    alphabet.add(c)
                    pairCount.merge(previous shl 16 or c.code, 1, Int::plus)
                    firstCount.merge(previous, 1, Int::plus)
                    previous = c.code
                }
                pairCount.merge(previous shl 16 or WORD_END, 1, Int::plus)
                firstCount.merge(previous, 1, Int::plus)
            }
            val kinds = alphabet.size + 1
            val spelling = HashMap<Int, Float>(pairCount.size * 2)
            for ((pair, count) in pairCount) {
                val total = firstCount.getValue(pair ushr 16)
                spelling[pair] = ln((count + 0.1) / (total + 0.1 * kinds)).toFloat()
            }
            val floor = ln(0.1 / (max(firstCount.values.maxOrNull() ?: 1, 1) + 0.1 * kinds)).toFloat()
            return StandInLanguageModel(
                words, unigram, contextCount, contextKept, bigrams, trigrams, begin, end, spelling, floor,
                order.coerceIn(1, 3),
            )
        }
    }

    private val ids = HashMap<String, Int>(words.size * 2).also { map ->
        for (id in 1 until words.size) map[words[id]] = id
    }

    override val vocabularySize: Int get() = words.size

    override val startState: Long = beginId.toLong() shl SHIFT or beginId.toLong()

    override fun wordId(word: CharSequence): Int = ids[word.toString()] ?: NepaliLanguageModel.UNKNOWN

    override fun wordOf(id: Int): String? = if (id in 1 until words.size) words[id] else null

    /** `ln P(word)` without any context. */
    fun unigramLogProb(id: Int): Float = unigram[id]

    override fun nextState(state: Long, wordId: Int): Long = (state and MASK) shl SHIFT or wordId.toLong()

    override fun logProb(state: Long, wordId: Int): Float = ln(probability(state, wordId)).toFloat()

    override fun logProbEnd(state: Long): Float = ln(probability(state, endId)).toFloat()

    private fun probability(state: Long, word: Int): Double {
        val previous = (state and MASK).toInt()
        val before = (state ushr SHIFT and MASK).toInt()
        var p = Math.exp(unigram[word].toDouble())
        if (order < 2) return p
        val total = contextCount[previous]
        if (total > 0) {
            val kept = (contextKept[previous] / total).coerceIn(0f, 1f)
            val at = bigrams.find(previous.toLong() shl SHIFT or word.toLong())
            val seen = if (at >= 0) (bigrams.counts[at] - DISCOUNT) / total else 0f
            p = seen + (1.0 - kept) * p
        }
        if (order < 3 || (before == beginId && previous == beginId)) return p
        val context = bigrams.find(before.toLong() shl SHIFT or previous.toLong())
        if (context < 0) return p
        val contextTotal = bigrams.counts[context]
        val kept = (bigrams.extra[context] / contextTotal).coerceIn(0f, 1f)
        val at = trigrams.find(before.toLong() shl (2 * SHIFT) or (previous.toLong() shl SHIFT) or word.toLong())
        val seen = if (at >= 0) (trigrams.counts[at] - DISCOUNT) / contextTotal else 0f
        return seen + (1.0 - kept) * p
    }

    override fun unknownWordLogProb(state: Long, word: CharSequence): Float {
        var total = logProb(state, NepaliLanguageModel.UNKNOWN)
        var previous = WORD_END
        for (c in word) {
            total += spelling[previous shl 16 or c.code] ?: spellingFloor
            previous = c.code
        }
        return total + (spelling[previous shl 16 or WORD_END] ?: spellingFloor)
    }

    override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> {
        // Exhaustive and slow: good enough for a benchmark stand-in, which never predicts in a loop.
        val best = ArrayList<NepaliWordPrediction>()
        for (id in 1 until words.size) {
            val logProb = logProb(state, id)
            if (best.size < limit || logProb > best.last().logProb) {
                best.add(NepaliWordPrediction(id, words[id], logProb))
                best.sortByDescending { it.logProb }
                if (best.size > limit) best.removeAt(best.size - 1)
            }
        }
        return best
    }
}

/**
 * The best score any vocabulary word that starts with a prefix can have: a sorted word list with a
 * range-maximum tree over it. This is what the decoder's partial-word look-ahead asks.
 */
class VocabularyPrefixBound(words: List<String>, scores: FloatArray) : ShrotaPrefixBound {
    private val order = words.indices.sortedBy { words[it] }
    private val sorted = Array(words.size) { words[order[it]] }
    private val leaves = Integer.highestOneBit(max(words.size, 1) * 2 - 1).coerceAtLeast(1)
    private val tree = FloatArray(leaves * 2) { Float.NEGATIVE_INFINITY }

    init {
        for (i in sorted.indices) tree[leaves + i] = scores[order[i]]
        for (i in leaves - 1 downTo 1) tree[i] = max(tree[2 * i], tree[2 * i + 1])
    }

    /** First index whose word is not smaller than [key]. */
    private fun lowerBound(key: String): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid] < key) low = mid + 1 else high = mid
        }
        return low
    }

    override fun bound(prefix: CharSequence): Float {
        val key = prefix.toString()
        var from = lowerBound(key) + leaves
        var to = lowerBound(key + '\uffff') + leaves
        var best = Float.NEGATIVE_INFINITY
        while (from < to) {
            if (from and 1 == 1) best = max(best, tree[from++])
            if (to and 1 == 1) best = max(best, tree[--to])
            from = from ushr 1
            to = to ushr 1
        }
        return if (best == Float.NEGATIVE_INFINITY) ShrotaPrefixBound.NONE else best
    }

    companion object {
        /** The bound over every word of [model], scored by [score] (a context-free log-probability). */
        fun of(model: NepaliLanguageModel, score: (Int) -> Float): VocabularyPrefixBound {
            val words = ArrayList<String>(model.vocabularySize)
            val ids = ArrayList<Int>(model.vocabularySize)
            for (id in 0 until model.vocabularySize) {
                val word = model.wordOf(id) ?: continue
                words.add(word)
                ids.add(id)
            }
            return VocabularyPrefixBound(words, FloatArray(words.size) { score(ids[it]) })
        }
    }
}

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

package dev.patrickgold.florisboard.voicebench

import kotlin.math.sqrt

enum class AlignKind { OK, SUB, DEL, INS }

/**
 * One alignment step. [ref] is the index of the reference item it consumes, or -1 for an
 * insertion. [hyp] is the index of the hypothesis item, or -1 for a deletion.
 */
data class AlignOp(val kind: AlignKind, val ref: Int, val hyp: Int)

data class ErrorCounts(val substitutions: Int, val insertions: Int, val deletions: Int, val reference: Int) {
    val errors: Int get() = substitutions + insertions + deletions

    /** Errors over reference units. Null when the reference is empty. Can exceed 1. */
    val rate: Double? get() = if (reference > 0) errors.toDouble() / reference else null
}

/** Alignment of one hypothesis against one reference in one normalisation profile. */
class TextScore(
    val profile: VoiceBenchNormalizer.Profile,
    val refWords: List<String>,
    val hypWords: List<String>,
    val ops: List<AlignOp>,
    val words: ErrorCounts,
    /** Null when the texts are too long for a character alignment on the phone. */
    val chars: ErrorCounts?,
) {
    val exact: Boolean get() = refWords == hypWords
}

enum class DiffKind { MATCH, WRONG, MISSING, INSERTED }

/** One word of the on-screen comparison. [reference] is null for an inserted word, [hypothesis] for a missing one. */
data class DiffToken(val kind: DiffKind, val reference: String?, val hypothesis: String?)

enum class StageEffect {
    /** Wrong before the text stage, right after it. */
    FIXED,

    /** Right before the text stage, wrong after it. */
    BROKEN,
    KEPT_CORRECT,

    /** Wrong before and after, but the text stage wrote something else. */
    CHANGED_STILL_WRONG,
    KEPT_WRONG,
}

/** What the text stage did to one reference word. A deleted word is shown as [DELETED]. */
data class WordEffect(
    val refIndex: Int,
    val refWord: String,
    val before: String,
    val after: String,
    val effect: StageEffect,
)

class StageComparison(
    val effects: List<WordEffect>,
    val insertionsBefore: Int,
    val insertionsAfter: Int,
    val errorChange: Int,
) {
    fun count(effect: StageEffect): Int = effects.count { it.effect == effect }
}

/** Mean and spread of one number over repeated attempts. [stdDev] is the sample deviation. */
data class Spread(val n: Int, val mean: Double, val min: Double, val max: Double, val stdDev: Double?)

/**
 * How much the transcripts of repeated attempts on one sentence agree.
 *
 * @property distinct number of different transcripts
 * @property differingPairs pairs of attempts whose transcripts differ, out of [pairs]
 * @property modalCount attempts that produced the most frequent transcript
 */
data class Consistency(
    val attempts: Int,
    val distinct: Int,
    val pairs: Int,
    val differingPairs: Int,
    val modalCount: Int,
)

/**
 * Alignment and error rates, following `benchmarks/voice/tools/voice_metrics.py` and the
 * `score_text` function of `voice_score.py`: Levenshtein with unit costs, the table filled from
 * the start and traced back from the end, and among equal costs match or substitution first, then
 * deletion, then insertion. CER is counted over code points after all spaces are removed.
 */
object VoiceBenchMetrics {
    const val DELETED = "(deleted)"

    /** Above this many table cells the character alignment is skipped instead of risking memory. */
    const val MAX_CELLS = 16_000_000L

    private const val BACK_OK: Byte = 1
    private const val BACK_SUB: Byte = 2
    private const val BACK_DEL: Byte = 3
    private const val BACK_INS: Byte = 4

    fun <T> align(ref: List<T>, hyp: List<T>): List<AlignOp> =
        alignBy(ref.size, hyp.size) { i, j -> ref[i] == hyp[j] }

    fun counts(ops: List<AlignOp>, referenceLength: Int): ErrorCounts = ErrorCounts(
        substitutions = ops.count { it.kind == AlignKind.SUB },
        insertions = ops.count { it.kind == AlignKind.INS },
        deletions = ops.count { it.kind == AlignKind.DEL },
        reference = referenceLength,
    )

    fun score(reference: String, hypothesis: String, profile: VoiceBenchNormalizer.Profile): TextScore {
        val ref = VoiceBenchNormalizer.words(reference, profile)
        val hyp = VoiceBenchNormalizer.words(hypothesis, profile)
        val ops = align(ref, hyp)
        return TextScore(profile, ref, hyp, ops, counts(ops, ref.size), charCounts(ref, hyp))
    }

    private fun charCounts(ref: List<String>, hyp: List<String>): ErrorCounts? {
        val a = ref.joinToString("").codePoints().toArray()
        val b = hyp.joinToString("").codePoints().toArray()
        if ((a.size + 1L) * (b.size + 1L) > MAX_CELLS) return null
        return counts(alignBy(a.size, b.size) { i, j -> a[i] == b[j] }, a.size)
    }

    private inline fun alignBy(rows: Int, cols: Int, same: (Int, Int) -> Boolean): List<AlignOp> {
        require((rows + 1L) * (cols + 1L) <= Int.MAX_VALUE.toLong()) { "texts are too long to align" }
        val width = cols + 1
        val back = ByteArray((rows + 1) * width)
        var above = IntArray(width)
        var here = IntArray(width)
        for (i in 0..rows) {
            for (j in 0..cols) {
                if (i == 0 && j == 0) {
                    here[0] = 0
                    continue
                }
                var best = Int.MAX_VALUE
                var step: Byte = 0
                if (i > 0 && j > 0) {
                    if (same(i - 1, j - 1)) {
                        best = above[j - 1]
                        step = BACK_OK
                    } else {
                        best = above[j - 1] + 1
                        step = BACK_SUB
                    }
                }
                if (i > 0 && above[j] + 1 < best) {
                    best = above[j] + 1
                    step = BACK_DEL
                }
                if (j > 0 && here[j - 1] + 1 < best) {
                    best = here[j - 1] + 1
                    step = BACK_INS
                }
                here[j] = best
                back[i * width + j] = step
            }
            val swap = above
            above = here
            here = swap
        }
        val ops = ArrayList<AlignOp>(maxOf(rows, cols))
        var i = rows
        var j = cols
        while (i > 0 || j > 0) {
            when (back[i * width + j]) {
                BACK_OK -> ops.add(AlignOp(AlignKind.OK, --i, --j))
                BACK_SUB -> ops.add(AlignOp(AlignKind.SUB, --i, --j))
                BACK_DEL -> ops.add(AlignOp(AlignKind.DEL, --i, -1))
                else -> ops.add(AlignOp(AlignKind.INS, -1, --j))
            }
        }
        ops.reverse()
        return ops
    }

    /** The words of both sides in alignment order, for the expected and actual lines. */
    fun diff(score: TextScore): List<DiffToken> = score.ops.map { op ->
        when (op.kind) {
            AlignKind.OK -> DiffToken(DiffKind.MATCH, score.refWords[op.ref], score.hypWords[op.hyp])
            AlignKind.SUB -> DiffToken(DiffKind.WRONG, score.refWords[op.ref], score.hypWords[op.hyp])
            AlignKind.DEL -> DiffToken(DiffKind.MISSING, score.refWords[op.ref], null)
            AlignKind.INS -> DiffToken(DiffKind.INSERTED, null, score.hypWords[op.hyp])
        }
    }

    /**
     * Effect of a later stage on every reference word, as the scorer's stage contribution counts
     * it. Both scores must be against the same reference in the same profile.
     */
    fun compareStages(before: TextScore, after: TextScore): StageComparison {
        require(before.refWords == after.refWords) { "stages must be scored against the same reference" }
        val statusBefore = wordStatus(before)
        val statusAfter = wordStatus(after)
        val effects = before.refWords.mapIndexed { index, word ->
            val (okBefore, gotBefore) = statusBefore.getValue(index)
            val (okAfter, gotAfter) = statusAfter.getValue(index)
            val effect = when {
                okBefore && !okAfter -> StageEffect.BROKEN
                okAfter && !okBefore -> StageEffect.FIXED
                okBefore -> StageEffect.KEPT_CORRECT
                gotBefore != gotAfter -> StageEffect.CHANGED_STILL_WRONG
                else -> StageEffect.KEPT_WRONG
            }
            WordEffect(index, word, gotBefore, gotAfter, effect)
        }
        return StageComparison(
            effects = effects,
            insertionsBefore = before.words.insertions,
            insertionsAfter = after.words.insertions,
            errorChange = after.words.errors - before.words.errors,
        )
    }

    private fun wordStatus(score: TextScore): Map<Int, Pair<Boolean, String>> {
        val status = HashMap<Int, Pair<Boolean, String>>()
        for (op in score.ops) {
            if (op.ref < 0) continue
            status[op.ref] = (op.kind == AlignKind.OK) to (if (op.hyp >= 0) score.hypWords[op.hyp] else DELETED)
        }
        return status
    }

    fun spread(values: List<Double>): Spread? {
        if (values.isEmpty()) return null
        val mean = values.sum() / values.size
        val deviation = if (values.size < 2) null else {
            sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
        }
        return Spread(values.size, mean, values.min(), values.max(), deviation)
    }

    /** Agreement between the given transcripts, compared exactly as given. */
    fun consistency(transcripts: List<String>): Consistency {
        val groups = transcripts.groupingBy { it }.eachCount()
        val n = transcripts.size
        val pairs = n * (n - 1) / 2
        val agreeing = groups.values.sumOf { it * (it - 1) / 2 }
        return Consistency(n, groups.size, pairs, pairs - agreeing, groups.values.maxOrNull() ?: 0)
    }
}

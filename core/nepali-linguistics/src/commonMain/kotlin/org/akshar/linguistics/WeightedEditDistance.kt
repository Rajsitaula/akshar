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
 * Weighted Damerau-Levenshtein distance (optimal string alignment variant) on UTF-16 code units.
 * Shared by [EnglishWordEngine] and [NepaliAutocorrectEngine].
 */
internal object WeightedEditDistance {

    /** Returned when the distance exceeds the requested bound. */
    const val EXCEEDED: Double = Double.MAX_VALUE

    /** Sentinel passed as `previous` to insertion/deletion callbacks at index 0 (no prior char). */
    const val NO_PREV_CHAR: Char = '\u0000'

    /**
     * Distance between [a] and [b]. [substitution] gives the cost of replacing one character by
     * another (never called with equal characters), [insertion]/[deletion] the cost of adding a
     * character of [b] / dropping a character of [a] (the neighbouring character or [NO_PREV_CHAR]
     * is passed unboxed so a doubled letter can be cheaper), and [transposition] the cost of
     * swapping two adjacent characters. Returns [EXCEEDED] as soon as every alignment costs more
     * than [maxCost].
     */
    inline fun distance(
        a: String,
        b: String,
        maxCost: Double,
        substitution: (Char, Char) -> Double,
        insertion: (c: Char, previous: Char) -> Double,
        deletion: (c: Char, previous: Char) -> Double,
        transposition: Double,
    ): Double {
        val m = b.length
        return distance(
            a = a,
            b = b,
            maxCost = maxCost,
            buf0 = DoubleArray(m + 1),
            buf1 = DoubleArray(m + 1),
            buf2 = DoubleArray(m + 1),
            substitution = substitution,
            insertion = insertion,
            deletion = deletion,
            transposition = transposition,
        )
    }

    /**
     * Zero-allocation variant of [distance] that reuses caller-provided row scratch buffers
     * (`buf0`, `buf1`, `buf2`, each of length at least `b.length + 1`).
     */
    inline fun distance(
        a: String,
        b: String,
        maxCost: Double,
        buf0: DoubleArray,
        buf1: DoubleArray,
        buf2: DoubleArray,
        substitution: (Char, Char) -> Double,
        insertion: (c: Char, previous: Char) -> Double,
        deletion: (c: Char, previous: Char) -> Double,
        transposition: Double,
    ): Double {
        val n = a.length
        val m = b.length
        var prevPrev = buf0
        var prev = buf1
        var cur = buf2
        prev[0] = 0.0
        for (j in 1..m) prev[j] = prev[j - 1] + insertion(b[j - 1], if (j >= 2) b[j - 2] else NO_PREV_CHAR)
        for (i in 1..n) {
            val ca = a[i - 1]
            val prevA = if (i >= 2) a[i - 2] else NO_PREV_CHAR
            val delCost = deletion(ca, prevA)
            cur[0] = prev[0] + delCost
            var rowMin = cur[0]
            for (j in 1..m) {
                val cb = b[j - 1]
                var best = prev[j - 1] + (if (ca == cb) 0.0 else substitution(ca, cb))
                val del = prev[j] + delCost
                if (del < best) best = del
                val ins = cur[j - 1] + insertion(cb, if (j >= 2) b[j - 2] else NO_PREV_CHAR)
                if (ins < best) best = ins
                if (i >= 2 && j >= 2 && ca == b[j - 2] && a[i - 2] == cb && ca != cb) {
                    val t = prevPrev[j - 2] + transposition
                    if (t < best) best = t
                }
                cur[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxCost) return EXCEEDED
            val tmp = prevPrev
            prevPrev = prev
            prev = cur
            cur = tmp
        }
        val d = prev[m]
        return if (d > maxCost) EXCEEDED else d
    }
}

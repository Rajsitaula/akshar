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

import java.util.Locale

/** How numbers are written on the screen. A value that was not measured is never shown as 0. */
object VoiceBenchFormat {
    const val NOT_MEASURED = VoiceBenchExport.NOT_MEASURED

    fun ms(value: Double?): String = when {
        value == null -> NOT_MEASURED
        value >= 10_000.0 -> String.format(Locale.ROOT, "%.1f s", value / 1000.0)
        value >= 1000.0 -> String.format(Locale.ROOT, "%.2f s", value / 1000.0)
        else -> String.format(Locale.ROOT, "%.0f ms", value)
    }

    fun seconds(value: Double): String = String.format(Locale.ROOT, "%.2f s", value)

    fun megabytes(value: Double?): String =
        if (value == null) NOT_MEASURED else String.format(Locale.ROOT, "%.1f MB", value)

    fun factor(value: Double?): String = if (value == null) NOT_MEASURED else String.format(Locale.ROOT, "%.3f", value)

    /** An error rate as a percentage. A rate has no value when the reference is empty. */
    fun percent(rate: Double?): String =
        if (rate == null) "no reference" else String.format(Locale.ROOT, "%.1f%%", rate * 100.0)

    /** For example `WER 25.0% (S 1, I 0, D 0 of 4 words)`. */
    fun errors(label: String, counts: ErrorCounts?, unit: String): String {
        if (counts == null) return "$label $NOT_MEASURED (text too long to align on the phone)"
        return "$label ${percent(counts.rate)} (S ${counts.substitutions}, I ${counts.insertions}, " +
            "D ${counts.deletions} of ${counts.reference} $unit)"
    }

    fun rateSpread(spread: Spread?): String {
        if (spread == null) return NOT_MEASURED
        val deviation = if (spread.stdDev == null) "" else ", sd ${percent(spread.stdDev)}"
        return "mean ${percent(spread.mean)}, min ${percent(spread.min)}, max ${percent(spread.max)}$deviation, " +
            "n ${spread.n}"
    }

    fun msSpread(spread: Spread?): String {
        if (spread == null) return NOT_MEASURED
        val deviation = if (spread.stdDev == null) "" else ", sd ${ms(spread.stdDev)}"
        return "mean ${ms(spread.mean)}, min ${ms(spread.min)}, max ${ms(spread.max)}$deviation, n ${spread.n}"
    }

    /** For example `2 different texts in 4 attempts (3 of 6 pairs differ)`. */
    fun consistency(value: Consistency): String = when {
        value.attempts < 2 -> "one attempt, nothing to compare"
        value.distinct == 1 -> "the same text in all ${value.attempts} attempts"
        else -> "${value.distinct} different texts in ${value.attempts} attempts " +
            "(${value.differingPairs} of ${value.pairs} pairs differ)"
    }

    /** Minutes, seconds and tenths, for the running clock. */
    fun clock(elapsedMs: Double): String {
        val tenths = (elapsedMs / 100.0).toLong().coerceAtLeast(0)
        return String.format(Locale.ROOT, "%d:%02d.%d", tenths / 600, tenths / 10 % 60, tenths % 10)
    }

    fun bytes(count: Long): String = when {
        count >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", count / (1024.0 * 1024.0))
        else -> String.format(Locale.ROOT, "%.0f kB", count / 1024.0)
    }
}

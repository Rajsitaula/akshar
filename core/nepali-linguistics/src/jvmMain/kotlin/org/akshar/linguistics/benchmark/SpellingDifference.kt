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

package org.akshar.linguistics.benchmark

/**
 * How two Devanagari words differ, by the classes of spelling confusion the measurements report.
 * A tool for counting: it names the difference and judges neither word.
 */
internal enum class SpellingDifference {
    SAME,

    /** Short against long `i`, as a sign or a letter. */
    I_LENGTH,

    /** Short against long `u`, as a sign or a letter. */
    U_LENGTH,

    /** With or without the sign of long `a`, or `a` against long `a` as letters. */
    A_LENGTH,

    /** One sibilant against another. */
    SIBILANT,

    /** Dental against retroflex `n`. */
    NA_NNA,

    /** `b` against `v`. */
    BA_VA,

    /** Chandrabindu against anusvara. */
    NASAL_SIGN,

    /** A halant, or a joiner that only changes the shape of a conjunct, present or absent. */
    HALANT_OR_CONJUNCT,

    /** Two or more of the classes above together. */
    SEVERAL,

    /** One character more or less, of no class above. */
    MISSING_OR_EXTRA,

    /** Anything else: another word. */
    OTHER;

    companion object {
        private val SINGLE: List<Pair<SpellingDifference, (Char) -> Char?>> = listOf(
            I_LENGTH to { c -> if (c == '\u0940') '\u093F' else if (c == '\u0908') '\u0907' else c },
            U_LENGTH to { c -> if (c == '\u0942') '\u0941' else if (c == '\u090A') '\u0909' else c },
            A_LENGTH to { c -> if (c == '\u093E') null else if (c == '\u0906') '\u0905' else c },
            SIBILANT to { c -> if (c == '\u0936' || c == '\u0937') '\u0938' else c },
            NA_NNA to { c -> if (c == '\u0923') '\u0928' else c },
            BA_VA to { c -> if (c == '\u0935') '\u092C' else c },
            NASAL_SIGN to { c -> if (c == '\u0901') '\u0902' else c },
            HALANT_OR_CONJUNCT to { c -> if (c == '\u094D' || c == '\u200C' || c == '\u200D') null else c },
        )

        private fun fold(word: String, rule: (Char) -> Char?): String {
            val out = StringBuilder(word.length)
            for (c in word) rule(c)?.let { out.append(it) }
            return out.toString()
        }

        private fun foldAll(word: String): String {
            var folded = word
            for ((_, rule) in SINGLE) folded = fold(folded, rule)
            return folded
        }

        /** `true` when [longer] is [shorter] with one character added. */
        private fun isOneMore(longer: String, shorter: String): Boolean {
            if (longer.length != shorter.length + 1) return false
            var i = 0
            while (i < shorter.length && longer[i] == shorter[i]) i++
            return longer.regionMatches(i + 1, shorter, i, shorter.length - i)
        }

        /** The class of the difference between [first] and [second]. */
        fun of(first: String, second: String): SpellingDifference {
            if (first == second) return SAME
            for ((kind, rule) in SINGLE) if (fold(first, rule) == fold(second, rule)) return kind
            if (foldAll(first) == foldAll(second)) return SEVERAL
            if (isOneMore(first, second) || isOneMore(second, first)) return MISSING_OR_EXTRA
            return OTHER
        }
    }
}

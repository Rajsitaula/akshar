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
 * Pure Kotlin Multiplatform canonicalization helpers for on-device personalization.
 *
 * Separates two forms:
 * - [normalizeDisplay] keeps the spelling the user saved or committed (trimmed, Devanagari
 *   combining marks and nukta forms canonicalized, orphan leading/trailing joiners stripped),
 *   without rewriting explicit eyelash-ra encodings (`ऱ्` vs `र्‍`).
 * - [lookupKey] produces the deduplication and map lookup key by additionally rewriting alternate
 *   eyelash-ra (`ऱ्`) to preferred Nepali eyelash-ra (`र्‍`), stripping any orphan joiners, and
 *   lowercasing.
 */
object PersonalizationNormalizer {

    /**
     * Canonical display text preserving the user's saved spelling: trims whitespace, runs
     * [DevanagariUnicodeComposer.normalizeDevanagari], and strips orphan leading/trailing
     * `ZWJ`/`ZWNJ` while preserving medial joiners. Does not rewrite eyelash-ra encoding.
     */
    fun normalizeDisplay(text: String): String {
        val len = text.length
        if (len == 0) return text
        val first = text[0]
        val last = text[len - 1]
        if (isCleanEdgeChar(first) && isCleanEdgeChar(last) && DevanagariUnicodeComposer.isAlreadyCanonical(text)) {
            return text
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = DevanagariUnicodeComposer.normalizeDevanagari(trimmed)
        return stripOrphanJoiners(normalized)
    }

    /**
     * Case-insensitive deduplication and lookup key used across every [UserLexiconOverlay] map:
     * trims whitespace, runs [DevanagariUnicodeComposer.normalizeDevanagari] and
     * [DevanagariUnicodeComposer.toPreferredEyelashRa], strips orphan leading/trailing
     * `ZWJ`/`ZWNJ` (keeping medial ones), and lowercases.
     */
    fun lookupKey(text: String): String {
        if (isAlreadyLookupKey(text)) return text
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = DevanagariUnicodeComposer.normalizeDevanagari(trimmed)
        val unifiedEyelash = DevanagariUnicodeComposer.toPreferredEyelashRa(normalized)
        return stripOrphanJoiners(unifiedEyelash).lowercase()
    }

    /**
     * Single-pass allocation-free check for whether [lookupKey] would return [text] unchanged.
     * Non-ASCII, non-Devanagari characters conservatively fall back to the slow path.
     */
    internal fun isAlreadyLookupKey(text: String): Boolean {
        val len = text.length
        if (len == 0) return true
        if (text[0] <= ' ' || text[len - 1] <= ' ') return false
        for (i in 0 until len) {
            val c = text[i]
            if (c >= '\u0080') return isAlreadyNonAsciiLookupKey(text, i)
            if (c in 'A'..'Z') return false
        }
        return true
    }

    private fun isAlreadyNonAsciiLookupKey(text: String, start: Int): Boolean {
        val len = text.length
        val first = text[0]
        if (first == DevanagariScript.ZWJ || first == DevanagariScript.ZWNJ) return false
        val last = text[len - 1]
        if (last == DevanagariScript.ZWJ || last == DevanagariScript.ZWNJ) return false
        var prevRank = -1
        for (i in start until len) {
            val c = text[i]
            if (c < '\u0080') {
                if (c in 'A'..'Z') return false
                prevRank = -1
            } else if (c in '\u0900'..'\u097F') {
                if (c in '\u0958'..'\u095F') return false
                if (c == DevanagariScript.LETTER_RRA && i + 1 < len && text[i + 1] == DevanagariScript.VIRAMA) {
                    return false
                }
                val rank = DevanagariUnicodeComposer.devanagariBlockMarkRank(c)
                if (rank < 0) {
                    prevRank = -1
                } else {
                    if (rank < prevRank) return false
                    if (rank == 0 && prevRank < 0 && i > 0 &&
                        DevanagariUnicodeComposer.isComposableNuktaBase(text[i - 1])
                    ) {
                        return false
                    }
                    prevRank = rank
                }
            } else if (c == DevanagariScript.ZWJ || c == DevanagariScript.ZWNJ) {
                prevRank = -1
            } else if (c in '\uA8E0'..'\uA8F1') {
                prevRank = 3
            } else if (c in '\uA8F2'..'\uA8FF') {
                prevRank = -1
            } else {
                return false
            }
        }
        return true
    }

    private fun isCleanEdgeChar(c: Char): Boolean =
        (c > ' ' && c < '\u0080') || (c in '\u0900'..'\u097F')

    /**
     * The case-folded form of a Romanized input, the form personal choices are learned and looked up
     * under: trimmed, and the Latin letters `A` to `Z` in lower case. Only those letters change, so
     * the result does not depend on the device language and other text passes through as it is.
     */
    fun romanInputKey(romanInput: String): String {
        val len = romanInput.length
        if (len == 0) return romanInput
        val trimmed = if (isCleanEdgeChar(romanInput[0]) && isCleanEdgeChar(romanInput[len - 1])) {
            romanInput
        } else {
            romanInput.trim()
        }
        var hasUpper = false
        for (i in 0 until trimmed.length) {
            if (trimmed[i] in 'A'..'Z') {
                hasUpper = true
                break
            }
        }
        if (!hasUpper) return trimmed
        val folded = CharArray(trimmed.length)
        for (i in 0 until trimmed.length) {
            val c = trimmed[i]
            folded[i] = if (c in 'A'..'Z') c + ('a' - 'A') else c
        }
        return folded.concatToString()
    }

    /**
     * Strips orphan leading and trailing `ZWJ`/`ZWNJ` (and any exposed surrounding whitespace)
     * while preserving valid medial joiners (such as `र्‍` in `गर्‍यो` or `क्‍ष`).
     */
    fun stripOrphanJoiners(text: String): String {
        var start = 0
        var end = text.length
        while (start < end && (text[start].isWhitespace() || DevanagariScript.isJoiner(text[start]))) {
            start++
        }
        while (end > start && (text[end - 1].isWhitespace() || DevanagariScript.isJoiner(text[end - 1]))) {
            end--
        }
        return if (start == 0 && end == text.length) text else text.substring(start, end)
    }
}

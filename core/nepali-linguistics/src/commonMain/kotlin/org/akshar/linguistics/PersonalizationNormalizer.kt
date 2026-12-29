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
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = DevanagariUnicodeComposer.normalizeDevanagari(trimmed)
        val unifiedEyelash = DevanagariUnicodeComposer.toPreferredEyelashRa(normalized)
        return stripOrphanJoiners(unifiedEyelash).lowercase()
    }

    /**
     * The case-folded form of a Romanized input, the form personal choices are learned and looked up
     * under: trimmed, and the Latin letters `A` to `Z` in lower case. Only those letters change, so
     * the result does not depend on the device language and other text passes through as it is.
     */
    fun romanInputKey(romanInput: String): String {
        val trimmed = romanInput.trim()
        if (trimmed.none { it in 'A'..'Z' }) return trimmed
        val folded = StringBuilder(trimmed.length)
        for (c in trimmed) folded.append(if (c in 'A'..'Z') c + ('a' - 'A') else c)
        return folded.toString()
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

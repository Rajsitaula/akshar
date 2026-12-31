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

package dev.patrickgold.florisboard.ime.smartphrase

import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.RomanizedSentenceTransliterator

/** Where a [SmartPhraseError] is displayed inside the Smart Phrase editor form. */
enum class SmartPhraseErrorTarget {
    TEXT,
    NEPALI_SHORTCUT,
    ROMAN_SHORTCUT,
    SHORTCUTS,
    FORM,
}

/** Pure helpers for [SmartPhrasePanel] and [SmartPhraseEditorActivity] so JVM tests cover them. */
object SmartPhrasePanelModel {
    private const val ELLIPSIS = "\u2026"
    private const val DEVANAGARI_VIRAMA = '\u094D'
    private const val ZWNJ = '\u200C'
    private const val ZWJ = '\u200D'
    private val WHITESPACE_RUN = Regex("\\s+")
    private val BLANK_LINES_RUN = Regex("\\n{2,}")

    /** Maps [error] to the form field or banner that should display it. */
    fun errorTarget(error: SmartPhraseError): SmartPhraseErrorTarget = when (error) {
        SmartPhraseError.EmptyText,
        SmartPhraseError.TextTooLong,
        -> SmartPhraseErrorTarget.TEXT

        SmartPhraseError.NoShortcut -> SmartPhraseErrorTarget.SHORTCUTS

        is SmartPhraseError.ShortcutHasSpace -> error.field.toErrorTarget()
        is SmartPhraseError.ShortcutTooLong -> error.field.toErrorTarget()
        is SmartPhraseError.ShortcutTaken -> error.field.toErrorTarget()

        SmartPhraseError.TooManyPhrases,
        SmartPhraseError.NotSaved,
        SmartPhraseError.NotFound,
        -> SmartPhraseErrorTarget.FORM
    }

    /** Returns `true` when editing [editedField] should clear an existing [error]. */
    fun shouldClearErrorOnEdit(error: SmartPhraseError?, editedField: SmartPhraseField): Boolean {
        if (error == null) return false
        return when (errorTarget(error)) {
            SmartPhraseErrorTarget.TEXT -> editedField == SmartPhraseField.TEXT
            SmartPhraseErrorTarget.NEPALI_SHORTCUT -> editedField == SmartPhraseField.NEPALI_SHORTCUT
            SmartPhraseErrorTarget.ROMAN_SHORTCUT -> editedField == SmartPhraseField.ROMAN_SHORTCUT
            SmartPhraseErrorTarget.SHORTCUTS ->
                editedField == SmartPhraseField.NEPALI_SHORTCUT || editedField == SmartPhraseField.ROMAN_SHORTCUT
            SmartPhraseErrorTarget.FORM -> true
        }
    }

    /**
     * Single-line preview with whitespace collapsed and truncated at most [maxChars] code units
     * without splitting a UTF-16 surrogate pair or a Devanagari combining/conjunct cluster.
     */
    fun singleLinePreview(text: String, maxChars: Int = 40): String {
        if (maxChars <= 0) return ""
        val collapsed = text.trim().replace(WHITESPACE_RUN, " ")
        if (collapsed.length <= maxChars) return collapsed
        var end = maxChars
        while (end > 0 && (isClusterContinuation(collapsed[end]) || isClusterJoinerPrefix(collapsed[end - 1]))) {
            end--
        }
        if (end == 0) {
            end = if (collapsed[0].isHighSurrogate() && collapsed.length > 1) 2 else 1
        }
        return collapsed.substring(0, end).trimEnd() + ELLIPSIS
    }

    /**
     * Clean preview for the two-line phrase row in [SmartPhrasePanel]: keeps intentional line
     * breaks while removing leading/trailing blank lines so multiline phrases remain legible.
     */
    fun listRowPreview(text: String): String {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) return ""
        return normalized.replace(BLANK_LINES_RUN, "\n")
    }

    /**
     * Searches [index] for [query] and, when [query] contains Latin letters, also searches the
     * Devanagari readings produced by [transliterate]. Direct matches (with shortcut prefix matches
     * first) come before transliterated matches, without duplicates.
     */
    fun search(
        index: SmartPhraseIndex,
        query: String,
        transliterate: (String) -> List<String> = { emptyList() },
    ): List<SmartPhrase> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return index.phrases
        val seen = LinkedHashSet<SmartPhrase>()
        seen.addAll(index.search(trimmed))
        if (containsAsciiLetter(trimmed)) {
            for (reading in transliterate(trimmed)) {
                if (reading.isNotBlank()) {
                    seen.addAll(index.search(reading))
                }
            }
        }
        return seen.toList()
    }

    /**
     * Produces offline Devanagari search readings for a Roman [query] via [transliterator].
     * Call off the main thread.
     */
    fun transliterateQuery(
        query: String,
        transliterator: RomanizedNepaliTransliterator,
    ): List<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !containsAsciiLetter(trimmed)) return emptyList()
        val results = LinkedHashSet<String>()
        if (trimmed.any { it.isWhitespace() }) {
            val sentence = RomanizedSentenceTransliterator(transliterator)
                .transliterate(trimmed, maxCandidates = 5)
            if (sentence.output != trimmed && containsDevanagari(sentence.output)) {
                results.add(sentence.output)
            }
            for (token in sentence.tokens) {
                if (!token.isWord) continue
                for (candidate in token.candidates) {
                    if (!candidate.isVerbatim && containsDevanagari(candidate.text)) {
                        results.add(candidate.text)
                    }
                }
            }
        } else {
            val candidates = transliterator.transliterate(
                romanizedWord = trimmed,
                maxCandidates = 5,
            )
            for (candidate in candidates) {
                if (!candidate.isVerbatim && containsDevanagari(candidate.text)) {
                    results.add(candidate.text)
                }
            }
        }
        return results.toList()
    }

    private fun SmartPhraseField.toErrorTarget(): SmartPhraseErrorTarget = when (this) {
        SmartPhraseField.TEXT -> SmartPhraseErrorTarget.TEXT
        SmartPhraseField.NEPALI_SHORTCUT -> SmartPhraseErrorTarget.NEPALI_SHORTCUT
        SmartPhraseField.ROMAN_SHORTCUT -> SmartPhraseErrorTarget.ROMAN_SHORTCUT
    }

    private fun isClusterContinuation(ch: Char): Boolean {
        if (ch.isLowSurrogate() || ch == DEVANAGARI_VIRAMA || ch == ZWNJ || ch == ZWJ) return true
        return when (ch.category) {
            CharCategory.NON_SPACING_MARK,
            CharCategory.COMBINING_SPACING_MARK,
            CharCategory.ENCLOSING_MARK,
            -> true
            else -> false
        }
    }

    private fun isClusterJoinerPrefix(ch: Char): Boolean =
        ch.isHighSurrogate() || ch == DEVANAGARI_VIRAMA || ch == ZWNJ || ch == ZWJ

    private fun containsAsciiLetter(text: String): Boolean =
        text.any { it in 'a'..'z' || it in 'A'..'Z' }

    private fun containsDevanagari(text: String): Boolean =
        text.any { it in '\u0900'..'\u097F' }
}

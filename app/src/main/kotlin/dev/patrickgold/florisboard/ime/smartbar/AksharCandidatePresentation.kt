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

package dev.patrickgold.florisboard.ime.smartbar

import dev.patrickgold.florisboard.ime.nlp.ClipboardSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.EmojiSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SmartPhraseSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestions

/**
 * Semantic presentation roles for items displayed in [CandidatesRow], enabling crisp visual
 * distinction between auto-commit primary suggestions, secondary suggestions, and verbatim
 * literal tokens while preserving clean readability on narrow (320-360dp) screens.
 */
enum class CandidateVisualRole {
    PRIMARY_AUTO_COMMIT,
    SECONDARY,
    VERBATIM,
    CLIPBOARD,
    EMOJI,
    SMART_PHRASE,
}

object AksharCandidatePresentation {
    private const val VERBATIM_OPEN_QUOTE = "\u201C"
    private const val VERBATIM_CLOSE_QUOTE = "\u201D"

    /**
     * Classifies a [SuggestionCandidate] into its visual and accessibility role.
     */
    fun classifyRole(candidate: SuggestionCandidate): CandidateVisualRole {
        return when (candidate) {
            is SmartPhraseSuggestionCandidate -> CandidateVisualRole.SMART_PHRASE
            is ClipboardSuggestionCandidate -> CandidateVisualRole.CLIPBOARD
            is EmojiSuggestionCandidate -> CandidateVisualRole.EMOJI
            else -> when {
                candidate.isEligibleForAutoCommit -> CandidateVisualRole.PRIMARY_AUTO_COMMIT
                candidate is WordSuggestionCandidate &&
                    !candidate.isEligibleForUserRemoval &&
                    candidate.secondaryText.isNullOrBlank() -> CandidateVisualRole.VERBATIM
                else -> CandidateVisualRole.SECONDARY
            }
        }
    }

    /**
     * Formats the display label shown on a candidate chip. Verbatim Latin/Devanagari tokens are
     * wrapped in subtle typographic quotes so users can immediately distinguish "keep literal"
     * from active transliteration or autocorrection suggestions without losing horizontal space.
     */
    fun formatDisplayLabel(
        candidate: SuggestionCandidate,
        role: CandidateVisualRole = classifyRole(candidate),
    ): String {
        val raw = candidate.text.toString()
        return when (role) {
            CandidateVisualRole.VERBATIM -> if (raw.isNotEmpty()) {
                "$VERBATIM_OPEN_QUOTE$raw$VERBATIM_CLOSE_QUOTE"
            } else {
                raw
            }
            CandidateVisualRole.SMART_PHRASE -> SmartPhraseSuggestions.previewLabel(raw)
            else -> raw
        }
    }

    /**
     * Returns a sanitized secondary label for display inside a candidate chip, or `null` whenever
     * the secondary text is blank, duplicates [primaryText] (case-insensitively), or is merely a
     * redundant same-script prefix of [primaryText] (such as `"hel"` under `"hello"` or `"नेपा"`
     * under `"नेपाल"`). Emoji candidates retain their descriptive name label.
     */
    fun sanitizeSecondaryText(
        primaryText: CharSequence,
        secondaryText: CharSequence?,
        role: CandidateVisualRole = CandidateVisualRole.SECONDARY,
    ): String? {
        val primary = primaryText.toString().trim()
        val secondary = secondaryText?.toString()?.trim().orEmpty()
        if (secondary.isEmpty()) return null
        if (secondary.equals(primary, ignoreCase = true)) return null
        if (role != CandidateVisualRole.EMOJI && primary.startsWith(secondary, ignoreCase = true)) {
            return null
        }
        return secondary
    }

    /**
     * Computes the optional secondary label emitted by Romanized Nepali transliteration providers.
     * Shows the Latin source token ONLY when transliterating across scripts into a distinct word
     * (e.g. `नमस्ते` / `namaste`), never for verbatim tokens, case-only matches (e.g. `Hello` /
     * `hello`), or English code-switch completions (`meeting` / `meet`).
     */
    fun romanizedSecondaryText(
        candidateText: String,
        rawTyped: String,
        isVerbatim: Boolean,
    ): String? {
        if (isVerbatim) return null
        return sanitizeSecondaryText(
            primaryText = candidateText,
            secondaryText = rawTyped,
            role = CandidateVisualRole.PRIMARY_AUTO_COMMIT,
        )
    }

    /**
     * Determines whether a candidate chip should render its secondary label. Guarantees duplicate
     * or redundant secondary text is never stacked beneath the primary label, and suppresses
     * non-primary secondary lines in 3-column [CandidatesDisplayMode.CLASSIC] mode to avoid
     * vertical crowding of tall Devanagari matras.
     */
    fun shouldShowSecondaryText(
        candidate: SuggestionCandidate,
        role: CandidateVisualRole = classifyRole(candidate),
        displayMode: CandidatesDisplayMode = CandidatesDisplayMode.DYNAMIC,
        totalVisibleCandidates: Int = 1,
    ): Boolean {
        val sanitized = sanitizeSecondaryText(candidate.text, candidate.secondaryText, role)
            ?: return false
        if (sanitized.isEmpty()) return false
        return when (role) {
            CandidateVisualRole.EMOJI -> true
            CandidateVisualRole.PRIMARY_AUTO_COMMIT -> true
            CandidateVisualRole.SECONDARY -> !(displayMode == CandidatesDisplayMode.CLASSIC && totalVisibleCandidates >= 3)
            CandidateVisualRole.VERBATIM,
            CandidateVisualRole.CLIPBOARD,
            CandidateVisualRole.SMART_PHRASE,
            -> false
        }
    }

    /**
     * Formats a concise label for the 1-tap Undo chip after an automatic transliteration or
     * autocorrection commit so both committed and original tokens stay readable on narrow screens.
     */
    fun formatUndoChipSummary(committedText: String, rawTypedText: String, maxTokenChars: Int = 14): String {
        val committed = abbreviate(committedText, maxTokenChars)
        val raw = abbreviate(rawTypedText, maxTokenChars)
        return "$committed \u2192 $raw"
    }

    private fun abbreviate(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take((maxChars - 1).coerceAtLeast(1)) + "\u2026"
    }
}

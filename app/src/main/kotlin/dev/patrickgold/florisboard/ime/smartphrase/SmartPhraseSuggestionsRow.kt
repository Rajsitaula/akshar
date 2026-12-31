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

import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.SmartPhraseSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate

/** Result of looking up an auto-commit candidate from a fresh Romanized suggestion row. */
sealed interface AutoCommitRowLookup {
    /** Row contained active-provider candidates; commit [candidate] (or nothing when `null`). */
    data class Resolved(val candidate: SuggestionCandidate?) : AutoCommitRowLookup

    /** Row was missing or had no active-provider candidates; caller must resolve synchronously. */
    data object FallbackToSync : AutoCommitRowLookup
}

/**
 * Pure helpers that place a [SmartPhraseSuggestionCandidate] first in a suggestion row and verify
 * that auto-commit selection on Space, Enter, and punctuation ignores it completely.
 */
object SmartPhraseSuggestionsRow {
    /** Places [smartPhrase] before every word, date, and emoji candidate while keeping the rest as is. */
    fun buildRow(
        smartPhrase: SmartPhraseSuggestionCandidate?,
        baseRow: List<SuggestionCandidate>,
    ): List<SuggestionCandidate> {
        if (smartPhrase == null) return baseRow
        return buildList(baseRow.size + 1) {
            add(smartPhrase)
            addAll(baseRow)
        }
    }

    /**
     * Replaces any existing [SmartPhraseSuggestionCandidate] in [candidates] with [smartPhrase]
     * (or removes it when `null`), preserving every other candidate in its exact order.
     */
    fun replaceInRow(
        candidates: List<SuggestionCandidate>,
        smartPhrase: SmartPhraseSuggestionCandidate?,
    ): List<SuggestionCandidate> {
        val hasExisting = candidates.any { it is SmartPhraseSuggestionCandidate }
        if (!hasExisting && smartPhrase == null) return candidates
        if (smartPhrase != null &&
            candidates.firstOrNull() == smartPhrase &&
            candidates.count { it is SmartPhraseSuggestionCandidate } == 1
        ) {
            return candidates
        }
        val others = if (hasExisting) {
            candidates.filterNot { it is SmartPhraseSuggestionCandidate }
        } else {
            candidates
        }
        return buildRow(smartPhrase, others)
    }

    /**
     * Selects the auto-commit candidate from a fresh Romanized [SuggestionRowStore] row.
     *
     * Smart Phrase candidates have no source provider and are never eligible for auto-commit, so
     * Space, Enter, and punctuation behave identically with or without a leading Smart Phrase.
     */
    fun selectAutoCommitFromFreshRow(
        row: List<SuggestionCandidate>?,
        activeProviderId: String,
    ): AutoCommitRowLookup {
        val matching = row?.filter {
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = it.sourceProvider?.providerId,
                activeSubtypeProviderId = activeProviderId,
            )
        }
        if (matching.isNullOrEmpty()) return AutoCommitRowLookup.FallbackToSync
        return AutoCommitRowLookup.Resolved(matching.firstOrNull { it.isEligibleForAutoCommit })
    }

    /**
     * Selects the auto-commit candidate from [candidates] for non-Romanized subtypes.
     *
     * Smart Phrase candidates are never eligible for auto-commit and have no source provider.
     */
    fun selectAutoCommitFromCandidates(
        candidates: List<SuggestionCandidate>,
        activeProviderId: String,
        autoCorrectEnabled: Boolean,
    ): SuggestionCandidate? {
        if (!autoCorrectEnabled) return null
        return candidates.firstOrNull { candidate ->
            candidate.isEligibleForAutoCommit &&
                AksharInputPolicy.isCandidateMatchingActiveSubtype(
                    candidateProviderId = candidate.sourceProvider?.providerId,
                    activeSubtypeProviderId = activeProviderId,
                )
        }
    }
}

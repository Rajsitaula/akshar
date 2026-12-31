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

package dev.patrickgold.florisboard.ime.nlp

import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestionsRow
import java.util.concurrent.atomic.AtomicLong

/**
 * The newest candidate row together with the text it was built for, as one unit.
 *
 * Rows are built on background threads and read by the space bar on the main thread. Space may use
 * a row only for exactly the word, context and learned data it was built from ([freshRow]); in
 * every other case the caller computes the candidate of the current word itself.
 */
class SuggestionRowStore {
    /** Everything a Romanized row depends on. */
    data class Key(
        val subtypeId: Long,
        val composing: String,
        val previousWords: Pair<String?, String?>,
        val canUsePersonalData: Boolean,
        val overlayVersion: Long,
    )

    private class Row(
        val sequence: Long,
        val subtypeId: Long,
        val key: Key?,
        val candidates: List<SuggestionCandidate>,
    )

    private val requests = AtomicLong(0L)
    private val lock = Any()
    @Volatile
    private var row: Row = Row(0L, Long.MIN_VALUE, null, emptyList())

    fun newRequest(): Long = requests.incrementAndGet()

    fun isNewestRequest(sequence: Long): Boolean = sequence == requests.get()

    /** Stores the row of request [sequence] unless a newer request has already stored one. */
    fun publish(sequence: Long, subtypeId: Long, key: Key?, candidates: List<SuggestionCandidate>): Boolean =
        synchronized(lock) {
            if (sequence < row.sequence) return@synchronized false
            row = Row(sequence, subtypeId, key, candidates)
            true
        }

    /**
     * Replaces the candidates of the row of request [sequence] if it is still the newest one and
     * [mayReplace], which runs the given swap, agrees.
     */
    fun refine(
        sequence: Long,
        candidates: List<SuggestionCandidate>,
        mayReplace: (swap: () -> Unit) -> Boolean,
    ): Boolean = synchronized(lock) {
        val current = row
        current.sequence == sequence && isNewestRequest(sequence) &&
            mayReplace { row = Row(sequence, current.subtypeId, current.key, candidates) }
    }

    fun candidatesFor(subtypeId: Long): List<SuggestionCandidate> =
        row.let { if (it.subtypeId == subtypeId) it.candidates else emptyList() }

    /**
     * Replaces any leading [SmartPhraseSuggestionCandidate] in the active row of [subtypeId] with
     * [smartPhrase] (or removes it when `null`), keeping the request sequence, Romanized [Key],
     * and all other candidates untouched.
     */
    fun updateSmartPhrase(
        subtypeId: Long,
        smartPhrase: SmartPhraseSuggestionCandidate?,
    ): Boolean = synchronized(lock) {
        val current = row
        if (current.subtypeId != subtypeId) {
            if (smartPhrase == null) return@synchronized false
            row = Row(current.sequence, subtypeId, key = null, candidates = listOf(smartPhrase))
            return@synchronized true
        }
        val updated = SmartPhraseSuggestionsRow.replaceInRow(current.candidates, smartPhrase)
        if (updated == current.candidates) return@synchronized false
        row = Row(current.sequence, current.subtypeId, current.key, updated)
        true
    }

    /** The row built for exactly [key], or `null` when it is missing or outdated. Takes no lock. */
    fun freshRow(key: Key): List<SuggestionCandidate>? = row.let { if (it.key == key) it.candidates else null }
}

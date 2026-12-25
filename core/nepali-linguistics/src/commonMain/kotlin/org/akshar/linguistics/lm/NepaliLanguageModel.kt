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

package org.akshar.linguistics.lm

/**
 * A word-level statistical language model for Nepali text, shared by every feature that needs to
 * know how likely a word is after the words before it: the voice decoder, next-word prediction,
 * autocorrect ranking, transliteration and glide candidate ranking.
 *
 * All scores are natural-log probabilities (never positive, never negative infinity).
 *
 * A context is an opaque [Long] state, so a beam search can carry one per hypothesis without
 * allocating. Obtain the first state from [startState] and advance with [nextState]. A state is
 * only meaningful for the model instance that produced it.
 *
 * Implementations are immutable after construction and safe to share between threads.
 */
interface NepaliLanguageModel {
    /** Highest n-gram order stored, for example 3 for a trigram model. */
    val order: Int

    /** Number of known words, [UNKNOWN] included. Word ids are in `0 until vocabularySize`. */
    val vocabularySize: Int

    /** The state at the start of a sentence. */
    val startState: Long

    /** The id of [word] (NFC, as written in running text), or [UNKNOWN]. */
    fun wordId(word: CharSequence): Int

    /** The word with this id, or null for [UNKNOWN] and ids out of range. */
    fun wordOf(id: Int): String?

    /**
     * ln P(word | state). For [UNKNOWN] this is the probability mass the model reserves for all
     * unseen words in this context; see [unknownWordLogProb] for a score that depends on the
     * spelling of the unseen word.
     */
    fun logProb(state: Long, wordId: Int): Float

    /** The state after [wordId] was appended to [state]. */
    fun nextState(state: Long, wordId: Int): Long

    /** ln P(end of sentence | state). */
    fun logProbEnd(state: Long): Float

    /**
     * ln P(word | state) for a word the model does not know, taking its spelling into account, so
     * that a well-formed unseen name is not scored like noise. The default spreads the unknown
     * mass without looking at the spelling.
     */
    fun unknownWordLogProb(state: Long, word: CharSequence): Float = logProb(state, UNKNOWN)

    /**
     * The most likely next words after [state], best first, at most [limit]. [UNKNOWN] is never
     * returned.
     */
    fun predict(state: Long, limit: Int): List<NepaliWordPrediction>

    companion object {
        /** The id of every word the model does not know. */
        const val UNKNOWN: Int = 0
    }
}

/** One predicted next word with its natural-log probability. */
data class NepaliWordPrediction(val wordId: Int, val word: String, val logProb: Float)

/**
 * ln P(words) as a sentence, without the end-of-sentence term. Unknown words are scored with
 * [NepaliLanguageModel.unknownWordLogProb].
 */
fun NepaliLanguageModel.sequenceLogProb(words: List<String>): Float {
    var state = startState
    var total = 0f
    for (word in words) {
        val id = wordId(word)
        total += if (id == NepaliLanguageModel.UNKNOWN) unknownWordLogProb(state, word) else logProb(state, id)
        state = nextState(state, id)
    }
    return total
}

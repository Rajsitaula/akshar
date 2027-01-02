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

import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology
import kotlin.math.exp
import kotlin.math.ln

/** Which words of the model may fill empty next-word slots. */
enum class ModelNextWordRule {
    /** Only a word the lexicon lists or reads as a regular form, judged by the eligibility policy. */
    LEXICON_WORDS,

    /**
     * Also a word only the model knows. Such a word has no tier and no offensive flag, so nothing
     * but the user's block list can keep it away. Kept for measurement; not the default.
     */
    ANY_MODEL_WORD,
}

/**
 * How typing uses the language model. The values were chosen on the development sets; see
 * `docs/linguistics/LANGUAGE_MODEL.md`, section 10.
 */
data class TypingLanguageModelConfig(
    /** Fill next-word slots the shipped predictor leaves empty. */
    val fillNextWords: Boolean = true,
    val nextWordRule: ModelNextWordRule = ModelNextWordRule.LEXICON_WORDS,
    /**
     * Fill only when the model has seen the previous word with something after it. Without that
     * the model can only name the most frequent words of the language, whatever was written.
     */
    val nextWordNeedsSeenContext: Boolean = true,
    /** How many of the model's predictions are looked at to fill the slots. */
    val nextWordScan: Int = 48,
    /** Score added to a Romanized candidate per unit of context evidence (natural log). 0 turns it off. */
    val romanContextWeight: Double = DEFAULT_ROMAN_CONTEXT_WEIGHT,
    /** The evidence of one candidate is cut at this value, so its score rises by weight times cap at most. */
    val romanContextCap: Double = DEFAULT_ROMAN_CONTEXT_CAP,
    /** Only the best candidates by their own score are looked at. */
    val romanContextCandidates: Int = 16,
    /**
     * A spelling replacement made without the user asking stands only when the model finds the
     * replacement more probable here than the word as typed, by at least this much (natural log).
     * Zero asks only that the typed word is not the more probable of the two.
     */
    val replacementMargin: Double = DEFAULT_REPLACEMENT_MARGIN,
) {
    companion object {
        const val DEFAULT_ROMAN_CONTEXT_WEIGHT: Double = 0.0
        const val DEFAULT_ROMAN_CONTEXT_CAP: Double = 4.0
        const val DEFAULT_REPLACEMENT_MARGIN: Double = 0.0

        /** Next-word slots are filled; Romanized candidates are left alone. */
        val DEFAULT: TypingLanguageModelConfig = TypingLanguageModelConfig()
    }
}

/**
 * The typing side of the word language model: what next-word prediction and Romanized candidate
 * ranking ask of a [NepaliLanguageModel]. It wraps the one model object of the keyboard (the same
 * object the voice decoder uses), holds no vocabulary of its own and learns nothing: the model is
 * read-only, and the user's own words stay in the [UserLexiconOverlay].
 *
 * The model is an addition behind the shipped tables, never a replacement:
 *
 * - [fillNextWords] only adds candidates after those of the shipped predictor, and only words the
 *   eligibility policy allows for [LexiconFeature.NEXT_WORD_PREDICTION].
 * - [addContextEvidence] raises the score of a Romanized candidate by a bounded amount, and only
 *   when the model has seen that word after the previous words.
 *
 * Callers pass `null` instead of an instance in a password field or any other field where no
 * suggestion may be shown; every engine method then behaves exactly as it does without a model.
 */
class NepaliTypingLanguageModel(
    val model: NepaliLanguageModel,
    val config: TypingLanguageModelConfig = TypingLanguageModelConfig.DEFAULT,
) {
    /**
     * The state after the one or two words before the cursor. Whether a sentence starts before
     * them is not known here, so the history starts empty. [NO_HISTORY] when the model has no
     * continuation for these words.
     */
    fun stateAfter(previousPrevious: String?, previous: String?): Long {
        var state = NO_HISTORY
        if (previous == null) return state
        if (previousPrevious != null) state = model.nextState(state, idOf(previousPrevious))
        return model.nextState(state, idOf(previous))
    }

    private fun idOf(word: String): Int =
        model.wordId(DevanagariUnicodeComposer.normalizeDevanagari(word.trim()))

    /**
     * [offered] followed by the model's most probable next words until [maxCandidates] are
     * reached. The words of [offered] keep their order and their confidence; a filled word never
     * has a higher confidence than the word before it. Returns [offered] itself when nothing is
     * added.
     */
    fun fillNextWords(
        offered: List<TransliterationCandidate>,
        maxCandidates: Int,
        previous: String,
        previousPrevious: String?,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
    ): List<TransliterationCandidate> {
        if (!config.fillNextWords || offered.size >= maxCandidates) return offered
        val state = stateAfter(previousPrevious, previous)
        if (config.nextWordNeedsSeenContext && state == NO_HISTORY) return offered
        var out: ArrayList<TransliterationCandidate>? = null
        var ceiling = offered.lastOrNull()?.confidence ?: 1.0
        for (prediction in model.predict(state, config.nextWordScan)) {
            val word = prediction.word
            if (!NepaliLmText.isModelWord(word)) continue
            if (offered.any { it.text == word } || out?.any { it.text == word } == true) continue
            if (overlay?.isBlocked(word) == true) continue
            // A stored word and a regular form of one are judged alike, as the shipped predictor does.
            val use = NepaliMorphology.recognise(word, lexicon, overlay)
                .eligibility(LexiconFeature.NEXT_WORD_PREDICTION, allowPossiblyOffensive)?.use
            if (use == null) {
                if (config.nextWordRule != ModelNextWordRule.ANY_MODEL_WORD) continue
            } else if (use < CandidateUse.PENALIZED) {
                continue
            }
            ceiling = minOf(ceiling, exp(prediction.logProb.toDouble()))
            val filled = out ?: ArrayList(offered).also { out = it }
            filled.add(TransliterationCandidate(word, ceiling, isAutoCommit = false))
            if (filled.size >= maxCandidates) break
        }
        return out ?: offered
    }

    /**
     * How much more likely [word] is after the history of [state] than with no history, as a
     * difference of natural logarithms, or zero when it is not more likely. The frequency of the
     * word itself cancels out, which matters because the caller's own score already has it.
     *
     * Only what the model has seen counts. A word it does not know, and a word it knows but has
     * not seen after this history, give zero: a model of a few megabytes has not seen most
     * correct pairs, so absence is no evidence against a reading. (Scoring an unknown word by the
     * share of unknown words after the history was measured and dropped: it lifted spellings that
     * are not words above listed words.)
     */
    fun contextEvidence(state: Long, word: String): Double {
        if (state == NO_HISTORY) return 0.0
        val id = model.wordId(word)
        if (id == NepaliLanguageModel.UNKNOWN) return 0.0
        val lift = model.logProb(state, id) - model.logProb(NO_HISTORY, id)
        return if (lift > 0f) lift.toDouble() else 0.0
    }

    /**
     * How often the model has read [word], with no history, on a logarithmic scale: `ln(1 + n)`,
     * where `n` is close to the number of times the word stands in the text the model was built
     * from. Zero for a word the model does not know, so absence never counts against a spelling.
     *
     * For ranking spellings no lexicon lists, names above all. A listed word has its own frequency.
     */
    fun spellingEvidence(word: String): Double {
        val id = model.wordId(word)
        if (id == NepaliLanguageModel.UNKNOWN) return 0.0
        return ln(1.0 + exp(model.logProb(NO_HISTORY, id).toDouble() - SEEN_ONCE_LOG_PROB))
    }

    /**
     * Adds the context evidence of the model to the [scores] of Romanized candidates, in place.
     *
     * One rule for every word: `score += weight * min(evidence, cap)` with [contextEvidence].
     * Nothing changes when there is no previous word, when the model has no continuation for the
     * previous words, when it has not seen any of the candidates after them, or when the weight
     * is zero. No score is lowered, and a candidate that leads another by more than
     * `weight * cap` cannot be overtaken.
     */
    fun addContextEvidence(scores: MutableMap<String, Double>, previous: String?, previousPrevious: String?) {
        val weight = config.romanContextWeight
        if (weight <= 0.0 || previous == null || scores.size < 2) return
        val state = stateAfter(previousPrevious, previous)
        if (state == NO_HISTORY) return
        val cap = config.romanContextCap
        val best = scores.entries
            .sortedWith(
                Comparator { a, b ->
                    val vCmp = b.value.compareTo(a.value)
                    if (vCmp != 0) vCmp else a.key.compareTo(b.key)
                },
            )
            .take(config.romanContextCandidates)
            .map { it.key }
        for (word in best) {
            if (!DevanagariUnicodeComposer.containsDevanagari(word)) continue
            val evidence = minOf(contextEvidence(state, word), cap)
            if (evidence > 0.0) scores[word] = scores.getValue(word) + weight * evidence
        }
    }

    /**
     * Whether the words before the cursor let [replacement] take the place of [typed] without the
     * user asking: the model must find the replacement more probable after them than the typed
     * word, by [TypingLanguageModelConfig.replacementMargin]. A word the model does not know is
     * scored as an unknown word, and with no previous word the two are compared with no history.
     *
     * This is asked only about a replacement the spelling corrector has already decided on. It
     * proposes nothing and ranks nothing, so the most probable word is never preferred to a word
     * the lexicon recognizes.
     */
    fun replacementStands(
        typed: String,
        replacement: String,
        previous: String?,
        previousPrevious: String?,
    ): Boolean {
        val state = stateAfter(previousPrevious, previous)
        val gain = logProbOf(state, replacement) - logProbOf(state, typed)
        return gain.toDouble() >= config.replacementMargin
    }

    private fun logProbOf(state: Long, word: String): Float {
        val id = model.wordId(word)
        if (id == NepaliLanguageModel.UNKNOWN) return model.unknownWordLogProb(state, word)
        return model.logProb(state, id)
    }

    companion object {
        /** The state of an unknown history. */
        const val NO_HISTORY: Long = 0L

        /**
         * ln P(word) of a word read about once in the text of the shipped model: the median of
         * `ln P(word) - ln(count)` over the words read at least twenty times.
         */
        private const val SEEN_ONCE_LOG_PROB: Double = -15.13
    }
}

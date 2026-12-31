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

import org.akshar.linguistics.context.PreviousWordKinds
import org.akshar.linguistics.context.RomanContextConfig
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.numbers.NepaliNumberEngine

/**
 * Conservative Devanagari word completion and next-word prediction for the traditional (Bakaman)
 * layout. Suggestions are never auto-committed.
 *
 * Optional per-call [UserLexiconOverlay] support (Phase 2): the shortcut expansion of the exact
 * prefix is offered first, personal words are boosted and completed, and blocked words are never
 * offered. Possibly offensive lexicon entries are filtered unless `allowPossiblyOffensive` is `true`.
 * With the default arguments the behaviour is identical to Phase 1.
 *
 * Which lexicon entries may be suggested is asked of [NepaliCoreLexicon.eligibilityOf]:
 * [LexiconFeature.WORD_COMPLETION] for completions (a penalized entry must make up
 * [LexiconEligibilityConfig.completionMargin]) and [LexiconFeature.NEXT_WORD_PREDICTION] for
 * next words (only ordinary candidates are predicted). A word the user has taught the keyboard
 * outranks its tier.
 *
 * Optional language model: when a call is given a [NepaliTypingLanguageModel], next-word slots
 * that the tables above leave empty are filled with the model's most probable words under the
 * same eligibility rule ([NepaliTypingLanguageModel.fillNextWords]). The shipped predictions come
 * first and are not reordered. Without a model every result is exactly what it was.
 *
 * After a number or a quantifier ([PreviousWordKinds.isNumber]) the words the number engine
 * supplies there ([NepaliNumberEngine.isFollower]) are not ranked by their lexicon weight alone,
 * because the dictionary build takes that weight from their uses that do not follow a number: a
 * completion gets the follower boost of [RomanContextConfig] on this ranking's scale, and next
 * words of the same pair weight keep the number engine's order.
 */
class NepaliWordPredictor(private val lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default()) {

    /**
     * Completions of the Devanagari word being typed. A blank prefix falls back to
     * [predictNextWords] when [previousNepaliWord] is known.
     */
    fun predictCompletions(
        devanagariPrefix: String,
        previousNepaliWord: String? = null,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        previousPreviousNepaliWord: String? = null,
        languageModel: NepaliTypingLanguageModel? = null,
    ): List<TransliterationCandidate> {
        if (maxCandidates <= 0) return emptyList()
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val prefix = DevanagariUnicodeComposer.normalizeDevanagari(devanagariPrefix.trim())
        val previous = previousNepaliWord?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
        val prevPrev = previousPreviousNepaliWord?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
        if (prefix.isEmpty()) {
            return if (previous != null) {
                predictNextWords(
                    previous,
                    maxCandidates,
                    activeOverlay,
                    allowPossiblyOffensive,
                    prevPrev,
                    languageModel,
                )
            } else {
                emptyList()
            }
        }
        val expansion = if (maxCandidates >= 2) activeOverlay?.expansionFor(prefix) else null
        if (!DevanagariUnicodeComposer.containsDevanagari(prefix)) {
            return if (expansion != null) listOf(TransliterationCandidate(expansion, 1.0, isAutoCommit = false)) else emptyList()
        }

        // Only the most frequent matches, context successors and personal words can rank in the top
        // [maxCandidates], so the candidate pool stays small even for a 50,000+ word lexicon.
        val pool = LinkedHashMap<String, Int>()
        val penalizedWords = HashSet<String>()
        val judged = HashSet<String>()
        val rejected = HashSet<String>()
        for (e in lexicon.wordsWithPrefix(prefix, maxCandidates + POOL_MARGIN)) {
            judged.add(e.word)
            val use = lexicon
                .eligibilityOf(e, LexiconFeature.WORD_COMPLETION, allowPossiblyOffensive, activeOverlay)
                .use
            if (use < CandidateUse.PENALIZED) {
                // Remembered, so that the context below cannot bring the word back.
                rejected.add(e.word)
                continue
            }
            pool[e.word] = e.frequency
            if (use == CandidateUse.PENALIZED) penalizedWords.add(e.word)
        }
        val mweWeights: Map<String, Int>
        if (previous != null) {
            for ((w, _) in lexicon.nextWordsForContext(prevPrev, previous)) {
                if (w.startsWith(prefix)) pool[w] = maxOf(pool[w] ?: 0, lexicon.frequencyOf(w))
            }
            val mweNext = lexicon.mweNextWords(previous, POOL_MARGIN)
            mweWeights = if (mweNext.isEmpty()) emptyMap() else mweNext.toMap()
            for ((w, _) in mweNext) {
                if (w.startsWith(prefix) && DevanagariUnicodeComposer.containsDevanagari(w)) {
                    pool[w] = maxOf(pool[w] ?: 0, lexicon.frequencyOf(w))
                }
            }
            activeOverlay?.userNextWords(previous, POOL_MARGIN)?.forEach { (w, _) ->
                if (w.startsWith(prefix) && DevanagariUnicodeComposer.containsDevanagari(w)) {
                    pool[w] = maxOf(pool[w] ?: 0, lexicon.frequencyOf(w))
                }
            }
        } else {
            mweWeights = emptyMap()
        }
        activeOverlay?.personalWordsWithPrefix(prefix)?.forEach { p ->
            if (DevanagariUnicodeComposer.containsDevanagari(p.word)) {
                pool[p.word] = maxOf(pool[p.word] ?: 0, p.frequency)
                penalizedWords.remove(p.word)
            }
        }

        val completionMargin = lexicon.eligibility.completionMargin
        val afterNumber = previous != null && PreviousWordKinds.isNumber(previous)
        val scored = pool.entries.filter { (w, _) ->
            // Words that came from the context or from the user, not from the prefix range, are
            // judged here. A word the lexicon does not list is the user's own and is kept.
            val allowed = w in judged || lexicon.eligibilityOf(
                w,
                LexiconFeature.WORD_COMPLETION,
                allowPossiblyOffensive,
                activeOverlay,
            )?.isSuggestible != false
            allowed && w !in rejected && activeOverlay?.isBlocked(w) != true
        }.map { (w, freq) ->
            var s = COMPLETION_FREQUENCY_WEIGHT * frequencyNorm(freq)
            if (afterNumber && NepaliNumberEngine.isFollower(w)) s += COMPLETION_FOLLOWER_BOOST
            if (w in penalizedWords) s -= completionMargin
            if (w == prefix) s -= 0.5
            if (previous != null) {
                val bw = lexicon.bigramWeight(previous, w)
                if (bw > 0) s += 1.5 + bw / 100.0
                if (prevPrev != null) {
                    val tw = lexicon.trigramWeight(prevPrev, previous, w)
                    if (tw > 0) s += 2.0 + 1.2 * tw / 100.0
                }
                val mw = mweWeights[w] ?: 0
                if (mw > 0) {
                    val mweNorm = if (mw <= 100) mw / 100.0 else 1.0 + ((mw.coerceAtMost(255) - 100) / 155.0) * 0.25
                    s += 1.0 + 0.65 * mweNorm
                }
                if (activeOverlay != null) {
                    val ubw = activeOverlay.userBigramWeight(previous, w)
                    if (ubw > 0) s += 1.2 + ubw / 100.0
                }
            }
            if (activeOverlay != null) {
                val personalEntry = activeOverlay.personalWord(w)
                val personalBoost = when {
                    personalEntry == null -> 0.0
                    personalEntry.isExplicit -> EXPLICIT_PERSONAL_BOOST
                    else -> LEARNED_PERSONAL_BOOST
                }
                val usageBoost = activeOverlay.wordUsageBoost(w).coerceAtMost(MAX_USAGE_BOOST)
                val totalPersonalBoost = (personalBoost + usageBoost).coerceAtMost(MAX_TOTAL_PERSONAL_BOOST)
                if (totalPersonalBoost > 0.0) s += totalPersonalBoost
            }
            w to s
        }.sortedWith(
            Comparator { a, b ->
                val sCmp = b.second.compareTo(a.second)
                if (sCmp != 0) sCmp else a.first.compareTo(b.first)
            },
        ).take(if (expansion != null) maxCandidates - 1 else maxCandidates)

        val conf = softmax(scored.map { it.second })
        val body = scored.mapIndexed { i, (w, _) -> TransliterationCandidate(w, conf[i], isAutoCommit = false) }
        return if (expansion != null) listOf(TransliterationCandidate(expansion, 1.0, isAutoCommit = false)) + body else body
    }

    /**
     * Words that typically follow [previousNepaliWord] (and optional [previousPreviousNepaliWord]),
     * strongest first. With a [languageModel], slots that are still empty are filled from it.
     */
    fun predictNextWords(
        previousNepaliWord: String,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        previousPreviousNepaliWord: String? = null,
        languageModel: NepaliTypingLanguageModel? = null,
    ): List<TransliterationCandidate> {
        if (maxCandidates <= 0) return emptyList()
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val previous = DevanagariUnicodeComposer.normalizeDevanagari(previousNepaliWord.trim())
        if (previous.isEmpty()) return emptyList()
        val prevPrev = previousPreviousNepaliWord?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
        val shipped = shippedNextWords(previous, prevPrev, maxCandidates, activeOverlay, allowPossiblyOffensive)
        if (languageModel == null) return shipped
        return languageModel.fillNextWords(
            offered = shipped,
            maxCandidates = maxCandidates,
            previous = previous,
            previousPrevious = prevPrev,
            lexicon = lexicon,
            overlay = activeOverlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
        )
    }

    /**
     * The next words without a language model: pairs, triples and phrases of the shipped tables,
     * the user's own pairs, and the followers of a number. The model only fills what these leave.
     */
    private fun shippedNextWords(
        previous: String,
        prevPrev: String?,
        maxCandidates: Int,
        activeOverlay: UserLexiconOverlay?,
        allowPossiblyOffensive: Boolean,
    ): List<TransliterationCandidate> {
        val combined = lexicon.nextWordWeights(prevPrev, previous)
        for ((w, mw) in lexicon.mweNextWords(previous, maxCandidates * 2)) {
            combined[w] = (combined[w] ?: 0) + scaledPhraseWeight(mw)
        }
        activeOverlay?.userNextWords(previous, maxCandidates * 2)?.forEach { (w, ubw) ->
            combined[w] = (combined[w] ?: 0) + ubw
        }

        // After a number: the classifiers and units Nepali puts there (`जना`, `वटा`, `रुपैयाँ`), from the
        // number engine's small table. They only fill the row: a word that is already a shipped or a
        // learned continuation keeps its own weight, and the table's weight is low, so a learned
        // continuation of ordinary strength stays in front.
        val followers = NepaliNumberEngine.followers(previous, maxCandidates)
        for (i in followers.indices) {
            if (followers[i] !in combined) combined[followers[i]] = (NUMBER_FOLLOWER_WEIGHT - i).coerceAtLeast(1)
        }

        // Grammatical auxiliary backoff for verified Nepali verb participles (`-िरहेको`, `-एको`, `-दै`)
        // when no lexical bigram/trigram/MWE continuations exist yet.
        if (combined.isEmpty()) {
            if (!isParticipleExpectingAuxiliary(previous)) return emptyList()
            for ((aux, weight) in PARTICIPLE_AUXILIARIES) {
                if (NepaliMorphology.isRecognised(aux, lexicon)) combined[aux] = weight
            }
        }

        // Reuse each dictionary lookup for both filtering and tie-breaking. A word the lexicon
        // does not list comes from the user's own typing and is kept.
        val ranked = ArrayList<NextWord>(combined.size)
        for ((word, weight) in combined) {
            if (activeOverlay?.isBlocked(word) == true) continue
            // A stored word and a regular form of one are judged alike; the form has a derived weight.
            val known = NepaliMorphology.recognise(word, lexicon, activeOverlay)
            val use = known.eligibility(LexiconFeature.NEXT_WORD_PREDICTION, allowPossiblyOffensive)?.use
            if (use != null && use < CandidateUse.PENALIZED) continue
            ranked.add(NextWord(word, weight, known.weight))
        }
        ranked.sortWith(
            Comparator { a, b ->
                val wCmp = b.weight.compareTo(a.weight)
                if (wCmp != 0) return@Comparator wCmp
                val fCmp = b.frequency.compareTo(a.frequency)
                if (fCmp != 0) fCmp else a.word.compareTo(b.word)
            },
        )
        keepFollowerOrderAfterNumber(ranked, previous)
        val next = ranked.take(maxCandidates)
        val total = next.sumOf { it.weight }.toDouble()
        return next.map {
            TransliterationCandidate(it.word, if (total > 0) it.weight / total else 0.0, isAutoCommit = false)
        }
    }

    private class NextWord(val word: String, val weight: Int, val frequency: Int)

    /**
     * After a number, followers of the same weight stand in the number engine's order, not in the
     * order of their lexicon weights: those weights say how usual a word is where no number
     * stands before it. Only the places that followers hold within one run of equal weights are
     * refilled; no other word moves, and nothing moves after a word that is not a number.
     */
    private fun keepFollowerOrderAfterNumber(ranked: MutableList<NextWord>, previous: String) {
        if (ranked.size < 2 || !PreviousWordKinds.isNumber(previous)) return
        var order: List<String>? = null
        var start = 0
        while (start < ranked.size) {
            var end = start + 1
            while (end < ranked.size && ranked[end].weight == ranked[start].weight) end++
            if (end - start > 1) {
                val places = (start until end).filter { NepaliNumberEngine.isFollower(ranked[it].word) }
                if (places.size > 1) {
                    val engineOrder = order
                        ?: NepaliNumberEngine.followers(previous, FOLLOWER_ORDER_LIMIT).also { order = it }
                    val inOrder = places.map { ranked[it] }.sortedBy { next ->
                        engineOrder.indexOf(next.word).let { if (it < 0) Int.MAX_VALUE else it }
                    }
                    for (i in places.indices) ranked[places[i]] = inOrder[i]
                }
            }
            start = end
        }
    }

    private fun isParticipleExpectingAuxiliary(word: String): Boolean {
        val split = NepaliMorphologyEngine.decomposeDevanagari(word, lexicon) ?: return false
        return split.second in PARTICIPLE_SUFFIXES
    }

    internal companion object {
        /**
         * The weight of a counted pair of the dictionary file (typically 1..100 from the AKD1
         * compiler, up to 255) on the scale of the pairs written in the source: 15..80, so strong
         * explicit pairs and triples lead while natural phrase continuations surface.
         */
        internal fun scaledPhraseWeight(weight: Int): Int {
            val clamped = weight.coerceIn(1, 255)
            return if (clamped <= 100) 15 + (clamped * 50) / 100 else 65 + ((clamped - 100) * 15) / 155
        }

        private const val POOL_MARGIN = 32

        /**
         * The weight of the first number follower; each later one gets one less. Shipped bigram weights
         * run from 1 to 100 with a median of 16, so an ordinary learned continuation outranks every follower.
         */
        const val NUMBER_FOLLOWER_WEIGHT = 12

        /** More than the number engine can offer after one number: its whole order is asked. */
        private const val FOLLOWER_ORDER_LIMIT = 64

        /** The weight of `frequencyNorm` in the score of a completion. */
        private const val COMPLETION_FREQUENCY_WEIGHT = 2.0

        /** What a completion that is a follower of numbers gains after a number (see the class docs). */
        private val COMPLETION_FOLLOWER_BOOST: Double =
            RomanContextConfig.numberFollowerBoostFor(COMPLETION_FREQUENCY_WEIGHT)
        // Bounded personalization boosts for Devanagari completion (total cap +1.15).
        // Explicit (manually added) words keep the +1.0 they had before learning existed.
        const val EXPLICIT_PERSONAL_BOOST = 1.0
        const val LEARNED_PERSONAL_BOOST = 0.50
        const val MAX_USAGE_BOOST = 0.60
        const val MAX_TOTAL_PERSONAL_BOOST = 1.15

        val PARTICIPLE_SUFFIXES: Set<String> = setOf(
            "इरहेको", "इरहेका", "इरहेकी", "दै", "एको", "एका", "एकी",
        )

        val PARTICIPLE_AUXILIARIES: List<Pair<String, Int>> = listOf(
            "छ" to 55,
            "थियो" to 45,
            "छैन" to 40,
            "छन्" to 35,
            "छु" to 30,
        )
    }
}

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

import org.akshar.linguistics.DevanagariScript.ANUSVARA
import org.akshar.linguistics.DevanagariScript.CANDRABINDU
import org.akshar.linguistics.DevanagariScript.NUKTA
import org.akshar.linguistics.DevanagariScript.VIRAMA
import org.akshar.linguistics.DevanagariScript.ZWJ
import org.akshar.linguistics.DevanagariScript.ZWNJ
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliLmText
import org.akshar.linguistics.numbers.NepaliNumberEngine
import kotlin.math.abs

/**
 * Context-aware second pass that repairs non-words left behind by Nepali speech recognition, using
 * both left and right sentence context from a [NepaliLanguageModel].
 *
 * Safety rules (never broken):
 * - Off whenever [languageModel] is `null` or knows fewer than [Config.minLanguageModelWords] words.
 * - A word known to the lexicon, morphology, user overlay or language model is never replaced, even
 *   if a neighbour is much more frequent in context. Rare words, names, numbers, English tokens and
 *   user words stay byte-identical.
 * - Tokens that [NepaliPadayog] splits or joins with a neighbour are left for that stage.
 * - For a remaining Devanagari non-word, candidates come from:
 *   1. close alternatives from the decoder's kept hypotheses ([Rival], within [Config.maxScoreGap]);
 *   2. one same-sound or near-sound edit (at least [Config.minLetters] base letters), plus one
 *      aspiration or single-vowel confusion (at least [Config.minExtraConfusionLetters] base letters).
 * - Every candidate must be an eligible known word that the language model also knows, and is
 *   scored with both left and right context (`ln P(w_i | w_{i-2}, w_{i-1})` plus the next two words
 *   and end-of-segment probability). A confusion candidate replaces the non-word only when it beats
 *   keeping the non-word by [Config.minLmGain] and beats any runner-up by [Config.minRunnerUpMargin].
 * - Deterministic, stateless, zero logging, zero stored text, and bounded per segment.
 */
object NepaliVoiceContextCorrector {

    /**
     * One alternative transcript of the same segment from the decoder's kept hypotheses.
     *
     * @property words whitespace-separated words of the rival (after boundary rules).
     * @property scoreGap non-negative score gap (`topScore - rivalScore`) from the decoder search.
     */
    data class Rival(
        val words: List<String>,
        val scoreGap: Double,
    )

    /**
     * Thresholds and work caps chosen on FLEURS Nepali `dev` (half A checked on half B and the
     * reverse, with the pruned `open-sa` language model).
     */
    data class Config(
        /** Models with fewer words than this are not consulted (matches decoder guard). */
        val minLanguageModelWords: Int = 50_000,
        /** Maximum decoder score gap (`topScore - rivalScore`) for a kept rival to contribute. */
        val maxScoreGap: Double = 1.0,
        /** Whether 1-to-2 splits and 2-to-1 merges from close rivals may repair a non-word span. */
        val allowMultiWordRivals: Boolean = true,
        /** Minimum base letters for same-sound and near-sound edit candidates. */
        val minLetters: Int = 3,
        /** Minimum base letters for aspiration and single-vowel swap edit candidates. */
        val minExtraConfusionLetters: Int = 4,
        /** Minimum left+right LM log-probability gain for a confusion candidate over keeping the token. */
        val minLmGain: Double = 2.0,
        /** Minimum score lead over the second-best confusion candidate. */
        val minRunnerUpMargin: Double = 1.0,
        /** Maximum non-word positions inspected in one segment, bounding per-segment latency. */
        val maxRepairsPerSegment: Int = 8,
        /** Tokens longer than this are skipped by confusion edit generation. */
        val maxWordLength: Int = 24,
        /** Maximum confusion candidates collected for one non-word. */
        val maxCandidatesPerWord: Int = 32,
        /** Maximum rival hypotheses aligned per segment. */
        val maxRivals: Int = 7,
        /** Segments longer than this skip rival DP alignment to keep worst-case work bounded. */
        val maxSegmentWordsForAlignment: Int = 96,
    ) {
        companion object {
            val DEFAULT: Config = Config()
        }
    }

    private const val SIBILANTS = "शषस"
    private const val MATRAS = "ािीुूेैोौृ"
    private const val HALF_FIRST = "रनमसतकदपलषचजबगटशणधव"
    private const val SUBJOINED = "यरवलतथदधनमटठकषसपचछ"
    private const val IND_VOWELS = "अआइईउऊएऐओऔ"

    private const val SAME_SOUND_COST = 0.3
    private const val VOWEL_PAIR_COST = 0.55
    private const val NEAR_SWAP_COST = 0.6
    private const val NEAR_MATRA_COST = 0.65
    private const val NEAR_CONJUNCT_COST = 0.75
    private const val EXTRA_CONFUSION_COST = 0.85
    private const val MAX_CANDIDATE_LENGTH = 32
    private const val MAX_CONVERGENCE_PASSES = 2

    private class SpanCandidate(
        val spanLen: Int,
        val replacement: List<String>,
        val penalty: Double,
        val fromNbest: Boolean,
        val keyText: String,
    )

    /**
     * Convenience entry point for string segments (used on the recogniser worker thread). Returns
     * [text] unchanged when no language model is active or no non-word passes the evidence gates.
     */
    fun repairText(
        text: String,
        contextText: String,
        lexicon: NepaliCoreLexicon,
        languageModel: NepaliLanguageModel?,
        rivals: List<Rival> = emptyList(),
        overlay: UserLexiconOverlay? = null,
        allowOffensive: Boolean = false,
        config: Config = Config.DEFAULT,
    ): String {
        if (text.isEmpty() || languageModel == null || languageModel.vocabularySize < config.minLanguageModelWords) {
            return text
        }
        val words = splitWhitespace(text)
        if (words.isEmpty()) return text
        val context = if (contextText.isEmpty()) emptyList() else splitWhitespace(contextText)
        val changed = repairSegment(words, context, lexicon, languageModel, rivals, overlay, allowOffensive, config)
        return if (changed) words.joinToString(" ") else text
    }

    /**
     * Repairs non-words in [words] in place using [languageModel] and optional [rivals]. Returns
     * `true` if any word changed. [context] holds preceding words of the open sentence and is read
     * only as left context at the start of [words].
     */
    fun repairSegment(
        words: MutableList<String>,
        context: List<String>,
        lexicon: NepaliCoreLexicon,
        languageModel: NepaliLanguageModel?,
        rivals: List<Rival> = emptyList(),
        overlay: UserLexiconOverlay? = null,
        allowOffensive: Boolean = false,
        config: Config = Config.DEFAULT,
    ): Boolean {
        if (words.isEmpty() || languageModel == null || languageModel.vocabularySize < config.minLanguageModelWords) {
            return false
        }
        if (!hasPotentialNonWord(words, lexicon, languageModel, overlay)) return false

        val snapshot = ArrayList<String>(words)
        val rivalsAt = collectRivals(snapshot, rivals, config)
        var current = snapshot
        var changedFromPrevPass = BooleanArray(0)
        var anyChanged = false
        var inspected = 0
        var pass = 0
        while (pass < MAX_CONVERGENCE_PASSES) {
            val out = ArrayList<String>(current.size)
            val nextChanged = ArrayList<Boolean>(current.size)
            var passChanged = false
            var i = 0
            while (i < current.size) {
                val word = current[i]
                val prev = if (i > 0) current[i - 1] else context.lastOrNull()
                val next = if (i + 1 < current.size) current[i + 1] else null
                val needsCheck = pass == 0 || hasNearbyChange(changedFromPrevPass, i)
                if (!needsCheck ||
                    inspected >= config.maxRepairsPerSegment ||
                    !isRepairableNonWord(word, prev, next, lexicon, languageModel, overlay)
                ) {
                    out.add(word)
                    nextChanged.add(false)
                    i++
                    continue
                }
                inspected++
                val slotRivals = if (pass == 0) rivalsAt[i] else emptyList()
                val chosen = chooseReplacement(
                    current, i, context, slotRivals, lexicon, languageModel, overlay, allowOffensive, config,
                )
                if (chosen != null) {
                    out.addAll(chosen.replacement)
                    repeat(chosen.replacement.size) { nextChanged.add(true) }
                    i += chosen.spanLen
                    passChanged = true
                    anyChanged = true
                } else {
                    out.add(word)
                    nextChanged.add(false)
                    i++
                }
            }
            if (!passChanged) break
            current = out
            changedFromPrevPass = BooleanArray(nextChanged.size) { nextChanged[it] }
            pass++
        }
        if (!anyChanged) return false
        words.clear()
        words.addAll(current)
        return true
    }

    private fun hasNearbyChange(changed: BooleanArray, index: Int): Boolean {
        val lo = maxOf(0, index - 2)
        val hi = minOf(changed.size - 1, index + 2)
        for (j in lo..hi) {
            if (changed[j]) return true
        }
        return false
    }

    private fun hasPotentialNonWord(
        words: List<String>,
        lexicon: NepaliCoreLexicon,
        model: NepaliLanguageModel,
        overlay: UserLexiconOverlay?,
    ): Boolean {
        for (i in words.indices) {
            val w = words[i]
            if (NepaliWordForms.isDevanagariWord(w) &&
                w.indexOf(NUKTA) < 0 &&
                !NepaliNumberEngine.isProtected(w) &&
                overlay?.isPersonalWord(w) != true &&
                fastWordId(model, w) == NepaliLanguageModel.UNKNOWN &&
                !NepaliWordForms.isKnown(w, lexicon, overlay)
            ) {
                return true
            }
        }
        return false
    }

    private fun isRepairableNonWord(
        word: String,
        prev: String?,
        next: String?,
        lexicon: NepaliCoreLexicon,
        model: NepaliLanguageModel,
        overlay: UserLexiconOverlay?,
    ): Boolean {
        if (!NepaliWordForms.isDevanagariWord(word)) return false
        if (word.indexOf(NUKTA) >= 0) return false
        if (NepaliNumberEngine.isProtected(word)) return false
        if (overlay?.isPersonalWord(word) == true) return false
        if (fastWordId(model, word) != NepaliLanguageModel.UNKNOWN) return false
        if (NepaliWordForms.isKnown(word, lexicon, overlay)) return false

        val norm = NepaliOrthography.normalizeWord(word, lexicon, overlay)
        if (norm != word) {
            if (fastWordId(model, norm) != NepaliLanguageModel.UNKNOWN) return false
            if (NepaliWordForms.isKnown(norm, lexicon, overlay)) return false
        }
        // Leave glued auxiliaries/particles and split lexicon compounds to NepaliPadayog.
        if (NepaliPadayog.split(norm, lexicon, overlay) != null) return false
        if (prev != null && NepaliWordForms.isDevanagariWord(prev) && lexicon.isRecognized(prev + norm, overlay)) {
            return false
        }
        if (next != null && NepaliWordForms.isDevanagariWord(next) && lexicon.isRecognized(norm + next, overlay)) {
            return false
        }
        return true
    }

    private fun chooseReplacement(
        words: List<String>,
        index: Int,
        context: List<String>,
        nbestRivals: List<SpanCandidate>,
        lexicon: NepaliCoreLexicon,
        model: NepaliLanguageModel,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
        config: Config,
    ): SpanCandidate? {
        val word = words[index]
        val pool = LinkedHashMap<String, SpanCandidate>()
        for (rv in nbestRivals) {
            if (rv.spanLen == 2 && index + 1 < words.size) {
                val w2 = words[index + 1]
                if (!NepaliWordForms.isDevanagariWord(w2) ||
                    NepaliNumberEngine.isProtected(w2) ||
                    overlay?.isPersonalWord(w2) == true
                ) {
                    continue
                }
                // A known second word may be joined to the repaired one, never lost or altered.
                val after = words.getOrNull(index + 2)
                if (!isRepairableNonWord(w2, word, after, lexicon, model, overlay) &&
                    !stripJoiners(rv.replacement.joinToString("")).endsWith(stripJoiners(w2))
                ) {
                    continue
                }
            }
            if (!rv.replacement.all {
                    isEligibleCandidate(stripJoiners(it), lexicon, model, overlay, allowOffensive)
                }
            ) {
                continue
            }
            val mapKey = "${rv.spanLen}:${rv.keyText}"
            if (mapKey !in pool) pool[mapKey] = rv
        }
        val edits = generateConfusionCandidates(word, lexicon, model, overlay, allowOffensive, config)
        for ((cand, cost) in edits) {
            val mapKey = "1:$cand"
            if (mapKey !in pool) {
                pool[mapKey] = SpanCandidate(1, listOf(cand), cost, fromNbest = false, keyText = cand)
            }
        }
        if (pool.isEmpty()) return null

        var best: SpanCandidate? = null
        var bestScore = Double.NEGATIVE_INFINITY
        var secondScore = Double.NEGATIVE_INFINITY
        var bestGain = Double.NEGATIVE_INFINITY
        for (cand in pool.values) {
            val baseLm = localSpanLm(
                model, words, index, cand.spanLen, words.subList(index, index + cand.spanLen), context,
            )
            val candLm = localSpanLm(model, words, index, cand.spanLen, cand.replacement, context)
            val gain = candLm - baseLm
            val score = gain - cand.penalty
            val beatsBest = best == null ||
                score > bestScore ||
                (score == bestScore && cand.fromNbest && !best.fromNbest) ||
                (score == bestScore && cand.fromNbest == best.fromNbest && cand.keyText < best.keyText)
            if (beatsBest) {
                if (best != null) secondScore = bestScore
                bestScore = score
                best = cand
                bestGain = gain
            } else if (score > secondScore) {
                secondScore = score
            }
        }
        val winner = best ?: return null
        val margin = if (secondScore == Double.NEGATIVE_INFINITY) {
            Double.POSITIVE_INFINITY
        } else {
            bestScore - secondScore
        }
        val neededGain = if (winner.fromNbest) 0.0 else config.minLmGain
        val neededMargin = if (winner.fromNbest) 0.0 else config.minRunnerUpMargin
        return if (bestGain >= neededGain && margin >= neededMargin) winner else null
    }

    /**
     * Checks the language model vocabulary FIRST (a fast binary search), and only then asks the
     * lexicon eligibility policy and morphology engine.
     */
    private fun isEligibleCandidate(
        candidate: String,
        lexicon: NepaliCoreLexicon,
        model: NepaliLanguageModel,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
    ): Boolean {
        if (candidate.isEmpty() || candidate.length > MAX_CANDIDATE_LENGTH) return false
        if (model.wordId(candidate) == NepaliLanguageModel.UNKNOWN) return false
        if (!NepaliWordForms.isDevanagariWord(candidate)) return false
        if (overlay != null && overlay.isBlocked(candidate)) return false
        if (overlay?.isPersonalWord(candidate) == true) return true
        val elig = lexicon.eligibilityOf(candidate, LexiconFeature.AUTOCORRECTION, allowOffensive)
        if (elig != null) return elig.use >= CandidateUse.PENALIZED
        val info = NepaliWordForms.describe(candidate, lexicon, overlay)
        if (!info.isKnown) return false
        val lemma = info.lemma ?: return true
        if (overlay?.isPersonalWord(lemma) == true) return true
        val lemmaElig = lexicon.eligibilityOf(lemma, LexiconFeature.AUTOCORRECTION, allowOffensive)
        return lemmaElig == null || lemmaElig.use >= CandidateUse.PENALIZED
    }

    private fun collectRivals(
        topWords: List<String>,
        rivals: List<Rival>,
        config: Config,
    ): Array<ArrayList<SpanCandidate>> {
        val rivalsAt = Array(topWords.size) { ArrayList<SpanCandidate>(2) }
        if (rivals.isEmpty() || config.maxScoreGap <= 0.0 || topWords.size > config.maxSegmentWordsForAlignment) {
            return rivalsAt
        }
        var used = 0
        for (rival in rivals) {
            if (used >= config.maxRivals) break
            if (rival.scoreGap < 0.0 || rival.scoreGap > config.maxScoreGap) continue
            val altWords = rival.words
            if (altWords.isEmpty() || altWords.size > config.maxSegmentWordsForAlignment) continue
            used++
            alignRival(topWords, altWords, config.allowMultiWordRivals, rivalsAt)
        }
        return rivalsAt
    }

    private fun alignRival(
        top: List<String>,
        alt: List<String>,
        allowMulti: Boolean,
        out: Array<ArrayList<SpanCandidate>>,
    ) {
        val n = top.size
        val m = alt.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j
        for (i in 1..n) {
            for (j in 1..m) {
                val sub = dp[i - 1][j - 1] + if (top[i - 1] == alt[j - 1]) 0 else 1
                dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, sub)
            }
        }
        val ops = CharArray(n + m)
        var opCount = 0
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            val diagCost = if (i > 0 && j > 0 && top[i - 1] == alt[j - 1]) 0 else 1
            if (i > 0 && j > 0 && dp[i][j] == dp[i - 1][j - 1] + diagCost) {
                ops[opCount++] = if (diagCost == 0) '=' else 'S'
                i--
                j--
            } else if (j > 0 && dp[i][j] == dp[i][j - 1] + 1) {
                ops[opCount++] = 'I'
                j--
            } else {
                ops[opCount++] = 'D'
                i--
            }
        }
        var ti = 0
        var ai = 0
        var k = opCount - 1
        while (k >= 0) {
            if (ops[k] == '=') {
                ti++
                ai++
                k--
                continue
            }
            val startTi = ti
            val startAi = ai
            while (k >= 0 && ops[k] != '=') {
                when (ops[k]) {
                    'S' -> {
                        ti++
                        ai++
                    }
                    'D' -> ti++
                    'I' -> ai++
                }
                k--
            }
            val tSpan = ti - startTi
            val aSpan = ai - startAi
            if (tSpan == 1 && aSpan == 1) {
                val rep = alt[startAi]
                out[startTi].add(SpanCandidate(1, listOf(rep), 0.0, fromNbest = true, keyText = rep))
            } else if (allowMulti && tSpan in 1..2 && aSpan in 1..2 && tSpan != aSpan) {
                val tj = stripJoiners(top.subList(startTi, ti).joinToString(""))
                val aj = stripJoiners(alt.subList(startAi, ai).joinToString(""))
                if (tj == aj || (maxOf(tj.length, aj.length) >= 4 && abs(tj.length - aj.length) <= 2)) {
                    val rep = alt.subList(startAi, ai)
                    val key = rep.joinToString(" ")
                    out[startTi].add(SpanCandidate(tSpan, rep, 0.0, fromNbest = true, keyText = key))
                }
            }
        }
    }

    private fun localSpanLm(
        model: NepaliLanguageModel,
        words: List<String>,
        index: Int,
        spanLen: Int,
        replacement: List<String>,
        context: List<String>,
    ): Double {
        var state = if (index + context.size <= 2) model.startState else 0L
        val neededFromContext = 2 - index
        if (neededFromContext > 0 && context.isNotEmpty()) {
            val take = minOf(neededFromContext, context.size)
            for (k in (context.size - take) until context.size) {
                state = model.nextState(state, fastWordId(model, context[k]))
            }
        }
        for (k in maxOf(0, index - 2) until index) {
            state = model.nextState(state, fastWordId(model, words[k]))
        }
        var score = 0.0
        for (w in replacement) {
            val id = fastWordId(model, w)
            score += if (id != NepaliLanguageModel.UNKNOWN) {
                model.logProb(state, id).toDouble()
            } else {
                unknownLogProb(model, state, w)
            }
            state = model.nextState(state, id)
        }
        val after = index + spanLen
        val end = minOf(words.size, after + 2)
        for (k in after until end) {
            val w = words[k]
            val id = fastWordId(model, w)
            score += if (id != NepaliLanguageModel.UNKNOWN) {
                model.logProb(state, id).toDouble()
            } else {
                unknownLogProb(model, state, w)
            }
            state = model.nextState(state, id)
        }
        if (after == words.size) score += model.logProbEnd(state).toDouble()
        return score
    }

    private fun fastWordId(model: NepaliLanguageModel, word: String): Int {
        if (word.isEmpty()) return NepaliLanguageModel.UNKNOWN
        val direct = model.wordId(word)
        if (direct != NepaliLanguageModel.UNKNOWN) return direct
        val stripped = stripJoiners(word)
        if (stripped !== word) {
            val id = model.wordId(stripped)
            if (id != NepaliLanguageModel.UNKNOWN) return id
        }
        if (!NepaliWordForms.isDevanagariWord(word)) {
            val token = NepaliLmText.tokenize(word).firstOrNull() ?: return NepaliLanguageModel.UNKNOWN
            return model.wordId(token)
        }
        return NepaliLanguageModel.UNKNOWN
    }

    private fun unknownLogProb(model: NepaliLanguageModel, state: Long, word: String): Double {
        val norm = if (NepaliWordForms.isDevanagariWord(word)) {
            stripJoiners(word)
        } else {
            NepaliLmText.tokenize(word).firstOrNull() ?: NepaliLmText.UNKNOWN_TOKEN
        }
        return model.unknownWordLogProb(state, norm).toDouble()
    }

    private fun generateConfusionCandidates(
        word: String,
        lexicon: NepaliCoreLexicon,
        model: NepaliLanguageModel,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
        config: Config,
    ): Map<String, Double> {
        val w = stripJoiners(word)
        val n = w.length
        val baseLetters = NepaliWordForms.baseLetters(w)
        if (baseLetters < config.minLetters || n > config.maxWordLength) return emptyMap()

        val best = LinkedHashMap<String, Double>()
        fun accept(cand: String, cost: Double) {
            if (cand == w || cand == word || cand.isEmpty()) return
            val existing = best[cand]
            if (existing != null && existing <= cost) return
            if (existing == null && best.size >= config.maxCandidatesPerWord) return
            if (!isEligibleCandidate(cand, lexicon, model, overlay, allowOffensive)) return
            best[cand] = cost
        }

        // 1. Same-sound edits (matching NepaliConservativeCorrector).
        for (i in 0 until n) {
            val c = w[i]
            when (c) {
                'ि' -> accept(replaceAt(w, i, 1, "ी"), SAME_SOUND_COST)
                'ी' -> accept(replaceAt(w, i, 1, "ि"), SAME_SOUND_COST)
                'ु' -> accept(replaceAt(w, i, 1, "ू"), SAME_SOUND_COST)
                'ू' -> accept(replaceAt(w, i, 1, "ु"), SAME_SOUND_COST)
                'इ' -> accept(replaceAt(w, i, 1, "ई"), SAME_SOUND_COST)
                'ई' -> accept(replaceAt(w, i, 1, "इ"), SAME_SOUND_COST)
                'उ' -> accept(replaceAt(w, i, 1, "ऊ"), SAME_SOUND_COST)
                'ऊ' -> accept(replaceAt(w, i, 1, "उ"), SAME_SOUND_COST)
                CANDRABINDU -> accept(replaceAt(w, i, 1, ANUSVARA.toString()), SAME_SOUND_COST)
                ANUSVARA -> {
                    accept(replaceAt(w, i, 1, CANDRABINDU.toString()), SAME_SOUND_COST)
                    if (i + 1 < n) {
                        homorganicNasal(w[i + 1])?.let {
                            accept(replaceAt(w, i, 1, it.toString() + VIRAMA), SAME_SOUND_COST)
                        }
                    }
                }
                'ब' -> accept(replaceAt(w, i, 1, "व"), SAME_SOUND_COST)
                'व' -> accept(replaceAt(w, i, 1, "ब"), SAME_SOUND_COST)
                'ण' -> accept(replaceAt(w, i, 1, "न"), SAME_SOUND_COST)
                'न' -> accept(replaceAt(w, i, 1, "ण"), SAME_SOUND_COST)
                'ृ' -> accept(replaceAt(w, i, 1, "्रि"), SAME_SOUND_COST)
                'ए' -> if (i > 0) accept(replaceAt(w, i, 1, "ये"), SAME_SOUND_COST)
                'छ' -> accept(replaceAt(w, i, 1, "क्ष"), SAME_SOUND_COST)
                else -> Unit
            }
            if (SIBILANTS.indexOf(c) >= 0) {
                for (s in SIBILANTS) if (s != c) accept(replaceAt(w, i, 1, s.toString()), SAME_SOUND_COST)
            }
            if (i + 2 < n && w[i + 1] == VIRAMA && homorganicNasal(w[i + 2]) == c) {
                accept(replaceAt(w, i, 2, ANUSVARA.toString()), SAME_SOUND_COST)
            }
            if (w.startsWith("्रि", i)) accept(replaceAt(w, i, 3, "ृ"), SAME_SOUND_COST)
            if (w.startsWith("ज्ञ", i)) accept(replaceAt(w, i, 3, "ग्य"), SAME_SOUND_COST)
            if (w.startsWith("ग्य", i)) accept(replaceAt(w, i, 3, "ज्ञ"), SAME_SOUND_COST)
            if (i > 0 && w.startsWith("ये", i)) accept(replaceAt(w, i, 2, "ए"), SAME_SOUND_COST)
            if (w.startsWith("क्ष", i)) accept(replaceAt(w, i, 3, "छ"), SAME_SOUND_COST)
        }
        if (w.endsWith(VIRAMA)) {
            accept(w.substring(0, n - 1), SAME_SOUND_COST)
        } else if (n >= 2 && DevanagariScript.isConsonant(w[n - 1]) && w[n - 2] != VIRAMA) {
            accept(w + VIRAMA, SAME_SOUND_COST)
        }

        // 2. Near-sound edits (missing/extra vowel sign, conjunct member, virama, nasal, dental/retroflex).
        for (i in 0 until n) {
            val c = w[i]
            val next = if (i + 1 < n) w[i + 1] else ' '
            if (DevanagariScript.isConsonant(c)) {
                val bare = !DevanagariScript.isDependentVowel(next) && next != VIRAMA && next != NUKTA
                if (bare) {
                    for (m in MATRAS) accept(replaceAt(w, i + 1, 0, m.toString()), NEAR_MATRA_COST)
                    if (i + 1 < n) {
                        for (s in SUBJOINED) {
                            accept(replaceAt(w, i + 1, 0, VIRAMA.toString() + s), NEAR_CONJUNCT_COST)
                        }
                    }
                    if (DevanagariScript.isConsonant(next)) {
                        accept(replaceAt(w, i + 1, 0, VIRAMA.toString()), NEAR_MATRA_COST)
                    }
                }
                if (i > 0) {
                    for (h in HALF_FIRST) accept(replaceAt(w, i, 0, h.toString() + VIRAMA), NEAR_CONJUNCT_COST)
                }
                if (next == VIRAMA && i + 2 < n && DevanagariScript.isConsonant(w[i + 2])) {
                    accept(replaceAt(w, i, 2, ""), NEAR_CONJUNCT_COST)
                    accept(replaceAt(w, i + 1, 1, ""), NEAR_MATRA_COST)
                }
                dentalRetroflexSwap(c)?.let { accept(replaceAt(w, i, 1, it.toString()), NEAR_SWAP_COST) }
            }
            if (DevanagariScript.isDependentVowel(c)) {
                accept(replaceAt(w, i, 1, ""), NEAR_MATRA_COST)
                when (c) {
                    'े' -> accept(replaceAt(w, i, 1, "ै"), VOWEL_PAIR_COST)
                    'ै' -> accept(replaceAt(w, i, 1, "े"), VOWEL_PAIR_COST)
                    'ो' -> accept(replaceAt(w, i, 1, "ौ"), VOWEL_PAIR_COST)
                    'ौ' -> accept(replaceAt(w, i, 1, "ो"), VOWEL_PAIR_COST)
                    else -> Unit
                }
            }
            if (c == CANDRABINDU || c == ANUSVARA) {
                accept(replaceAt(w, i, 1, ""), NEAR_SWAP_COST)
            } else if (next != CANDRABINDU && next != ANUSVARA && next != VIRAMA &&
                !DevanagariScript.isDependentVowel(next) &&
                (DevanagariScript.isConsonant(c) ||
                    DevanagariScript.isDependentVowel(c) ||
                    DevanagariScript.isIndependentVowel(c))
            ) {
                accept(replaceAt(w, i + 1, 0, CANDRABINDU.toString()), NEAR_SWAP_COST)
                accept(replaceAt(w, i + 1, 0, ANUSVARA.toString()), NEAR_SWAP_COST)
            }
        }

        // 3. Aspiration and single-vowel confusions (longer non-words only).
        if (baseLetters >= config.minExtraConfusionLetters) {
            for (i in 0 until n) {
                val c = w[i]
                aspirationSwap(c)?.let { accept(replaceAt(w, i, 1, it.toString()), EXTRA_CONFUSION_COST) }
                if (DevanagariScript.isDependentVowel(c)) {
                    for (m in MATRAS) if (m != c) accept(replaceAt(w, i, 1, m.toString()), EXTRA_CONFUSION_COST)
                } else if (DevanagariScript.isIndependentVowel(c)) {
                    for (v in IND_VOWELS) if (v != c) accept(replaceAt(w, i, 1, v.toString()), EXTRA_CONFUSION_COST)
                }
            }
        }
        return best
    }

    private fun homorganicNasal(consonant: Char): Char? = when (consonant) {
        in 'क'..'घ' -> 'ङ'
        in 'च'..'झ' -> 'ञ'
        in 'ट'..'ढ' -> 'ण'
        in 'त'..'ध' -> 'न'
        in 'प'..'भ' -> 'म'
        else -> null
    }

    private fun dentalRetroflexSwap(c: Char): Char? = when (c) {
        'त' -> 'ट'
        'ट' -> 'त'
        'थ' -> 'ठ'
        'ठ' -> 'थ'
        'द' -> 'ड'
        'ड' -> 'द'
        'ध' -> 'ढ'
        'ढ' -> 'ध'
        else -> null
    }

    private fun aspirationSwap(c: Char): Char? = when (c) {
        'क' -> 'ख'
        'ख' -> 'क'
        'ग' -> 'घ'
        'घ' -> 'ग'
        'च' -> 'छ'
        'छ' -> 'च'
        'ज' -> 'झ'
        'झ' -> 'ज'
        'ट' -> 'ठ'
        'ठ' -> 'ट'
        'ड' -> 'ढ'
        'ढ' -> 'ड'
        'त' -> 'थ'
        'थ' -> 'त'
        'द' -> 'ध'
        'ध' -> 'द'
        'प' -> 'फ'
        'फ' -> 'प'
        'ब' -> 'भ'
        'भ' -> 'ब'
        else -> null
    }

    private fun stripJoiners(word: String): String {
        var hasJoiner = false
        for (i in word.indices) {
            val c = word[i]
            if (c == ZWJ || c == ZWNJ) {
                hasJoiner = true
                break
            }
        }
        if (!hasJoiner) return word
        val sb = StringBuilder(word.length)
        for (i in word.indices) {
            val c = word[i]
            if (c != ZWJ && c != ZWNJ) sb.append(c)
        }
        return sb.toString()
    }

    private fun replaceAt(word: String, index: Int, length: Int, replacement: String): String =
        word.substring(0, index) + replacement + word.substring(index + length)

    private fun splitWhitespace(text: String): MutableList<String> {
        val out = ArrayList<String>()
        var start = -1
        for (i in text.indices) {
            val c = text[i]
            val space = c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\u00A0' || c == '\u3000'
            if (space) {
                if (start >= 0) out.add(text.substring(start, i))
                start = -1
            } else if (start < 0) {
                start = i
            }
        }
        if (start >= 0) out.add(text.substring(start))
        return out
    }
}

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

package org.akshar.linguistics.neural

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliFormGenerator
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.softmax

/**
 * EXPERIMENTAL. Settings of [NeuralPrimaryRanker] and of the coordinator that calls it.
 *
 * The score of a Devanagari candidate is the log-probability the model gives it, plus what Akshar
 * knows about the word:
 *
 * - a word the lexicon lists as an ordinary candidate: `frequencyWeight * ln(1 + frequency) + listedBonus`;
 * - a listed word that is penalised for transliteration, or one the lexicon gives only on an exact
 *   reading and the rule engine offered: the same, less [penalizedCost];
 * - a word that is not listed but is a regular form of a listed root: [formBonus];
 * - a word Akshar does not know at all: [confidentUnlistedBonus] when the model is confident of it
 *   (log-probability at least [confidentLogProbability]), nothing otherwise. It is never removed.
 * - a word that is not listed (the last two cases) also gets `spellingEvidenceWeight * e`, where `e`
 *   says how often the word model has read exactly this spelling in running text
 *   ([org.akshar.linguistics.lm.NepaliTypingLanguageModel.spellingEvidence]). It settles close calls
 *   between spellings of a name. A listed word already has its own frequency and gets nothing here.
 * - the rule engine's own judgement: `ruleMarginWeight * d`, where `d` is its score of the candidate
 *   relative to its best one (0 for its first candidate, negative below it, never under
 *   `-ruleMarginCap`). A candidate it did not offer gets the lowest `d` of its row. So a reading the
 *   rule engine is sure of (an explicit alias, a colloquial short form) leads even when the model
 *   would not write it, and where the rule engine only guesses, its guesses weigh almost nothing.
 *   With this evidence in use the model cannot count against a candidate by more than
 *   [modelDeficitCap] below its own best: a short form such as `tha` for `थाहा` is no spelling the
 *   model can score.
 * - the user's own choice for the typed letters, as the last step
 *   ([UserLexiconOverlay.applyRomanizedChoice]): the word picked again and again closes its gap to
 *   the best candidate and, from three consistent picks, leads the row. One pick changes no first place.
 * - optionally `ruleBonus + ruleFirstBonus * ruleRankDecay^rank` for a candidate of the rule engine
 *   (rank 0 is its first). With a decay above zero its first few candidates keep some support,
 *   which is a way to keep several forms of one verb ending in the row.
 * - optionally the gate of the model's authors: a known word that only the rule engine offered and
 *   that the model finds much less likely than its own best loses
 *   `gateSlope * max(0, (best - logProbability) - gateMargin)`.
 *
 * `listedBonus` and `confidentLogProbability` are the values the model's authors publish for the
 * model (the same for `v8_compact` and `v11`). The other weights were chosen on development words only (Akshar's two
 * development sets and the development split of the independent evaluation set), as one setting for
 * all words; near the chosen values the result is flat (a few words in four thousand). See
 * `docs/architecture/NEURAL_PRIMARY_RANKING.md` for what was measured and how the values were chosen.
 *
 * @property beamWidth candidates the model searches for and returns.
 * @property ruleDepth Devanagari candidates of the rule engine that join the pool.
 * @property minTokenLength shorter input is left to the rule engine.
 * @property contextScale factor on the shifts of the context rule and the language model.
 * @property personalScale factor on the bounded boosts of the user's own words and choices.
 * @property softProperNouns off by default. When on, a lower-case input whose only English evidence
 *   is a capitalised entry of the English list no longer puts the typed word first if the model's
 *   best Devanagari candidate reaches [softProperNounLogProbability]; the typed word is then second.
 * @property maxCacheEntries results remembered for words typed again (never in a private session).
 * @property refineEnglishRows in mixed-language typing the typed word stays first whenever the rule
 *   engine reads it as English. With this on (the default) the model is still asked, so that the
 *   Devanagari places behind the typed word hold its best candidates; the first place does not change.
 *   With it off such a row is left as the rule engine made it and the model is not asked, which saves
 *   one inference for every English word.
 */
data class NeuralRankingConfig(
    val beamWidth: Int = 5,
    val ruleDepth: Int = 12,
    val minTokenLength: Int = 2,
    val frequencyWeight: Double = 0.45,
    val listedBonus: Double = 2.0,
    val confidentUnlistedBonus: Double = 1.5,
    val confidentLogProbability: Double = -1.2,
    val penalizedCost: Double = 1.5,
    val formBonus: Double = 3.0,
    val spellingEvidenceWeight: Double = 0.4,
    val ruleMarginWeight: Double = 1.5,
    val ruleMarginCap: Double = 6.0,
    val modelDeficitCap: Double = 8.0,
    val gateSlope: Double = 0.0,
    val gateMargin: Double = 1.0,
    val ruleBonus: Double = 0.0,
    val ruleFirstBonus: Double = 0.0,
    val ruleRankDecay: Double = 0.5,
    val contextScale: Double = 1.0,
    val personalScale: Double = 3.0,
    val unscorableLogProbability: Double = -30.0,
    val softProperNouns: Boolean = false,
    val softProperNounLogProbability: Double = -1.0,
    val maxCacheEntries: Int = 512,
    val refineEnglishRows: Boolean = true,
) {
    companion object {
        val DEFAULT: NeuralRankingConfig = NeuralRankingConfig()
    }
}

/**
 * EXPERIMENTAL. Everything [NeuralPrimaryRanker.rank] is given for one typed word.
 *
 * @property token the word as typed.
 * @property lowerQuery the lower-case form the model was asked with.
 * @property ruleCandidates the row of the rule engine, in its order, the typed word included. It may
 *   be deeper than the row on screen; its confidences are read as the rule engine's own scores.
 * @property immediateRow the row of the rule engine that is on screen. A candidate in it that is not
 *   a word (a number in Devanagari digits) keeps a place in the new row.
 * @property beam the model's candidates with their log-probabilities, best first.
 * @property ruleLogProbabilities the model's log-probability of each word of
 *   [NeuralPrimaryRanker.candidatesToScore]; a word that is missing counts as one the model cannot write.
 * @property englishFirst the rule engine decided that the typed word stays first.
 * @property properNounOnly that decision rests only on a capitalised entry of the English list.
 * @property context adds the shifts of the words before the cursor to a map of scores, in place.
 * @property spellingEvidence how often running text has this spelling, on a logarithmic scale; zero
 *   for a spelling never read. `null` when there is no word model.
 */
class NeuralRankingInput(
    val token: String,
    val lowerQuery: String,
    val ruleCandidates: List<TransliterationCandidate>,
    val beam: List<Pair<String, Double>>,
    val ruleLogProbabilities: Map<String, Double> = emptyMap(),
    val maxCandidates: Int = 5,
    val englishFirst: Boolean = false,
    val properNounOnly: Boolean = false,
    val overlay: UserLexiconOverlay? = null,
    val allowPossiblyOffensive: Boolean = false,
    val context: ((MutableMap<String, Double>) -> Unit)? = null,
    val immediateRow: List<TransliterationCandidate> = emptyList(),
    val spellingEvidence: ((String) -> Double)? = null,
)

/**
 * EXPERIMENTAL, not used by the keyboard unless the neural-primary coordinator is switched on.
 *
 * Ranks the candidates of one Romanized word with the neural model as the main source and the rule
 * engine, the lexicon, the morphology, the words before the cursor and the user's own words as
 * further evidence. Nothing here removes a candidate because the lexicon does not list it. Three
 * things do remove one: text that is not a well-formed Devanagari word, a word the user blocked, and
 * a listed word the lexicon allows only on an exact reading (or never) that the model alone offered.
 *
 * The class holds no state and remembers nothing about what was typed.
 */
class NeuralPrimaryRanker(
    private val lexicon: NepaliCoreLexicon,
    val config: NeuralRankingConfig = NeuralRankingConfig.DEFAULT,
) {
    /** The Devanagari words of the rule engine that join the pool, in its order. */
    fun ruleWords(ruleCandidates: List<TransliterationCandidate>): List<String> =
        ruleEntries(ruleCandidates).map { it.text }

    private fun ruleEntries(ruleCandidates: List<TransliterationCandidate>): List<TransliterationCandidate> {
        val entries = ArrayList<TransliterationCandidate>(config.ruleDepth)
        for (candidate in ruleCandidates) {
            if (entries.size >= config.ruleDepth) break
            if (candidate.isVerbatim || !isWord(candidate.text)) continue
            if (entries.none { it.text == candidate.text }) entries.add(candidate)
        }
        return entries
    }

    /** The rule engine's words the model has not scored yet: ask it for these, in one batch. */
    fun candidatesToScore(
        ruleCandidates: List<TransliterationCandidate>,
        beam: List<Pair<String, Double>>,
    ): List<String> {
        val found = HashSet<String>(beam.size * 2)
        for ((text, _) in beam) found.add(DevanagariUnicodeComposer.normalizeDevanagari(text.trim()))
        return ruleWords(ruleCandidates).filter { it !in found }
    }

    /** The Devanagari candidates with their scores, best first, before the row is put together. */
    fun scoreDevanagari(input: NeuralRankingInput): List<Pair<String, Double>> {
        val overlay = input.overlay
        val logProbability = LinkedHashMap<String, Double>()
        val inBeam = HashSet<String>()
        for ((raw, score) in input.beam) {
            val word = DevanagariUnicodeComposer.normalizeDevanagari(raw.trim())
            if (word.isEmpty() || !NepaliFormGenerator.isWellFormed(word)) continue
            if (overlay != null && overlay.isBlocked(word)) continue
            if (word !in logProbability) logProbability[word] = score
            inBeam.add(word)
        }
        val ruleRank = HashMap<String, Int>()
        val ruleMargin = HashMap<String, Double>()
        val entries = ruleEntries(input.ruleCandidates)
        val topConfidence = entries.maxOfOrNull { it.confidence } ?: 0.0
        for ((rank, candidate) in entries.withIndex()) {
            val word = candidate.text
            ruleRank[word] = rank
            if (topConfidence > 0.0) ruleMargin[word] = margin(candidate.confidence, topConfidence)
            if (word !in logProbability) {
                logProbability[word] = input.ruleLogProbabilities[word]?.takeIf { it > UNSCORABLE_BELOW }
                    ?: config.unscorableLogProbability
            }
        }
        // What a candidate the rule engine did not offer is given: the lowest margin of its row, or
        // with a single candidate the margin of the typed word, which is all there is to compare with.
        val absentMargin = when {
            ruleMargin.isEmpty() -> 0.0
            ruleMargin.size >= 2 -> ruleMargin.values.min()
            else -> input.ruleCandidates.firstOrNull { it.isVerbatim }
                ?.let { margin(it.confidence, topConfidence) } ?: -config.ruleMarginCap
        }
        if (logProbability.isEmpty()) return emptyList()
        val best = logProbability.values.max()

        val scores = LinkedHashMap<String, Double>()
        for ((word, own) in logProbability) {
            val rank = ruleRank[word]
            val entry = lexicon.entry(word)
            val recognition = NepaliMorphology.recognise(word, lexicon, overlay)
            var score = max(own, best - config.modelDeficitCap)
            if (entry != null || recognition.isPersonal) {
                val use = entry?.let {
                    lexicon.eligibilityOf(it, LexiconFeature.TRANSLITERATION, input.allowPossiblyOffensive, overlay).use
                }
                val prior = config.frequencyWeight * ln(1.0 + (entry?.frequency ?: 0)) + config.listedBonus
                when {
                    use == null || use == CandidateUse.NORMAL -> score += prior
                    use == CandidateUse.PENALIZED || rank != null -> score += prior - config.penalizedCost
                    // Exact reading only, or never: the model's guess is not an exact reading.
                    else -> continue
                }
            } else {
                val formUse = if (recognition.isForm) {
                    recognition.eligibility(LexiconFeature.TRANSLITERATION, input.allowPossiblyOffensive)?.use
                } else {
                    null
                }
                when {
                    formUse == CandidateUse.NORMAL -> score += config.formBonus
                    formUse == CandidateUse.PENALIZED -> score += config.formBonus - config.penalizedCost
                    own >= config.confidentLogProbability -> score += config.confidentUnlistedBonus
                }
                val evidence = input.spellingEvidence
                if (evidence != null && config.spellingEvidenceWeight > 0.0) {
                    score += config.spellingEvidenceWeight * evidence(word)
                }
            }
            if (config.gateSlope > 0.0 && word !in inBeam && (entry != null || recognition.isForm)) {
                score -= config.gateSlope * max(0.0, (best - own) - config.gateMargin)
            }
            score += config.ruleMarginWeight * (ruleMargin[word] ?: absentMargin)
            if (rank != null) score += config.ruleBonus + config.ruleFirstBonus * config.ruleRankDecay.pow(rank)
            scores[word] = score
        }

        if (overlay != null && config.personalScale > 0.0) {
            for (word in scores.keys.toList()) {
                val personal = overlay.personalWord(word)
                val own = when {
                    personal == null -> 0.0
                    personal.isExplicit -> PERSONAL_EXPLICIT
                    else -> PERSONAL_LEARNED
                }
                val preference = overlay.romanizedPreferenceBoost(input.lowerQuery, word)
                val confirmed = preference > UserLexiconOverlay.ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK
                val cap = if (confirmed) PERSONAL_CAP_CONFIRMED else PERSONAL_CAP
                val boost = (own + overlay.wordUsageBoost(word) + preference).coerceAtMost(cap)
                if (boost > 0.0) scores[word] = scores.getValue(word) + config.personalScale * boost
            }
        }

        val context = input.context
        if (context != null && config.contextScale > 0.0 && scores.size >= 2) {
            val shifted = LinkedHashMap(scores)
            context(shifted)
            for ((word, before) in scores.entries.toList()) {
                val after = shifted[word] ?: continue
                if (after != before) scores[word] = before + config.contextScale * (after - before)
            }
        }
        // Last, as in the rule engine: the word the user keeps choosing for these letters moves up and
        // leads once the choice is confirmed, whatever the model and the lexicon make of it. Without
        // this step the bounded personal boost above could not close the wide gaps of this ranking,
        // and the word chosen again and again stayed second.
        if (overlay != null && config.personalScale > 0.0) {
            // A pick is worth its boost here and once more through the rule engine's margin.
            overlay.applyRomanizedChoice(input.token, scores, config.personalScale + config.ruleMarginWeight)
        }
        return scores.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    /**
     * The row for the keyboard: at most [NeuralRankingInput.maxCandidates] candidates, the typed word
     * always among them when the row has more than one place. The typed word is first when the rule
     * engine decided so (mixed-language typing), last otherwise.
     */
    fun rank(input: NeuralRankingInput): List<TransliterationCandidate> {
        val limit = input.maxCandidates
        if (limit <= 0) return emptyList()
        val ranked = scoreDevanagari(input)
        val typed = input.ruleCandidates.firstOrNull { it.isVerbatim }?.text ?: input.token
        if (ranked.isEmpty()) return input.ruleCandidates.take(limit)

        // A number the rule engine put on screen keeps one place, just before the typed word.
        val special = if (limit >= 3) {
            input.immediateRow.firstOrNull { !it.isVerbatim && !isWord(it.text) }?.text
        } else {
            null
        }
        val places = (if (limit <= 1) 1 else limit - 1) - (if (special != null) 1 else 0)
        val shown = ranked.take(places)
        val top = shown.first().second
        val low = shown.last().second
        val soft = input.englishFirst && input.properNounOnly && config.softProperNouns &&
            bestLogProbability(input, shown.first().first) >= config.softProperNounLogProbability
        val row = ArrayList<Triple<String, Double, Boolean>>(limit)
        when {
            limit == 1 && input.englishFirst && !soft -> row.add(Triple(typed, top, true))
            limit == 1 -> row.add(Triple(shown[0].first, top, false))
            soft -> {
                row.add(Triple(shown[0].first, top, false))
                row.add(Triple(typed, top - VERBATIM_SECOND_GAP, true))
                for (i in 1 until shown.size) row.add(Triple(shown[i].first, shown[i].second, false))
                if (special != null) row.add(Triple(special, low - SPECIAL_GAP, false))
            }
            input.englishFirst -> {
                row.add(Triple(typed, top + VERBATIM_FIRST_LEAD, true))
                for ((word, score) in shown) row.add(Triple(word, score, false))
                if (special != null) row.add(Triple(special, low - SPECIAL_GAP, false))
            }
            else -> {
                for ((word, score) in shown) row.add(Triple(word, score, false))
                if (special != null) row.add(Triple(special, low - SPECIAL_GAP, false))
                row.add(Triple(typed, low - VERBATIM_LAST_GAP, true))
            }
        }
        val items = row.take(limit)
        val confidences = softmax(items.map { it.second })
        val overlay = input.overlay
        return items.mapIndexed { index, (text, _, verbatim) ->
            val automatic = index == 0 && !verbatim &&
                overlay?.isCorrectionSuppressed(input.lowerQuery, text) != true &&
                (input.allowPossiblyOffensive || !lexicon.isPossiblyOffensive(text))
            TransliterationCandidate(text, confidences[index], isAutoCommit = automatic, isVerbatim = verbatim)
        }
    }

    /** The model's own log-probability of [word], without anything Akshar adds. */
    private fun bestLogProbability(input: NeuralRankingInput, word: String): Double {
        for ((raw, score) in input.beam) {
            if (DevanagariUnicodeComposer.normalizeDevanagari(raw.trim()) == word) return score
        }
        return input.ruleLogProbabilities[word] ?: config.unscorableLogProbability
    }

    /** The rule engine's score of a candidate relative to its best one, from the row's confidences. */
    private fun margin(confidence: Double, topConfidence: Double): Double =
        max(-config.ruleMarginCap, ln(max(confidence, TINY) / topConfidence)).coerceAtMost(0.0)

    /** A Devanagari word, not a number or a sign: it has a consonant or a vowel letter. */
    private fun isWord(text: String): Boolean =
        text.any { it in '\u0904'..'\u0939' || it in '\u0958'..'\u0961' || it in '\u0972'..'\u097F' }

    private companion object {
        const val TINY = 1.0e-12
        const val SPECIAL_GAP = 1.0
        /** A score at or below this is the model saying it cannot write the word. */
        const val UNSCORABLE_BELOW = -1.0e8
        const val PERSONAL_EXPLICIT = 0.80
        const val PERSONAL_LEARNED = 0.50
        const val PERSONAL_CAP = 1.15
        const val PERSONAL_CAP_CONFIRMED = 1.60
        const val VERBATIM_FIRST_LEAD = 1.0
        const val VERBATIM_SECOND_GAP = 0.5
        const val VERBATIM_LAST_GAP = 2.0
    }
}

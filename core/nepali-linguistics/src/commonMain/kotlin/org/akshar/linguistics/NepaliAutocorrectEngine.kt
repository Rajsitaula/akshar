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

import kotlin.math.exp
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.Spelling
import org.akshar.linguistics.numbers.NepaliNumberEngine

/**
 * Spelling correction for Devanagari typed directly (Bakaman/Traditional or a Devanagari layout).
 *
 * Candidates come from a weighted Damerau-Levenshtein match against the lexicon (and the user's
 * personal words) where:
 * - well-known Nepali spelling confusions cost [PHONETIC_CONFUSION_COST] (`0.35`): `ब↔व`,
 *   `स↔श↔ष`, `ि↔ी`, `ु↔ू`, `ण↔न`, `त↔ट`, `थ↔ठ`, `द↔ड`, `ध↔ढ`, `ं↔ँ`;
 * - substituting a character produced by a physically neighbouring Bakaman key costs
 *   [ADJACENT_KEY_COST] (`0.5`);
 * - any other insertion, deletion, substitution or transposition costs [GENERAL_EDIT_COST] (`1.0`).
 *
 * **Conservative by default.** Direct Devanagari typing is deliberate, so [suggest] returns
 * suggestions only (`isAutoCommit = false`) unless *every* gate passes:
 * 1. the user explicitly opted in (`conservativeAutocorrectOptIn = true`);
 * 2. the best correction's confidence is at least `autoCommitThreshold`;
 * 3. the typed word is not already valid (lexicon or personal word);
 * 4. the user has not rejected this correction before ([UserLexiconOverlay.recordRejection]);
 * 5. the token is not a likely proper noun and not a short token (fewer than
 *    [MIN_AUTOCORRECT_LETTERS] letters or fewer than [MIN_AUTOCORRECT_CODE_UNITS] characters).
 *
 * Possibly offensive entries are never offered unless `allowPossiblyOffensive` is `true`; blocked
 * words are never offered; personal words are boosted and shortcut expansions are offered first.
 *
 * **Which entries may be offered** is not decided here. Every candidate is put to
 * [NepaliCoreLexicon.eligibilityOf] for [LexiconFeature.AUTOCORRECTION] (completions:
 * [LexiconFeature.WORD_COMPLETION]):
 * - a typed word that is recognized is never replaced, whatever its tier;
 * - a typed word that is an accepted alternative ([Spelling.ALTERNATIVE]: `हरु` for `हरू`) is
 *   recognized like any other and is never replaced; its standard spelling is offered after it
 *   ([standardSpelling]);
 * - an entry that may never be produced (unverified, bound marker, fragment, misspelling,
 *   offensive by default) is not a correction target;
 * - a penalized entry (rare, regional) must beat an ordinary candidate by
 *   [LexiconEligibilityConfig.correctionMargin];
 * - a typed word that the alias table lists as a correction goes to its preferred form;
 * - a word the user has taught the keyboard is an ordinary candidate whatever its tier.
 *
 * **Two confidences, kept apart.** [spellingConfidence] says how sure the lexicon and the rules
 * are that the word as typed is a spelling. It reads the properties the lexicon already holds and
 * decides whether corrections are looked for at all. [Correction.confidence] says how sure the
 * corrector is of one replacement: the distance, the kind of confusion, the weight of the word, a
 * close runner-up, the alias table. Given a [NepaliTypingLanguageModel], [suggest] also asks the
 * words before the cursor about that one replacement
 * ([NepaliTypingLanguageModel.replacementStands]). The second confidence never overrules the
 * first: a recognized word is not corrected however likely a neighbour is in the sentence, and
 * the context can only withhold a replacement, never cause one.
 */
class NepaliAutocorrectEngine(private val lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default()) {

    /** A spelling correction for a typed word. */
    data class Correction(
        val word: String,
        val cost: Double,
        val confidence: Double,
        val frequency: Int,
        val isPersonal: Boolean = false,
        /** The alias table records the typed word as a misspelling of this word. */
        val isRecorded: Boolean = false,
    )

    /** How sure the lexicon and the rules are that a word, as typed, is a spelling. */
    enum class SpellingConfidence {
        /** Not a word the lexicon or a rule knows: corrections are looked for, and one may replace it. */
        UNRECOGNISED,

        /**
         * A word with little behind it (rare, regional, unverified, a form of a weak root): it is
         * kept, and only a much more common close neighbour is shown next to it.
         */
        WEAK,

        /** A word: no correction is looked for. */
        RECOGNISED,
    }

    /** What [suggest] needs to know of the word as typed. */
    private class TypedWord(val valid: Boolean, val weak: Boolean, val weight: Int)

    private class MaskedEntry(val entry: NepaliCoreLexicon.Entry, val loMask: Long, val hiMask: Long)

    /** Lexicon words bucketed by length (in UTF-16 code units) with 128-bit Devanagari masks, built on first use. */
    private val wordsByLength: Map<Int, List<MaskedEntry>> by lazy {
        lexicon.entries.groupBy { it.word.length }.mapValues { (_, list) ->
            list.map { e -> MaskedEntry(e, devaMaskLo(e.word), devaMaskHi(e.word)) }
        }
    }

    /** Weighted edit cost between [typed] and [candidate] (both canonical Devanagari). */
    fun editCost(typed: String, candidate: String, maxCost: Double = Double.MAX_VALUE): Double {
        val a = DevanagariUnicodeComposer.normalizeDevanagari(typed.trim())
        val b = DevanagariUnicodeComposer.normalizeDevanagari(candidate.trim())
        var best = rawCost(a, b, maxCost)
        if (best > CONJUNCT_CONFUSION_COST && CONJUNCT_CONFUSION_COST <= maxCost) {
            for (variant in conjunctVariants(a)) {
                if (variant == b) {
                    if (CONJUNCT_CONFUSION_COST < best) best = CONJUNCT_CONFUSION_COST
                    continue
                }
                val budget = minOf(maxCost, best) - CONJUNCT_CONFUSION_COST
                if (budget <= 0.0) continue
                val d = rawCost(variant, b, budget)
                if (d != WeightedEditDistance.EXCEEDED) {
                    val total = CONJUNCT_CONFUSION_COST + d
                    if (total < best) best = total
                }
            }
        }
        return best
    }

    /**
     * `true` when [word] is a recognized lexicon word, a personal word of [overlay], or a valid
     * inflected form. An entry that is listed only so that it can be corrected (a confirmed
     * misspelling, a fragment) is not valid.
     */
    fun isValidWord(word: String, overlay: UserLexiconOverlay? = null): Boolean {
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val w = DevanagariUnicodeComposer.normalizeDevanagari(word.trim())
        // A number word in any accepted spelling and anything written with a digit is left alone.
        if (NepaliNumberEngine.isProtected(w)) return true
        // Two words written as one (गर्दैछ), accepted alternatives (घरहरु) and forms of rare short
        // roots are left alone as well.
        return NepaliMorphology.recognise(w, lexicon, activeOverlay, weakRoots = true)
            .isKnown(Spelling.ALTERNATIVE, weakRoots = true)
    }

    /**
     * The standard spelling to recommend for [typed] when it is an accepted alternative
     * ([Spelling.ALTERNATIVE]): `घरहरू` for `घरहरु`. Such a word is in common use, is left as typed
     * and is never replaced unasked; this is the answer for a caller that was asked for a
     * correction, and [suggest] offers it after the typed word. `null` for every other word.
     */
    fun standardSpelling(typed: String, overlay: UserLexiconOverlay? = null): String? {
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        return standardOf(DevanagariUnicodeComposer.normalizeDevanagari(typed.trim()), activeOverlay)
    }

    private fun standardOf(word: String, activeOverlay: UserLexiconOverlay?): String? {
        val known = NepaliMorphology.recognise(word, lexicon, activeOverlay, weakRoots = true)
        if (known.isListed || known.isPersonal || known.analysis?.spelling != Spelling.ALTERNATIVE) return null
        return NepaliMorphology.standardForm(word, lexicon, activeOverlay)
            ?.takeIf { activeOverlay == null || !activeOverlay.isBlocked(it) }
    }

    /**
     * Corrections for [typed], most likely first. The typed word itself is never returned. Blocked
     * words are skipped, and possibly offensive words are skipped unless [allowPossiblyOffensive].
     */
    fun corrections(
        typed: String,
        maxCandidates: Int = 5,
        allowPossiblyOffensive: Boolean = false,
        overlay: UserLexiconOverlay? = null,
    ): List<Correction> {
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val word = DevanagariUnicodeComposer.normalizeDevanagari(typed.trim())
        if (maxCandidates <= 0 || word.isEmpty() || !DevanagariUnicodeComposer.containsDevanagari(word)) return emptyList()
        // Numbers are never corrected into a neighbour: `उनन्तीस` is not a misspelt `उनन्चालीस`, `२०८१` is not a word.
        if (NepaliNumberEngine.isProtected(word)) return emptyList()
        val maxCost = if (word.length >= 6) 1.5 else 1.0

        class Hit(
            val word: String,
            val cost: Double,
            val freq: Int,
            val personal: Boolean,
            val penalized: Boolean,
            val alias: Boolean = false,
            val missing: Boolean = false,
        )
        val hits = HashMap<String, Hit>()
        var buf0 = DoubleArray(word.length + 8)
        var buf1 = DoubleArray(word.length + 8)
        var buf2 = DoubleArray(word.length + 8)
        fun fastRawCost(a: String, b: String, budget: Double): Double {
            val needed = b.length + 1
            if (needed > buf0.size) {
                buf0 = DoubleArray(needed)
                buf1 = DoubleArray(needed)
                buf2 = DoubleArray(needed)
            }
            return WeightedEditDistance.distance(
                a, b, budget, buf0, buf1, buf2,
                substitution = { x, y -> substitutionCost(x, y) },
                insertion = { c, _ -> insertDeleteCost(c) },
                deletion = { c, _ -> insertDeleteCost(c) },
                transposition = GENERAL_EDIT_COST,
            )
        }
        val wordLo = devaMaskLo(word)
        val wordHi = devaMaskHi(word)
        val mainMaxDistinct = (maxCost / PHONETIC_CONFUSION_COST + 1e-9).toInt()
        fun recordHit(candidate: String, cost: Double, freq: Int, personal: Boolean, penalized: Boolean) {
            val old = hits[candidate]
            if (old != null && old.alias) return
            if (old == null || cost < old.cost || (cost == old.cost && personal && !old.personal)) {
                hits[candidate] = Hit(
                    candidate,
                    cost,
                    maxOf(freq, old?.freq ?: 0),
                    personal || old?.personal == true,
                    penalized && (old?.penalized ?: true),
                )
            }
        }

        // How the policy lets a lexicon entry be used as a correction: null when it may not be
        // offered, else whether it must overcome the margin of a penalized candidate.
        fun penalizedOrNull(entry: NepaliCoreLexicon.Entry): Boolean? {
            val use = lexicon.eligibilityOf(
                entry,
                LexiconFeature.AUTOCORRECTION,
                allowPossiblyOffensive,
                activeOverlay,
            ).use
            return if (use < CandidateUse.PENALIZED) null else use == CandidateUse.PENALIZED
        }

        // A typed form that the alias table lists as a correction leads to its preferred form.
        val aliasTarget = lexicon.preferredFormOf(word, activeOverlay)?.takeIf { it != word }
        if (aliasTarget != null) {
            val targetEntry = lexicon.entry(aliasTarget)
            val personal = activeOverlay?.isPersonalWord(aliasTarget) == true
            if (targetEntry == null || personal || penalizedOrNull(targetEntry) != null) {
                val freq = targetEntry?.frequency ?: activeOverlay?.personalWord(aliasTarget)?.frequency ?: 1
                hits[aliasTarget] = Hit(aliasTarget, 0.0, freq, personal, penalized = false, alias = true)
            }
        }

        // Fast O(1) phonetic-skeleton candidate retrieval across compact binary lexicon (50k-146k words).
        val hasBinary = lexicon.binaryIndex != null
        if (hasBinary) {
            for (e in lexicon.devaSkeletonCandidates(word, BINARY_SKELETON_POOL)) {
                if (e.word == word) continue
                val penalized = penalizedOrNull(e) ?: continue
                if (activeOverlay != null && activeOverlay.isBlocked(e.word)) continue
                val d = fastRawCost(word, e.word, maxCost)
                if (d == WeightedEditDistance.EXCEEDED) continue
                val personal = activeOverlay?.isPersonalWord(e.word) == true
                recordHit(e.word, d, e.frequency, personal, penalized)
            }
        }

        // Scan compact in-memory core entries bucketed by length (never scans 146k binary entries).
        val maxLengthDelta = (maxCost / VIRAMA_EDIT_COST).toInt().coerceAtMost(2)
        for (len in (word.length - maxLengthDelta)..(word.length + maxLengthDelta)) {
            for (me in wordsByLength[len].orEmpty()) {
                if (!devaMaskCompatible(wordLo, wordHi, me.loMask, me.hiMask, mainMaxDistinct)) continue
                val e = me.entry
                if (e.word == word) continue
                if (activeOverlay != null && activeOverlay.isBlocked(e.word)) continue
                val d = fastRawCost(word, e.word, maxCost)
                if (d == WeightedEditDistance.EXCEEDED) continue
                val penalized = penalizedOrNull(classified(e)) ?: continue
                val personal = activeOverlay?.isPersonalWord(e.word) == true
                recordHit(e.word, d, e.frequency, personal, penalized)
            }
        }

        // Fast O(word.length) homorganic half-nasal recovery for omitted nasal conjuncts
        // (e.g. `सपर्क` -> `सम्पर्क`, `आदोलन` -> `आन्दोलन`, `मदिर` -> `मन्दिर`).
        for (nasalVariant in homorganicNasalVariants(word)) {
            if (activeOverlay?.isBlocked(nasalVariant) == true) continue
            val exactEntry = lexicon.entry(nasalVariant)
            val exactPenalized = exactEntry?.let { penalizedOrNull(it) }
            if (exactEntry != null && exactPenalized != null) {
                recordHit(
                    nasalVariant,
                    CONJUNCT_CONFUSION_COST,
                    exactEntry.frequency,
                    activeOverlay?.isPersonalWord(nasalVariant) == true,
                    exactPenalized,
                )
            }
            val exactPersonal = activeOverlay?.personalWord(nasalVariant)
            if (exactPersonal != null && DevanagariUnicodeComposer.containsDevanagari(exactPersonal.word)) {
                recordHit(exactPersonal.word, CONJUNCT_CONFUSION_COST, exactPersonal.frequency, true, false)
            }
        }

        // Lightweight single-step Nepali visual/phonetic conjunct variants (ध<->द्य, ग्य<->ज्ञ, छ<->क्ष, etc.).
        val variantBudget = maxCost - CONJUNCT_CONFUSION_COST
        for (variant in conjunctVariants(word)) {
            if (variant != word && activeOverlay?.isBlocked(variant) != true) {
                val exactEntry = lexicon.entry(variant)
                val exactPenalized = exactEntry?.let { penalizedOrNull(it) }
                if (exactEntry != null && exactPenalized != null) {
                    recordHit(
                        variant,
                        CONJUNCT_CONFUSION_COST,
                        exactEntry.frequency,
                        activeOverlay?.isPersonalWord(variant) == true,
                        exactPenalized,
                    )
                }
                val exactPersonal = activeOverlay?.personalWord(variant)
                if (exactPersonal != null && DevanagariUnicodeComposer.containsDevanagari(exactPersonal.word)) {
                    recordHit(exactPersonal.word, CONJUNCT_CONFUSION_COST, exactPersonal.frequency, true, false)
                }
            }
            if (variantBudget > 0.0) {
                val varLo = devaMaskLo(variant)
                val varHi = devaMaskHi(variant)
                val varMaxDistinct = (variantBudget / PHONETIC_CONFUSION_COST + 1e-9).toInt()
                if (hasBinary) {
                    for (e in lexicon.devaSkeletonCandidates(variant, BINARY_VARIANT_SKELETON_POOL)) {
                        if (e.word == word || e.word == variant) continue
                        val penalized = penalizedOrNull(e) ?: continue
                        if (activeOverlay != null && activeOverlay.isBlocked(e.word)) continue
                        val d = fastRawCost(variant, e.word, variantBudget)
                        if (d == WeightedEditDistance.EXCEEDED) continue
                        val personal = activeOverlay?.isPersonalWord(e.word) == true
                        recordHit(e.word, CONJUNCT_CONFUSION_COST + d, e.frequency, personal, penalized)
                    }
                }
                val vDelta = (variantBudget / VIRAMA_EDIT_COST).toInt().coerceAtMost(1)
                for (len in (variant.length - vDelta)..(variant.length + vDelta)) {
                    for (me in wordsByLength[len].orEmpty()) {
                        if (!devaMaskCompatible(varLo, varHi, me.loMask, me.hiMask, varMaxDistinct)) continue
                        val e = me.entry
                        if (e.word == word || e.word == variant) continue
                        if (activeOverlay != null && activeOverlay.isBlocked(e.word)) continue
                        val d = fastRawCost(variant, e.word, variantBudget)
                        if (d == WeightedEditDistance.EXCEEDED) continue
                        val penalized = penalizedOrNull(classified(e)) ?: continue
                        val personal = activeOverlay?.isPersonalWord(e.word) == true
                        recordHit(e.word, CONJUNCT_CONFUSION_COST + d, e.frequency, personal, penalized)
                    }
                }
            }
        }
        // One character left out. The lookups above find a word that has one letter more than the
        // typed word only by chance (the skeleton lookup never adds a letter), so every lexicon word
        // that is the typed word with one sign, one letter or one conjunct member put back is asked
        // for by its exact spelling. What it costs depends on what was left out, not on the keys
        // around it. Such a word is a suggestion only: it is never committed by itself, and a
        // typed word that is itself recognised gets none.
        var missing: ArrayList<Hit>? = null
        fun missingHit(entry: NepaliCoreLexicon.Entry, cost: Double) {
            val penalized = penalizedOrNull(entry) ?: return
            if (activeOverlay != null && activeOverlay.isBlocked(entry.word)) return
            val personal = activeOverlay?.isPersonalWord(entry.word) == true
            (missing ?: ArrayList<Hit>().also { missing = it })
                .add(Hit(entry.word, cost, entry.frequency, personal, penalized, missing = true))
        }
        // The words that begin with the whole typed word, or with all but its last characters, are
        // mostly few. Where the lexicon returns every one of them, they answer for every place from
        // there to the end of the word, and only the places before it are asked for string by string.
        var listedFrom = word.length + 1
        if (word.length in MISSING_CHARACTER_MIN_LISTED_PREFIX..MISSING_CHARACTER_MAX_LENGTH) {
            var listed: List<NepaliCoreLexicon.Entry> = emptyList()
            var q = word.length
            while (q >= MISSING_CHARACTER_MIN_LISTED_PREFIX) {
                val range = lexicon.wordsWithPrefix(word.substring(0, q), MISSING_CHARACTER_LIST_LIMIT)
                if (range.size >= MISSING_CHARACTER_LIST_LIMIT) break
                listed = range
                listedFrom = q
                if (range.size > MISSING_CHARACTER_SHORTEN_BELOW) break
                q--
            }
            for (entry in listed) {
                val extra = entry.word.length - word.length
                if (extra != 1 && extra != 2) continue
                val cost = missingCharacterCost(word, entry.word)
                if (cost != WeightedEditDistance.EXCEEDED) missingHit(entry, cost)
            }
        }
        forEachMissingCharacterVariant(word, listedFrom) { variant ->
            val entry = lexicon.entry(variant) ?: return@forEachMissingCharacterVariant
            missingHit(entry, missingCharacterCost(word, variant))
        }
        activeOverlay?.snapshot?.personalWords?.forEach { p ->
            if (p.word == word || !DevanagariUnicodeComposer.containsDevanagari(p.word)) return@forEach
            if (activeOverlay.isBlocked(p.word)) return@forEach
            val slip = missingCharacterCost(word, p.word)
            if (slip != WeightedEditDistance.EXCEEDED) {
                (missing ?: ArrayList<Hit>().also { missing = it })
                    .add(Hit(p.word, slip, p.frequency, personal = true, penalized = false, missing = true))
            }
            val d = fastRawCost(word, p.word, maxCost)
            if (d == WeightedEditDistance.EXCEEDED) return@forEach
            recordHit(p.word, d, p.frequency, true, false)
        }
        val missingHits = missing
        if (missingHits != null && !isValidWord(word, activeOverlay)) {
            for (h in missingHits) {
                val old = hits[h.word]
                if (old != null && (old.alias || old.cost <= h.cost)) continue
                hits[h.word] = Hit(
                    h.word,
                    h.cost,
                    maxOf(h.freq, old?.freq ?: 0),
                    h.personal || old?.personal == true,
                    h.penalized && (old?.penalized ?: true),
                    missing = true,
                )
            }
        }
        if (hits.isEmpty()) return emptyList()

        val penalizedMargin = lexicon.eligibility.correctionMargin
        class ScoredHit(val hit: Hit, val score: Double)
        val ranked = ArrayList<ScoredHit>(hits.size)
        for (h in hits.values) {
            var s = -2.0 * h.cost + frequencyNorm(h.freq)
            if (h.personal) s += PERSONAL_BOOST
            if (h.penalized) s -= penalizedMargin
            if (activeOverlay != null) s += activeOverlay.wordUsageBoost(h.word) * USAGE_TIEBREAK_WEIGHT
            ranked.add(ScoredHit(h, s))
        }
        ranked.sortWith(
            Comparator { a, b ->
                if (a.hit.alias != b.hit.alias) return@Comparator if (a.hit.alias) -1 else 1
                val sCmp = b.score.compareTo(a.score)
                if (sCmp != 0) sCmp else a.hit.word.compareTo(b.hit.word)
            },
        )
        val bestScore = ranked[0].score
        val secondScore = ranked.getOrNull(1)?.score
        return ranked.take(maxCandidates).mapIndexed { i, sh ->
            val h = sh.hit
            if (h.alias) {
                return@mapIndexed Correction(h.word, h.cost, ALIAS_CONFIDENCE, h.freq, h.personal, isRecorded = true)
            }
            var conf = exp(-0.3 * h.cost) * (0.85 + 0.15 * frequencyNorm(h.freq))
            if (h.personal) conf = minOf(1.0, conf + 0.05)
            // Ambiguity: a close runner-up lowers the confidence of the leader (and vice versa).
            if (i == 0 && secondScore != null && bestScore - secondScore < AMBIGUITY_MARGIN) conf *= 0.8
            if (i > 0) conf *= 0.8
            if (h.missing) conf = minOf(conf, MISSING_CHARACTER_MAX_CONFIDENCE)
            Correction(h.word, h.cost, conf, h.freq, h.personal)
        }
    }

    /**
     * How sure the lexicon and the rules are that [typed], a Devanagari word, is a spelling. This
     * is the judgement [suggest] makes before it looks for any correction; it knows nothing of the
     * sentence and of what the word could be corrected to.
     */
    fun spellingConfidence(typed: String, overlay: UserLexiconOverlay? = null): SpellingConfidence {
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val known = typedWord(DevanagariUnicodeComposer.normalizeDevanagari(typed.trim()), activeOverlay)
        return when {
            known.weak -> SpellingConfidence.WEAK
            known.valid -> SpellingConfidence.RECOGNISED
            else -> SpellingConfidence.UNRECOGNISED
        }
    }

    private fun typedWord(word: String, activeOverlay: UserLexiconOverlay?): TypedWord {
        val policy = lexicon.eligibility
        val exactEntry = lexicon.entry(word)
        // The typed word is judged as typed: the offensive rule limits suggestions, not input.
        val typedEligibility = exactEntry?.let {
            lexicon.eligibilityOf(it, LexiconFeature.AUTOCORRECTION, allowOffensive = true, overlay = activeOverlay)
        }
        // A recognized word that is not an ordinary candidate itself (rare, regional, unverified,
        // a bound marker) and has almost no weight: it is kept, and never replaced automatically,
        // but a much more common neighbour may be shown next to it.
        val isWeakTypedWord = exactEntry != null && typedEligibility != null &&
            typedEligibility.recognized &&
            typedEligibility.use < CandidateUse.NORMAL &&
            exactEntry.frequency <= policy.weakTypedWordMaxFrequency
        // A form that is not stored and has little behind it is treated the same way.
        val recognised = if (exactEntry == null) {
            NepaliMorphology.recognise(word, lexicon, activeOverlay, weakRoots = true)
        } else {
            null
        }
        val typedForm = if (recognised != null && policy.weakFormMaxWeight > 0) {
            recognised.takeIf { it.isWeakForm }
        } else {
            null
        }
        val valid = if (recognised != null) {
            NepaliNumberEngine.isProtected(word) || recognised.isKnown(Spelling.ALTERNATIVE, weakRoots = true)
        } else {
            isValidWord(word, activeOverlay)
        }
        return TypedWord(
            valid = valid,
            weak = isWeakTypedWord || typedForm != null,
            weight = exactEntry?.frequency ?: typedForm?.weight ?: 0,
        )
    }

    /**
     * Suggestions for the Devanagari word being typed: the shortcut expansion (if any), the typed
     * word, spelling corrections and prefix completions. With the default arguments nothing is ever
     * auto-committed; see the class documentation for the opt-in gates.
     *
     * With a [languageModel], a replacement that every gate lets through is also put to the words
     * before the cursor, and is made only if it stands there
     * ([NepaliTypingLanguageModel.replacementStands]). A replacement that does not stand keeps
     * its place as the first suggestion, so the list is the same and only the commit is left to
     * the user. A correction the alias table records is dictionary evidence and is not put to the
     * model. Without a model, and without the opt-in, nothing changes.
     */
    fun suggest(
        typed: String,
        previousWord: String? = null,
        maxCandidates: Int = 5,
        conservativeAutocorrectOptIn: Boolean = false,
        autoCommitThreshold: Double = DEFAULT_AUTO_COMMIT_THRESHOLD,
        allowPossiblyOffensive: Boolean = false,
        overlay: UserLexiconOverlay? = null,
        isLikelyProperNoun: Boolean = false,
        previousPreviousWord: String? = null,
        languageModel: NepaliTypingLanguageModel? = null,
    ): List<TransliterationCandidate> {
        if (maxCandidates <= 0) return emptyList()
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val word = DevanagariUnicodeComposer.normalizeDevanagari(typed.trim())
        if (word.isEmpty()) return emptyList()
        val previous = previousWord?.trim()?.takeIf { it.isNotEmpty() }?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
        val prevPrev = previousPreviousWord?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }

        val head = ArrayList<TransliterationCandidate>()
        activeOverlay?.expansionFor(word)?.let { head.add(TransliterationCandidate(it, 1.0, isAutoCommit = false)) }
        if (!DevanagariUnicodeComposer.containsDevanagari(word)) {
            head.add(TransliterationCandidate(word, 1.0, isAutoCommit = false, isVerbatim = true))
            return head.take(maxCandidates)
        }

        val policy = lexicon.eligibility
        val typedWord = typedWord(word, activeOverlay)
        val typedWeight = typedWord.weight
        val isWeakTyped = typedWord.weak
        val valid = typedWord.valid
        // An accepted alternative is a word: it stays as typed, and its standard spelling is
        // offered next to it, never in its place.
        val standard = if (valid && !isWeakTyped) standardOf(word, activeOverlay) else null
        val rawCorrections = if (valid && !isWeakTyped) {
            emptyList()
        } else {
            corrections(word, CORRECTION_POOL, allowPossiblyOffensive, activeOverlay)
        }
        val corrections = if (isWeakTyped) {
            // Never auto-commit (0% FAR), but still surface a strongly higher-frequency ordinary
            // neighbour (e.g. निर्नय -> निर्णय) as a suggestion.
            val minNeighbourFreq = maxOf(policy.weakTypedWordMinNeighbourFrequency, typedWeight * 10)
            // A word known only through the recognition tail has no evidence of its own beyond
            // being listed, so it must not hide a far stronger neighbour that an ordinary weak
            // word would be too far from. Both rules are off unless the configuration sets them.
            val widerCost = policy.recognitionOnlyNeighbourMaxEditCost
            val conjunctClass = policy.recognitionOnlyMissingConjunctMember
            val recognitionOnly = (widerCost > 0.0 || conjunctClass) && lexicon.isRecognitionOnly(word)
            rawCorrections.filter { c ->
                val ce = lexicon.entry(c.word)
                val near = c.cost <= policy.weakTypedWordMaxEditCost || (
                    recognitionOnly &&
                        (c.cost <= widerCost || (conjunctClass && lacksOneConjunctMember(word, c.word)))
                    )
                near &&
                    ce != null &&
                    lexicon.eligibilityOf(ce, LexiconFeature.AUTOCORRECTION, allowPossiblyOffensive).use ==
                    CandidateUse.NORMAL &&
                    ce.frequency >= minNeighbourFreq
            }
        } else {
            rawCorrections
        }

        fun contextBoost(w: String): Double {
            if (previous == null) return 0.0
            var boost = 0.0
            val bw = lexicon.bigramWeight(previous, w)
            if (bw > 0) boost += 1.0 + bw / 100.0
            if (prevPrev != null) {
                val tw = lexicon.trigramWeight(prevPrev, previous, w)
                if (tw > 0) boost += 1.5 + tw / 100.0
            }
            if (activeOverlay != null) {
                val ubw = activeOverlay.userBigramWeight(previous, w)
                if (ubw > 0) boost += 0.9 + ubw / 100.0
            }
            return boost
        }

        val scores = LinkedHashMap<String, Double>()
        fun offer(w: String, s: Double) {
            if (w == word) return
            val old = scores[w]
            if (old == null || s > old) scores[w] = s
        }
        for (c in corrections) {
            var s = 3.0 - 2.0 * c.cost + frequencyNorm(c.frequency) + contextBoost(c.word)
            if (c.isPersonal) s += PERSONAL_BOOST
            if (activeOverlay != null) {
                s += activeOverlay.wordUsageBoost(c.word) * USAGE_TIEBREAK_WEIGHT
                if (activeOverlay.isCorrectionSuppressed(word, c.word)) s -= 1.0
            }
            offer(c.word, s)
        }
        for (e in lexicon.wordsWithPrefix(word, PREFIX_POOL + 8)) {
            val use = lexicon.eligibilityOf(
                e,
                LexiconFeature.WORD_COMPLETION,
                allowPossiblyOffensive,
                activeOverlay,
            ).use
            if (use < CandidateUse.PENALIZED) continue
            if (activeOverlay != null && activeOverlay.isBlocked(e.word)) continue
            val personal = activeOverlay?.isPersonalWord(e.word) == true
            val usageBoost = activeOverlay?.wordUsageBoost(e.word)?.times(USAGE_TIEBREAK_WEIGHT) ?: 0.0
            val margin = if (use == CandidateUse.PENALIZED) policy.correctionMargin else 0.0
            offer(
                e.word,
                1.0 + 1.5 * frequencyNorm(e.frequency) + contextBoost(e.word) + usageBoost - margin +
                    if (personal) PERSONAL_BOOST else 0.0,
            )
        }
        activeOverlay?.personalWordsWithPrefix(word, limit = PREFIX_POOL)?.forEach { p ->
            if (DevanagariUnicodeComposer.containsDevanagari(p.word)) {
                val usageBoost = activeOverlay.wordUsageBoost(p.word) * USAGE_TIEBREAK_WEIGHT
                offer(p.word, 1.0 + 1.5 * frequencyNorm(p.frequency) + contextBoost(p.word) + usageBoost + PERSONAL_BOOST)
            }
        }

        val best = corrections.firstOrNull()
        val autoTarget = if (
            best != null &&
            conservativeAutocorrectOptIn &&
            best.confidence >= autoCommitThreshold &&
            !valid &&
            !isLikelyProperNoun &&
            letterCount(word) >= MIN_AUTOCORRECT_LETTERS &&
            word.length >= MIN_AUTOCORRECT_CODE_UNITS &&
            activeOverlay?.isCorrectionSuppressed(word, best.word) != true
        ) best.word else null
        // The words before the cursor can keep a replacement from being made, never cause one.
        val withheld = autoTarget != null && best != null && !best.isRecorded && languageModel != null &&
            !languageModel.replacementStands(word, autoTarget, previous, prevPrev)

        val ranked = scores.entries.sortedWith(
            Comparator { a, b ->
                val vCmp = b.value.compareTo(a.value)
                if (vCmp != 0) vCmp else a.key.compareTo(b.key)
            },
        ).map { it.key to it.value }
        val verbatimScore = if (valid) 5.0 else 2.0
        val ordered = ArrayList<Triple<String, Double, Int>>() // text, score, kind (0 normal, 1 verbatim, 2 auto)
        if (autoTarget != null) {
            ordered.add(Triple(autoTarget, (ranked.firstOrNull()?.second ?: 3.0) + 1.0, if (withheld) 0 else 2))
            ordered.add(Triple(word, verbatimScore, 1))
            for ((w, s) in ranked) if (w != autoTarget) ordered.add(Triple(w, s, 0))
        } else if (valid && corrections.isEmpty()) {
            ordered.add(Triple(word, verbatimScore, 1))
            if (standard != null) ordered.add(Triple(standard, STANDARD_SPELLING_SCORE, 0))
            for ((w, s) in ranked) if (w != standard) ordered.add(Triple(w, s, 0))
        } else {
            // Suggestions only (never auto-committed when valid): best correction first, typed word one tap away.
            val firstCorrection = ranked.firstOrNull()
            if (firstCorrection != null) ordered.add(Triple(firstCorrection.first, firstCorrection.second, 0))
            ordered.add(Triple(word, verbatimScore, 1))
            for ((w, s) in ranked.drop(1)) ordered.add(Triple(w, s, 0))
        }
        val slots = (maxCandidates - head.size).coerceAtLeast(if (head.isEmpty()) 1 else 0)
        val body = ordered.take(slots)
        val conf = softmax(body.map { it.second })
        for ((i, t) in body.withIndex()) {
            head.add(TransliterationCandidate(t.first, conf[i], isAutoCommit = t.third == 2, isVerbatim = t.third == 1))
        }
        return head.take(maxCandidates)
    }

    /**
     * A starter-list entry as the whole lexicon knows it: the dictionary asset may classify a word
     * that the starter list also holds, and that classification decides its eligibility.
     */
    private fun classified(entry: NepaliCoreLexicon.Entry): NepaliCoreLexicon.Entry =
        if (lexicon.binaryIndex == null) entry else lexicon.entry(entry.word) ?: entry

    private fun rawCost(a: String, b: String, maxCost: Double): Double = WeightedEditDistance.distance(
        a, b, maxCost,
        substitution = { x, y -> substitutionCost(x, y) },
        insertion = { c, _ -> insertDeleteCost(c) },
        deletion = { c, _ -> insertDeleteCost(c) },
        transposition = GENERAL_EDIT_COST,
    )

    companion object {
        const val PHONETIC_CONFUSION_COST: Double = 0.35
        const val VIRAMA_EDIT_COST: Double = 0.45
        const val CONJUNCT_CONFUSION_COST: Double = 0.45
        const val ADJACENT_KEY_COST: Double = 0.5
        const val NASAL_EDIT_COST: Double = 0.55
        const val GENERAL_EDIT_COST: Double = 1.0
        const val DEFAULT_AUTO_COMMIT_THRESHOLD: Double = 0.85

        /**
         * A left-out vowel sign, visarga or nukta. A left-out halant costs [VIRAMA_EDIT_COST], a
         * left-out nasal sign [NASAL_EDIT_COST], a left-out consonant or independent vowel
         * [GENERAL_EDIT_COST]: a sign is skipped more easily than a letter.
         */
        const val MISSING_SIGN_COST: Double = 0.6

        /** A left-out member of a conjunct together with its halant, counted as one slip. */
        const val MISSING_CONJUNCT_MEMBER_COST: Double = 0.7

        /**
         * Greatest confidence of a word that was found only as the typed word with one character
         * put back. It is below [DEFAULT_AUTO_COMMIT_THRESHOLD]: such a word is suggested, never
         * committed by itself.
         */
        const val MISSING_CHARACTER_MAX_CONFIDENCE: Double = 0.8

        /** Longer words are not asked for with one character put back (the cost grows with the length). */
        const val MISSING_CHARACTER_MAX_LENGTH: Int = 32

        /** A beginning of the typed word of at least this many code units may be answered by a list. */
        private const val MISSING_CHARACTER_MIN_LISTED_PREFIX = 4

        /** A list of fewer words than this is every word with that beginning. */
        private const val MISSING_CHARACTER_LIST_LIMIT = 64

        /** With at most this many words in the list, the beginning one character shorter is tried too. */
        private const val MISSING_CHARACTER_SHORTEN_BELOW = 8

        /** Tokens with fewer base letters (consonants/independent vowels) are never auto-corrected. */
        const val MIN_AUTOCORRECT_LETTERS: Int = 2

        /** Tokens shorter than this many UTF-16 code units (letters + signs) are never auto-corrected. */
        const val MIN_AUTOCORRECT_CODE_UNITS: Int = 4

        private const val PERSONAL_BOOST = 0.6

        /** Confidence of a correction that the alias table confirms. */
        private const val ALIAS_CONFIDENCE = 0.97
        private const val USAGE_TIEBREAK_WEIGHT = 0.35
        private const val AMBIGUITY_MARGIN = 0.25
        private const val CORRECTION_POOL = 8
        private const val PREFIX_POOL = 6
        private const val BINARY_SKELETON_POOL = 96
        private const val BINARY_VARIANT_SKELETON_POOL = 48

        private val CONFUSION_GROUPS: List<String> = listOf(
            "\u092C\u0935", // ब व
            "\u0938\u0936\u0937", // स श ष
            "\u093F\u0940", // ि ी
            "\u0941\u0942", // ु ू
            "\u0947\u0948", // े ै
            "\u094B\u094C", // ो ौ
            "\u0907\u0908", // इ ई
            "\u0909\u090A", // उ ऊ
            "\u0923\u0928", // ण न
            "\u0924\u091F", // त ट
            "\u0925\u0920", // थ ठ
            "\u0926\u0921", // द ड
            "\u0927\u0922", // ध ढ
            "\u0902\u0901", // ं ँ
        )

        /** Common Nepali visual and phonetic conjunct substitutions. */
        private val CONJUNCT_REWRITES: List<Pair<String, String>> = listOf(
            "\u0927\u094D\u092F" to "\u0926\u094D\u092F", // ध्य -> द्य
            "\u0927" to "\u0926\u094D\u092F", // ध -> द्य
            "\u0926\u094D\u092F" to "\u0927", // द्य -> ध
            "\u0926" to "\u0926\u094D\u0935", // द -> द्व
            "\u0926\u094D\u0935" to "\u0926", // द्व -> द
            "\u0926" to "\u0926\u094D\u0926", // द -> द्द
            "\u0926\u094D\u0926" to "\u0926", // द्द -> द
            "\u0924" to "\u0924\u094D\u0924", // त -> त्त
            "\u0924\u094D\u0924" to "\u0924", // त्त -> त
            "\u0915" to "\u0915\u094D\u0915", // क -> क्क
            "\u0915\u094D\u0915" to "\u0915", // क्क -> क
            "\u091B" to "\u0915\u094D\u0937", // छ -> क्ष
            "\u0915\u094D\u0937" to "\u091B", // क्ष -> छ
            "\u0917\u094D\u092F" to "\u091C\u094D\u091E", // ग्य -> ज्ञ
            "\u091C\u094D\u091E" to "\u0917\u094D\u092F", // ज्ञ -> ग्य
        )

        /**
         * Whether [shorter] is [longer] without one member of a conjunct: [longer] has one consonant
         * with its halanta more, next to a consonant (`ष्ट्र` for `ष्ट`, `त्त` for `त`, `र्म` for `म`),
         * and nothing else differs. This is the slip of leaving out a half letter or a rakar.
         */
        fun lacksOneConjunctMember(shorter: String, longer: String): Boolean {
            if (longer.length != shorter.length + 2) return false
            var prefix = 0
            while (prefix < shorter.length && shorter[prefix] == longer[prefix]) prefix++
            var suffix = 0
            while (suffix < shorter.length - prefix &&
                shorter[shorter.length - 1 - suffix] == longer[longer.length - 1 - suffix]
            ) {
                suffix++
            }
            if (prefix + suffix != shorter.length) return false
            val first = longer[prefix]
            val second = longer[prefix + 1]
            val before = if (prefix > 0) longer[prefix - 1] else null
            val after = if (prefix + 2 < longer.length) longer[prefix + 2] else null
            return when {
                first == DevanagariScript.VIRAMA && DevanagariScript.isConsonant(second) ->
                    before != null && DevanagariScript.isConsonant(before)
                DevanagariScript.isConsonant(first) && second == DevanagariScript.VIRAMA ->
                    after != null && DevanagariScript.isConsonant(after)
                else -> false
            }
        }

        /** Place of the standard spelling of an accepted alternative: after the typed word, before the rest. */
        private const val STANDARD_SPELLING_SCORE = 4.0

        private fun insertDeleteCost(c: Char): Double = when (c) {
            DevanagariScript.VIRAMA -> VIRAMA_EDIT_COST
            DevanagariScript.ANUSVARA, DevanagariScript.CANDRABINDU -> NASAL_EDIT_COST
            else -> GENERAL_EDIT_COST
        }

        private const val FIRST_CONSONANT = '\u0915' // क
        private const val LAST_CONSONANT = '\u0939' // ह
        private const val FIRST_VOWEL = '\u0905' // अ
        private const val LAST_VOWEL = '\u0914' // औ
        private const val FIRST_VOWEL_SIGN = '\u093E' // ा
        private const val LAST_VOWEL_SIGN = '\u094C' // ौ
        private const val NO_CHARACTER = '\u0000'

        private fun endsAConsonant(c: Char): Boolean = DevanagariScript.isConsonant(c) || c == DevanagariScript.NUKTA

        private fun isSignOnAConsonant(c: Char): Boolean =
            DevanagariScript.isDependentVowel(c) || c == DevanagariScript.VIRAMA || c == DevanagariScript.NUKTA

        /**
         * What it costs that [candidate] is [typed] with one character put back, or
         * [WeightedEditDistance.EXCEEDED] when it is not: a halant [VIRAMA_EDIT_COST], a nasal sign
         * [NASAL_EDIT_COST], another sign [MISSING_SIGN_COST], a member of a conjunct or a final
         * consonant with its halant [MISSING_CONJUNCT_MEMBER_COST], a consonant or a vowel letter
         * [GENERAL_EDIT_COST].
         * The keys around the place play no part: a neighbouring key is evidence for a wrong
         * character, not for a missing one.
         */
        internal fun missingCharacterCost(typed: String, candidate: String): Double {
            val n = typed.length
            val extra = candidate.length - n
            if (extra != 1 && extra != 2) return WeightedEditDistance.EXCEEDED
            var head = 0
            while (head < n && typed[head] == candidate[head]) head++
            var tail = 0
            while (tail < n - head && typed[n - 1 - tail] == candidate[candidate.length - 1 - tail]) tail++
            if (head + tail < n) return WeightedEditDistance.EXCEEDED
            val c = candidate[head]
            if (extra == 2) {
                val d = candidate[head + 1]
                val before = if (head > 0) candidate[head - 1] else NO_CHARACTER
                val after = if (head + 2 < candidate.length) candidate[head + 2] else NO_CHARACTER
                val halfBefore = DevanagariScript.isConsonant(c) && d == DevanagariScript.VIRAMA &&
                    (DevanagariScript.isConsonant(after) || DevanagariScript.isJoiner(after) || after == NO_CHARACTER)
                val halfAfter = c == DevanagariScript.VIRAMA && DevanagariScript.isConsonant(d) &&
                    endsAConsonant(before)
                return if (halfBefore || halfAfter) MISSING_CONJUNCT_MEMBER_COST else WeightedEditDistance.EXCEEDED
            }
            return when {
                c == DevanagariScript.VIRAMA -> VIRAMA_EDIT_COST
                c == DevanagariScript.ANUSVARA || c == DevanagariScript.CANDRABINDU -> NASAL_EDIT_COST
                DevanagariScript.isDependentVowel(c) || c == DevanagariScript.VISARGA || c == DevanagariScript.NUKTA ->
                    MISSING_SIGN_COST
                else -> GENERAL_EDIT_COST
            }
        }

        /**
         * Calls [visit] with every string that is [word] with one character put back at a place
         * before [until] (a number of code units from the start), where the result is a well-formed
         * sequence: a consonant anywhere; a vowel letter where no sign follows; after a consonant a
         * vowel sign, the halant (before a consonant or at the end) or the nukta; after a syllable a
         * nasal sign or the visarga; and a member of a conjunct with its halant, before a consonant,
         * after one, or as the last letter of the word. A string may be visited twice.
         *
         * Each string is one exact lookup for the caller. A word of n code units with c consonants
         * gives at most 53 (n + 1) + 93 c + 4 n + 37 strings (37 consonants, 16 vowel letters, 15
         * vowel signs), so the work grows in proportion to the length; words longer than
         * [MISSING_CHARACTER_MAX_LENGTH] are left out.
         */
        private inline fun forEachMissingCharacterVariant(word: String, until: Int, visit: (String) -> Unit) {
            val n = word.length
            if (n < 2 || n > MISSING_CHARACTER_MAX_LENGTH) return
            val one = CharArray(n + 1)
            val two = CharArray(n + 2)
            for (i in 0 until n) {
                one[i + 1] = word[i]
                two[i + 2] = word[i]
            }
            for (q in 0..minOf(n, until - 1)) {
                val prev = if (q > 0) word[q - 1] else NO_CHARACTER
                val next = if (q < n) word[q] else NO_CHARACTER
                val afterConsonant = endsAConsonant(prev)
                val beforeConsonant = DevanagariScript.isConsonant(next)
                val beforeSign = isSignOnAConsonant(next)
                val beforeJoiner = DevanagariScript.isJoiner(next)
                if (next != DevanagariScript.NUKTA) {
                    for (c in FIRST_CONSONANT..LAST_CONSONANT) {
                        if (c == prev) continue
                        one[q] = c
                        visit(one.concatToString())
                    }
                }
                if (!beforeSign) {
                    for (c in FIRST_VOWEL..LAST_VOWEL) {
                        if (c == prev) continue
                        one[q] = c
                        visit(one.concatToString())
                    }
                }
                if (afterConsonant) {
                    if (!beforeSign) {
                        for (c in FIRST_VOWEL_SIGN..LAST_VOWEL_SIGN) {
                            one[q] = c
                            visit(one.concatToString())
                        }
                    }
                    if (beforeConsonant || beforeJoiner || q == n) {
                        one[q] = DevanagariScript.VIRAMA
                        visit(one.concatToString())
                    }
                    if (prev != DevanagariScript.NUKTA && next != DevanagariScript.NUKTA) {
                        one[q] = DevanagariScript.NUKTA
                        visit(one.concatToString())
                    }
                }
                val afterSyllable = afterConsonant || DevanagariScript.isDependentVowel(prev) ||
                    DevanagariScript.isIndependentVowel(prev)
                if (afterSyllable && !beforeSign && !DevanagariScript.isVowelModifier(next)) {
                    one[q] = DevanagariScript.CANDRABINDU
                    visit(one.concatToString())
                    one[q] = DevanagariScript.ANUSVARA
                    visit(one.concatToString())
                    one[q] = DevanagariScript.VISARGA
                    visit(one.concatToString())
                }
                if (beforeConsonant || beforeJoiner || (q == n && afterSyllable)) {
                    two[q + 1] = DevanagariScript.VIRAMA
                    for (c in FIRST_CONSONANT..LAST_CONSONANT) {
                        two[q] = c
                        visit(two.concatToString())
                    }
                }
                if (afterConsonant && next != DevanagariScript.VIRAMA && next != DevanagariScript.NUKTA) {
                    two[q] = DevanagariScript.VIRAMA
                    for (c in FIRST_CONSONANT..LAST_CONSONANT) {
                        two[q + 1] = c
                        visit(two.concatToString())
                    }
                }
                if (q < n) {
                    one[q] = word[q]
                    two[q] = word[q]
                }
            }
        }

        /**
         * Generates single-step homorganic half-nasal insertion variants before medial Devanagari
         * stop consonants (labial `प/फ/ब/भ` -> `म्`, dental `त/थ/द/ध` -> `न्`, velar `क/ख/ग/घ` -> `ङ्`,
         * palatal `च/छ/ज/झ` -> `ञ्`, retroflex `ट/ठ/ड/ढ` -> `ण्`) plus anusvara `ं`.
         */
        private fun homorganicNasalVariants(word: String): List<String> {
            if (word.length < 3) return emptyList()
            val out = LinkedHashSet<String>()
            for (i in 1 until word.length) {
                val prev = word[i - 1]
                if (prev == DevanagariScript.VIRAMA ||
                    prev == DevanagariScript.ANUSVARA ||
                    prev == DevanagariScript.CANDRABINDU
                ) {
                    continue
                }
                val halfNasal = when (word[i]) {
                    '\u092A', '\u092B', '\u092C', '\u092D' -> "\u092E\u094D" // प फ ब भ -> म्
                    '\u0924', '\u0925', '\u0926', '\u0927' -> "\u0928\u094D" // त थ द ध -> न्
                    '\u0915', '\u0916', '\u0917', '\u0918' -> "\u0919\u094D" // क ख ग घ -> ङ्
                    '\u091A', '\u091B', '\u091C', '\u091D' -> "\u091E\u094D" // च छ ज झ -> ञ्
                    '\u091F', '\u0920', '\u0921', '\u0922' -> "\u0923\u094D" // ट ठ ड ढ -> ण्
                    else -> null
                } ?: continue
                val prefix = word.substring(0, i)
                val suffix = word.substring(i)
                out.add(DevanagariUnicodeComposer.normalizeDevanagari(prefix + halfNasal + suffix))
                out.add(DevanagariUnicodeComposer.normalizeDevanagari(prefix + DevanagariScript.ANUSVARA + suffix))
            }
            return out.toList()
        }

        private fun conjunctVariants(word: String): List<String> {
            val out = LinkedHashSet<String>()
            for ((from, to) in CONJUNCT_REWRITES) {
                var idx = word.indexOf(from)
                while (idx >= 0) {
                    // Avoid expanding a single consonant that is already part of the target conjunct.
                    val alreadyExpanded = from.length == 1 && to.length > 1 && word.startsWith(to, idx)
                    val isDhyaMatch = from == "\u0927" && word.startsWith("\u0927\u094D\u092F", idx)
                    val isKshaMatch = from == "\u0915" && word.startsWith("\u0915\u094D\u0937", idx)
                    if (!alreadyExpanded && !isDhyaMatch && !isKshaMatch) {
                        val candidate = DevanagariUnicodeComposer.normalizeDevanagari(
                            word.substring(0, idx) + to + word.substring(idx + from.length),
                        )
                        if (candidate != word) out.add(candidate)
                    }
                    idx = word.indexOf(from, idx + 1)
                }
            }
            return out.toList()
        }

        private const val SUB_GENERAL: Byte = 0
        private const val SUB_CONFUSABLE: Byte = 1
        private const val SUB_ADJACENT: Byte = 2

        /** Zero-boxing O(1) lookup table for Devanagari character pairs (`U+0900..U+097F`). */
        private val DEVA_SUB_TABLE: ByteArray by lazy {
            val table = ByteArray(128 * 128)
            for (pairVal in ADJACENT) {
                val x = ((pairVal ushr 16) and 0xFFFF).toInt()
                val y = (pairVal and 0xFFFF).toInt()
                if (x in 0x0900..0x097F && y in 0x0900..0x097F) {
                    table[(x - 0x0900) * 128 + (y - 0x0900)] = SUB_ADJACENT
                }
            }
            for (g in CONFUSION_GROUPS) {
                for (x in g) {
                    val xi = x.code - 0x0900
                    if (xi !in 0..127) continue
                    for (y in g) {
                        if (x == y) continue
                        val yi = y.code - 0x0900
                        if (yi in 0..127) table[xi * 128 + yi] = SUB_CONFUSABLE
                    }
                }
            }
            table
        }

        private val CONFUSABLE: Set<Long> = buildSet {
            for (g in CONFUSION_GROUPS) for (x in g) for (y in g) if (x != y) add(pair(x, y))
        }

        /** Pairs of single-character outputs of horizontally neighbouring (or same-key shifted) Bakaman keys. */
        private val ADJACENT: Set<Long> by lazy { buildBakamanAdjacency() }

        private fun pair(x: Char, y: Char): Long = (x.code.toLong() shl 16) or y.code.toLong()

        private fun devaMaskLo(word: String): Long {
            var mask = 0L
            for (i in word.indices) {
                val off = word[i].code - 0x0900
                if (off in 0..63) mask = mask or (1L shl off)
            }
            return mask
        }

        private fun devaMaskHi(word: String): Long {
            var mask = 0L
            for (i in word.indices) {
                val off = word[i].code - 0x0940
                if (off in 0..63) mask = mask or (1L shl off)
            }
            return mask
        }

        private fun devaMaskCompatible(aLo: Long, aHi: Long, bLo: Long, bHi: Long, maxDistinctDiff: Int): Boolean {
            val onlyA = (aLo and bLo.inv()).countOneBits() + (aHi and bHi.inv()).countOneBits()
            if (onlyA > maxDistinctDiff) return false
            val onlyB = (bLo and aLo.inv()).countOneBits() + (bHi and aHi.inv()).countOneBits()
            return onlyB <= maxDistinctDiff
        }

        /** `true` when [x] and [y] are a known Nepali spelling confusion. */
        fun isPhoneticConfusion(x: Char, y: Char): Boolean = pair(x, y) in CONFUSABLE

        /** `true` when [x] and [y] are typed by neighbouring Bakaman keys. */
        fun isBakamanNeighbour(x: Char, y: Char): Boolean = pair(x, y) in ADJACENT

        internal fun substitutionCost(x: Char, y: Char): Double {
            val xi = x.code - 0x0900
            val yi = y.code - 0x0900
            if (xi in 0..127 && yi in 0..127) {
                return when (DEVA_SUB_TABLE[xi * 128 + yi]) {
                    SUB_CONFUSABLE -> PHONETIC_CONFUSION_COST
                    SUB_ADJACENT -> ADJACENT_KEY_COST
                    else -> GENERAL_EDIT_COST
                }
            }
            return when {
                pair(x, y) in CONFUSABLE -> PHONETIC_CONFUSION_COST
                pair(x, y) in ADJACENT -> ADJACENT_KEY_COST
                else -> GENERAL_EDIT_COST
            }
        }

        private val KEY_ROWS = listOf(
            "`1234567890-=" to "~!@#\$%^&*()_+",
            "qwertyuiop[]\\" to "QWERTYUIOP{}|",
            "asdfghjkl;'" to "ASDFGHJKL:\"",
            "zxcvbnm,./" to "ZXCVBNM<>?",
        )

        private fun buildBakamanAdjacency(): Set<Long> {
            val result = HashSet<Long>()
            fun out(c: Char): Char? = BakamanKeyMapper.mapAsciiKey(c)?.takeIf { it.length == 1 }?.get(0)
            fun link(a: Char, b: Char) {
                val x = out(a) ?: return
                val y = out(b) ?: return
                if (x == y) return
                result.add(pair(x, y))
                result.add(pair(y, x))
            }
            for ((normal, shift) in KEY_ROWS) {
                for (i in normal.indices) {
                    link(normal[i], shift[i])
                    if (i + 1 < normal.length) {
                        link(normal[i], normal[i + 1])
                        link(shift[i], shift[i + 1])
                    }
                }
            }
            return result
        }

        private fun letterCount(word: String): Int =
            word.count { DevanagariScript.isConsonant(it) || DevanagariScript.isIndependentVowel(it) }
    }
}

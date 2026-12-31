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

import org.akshar.linguistics.context.RomanContextRule
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.numbers.NepaliNumberEngine
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Hybrid Romanized-Nepali to Devanagari transliterator.
 *
 * Pipeline for every token:
 * 1. **Input guard** – URLs, e-mail addresses, `@handles`, `#hashtags`, digits/version strings and
 *    snake_case/camelCase identifiers are returned verbatim ([isBypassedToken]). Letter case means
 *    nothing else: `Hamro`, `HAMRO` and `haMro` get the row of `hamro` ([RomanWordCase]).
 * 2. **Code-switching** – common English words (`office`, `meeting`, `email`, ...) are offered
 *    verbatim; unless the token is also an explicit Nepali alias, the English word is ranked first and
 *    nothing is auto-committed, so `आज office जान अलि ढिला हुन्छ` types naturally.
 * 3. **Lexicon + phonetic lattice** – exact/alias/phonetic-key lookup in [NepaliCoreLexicon] merged
 *    with [PhoneticSyllableLattice] spellings for unseen words.
 * 4. **Context** – bigrams with `previousNepaliWord` boost likely continuations (`मेरो` -> `नाम`).
 * 5. **Verbatim fallback** – the Latin token is always offered (when `maxCandidates >= 2`).
 * 6. **Language model (optional)** – a call that is given a [NepaliTypingLanguageModel] adds its
 *    bounded context evidence to the candidates when there are previous words
 *    ([NepaliTypingLanguageModel.addContextEvidence]). Without one, or without previous words,
 *    the ranking is exactly what it was.
 * 7. **Kind of the previous word (optional)** – a call that is given a [RomanContextRule] adds a
 *    bounded shift to candidates that the kind of the previous word (a number, a noun with a case
 *    marker, a verb form) makes more or less likely. Without one, or without a previous word, the
 *    ranking is exactly what it was.
 *
 * Phase 2 additions (all optional, Phase 1 behaviour is unchanged with the defaults):
 * - an [EnglishWordEngine] (constructor or per call) recognises real English words beyond the
 *   built-in code-switch list. Such a word is ranked first only when the token has no explicit or
 *   exact Nepali reading (so `ram` still gives `राम`), and is otherwise offered right after the
 *   best Devanagari candidate;
 * - a [UserLexiconOverlay] adds shortcut expansions (offered first, never auto-committed), boosts
 *   personal words, removes blocked words and stops auto-committing a conversion the user has
 *   rejected before;
 * - possibly offensive lexicon entries are never offered unsolicited (completions, phonetic
 *   neighbours) unless `allowPossiblyOffensive` is `true`; when the user typed the exact reading
 *   it is still offered, but never auto-committed.
 *
 * Which lexicon entries may be produced is asked of [NepaliCoreLexicon.eligibilityOf] for
 * [LexiconFeature.TRANSLITERATION] (completions: [LexiconFeature.WORD_COMPLETION]): an entry that
 * is produced on an exact match only (unverified) is offered when the typed letters are exactly
 * its romanization and never through a phonetic or skeleton match; a penalized entry (rare,
 * regional) must make up [LexiconEligibilityConfig.transliterationMargin] against an ordinary
 * candidate of the same fit, so a rare word the user spells out is still reached; an entry that is
 * never produced (fragment, misspelling) is skipped, and an exactly typed misspelling leads to its
 * preferred form through the alias table. A word the user has taught the keyboard outranks its tier.
 *
 * Opt-in Architecture A enhancements (model-free, see
 * `docs/adr/0005-nikit-transliteration-integration.md`) are enabled only by passing
 * [TransliterationEnhancementConfig.ARCHITECTURE_A]; the default
 * [TransliterationEnhancementConfig.DISABLED] keeps production behaviour byte-identical.
 */
class RomanizedNepaliTransliterator(
    private val lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default(),
    private val englishEngine: EnglishWordEngine? = null,
    private val enhancementConfig: TransliterationEnhancementConfig = TransliterationEnhancementConfig.DISABLED,
) {

    /**
     * Two-argument constructor kept explicitly for binary compatibility (JVM consumers compiled
     * against `0.7.x`) and for Swift/Objective-C callers, where Kotlin/Native does not export
     * default arguments (`RomanizedNepaliTransliterator(lexicon:englishEngine:)`).
     */
    constructor(
        lexicon: NepaliCoreLexicon,
        englishEngine: EnglishWordEngine?,
    ) : this(lexicon, englishEngine, TransliterationEnhancementConfig.DISABLED)

    fun isBypassedToken(token: String): Boolean = isBypassedToken(token, null)

    /** [isBypassedToken] for a user whose own words and choices are in [overlay]. */
    internal fun isBypassedToken(token: String, overlay: UserLexiconOverlay?): Boolean {
        val t = token.trim()
        return isBypassedForm(t) || caseReading(t, englishEngine, overlay) == RomanCaseReading.IDENTIFIER
    }

    /**
     * The form of a typed word under which the user's choices for it are remembered: the lower-case
     * form when the engine knows a Nepali reading of the letters, so that all case variants of a word
     * share what was learned, and otherwise [token] as typed.
     */
    fun learningInputOf(token: String, overlay: UserLexiconOverlay? = null): String {
        val t = token.trim()
        val folded = NepaliPhonetics.chatXhAsChh(RomanWordCase.fold(t))
        if (folded == t || isBypassedForm(t)) return t
        val known = RomanWordCase.nepaliEvidence(normalizedQuery(folded), lexicon, overlay, readsCuratedAliases)
        return if (known == RomanWordCase.NepaliEvidence.NONE) t else folded
    }

    private val readsCuratedAliases: Boolean
        get() = enhancementConfig.enabled && enhancementConfig.enableDirectNepaliAliases

    private fun normalizedQuery(folded: String): String {
        val query = NepaliPhonetics.chatXhAsChh(folded)
        return if (enhancementConfig.enabled && enhancementConfig.enableChatNormalization) {
            NikitInspiredEnhancements.normalizeElongation(query)
        } else {
            query
        }
    }

    private fun caseReading(
        token: String,
        english: EnglishWordEngine?,
        overlay: UserLexiconOverlay?,
    ): RomanCaseReading {
        if (english != null && token in english.names) return RomanCaseReading.NAME
        if (!RomanWordCase.hasInnerCapital(token)) return RomanCaseReading.WORD
        val query = normalizedQuery(RomanWordCase.fold(token))
        return RomanWordCase.read(token, query, lexicon, english, overlay, readsCuratedAliases)
    }

    /** Tokens that are no Roman word by their form alone; [t] is trimmed. */
    private fun isBypassedForm(t: String): Boolean {
        val len = t.length
        if (len == 0) return true
        // Every non-ASCII-letter form (URLs, emails, domains, @handles, #tags, digits, _, punctuation)
        // contains at least one character outside ASCII a..z / A..Z.
        for (i in 0 until len) {
            val c = t[i]
            if (c !in 'a'..'z' && c !in 'A'..'Z') return true
        }
        return false
    }

    fun transliterate(
        romanizedWord: String,
        previousNepaliWord: String? = null,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        englishEngine: EnglishWordEngine? = this.englishEngine,
        previousPreviousNepaliWord: String? = null,
        languageModel: NepaliTypingLanguageModel? = null,
        contextRule: RomanContextRule? = null,
    ): List<TransliterationCandidate> {
        val token = romanizedWord.trim()
        if (token.isEmpty() || maxCandidates <= 0) return emptyList()
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val expansion = if (maxCandidates >= 2) activeOverlay?.expansionFor(token) else null
        val caseReading = if (isBypassedForm(token)) null else caseReading(token, englishEngine, activeOverlay)
        if (caseReading == null || caseReading == RomanCaseReading.IDENTIFIER) {
            val verbatim = TransliterationCandidate(token, 1.0, isAutoCommit = false, isVerbatim = true)
            return if (expansion != null) {
                listOf(TransliterationCandidate(expansion, 1.0, isAutoCommit = false), verbatim)
            } else {
                listOf(verbatim)
            }
        }
        val enh = enhancementConfig
        val lower = normalizedQuery(RomanWordCase.fold(token))
        val previous = previousNepaliWord?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
        val prevPrev = previousPreviousNepaliWord?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }

        val scores = HashMap<String, Double>()
        fun offer(word: String, score: Double) {
            val old = scores[word]
            if (old == null || score > old) scores[word] = score
        }

        // Lexicon: explicit aliases, romanization and phonetic keys.
        var hasExplicitNepaliAlias = false
        var hasExactNepaliReading = false
        var hasListedSpelling = false
        var hasStrongNepaliLooseMatch = false
        // The best score of a word that the letters spell as they were typed.
        var plausibleReading: Double? = null
        fun offerReading(word: String, score: Double) {
            offer(word, score)
            plausibleReading = maxOf(plausibleReading ?: score, score)
        }
        val typedExactly = HashSet<String>()
        val exactStaticWords = if (activeOverlay != null) HashSet<String>() else null
        val strictAspiration = enh.enabled && enh.enableAspirationFidelity
        val policy = lexicon.eligibility

        // The tier decides here; the offensive rule is applied to the finished list below, where
        // it is known which words were typed exactly.
        fun useOf(entry: NepaliCoreLexicon.Entry): CandidateUse = lexicon
            .eligibilityOf(entry, LexiconFeature.TRANSLITERATION, allowOffensive = true, overlay = activeOverlay)
            .use

        fun scoreLexiconMatches(query: String, penalty: Double) {
            val matches = lexicon.lookupRomanized(query)
            if (matches.isEmpty()) return
            val precompFine = if (query.length >= 3) NepaliPhonetics.precomputeFineKey(query, xAsKsh = false) else null
            val precompVBh = if (query.length >= 3) NepaliPhonetics.precomputeFineKeyVBh(query) else null
            val fineBuf0 = if (query.length >= 3) DoubleArray(32) else null
            val fineBuf1 = if (query.length >= 3) DoubleArray(32) else null
            val fineBuf2 = if (query.length >= 3) DoubleArray(32) else null
            for (m in matches) {
                val use = useOf(m.entry)
                val exactReading = penalty == 0.0 && m.isExact
                if (use == CandidateUse.NEVER) {
                    // Never written. Typed exactly, a confirmed misspelling leads to its preferred form.
                    val preferred = if (exactReading) {
                        lexicon.preferredFormOf(m.entry.word, activeOverlay)
                    } else {
                        null
                    }
                    if (preferred != null) {
                        val weight = frequencyNorm(lexicon.frequencyOf(preferred))
                        offer(preferred, 4.0 * m.quality * m.quality + 1.2 * weight)
                    }
                    continue
                }
                if (use == CandidateUse.EXACT_ONLY && !exactReading) continue
                val penalized = use < CandidateUse.NORMAL && !m.listedSpelling
                val isDanglingBoundStem = isDanglingBoundVerbStem(m.entry.word, m.inCoreLexicon)
                val isUnattestedShortExtended = isShortFormOfLargeDictionary(m.entry, m.inCoreLexicon, penalized)
                val suppressExactBonus = isDanglingBoundStem || isUnattestedShortExtended
                var s = 4.0 * m.quality * m.quality + 1.2 * frequencyNorm(m.entry.frequency) - penalty
                if (penalized) s -= policy.transliterationMargin
                if (m.entry.isSecondaryVariant) s -= SECONDARY_VARIANT_PENALTY
                if (isDanglingBoundStem) s -= BOUND_STEM_PENALTY
                if (isUnattestedShortExtended) s -= policy.transliterationShortFormMargin
                if (m.explicitAlias && penalty == 0.0) {
                    s += 1.5
                    hasExplicitNepaliAlias = true
                } else if (m.listedSpelling && penalty == 0.0) {
                    // Not an alias of the engine: an English word typed as such stays first.
                    s += 1.5
                    hasListedSpelling = true
                }
                if (m.autoExact && !suppressExactBonus && penalty == 0.0) {
                    s += 0.8
                    hasExactNepaliReading = true
                }
                if (!m.explicitAlias && !m.listedSpelling && query.length >= 3) {
                    val targetFineNoKsha = if (strictAspiration) {
                        NepaliPhonetics.precomputeFineKey(m.romanization, xAsKsh = false)
                    } else {
                        null
                    }
                    val fidelity = NepaliPhonetics.phoneticFidelity(
                        lowerLatin = query,
                        devanagariWord = m.entry.word,
                        romanizedWord = m.romanization,
                        strictAspiration = strictAspiration,
                        precomputedQueryNoKsha = precompFine,
                        precomputedQueryVBhNoKsha = precompVBh,
                        precomputedTargetNoKsha = targetFineNoKsha,
                        buf0 = fineBuf0,
                        buf1 = fineBuf1,
                        buf2 = fineBuf2,
                    )
                    s += PHONETIC_FIDELITY_WEIGHT * (fidelity - PHONETIC_FIDELITY_PIVOT)
                    if (strictAspiration) {
                        // Architecture A: penalize aspiration the user did not type (`garam` -> `गरम`, not `घरमा`).
                        val flips = NepaliPhonetics.unrequestedAspirationCount(
                            lowerLatin = query,
                            romanizedWord = m.romanization,
                            precomputedQueryNoKsha = precompFine,
                            precomputedTargetNoKsha = targetFineNoKsha,
                        )
                        if (flips > 0) s -= UNREQUESTED_ASPIRATION_PENALTY * flips
                    }
                }
                val strongLoose = !suppressExactBonus && !penalized && m.quality >= 0.99 && m.entry.frequency >= 120
                // A listed spelling is no reading by sound: `off` stays English.
                if (penalty == 0.0 && strongLoose && !m.listedSpelling) {
                    hasStrongNepaliLooseMatch = true
                }
                if (penalty == 0.0 && (m.explicitAlias || m.listedSpelling || (m.autoExact && !suppressExactBonus))) {
                    typedExactly.add(m.entry.word)
                    exactStaticWords?.add(m.entry.word)
                }
                if (m.quality >= PLAUSIBLE_QUALITY && !penalized) {
                    offerReading(m.entry.word, s)
                } else {
                    offer(m.entry.word, s)
                }
            }
        }
        scoreLexiconMatches(lower, penalty = 0.0)

        // Architecture A: curated non-English Nepali direct aliases & chat-style alternate probe.
        if (enh.enabled && enh.enableDirectNepaliAliases) {
            NikitInspiredEnhancements.directCandidates(lower)?.forEachIndexed { idx, cand ->
                val baseScore = 6.2 - 0.65 * idx
                offer(cand, baseScore)
                if (idx == 0) {
                    hasExplicitNepaliAlias = true
                    typedExactly.add(cand)
                    exactStaticWords?.add(cand)
                }
            }
        }
        val altProbe = if (enh.enabled && enh.enableChatNormalization && !hasExplicitNepaliAlias && !hasListedSpelling) {
            NikitInspiredEnhancements.chatAltRoman(lower).takeIf { it != lower }
        } else {
            null
        }
        if (altProbe != null) {
            scoreLexiconMatches(altProbe, penalty = 0.55)
            if (enh.enableDirectNepaliAliases) {
                NikitInspiredEnhancements.directCandidates(altProbe)?.forEachIndexed { idx, cand ->
                    offer(cand, 5.6 - 0.65 * idx)
                }
            }
        }

        // Personal Nepali words of the user (whole-word phonetic match on their romanization).
        // Explicit words require q >= 0.60; learned words require q >= 0.78 (enforced in overlay).
        // Explicit words keep the weights they had before learning existed; learned words score lower.
        if (activeOverlay != null && activeOverlay.snapshot.words.isNotEmpty()) {
            for ((p, q) in activeOverlay.personalWordsMatchingRoman(lower)) {
                val score = if (p.isExplicit) {
                    EXPLICIT_WHOLE_MATCH_WEIGHT * q * q + EXPLICIT_WHOLE_MATCH_FREQ_WEIGHT * frequencyNorm(p.frequency)
                } else {
                    LEARNED_WHOLE_MATCH_WEIGHT * q * q + LEARNED_WHOLE_MATCH_FREQ_WEIGHT * frequencyNorm(p.frequency)
                }
                offer(p.word, score)
                if (q >= 1.0) {
                    hasExactNepaliReading = true
                    typedExactly.add(p.word)
                }
            }
        }

        // Morphological stem + vibhakti/verb-inflection decomposition (below exact lexicon matches).
        for ((inflected, q) in NepaliMorphologyEngine.decomposeRomanizedInflection(lower, lexicon, activeOverlay)) {
            offerReading(inflected, 3.4 + 1.5 * q)
        }
        val hasFullReading = hasExplicitNepaliAlias || hasExactNepaliReading || hasListedSpelling
        if (enh.enabled && enh.enableEnhancedMorphology && !hasFullReading) {
            val curatedStems: ((String) -> List<String>?)? = if (enh.enableDirectNepaliAliases) {
                NikitInspiredEnhancements::directCandidates
            } else {
                null
            }
            for ((inflected, q) in NepaliMorphologyEngine.decomposeEnhancedRomanizedInflection(lower, lexicon, activeOverlay, curatedStems)) {
                offerReading(inflected, 3.5 + 1.5 * q)
            }
            if (altProbe != null) {
                for ((inflected, q) in NepaliMorphologyEngine.decomposeRomanizedInflection(altProbe, lexicon, activeOverlay)) {
                    offer(inflected, 3.3 + 1.4 * q)
                }
                for ((inflected, q) in NepaliMorphologyEngine.decomposeEnhancedRomanizedInflection(altProbe, lexicon, activeOverlay)) {
                    offer(inflected, 3.3 + 1.4 * q)
                }
            }
        }
        if (enh.enabled && enh.enableCompoundSplit && !hasFullReading) {
            for ((compound, compScore) in NikitInspiredEnhancements.decomposeCompound(lower, lexicon)) {
                offer(compound, compScore)
            }
        }

        // Phonetic syllable lattice for unseen words (with dictionary validation for known words).
        val generated = PhoneticSyllableLattice.generate(
            latinWord = lower,
            maxResults = 8,
            enhancedMode = enh.enabled && enh.enableEnhancedLattice,
        )
        if (generated.isNotEmpty()) {
            val best = generated[0].logScore
            for (g in generated) {
                val rel = sqrt(exp(g.logScore - best))
                // A stored word and a regular form of a stored root are vouched for alike; the form
                // has no record, so its weight is derived from its root and its rule.
                val known = NepaliMorphology.recognise(g.text, lexicon, activeOverlay)
                val listedOrForm = known.isListed || known.isForm
                val use = if (listedOrForm) {
                    known.eligibility(LexiconFeature.TRANSLITERATION, allowOffensive = true)?.use
                } else {
                    null
                }
                // A spelling built from the typed letters is offered as typed. The lexicon only
                // vouches for it when the entry may be produced.
                val score = if (use != null && use != CandidateUse.NEVER) {
                    var verified = 2.8 * rel + 1.2 * frequencyNorm(known.weight)
                    if (use < CandidateUse.NORMAL) verified -= policy.transliterationLatticeMargin
                    val secondary = (known.flags and DictionaryRow.FLAG_SECONDARY_VARIANT) != 0
                    if (secondary) verified -= SECONDARY_VARIANT_PENALTY
                    verified
                } else {
                    if (known.isListed) {
                        lexicon.preferredFormOf(g.text, activeOverlay)?.let { preferred ->
                            offer(preferred, 2.8 * rel + 1.2 * frequencyNorm(lexicon.frequencyOf(preferred)))
                        }
                    }
                    2.4 * rel
                }
                val isWord = use == CandidateUse.NORMAL && rel >= PLAUSIBLE_LATTICE_SHARE
                if (isWord) offerReading(g.text, score) else offer(g.text, score)
            }
        }

        // One consonant missing or wrong (`namte`, `maste` for नमस्ते). A guess: it goes behind every
        // word that the letters do spell, leads only with strong evidence, and is left out when the
        // letters spell a word exactly.
        if (enh.enabled && !hasFullReading) {
            val typedReading = scores.values.maxOrNull()
            lexicon.misspelledWords(lower).forEachIndexed { rank, m ->
                if (useOf(m.entry) < CandidateUse.NORMAL) return@forEachIndexed
                val guess = MISSPELLING_BASE - MISSPELLING_WEIGHT * m.distance + 1.2 * frequencyNorm(m.entry.frequency)
                val limit = if (m.isConfident) plausibleReading else typedReading
                offer(m.entry.word, if (limit == null) guess else minOf(guess, limit - MISSPELLING_MARGIN * (rank + 1)))
            }
        }

        // Architecture A: Nepal Academy orthographic canonicalization (`hdkey` snapping) bounded to
        // the top non-exact candidates so warm latency stays well under the 5 ms budget.
        if (enh.enabled && enh.enableOrthographicSnap && scores.isNotEmpty()) {
            val snapPool = ArrayList<Map.Entry<String, Double>>(scores.size)
            for (entry in scores.entries) {
                if (entry.key !in typedExactly) snapPool.add(entry)
            }
            snapPool.sortWith(Comparator { a, b -> b.value.compareTo(a.value) })
            val snapCount = minOf(MAX_ORTHOGRAPHIC_SNAP_CANDIDATES, snapPool.size)
            val snapKeys = Array(snapCount) { snapPool[it].key }
            val snapScores = DoubleArray(snapCount) { snapPool[it].value }
            for (idx in 0 until snapCount) {
                val cand = snapKeys[idx]
                val canonical = NikitInspiredEnhancements.canonicalizeOrthography(cand, lower, lexicon)
                if (canonical != cand) {
                    offer(canonical, snapScores[idx] + 0.12)
                }
            }
        }

        // Snapshot whole-word/lattice/morphology candidates before adding prefix completions so
        // personal prefix completions stay strictly non-auto-commit and never demote whole matches.
        val nonPrefixCandidates = if (activeOverlay != null) HashSet(scores.keys) else null

        // Prefix completions of longer known words (low weight, fills remaining slots).
        for (key in NepaliPhonetics.looseKeys(lower)) {
            if (key.length >= 3) {
                for (e in lexicon.romanPrefixCompletions(key, 6)) {
                    val use = lexicon.eligibilityOf(
                        e,
                        LexiconFeature.WORD_COMPLETION,
                        allowPossiblyOffensive,
                        activeOverlay,
                    ).use
                    if (use < CandidateUse.PENALIZED) continue
                    val penalty = if (use == CandidateUse.PENALIZED) policy.transliterationCompletionMargin else 0.0
                    offer(e.word, (1.0 + 0.8 * frequencyNorm(e.frequency) - penalty).coerceAtLeast(0.1))
                }
            }
        }

        // `हामी` takes छौँ/यौँ. The nasal is rarely typed (`hami janchhau`), and without it the verb
        // is the form of `तिमी`, so the first-person form goes just before the one that was typed.
        if (NepaliGrammarPostProcessor.isFirstPersonPlural(previous) ||
            NepaliGrammarPostProcessor.isFirstPersonPlural(prevPrev)
        ) {
            for ((word, score) in scores.entries.map { it.key to it.value }) {
                if (NepaliGrammarPostProcessor.isSecondPersonVerb(word)) offer(word + "ँ", score + AGREEMENT_MARGIN)
            }
        }

        // Contextual bigram, trigram, MWE, and local user bigram boost.
        if (previous != null) {
            val mweList = lexicon.mweNextWords(previous, MWE_CONTEXT_LIMIT)
            val mweWeights = if (mweList.isEmpty()) emptyMap() else mweList.toMap()
            for (w in scores.keys.toList()) {
                var boost = 0.0
                val bw = lexicon.bigramWeight(previous, w)
                if (bw > 0) boost += 1.2 + 0.6 * bw / 100.0
                if (prevPrev != null) {
                    val tw = lexicon.trigramWeight(prevPrev, previous, w)
                    if (tw > 0) boost += 1.5 + 0.8 * tw / 100.0
                }
                val mw = mweWeights[w] ?: 0
                if (mw > 0) {
                    val mweNorm = if (mw <= 100) mw / 100.0 else 1.0 + ((mw.coerceAtMost(255) - 100) / 155.0) * 0.25
                    boost += 0.85 + 0.50 * mweNorm
                }
                if (activeOverlay != null) {
                    val ubw = activeOverlay.userBigramWeight(previous, w)
                    if (ubw > 0) boost += 0.9 + 0.7 * ubw / 100.0
                }
                if (boost > 0.0) scores[w] = scores.getValue(w) + boost
            }
        }

        // Context-aware Nepali postposition disambiguation: standalone `ma` directly after a
        // nominal head (Devanagari noun/place or Latin English noun like `college ma`, `github ma`,
        // `chitwan ma`, `khaja ma`) strongly favours locative postposition `मा` over pronoun `म`.
        if (lower == "ma" && shouldPreferPostpositionMa(previous)) {
            val baseMa = scores["\u092E\u093E"] ?: 4.0
            val basePronoun = scores["\u092E"] ?: 4.0
            scores["\u092E\u093E"] = maxOf(baseMa, basePronoun) + POSTPOSITION_MA_BOOST
        }

        // Inject confirmed non-verbatim Romanized preferences missing from candidates (never if blocked).
        if (activeOverlay != null && activeOverlay.snapshot.romanPreferences.isNotEmpty()) {
            for (pref in activeOverlay.activeRomanizedPreferences(lower)) {
                if (pref.isVerbatim) continue
                val target = pref.targetWord
                if (activeOverlay.isBlocked(target)) continue
                if (!allowPossiblyOffensive && lexicon.isPossiblyOffensive(target)) continue
                nonPrefixCandidates?.add(target)
                if (target !in scores) {
                    offer(target, ROMAN_PREF_INJECT_BASE_SCORE)
                }
            }
        }

        // User overlay (blocked/personal/usage/preference/rejection) and offensive-word filtering.
        val noAutoCommit = HashSet<String>()
        if (activeOverlay != null) {
            for (w in scores.keys.toList()) {
                if (activeOverlay.isBlocked(w)) {
                    scores.remove(w)
                    continue
                }
                if (!allowPossiblyOffensive && lexicon.isPossiblyOffensive(w)) {
                    if (w in typedExactly) noAutoCommit.add(w) else scores.remove(w)
                    continue
                }
                val isWholeCandidate = nonPrefixCandidates == null || w in nonPrefixCandidates
                val personalEntry = if (isWholeCandidate) activeOverlay.personalWord(w) else null
                val personalBoost = when {
                    personalEntry == null -> 0.0
                    personalEntry.isExplicit -> EXPLICIT_PERSONAL_BOOST
                    else -> LEARNED_PERSONAL_BOOST
                }
                val usageBoost = if (isWholeCandidate) activeOverlay.wordUsageBoost(w) else 0.0
                val prefBoost = activeOverlay.romanizedPreferenceBoost(lower, w)
                val isConfirmedPref = prefBoost > UserLexiconOverlay.ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK
                val boostCap = if (isConfirmedPref) MAX_PERSONALIZATION_BOOST_WITH_PREF else MAX_PERSONALIZATION_BOOST
                val totalPositiveBoost = (personalBoost + usageBoost + prefBoost).coerceAtMost(boostCap)
                if (totalPositiveBoost > 0.0) {
                    scores[w] = scores.getValue(w) + totalPositiveBoost
                }
                val rejections = activeOverlay.rejectionCount(lower, w)
                if (rejections > 0) {
                    scores[w] = scores.getValue(w) - minOf(MAX_REJECTION_PENALTY, REJECTION_PENALTY_PER_COUNT * rejections)
                    if (rejections >= UserLexiconOverlay.REJECTION_SUPPRESS_THRESHOLD) {
                        noAutoCommit.add(w)
                    }
                }
            }
        } else if (!allowPossiblyOffensive) {
            for (w in scores.keys.toList()) {
                if (lexicon.isPossiblyOffensive(w)) {
                    if (w in typedExactly) noAutoCommit.add(w) else scores.remove(w)
                }
            }
        }

        // Context evidence of the word language model, when the caller has one: a bounded shift
        // per candidate, and none without previous words. Applied before the personal prefix
        // completions, which are placed relative to the leading candidate.
        languageModel?.addContextEvidence(scores, previous, prevPrev)

        // The kind of the previous word (a number, a marked noun, a verb form): a bounded shift
        // per candidate from a small table, and none without a previous word.
        (contextRule ?: RomanContextRule.DEFAULT).apply(scores, previous, lexicon)

        // Last of the ranking: the word the user keeps choosing for these letters moves up, and
        // leads once the choice is confirmed. The neural-primary ranker ends with the same step.
        activeOverlay?.applyRomanizedChoice(lower, scores)

        val isNepaliOnlyMode = enh.enabled && enh.mode == TransliterationMode.NEPALI_ONLY
        val confirmedVerbatimPref = !isNepaliOnlyMode && activeOverlay?.prefersVerbatimRoman(lower) == true
        val confirmedNepaliPref = activeOverlay?.prefersNepaliRoman(lower) == true
        val curatedEnglish = !isNepaliOnlyMode && lower in EnglishCodeSwitchWords.words
        // Only Latin words the user saved for Nepali or "All languages" keep Romanized input Latin.
        // Words from the English dictionary share the store for English suggestions, and learned
        // words never steer this decision: verbatim picks are learned as Romanized preferences.
        val personalEnglish = !isNepaliOnlyMode &&
            activeOverlay?.personalWord(token)?.let {
                it.isExplicit &&
                    !DevanagariUnicodeComposer.containsDevanagari(it.word) &&
                    !isEnglishLocaleTag(it.localeTag)
            } == true
        val engineEnglish = !isNepaliOnlyMode && !curatedEnglish && !personalEnglish && englishEngine != null &&
            lower.length >= MIN_ENGINE_ENGLISH_LENGTH &&
            (englishEngine.isKnownEnglishWord(token) || englishEngine.isKnownEnglishWord(lower.replaceFirstChar { it.uppercaseChar() })) &&
            (allowPossiblyOffensive || !englishEngine.isPossiblyOffensive(token))
        val uncertainCase = !isNepaliOnlyMode && caseReading == RomanCaseReading.UNCERTAIN
        val isListedName = !isNepaliOnlyMode && caseReading == RomanCaseReading.NAME
        val isEnglish = curatedEnglish || personalEnglish || engineEnglish || confirmedVerbatimPref || isListedName
        val englishFirst = when {
            isNepaliOnlyMode -> false
            isListedName -> true
            confirmedVerbatimPref -> true
            confirmedNepaliPref -> false
            uncertainCase -> true
            curatedEnglish || personalEnglish -> !hasExplicitNepaliAlias
            engineEnglish -> !hasExplicitNepaliAlias && !hasExactNepaliReading &&
                !(lower.length <= 3 && hasStrongNepaliLooseMatch)
            else -> false
        }

        // Personal Romanized prefix completions (limit 4, never auto-commit, always scored below
        // any exact static-lexicon match and placed below the auto-commit eligible candidate so
        // Space never changes because of prefix completions).
        if (activeOverlay != null &&
            lower.length >= UserLexiconOverlay.MIN_ROMAN_PREFIX_LENGTH &&
            activeOverlay.snapshot.words.isNotEmpty()
        ) {
            var topKey: String? = null
            var topVal = Double.NEGATIVE_INFINITY
            for ((k, v) in scores) {
                if (topKey == null) {
                    topKey = k
                    topVal = v
                } else {
                    val cmp = v.compareTo(topVal)
                    if (cmp > 0 || (cmp == 0 && k < topKey)) {
                        topKey = k
                        topVal = v
                    }
                }
            }
            val protectedAutoCommit: Pair<String, Double>? = if (!englishFirst &&
                topKey != null &&
                topKey !in noAutoCommit
            ) {
                topKey to topVal
            } else {
                null
            }
            var minExactStaticScore: Double? = null
            if (exactStaticWords != null) {
                for (w in exactStaticWords) {
                    val sc = scores[w]
                    if (sc != null && (minExactStaticScore == null || sc < minExactStaticScore)) {
                        minExactStaticScore = sc
                    }
                }
            }
            val personalPrefixes = activeOverlay.personalWordsWithRomanPrefix(lower, PERSONAL_ROMAN_PREFIX_LIMIT)
            for (p in personalPrefixes) {
                val word = p.word
                if (activeOverlay.isBlocked(word)) continue
                if (!allowPossiblyOffensive && lexicon.isPossiblyOffensive(word)) continue
                if (nonPrefixCandidates != null && word in nonPrefixCandidates) continue
                if (protectedAutoCommit != null && word == protectedAutoCommit.first) continue
                val baseScore = PERSONAL_PREFIX_BASE + PERSONAL_PREFIX_FREQ_WEIGHT * frequencyNorm(p.frequency)
                val personalAdj = if (p.isExplicit) EXPLICIT_PREFIX_BOOST else LEARNED_PERSONAL_BOOST
                val usageAdj = activeOverlay.wordUsageBoost(word)
                val boundedAdj = (personalAdj + usageAdj).coerceAtMost(MAX_PERSONALIZATION_BOOST)
                var prefixScore = baseScore + boundedAdj
                if (minExactStaticScore != null) {
                    prefixScore = minOf(prefixScore, minExactStaticScore - PREFIX_BELOW_EXACT_MARGIN)
                }
                if (protectedAutoCommit != null) {
                    prefixScore = minOf(prefixScore, protectedAutoCommit.second - PREFIX_BELOW_AUTO_MARGIN)
                }
                val rejections = activeOverlay.rejectionCount(lower, word)
                if (rejections > 0) {
                    prefixScore -= minOf(MAX_REJECTION_PENALTY, REJECTION_PENALTY_PER_COUNT * rejections)
                }
                offer(word, prefixScore)
                noAutoCommit.add(word)
            }
        }

        val ranked = scores.entries
            .sortedWith(
                Comparator { a, b ->
                    val vCmp = b.value.compareTo(a.value)
                    if (vCmp != 0) vCmp else a.key.compareTo(b.key)
                },
            )
            .map { it.key to it.value }
        val bodyMax = if (expansion != null) maxCandidates - 1 else maxCandidates
        val devanagariSlots = if (bodyMax == 1) 1 else bodyMax - 1
        val top = ranked.take(devanagariSlots)
        val topScore = top.firstOrNull()?.second ?: 0.0

        // (text, score, verbatim)
        val ordered = ArrayList<Triple<String, Double, Boolean>>()
        if (englishFirst) {
            ordered.add(Triple(token, topScore + 1.0, true))
            for ((w, s) in top) ordered.add(Triple(w, s, false))
        } else {
            for ((w, s) in top) ordered.add(Triple(w, s, false))
            if (isEnglish) {
                ordered.add(minOf(1, ordered.size), Triple(token, topScore - 0.5, true))
            } else {
                ordered.add(Triple(token, VERBATIM_SCORE, true))
            }
        }
        val finalList = ordered.take(bodyMax)
        val confidences = softmax(finalList.map { it.second })
        var autoCommitAssigned = englishFirst
        val body = finalList.mapIndexed { i, (text, _, verbatim) ->
            val autoCommit = !autoCommitAssigned && !verbatim && i == 0 && text !in noAutoCommit
            if (autoCommit) autoCommitAssigned = true
            TransliterationCandidate(text, confidences[i], isAutoCommit = autoCommit, isVerbatim = verbatim)
        }
        val row = withDigitForm(body, bodyMax)
        if (expansion == null) return row
        return listOf(TransliterationCandidate(expansion, 1.0, isAutoCommit = false)) + row
    }

    /**
     * Offers the digits of a number word below the word itself: `pachas` gives `पचास` first and `५०` lower
     * down. The word keeps its place and its auto-commit; the digits are never auto-committed. In a full
     * row the digits take the place of the weakest word, never of the typed letters.
     */
    private fun withDigitForm(body: List<TransliterationCandidate>, limit: Int): List<TransliterationCandidate> {
        val first = body.firstOrNull() ?: return body
        // `छ` is the verb "is" nearly every time it is typed: no `६` there.
        if (first.isVerbatim || limit < MIN_ROW_FOR_DIGITS || first.text == COPULA_CHA) return body
        val digits = NepaliNumberEngine.digitForm(first.text) ?: return body
        if (body.any { it.text == digits }) return body
        val row = ArrayList(body)
        if (row.size >= limit) {
            var weakest = row.size - 1
            while (weakest > 0 && row[weakest].isVerbatim) weakest--
            if (weakest == 0) return body
            row.removeAt(weakest)
        }
        val lowest = row.minOf { it.confidence }
        val at = if (row[row.size - 1].isVerbatim && row.size > 1) row.size - 1 else row.size
        row.add(at, TransliterationCandidate(digits, lowest * DIGIT_FORM_CONFIDENCE, isAutoCommit = false))
        return row
    }

    companion object {
        /** A row shorter than this has no room for the digits of a number word. */
        private const val MIN_ROW_FOR_DIGITS = 3

        /** The digit form ranks under everything else in the row. */
        private const val DIGIT_FORM_CONFIDENCE = 0.5
        private const val COPULA_CHA = "\u091B"

        /**
         * Returns the plain ITRANS-like lowercase romanization of a Devanagari [word]
         * (`नमस्ते` -> `namaste`), useful for indexing personal Devanagari words in swipe typing.
         */
        fun romanizeDevanagari(word: String): String = NepaliPhonetics.romanize(word)

        /**
         * Returns curated conversational Romanized Nepali alias tokens (for example `testo`,
         * `yesto`, `vayo`, `xaina`, `hunxa`) used by Architecture A enhancements.
         */
        fun curatedRomanizedAliases(): Set<String> = NikitInspiredEnhancements.directRomanizedAliases()

        /**
         * Returns curated direct Devanagari candidates for a lowercase Romanized token, or `null`
         * when no direct conversational alias exists.
         */
        fun directAliasCandidates(romanizedWord: String): List<String>? =
            NikitInspiredEnhancements.directCandidates(romanizedWord)

        private const val VERBATIM_SCORE = 0.5
        // Bounded personalization ranking constants (all within total caps of +1.15 / +1.60):
        // - usage boost comes from UserLexiconOverlay.wordUsageBoost (capped at +0.45, <= +0.65);
        // - Romanized preference boost comes from UserLexiconOverlay.romanizedPreferenceBoost (<= +1.15).
        // Explicit (manually added) whole words keep their pre-learning weights (4.0 / 1.2 / +1.0).
        private const val EXPLICIT_PERSONAL_BOOST = 1.0
        private const val EXPLICIT_PREFIX_BOOST = 0.65
        private const val LEARNED_PERSONAL_BOOST = 0.45
        private const val MAX_PERSONALIZATION_BOOST = 1.15
        private const val MAX_PERSONALIZATION_BOOST_WITH_PREF = 1.60
        private const val EXPLICIT_WHOLE_MATCH_WEIGHT = 4.0
        private const val EXPLICIT_WHOLE_MATCH_FREQ_WEIGHT = 1.2
        private const val LEARNED_WHOLE_MATCH_WEIGHT = 3.6
        private const val LEARNED_WHOLE_MATCH_FREQ_WEIGHT = 1.1
        private const val PERSONAL_PREFIX_BASE = 1.40
        private const val PERSONAL_PREFIX_FREQ_WEIGHT = 0.90
        private const val PERSONAL_ROMAN_PREFIX_LIMIT = 4
        private const val PREFIX_BELOW_EXACT_MARGIN = 0.05
        private const val PREFIX_BELOW_AUTO_MARGIN = 0.05
        private const val ROMAN_PREF_INJECT_BASE_SCORE = 4.6
        private const val REJECTION_PENALTY_PER_COUNT = 0.40
        private const val MAX_REJECTION_PENALTY = 2.0
        private const val SECONDARY_VARIANT_PENALTY = 0.25
        private const val AGREEMENT_MARGIN = 0.05

        /** From this quality on, a lexicon word is what the typed letters spell and no guess. */
        private const val PLAUSIBLE_QUALITY = 0.88
        private const val PLAUSIBLE_LATTICE_SHARE = 0.45
        private const val MISSPELLING_BASE = 4.6
        private const val MISSPELLING_WEIGHT = 1.4
        private const val MISSPELLING_MARGIN = 0.05
        private const val BOUND_STEM_PENALTY = 1.4
        private const val PHONETIC_FIDELITY_WEIGHT = 2.0
        private const val UNREQUESTED_ASPIRATION_PENALTY = 2.5
        private const val PHONETIC_FIDELITY_PIVOT = 0.85
        private const val POSTPOSITION_MA_BOOST = 1.2
        private const val MWE_CONTEXT_LIMIT = 16
        private const val MIN_ENGINE_ENGLISH_LENGTH = 3
        private const val MAX_ORTHOGRAPHIC_SNAP_CANDIDATES = 8

        /** `true` for English locale tags such as `en`, `en_US` or `en-GB` (case-insensitive). */
        private fun isEnglishLocaleTag(localeTag: String): Boolean =
            localeTag.trim().substringBefore('_').substringBefore('-').equals("en", ignoreCase = true)

        /**
         * Identifies bare bound verb roots ending in a trailing virama (`मर्`, `पर्`, `जम्`, `पट्`)
         * originating from dictionary stem tables so they do not outrank standalone Nepali words.
         */
        private fun isDanglingBoundVerbStem(word: String, inCoreLexicon: Boolean): Boolean {
            if (inCoreLexicon || word.length < 2 || word.length > 4) return false
            if (word[word.length - 1] != DevanagariScript.VIRAMA) return false
            val before = word[word.length - 2]
            // Preserve genuine Sanskrit/Nepali virama-final closed classes ending in न्/स्/त्/द्.
            return before != '\u0928' && before != '\u0938' && before != '\u0924' && before != '\u0926'
        }

        /**
         * Identifies 1-2 character entries that only the large dictionary lists and that the
         * policy does not treat as ordinary candidates (e.g. bare Devanagari alphabet headwords
         * `ठ`, `थ`, `ड`, `ढ` or unattested two-char fragments `था`, `टा`), so they remain selectable
         * in the strip without hijacking Top-1 over everyday core Nepali words.
         */
        private fun isShortFormOfLargeDictionary(
            entry: NepaliCoreLexicon.Entry,
            inCoreLexicon: Boolean,
            penalized: Boolean,
        ): Boolean = !inCoreLexicon && penalized && entry.word.length <= 2

        /** Words before `ma` that normally introduce a new clause where pronoun `म` ("I") belongs. */
        private val CLAUSE_INTRODUCERS_BEFORE_PRONOUN_MA: Set<String> = setOf(
            "आज", "भोलि", "हिजो", "पर्सि", "अस्ति", "अहिले", "अब", "पहिले", "पहिला", "सधैं", "सधैँ",
            "अनि", "तर", "र", "वा", "कि", "यदि", "किनभने", "किनकि", "त्यसैले", "यसैले", "त्यसपछि",
            "यसपछि", "नत्र", "जब", "तब", "सायद", "पक्कै", "पक्का", "खासमा", "वास्तवमा", "साँच्चै",
            "हो", "होइन", "हैन", "छ", "छु", "छौ", "छौं", "छन्", "छैन", "थियो", "थिएँ", "भयो",
            "नमस्ते", "नमस्कार", "हजुर", "धन्यवाद", "ल", "अँ", "खै", "अरे", "हस्", "सञ्चै", "सन्चै",
            "ठीक", "ठिक", "ठिकै", "पनि", "त", "न", "नि", "नै", "के", "किन", "कहिले", "कस्तो",
            "कसरी", "कति", "कहाँ", "कता", "मेरो", "तिम्रो", "हाम्रो", "तपाईंको", "को", "का", "की",
            "ले", "लाई", "मा", "बाट", "सँग", "देखि", "सम्म", "तिर", "लागि", "पछि", "अघि", "भन्दा",
            "दाइ", "दिदी", "भाइ", "बहिनी", "साथी", "आमा", "बाबा", "बुवा", "सर", "म्याडम",
        )

        private val LATIN_NON_NOMINAL_BEFORE_MA: Set<String> = setOf(
            "and", "or", "but", "if", "so", "then", "now", "today", "tomorrow", "yes", "no",
            "ok", "okay", "hi", "hello", "hey", "bye", "bro", "sir", "madam", "sorry", "thanks",
            "please", "maybe", "sure", "actually", "basically", "anyway",
        )

        private fun shouldPreferPostpositionMa(previous: String?): Boolean {
            if (previous.isNullOrEmpty()) return false
            val last = previous[previous.length - 1]
            if (last == '।' || last == '.' || last == '?' || last == '!' || last == ',' || last == ';') {
                return false
            }
            if (DevanagariUnicodeComposer.containsDevanagari(previous)) {
                if (previous in CLAUSE_INTRODUCERS_BEFORE_PRONOUN_MA) return false
                // Do not attach postposition `मा` after verb endings (`गर्छु`, `गयो`, `गएँ`, `गर्दै`, `गरेर`, `पर्छ`, `हुन्छ`).
                if (previous.endsWith("छु") || previous.endsWith("छौ") || previous.endsWith("छौं") ||
                    previous.endsWith("छन्") || previous.endsWith("यो") || previous.endsWith("एँ") ||
                    previous.endsWith("दै") || previous.endsWith("एर") || previous.endsWith("होस्") ||
                    previous.endsWith("नु") || previous.endsWith("न") && previous.length <= 4
                ) {
                    return false
                }
                return previous.length >= 2
            }
            val lowerPrev = previous.lowercase()
            return lowerPrev.length >= 2 &&
                lowerPrev.all { it in 'a'..'z' } &&
                lowerPrev !in LATIN_NON_NOMINAL_BEFORE_MA
        }
    }
}

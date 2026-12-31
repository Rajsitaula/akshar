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

package dev.patrickgold.florisboard.ime.text.gestures

import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliDevanagariProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.smartbar.AksharCandidatePresentation
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology

/**
 * Routing decision for Akshar's swipe/glide typing subsystem.
 */
enum class GlideRoutingMode {
    /**
     * Swipe/glide detection and trail drawing are strictly suppressed (e.g. Traditional
     * Nepali Bakaman, Preeti Half-Shift, Nepali Unicode Phonetic, and Direct Nepali Alphabet
     * layouts).
     */
    DISABLED,

    /**
     * Standard direct Latin swipe typing (e.g. English QWERTY).
     */
    LATIN_DIRECT,

    /**
     * Romanized Nepali swipe typing on QWERTY keys whose Latin gesture hypotheses are fused
     * and reranked with [RomanizedNepaliTransliterator] to produce ranked Devanagari candidates.
     */
    ROMANIZED_NEPALI,
}

/**
 * A single geometric word hypothesis emitted by the gesture classifier with normalized
 * geometric proximity score in `(0.0, 1.0]` (1.0 = best geometric match).
 */
data class ScoredGlideHypothesis(
    val word: String,
    val geometricScore: Double,
)

/**
 * A single resolved candidate produced by [AksharSwipeTypingPolicy.resolveGlideSuggestions]
 * or [AksharSwipeTypingPolicy.resolveScoredGlideSuggestions].
 */
data class ResolvedGlideCandidate(
    val text: String,
    val secondaryText: String?,
    val confidence: Double,
    val isAutoCommit: Boolean,
    val isVerbatim: Boolean,
)

/**
 * Full resolved output of a glide gesture after policy gating and optional Romanized Nepali
 * transliteration fusion.
 */
data class ResolvedGlideResult(
    val primaryCommitText: String?,
    val rawSourceText: String?,
    val candidates: List<ResolvedGlideCandidate>,
) {
    companion object {
        val EMPTY = ResolvedGlideResult(
            primaryCommitText = null,
            rawSourceText = null,
            candidates = emptyList(),
        )
    }
}

/**
 * Pure, immutable snapshot of one glide evaluation across every stage of the pipeline:
 * captured corner key path, scored classifier hypotheses, chosen Roman source token,
 * and final Nepali or Latin output.
 *
 * Allows unit tests to assert path-to-text decoding and transliteration independently and
 * supports debug-only diagnostics without persisting or uploading typed text.
 */
data class GlideEvaluationTrace(
    val routingMode: GlideRoutingMode,
    val capturedKeyPath: String?,
    val classifierHypotheses: List<ScoredGlideHypothesis>,
    val chosenRomanToken: String?,
    val finalOutput: String?,
    val resolvedResult: ResolvedGlideResult,
) {
    companion object {
        val EMPTY = GlideEvaluationTrace(
            routingMode = GlideRoutingMode.DISABLED,
            capturedKeyPath = null,
            classifierHypotheses = emptyList(),
            chosenRomanToken = null,
            finalOutput = null,
            resolvedResult = ResolvedGlideResult.EMPTY,
        )
    }
}

/**
 * Central policy, vocabulary builder, and transliteration-aided routing helper for swipe/glide
 * typing across Akshar's keyboard layouts:
 * - Enables and routes glide typing for English QWERTY (`qwerty`) with contextual bigram
 *   reranking, and Romanized Nepali (`nepali_romanized`) with multi-hypothesis Architecture A
 *   transliteration fusion (evaluating geometric swipe candidates + key-path fallback through
 *   [RomanizedNepaliTransliterator] with bigram/trigram Nepali context and English code-switching).
 * - Automatically suppresses glide detection and trails on Traditional Bakaman
 *   (`nepali_bakaman`, `nepali_bakaman_preeti`), Nepali Unicode Phonetic
 *   (`nepali_unicode_phonetic`), Direct Nepali Alphabet (`nepali_alphabet`) and Burmese
 *   (`burmese`, no word list) so dense tapping never misfires as an accidental swipe.
 */
object AksharSwipeTypingPolicy {
    val SUPPRESSED_LAYOUT_IDS: Set<String> = setOf(
        "nepali_bakaman",
        "nepali_bakaman_preeti",
        "nepali_unicode_phonetic",
        "nepali_alphabet",
        "burmese",
    )

    val ROMANIZED_LAYOUT_IDS: Set<String> = setOf(
        "nepali_romanized",
    )

    val ENGLISH_QWERTY_LAYOUT_IDS: Set<String> = setOf(
        "qwerty",
    )

    private val COMMON_CODE_SWITCH_GLIDE_WORDS: List<String> = listOf(
        "office", "meeting", "phone", "message", "school", "college", "hospital", "photo",
        "video", "time", "sorry", "thanks", "thank", "please", "hello", "good", "morning",
        "night", "today", "tomorrow", "friend", "family", "work", "call", "send", "email",
        "bank", "taxi", "hotel", "room", "water", "tea", "coffee", "food", "happy",
        "birthday", "love", "okay", "wait", "come", "home", "market", "doctor", "police",
        "mobile", "internet", "wifi", "charge", "battery", "ticket", "flight", "airport",
        "number", "address", "check", "confirm", "update", "project", "report", "exam",
        "class", "sir", "madam", "brother", "sister", "uncle", "aunty", "best", "congrats",
        "welcome", "bye", "later", "nepal", "kathmandu", "pokhara", "lalitpur", "bhaktapur",
    )

    private const val CANDRABINDU_STR = "\u0901"

    /**
     * Memory bound on the dictionary entries of the Romanized glide vocabulary. It is kept above
     * the number of entries [NepaliCoreLexicon.swipeEntries] selects from the bundled dictionary.
     */
    const val DEFAULT_MAX_GLIDE_LEXICON_ENTRIES: Int = 32_000

    private val NON_VERB_INFINITIVES: Set<String> = setOf(
        "प्रश्न", "साउन", "रत्न", "यत्न", "प्रयत्न", "विघ्न", "मग्न", "लग्न",
    )

    private val PRODUCTIVE_VERB_INFLECTION_SUFFIXES: List<Pair<String, Double>> = listOf(
        "era" to 0.94,
        "eko" to 0.95,
        "eki" to 0.88,
        "eka" to 0.90,
        "dai" to 0.92,
        "yo" to 0.92,
        "ne" to 0.92,
        "nu" to 0.92,
        "na" to 0.90,
        "chha" to 0.92,
        "chhu" to 0.92,
        "xa" to 0.90,
        "xu" to 0.90,
        "nus" to 0.88,
        "nuhos" to 0.88,
        "ena" to 0.88,
        "daina" to 0.88,
    )

    /**
     * Determines the glide routing mode for a given character layout ID and optional NLP
     * suggestion provider ID.
     */
    fun routingModeForLayout(
        charactersLayoutId: String,
        suggestionProviderId: String? = null,
    ): GlideRoutingMode {
        val normalizedId = charactersLayoutId.trim().lowercase()
        if (normalizedId in SUPPRESSED_LAYOUT_IDS ||
            suggestionProviderId == NepaliDevanagariProvider.ProviderId
        ) {
            return GlideRoutingMode.DISABLED
        }
        if (normalizedId in ROMANIZED_LAYOUT_IDS ||
            suggestionProviderId == NepaliRomanizedProvider.ProviderId
        ) {
            return GlideRoutingMode.ROMANIZED_NEPALI
        }
        return GlideRoutingMode.LATIN_DIRECT
    }

    /**
     * Determines the glide routing mode for the active [subtype].
     */
    fun routingModeFor(subtype: Subtype): GlideRoutingMode {
        return routingModeForLayout(
            charactersLayoutId = subtype.layoutMap.characters.componentId,
            suggestionProviderId = subtype.nlpProviders.suggestion,
        )
    }

    /**
     * Returns `true` if glide gesture detection and trail drawing should be active right now.
     */
    fun isGlideAllowed(
        subtype: Subtype,
        userGlideEnabled: Boolean,
        isRichInputEditor: Boolean,
        keyVariation: KeyVariation,
        keyboardMode: KeyboardMode,
    ): Boolean {
        if (!userGlideEnabled || !isRichInputEditor) return false
        if (keyVariation == KeyVariation.PASSWORD) return false
        if (keyboardMode != KeyboardMode.CHARACTERS) return false
        return routingModeFor(subtype) != GlideRoutingMode.DISABLED
    }

    /**
     * Builds an offline ASCII Romanized vocabulary map (`word -> normalized frequency in 0.05..1.0`)
     * from the curated core [lexicon] entries (never evicted by unranked dictionary floors),
     * productive core verb inflections, the full `AKD1` binary lexicon, Architecture A curated
     * Nepali chat aliases, natural Romanized swipe spellings (single vowels, `ph->f`, `chh->ch/x`,
     * `bh->v`, `w->v/b`, `sh->s`, silent final/medial schwa deletion, candrabindu nasal omission),
     * bilingual English code-switch words, and the user's personal dictionary overlay.
     *
     * Which dictionary entries are in the vocabulary is decided by [NepaliCoreLexicon.swipeEntries]:
     * every entry glide typing may produce, ordinary or penalized, that running text has shown.
     * [maxLexiconEntries] only bounds memory and is meant to stay above the number of such entries
     * (the regression suite checks that for the bundled dictionary), so that being in the
     * vocabulary depends on the word itself and not on how many other words the dictionary holds.
     */
    fun buildRomanizedGlideVocabulary(
        lexicon: NepaliCoreLexicon,
        maxLexiconEntries: Int = DEFAULT_MAX_GLIDE_LEXICON_ENTRIES,
        englishEngine: EnglishWordEngine? = null,
        maxEnglishWords: Int = 4_000,
        overlay: UserLexiconOverlay? = null,
    ): Map<String, Double> {
        val estCap = ((minOf(lexicon.size, maxLexiconEntries.coerceAtLeast(0)) * 5) / 2 + 4_096)
            .coerceIn(1_024, 80_000)
        val vocab = LinkedHashMap<String, Double>(estCap)

        fun putIfBetter(rawToken: String, weight: Double) {
            val len = rawToken.length
            var isCanonical = len in 2..20
            if (isCanonical) {
                for (i in 0 until len) {
                    if (rawToken[i] !in 'a'..'z') {
                        isCanonical = false
                        break
                    }
                }
            }
            val token = if (isCanonical) {
                rawToken
            } else {
                val normalized = rawToken.trim().lowercase()
                if (normalized.length !in 2..20) return
                for (i in 0 until normalized.length) {
                    if (normalized[i] !in 'a'..'z') return
                }
                normalized
            }
            val clamped = weight.coerceIn(0.05, 1.0)
            val existing = vocab[token]
            if (existing == null || clamped > existing) {
                vocab[token] = clamped
            }
        }

        fun addInformalRomanVariants(
            roman: String,
            baseWeight: Double,
            devanagariWord: String,
            richVariants: Boolean,
        ) = forEachSwipeSpelling(roman, baseWeight, devanagariWord, richVariants) { form, weight ->
            putIfBetter(form, weight)
        }

        // 1. Always include every curated starter lexicon entry first so everyday Nepali words
        //    are never evicted by unranked dictionary floor entries.
        val starterWords = HashSet<String>(lexicon.entries.size * 2)
        for (entry in lexicon.entries) {
            if (entry.isPossiblyOffensive) continue
            starterWords.add(entry.word)
            val mergedFreq = maxOf(entry.frequency, lexicon.frequencyOf(entry.word))
            val baseWeight = calibrateLexiconWeight(mergedFreq, isStarterCore = true)
            for (alias in entry.aliases) {
                putIfBetter(alias, baseWeight)
                val singleAlias = collapseLongVowels(alias)
                if (singleAlias != alias) {
                    putIfBetter(singleAlias, baseWeight)
                }
            }
            val roman = lexicon.romanizationOf(entry.word)
            if (!roman.isNullOrEmpty()) {
                addInformalRomanVariants(
                    roman = roman,
                    baseWeight = baseWeight * 0.96,
                    devanagariWord = entry.word,
                    richVariants = true,
                )
            }
            // Emit productive Romanized verb inflections for curated verb stems so everyday
            // conjugated forms (e.g. farkera, samjhera, birsera, bhetera, pugera) swipe cleanly.
            val verbStem = extractCuratedVerbStem(entry.word)
            if (verbStem != null) {
                val stemRoman = collapseLongVowels(RomanizedNepaliTransliterator.romanizeDevanagari(verbStem))
                    .let { r ->
                        if (r.length >= 3 && r.endsWith('a') && !verbStem.endsWith(DevanagariScript.VOWEL_SIGN_AA)) {
                            r.dropLast(1)
                        } else {
                            r
                        }
                    }
                if (stemRoman.length >= 2 && stemRoman.all { it in 'a'..'z' }) {
                    val inflBase = baseWeight * 0.92
                    val stemVariants = ArrayList<String>(3)
                    stemVariants.add(stemRoman)
                    if (stemRoman.contains("ph")) stemVariants.add(stemRoman.replace("ph", "f"))
                    if (stemRoman.contains("chh")) {
                        stemVariants.add(stemRoman.replace("chh", "ch"))
                        stemVariants.add(stemRoman.replace("chh", "x"))
                    }
                    if (stemRoman.startsWith("bh") && stemRoman.length >= 3) {
                        stemVariants.add("v" + stemRoman.substring(2))
                    }
                    for (sf in stemVariants) {
                        for ((suffix, multiplier) in PRODUCTIVE_VERB_INFLECTION_SUFFIXES) {
                            putIfBetter(sf + suffix, inflBase * multiplier)
                        }
                    }
                }
            }
        }

        // 2. Include the swipe vocabulary of the full binary + core lexicon: attested entries by
        //    weight, whatever their tier (a rare word with evidence is not displaced by forms
        //    that no text has shown).
        val limit = maxLexiconEntries.coerceAtLeast(0)
        val topEntries = if (limit > 0) lexicon.swipeEntries(limit) else emptyList()
        for (entry in topEntries) {
            if (entry.isPossiblyOffensive) continue
            // Starter entries were already emitted in step 1 with their merged frequency and
            // higher variant multiplier (0.96 vs 0.95), so re-processing them cannot change vocab.
            if (entry.word in starterWords) continue
            val baseWeight = calibrateLexiconWeight(entry.frequency, isStarterCore = false)
            for (alias in entry.aliases) {
                putIfBetter(alias, baseWeight)
                val singleAlias = collapseLongVowels(alias)
                if (singleAlias != alias) {
                    putIfBetter(singleAlias, baseWeight)
                }
            }
            // Non-starter entries from swipeEntries are already known binary-lexicon entries;
            // romanize directly instead of repeating binaryIndex.contains() via romanizationOf().
            val roman = RomanizedNepaliTransliterator.romanizeDevanagari(entry.word)
            if (roman.isNotEmpty()) {
                addInformalRomanVariants(
                    roman = roman,
                    baseWeight = baseWeight * 0.95,
                    devanagariWord = entry.word,
                    richVariants = entry.frequency >= 596,
                )
            }
        }

        // 3. Include curated Architecture A conversational Nepali Romanized aliases
        //    (e.g. testo, yesto, vayo, xaina, hunxa, garirako, garchu, sanchai, dhanyabad).
        for (alias in RomanizedNepaliTransliterator.curatedRomanizedAliases()) {
            putIfBetter(alias, 0.78)
            val singleAlias = collapseLongVowels(alias)
            if (singleAlias != alias) {
                putIfBetter(singleAlias, 0.78)
            }
        }

        // 4. Bilingual code-switching English vocabulary so common English words swipe cleanly
        //    without switching away from Romanized Nepali.
        if (englishEngine != null && maxEnglishWords > 0) {
            for ((enWord, enWeight) in englishEngine.topWords(limit = maxEnglishWords)) {
                putIfBetter(enWord, (enWeight * 0.55).coerceIn(0.08, 0.55))
            }
        }
        for (codeSwitchWord in COMMON_CODE_SWITCH_GLIDE_WORDS) {
            putIfBetter(codeSwitchWord, 0.54)
        }

        // 5. Personal dictionary words and shortcuts.
        if (overlay != null) {
            val snap = overlay.snapshot
            for (pw in snap.personalWords) {
                val word = pw.word.trim()
                if (word.isEmpty()) continue
                val pwWeight = (pw.frequency.coerceIn(1, 1000) / 1000.0).coerceIn(0.65, 1.0)
                if (DevanagariScript.isDevanagari(word[0])) {
                    val roman = RomanizedNepaliTransliterator.romanizeDevanagari(word)
                    if (roman.isNotEmpty()) {
                        addInformalRomanVariants(
                            roman = roman,
                            baseWeight = pwWeight,
                            devanagariWord = word,
                            richVariants = true,
                        )
                    }
                } else {
                    putIfBetter(word, pwWeight)
                }
            }
            for (sc in snap.shortcutList) {
                putIfBetter(sc.shortcut, 0.80)
            }
        }

        return vocab
    }

    /**
     * Resolves raw glide classifier suggestions according to [routingMode].
     * Delegates to [resolveScoredGlideSuggestions] with descending rank priors.
     */
    fun resolveGlideSuggestions(
        rawGlideWords: List<String>,
        routingMode: GlideRoutingMode,
        transliterator: RomanizedNepaliTransliterator,
        previousNepaliWord: String? = null,
        maxCandidates: Int = 8,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        englishEngine: EnglishWordEngine? = null,
        previousPreviousNepaliWord: String? = null,
        keyPathFallback: String? = null,
        lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default(),
    ): ResolvedGlideResult {
        val scored = rawGlideWords.mapIndexed { index, word ->
            ScoredGlideHypothesis(
                word = word,
                geometricScore = (1.0 - index * 0.08).coerceAtLeast(0.30),
            )
        }
        return resolveScoredGlideSuggestions(
            hypotheses = scored,
            routingMode = routingMode,
            transliterator = transliterator,
            previousWord = previousNepaliWord,
            previousPreviousWord = previousPreviousNepaliWord,
            maxCandidates = maxCandidates,
            overlay = overlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = englishEngine,
            keyPathFallback = keyPathFallback,
            lexicon = lexicon,
        )
    }

    /**
     * Resolves scored geometric swipe hypotheses with contextual English bigram reranking
     * ([GlideRoutingMode.LATIN_DIRECT]) or multi-hypothesis transliteration-aided fusion
     * ([GlideRoutingMode.ROMANIZED_NEPALI]).
     */
    fun resolveScoredGlideSuggestions(
        hypotheses: List<ScoredGlideHypothesis>,
        routingMode: GlideRoutingMode,
        transliterator: RomanizedNepaliTransliterator,
        previousWord: String? = null,
        previousPreviousWord: String? = null,
        maxCandidates: Int = 8,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        englishEngine: EnglishWordEngine? = null,
        keyPathFallback: String? = null,
        lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default(),
    ): ResolvedGlideResult {
        return evaluateScoredGlideSuggestions(
            hypotheses = hypotheses,
            routingMode = routingMode,
            transliterator = transliterator,
            previousWord = previousWord,
            previousPreviousWord = previousPreviousWord,
            maxCandidates = maxCandidates,
            overlay = overlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = englishEngine,
            keyPathFallback = keyPathFallback,
            lexicon = lexicon,
        ).resolvedResult
    }

    /**
     * Evaluates scored hypotheses and returns a pure, observable [GlideEvaluationTrace] holding
     * the captured key path, ordered classifier hypotheses, chosen Roman source token, and final
     * Devanagari or Latin output.
     */
    fun evaluateScoredGlideSuggestions(
        hypotheses: List<ScoredGlideHypothesis>,
        routingMode: GlideRoutingMode,
        transliterator: RomanizedNepaliTransliterator,
        previousWord: String? = null,
        previousPreviousWord: String? = null,
        maxCandidates: Int = 8,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        englishEngine: EnglishWordEngine? = null,
        keyPathFallback: String? = null,
        lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default(),
    ): GlideEvaluationTrace {
        if (routingMode == GlideRoutingMode.DISABLED || maxCandidates <= 0) {
            return GlideEvaluationTrace.EMPTY
        }
        val cleaned = LinkedHashMap<String, ScoredGlideHypothesis>()
        for (h in hypotheses) {
            val w = h.word.trim()
            if (w.isEmpty()) continue
            val key = w.lowercase()
            val clamped = h.geometricScore.coerceIn(0.05, 1.0)
            val prev = cleaned[key]
            if (prev == null || clamped > prev.geometricScore) {
                cleaned[key] = ScoredGlideHypothesis(w, clamped)
            }
        }
        val orderedHypotheses = cleaned.values.sortedByDescending { it.geometricScore }
        val fallbackToken = keyPathFallback?.trim()?.lowercase()
            ?.takeIf { it.length in 2..20 && it.all { ch -> ch in 'a'..'z' } }

        if (orderedHypotheses.isEmpty() &&
            (routingMode != GlideRoutingMode.ROMANIZED_NEPALI || fallbackToken == null)
        ) {
            return GlideEvaluationTrace(
                routingMode = routingMode,
                capturedKeyPath = fallbackToken,
                classifierHypotheses = emptyList(),
                chosenRomanToken = null,
                finalOutput = null,
                resolvedResult = ResolvedGlideResult.EMPTY,
            )
        }

        val resolved = when (routingMode) {
            GlideRoutingMode.DISABLED -> ResolvedGlideResult.EMPTY
            GlideRoutingMode.LATIN_DIRECT -> {
                resolveEnglishGlide(
                    hypotheses = orderedHypotheses,
                    previousWord = previousWord,
                    maxCandidates = maxCandidates,
                    englishEngine = englishEngine,
                )
            }
            GlideRoutingMode.ROMANIZED_NEPALI -> {
                resolveRomanizedNepaliGlide(
                    hypotheses = orderedHypotheses,
                    transliterator = transliterator,
                    previousNepaliWord = previousWord,
                    previousPreviousNepaliWord = previousPreviousWord,
                    maxCandidates = maxCandidates,
                    overlay = overlay,
                    allowPossiblyOffensive = allowPossiblyOffensive,
                    englishEngine = englishEngine,
                    keyPathFallback = fallbackToken,
                    lexicon = lexicon,
                )
            }
        }
        return GlideEvaluationTrace(
            routingMode = routingMode,
            capturedKeyPath = fallbackToken,
            classifierHypotheses = orderedHypotheses,
            chosenRomanToken = resolved.rawSourceText,
            finalOutput = resolved.primaryCommitText,
            resolvedResult = resolved,
        )
    }

    /**
     * Pure end-to-end evaluator running a [GlideGesturePath] through [GlideGestureMatcher] and
     * [evaluateScoredGlideSuggestions] without touching Android framework classes.
     */
    fun evaluateGlideGesture(
        matcher: GlideGestureMatcher,
        gesture: GlideGesturePath,
        routingMode: GlideRoutingMode,
        transliterator: RomanizedNepaliTransliterator,
        previousWord: String? = null,
        previousPreviousWord: String? = null,
        maxCandidates: Int = 8,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        englishEngine: EnglishWordEngine? = null,
        lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default(),
    ): GlideEvaluationTrace {
        if (routingMode == GlideRoutingMode.DISABLED || maxCandidates <= 0 || gesture.isEmpty) {
            return GlideEvaluationTrace.EMPTY
        }
        val keyPath = if (routingMode == GlideRoutingMode.ROMANIZED_NEPALI) {
            matcher.extractKeyPath(gesture)
        } else {
            null
        }
        val scoredHypotheses = matcher.match(
            gesture = gesture,
            maxSuggestionCount = maxCandidates,
            includeKeyPathFallback = routingMode == GlideRoutingMode.ROMANIZED_NEPALI,
            precomputedKeyPath = keyPath,
        )
        return evaluateScoredGlideSuggestions(
            hypotheses = scoredHypotheses,
            routingMode = routingMode,
            transliterator = transliterator,
            previousWord = previousWord,
            previousPreviousWord = previousPreviousWord,
            maxCandidates = maxCandidates,
            overlay = overlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = englishEngine,
            keyPathFallback = keyPath,
            lexicon = lexicon,
        )
    }

    private fun resolveEnglishGlide(
        hypotheses: List<ScoredGlideHypothesis>,
        previousWord: String?,
        maxCandidates: Int,
        englishEngine: EnglishWordEngine?,
    ): ResolvedGlideResult {
        if (hypotheses.isEmpty()) return ResolvedGlideResult.EMPTY
        val prev = previousWord?.trim()?.takeIf { it.isNotEmpty() }
        val reranked = hypotheses.map { h ->
            val bgBonus = if (prev != null && englishEngine != null) {
                val bg = englishEngine.bigramWeight(prev, h.word)
                if (bg > 0) (bg / 1000.0).coerceIn(0.04, 0.18) else 0.0
            } else {
                0.0
            }
            h.word to (h.geometricScore + bgBonus).coerceIn(0.05, 1.18)
        }.sortedByDescending { it.second }

        val topScore = reranked.first().second.coerceAtLeast(1e-6)
        val limited = reranked.take(maxCandidates)
        val candidates = limited.mapIndexed { index, (word, score) ->
            ResolvedGlideCandidate(
                text = word,
                secondaryText = null,
                confidence = (score / topScore).coerceIn(0.1, 1.0),
                isAutoCommit = index == 0,
                isVerbatim = false,
            )
        }
        return ResolvedGlideResult(
            primaryCommitText = limited.firstOrNull()?.first,
            rawSourceText = limited.firstOrNull()?.first,
            candidates = candidates,
        )
    }

    private fun resolveRomanizedNepaliGlide(
        hypotheses: List<ScoredGlideHypothesis>,
        transliterator: RomanizedNepaliTransliterator,
        previousNepaliWord: String?,
        previousPreviousNepaliWord: String?,
        maxCandidates: Int,
        overlay: UserLexiconOverlay?,
        allowPossiblyOffensive: Boolean,
        englishEngine: EnglishWordEngine?,
        keyPathFallback: String?,
        lexicon: NepaliCoreLexicon,
    ): ResolvedGlideResult {
        val evalList = ArrayList<ScoredGlideHypothesis>(9)
        evalList.addAll(hypotheses.take(8))
        if (keyPathFallback != null && evalList.none { it.word.equals(keyPathFallback, ignoreCase = true) }) {
            // Add the direct key-path fallback when the geometric dictionary missed an OOV Nepali word.
            val fallbackGeo = if (evalList.isEmpty()) 0.70 else 0.42
            evalList.add(ScoredGlideHypothesis(keyPathFallback, fallbackGeo))
        }
        if (evalList.isEmpty()) return ResolvedGlideResult.EMPTY

        val primaryRaw = evalList.first().word

        data class ScoredCandidate(
            val text: String,
            val sourceRaw: String,
            val fusedScore: Double,
            val transliterationConfidence: Double,
            val isAutoCommit: Boolean,
            val isVerbatim: Boolean,
        )

        class CandidateLexiconInfo(
            val isPersonal: Boolean,
            val isListed: Boolean,
            val isForm: Boolean,
            val weight: Int,
            val glideUse: CandidateUse?,
        )

        // Precompute context bonuses once per swipe so bigram/trigram lookups are never repeated
        // across the 8-9 hypotheses and maxContextBonus is tight for hypothesis pruning.
        val prevForCtx = previousNepaliWord?.takeIf { it.isNotBlank() }
        val prevPrevForCtx = if (prevForCtx != null) {
            previousPreviousNepaliWord?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        var maxContextBonus = if (prevForCtx != null && evalList.size == 1) 0.14 else 0.0
        var contextBonuses: HashMap<String, Double>? = null
        if (prevForCtx != null && evalList.size > 1) {
            val ctxFollowers = lexicon.nextWordsForContext(prevPrevForCtx, prevForCtx)
            if (ctxFollowers.isNotEmpty()) {
                val bonuses = HashMap<String, Double>(ctxFollowers.size * 2)
                for (i in ctxFollowers.indices) {
                    val word = ctxFollowers[i].first
                    val bg = lexicon.bigramWeight(prevForCtx, word)
                    val tg = if (prevPrevForCtx != null) {
                        lexicon.trigramWeight(prevPrevForCtx, prevForCtx, word)
                    } else {
                        0
                    }
                    val bonus = ((bg + tg * 1.5) / 1000.0).coerceIn(0.0, 0.14)
                    if (bonus > 0.0) {
                        bonuses[word] = bonus
                        if (bonus > maxContextBonus) maxContextBonus = bonus
                    }
                }
                if (bonuses.isNotEmpty()) {
                    contextBonuses = bonuses
                }
            }
        }

        // Per-swipe cache of morphology recognition and personal-word membership shared across
        // exactPenalizedReading and all 8-9 hypotheses of this swipe (never retained past return).
        val hasPersonalWords = overlay?.hasPersonalWords == true
        val candInfoCache = HashMap<String, CandidateLexiconInfo>(32)
        fun infoFor(word: String): CandidateLexiconInfo {
            candInfoCache[word]?.let { return it }
            val isPersonal = hasPersonalWords && overlay.isPersonalWord(word)
            val known = NepaliMorphology.recognise(word, lexicon, overlay)
            val glideUse = known.eligibility(LexiconFeature.GLIDE_TYPING, allowOffensive = true)?.use
            val info = CandidateLexiconInfo(
                isPersonal = isPersonal,
                isListed = known.isListed,
                isForm = known.isForm,
                weight = known.weight,
                glideUse = glideUse,
            )
            candInfoCache[word] = info
            return info
        }

        val bestByText = LinkedHashMap<String, ScoredCandidate>()
        var primaryVerbatim: ResolvedGlideCandidate? = null
        var preservePrimaryEnglishAtTop = false
        val consistentMaxPerHyp = maxCandidates.coerceAtLeast(6)

        val maxAttestationBonus = if (hasPersonalWords) 0.25 else 0.23
        val maxBonus = maxAttestationBonus + maxContextBonus
        var slotsNeeded = maxCandidates
        val topScoresBuf = if (evalList.size > 1) DoubleArray(maxCandidates) else null
        var threshold = Double.NEGATIVE_INFINITY
        var thresholdDirty = true

        for ((hypIndex, hyp) in evalList.withIndex()) {
            if (hypIndex == 1) {
                val verbatimText = primaryVerbatim?.text ?: primaryRaw
                val verbatimAlwaysAppended = maxCandidates >= 2 &&
                    isPlainAsciiLetters(verbatimText) &&
                    verbatimText !in bestByText &&
                    lexicon.entry(verbatimText) == null &&
                    (overlay == null || overlay.snapshot.isEmpty || (
                        (!hasPersonalWords || !overlay.isPersonalWord(verbatimText)) &&
                        overlay.snapshot.shortcutList.none { it.expansion == verbatimText } &&
                        overlay.snapshot.romanPreferenceList.none { !it.isVerbatim && it.targetWord == verbatimText }
                    ))
                slotsNeeded = if (verbatimAlwaysAppended) maxCandidates - 1 else maxCandidates
            }
            if (hypIndex >= 1 && bestByText.size >= slotsNeeded) {
                if (thresholdDirty) {
                    threshold = kthLargestFusedScore(bestByText.values, slotsNeeded, topScoresBuf!!) {
                        it.fusedScore
                    }
                    thresholdDirty = false
                }
                // For hypIndex >= 1, every non-verbatim candidate satisfies
                // fused <= hyp.geometricScore + maxAttestationBonus + contextBonus(word).
                // Strict `<` with margin guarantees no new or updated entry can reach or tie
                // the slotsNeeded-th score, regardless of LinkedHashMap insertion order.
                if (hyp.geometricScore + maxBonus + 1e-12 < threshold) {
                    continue
                }
                if (contextBonuses != null &&
                    hyp.geometricScore + maxAttestationBonus + 1e-12 < threshold
                ) {
                    var canReachViaContext = false
                    for ((ctxWord, ctxBonus) in contextBonuses) {
                        val wordCeiling = hyp.geometricScore + maxAttestationBonus + ctxBonus + 1e-12
                        if (wordCeiling >= threshold) {
                            val cur = bestByText[ctxWord]
                            if (cur == null || wordCeiling > cur.fusedScore) {
                                canReachViaContext = true
                                break
                            }
                        }
                    }
                    if (!canReachViaContext) {
                        continue
                    }
                }
            }

            val transliterated = transliterator.transliterate(
                romanizedWord = hyp.word,
                previousNepaliWord = previousNepaliWord,
                maxCandidates = consistentMaxPerHyp,
                overlay = overlay,
                allowPossiblyOffensive = allowPossiblyOffensive,
                englishEngine = englishEngine,
                previousPreviousNepaliWord = previousPreviousNepaliWord,
            )
            if (transliterated.isEmpty()) continue

            val firstCand = transliterated.first()
            if (hypIndex == 0 && firstCand.isVerbatim && firstCand.text.equals(hyp.word, ignoreCase = true)) {
                preservePrimaryEnglishAtTop = true
            }

            // Normalize confidence relative to the best Devanagari candidate of THIS hypothesis so
            // everyday words with multiple valid readings (e.g. ghar -> घर/घार/घर्र) are never
            // penalized against obscure unambiguous stems (e.g. ghasr -> घस्र).
            val topDevaConf = transliterated
                .firstOrNull { !it.isVerbatim }
                ?.confidence
                ?.coerceAtLeast(1e-6) ?: 1.0

            val hypLower = hyp.word.lowercase()
            val directAliases = RomanizedNepaliTransliterator.directAliasCandidates(hypLower)

            // The reading of this token that only a penalized entry spells, if there is one.
            val exactReading = exactPenalizedReadingCached(
                key = hypLower,
                directAliases = directAliases,
                candidates = transliterated,
                lexicon = lexicon,
                isPersonalFn = { infoFor(it).isPersonal },
                isListedFn = { infoFor(it).isListed },
                glideUseFn = { infoFor(it).glideUse },
            )

            var devaRank = 0
            val primaryGeoTiebreak = if (hypIndex == 0) 0.03 else 0.0
            for (cand in transliterated) {
                val conf = cand.confidence.coerceIn(0.05, 1.0)
                if (cand.isVerbatim) {
                    if (hypIndex == 0 && primaryVerbatim == null) {
                        primaryVerbatim = ResolvedGlideCandidate(
                            text = cand.text,
                            secondaryText = null,
                            confidence = conf,
                            isAutoCommit = cand.isAutoCommit,
                            isVerbatim = true,
                        )
                    }
                    if (hypIndex == 0 &&
                        preservePrimaryEnglishAtTop &&
                        cand.text.equals(hyp.word, ignoreCase = true)
                    ) {
                        val englishScore = hyp.geometricScore * 1.15 + 0.15
                        val existing = bestByText[cand.text]
                        if (existing == null || englishScore > existing.fusedScore) {
                            bestByText[cand.text] = ScoredCandidate(
                                text = cand.text,
                                sourceRaw = hyp.word,
                                fusedScore = englishScore,
                                transliterationConfidence = conf,
                                isAutoCommit = false,
                                isVerbatim = true,
                            )
                            thresholdDirty = true
                        }
                    }
                    continue
                }

                // Multi-hypothesis transliteration fusion:
                // Combine geometric proximity, within-hypothesis relative rank, attestation
                // (core lexicon, curated aliases, valid Nepali inflections, personal words),
                // and bigram/trigram context.
                // The exact reading of the path leads its hypothesis; the others follow in the
                // transliterator's order, one place lower.
                val isExactReading = exactReading != null && cand.text == exactReading
                val rankInHyp = if (isExactReading) 0 else devaRank++ + (if (exactReading != null) 1 else 0)
                val relConf = if (isExactReading) 1.0 else (conf / topDevaConf).coerceIn(0.05, 1.0)
                val rankDecay = 1.0 - (rankInHyp * 0.10).coerceAtMost(0.35)
                val baseGeom = hyp.geometricScore * (0.72 + 0.28 * relConf) * rankDecay
                val existing = bestByText[cand.text]
                if (existing != null && baseGeom + maxBonus + primaryGeoTiebreak + 1e-12 <= existing.fusedScore) {
                    continue
                }

                val info = infoFor(cand.text)
                val isDirectAlias = directAliases != null && cand.text in directAliases
                val attestationBonus = when {
                    info.isPersonal -> 0.25
                    isDirectAlias -> 0.23
                    info.isListed && (info.glideUse == CandidateUse.NORMAL || isExactReading) -> {
                        val freqExcess = (info.weight.coerceIn(1, 1000) - 500).coerceAtLeast(0) / 500.0
                        0.18 + 0.05 * freqExcess
                    }
                    info.isForm && info.glideUse == CandidateUse.NORMAL -> 0.17
                    info.glideUse == CandidateUse.PENALIZED -> 0.08
                    else -> 0.0
                }
                val contextBonus = when {
                    contextBonuses != null -> contextBonuses[cand.text] ?: 0.0
                    prevForCtx != null && evalList.size == 1 -> {
                        val bg = lexicon.bigramWeight(prevForCtx, cand.text)
                        val tg = if (prevPrevForCtx != null) {
                            lexicon.trigramWeight(prevPrevForCtx, prevForCtx, cand.text)
                        } else {
                            0
                        }
                        ((bg + tg * 1.5) / 1000.0).coerceIn(0.0, 0.14)
                    }
                    else -> 0.0
                }
                val fused = baseGeom + attestationBonus + contextBonus + primaryGeoTiebreak

                if (existing == null || fused > existing.fusedScore) {
                    bestByText[cand.text] = ScoredCandidate(
                        text = cand.text,
                        sourceRaw = hyp.word,
                        fusedScore = fused,
                        transliterationConfidence = conf,
                        isAutoCommit = cand.isAutoCommit,
                        isVerbatim = false,
                    )
                    thresholdDirty = true
                }
            }
        }

        val ranked = bestByText.values.sortedByDescending { it.fusedScore }
        val topFused = ranked.firstOrNull()?.fusedScore?.coerceAtLeast(1e-6) ?: 1.0
        val finalCandidates = ranked.take(maxCandidates).mapIndexed { idx, item ->
            ResolvedGlideCandidate(
                text = item.text,
                secondaryText = AksharCandidatePresentation.romanizedSecondaryText(
                    candidateText = item.text,
                    rawTyped = item.sourceRaw,
                    isVerbatim = item.isVerbatim,
                ),
                confidence = (item.fusedScore / topFused).coerceIn(0.05, 1.0),
                isAutoCommit = idx == 0 && item.isAutoCommit,
                isVerbatim = item.isVerbatim,
            )
        }.toMutableList()

        val verbatim = primaryVerbatim ?: ResolvedGlideCandidate(
            text = primaryRaw,
            secondaryText = null,
            confidence = 0.1,
            isAutoCommit = false,
            isVerbatim = true,
        )
        if (finalCandidates.none { it.text == verbatim.text }) {
            if (finalCandidates.size >= maxCandidates && maxCandidates >= 2) {
                finalCandidates[finalCandidates.lastIndex] = verbatim
            } else if (finalCandidates.size < maxCandidates) {
                finalCandidates.add(verbatim)
            }
        }

        val winningSourceRaw = ranked.firstOrNull()?.sourceRaw ?: primaryRaw
        return ResolvedGlideResult(
            primaryCommitText = finalCandidates.firstOrNull()?.text ?: primaryRaw,
            rawSourceText = winningSourceRaw,
            candidates = finalCandidates,
        )
    }

    /**
     * Calls [emit] with every Romanized spelling under which [devanagariWord] (plain romanization
     * [roman]) enters the glide vocabulary, and the weight of that spelling for an entry of
     * [baseWeight]: the single-vowel spelling, the same without a final inherent `a`, `ph->f`,
     * `w->v` and the spelling without candrabindu for every word, and for [richVariants] also
     * `chh->x/ch`, `bh->v`, `w->b`, `sh->s` and medial schwa deletion.
     *
     * The vocabulary builder and [swipeSpellings] both go through here, so what counts as a
     * word's own swipe spelling cannot drift from what the vocabulary holds.
     */
    private fun forEachSwipeSpelling(
        roman: String,
        baseWeight: Double,
        devanagariWord: String,
        richVariants: Boolean,
        emit: (String, Double) -> Unit,
    ) {
        val single = collapseLongVowels(roman)
        val endsWithAaMatra = devanagariWord.endsWith(DevanagariScript.VOWEL_SIGN_AA)

        fun emitForm(form: String, weight: Double) {
            emit(form, weight)
            if (form.length >= 3 && form.endsWith('a') && !endsWithAaMatra) {
                emit(form.dropLast(1), weight * 0.98)
            }
        }

        emitForm(single, baseWeight)

        if (single.contains("ph")) {
            emitForm(single.replace("ph", "f"), baseWeight * 0.98)
        }
        if (richVariants) {
            if (single.contains("chh")) {
                emitForm(single.replace("chh", "x"), baseWeight * 0.94)
                emitForm(single.replace("chh", "ch"), baseWeight * 0.95)
            }
            if (single.startsWith("bh") && single.length >= 4) {
                emitForm("v" + single.substring(2), baseWeight * 0.93)
            }
            if (single.contains('w')) {
                emitForm(single.replace('w', 'v'), baseWeight * 0.95)
                emitForm(single.replace('w', 'b'), baseWeight * 0.93)
            }
            if (single.contains("sh")) {
                emitForm(single.replace("sh", "s"), baseWeight * 0.90)
            }
            val syncopated = medialSchwaDeletedRoman(devanagariWord)
            if (syncopated != null && syncopated != single) {
                emitForm(syncopated, baseWeight * 0.96)
                if (syncopated.contains("ph")) {
                    emitForm(syncopated.replace("ph", "f"), baseWeight * 0.96)
                }
                if (syncopated.contains('w')) {
                    emitForm(syncopated.replace('w', 'v'), baseWeight * 0.92)
                }
            }
        } else if (single.contains('w')) {
            emitForm(single.replace('w', 'v'), baseWeight * 0.94)
        }

        if (devanagariWord.indexOf(DevanagariScript.CANDRABINDU) >= 0) {
            val stripped = devanagariWord.replace(CANDRABINDU_STR, "")
            val noNasalRoman = RomanizedNepaliTransliterator.romanizeDevanagari(stripped)
            if (noNasalRoman.isNotEmpty()) {
                emitForm(collapseLongVowels(noNasalRoman), baseWeight * 0.94)
            }
        }
    }

    /**
     * The Romanized spellings under which [devanagariWord] is in the glide vocabulary as a
     * dictionary entry: the basic ones every entry gets, or with [richVariants] also the informal
     * ones of starter and frequent words.
     */
    internal fun swipeSpellings(
        devanagariWord: String,
        lexicon: NepaliCoreLexicon,
        richVariants: Boolean,
    ): Set<String> {
        val roman = lexicon.romanizationOf(devanagariWord)
            ?: RomanizedNepaliTransliterator.romanizeDevanagari(devanagariWord)
        if (roman.isEmpty()) return emptySet()
        val out = HashSet<String>(8)
        forEachSwipeSpelling(roman, 1.0, devanagariWord, richVariants) { form, _ ->
            val token = form.trim().lowercase()
            if (token.length in 2..20 && token.all { it in 'a'..'z' }) out.add(token)
        }
        return out
    }

    private fun isPlainAsciiLetters(text: String): Boolean {
        if (text.isEmpty()) return false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c !in 'a'..'z' && c !in 'A'..'Z') return false
        }
        return true
    }

    private inline fun <T> kthLargestFusedScore(
        values: Collection<T>,
        k: Int,
        topBuf: DoubleArray,
        scoreOf: (T) -> Double,
    ): Double {
        for (i in 0 until k) topBuf[i] = Double.NEGATIVE_INFINITY
        var count = 0
        for (item in values) {
            val s = scoreOf(item)
            if (count < k || s > topBuf[k - 1]) {
                var pos = if (count < k) count else k - 1
                while (pos > 0 && topBuf[pos - 1] < s) {
                    topBuf[pos] = topBuf[pos - 1]
                    pos--
                }
                topBuf[pos] = s
                if (count < k) count++
            }
        }
        return topBuf[k - 1]
    }

    private fun matchesSwipeSpelling(
        devanagariWord: String,
        richVariants: Boolean,
        targetKey: String,
    ): Boolean {
        if (targetKey.length !in 2..20) return false
        for (i in 0 until targetKey.length) {
            if (targetKey[i] !in 'a'..'z') return false
        }
        val roman = RomanizedNepaliTransliterator.romanizeDevanagari(devanagariWord)
        if (roman.isEmpty()) return false
        var matched = false
        forEachSwipeSpelling(roman, 1.0, devanagariWord, richVariants) { form, _ ->
            if (!matched) {
                if (form == targetKey || form.trim().lowercase() == targetKey) {
                    matched = true
                }
            }
        }
        return matched
    }

    /**
     * The reading of a swiped [key] that only a penalized dictionary entry spells, or `null`.
     * Uses the caller's per-swipe recognition cache to avoid repeated morphology and personal-word
     * lookups across hypotheses.
     */
    private inline fun exactPenalizedReadingCached(
        key: String,
        directAliases: List<String>?,
        candidates: List<TransliterationCandidate>,
        lexicon: NepaliCoreLexicon,
        isPersonalFn: (String) -> Boolean,
        isListedFn: (String) -> Boolean,
        glideUseFn: (String) -> CandidateUse?,
    ): String? {
        var exact: String? = null
        for (cand in candidates) {
            if (cand.isVerbatim || isPersonalFn(cand.text)) continue
            if (!isListedFn(cand.text) || glideUseFn(cand.text) != CandidateUse.PENALIZED) continue
            if (matchesSwipeSpelling(cand.text, richVariants = false, targetKey = key)) {
                exact = cand.text
                break
            }
        }
        if (exact == null) return null
        for (cand in candidates) {
            if (cand.isVerbatim || cand.text == exact) continue
            if (isPersonalFn(cand.text)) return null
            if (directAliases != null && cand.text in directAliases) return null
            if (glideUseFn(cand.text) != CandidateUse.NORMAL) continue
            if (matchesSwipeSpelling(cand.text, richVariants = true, targetKey = key)) return null
            val aliases = lexicon.entry(cand.text)?.aliases ?: continue
            if (aliases.any { it.equals(key, ignoreCase = true) || collapseLongVowels(it.lowercase()) == key }) {
                return null
            }
        }
        return exact
    }

    private fun calibrateLexiconWeight(frequency: Int, isStarterCore: Boolean): Double {
        val f = frequency.coerceIn(1, 1000)
        if (isStarterCore) {
            return (0.40 + 0.60 * (f / 1000.0)).coerceIn(0.50, 1.0)
        }
        if (f > 600) {
            return (0.45 + 0.55 * ((f - 600) / 400.0)).coerceIn(0.45, 1.0)
        }
        return (0.12 + 0.26 * (f / 600.0)).coerceIn(0.12, 0.38)
    }

    /**
     * Collapses Devanagari long-vowel markers (`aa->a`, `ii->i`, `uu->u`) emitted by
     * [RomanizedNepaliTransliterator.romanizeDevanagari] into the single-vowel Latin spelling
     * people actually swipe (`saajhaa->sajha`, `haamii->hami`, `khetii->kheti`).
     */
    internal fun collapseLongVowels(roman: String): String {
        val len = roman.length
        var firstDup = -1
        var i = 0
        while (i + 1 < len) {
            val c = roman[i]
            if (roman[i + 1] == c && (c == 'a' || c == 'i' || c == 'u')) {
                firstDup = i
                break
            }
            i++
        }
        if (firstDup < 0) return roman
        val sb = StringBuilder(len - 1)
        sb.append(roman, 0, firstDup)
        i = firstDup
        while (i < len) {
            val c = roman[i]
            if (i + 1 < len && roman[i + 1] == c && (c == 'a' || c == 'i' || c == 'u')) {
                sb.append(c)
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /**
     * Extracts the Devanagari verb stem from a curated verb infinitive (`-नु`, `-्न`, `-उन`) or
     * past participle (`-ेको`) in the starter lexicon, or `null` for non-verbs.
     */
    private fun extractCuratedVerbStem(word: String): String? {
        if (word.length < 3 || word in NON_VERB_INFINITIVES || word == "हुनु") return null
        return when {
            word.endsWith("नु") -> word.removeSuffix("नु")
            word.endsWith("\u094D\u0928") -> word.removeSuffix("\u094D\u0928")
            word.endsWith("\u0909\u0928") -> word.removeSuffix("\u0928")
            word.length >= 4 && word.endsWith("\u0947\u0915\u094B") -> word.removeSuffix("\u0947\u0915\u094B")
            else -> null
        }?.takeIf { it.length >= 2 }
    }

    /**
     * Produces a spoken-Nepali medial-schwa-deleted single-vowel romanization for 3+ syllable
     * Devanagari words where an interior consonant has inherent schwa directly before a
     * vowel-marked syllable (e.g. `सरकार` -> `sarkar`, `घटना` -> `ghatna`, `सफलता` -> `safalta`,
     * `फर्कनु` -> `farknu`).
     */
    private fun medialSchwaDeletedRoman(devanagariWord: String): String? {
        val n = devanagariWord.length
        if (n < 3) return null
        // Collect indices of consonants carrying bare inherent schwa (no virama, no matra).
        // Prefer inserting virama before a syllable that carries an explicit vowel matra.
        var candidatePos = -1
        var seenInitialSyllable = false
        var i = 0
        while (i < n) {
            val c = devanagariWord[i]
            if (DevanagariScript.isConsonant(c)) {
                var end = i + 1
                if (end < n && devanagariWord[end] == DevanagariScript.NUKTA) end++
                val hasVirama = end < n && devanagariWord[end] == DevanagariScript.VIRAMA
                val hasMatra = end < n && DevanagariScript.isDependentVowel(devanagariWord[end])
                if (hasVirama) {
                    end++
                    while (end < n && DevanagariScript.isJoiner(devanagariWord[end])) end++
                } else if (hasMatra) {
                    end++
                }
                if (seenInitialSyllable && !hasVirama && !hasMatra && end < n &&
                    DevanagariScript.isConsonant(devanagariWord[end])
                ) {
                    var nextEnd = end + 1
                    if (nextEnd < n && devanagariWord[nextEnd] == DevanagariScript.NUKTA) nextEnd++
                    val nextHasMatra = nextEnd < n && DevanagariScript.isDependentVowel(devanagariWord[nextEnd])
                    if (nextHasMatra) {
                        candidatePos = end
                        break
                    }
                }
                if (!hasVirama) {
                    seenInitialSyllable = true
                }
                i = end
            } else {
                if (DevanagariScript.isIndependentVowel(c)) {
                    seenInitialSyllable = true
                }
                i++
            }
        }
        if (candidatePos <= 0) return null
        val syncopatedDeva = buildString(n + 1) {
            append(devanagariWord, 0, candidatePos)
            append(DevanagariScript.VIRAMA)
            append(devanagariWord, candidatePos, n)
        }
        val roman = collapseLongVowels(RomanizedNepaliTransliterator.romanizeDevanagari(syncopatedDeva))
        return roman.takeIf { it.length in 2..20 && it.all { ch -> ch in 'a'..'z' } }
    }
}

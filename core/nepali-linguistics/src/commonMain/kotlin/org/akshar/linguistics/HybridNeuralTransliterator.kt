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

/**
 * Platform-neutral interface for an optional on-device neural transliteration fallback
 * (Architecture D in `docs/adr/0005-nikit-transliteration-integration.md`).
 *
 * Implementations MUST be 100% offline, lazily initialized off the main thread, support
 * cooperative cancellation via monotonic generation tokens, and release weight memory on
 * [releaseMemory].
 */
interface NeuralFallbackEngine {
    val isLoaded: Boolean

    /** Lazily loads local weights if available. Returns `false` if unavailable or corrupt. */
    fun ensureLoaded(): Boolean

    /** Immediately drops loaded weights and frees native/heap memory when idle. */
    fun releaseMemory()

    /** Approximate live memory footprint in bytes (0 when unloaded). */
    fun estimatedMemoryBytes(): Long

    /** Bumps the cancellation generation so any in-flight beam/score aborts promptly. */
    fun cancelInFlight(): Long

    /** Current cooperative cancellation generation token. */
    fun currentGeneration(): Long

    /**
     * Generates up to [maxResults] Devanagari `(candidate, logProb)` pairs for lowercase ASCII
     * [roman], returning an empty list if unloaded or cooperatively cancelled (`cancelGen` stale).
     */
    fun beamSearch(
        roman: String,
        beamSize: Int = 3,
        maxResults: Int = 5,
        cancelGen: Long = 0L,
    ): List<Pair<String, Double>>

    /**
     * Teacher-forced log-probabilities for [candidates] given [roman]. Returns an empty array if
     * unloaded or cooperatively cancelled.
     */
    fun scoreCandidates(
        roman: String,
        candidates: List<String>,
        cancelGen: Long = 0L,
    ): DoubleArray
}

/**
 * Reason why Stage 2 neural refinement was skipped for a keystroke.
 */
enum class GateSkipReason {
    NEURAL_DISABLED,
    PRIVACY_OR_SENSITIVE,
    BYPASSED_TOKEN,
    TOO_SHORT,
    INTENTIONAL_ENGLISH,
    USER_SHORTCUT_OR_PERSONAL,
    HIGH_CONFIDENCE_EXACT_MATCH,
    CACHE_HIT,
}

/**
 * Calibrated confidence gate controlling when Architecture D invokes Stage 2 neural fallback.
 *
 * The primary deterministic Akshar engine always runs first (Stage 1) and returns immediate
 * candidates. Stage 2 neural inference runs ONLY when Stage 1 lacks a high-confidence attested
 * reading and the input is neither private, bypassed, short, nor intentional English.
 */
data class ConfidenceGatePolicy(
    val minTokenLength: Int = 3,
    val highConfidenceMinFreq: Int = 200,
    val minTop1Confidence: Double = 0.50,
    val beamSize: Int = 3,
    val maxNeuralCandidates: Int = 5,
    val maxCacheEntries: Int = 512,
    val minNeuralLogProb: Double = -4.5,
) {
    companion object {
        /** Balanced default: skips frequent core lexicon words; triggers on OOV, entities & low-confidence hits. */
        val BALANCED: ConfidenceGatePolicy = ConfidenceGatePolicy()

        /** Strict OOV-only gate: skips any exact core lexicon reading regardless of frequency. */
        val OOV_ONLY: ConfidenceGatePolicy = ConfidenceGatePolicy(
            highConfidenceMinFreq = 1,
            minTop1Confidence = 0.0,
        )

        /** Higher-recall gate for accuracy-first profiling. */
        val ACCURACY_FIRST: ConfidenceGatePolicy = ConfidenceGatePolicy(
            highConfidenceMinFreq = 500,
            minTop1Confidence = 0.65,
        )
    }
}

data class Stage1Result(
    val candidates: List<TransliterationCandidate>,
    val shouldRunNeural: Boolean,
    val skipReason: GateSkipReason?,
    val servedFromCache: Boolean,
)

data class Stage2Result(
    val candidates: List<TransliterationCandidate>,
    val neuralExecuted: Boolean,
    val cancelled: Boolean,
    val servedFromCache: Boolean,
)

/**
 * Two-stage Architecture D coordinator combining Akshar's deterministic KMP engine (Stage 1)
 * with an optional, gated, lazily-loaded, cancellable neural fallback (Stage 2) and a bounded
 * LRU cache.
 *
 * Reuses Akshar's existing [NepaliCoreLexicon], [RomanizedNepaliTransliterator],
 * [EnglishWordEngine], and [UserLexiconOverlay] directly—never duplicates lexicons or overrides
 * English code-switching, URL/email bypasses, or private/incognito guards.
 */
class HybridTransliterationCoordinator(
    private val lexicon: NepaliCoreLexicon,
    private val englishEngine: EnglishWordEngine? = null,
    private val enhancementConfig: TransliterationEnhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    private val gatePolicy: ConfidenceGatePolicy = ConfidenceGatePolicy.BALANCED,
    private val neuralEngine: NeuralFallbackEngine? = null,
) {
    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = englishEngine,
        enhancementConfig = enhancementConfig,
    )

    // Bounded insertion-order LRU map (pure Kotlin Multiplatform; never caches private sessions).
    private val cache: LinkedHashMap<String, List<TransliterationCandidate>> = LinkedHashMap()

    fun cacheSize(): Int = cache.size

    fun clearCache() {
        cache.clear()
    }

    /** Cooperatively cancels any in-flight Stage 2 neural inference and returns the new generation. */
    fun cancelPending(): Long = neuralEngine?.cancelInFlight() ?: 0L

    /** Clears bounded cache and releases neural model weights when the keyboard goes idle. */
    fun releaseMemory() {
        cache.clear()
        neuralEngine?.releaseMemory()
    }

    /**
     * The spelling of [romanizedWord] a neural model is asked about: trimmed, lowercase, and without
     * chat elongation when the configuration removes it. Empty for a blank word.
     */
    fun neuralQueryFor(romanizedWord: String): String {
        val lowerRaw = romanizedWord.trim().lowercase()
        return if (enhancementConfig.enabled && enhancementConfig.enableChatNormalization) {
            NikitInspiredEnhancements.normalizeElongation(lowerRaw)
        } else {
            lowerRaw
        }
    }

    /**
     * PROVISIONAL: the ranking is the one of [stage2Refine] and will be replaced by the ranking of the
     * transliteration parity study. Merges a neural beam the caller has already computed for
     * [neuralQueryFor] of [romanizedWord] into the first-stage row of the same word.
     *
     * No engine is called and nothing is cached here, so the caller decides about threads, caches and
     * private sessions. The first-stage row may come from any transliterator, for instance one that
     * used a language model.
     *
     * A neural spelling is kept as the model wrote it: it is not snapped to a lexicon spelling, it is
     * not dropped for being absent from the lexicon, and it is not dropped for a low probability. Only
     * three things remove one: the user blocked the word, the lexicon lists it as an entry that is
     * never offered ([CandidateUse.NEVER]: a fragment or a confirmed misspelling), or it is possibly
     * offensive and [allowPossiblyOffensive] is `false`. Lexicon membership only raises a spelling.
     *
     * @param neuralBeam `(spelling, log-probability)` pairs, best first.
     * @return the merged row, or [stage1Candidates] unchanged when the beam is empty.
     */
    fun fuseWithNeural(
        romanizedWord: String,
        stage1Candidates: List<TransliterationCandidate>,
        neuralBeam: List<Pair<String, Double>>,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
    ): List<TransliterationCandidate> {
        val token = romanizedWord.trim()
        if (token.isEmpty() || maxCandidates <= 0 || neuralBeam.isEmpty()) return stage1Candidates
        return fuseCandidates(
            token = token,
            lowerQuery = neuralQueryFor(token),
            stage1Candidates = stage1Candidates,
            neuralBeam = neuralBeam,
            maxCandidates = maxCandidates,
            overlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData },
            allowPossiblyOffensive = allowPossiblyOffensive,
            keepNeuralSpelling = true,
        )
    }

    /**
     * Stage 1 (synchronous, < 5 ms): runs deterministic Akshar transliteration immediately and
     * computes whether Stage 2 asynchronous neural refinement should be scheduled.
     */
    fun stage1Immediate(
        romanizedWord: String,
        previousNepaliWord: String? = null,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        isPrivateSession: Boolean = false,
        previousPreviousNepaliWord: String? = null,
    ): Stage1Result {
        val token = romanizedWord.trim()
        if (token.isEmpty() || maxCandidates <= 0) {
            return Stage1Result(emptyList(), shouldRunNeural = false, skipReason = GateSkipReason.TOO_SHORT, servedFromCache = false)
        }

        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val lowerRaw = token.lowercase()
        val cacheKey = buildCacheKey(lowerRaw, previousNepaliWord, maxCandidates, allowPossiblyOffensive)
        val canUseCache = !isPrivateSession && activeOverlay == null && neuralEngine != null
        if (canUseCache) {
            val hit = cacheGet(cacheKey)
            if (hit != null) {
                return Stage1Result(hit, shouldRunNeural = false, skipReason = GateSkipReason.CACHE_HIT, servedFromCache = true)
            }
        }

        val deterministic = transliterator.transliterate(
            romanizedWord = token,
            previousNepaliWord = previousNepaliWord,
            maxCandidates = maxCandidates,
            overlay = activeOverlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = englishEngine,
            previousPreviousNepaliWord = previousPreviousNepaliWord,
        )

        val skipReason = evaluateSkipReason(
            token = token,
            lowerRaw = lowerRaw,
            deterministic = deterministic,
            overlay = activeOverlay,
            isPrivateSession = isPrivateSession,
        )
        return Stage1Result(
            candidates = deterministic,
            shouldRunNeural = skipReason == null,
            skipReason = skipReason,
            servedFromCache = false,
        )
    }

    /**
     * Stage 2 (asynchronous background worker): lazily initializes [neuralEngine], runs
     * cancellable beam search, fuses results with Stage 1 while preserving Akshar's verbatim,
     * personal dictionary, and privacy contracts, and stores the bounded cached output.
     */
    fun stage2Refine(
        romanizedWord: String,
        stage1: Stage1Result,
        previousNepaliWord: String? = null,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        isPrivateSession: Boolean = false,
        cancelGen: Long = 0L,
    ): Stage2Result {
        val engine = neuralEngine
        if (!stage1.shouldRunNeural || engine == null || isPrivateSession) {
            return Stage2Result(
                candidates = stage1.candidates,
                neuralExecuted = false,
                cancelled = false,
                servedFromCache = stage1.servedFromCache,
            )
        }
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val token = romanizedWord.trim()
        val lowerRaw = token.lowercase()
        val cacheKey = buildCacheKey(lowerRaw, previousNepaliWord, maxCandidates, allowPossiblyOffensive)
        val canUseCache = activeOverlay == null
        if (canUseCache) {
            val hit = cacheGet(cacheKey)
            if (hit != null) {
                return Stage2Result(hit, neuralExecuted = false, cancelled = false, servedFromCache = true)
            }
        }
        if (isStaleGeneration(engine, cancelGen)) {
            return Stage2Result(stage1.candidates, neuralExecuted = false, cancelled = true, servedFromCache = false)
        }
        if (!engine.isLoaded && !engine.ensureLoaded()) {
            // Graceful fallback when model assets are absent (e.g., F-Droid or unprovisioned build).
            return Stage2Result(stage1.candidates, neuralExecuted = false, cancelled = false, servedFromCache = false)
        }
        if (isStaleGeneration(engine, cancelGen)) {
            return Stage2Result(stage1.candidates, neuralExecuted = false, cancelled = true, servedFromCache = false)
        }

        val normalizedQuery = if (enhancementConfig.enabled && enhancementConfig.enableChatNormalization) {
            NikitInspiredEnhancements.normalizeElongation(lowerRaw)
        } else {
            lowerRaw
        }
        val rawNeural = engine.beamSearch(
            roman = normalizedQuery,
            beamSize = gatePolicy.beamSize,
            maxResults = gatePolicy.maxNeuralCandidates,
            cancelGen = cancelGen,
        )
        if (isStaleGeneration(engine, cancelGen)) {
            return Stage2Result(stage1.candidates, neuralExecuted = false, cancelled = true, servedFromCache = false)
        }
        if (rawNeural.isEmpty()) {
            return Stage2Result(stage1.candidates, neuralExecuted = true, cancelled = false, servedFromCache = false)
        }

        val fused = fuseCandidates(
            token = token,
            lowerQuery = normalizedQuery,
            stage1Candidates = stage1.candidates,
            neuralBeam = rawNeural,
            maxCandidates = maxCandidates,
            overlay = activeOverlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
        )
        if (canUseCache) {
            cachePut(cacheKey, fused)
        }
        return Stage2Result(
            candidates = fused,
            neuralExecuted = true,
            cancelled = false,
            servedFromCache = false,
        )
    }

    private fun evaluateSkipReason(
        token: String,
        lowerRaw: String,
        deterministic: List<TransliterationCandidate>,
        overlay: UserLexiconOverlay?,
        isPrivateSession: Boolean,
    ): GateSkipReason? {
        if (neuralEngine == null) return GateSkipReason.NEURAL_DISABLED
        if (isPrivateSession) return GateSkipReason.PRIVACY_OR_SENSITIVE
        if (transliterator.isBypassedToken(token)) return GateSkipReason.BYPASSED_TOKEN
        if (lowerRaw.length < gatePolicy.minTokenLength) return GateSkipReason.TOO_SHORT
        if (overlay?.expansionFor(token) != null) return GateSkipReason.USER_SHORTCUT_OR_PERSONAL

        val top1 = deterministic.firstOrNull() ?: return null
        if (top1.isVerbatim && enhancementConfig.mode == TransliterationMode.BILINGUAL_MIXED) {
            return GateSkipReason.INTENTIONAL_ENGLISH
        }
        if (overlay != null && overlay.isPersonalWord(top1.text)) {
            return GateSkipReason.USER_SHORTCUT_OR_PERSONAL
        }

        val normalizedQuery = if (enhancementConfig.enabled && enhancementConfig.enableChatNormalization) {
            NikitInspiredEnhancements.normalizeElongation(lowerRaw)
        } else {
            lowerRaw
        }
        if (enhancementConfig.enabled && enhancementConfig.enableDirectNepaliAliases &&
            NikitInspiredEnhancements.directCandidates(normalizedQuery) != null
        ) {
            return GateSkipReason.HIGH_CONFIDENCE_EXACT_MATCH
        }

        val matches = lexicon.lookupRomanized(normalizedQuery)
        var bestExactCoreFreq = 0
        for (m in matches) {
            if (!m.inCoreLexicon) continue
            val use = lexicon.eligibilityOf(m.entry, LexiconFeature.TRANSLITERATION, allowOffensive = true).use
            if (use != CandidateUse.NORMAL) continue
            if (m.explicitAlias || m.autoExact) {
                if (m.entry.frequency > bestExactCoreFreq) {
                    bestExactCoreFreq = m.entry.frequency
                }
            }
        }
        if (bestExactCoreFreq >= gatePolicy.highConfidenceMinFreq && top1.confidence >= gatePolicy.minTop1Confidence) {
            return GateSkipReason.HIGH_CONFIDENCE_EXACT_MATCH
        }
        return null
    }

    private fun fuseCandidates(
        token: String,
        lowerQuery: String,
        stage1Candidates: List<TransliterationCandidate>,
        neuralBeam: List<Pair<String, Double>>,
        maxCandidates: Int,
        overlay: UserLexiconOverlay?,
        allowPossiblyOffensive: Boolean,
        keepNeuralSpelling: Boolean = false,
    ): List<TransliterationCandidate> {
        val verbatimCandidate = stage1Candidates.firstOrNull { it.isVerbatim }
            ?: TransliterationCandidate(token, 0.05, isAutoCommit = false, isVerbatim = true)
        val englishFirst = stage1Candidates.firstOrNull()?.isVerbatim == true &&
            enhancementConfig.mode == TransliterationMode.BILINGUAL_MIXED

        val scoredDeva = LinkedHashMap<String, Double>()
        fun offer(word: String, score: Double) {
            val prev = scoredDeva[word]
            if (prev == null || score > prev) scoredDeva[word] = score
        }

        // Preserve Stage 1 Devanagari candidates with modest baseline scores.
        for ((idx, c) in stage1Candidates.withIndex()) {
            if (c.isVerbatim) continue
            // A first-stage candidate that is not an ordinary lexicon candidate starts one margin lower.
            val ordinary = lexicon.eligibilityOf(c.text, LexiconFeature.TRANSLITERATION, allowOffensive = true, overlay)
                ?.use == CandidateUse.NORMAL
            val start = STAGE1_BASE + if (ordinary) lexicon.eligibility.neuralFusionMargin else 0.0
            offer(c.text, start + c.confidence - 0.12 * idx)
        }

        // Merge neural candidates (normalized & filtered through Akshar's lexicon + privacy policies).
        for ((idx, pair) in neuralBeam.withIndex()) {
            val (rawWord, logProb) = pair
            if (!keepNeuralSpelling && logProb < gatePolicy.minNeuralLogProb) continue
            val normalized = DevanagariUnicodeComposer.normalizeDevanagari(rawWord.trim())
            if (normalized.isEmpty()) continue
            val snap = !keepNeuralSpelling && enhancementConfig.enabled && enhancementConfig.enableOrthographicSnap
            val word = if (snap) {
                NikitInspiredEnhancements.canonicalizeOrthography(normalized, lowerQuery, lexicon)
            } else {
                normalized
            }
            if (overlay != null && overlay.isBlocked(word)) continue

            // A neural guess is never an exact reading of the typed letters, so an entry that may
            // only be produced on an exact match (offensive by default, unverified) or never
            // (fragment, misspelling) is dropped. A word the lexicon does not list stays.
            val entry = lexicon.entry(word)
            val use = entry?.let {
                lexicon.eligibilityOf(it, LexiconFeature.TRANSLITERATION, allowPossiblyOffensive, overlay).use
            }
            if (keepNeuralSpelling) {
                // The model is the primary generator: a listed word is dropped only when the lexicon
                // says it is never offered, or when it is possibly offensive and those are blocked.
                if (use == CandidateUse.NEVER) continue
                if (!allowPossiblyOffensive && lexicon.isPossiblyOffensive(word)) continue
            } else if (use != null && use < CandidateUse.PENALIZED) {
                continue
            }
            val lexBonus = when {
                entry == null || use == null -> 0.0
                use <= CandidateUse.PENALIZED -> 0.35 + 0.30 * frequencyNorm(entry.frequency)
                else -> 0.80 + 0.60 * frequencyNorm(entry.frequency)
            }
            val probBonus = exp(logProb.coerceIn(-6.0, 0.0)) * 2.4
            val neuralScore = 2.6 + probBonus + lexBonus - 0.25 * idx
            offer(word, neuralScore)
        }

        // Apply bounded personal boosts on merged Devanagari set.
        if (overlay != null) {
            for (w in scoredDeva.keys.toList()) {
                val personalEntry = overlay.personalWord(w)
                val personalBoost = when {
                    personalEntry == null -> 0.0
                    personalEntry.isExplicit -> 0.80
                    else -> 0.50
                }
                val usage = overlay.wordUsageBoost(w)
                val pref = overlay.romanizedPreferenceBoost(lowerQuery, w)
                val isConfirmedPref = pref > UserLexiconOverlay.ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK
                val cap = if (isConfirmedPref) 1.60 else 1.15
                val totalBoost = (personalBoost + usage + pref).coerceAtMost(cap)
                if (totalBoost > 0.0) scoredDeva[w] = scoredDeva.getValue(w) + totalBoost
            }
        }

        val rankedDeva = scoredDeva.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        val devaSlots = if (maxCandidates <= 1) 1 else maxCandidates - 1
        val topDeva = rankedDeva.take(devaSlots)

        val ordered = ArrayList<Triple<String, Double, Boolean>>(maxCandidates)
        if (englishFirst) {
            val topScore = topDeva.firstOrNull()?.value ?: 0.0
            ordered.add(Triple(verbatimCandidate.text, topScore + 1.0, true))
            for ((w, s) in topDeva) ordered.add(Triple(w, s, false))
        } else {
            for ((w, s) in topDeva) ordered.add(Triple(w, s, false))
            if (maxCandidates >= 2) {
                ordered.add(Triple(verbatimCandidate.text, 0.5, true))
            }
        }

        val finalItems = ordered.take(maxCandidates)
        val confidences = softmax(finalItems.map { it.second })
        var autoCommitAssigned = englishFirst
        return finalItems.mapIndexed { idx, (text, _, verbatim) ->
            val suppressed = overlay?.isCorrectionSuppressed(lowerQuery, text) == true
            val offensive = !allowPossiblyOffensive && lexicon.isPossiblyOffensive(text)
            val autoCommit = !autoCommitAssigned && !verbatim && idx == 0 && !suppressed && !offensive
            if (autoCommit) autoCommitAssigned = true
            TransliterationCandidate(
                text = text,
                confidence = confidences[idx],
                isAutoCommit = autoCommit,
                isVerbatim = verbatim,
            )
        }
    }

    private fun isStaleGeneration(engine: NeuralFallbackEngine, cancelGen: Long): Boolean {
        return cancelGen != 0L && engine.currentGeneration() != cancelGen
    }

    private fun buildCacheKey(
        lowerRaw: String,
        previousNepaliWord: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Boolean,
    ): String {
        val modeTag = if (enhancementConfig.mode == TransliterationMode.NEPALI_ONLY) "N" else "B"
        val offTag = if (allowPossiblyOffensive) "1" else "0"
        val prev = previousNepaliWord.orEmpty()
        return "$modeTag|$offTag|$maxCandidates|$prev|$lowerRaw"
    }

    private fun cacheGet(key: String): List<TransliterationCandidate>? {
        val value = cache.remove(key) ?: return null
        cache[key] = value
        return value
    }

    private companion object {
        /** Start score of a first-stage candidate before the neural fusion margin is added. */
        const val STAGE1_BASE = 1.2
    }

    private fun cachePut(key: String, value: List<TransliterationCandidate>) {
        val cap = gatePolicy.maxCacheEntries.coerceAtLeast(0)
        if (cap == 0) return
        cache.remove(key)
        cache[key] = value
        while (cache.size > cap) {
            val eldest = cache.keys.firstOrNull() ?: break
            cache.remove(eldest)
        }
    }
}

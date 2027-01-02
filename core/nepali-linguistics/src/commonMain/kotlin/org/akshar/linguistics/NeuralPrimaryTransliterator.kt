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

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import org.akshar.linguistics.context.RomanContextRule
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.neural.NeuralPrimaryRanker
import org.akshar.linguistics.neural.NeuralRankingConfig
import org.akshar.linguistics.neural.NeuralRankingInput

/**
 * EXPERIMENTAL, off unless the platform chooses it in place of [HybridTransliterationCoordinator].
 *
 * Romanized typing with the neural model as the main source of candidates. The two calls and their
 * result types are those of [HybridTransliterationCoordinator], so a caller can switch between the two:
 *
 * 1. [stage1Immediate], on the typing thread: the row of the rule engine, at once. This row is also
 *    what the user keeps when the model is absent, fails to load or is overtaken by the next key.
 * 2. [stage2Refine], on the worker thread: the model's candidates and its scores of the rule engine's
 *    candidates, ranked by [NeuralPrimaryRanker].
 *
 * What differs from the older coordinator: the model is asked for every word, not only when the rule
 * engine is unsure, and its candidates lead the ranking. The typed Latin word keeps its place: first
 * when the rule engine recognises intended English (mixed-language typing), last otherwise.
 *
 * Privacy. The model runs on the device and stores nothing. In a private or no-learning session
 * ([isPrivateSession]) the model is still asked, the result memory is neither read nor written, and
 * no overlay data is learned here in any session. In a password field the caller passes
 * `isSensitiveField` and the model is not asked at all. Nothing is logged. The platform calls
 * [endSession] when an input session ends: it drops the result memory and stops work in flight, so
 * that nothing derived from the text of one session is kept for the next. That holds without help
 * from the caller: a request that is still running when the session ends cannot store its row,
 * because the result memory belongs to one session and a row is stored only into the memory of the
 * session in which its request began.
 *
 * Threading: as [HybridTransliterationCoordinator]. [stage2Refine] and [releaseMemory] run on the
 * one worker thread of the model; [stage1Immediate], [cancelPending], [clearCache] and [endSession]
 * may run on another thread at the same time. The rule engine, the lexicon, the user's overlay, the
 * language model and the context rule are only read here, and all of them are safe to read from two
 * threads at once: they hold no state that a reading call changes, apart from tables that are filled
 * on first use, either behind a lock or with values that are the same whichever thread writes them.
 */
@OptIn(ExperimentalAtomicApi::class)
class NeuralPrimaryCoordinator(
    private val lexicon: NepaliCoreLexicon,
    private val englishEngine: EnglishWordEngine? = null,
    private val enhancementConfig: TransliterationEnhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    private val config: NeuralRankingConfig = NeuralRankingConfig.DEFAULT,
    private val neuralEngine: NeuralFallbackEngine? = null,
) {
    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = englishEngine,
        enhancementConfig = enhancementConfig,
    )
    private val ranker = NeuralPrimaryRanker(lexicon, config)

    /**
     * The rows remembered in one input session, with what they were ranked with. Never changed, only
     * replaced as a whole, so the typing thread can read it while the worker thread writes.
     *
     * [session] counts the clearings. A request notes it when it begins and its row is stored only
     * if the number is still the same, in the same atomic step as the store: no row can arrive in
     * the memory after [clearCache] or [endSession] has emptied it.
     *
     * The rows were ranked with [languageModel] and [contextRule]. When a request comes with another
     * language model or context rule (a pack that finished loading, a field that allows no
     * suggestions), the rows are not served and the next store starts an empty memory for the new
     * pair. The two are compared as objects: both are immutable, so the same object ranks the same.
     */
    private class RowMemory(
        val session: Long,
        val languageModel: NepaliTypingLanguageModel?,
        val contextRule: RomanContextRule?,
        val shards: Array<AtomicReference<Map<String, List<TransliterationCandidate>>>> =
            Array(CACHE_SHARDS) { AtomicReference(emptyMap()) },
    ) {
        fun totalSize(): Int {
            var total = 0
            for (shard in shards) total += shard.load().size
            return total
        }
    }

    // Bounded, oldest entry out first per shard. Never touched in a private session or with personal data.
    private val memory = AtomicReference(RowMemory(0L, null, null))

    fun cacheSize(): Int = memory.load().totalSize()

    /** Drops the remembered rows. A request that is running now will not store its row either. */
    fun clearCache() {
        while (true) {
            val before = memory.load()
            if (memory.compareAndSet(before, RowMemory(before.session + 1, null, null))) return
        }
    }

    /** Stops model work in flight and returns the new generation. */
    fun cancelPending(): Long = neuralEngine?.cancelInFlight() ?: 0L

    /**
     * The end of an input session: nothing derived from its text is kept. The model stays loaded.
     *
     * Besides the remembered rows this empties the lexicon's table of word analyses, which holds the
     * candidate words of the session. A request that is still running is told to stop; if it does not
     * notice in time its row is returned to its caller and stored nowhere.
     */
    fun endSession() {
        neuralEngine?.cancelInFlight()
        clearCache()
        lexicon.clearRecognitionCache()
    }

    /** Drops the result memory and the model's weights, when the keyboard has been idle. */
    fun releaseMemory() {
        clearCache()
        neuralEngine?.releaseMemory()
    }

    /**
     * The row of the rule engine, and whether [stage2Refine] should run.
     *
     * @param isSensitiveField a password field: the model is never asked.
     */
    fun stage1Immediate(
        romanizedWord: String,
        previousNepaliWord: String? = null,
        maxCandidates: Int = 5,
        overlay: UserLexiconOverlay? = null,
        allowPossiblyOffensive: Boolean = false,
        isPrivateSession: Boolean = false,
        previousPreviousNepaliWord: String? = null,
        languageModel: NepaliTypingLanguageModel? = null,
        contextRule: RomanContextRule? = null,
        isSensitiveField: Boolean = false,
    ): Stage1Result {
        val token = romanizedWord.trim()
        if (token.isEmpty() || maxCandidates <= 0) {
            return Stage1Result(emptyList(), shouldRunNeural = false, GateSkipReason.TOO_SHORT, servedFromCache = false)
        }
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val lower = RomanWordCase.fold(token)
        if (neuralEngine != null && !isSensitiveField && !isPrivateSession && activeOverlay == null) {
            val hit = cacheGet(
                cacheKey(token, previousNepaliWord, previousPreviousNepaliWord, maxCandidates, allowPossiblyOffensive),
                languageModel,
                contextRule,
            )
            if (hit != null) {
                return Stage1Result(hit, shouldRunNeural = false, GateSkipReason.CACHE_HIT, servedFromCache = true)
            }
        }
        val row = transliterator.transliterate(
            romanizedWord = token,
            previousNepaliWord = previousNepaliWord,
            maxCandidates = maxCandidates,
            overlay = activeOverlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = englishEngine,
            previousPreviousNepaliWord = previousPreviousNepaliWord,
            languageModel = languageModel,
            contextRule = contextRule,
        )
        val skip = skipReason(token, lower, row, activeOverlay, isSensitiveField)
        return Stage1Result(row, shouldRunNeural = skip == null, skipReason = skip, servedFromCache = false)
    }

    /**
     * The neural-primary row. Returns the row of [stage1] unchanged when the model is not to be asked,
     * is absent, gives nothing, or when [cancelGen] is no longer current.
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
        previousPreviousNepaliWord: String? = null,
        languageModel: NepaliTypingLanguageModel? = null,
        contextRule: RomanContextRule? = null,
    ): Stage2Result {
        val engine = neuralEngine
        if (!stage1.shouldRunNeural || engine == null) {
            return Stage2Result(stage1.candidates, neuralExecuted = false, cancelled = false, stage1.servedFromCache)
        }
        // The session this request belongs to. Its row is stored only if this is still the session.
        val session = memory.load().session
        try {
            val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
            val token = romanizedWord.trim()
            val lower = RomanWordCase.fold(token)
            val canCache = !isPrivateSession && activeOverlay == null
            val key = cacheKey(
                token, previousNepaliWord, previousPreviousNepaliWord, maxCandidates, allowPossiblyOffensive,
            )
            if (canCache) {
                val hit = cacheGet(key, languageModel, contextRule)
                if (hit != null) {
                    return Stage2Result(hit, neuralExecuted = false, cancelled = false, servedFromCache = true)
                }
            }
            if (stale(engine, cancelGen)) return cancelled(stage1)
            if (!engine.isLoaded && !engine.ensureLoaded()) return ruleRow(stage1, neuralExecuted = false)
            if (stale(engine, cancelGen)) return cancelled(stage1)

            val query = if (enhancementConfig.enabled && enhancementConfig.enableChatNormalization) {
                NikitInspiredEnhancements.normalizeElongation(lower)
            } else {
                lower
            }
            var deep: List<TransliterationCandidate> = emptyList()
            var toScore: List<String> = emptyList()
            val (beam, rawScores) = engine.beamAndScore(
                roman = query,
                beamSize = config.beamWidth,
                maxResults = config.beamWidth,
                cancelGen = cancelGen,
            ) { foundBeam ->
                // The rule engine once more, deeper than the row on screen: its candidates join the pool.
                deep = if (maxCandidates >= config.ruleDepth + 1) {
                    stage1.candidates
                } else {
                    transliterator.transliterate(
                        romanizedWord = token,
                        previousNepaliWord = previousNepaliWord,
                        maxCandidates = config.ruleDepth + 1,
                        overlay = activeOverlay,
                        allowPossiblyOffensive = allowPossiblyOffensive,
                        englishEngine = englishEngine,
                        previousPreviousNepaliWord = previousPreviousNepaliWord,
                        languageModel = languageModel,
                        contextRule = contextRule,
                    )
                }
                toScore = ranker.candidatesToScore(deep, foundBeam)
                toScore
            }
            if (stale(engine, cancelGen)) return cancelled(stage1)
            if (beam.isEmpty()) return ruleRow(stage1, neuralExecuted = true)

            val ruleScores = HashMap<String, Double>(toScore.size * 2)
            if (toScore.isNotEmpty() && rawScores.size == toScore.size) {
                for (i in toScore.indices) ruleScores[toScore[i]] = rawScores[i]
            }

            val mixed = enhancementConfig.mode == TransliterationMode.BILINGUAL_MIXED
            val englishFirst = mixed && stage1.candidates.firstOrNull()?.isVerbatim == true
            val ranked = ranker.rank(
                NeuralRankingInput(
                    token = token,
                    lowerQuery = query,
                    ruleCandidates = deep,
                    beam = beam,
                    ruleLogProbabilities = ruleScores,
                    maxCandidates = maxCandidates,
                    englishFirst = englishFirst,
                    properNounOnly = englishFirst && onlyProperNounEvidence(token, lower, activeOverlay),
                    overlay = activeOverlay,
                    allowPossiblyOffensive = allowPossiblyOffensive,
                    immediateRow = stage1.candidates,
                    context = if (previousNepaliWord == null) null else { scores ->
                        languageModel?.addContextEvidence(scores, previousNepaliWord, previousPreviousNepaliWord)
                        (contextRule ?: RomanContextRule.DEFAULT).apply(scores, previousNepaliWord, lexicon)
                    },
                    spellingEvidence = languageModel?.let { model -> model::spellingEvidence },
                ),
            )
            if (canCache) cachePut(session, languageModel, contextRule, key, ranked)
            return Stage2Result(ranked, neuralExecuted = true, cancelled = false, servedFromCache = false)
        } finally {
            // The session ended while this request ran: the rule engine and the ranking may have
            // written analyses of its candidate words into the lexicon's table after endSession
            // emptied it. Empty it once more, whichever way the request ends.
            if (memory.load().session != session) lexicon.clearRecognitionCache()
        }
    }

    private fun skipReason(
        token: String,
        lower: String,
        row: List<TransliterationCandidate>,
        overlay: UserLexiconOverlay?,
        isSensitiveField: Boolean,
    ): GateSkipReason? {
        if (neuralEngine == null) return GateSkipReason.NEURAL_DISABLED
        if (isSensitiveField) return GateSkipReason.PRIVACY_OR_SENSITIVE
        if (transliterator.isBypassedToken(token, overlay)) return GateSkipReason.BYPASSED_TOKEN
        if (lower.length < config.minTokenLength) return GateSkipReason.TOO_SHORT
        if (overlay?.expansionFor(token) != null) return GateSkipReason.USER_SHORTCUT_OR_PERSONAL
        val first = row.firstOrNull() ?: return null
        if (first.isVerbatim && enhancementConfig.mode == TransliterationMode.BILINGUAL_MIXED) {
            // Intended English keeps the typed word first. The model is asked all the same, for the
            // Devanagari places behind it, unless that is switched off; then only the experimental
            // handling of a lower-case input that is English only as a proper noun asks it.
            if (config.refineEnglishRows) return null
            val soft = config.softProperNouns && onlyProperNounEvidence(token, lower, overlay)
            if (!soft) return GateSkipReason.INTENTIONAL_ENGLISH
        }
        return null
    }

    /**
     * `true` when the only reason to read [token] as English is a capitalised entry of the English
     * list: typed in lower case, not an English word as typed, not a curated code-switch word, not a
     * Latin word the user saved, and no confirmed choice of the typed form.
     */
    private fun onlyProperNounEvidence(token: String, lower: String, overlay: UserLexiconOverlay?): Boolean {
        val english = englishEngine ?: return false
        if (token != lower) return false
        if (english.isKnownEnglishWord(lower)) return false
        if (!english.isKnownEnglishWord(lower.replaceFirstChar { it.uppercaseChar() })) return false
        if (lower in EnglishCodeSwitchWords.words) return false
        if (overlay == null) return true
        if (overlay.prefersVerbatimRoman(lower)) return false
        val personal = overlay.personalWord(token)
        val savedLatin = personal != null && personal.isExplicit &&
            !DevanagariUnicodeComposer.containsDevanagari(personal.word)
        return !savedLatin
    }

    private fun ruleRow(stage1: Stage1Result, neuralExecuted: Boolean) =
        Stage2Result(stage1.candidates, neuralExecuted = neuralExecuted, cancelled = false, servedFromCache = false)

    private fun cancelled(stage1: Stage1Result) =
        Stage2Result(stage1.candidates, neuralExecuted = false, cancelled = true, servedFromCache = false)

    private fun stale(engine: NeuralFallbackEngine, cancelGen: Long): Boolean =
        cancelGen != 0L && engine.currentGeneration() != cancelGen

    private fun cacheKey(
        token: String,
        previous: String?,
        previousPrevious: String?,
        maxCandidates: Int,
        allowPossiblyOffensive: Boolean,
    ): String {
        val mode = if (enhancementConfig.mode == TransliterationMode.NEPALI_ONLY) "N" else "B"
        val offensive = if (allowPossiblyOffensive) "1" else "0"
        return "$mode|$offensive|$maxCandidates|${previousPrevious.orEmpty()}|${previous.orEmpty()}|$token"
    }

    private fun cacheGet(
        key: String,
        languageModel: NepaliTypingLanguageModel?,
        contextRule: RomanContextRule?,
    ): List<TransliterationCandidate>? {
        val now = memory.load()
        if (now.languageModel !== languageModel || now.contextRule !== contextRule) return null
        return now.shards[shardIndex(key)].load()[key]
    }

    private fun cachePut(
        session: Long,
        languageModel: NepaliTypingLanguageModel?,
        contextRule: RomanContextRule?,
        key: String,
        value: List<TransliterationCandidate>,
    ) {
        val limit = config.maxCacheEntries
        if (limit <= 0) return
        // Ensure the current RowMemory is bound to this (session, languageModel, contextRule) pair.
        var target: RowMemory
        while (true) {
            val before = memory.load()
            if (before.session != session) return
            if (before.languageModel === languageModel && before.contextRule === contextRule) {
                target = before
                break
            }
            val fresh = RowMemory(session, languageModel, contextRule)
            if (memory.compareAndSet(before, fresh)) {
                target = fresh
                break
            }
        }
        val shardLimit = ((limit + CACHE_SHARDS - 1) / CACHE_SHARDS).coerceAtLeast(1)
        val shardRef = target.shards[shardIndex(key)]
        while (true) {
            if (memory.load() !== target) return
            val beforeShard = shardRef.load()
            val updated = LinkedHashMap<String, List<TransliterationCandidate>>(beforeShard.size + 2)
            updated.putAll(beforeShard)
            updated.remove(key)
            updated[key] = value
            while (updated.size > shardLimit) {
                val eldest = updated.keys.firstOrNull() ?: break
                updated.remove(eldest)
            }
            if (shardRef.compareAndSet(beforeShard, updated)) return
        }
    }

    private fun shardIndex(key: String): Int = (key.hashCode() and 0x7FFFFFFF) and (CACHE_SHARDS - 1)

    private companion object {
        const val CACHE_SHARDS = 16
    }
}

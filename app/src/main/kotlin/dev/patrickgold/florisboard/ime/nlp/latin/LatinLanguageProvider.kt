/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

package dev.patrickgold.florisboard.ime.nlp.latin

import android.content.Context
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.appContext
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.SpellingProvider
import dev.patrickgold.florisboard.ime.nlp.SpellingResult
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.nepali.AksharLinguisticsStore
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.florisboard.lib.android.readText
import org.florisboard.lib.kotlin.guardedByLock

/**
 * Offline English (Latin) spelling, word completion, next-word prediction, and conservative
 * autocorrection provider backed by SCOWL-derived dictionaries (`akshar_en_v1.tsv` + `data.json`)
 * via `:core:nepali-linguistics` [org.akshar.linguistics.EnglishWordEngine] and personal dictionary
 * overlay.
 */
class LatinLanguageProvider(private val context: Context) : SpellingProvider, SuggestionProvider {
    companion object {
        // Default user ID used for all subtypes, unless otherwise specified.
        // See `ime/core/Subtype.kt` Line 210 and 211 for the default usage
        const val ProviderId = "org.florisboard.nlp.providers.latin"
    }

    private val prefs by FlorisPreferenceStore
    private val appContext by context.appContext()
    private val editorInstance by context.editorInstance()
    private val keyboardManager by context.keyboardManager()
    private val nlpManager by context.nlpManager()

    private val wordData = guardedByLock { mutableMapOf<String, Int>() }
    private val wordDataSerializer = MapSerializer(String.serializer(), Int.serializer())
    private val glideVocabLock = Any()
    @Volatile
    private var cachedGlideEngine: org.akshar.linguistics.EnglishWordEngine? = null
    @Volatile
    private var cachedGlideOverlayVersion: Long = -1L
    @Volatile
    private var cachedGlideIncludesPersonal: Boolean = false
    @Volatile
    private var cachedGlideVocabulary: Map<String, Double> = emptyMap()

    override val providerId = ProviderId

    override suspend fun create() {
        AksharLinguisticsStore.ensureLoaded(context)
    }

    override suspend fun preload(subtype: Subtype) = withContext(Dispatchers.IO) {
        AksharLinguisticsStore.ensureLoaded(context)
        AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale)
        wordData.withLock { wordData ->
            if (wordData.isEmpty()) {
                runCatching {
                    val rawData = appContext.assets.readText("ime/dict/data.json")
                    val jsonData = Json.decodeFromString(wordDataSerializer, rawData)
                    wordData.putAll(jsonData)
                }
            }
        }
    }

    override suspend fun spell(
        subtype: Subtype,
        word: String,
        precedingWords: List<String>,
        followingWords: List<String>,
        maxSuggestionCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
        canUsePersonalData: Boolean,
    ): SpellingResult {
        if (!AksharInputPolicy.hasWordSuggestions(subtype.primaryLocale.language)) {
            return SpellingResult.validWord()
        }
        AksharLinguisticsStore.ensureLoaded(context)
        val overlay = if (canUsePersonalData) AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale) else null
        val engine = AksharLinguisticsStore.englishEngine
        if (word.isBlank() || engine.isKnownEnglishWord(word) || overlay?.isPersonalWord(word) == true) {
            return SpellingResult.validWord()
        }
        val suggestions = engine.suggest(
            composing = word,
            previousWord = precedingWords.lastOrNull(),
            maxCandidates = maxSuggestionCount.coerceIn(1, 5) + 1,
            allowPossiblyOffensive = allowPossiblyOffensive,
            autocorrectEnabled = false,
            overlay = overlay,
        ).filter { !it.isVerbatim && !it.text.equals(word, ignoreCase = true) }
            .map { it.text }
            .take(maxSuggestionCount.coerceIn(1, 5))
        return if (suggestions.isNotEmpty()) {
            SpellingResult.typo(suggestions.toTypedArray())
        } else {
            SpellingResult.validWord()
        }
    }

    override suspend fun suggest(
        subtype: Subtype,
        content: EditorContent,
        maxCandidateCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
        canUsePersonalData: Boolean,
    ): List<SuggestionCandidate> {
        if (!AksharInputPolicy.hasWordSuggestions(subtype.primaryLocale.language)) {
            return emptyList()
        }
        val keyVariation = keyboardManager.activeState.keyVariation
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        val inputVariation = inputAttributes.variation
        if (AksharInputPolicy.isPasswordField(keyVariation, inputVariation)) {
            return emptyList()
        }
        val allowAutoCommit = AksharInputPolicy.isAutoCommitAllowedForField(
            keyVariation = keyVariation,
            inputVariation = inputVariation,
            inputType = inputAttributes.type,
        )
        AksharLinguisticsStore.ensureLoaded(context)
        val limit = maxCandidateCount.coerceIn(1, 8)
        val raw = content.composingText
        val overlay = if (canUsePersonalData) AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale) else null
        val prevWord = if (raw.isNotBlank()) {
            extractPreviousWord(content.textBeforeSelection, raw)
        } else if (content.textBeforeSelection.endsWith(' ')) {
            extractPreviousWord(content.textBeforeSelection, "")
        } else {
            return emptyList()
        }
        val candidates = AksharLinguisticsStore.englishEngine.suggest(
            composing = raw,
            previousWord = prevWord,
            maxCandidates = limit,
            allowPossiblyOffensive = allowPossiblyOffensive,
            autocorrectEnabled = allowAutoCommit && prefs.correction.autoCorrect.get(),
            overlay = overlay,
        )
        return candidates.map { candidate ->
            WordSuggestionCandidate(
                text = candidate.text,
                secondaryText = null,
                confidence = candidate.confidence.coerceIn(0.0, 1.0),
                isEligibleForAutoCommit = allowAutoCommit && candidate.isAutoCommit,
                isEligibleForUserRemoval = !candidate.isVerbatim,
                sourceProvider = this,
                rawTypedText = raw.takeIf { it.isNotBlank() && !candidate.isVerbatim && !candidate.text.equals(it, ignoreCase = true) },
            )
        }
    }

    override suspend fun notifySuggestionAccepted(
        subtype: Subtype,
        candidate: SuggestionCandidate,
        isAutoCommitted: Boolean,
    ) {
        // Explicit user additions go through Personal Dictionary; no silent background collection.
    }

    override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
        if (!nlpManager.currentPrivacyDecision().canLearn) return
        val rawTyped = (candidate as? WordSuggestionCandidate)?.rawTypedText?.toString()
            ?: candidate.secondaryText?.toString().orEmpty()
        val rejected = candidate.text.toString()
        if (rawTyped.isNotEmpty() && rejected.isNotEmpty()) {
            AksharLinguisticsStore.recordRejection(
                rawTyped = rawTyped,
                rejectedText = rejected,
                isPrivateSession = false,
            )
        }
    }

    override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        if (!nlpManager.currentPrivacyDecision().canLearn) return false
        return AksharLinguisticsStore.blockSuggestion(
            word = candidate.text.toString(),
            isPrivateSession = false,
        )
    }

    override suspend fun getListOfWords(subtype: Subtype, canUsePersonalData: Boolean): List<String> {
        AksharLinguisticsStore.ensureLoaded(context)
        ensureWordDataLoaded()
        return ensureGlideVocabulary(subtype, includePersonalData = canUsePersonalData).keys.toList()
    }

    override suspend fun getFrequencyForWord(
        subtype: Subtype,
        word: String,
        canUsePersonalData: Boolean,
    ): Double {
        val key = word.trim().lowercase()
        if (key.isEmpty()) return 0.05
        return ensureGlideVocabulary(subtype, includePersonalData = canUsePersonalData)[key]
            ?: wordData.withLock { it.getOrDefault(key, 0) / 255.0 }.coerceAtLeast(0.05)
    }

    private suspend fun ensureWordDataLoaded() {
        wordData.withLock { data ->
            if (data.isEmpty()) {
                runCatching {
                    val rawData = appContext.assets.readText("ime/dict/data.json")
                    val jsonData = Json.decodeFromString(wordDataSerializer, rawData)
                    data.putAll(jsonData)
                }
            }
        }
    }

    private suspend fun ensureGlideVocabulary(
        subtype: Subtype,
        includePersonalData: Boolean,
    ): Map<String, Double> {
        val engine = AksharLinguisticsStore.englishEngine
        val snapshot = if (includePersonalData) {
            AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale).snapshot
        } else {
            null
        }
        // Word-list version: changes only when personal words or shortcuts change, not per commit.
        val overlayVersion = snapshot?.vocabularyVersion ?: -1L
        if (cachedGlideEngine === engine &&
            cachedGlideOverlayVersion == overlayVersion &&
            cachedGlideIncludesPersonal == includePersonalData &&
            cachedGlideVocabulary.isNotEmpty()
        ) {
            return cachedGlideVocabulary
        }
        val extraWordData = wordData.withLock { HashMap(it) }
        return synchronized(glideVocabLock) {
            val latestSnapshot = if (includePersonalData) {
                AksharLinguisticsStore.userOverlay.snapshot
            } else {
                null
            }
            val latestVersion = latestSnapshot?.vocabularyVersion ?: -1L
            if (cachedGlideEngine === engine &&
                cachedGlideOverlayVersion == latestVersion &&
                cachedGlideIncludesPersonal == includePersonalData &&
                cachedGlideVocabulary.isNotEmpty()
            ) {
                cachedGlideVocabulary
            } else {
                val vocab = LinkedHashMap<String, Double>(24_000)
                for ((w, weight) in engine.topWords(limit = 20_000)) {
                    vocab[w] = weight
                }
                for ((rawWord, rawFreq) in extraWordData) {
                    val w = rawWord.trim().lowercase()
                    if (w.length !in 2..20 || !w.all { it in 'a'..'z' }) continue
                    val weight = (rawFreq / 255.0).coerceIn(0.05, 1.0)
                    val existing = vocab[w]
                    if (existing == null || weight > existing) {
                        vocab[w] = weight
                    }
                }
                if (latestSnapshot != null) {
                    for (pw in latestSnapshot.personalWords) {
                        val w = pw.word.trim().lowercase()
                        if (w.length !in 2..20 || !w.all { it in 'a'..'z' }) continue
                        val weight = (pw.frequency.coerceIn(1, 1000) / 1000.0).coerceIn(0.55, 1.0)
                        val existing = vocab[w]
                        if (existing == null || weight > existing) {
                            vocab[w] = weight
                        }
                    }
                }
                cachedGlideEngine = engine
                cachedGlideOverlayVersion = latestVersion
                cachedGlideIncludesPersonal = includePersonalData
                cachedGlideVocabulary = vocab
                vocab
            }
        }
    }

    override suspend fun destroy() {
        // Shared process-wide structures require no per-provider teardown
    }

    private fun extractPreviousWord(textBeforeSelection: String, currentComposing: String): String? {
        val prefix = textBeforeSelection.removeSuffix(currentComposing).trimEnd()
        if (prefix.isEmpty()) return null
        val lastBreak = prefix.lastIndexOfAny(charArrayOf(' ', '\n', '\t', '.', ',', '?', '!', '।'))
        val token = if (lastBreak >= 0) prefix.substring(lastBreak + 1) else prefix
        return token.takeIf { it.isNotBlank() }
    }
}

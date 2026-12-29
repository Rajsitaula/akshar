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

package dev.patrickgold.florisboard.ime.nlp.nepali

import android.content.Context
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.BreakIteratorGroup
import dev.patrickgold.florisboard.ime.nlp.AksharLanguageModels
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import dev.patrickgold.florisboard.ime.nlp.SpellingProvider
import dev.patrickgold.florisboard.ime.nlp.SpellingResult
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralLifecycleListener
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralPrimaryRows
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralTransliteration
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralWordPolicy
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.TransliterationDiagnostics
import dev.patrickgold.florisboard.ime.smartbar.AksharCandidatePresentation
import dev.patrickgold.florisboard.ime.text.gestures.AksharSwipeTypingPolicy
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliTypingContext
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.Stage1Result
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.numbers.NepaliNumberEngine

/**
 * What Romanized typing offers for one request: the row that is ready at once, and, when the
 * neural transliteration model may still improve that row, the step that waits for the model.
 *
 * @property first the rule-based row, or the merged row when the model's answer was remembered.
 * @property refine waits for the model and returns the merged row; `null` from it means "keep
 *   [first]" (the request went stale, the model is not available, or it had nothing to add).
 */
class StagedSuggestions(
    val first: List<SuggestionCandidate>,
    val refine: (suspend () -> List<SuggestionCandidate>?)?,
)

/**
 * Offline Romanized Nepali transliteration and suggestion provider powered by the
 * shared Kotlin Multiplatform `:core:nepali-linguistics` engine, backed by the shared
 * Nepali lexicon (size, sources and licences: `docs/LEXICON_PROVENANCE.md`), 58,000-word English SCOWL
 * dictionary for natural bilingual code-switching, and the user's personal dictionary overlay.
 *
 * Always forces the suggestion strip active ([forcesSuggestionOn] = true) so Latin
 * Romanized keystrokes are transliterated into Devanagari candidates in real time,
 * while preserving verbatim Latin/English tokens for mixed-language typing.
 */
class NepaliRomanizedProvider(
    private val context: Context,
) : SpellingProvider, SuggestionProvider {
    companion object {
        const val ProviderId = "org.akshar.nlp.providers.nepali.romanized"

        /** Longest row [suggest] builds, and the row length used when a neural answer is merged. */
        private const val SUGGESTION_ROW_LIMIT = 8

        /**
         * Pure helper applying Romanized preference learning for an accepted candidate.
         *
         * - Explicit taps (`isAutoCommitted == false`) record a preference for
         *   `(rawInput, chosenText, isVerbatim)`. Verbatim Latin candidates have `rawTypedText == null`
         *   and `isEligibleForUserRemoval == false`, so their raw input is the candidate text itself.
         * - Auto-commits (`isAutoCommitted == true`) never create or increment a preference; they
         *   only refresh the last-used epoch day of an already-active preference.
         * - Next-word predictions, bypassed tokens (URLs/emails/digits), and text-expansion shortcuts
         *   never record Romanized preferences.
         */
        internal fun recordRomanizedPreferenceForAccepted(
            candidate: SuggestionCandidate,
            accepted: String,
            isAutoCommitted: Boolean,
            overlay: UserLexiconOverlay,
            transliterator: RomanizedNepaliTransliterator,
            epochDay: Long,
        ) {
            val wordCandidate = candidate as? WordSuggestionCandidate ?: return
            val rawTyped = wordCandidate.rawTypedText?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val rawInput: String
            val isVerbatim: Boolean
            if (rawTyped != null) {
                if (transliterator.isBypassedToken(rawTyped)) return
                if (overlay.expansionFor(rawTyped) == accepted) return
                rawInput = transliterator.learningInputOf(rawTyped, overlay)
                isVerbatim = false
            } else if (!wordCandidate.isEligibleForUserRemoval && !transliterator.isBypassedToken(accepted)) {
                rawInput = transliterator.learningInputOf(accepted, overlay)
                isVerbatim = true
            } else {
                return
            }
            if (isAutoCommitted) {
                overlay.refreshRomanizedPreferenceRecency(
                    romanInput = rawInput,
                    targetWord = accepted,
                    epochDay = epochDay,
                    isPrivateSession = false,
                )
            } else {
                overlay.recordRomanizedPreference(
                    romanInput = rawInput,
                    targetWord = accepted,
                    isVerbatim = isVerbatim,
                    epochDay = epochDay,
                    isPrivateSession = false,
                )
            }
        }

        /**
         * Pure helper recording both correction rejection and Romanized preference rejection when a
         * candidate is reverted by the user. With a [transliterator] all case variants of a word the
         * engine knows share one record, as they do for accepted candidates.
         */
        internal fun recordRejectionForReverted(
            candidate: SuggestionCandidate,
            overlay: UserLexiconOverlay,
            epochDay: Long,
            transliterator: RomanizedNepaliTransliterator? = null,
        ) {
            val typed = (candidate as? WordSuggestionCandidate)?.rawTypedText?.toString()?.trim()
                ?: candidate.secondaryText?.toString()?.trim().orEmpty()
            val rawTyped = transliterator?.learningInputOf(typed, overlay) ?: typed
            val rejected = candidate.text.toString().trim()
            if (rawTyped.isNotEmpty() && rejected.isNotEmpty() &&
                PersonalizationPrivacyGate.isRecordableText(rawTyped) &&
                PersonalizationPrivacyGate.isRecordableText(rejected)
            ) {
                overlay.recordRejection(
                    rawTyped = rawTyped,
                    rejectedText = rejected,
                    isPrivateSession = false,
                )
            }
            val prefRaw = rawTyped.ifEmpty {
                if (!candidate.isEligibleForUserRemoval) rejected else ""
            }
            if (prefRaw.isNotEmpty() && rejected.isNotEmpty()) {
                overlay.recordRomanizedPreferenceRejection(
                    romanInput = prefRaw,
                    rejectedTarget = rejected,
                    epochDay = epochDay,
                    isPrivateSession = false,
                )
            }
        }
    }

    private val editorInstance by context.editorInstance()
    private val keyboardManager by context.keyboardManager()
    private val nlpManager by context.nlpManager()
    private val prefs by FlorisPreferenceStore
    @Volatile
    private var lastContextWordForLearn: String? = null
    /**
     * The row length of the last [suggestStaged] call. The ranker remembers a row under its length,
     * so [resolveAutoCommitCandidateSync] asks with the same one to find the row that was shown.
     */
    @Volatile
    private var neuralRowLimit: Int = SUGGESTION_ROW_LIMIT
    private val glideVocabLock = Any()
    @Volatile
    private var cachedGlideLexicon: NepaliCoreLexicon? = null
    @Volatile
    private var cachedGlideEnglish: org.akshar.linguistics.EnglishWordEngine? = null
    @Volatile
    private var cachedGlideOverlayVersion: Long = -1L
    @Volatile
    private var cachedGlideIncludesPersonal: Boolean = false
    @Volatile
    private var cachedGlideVocabulary: Map<String, Double> = emptyMap()

    override val providerId: String = ProviderId
    override val forcesSuggestionOn: Boolean get() = true

    override suspend fun create() {
        AksharLinguisticsStore.ensureLoaded(context)
    }

    override suspend fun preload(subtype: Subtype) {
        AksharLinguisticsStore.ensureLoaded(context)
        AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale)
        if (prefs.glide.enabled.get()) {
            ensureGlideVocabulary(includePersonalData = false)
        }
        if (prefs.suggestion.neuralTransliteration.get()) {
            // Returns at once: the model is loaded and run once on its own thread, so that the
            // first typed word does not wait for it. Nothing here may stop the keyboard from
            // starting: a failure leaves the model unloaded and typing goes on with the rule engine.
            try {
                val appContext = context.applicationContext ?: context
                NeuralTransliteration.lifecycleListener = NeuralLifecycleListener { event, detail, millis ->
                    TransliterationDiagnostics.recordModelEvent(appContext, event, detail, millis)
                }
                TransliterationDiagnostics.enabled = prefs.devtools.transliterationDiagnostics.get()
                NeuralTransliteration.controller(context).warmUp()
            } catch (_: Exception) {
                // See above.
            }
        }
    }

    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            synchronized(glideVocabLock) {
                cachedGlideVocabulary = emptyMap()
                cachedGlideLexicon = null
                cachedGlideEnglish = null
                cachedGlideOverlayVersion = -1L
            }
        }
    }

    override suspend fun destroy() {
        // Shared process-wide structures require no per-provider teardown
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
        AksharLinguisticsStore.ensureLoaded(context)
        val overlay = if (canUsePersonalData) AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale) else null
        if (AksharLinguisticsStore.nepaliAutocorrect.isValidWord(word, overlay) ||
            AksharLinguisticsStore.englishEngine.isKnownEnglishWord(word)
        ) {
            return SpellingResult.validWord()
        }
        val suggestions = AksharLinguisticsStore.nepaliAutocorrect.corrections(
            typed = word,
            maxCandidates = maxSuggestionCount.coerceIn(1, 5),
            allowPossiblyOffensive = allowPossiblyOffensive,
            overlay = overlay,
        ).map { it.word }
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
    ): List<SuggestionCandidate> = suggestStaged(
        subtype = subtype,
        content = content,
        maxCandidateCount = maxCandidateCount,
        allowPossiblyOffensive = allowPossiblyOffensive,
        isPrivateSession = isPrivateSession,
        canUsePersonalData = canUsePersonalData,
        neuralToken = 0L,
    ).first

    /**
     * [suggest] in two steps. The rule-based row is returned at once and is complete on its own.
     * When neural transliteration is on and the typed word is one the model reads, the result also
     * carries a step that waits for the model on the model's own thread and returns the merged row.
     *
     * The model is never asked in a password, e-mail or non-text field (those return no row at
     * all), for a number, an address, a shortcut or any token with a character outside `a` to `z`.
     * In a private session the model may still be asked, but its answer is neither remembered nor
     * looked up, and nothing is written to the diagnostics.
     *
     * @param neuralToken from `NeuralTransliteration.newRequest`, taken by the caller in typing
     *   order; `0` asks for no waiting step.
     */
    suspend fun suggestStaged(
        subtype: Subtype,
        content: EditorContent,
        maxCandidateCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
        canUsePersonalData: Boolean,
        neuralToken: Long,
    ): StagedSuggestions {
        val keyVariation = keyboardManager.activeState.keyVariation
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        val inputType = inputAttributes.type
        val inputVariation = inputAttributes.variation
        if (AksharInputPolicy.isNonTextField(inputType) ||
            AksharInputPolicy.isPasswordField(keyVariation, inputVariation) ||
            AksharInputPolicy.isEmailField(keyVariation, inputVariation)
        ) {
            return StagedSuggestions(emptyList(), null)
        }
        val allowAutoCommit = AksharInputPolicy.isAutoCommitAllowedForField(
            keyVariation = keyVariation,
            inputVariation = inputVariation,
            inputType = inputType,
        )
        AksharLinguisticsStore.ensureLoaded(context)
        // Optional word language model: looked for once, off the typing path; null until it is
        // loaded, when no pack is installed, and in every field that takes no suggestions.
        AksharLanguageModels.ensureLoadedInBackground(context)
        val languageModel = AksharLanguageModels.typingModelFor(keyVariation, inputVariation, inputType)
        val limit = maxCandidateCount.coerceIn(1, SUGGESTION_ROW_LIMIT)
        val raw = content.composingText
        val overlay = if (canUsePersonalData) AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale) else null
        if (raw.isBlank()) {
            val textBefore = content.textBeforeSelection
            if (!textBefore.endsWith(' ')) return StagedSuggestions(emptyList(), null)
            val (prevWord, prevPrevWord) = extractPreviousTwoWords(textBefore, "")
            lastContextWordForLearn = if (isPrivateSession) null else prevWord
            if (prevWord == null) return StagedSuggestions(emptyList(), null)
            val nextWords = AksharLinguisticsStore.nepaliPredictor.predictNextWords(
                previousNepaliWord = prevWord,
                maxCandidates = limit,
                overlay = overlay,
                allowPossiblyOffensive = allowPossiblyOffensive,
                previousPreviousNepaliWord = prevPrevWord,
                languageModel = languageModel,
            )
            val predictions = nextWords.map { candidate ->
                WordSuggestionCandidate(
                    text = candidate.text,
                    secondaryText = null,
                    confidence = candidate.confidence.coerceIn(0.0, 1.0),
                    isEligibleForAutoCommit = false,
                    isEligibleForUserRemoval = !candidate.isVerbatim,
                    sourceProvider = this,
                )
            }
            return StagedSuggestions(predictions, null)
        }
        val (prevWord, prevPrevWord) = extractPreviousTwoWords(content.textBeforeSelection, raw)
        lastContextWordForLearn = if (isPrivateSession) null else prevWord
        val neural = neuralRankerOrNull()
        // A failure anywhere in the ranker's first stage is reported to the controller and answered
        // with `null`: this word is then typed with the rule engine, exactly as with the setting off.
        val ranked = neural?.controller?.guarded<StagedSuggestions>("stage-1") {
            TransliterationDiagnostics.enabled = prefs.devtools.transliterationDiagnostics.get()
            neuralRowLimit = limit
            // Stage 1 on this thread: the rule row, or the row the ranker remembers for this word. A
            // password field never comes this far (no row at all, above), so the model is never asked there.
            val stage1 = neural.coordinator.stage1Immediate(
                romanizedWord = raw,
                previousNepaliWord = prevWord,
                maxCandidates = limit,
                overlay = overlay,
                allowPossiblyOffensive = allowPossiblyOffensive,
                isPrivateSession = isPrivateSession,
                previousPreviousNepaliWord = prevPrevWord,
                languageModel = languageModel,
                isSensitiveField = false,
            )
            val first = toRow(stage1.candidates, raw, allowAutoCommit, limit)
            val query = raw.trim().lowercase()
            if (stage1.servedFromCache) {
                TransliterationDiagnostics.recordWord(
                    context, isPrivateSession, raw, query, emptyList(), emptyList(), stage1.candidates,
                    outcome = "remembered", waitMillis = 0.0, inferenceMillis = 0.0, servedFromCache = true,
                    ranker = neural.rankerName,
                )
                StagedSuggestions(first, null)
            } else if (
                !stage1.shouldRunNeural || neuralToken == 0L || !NeuralWordPolicy.isModelInput(query)
            ) {
                StagedSuggestions(first, null)
            } else {
                StagedSuggestions(first) {
                    neuralRefinedRow(
                        neural, stage1, raw, query, prevWord, prevPrevWord, limit, overlay, allowPossiblyOffensive,
                        isPrivateSession, neuralToken, languageModel, allowAutoCommit,
                    )
                }
            }
        }
        if (ranked != null) return ranked
        // Neural transliteration off, given up for this process, or failed for this word: the rule
        // engine alone.
        val candidates = AksharLinguisticsStore.romanizedTransliterator.transliterate(
            romanizedWord = raw,
            previousNepaliWord = prevWord,
            maxCandidates = limit,
            overlay = overlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = AksharLinguisticsStore.englishEngine,
            previousPreviousNepaliWord = prevPrevWord,
            languageModel = languageModel,
        )
        return StagedSuggestions(toRow(candidates, raw, allowAutoCommit, limit), null)
    }

    /**
     * Stage 2 of the ranker for the row of [stage1] that is on screen: the model's spellings and its
     * scores of the rule engine's candidates, ranked on the model's own thread. `null` keeps the
     * shown row, and that is the answer to every failure: of the model (caught on its thread), of
     * the ranker or of anything here (caught by `guarded`).
     */
    private suspend fun neuralRefinedRow(
        neural: NeuralPrimaryRows,
        stage1: Stage1Result,
        raw: String,
        query: String,
        prevWord: String?,
        prevPrevWord: String?,
        limit: Int,
        overlay: UserLexiconOverlay?,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
        neuralToken: Long,
        languageModel: NepaliTypingLanguageModel?,
        allowAutoCommit: Boolean,
    ): List<SuggestionCandidate>? = neural.controller.guarded("stage-2") {
        val answer = neural.controller.refine(neuralToken, mayRecord = !isPrivateSession) {
            neural.coordinator.stage2Refine(
                romanizedWord = raw,
                stage1 = stage1,
                previousNepaliWord = prevWord,
                maxCandidates = limit,
                overlay = overlay,
                allowPossiblyOffensive = allowPossiblyOffensive,
                isPrivateSession = isPrivateSession,
                cancelGen = neuralToken,
                previousPreviousNepaliWord = prevPrevWord,
                languageModel = languageModel,
            )
        }
        val refined = answer.value
        val verdict = neural.verdict(stage1, refined)
        if (refined == null || verdict == NeuralPrimaryRows.RowVerdict.KEEP) {
            null
        } else {
            // A row that would move a typed English word out of the first cell is recorded and
            // not shown: the first cell of such a row never changes under the finger.
            val shown = verdict == NeuralPrimaryRows.RowVerdict.REPLACE
            TransliterationDiagnostics.recordWord(
                context, isPrivateSession, raw, query, stage1.candidates, answer.beam, refined.candidates,
                outcome = if (shown) "ranked" else "refused-first-cell",
                waitMillis = answer.waitMillis, inferenceMillis = answer.modelMillis,
                servedFromCache = refined.servedFromCache, ranker = neural.rankerName,
            )
            if (shown) toRow(refined.candidates, raw, allowAutoCommit, limit) else null
        }
    }

    /**
     * The neural-primary ranker, or `null` when Romanized typing is the rule engine alone: neural
     * transliteration is switched off, or the model was given up for this process (no runtime for
     * this device, a missing or altered model file, repeated failures).
     */
    private fun neuralRankerOrNull(): NeuralPrimaryRows? {
        if (!prefs.suggestion.neuralTransliteration.get()) return null
        val controller = try {
            NeuralTransliteration.controller(context)
        } catch (_: Exception) {
            return null
        }
        if (!controller.isUsable) return null
        return controller.guarded("ranker") {
            AksharLinguisticsStore.neuralPrimary(controller, prefs.devtools.neuralSoftProperNouns.get())
        }
    }

    private fun toRow(
        candidates: List<TransliterationCandidate>,
        raw: String,
        allowAutoCommit: Boolean,
        limit: Int,
    ): List<SuggestionCandidate> {
        val row = candidates.map { candidate ->
            WordSuggestionCandidate(
                text = candidate.text,
                secondaryText = AksharCandidatePresentation.romanizedSecondaryText(
                    candidateText = candidate.text,
                    rawTyped = raw,
                    isVerbatim = candidate.isVerbatim,
                ),
                confidence = candidate.confidence.coerceIn(0.0, 1.0),
                isEligibleForAutoCommit = allowAutoCommit && candidate.isAutoCommit,
                isEligibleForUserRemoval = !candidate.isVerbatim,
                sourceProvider = this,
                rawTypedText = raw.takeIf { it.isNotBlank() && !candidate.isVerbatim },
            )
        }
        // By setting: a number typed with the Latin number row is also offered in Devanagari digits. The
        // typed digits stay first and are what Space commits; the offer is never auto-committed or learned.
        val devanagari = if (prefs.suggestion.devanagariDigitCandidate.get()) {
            NepaliNumberEngine.devanagariDigits(raw)
        } else {
            null
        }
        if (devanagari == null || row.isEmpty() || row.size >= limit) return row
        return row + WordSuggestionCandidate(
            text = devanagari,
            secondaryText = null,
            confidence = 0.0,
            isEligibleForAutoCommit = false,
            isEligibleForUserRemoval = false,
            sourceProvider = this,
        )
    }

    /**
     * Synchronously resolves the top auto-commit transliteration candidate for [content] when
     * Space/Enter/punctuation arrives before an asynchronous [suggest] pass completes (such as
     * rapid physical-keyboard typing). Uses only already-loaded in-memory [AksharLinguisticsStore]
     * state and performs zero disk or database I/O.
     */
    fun resolveAutoCommitCandidateSync(
        content: EditorContent,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
        canUsePersonalData: Boolean = !isPrivateSession,
    ): SuggestionCandidate? {
        val keyVariation = keyboardManager.activeState.keyVariation
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        if (!AksharInputPolicy.isAutoCommitAllowedForField(
                keyVariation = keyVariation,
                inputVariation = inputAttributes.variation,
                inputType = inputAttributes.type,
            )
        ) {
            return null
        }
        val raw = content.composingText
        if (raw.isBlank()) return null
        val (prevWord, prevPrevWord) = extractPreviousTwoWords(content.textBeforeSelection, raw)
        lastContextWordForLearn = if (isPrivateSession) null else prevWord
        val overlay = if (canUsePersonalData) AksharLinguisticsStore.userOverlay else null
        val typingModel = AksharLanguageModels.typingModelFor(
            keyVariation = keyVariation,
            inputVariation = inputAttributes.variation,
            inputType = inputAttributes.type,
        )
        val neural = neuralRankerOrNull()
        // The row suggest() shows for this word at once: the row the ranker remembers for it, or the
        // rule row. The model itself is never run here: this path must answer at once. If the ranker
        // fails, the rule engine answers, as with the setting off.
        val ranked = neural?.controller?.guarded("auto-commit") {
            neural.coordinator.stage1Immediate(
                romanizedWord = raw,
                previousNepaliWord = prevWord,
                maxCandidates = neuralRowLimit,
                overlay = overlay,
                allowPossiblyOffensive = allowPossiblyOffensive,
                isPrivateSession = isPrivateSession,
                previousPreviousNepaliWord = prevPrevWord,
                languageModel = typingModel,
                isSensitiveField = false,
            ).candidates
        } ?: AksharLinguisticsStore.romanizedTransliterator.transliterate(
            romanizedWord = raw,
            previousNepaliWord = prevWord,
            maxCandidates = 4,
            overlay = overlay,
            allowPossiblyOffensive = allowPossiblyOffensive,
            englishEngine = AksharLinguisticsStore.englishEngine,
            previousPreviousNepaliWord = prevPrevWord,
            // The same model as in suggest(), so that Space commits the candidate that is shown.
            languageModel = typingModel,
        )
        val autoCandidate = ranked.firstOrNull { it.isAutoCommit } ?: return null
        return WordSuggestionCandidate(
            text = autoCandidate.text,
            secondaryText = AksharCandidatePresentation.romanizedSecondaryText(
                candidateText = autoCandidate.text,
                rawTyped = raw,
                isVerbatim = autoCandidate.isVerbatim,
            ),
            confidence = autoCandidate.confidence.coerceIn(0.0, 1.0),
            isEligibleForAutoCommit = true,
            isEligibleForUserRemoval = !autoCandidate.isVerbatim,
            sourceProvider = this,
            rawTypedText = raw.takeIf { it.isNotBlank() && !autoCandidate.isVerbatim },
        )
    }

    override fun determineLocalComposing(
        subtype: Subtype,
        textBeforeSelection: CharSequence,
        breakIterators: BreakIteratorGroup,
        localLastCommitPosition: Int,
    ): EditorRange {
        val end = textBeforeSelection.length
        if (end == 0) return EditorRange.Unspecified
        val floor = localLastCommitPosition.coerceIn(0, end)
        var start = end
        while (start > floor) {
            val ch = textBeforeSelection[start - 1]
            if (AksharInputPolicy.isRomanizedTokenChar(ch)) {
                start--
            } else {
                break
            }
        }
        return if (start < end) EditorRange(start, end) else EditorRange.Unspecified
    }

    override suspend fun notifySuggestionAccepted(
        subtype: Subtype,
        candidate: SuggestionCandidate,
        isAutoCommitted: Boolean,
    ) {
        if (!nlpManager.currentPrivacyDecision().canLearn) return
        val accepted = candidate.text.toString().trim()
        if (accepted.isEmpty()) return
        AksharLinguisticsStore.recordCommittedWord(
            word = accepted,
            isPrivateSession = false,
        )
        val prev = lastContextWordForLearn
        if (prev != null && prev != accepted) {
            AksharLinguisticsStore.recordCommittedBigram(
                previousWord = prev,
                nextWord = accepted,
                isPrivateSession = false,
            )
        }
        recordRomanizedPreferenceForAccepted(
            candidate = candidate,
            accepted = accepted,
            isAutoCommitted = isAutoCommitted,
            overlay = AksharLinguisticsStore.userOverlay,
            transliterator = AksharLinguisticsStore.romanizedTransliterator,
            epochDay = AksharLinguisticsStore.currentEpochDay(),
        )
        // Opt-in diagnostics: which candidate was taken for a typed word. This point is reached only
        // where the keyboard may learn, so never in a password, incognito or no-learning field.
        val typed = (candidate as? WordSuggestionCandidate)?.rawTypedText?.toString()?.trim()
        if (!typed.isNullOrEmpty()) {
            TransliterationDiagnostics.recordCommit(
                context, isPrivateSession = false, typed = typed, chosen = accepted, auto = isAutoCommitted,
            )
        }
    }

    override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
        if (!nlpManager.currentPrivacyDecision().canLearn) return
        recordRejectionForReverted(
            candidate = candidate,
            overlay = AksharLinguisticsStore.userOverlay,
            epochDay = AksharLinguisticsStore.currentEpochDay(),
            transliterator = AksharLinguisticsStore.romanizedTransliterator,
        )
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
        if (canUsePersonalData) {
            AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale)
        }
        return ensureGlideVocabulary(includePersonalData = canUsePersonalData).keys.toList()
    }

    override suspend fun getFrequencyForWord(
        subtype: Subtype,
        word: String,
        canUsePersonalData: Boolean,
    ): Double {
        return ensureGlideVocabulary(includePersonalData = canUsePersonalData)[word.lowercase()] ?: 0.05
    }

    private fun ensureGlideVocabulary(includePersonalData: Boolean): Map<String, Double> {
        val currentLexicon = AksharLinguisticsStore.nepaliLexicon
        val currentEnglish = AksharLinguisticsStore.englishEngine
        val overlay = if (includePersonalData) AksharLinguisticsStore.userOverlay else null
        // Word-list version: changes only when personal words or shortcuts change, not per commit.
        val overlayVersion = overlay?.snapshot?.vocabularyVersion ?: -1L
        if (cachedGlideLexicon === currentLexicon &&
            cachedGlideEnglish === currentEnglish &&
            cachedGlideOverlayVersion == overlayVersion &&
            cachedGlideIncludesPersonal == includePersonalData &&
            cachedGlideVocabulary.isNotEmpty()
        ) {
            return cachedGlideVocabulary
        }
        return synchronized(glideVocabLock) {
            val latestLexicon = AksharLinguisticsStore.nepaliLexicon
            val latestEnglish = AksharLinguisticsStore.englishEngine
            val latestVersion = overlay?.snapshot?.vocabularyVersion ?: -1L
            if (cachedGlideLexicon === latestLexicon &&
                cachedGlideEnglish === latestEnglish &&
                cachedGlideOverlayVersion == latestVersion &&
                cachedGlideIncludesPersonal == includePersonalData &&
                cachedGlideVocabulary.isNotEmpty()
            ) {
                cachedGlideVocabulary
            } else {
                val built = AksharSwipeTypingPolicy.buildRomanizedGlideVocabulary(
                    lexicon = latestLexicon,
                    englishEngine = latestEnglish,
                    overlay = if (includePersonalData) overlay else null,
                )
                cachedGlideLexicon = latestLexicon
                cachedGlideEnglish = latestEnglish
                cachedGlideOverlayVersion = latestVersion
                cachedGlideIncludesPersonal = includePersonalData
                cachedGlideVocabulary = built
                built
            }
        }
    }

    private fun extractPreviousTwoWords(
        textBeforeSelection: String,
        currentComposing: String,
    ): Pair<String?, String?> = NepaliTypingContext.previousTwoWords(textBeforeSelection, currentComposing)
}

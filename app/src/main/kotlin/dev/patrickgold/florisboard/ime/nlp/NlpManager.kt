/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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

package dev.patrickgold.florisboard.ime.nlp

import android.content.Context
import android.util.LruCache
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.media.emoji.EmojiSuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.latin.LatinLanguageProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.AksharLinguisticsStore
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliDevanagariProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.RomanizedWordBoundary
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralRowCounts
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralRowGuard
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralTransliteration
import dev.patrickgold.florisboard.ime.smartphrase.AutoCommitRowLookup
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhrase
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseResult
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestions
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestionsRow
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseUndoTracker
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.ime.utilities.currentLocalEpochDay
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.lib.util.NetworkUtils
import dev.patrickgold.florisboard.smartPhraseStore
import dev.patrickgold.florisboard.subtypeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.florisboard.lib.kotlin.collectIn
import org.florisboard.lib.kotlin.collectLatestIn
import java.util.concurrent.atomic.AtomicBoolean

private const val BLANK_STR_PATTERN = "^\\s*$"
private const val NEURAL_STAGE2_DEBOUNCE_MS = 45L

class NlpManager(context: Context) {
    private val blankStrRegex = Regex(BLANK_STR_PATTERN)

    private val prefs by FlorisPreferenceStore
    private val appContext: Context = context.applicationContext ?: context
    private val clipboardManager by context.clipboardManager()
    private val editorInstance by context.editorInstance()
    private val keyboardManager by context.keyboardManager()
    private val smartPhraseStore by context.smartPhraseStore()
    private val subtypeManager by context.subtypeManager()

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** The newest suggestion job: the end of an input session waits for it to empty a table again. */
    @Volatile
    private var lastSuggestionJob: Job? = null
    private val clipboardSuggestionProvider = ClipboardSuggestionProvider(context)
    private val emojiSuggestionProvider = EmojiSuggestionProvider(context)
    private val nepaliRomanizedProvider = NepaliRomanizedProvider(context)
    // Immutable registry of NLP providers — lookups are lock-free so preload() never blocks
    // UI-thread keystrokes (determineLocalComposing / forcesSuggestionOn).
    private val providers: Map<String, ProviderInstanceWrapper> = mapOf(
        LatinLanguageProvider.ProviderId to ProviderInstanceWrapper(LatinLanguageProvider(context)),
        NepaliRomanizedProvider.ProviderId to ProviderInstanceWrapper(nepaliRomanizedProvider),
        NepaliDevanagariProvider.ProviderId to ProviderInstanceWrapper(NepaliDevanagariProvider(context)),
    )

    /** The newest row with the text it was built for. Space uses it only for exactly that text. */
    private val rowStore = SuggestionRowStore()

    /**
     * Decides whether a late answer of the neural transliteration model may still replace the row.
     * It may not after newer input, after the word was committed or cleared, and after a candidate
     * was picked.
     */
    private val neuralRowGuard = NeuralRowGuard()

    private val _activeCandidatesFlow = MutableStateFlow(listOf<SuggestionCandidate>())
    val activeCandidatesFlow = _activeCandidatesFlow.asStateFlow()
    inline var activeCandidates
        get() = activeCandidatesFlow.value
        private set(v) {
            _activeCandidatesFlow.value = v
        }

    private val smartPhraseUndoTracker = SmartPhraseUndoTracker()
    @Volatile
    private var smartPhraseUndoJob: Job? = null
    private val _pendingDeletedSmartPhraseFlow = MutableStateFlow<SmartPhrase?>(null)
    val pendingDeletedSmartPhraseFlow = _pendingDeletedSmartPhraseFlow.asStateFlow()
    private val _smartPhraseRowEventVersion = MutableStateFlow(0L)
    val smartPhraseRowEventVersion = _smartPhraseRowEventVersion.asStateFlow()

    val debugOverlaySuggestionsInfos = LruCache<Long, Pair<String, SpellingResult>>(10)
    var debugOverlayVersion = MutableStateFlow(0)

    init {
        clipboardManager.primaryClipFlow.collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.suggestion.enabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.clipboard.suggestionEnabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.emoji.suggestionEnabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        NeuralTransliteration.rowCounts = {
            NeuralRowCounts(neuralRowGuard.replacedCount(), neuralRowGuard.droppedCount())
        }
        prefs.suggestion.neuralTransliteration.asFlow().collectLatestIn(scope) { isOn ->
            // Switched off: the model's memory goes back at once.
            if (!isOn) NeuralTransliteration.switchedOff(appContext)
        }
        subtypeManager.activeSubtypeFlow.collectLatestIn(scope) { subtype ->
            revertedWord.onTextEdited()
            dismissSmartPhraseUndo()
            clearSuggestions()
            preload(subtype)
        }
        smartPhraseStore.index.drop(1).collectIn(scope) {
            refreshSmartPhraseInRow()
        }
    }

    /**
     * Gets the punctuation rule from the currently active subtype and returns it. Falls back to a default one if the
     * subtype does not exist or defines an invalid punctuation rule.
     *
     * @return The punctuation rule or a fallback.
     */
    fun getActivePunctuationRule(): PunctuationRule {
        return getPunctuationRule(subtypeManager.activeSubtype)
    }

    /**
     * Gets the punctuation rule from the given subtype and returns it. Falls back to a default one if the subtype does
     * not exist or defines an invalid punctuation rule.
     *
     * @return The punctuation rule or a fallback.
     */
    fun getPunctuationRule(subtype: Subtype): PunctuationRule {
        return keyboardManager.resources.punctuationRules.value[subtype.punctuationRule] ?: PunctuationRule.Fallback
    }

    private fun getSpellingProvider(subtype: Subtype): SpellingProvider {
        return providers[subtype.nlpProviders.spelling]?.provider as? SpellingProvider
            ?: FallbackNlpProvider
    }

    private fun getSuggestionProvider(subtype: Subtype): SuggestionProvider {
        return providers[subtype.nlpProviders.suggestion]?.provider as? SuggestionProvider
            ?: FallbackNlpProvider
    }

    fun preload(subtype: Subtype) {
        scope.launch {
            emojiSuggestionProvider.preload(subtype)
            subtype.nlpProviders.forEach { _, providerId ->
                providers[providerId]?.let { provider ->
                    provider.createIfNecessary()
                    provider.preload(subtype)
                }
            }
        }
    }

    /**
     * Evaluates the centralized personalization privacy decision once for the current editor and
     * incognito state. Every suggestion, spell-check, glide, accept, revert, remove, and emoji
     * history path queries this single source of truth.
     */
    fun currentPrivacyDecision(): PersonalizationPrivacyDecision {
        val activeState = keyboardManager.activeState
        val activeInfo = editorInstance.activeInfo
        val incognitoMode = prefs.suggestion.incognitoMode.get()
        val isUserIncognitoToggled =
            prefs.suggestion.forceIncognitoModeFromDynamic.get() || activeState.isIncognitoMode
        return PersonalizationPrivacyGate.evaluate(
            editorInfo = activeInfo,
            keyVariation = activeState.keyVariation,
            incognitoMode = incognitoMode,
            isUserIncognitoToggled = isUserIncognitoToggled,
        )
    }

    /**
     * Spell wrapper helper which calls the spelling provider and returns the result. Coroutine management must be done
     * by the source spell checker service.
     */
    suspend fun spell(
        subtype: Subtype,
        word: String,
        precedingWords: List<String>,
        followingWords: List<String>,
        maxSuggestionCount: Int,
    ): SpellingResult {
        val decision = currentPrivacyDecision()
        return getSpellingProvider(subtype).spell(
            subtype = subtype,
            word = word,
            precedingWords = precedingWords,
            followingWords = followingWords,
            maxSuggestionCount = maxSuggestionCount,
            allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
            isPrivateSession = decision.isPrivateSession,
            canUsePersonalData = decision.canUsePersonalData,
        )
    }

    fun determineLocalComposing(
        textBeforeSelection: CharSequence, breakIterators: BreakIteratorGroup, localLastCommitPosition: Int
    ): EditorRange {
        val subtype = subtypeManager.activeSubtype
        return getSuggestionProvider(subtype).determineLocalComposing(
            subtype, textBeforeSelection, breakIterators, localLastCommitPosition
        )
    }

    fun providerForcesSuggestionOn(subtype: Subtype): Boolean {
        val providerId = subtype.nlpProviders.suggestion
        if (AksharInputPolicy.isTransliterationInputMethod(providerId)) return true
        return getSuggestionProvider(subtype).forcesSuggestionOn
    }

    fun isSuggestionOn(): Boolean =
        prefs.suggestion.enabled.get()
            || prefs.emoji.suggestionEnabled.get()
            || providerForcesSuggestionOn(subtypeManager.activeSubtype)

    private val revertedWord = RevertedWordGuard<SuggestionCandidate>()

    /** [candidate] was turned back into the typed letters [rawWord], which start at [wordStart]. */
    fun onCandidateReverted(rawWord: String, wordStart: Int, candidate: SuggestionCandidate) {
        val providerId = candidate.sourceProvider?.providerId
        if (providerId != null && AksharInputPolicy.isTransliterationInputMethod(providerId)) {
            revertedWord.onReverted(rawWord, wordStart, candidate)
            return
        }
        // Undoing an autocorrection is a rejection by itself: there the typed word was the wanted one.
        revertedWord.onReverted(rawWord, wordStart, candidate = null)
        if (!currentPrivacyDecision().canLearn) return
        val subtype = subtypeManager.activeSubtype
        scope.launch { notifySuggestionReverted(subtype, candidate) }
    }

    /** The user typed, deleted or committed something. Called before the text changes. */
    fun onTextEdited() {
        revertedWord.onTextEdited()
        _smartPhraseRowEventVersion.update { it + 1L }
        dismissSmartPhraseUndo()
    }

    /** The user committed the letters of a reverted candidate as they are: that is a rejection. */
    private fun recordKeptReversion(subtype: Subtype) {
        val rejected = revertedWord.takeRejection() ?: return
        // Decided now, for the field the word is in: the coroutine can run after a change of focus.
        if (!currentPrivacyDecision().canLearn) return
        scope.launch { notifySuggestionReverted(subtype, rejected) }
    }

    private fun rowKey(
        subtype: Subtype,
        content: EditorContent,
        canUsePersonalData: Boolean,
    ) = SuggestionRowStore.Key(
        subtypeId = subtype.id,
        composing = content.composingText,
        previousWords = RomanizedWordBoundary.previousTwoWords(content.textBeforeSelection, content.composingText),
        canUsePersonalData = canUsePersonalData,
        overlayVersion = if (canUsePersonalData) AksharLinguisticsStore.userOverlay.snapshot.version else -1L,
    )

    fun suggest(subtype: Subtype, content: EditorContent) {
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        val keyVariation = keyboardManager.activeState.keyVariation
        val isPasswordField = AksharInputPolicy.isPasswordField(
            keyVariation = keyVariation,
            inputVariation = inputAttributes.variation,
        )
        if (isPasswordField) {
            clearSuggestions()
            return
        }
        val isNonTextField = AksharInputPolicy.isNonTextField(inputAttributes.type)
        val decision = currentPrivacyDecision()
        val reqSeq = rowStore.newRequest()
        val targetSubtypeId = subtype.id
        val rowTicket = neuralRowGuard.begin()
        // Taken here, in typing order, so that the newest key press always owns the neural model:
        // the token makes every earlier request stale, and a stale request stops.
        val neuralToken = if (
            subtype.nlpProviders.suggestion == NepaliRomanizedProvider.ProviderId &&
            prefs.suggestion.neuralTransliteration.get()
        ) {
            NeuralTransliteration.newRequest(appContext)
        } else {
            // Not a request for the model. Whatever it may still be doing is for an older word.
            NeuralTransliteration.cancel()
            0L
        }
        lastSuggestionJob?.cancel()
        lastSuggestionJob = scope.launch {
            val emojiSuggestions = when {
                prefs.emoji.suggestionEnabled.get() -> {
                    try {
                        emojiSuggestionProvider.suggest(
                            subtype = subtype,
                            content = content,
                            maxCandidateCount = prefs.emoji.suggestionCandidateMaxCount.get(),
                            allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                            isPrivateSession = decision.isPrivateSession,
                            canUsePersonalData = decision.canUsePersonalData,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }
                else -> emptyList()
            }
            val provider = getSuggestionProvider(subtype)
            // Taken before the row is built: what is learned meanwhile makes the row outdated.
            val key = if (provider is NepaliRomanizedProvider) {
                rowKey(subtype, content, decision.canUsePersonalData)
            } else {
                null
            }
            var refine: (suspend () -> List<SuggestionCandidate>?)? = null
            var providerFailed = false
            val suggestions = when {
                emojiSuggestions.isNotEmpty() && prefs.emoji.suggestionType.get().prefix.isNotEmpty() -> {
                    emptyList()
                }
                provider is NepaliRomanizedProvider -> {
                    try {
                        val staged = provider.suggestStaged(
                            subtype = subtype,
                            content = content,
                            maxCandidateCount = 8,
                            allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                            isPrivateSession = decision.isPrivateSession,
                            canUsePersonalData = decision.canUsePersonalData,
                            neuralToken = neuralToken,
                        )
                        refine = staged.refine
                        staged.first
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        providerFailed = true
                        emptyList()
                    }
                }
                else -> {
                    try {
                        provider.suggest(
                            subtype = subtype,
                            content = content,
                            maxCandidateCount = 8,
                            allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                            isPrivateSession = decision.isPrivateSession,
                            canUsePersonalData = decision.canUsePersonalData,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        providerFailed = true
                        emptyList()
                    }
                }
            }
            // The dates follow the first word of the rule-based row, also when the neural model reorders it.
            val reading = if (key != null) suggestions.firstOrNull()?.text?.toString() else null
            val dates = dateSuggestions(subtype, content.composingText, reading)
            fun rowOf(words: List<SuggestionCandidate>): List<SuggestionCandidate> {
                val baseRow = DateSuggestionRow.build(
                    content.composingText,
                    words,
                    dates,
                    emojiSuggestions,
                    key != null,
                )
                val smartPhrase = SmartPhraseSuggestions.match(
                    index = smartPhraseStore.index.value,
                    content = content,
                    decision = decision,
                    isPasswordField = isPasswordField,
                    isNonTextField = isNonTextField,
                    isNoLearningField = editorInstance.activeInfo.imeOptions.flagNoPersonalizedLearning,
                )?.let(::SmartPhraseSuggestionCandidate)
                return SmartPhraseSuggestionsRow.buildRow(smartPhrase, baseRow)
            }
            val publishKey = if (providerFailed) null else key
            val shouldAssemble = subtypeManager.activeSubtype.id == targetSubtypeId &&
                rowStore.publish(reqSeq, targetSubtypeId, publishKey, rowOf(suggestions))
            if (shouldAssemble) assembleCandidates()
            // Second step: the rule-based row is on screen. Debounce briefly during rapid typing
            // so intermediate prefix letters do not saturate the ONNX worker thread, then wait for
            // the neural model on its own thread and replace the row only if still current.
            val refineStep = refine
            if (shouldAssemble && refineStep != null) {
                delay(NEURAL_STAGE2_DEBOUNCE_MS)
                if (!neuralRowGuard.isCurrent(rowTicket) || !rowStore.isNewestRequest(reqSeq)) return@launch
                val refined = try {
                    refineStep()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                } ?: return@launch
                val replaced = subtypeManager.activeSubtype.id == targetSubtypeId &&
                    rowStore.refine(reqSeq, rowOf(refined)) { swap ->
                        neuralRowGuard.replaceIfCurrent(rowTicket, swap)
                    }
                if (replaced) assembleCandidates()
            }
        }
    }

    /**
     * Deletes [phraseId] at once and keeps an Undo pill available for ~6 seconds or until the
     * next key press. The Undo state is staged before disk I/O so the Smartbar does not collapse
     * back to quick actions if this was the only candidate in the row.
     */
    fun deleteSmartPhraseWithUndo(phraseId: Long) {
        val target = smartPhraseStore.index.value.byId(phraseId) ?: return
        val token = smartPhraseUndoTracker.stage(target)
        _pendingDeletedSmartPhraseFlow.value = target
        smartPhraseUndoJob?.cancel()
        smartPhraseUndoJob = scope.launch {
            val deleted = smartPhraseStore.delete(phraseId)
            if (deleted == null) {
                if (smartPhraseUndoTracker.expire(token)) {
                    _pendingDeletedSmartPhraseFlow.value = null
                    autoExpandCollapseSmartbarActions(activeCandidates, NlpInlineAutofill.suggestions.value)
                }
                return@launch
            }
            if (!smartPhraseUndoTracker.confirm(token, deleted)) return@launch
            _pendingDeletedSmartPhraseFlow.value = deleted
            delay(SmartPhraseSuggestions.UNDO_TIMEOUT_MS)
            if (smartPhraseUndoTracker.expire(token)) {
                _pendingDeletedSmartPhraseFlow.value = null
                autoExpandCollapseSmartbarActions(activeCandidates, NlpInlineAutofill.suggestions.value)
            }
        }
    }

    /** Restores the most recently deleted Smart Phrase from the inline Undo pill. */
    fun undoDeletedSmartPhrase(onRefused: suspend () -> Unit = {}) {
        smartPhraseUndoJob?.cancel()
        val phrase = smartPhraseUndoTracker.takeForUndo() ?: return
        _pendingDeletedSmartPhraseFlow.value = null
        scope.launch {
            val result = smartPhraseStore.restore(phrase)
            if (result is SmartPhraseResult.Refused) {
                onRefused()
                autoExpandCollapseSmartbarActions(activeCandidates, NlpInlineAutofill.suggestions.value)
            }
        }
    }

    /** Dismisses any active Smart Phrase Undo pill (next key press, Close tap, or session end). */
    fun dismissSmartPhraseUndo() {
        smartPhraseUndoJob?.cancel()
        if (smartPhraseUndoTracker.dismiss()) {
            _pendingDeletedSmartPhraseFlow.value = null
            autoExpandCollapseSmartbarActions(activeCandidates, NlpInlineAutofill.suggestions.value)
        }
    }

    private suspend fun refreshSmartPhraseInRow() {
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        val isPasswordField = AksharInputPolicy.isPasswordField(
            keyVariation = keyboardManager.activeState.keyVariation,
            inputVariation = inputAttributes.variation,
        )
        val isNonTextField = AksharInputPolicy.isNonTextField(inputAttributes.type)
        val smartPhrase = SmartPhraseSuggestions.match(
            index = smartPhraseStore.index.value,
            content = editorInstance.effectiveContentForNlp(),
            decision = currentPrivacyDecision(),
            isPasswordField = isPasswordField,
            isNonTextField = isNonTextField,
            isNoLearningField = editorInstance.activeInfo.imeOptions.flagNoPersonalizedLearning,
        )?.let(::SmartPhraseSuggestionCandidate)
        if (rowStore.updateSmartPhrase(subtypeManager.activeSubtype.id, smartPhrase)) {
            assembleCandidates()
        }
    }

    /** Today's date for a word such as `today` or `आज`; none in e-mail, number, phone and date fields. */
    private fun dateSuggestions(
        subtype: Subtype,
        composing: String,
        reading: String?,
    ): List<DateSuggestionCandidate> {
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        if (AksharInputPolicy.isNonTextField(inputAttributes.type) ||
            AksharInputPolicy.isEmailField(keyboardManager.activeState.keyVariation, inputAttributes.variation)
        ) {
            return emptyList()
        }
        return DateSuggestionRow.candidatesFor(
            word = composing,
            epochDay = currentLocalEpochDay(),
            englishOnly = subtype.nlpProviders.suggestion == LatinLanguageProvider.ProviderId,
            reading = reading,
        )
    }

    fun suggestDirectly(suggestions: List<SuggestionCandidate>) {
        // This row comes from somewhere else (glide typing): the neural model must not replace it.
        neuralRowGuard.rowUsed()
        NeuralTransliteration.cancel()
        val reqSeq = rowStore.newRequest()
        val targetSubtypeId = subtypeManager.activeSubtype.id
        rowStore.publish(reqSeq, targetSubtypeId, key = null, candidates = suggestions)
        scope.launch { assembleCandidates() }
    }

    /**
     * A candidate is being committed, by a tap or by Space, Enter or punctuation. Called by the
     * keyboard on the spot, before the text changes: from here on a late answer of the neural
     * model is dropped and cannot replace the row the user has just used.
     */
    fun onCandidateCommitted() {
        neuralRowGuard.rowUsed()
        NeuralTransliteration.cancel()
    }

    /**
     * The input session ended: the field lost focus, the keyboard was hidden or the private mode
     * was switched. Nothing the neural model derived from typed text is kept beyond this point: a
     * late answer can no longer replace a row, the pending request is stopped and the remembered
     * spellings are forgotten. The model's weights stay loaded; they hold no input.
     */
    fun onInputSessionEnded() {
        // First and whatever the settings are: the lexicon's in-memory table of word analyses holds
        // the candidate words of this session, also when the rule-based engine typed them alone.
        AksharLinguisticsStore.endInputSession()
        // A suggestion job of this session that is still running may store one more analysis just
        // after the table was emptied, so it is emptied once more when that job has finished.
        lastSuggestionJob?.invokeOnCompletion { AksharLinguisticsStore.endInputSession() }
        neuralRowGuard.wordEnded()
        revertedWord.onTextEdited()
        _smartPhraseRowEventVersion.update { it + 1L }
        dismissSmartPhraseUndo()
        NeuralTransliteration.endSession()
    }

    fun clearSuggestions() {
        // The word the neural model may still be working on is gone.
        neuralRowGuard.wordEnded()
        NeuralTransliteration.cancel()
        val reqSeq = rowStore.newRequest()
        val targetSubtypeId = subtypeManager.activeSubtype.id
        rowStore.publish(reqSeq, targetSubtypeId, key = null, candidates = emptyList())
        activeCandidates = emptyList()
        scope.launch { assembleCandidates() }
    }

    fun getAutoCommitCandidate(): SuggestionCandidate? {
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        if (!AksharInputPolicy.isAutoCommitAllowedForField(
                keyVariation = keyboardManager.activeState.keyVariation,
                inputVariation = inputAttributes.variation,
                inputType = inputAttributes.type,
            )
        ) {
            return null
        }
        val content = editorInstance.effectiveContentForNlp()
        val composing = content.composingText
        if (composing.isEmpty()) return null
        val activeSubtype = subtypeManager.activeSubtype
        if (revertedWord.isKept(composing, content.composing.start)) {
            recordKeptReversion(activeSubtype)
            return null
        }
        val activeProviderId = activeSubtype.nlpProviders.suggestion
        val isRomanizedSubtype = AksharInputPolicy.isTransliterationInputMethod(activeProviderId)
        if (isRomanizedSubtype) {
            val decision = currentPrivacyDecision()
            val lookup = SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(
                row = rowStore.freshRow(rowKey(activeSubtype, content, decision.canUsePersonalData)),
                activeProviderId = activeProviderId,
            )
            if (lookup is AutoCommitRowLookup.Resolved) return lookup.candidate
            // The row for this word is not there yet or was built for other text.
            return nepaliRomanizedProvider.resolveAutoCommitCandidateSync(
                content = content,
                allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                isPrivateSession = decision.isPrivateSession,
                canUsePersonalData = decision.canUsePersonalData,
            )
        }
        return SmartPhraseSuggestionsRow.selectAutoCommitFromCandidates(
            candidates = activeCandidates,
            activeProviderId = activeProviderId,
            autoCorrectEnabled = prefs.correction.autoCorrect.get(),
        )
    }

    suspend fun notifySuggestionAccepted(
        subtype: Subtype,
        candidate: SuggestionCandidate,
        isAutoCommitted: Boolean = false,
    ) {
        val sourceProvider = candidate.sourceProvider ?: return
        if (candidate !is ClipboardSuggestionCandidate && !currentPrivacyDecision().canLearn) {
            return
        }
        sourceProvider.notifySuggestionAccepted(subtype, candidate, isAutoCommitted)
    }

    suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
        val sourceProvider = candidate.sourceProvider ?: return
        if (!currentPrivacyDecision().canLearn) {
            return
        }
        sourceProvider.notifySuggestionReverted(subtype, candidate)
    }

    fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        if (candidate !is ClipboardSuggestionCandidate && !currentPrivacyDecision().canLearn) {
            return false
        }
        return runBlocking { candidate.sourceProvider?.removeSuggestion(subtype, candidate) == true }.also { result ->
            if (result) {
                scope.launch {
                    // Need to re-trigger the suggestions algorithm
                    if (candidate is ClipboardSuggestionCandidate) {
                        assembleCandidates()
                    } else {
                        suggest(subtypeManager.activeSubtype, editorInstance.effectiveContentForNlp())
                    }
                }
            }
        }
    }

    fun getListOfWords(
        subtype: Subtype,
        canUsePersonalData: Boolean = currentPrivacyDecision().canUsePersonalData,
    ): List<String> {
        return runBlocking { getSuggestionProvider(subtype).getListOfWords(subtype, canUsePersonalData) }
    }

    fun getFrequencyForWord(
        subtype: Subtype,
        word: String,
        canUsePersonalData: Boolean = currentPrivacyDecision().canUsePersonalData,
    ): Double {
        return runBlocking { getSuggestionProvider(subtype).getFrequencyForWord(subtype, word, canUsePersonalData) }
    }

    private suspend fun assembleCandidates() {
        val inputAttributes = editorInstance.activeInfo.inputAttributes
        val isPasswordField = AksharInputPolicy.isPasswordField(
            keyVariation = keyboardManager.activeState.keyVariation,
            inputVariation = inputAttributes.variation,
        )
        val isNonTextField = AksharInputPolicy.isNonTextField(inputAttributes.type)
        val decision = currentPrivacyDecision()
        val isNoLearningField = editorInstance.activeInfo.imeOptions.flagNoPersonalizedLearning
        val allowSmartPhrase =
            SmartPhraseSuggestions.canSuggest(decision, isPasswordField, isNonTextField, isNoLearningField)
        val clipboardPrivate = !decision.canUsePersonalData || isNoLearningField
        val candidates = when {
            isPasswordField -> emptyList()
            isSuggestionOn() -> {
                clipboardSuggestionProvider.suggest(
                    subtype = Subtype.DEFAULT,
                    content = editorInstance.activeContent,
                    maxCandidateCount = 8,
                    allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                    isPrivateSession = clipboardPrivate,
                    canUsePersonalData = decision.canUsePersonalData,
                ).ifEmpty {
                    val row = rowStore.candidatesFor(subtypeManager.activeSubtype.id)
                    if (allowSmartPhrase) row else row.filterNot { it is SmartPhraseSuggestionCandidate }
                }
            }
            allowSmartPhrase -> {
                rowStore.candidatesFor(subtypeManager.activeSubtype.id)
                    .filterIsInstance<SmartPhraseSuggestionCandidate>()
            }
            else -> emptyList()
        }
        activeCandidates = candidates
        autoExpandCollapseSmartbarActions(candidates, NlpInlineAutofill.suggestions.value)
    }

    fun trimMemory(level: Int) {
        nepaliRomanizedProvider.trimMemory(level)
    }

    fun autoExpandCollapseSmartbarActions(list1: List<*>?, list2: List<*>?) {
        if (!prefs.smartbar.enabled.get()) {// || !prefs.smartbar.sharedActionsAutoExpandCollapse.get()) {
            return
        }
        val hasRevertableAutoCommit = editorInstance.lastCommittedCandidate?.isAutoCommitted == true
        val hasPendingSmartPhraseUndo = _pendingDeletedSmartPhraseFlow.value != null
        val isSelection = editorInstance.activeContent.selection.isSelectionMode
        val isExpanded = (list1.isNullOrEmpty() && list2.isNullOrEmpty() &&
            !hasRevertableAutoCommit && !hasPendingSmartPhraseUndo) || isSelection
        if (prefs.smartbar.sharedActionsExpanded.get() == isExpanded) {
            return
        }
        scope.launch {
            prefs.smartbar.sharedActionsExpandWithAnimation.set(false)
            prefs.smartbar.sharedActionsExpanded.set(isExpanded)
        }
    }

    fun addToDebugOverlay(word: String, info: SpellingResult) {
        debugOverlaySuggestionsInfos.put(System.currentTimeMillis(), word to info)
        debugOverlayVersion.update { it + 1 }
    }

    fun clearDebugOverlay() {
        debugOverlaySuggestionsInfos.evictAll()
        debugOverlayVersion.update { it + 1 }
    }

    private class ProviderInstanceWrapper(val provider: NlpProvider) {
        private val lifecycleMutex = Mutex()
        private var isInstanceAlive = AtomicBoolean(false)

        suspend fun createIfNecessary() {
            if (isInstanceAlive.get()) return
            lifecycleMutex.withLock {
                if (!isInstanceAlive.getAndSet(true)) provider.create()
            }
        }

        suspend fun preload(subtype: Subtype) {
            provider.preload(subtype)
        }

        suspend fun destroyIfNecessary() {
            lifecycleMutex.withLock {
                if (isInstanceAlive.getAndSet(false)) provider.destroy()
            }
        }
    }

    inner class ClipboardSuggestionProvider internal constructor(private val context: Context) : SuggestionProvider {
        private var lastClipboardItemId: Long = -1

        override val providerId = "org.florisboard.nlp.providers.clipboard"

        override suspend fun create() {
            // Do nothing
        }

        override suspend fun preload(subtype: Subtype) {
            // Do nothing
        }

        override suspend fun suggest(
            subtype: Subtype,
            content: EditorContent,
            maxCandidateCount: Int,
            allowPossiblyOffensive: Boolean,
            isPrivateSession: Boolean,
            canUsePersonalData: Boolean,
        ): List<SuggestionCandidate> {
            // Check if enabled and never leak clipboard suggestions in incognito, password, or sensitive contexts
            if (!prefs.clipboard.suggestionEnabled.get()) return emptyList()
            if (isPrivateSession || !canUsePersonalData) return emptyList()
            if (keyboardManager.activeState.keyVariation == KeyVariation.PASSWORD) return emptyList()
            val variation = editorInstance.activeInfo.inputAttributes.variation
            if (variation == InputAttributes.Variation.PASSWORD ||
                variation == InputAttributes.Variation.VISIBLE_PASSWORD ||
                variation == InputAttributes.Variation.WEB_PASSWORD
            ) {
                return emptyList()
            }

            val currentItem = validateClipboardItem(clipboardManager.primaryClip, lastClipboardItemId, content.text)
                ?: return emptyList()
            if (currentItem.isSensitive) return emptyList()

            return buildList {
                val now = System.currentTimeMillis()
                if ((now - currentItem.creationTimestampMs) < prefs.clipboard.suggestionTimeout.get() * 1000) {
                    add(ClipboardSuggestionCandidate(currentItem, sourceProvider = this@ClipboardSuggestionProvider, context = context))
                    if (currentItem.type == ItemType.TEXT) {
                        val text = currentItem.stringRepresentation()
                        val matches = buildList {
                            addAll(NetworkUtils.getEmailAddresses(text))
                            addAll(NetworkUtils.getUrls(text))
                            addAll(NetworkUtils.getPhoneNumbers(text))
                        }
                        matches.forEachIndexed { i, match ->
                            val isUniqueMatch = matches.subList(0, i).all { prevMatch ->
                                prevMatch.value != match.value && prevMatch.range.intersect(match.range).isEmpty()
                            }
                            if (match.value != text && isUniqueMatch) {
                                add(ClipboardSuggestionCandidate(
                                    clipboardItem = currentItem.copy(
                                        // TODO: adjust regex of phone number so we don't need to manually strip the
                                        //  parentheses from the match results
                                        text = if (match.value.startsWith("(") && match.value.endsWith(")")) {
                                            match.value.substring(1, match.value.length - 1)
                                        } else {
                                            match.value
                                        }
                                    ),
                                    sourceProvider = this@ClipboardSuggestionProvider,
                                    context = context,
                                ))
                            }
                        }
                    }
                }
            }
        }

        override suspend fun notifySuggestionAccepted(
            subtype: Subtype,
            candidate: SuggestionCandidate,
            isAutoCommitted: Boolean,
        ) {
            if (candidate is ClipboardSuggestionCandidate) {
                lastClipboardItemId = candidate.clipboardItem.id
            }
        }

        override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
            // Do nothing
        }

        override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
            if (candidate is ClipboardSuggestionCandidate) {
                lastClipboardItemId = candidate.clipboardItem.id
                return true
            }
            return false
        }

        override suspend fun getListOfWords(subtype: Subtype, canUsePersonalData: Boolean): List<String> {
            return emptyList()
        }

        override suspend fun getFrequencyForWord(
            subtype: Subtype,
            word: String,
            canUsePersonalData: Boolean,
        ): Double {
            return 0.0
        }

        override suspend fun destroy() {
            // Do nothing
        }

        private fun validateClipboardItem(currentItem: ClipboardItem?, lastItemId: Long, contentText: String) =
            currentItem?.takeIf {
                // Check if already used
                it.id != lastItemId
                    // Check if content is empty
                    && contentText.isBlank()
                    // Check if clipboard content has any valid characters
                    && !currentItem.text.isNullOrBlank()
                    && !blankStrRegex.matches(currentItem.text)
            }
    }
}

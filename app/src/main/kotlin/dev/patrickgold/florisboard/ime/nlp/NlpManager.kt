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
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralRowCounts
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralRowGuard
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralTransliteration
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.lib.util.NetworkUtils
import dev.patrickgold.florisboard.subtypeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.florisboard.lib.kotlin.guardedByLock
import org.florisboard.lib.kotlin.collectLatestIn
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val BLANK_STR_PATTERN = "^\\s*$"

class NlpManager(context: Context) {
    private val blankStrRegex = Regex(BLANK_STR_PATTERN)

    private val prefs by FlorisPreferenceStore
    private val appContext: Context = context.applicationContext ?: context
    private val clipboardManager by context.clipboardManager()
    private val editorInstance by context.editorInstance()
    private val keyboardManager by context.keyboardManager()
    private val subtypeManager by context.subtypeManager()

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** The newest suggestion job: the end of an input session waits for it to empty a table again. */
    @Volatile
    private var lastSuggestionJob: Job? = null
    private val clipboardSuggestionProvider = ClipboardSuggestionProvider(context)
    private val emojiSuggestionProvider = EmojiSuggestionProvider(context)
    private val nepaliRomanizedProvider = NepaliRomanizedProvider(context)
    private val providers = guardedByLock {
        mapOf(
            LatinLanguageProvider.ProviderId to ProviderInstanceWrapper(LatinLanguageProvider(context)),
            NepaliRomanizedProvider.ProviderId to ProviderInstanceWrapper(nepaliRomanizedProvider),
            NepaliDevanagariProvider.ProviderId to ProviderInstanceWrapper(NepaliDevanagariProvider(context)),
        )
    }
    // lock unnecessary because values constant
    private val providersForceSuggestionOn = mutableMapOf<String, Boolean>()

    private val suggestionRequestSeq = AtomicLong(0L)

    /**
     * Decides whether a late answer of the neural transliteration model may still replace the row.
     * It may not after newer input, after the word was committed or cleared, and after a candidate
     * was picked.
     */
    private val neuralRowGuard = NeuralRowGuard()
    private val internalSuggestionsGuard = Mutex()
    private var internalSuggestionsSeq: Long = 0L
    private var internalSuggestionsSubtypeId: Long = Subtype.DEFAULT.id
    private var internalSuggestions: List<SuggestionCandidate> = emptyList()
    @Volatile
    private var lastSuggestedSubtypeId: Long = Subtype.DEFAULT.id
    @Volatile
    private var lastSuggestedComposing: String? = null
    @Volatile
    private var lastSuggestedCanUsePersonalData: Boolean = false
    @Volatile
    private var lastSuggestedOverlayVersion: Long = -1L

    private val _activeCandidatesFlow = MutableStateFlow(listOf<SuggestionCandidate>())
    val activeCandidatesFlow = _activeCandidatesFlow.asStateFlow()
    inline var activeCandidates
        get() = activeCandidatesFlow.value
        private set(v) {
            _activeCandidatesFlow.value = v
        }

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
            lastRevertedRawWord = null
            clearSuggestions()
            preload(subtype)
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

    private suspend fun getSpellingProvider(subtype: Subtype): SpellingProvider {
        return providers.withLock { it[subtype.nlpProviders.spelling] }?.provider as? SpellingProvider
            ?: FallbackNlpProvider
    }

    private suspend fun getSuggestionProvider(subtype: Subtype): SuggestionProvider {
        return providers.withLock { it[subtype.nlpProviders.suggestion] }?.provider as? SuggestionProvider
            ?: FallbackNlpProvider
    }

    fun preload(subtype: Subtype) {
        scope.launch {
            emojiSuggestionProvider.preload(subtype)
            providers.withLock { providers ->
                subtype.nlpProviders.forEach { _, providerId ->
                    providers[providerId]?.let { provider ->
                        provider.createIfNecessary()
                        provider.preload(subtype)
                    }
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

    suspend fun determineLocalComposing(
        textBeforeSelection: CharSequence, breakIterators: BreakIteratorGroup, localLastCommitPosition: Int
    ): EditorRange {
        return getSuggestionProvider(subtypeManager.activeSubtype).determineLocalComposing(
            subtypeManager.activeSubtype, textBeforeSelection, breakIterators, localLastCommitPosition
        )
    }

    fun providerForcesSuggestionOn(subtype: Subtype): Boolean {
        val providerId = subtype.nlpProviders.suggestion
        if (AksharInputPolicy.isTransliterationInputMethod(providerId)) return true
        // Using a cache because I have no idea how fast the runBlocking is
        return providersForceSuggestionOn.getOrPut(providerId) {
            runBlocking {
                getSuggestionProvider(subtype).forcesSuggestionOn
            }
        }
    }

    fun isSuggestionOn(): Boolean =
        prefs.suggestion.enabled.get()
            || prefs.emoji.suggestionEnabled.get()
            || providerForcesSuggestionOn(subtypeManager.activeSubtype)

    @Volatile
    private var lastRevertedRawWord: String? = null

    fun markRawWordReverted(rawWord: String) {
        lastRevertedRawWord = rawWord.takeIf { it.isNotEmpty() }
    }

    fun clearRevertedRawWordIfChanged(currentComposing: String) {
        val reverted = lastRevertedRawWord ?: return
        if (currentComposing != reverted) {
            lastRevertedRawWord = null
        }
    }

    fun suggest(subtype: Subtype, content: EditorContent) {
        if (AksharInputPolicy.isPasswordField(
                keyVariation = keyboardManager.activeState.keyVariation,
                inputVariation = editorInstance.activeInfo.inputAttributes.variation,
            )
        ) {
            clearSuggestions()
            return
        }
        clearRevertedRawWordIfChanged(content.composingText)
        val decision = currentPrivacyDecision()
        val reqSeq = suggestionRequestSeq.incrementAndGet()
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
        lastSuggestionJob = scope.launch {
            val emojiSuggestions = when {
                prefs.emoji.suggestionEnabled.get() -> {
                    emojiSuggestionProvider.suggest(
                        subtype = subtype,
                        content = content,
                        maxCandidateCount = prefs.emoji.suggestionCandidateMaxCount.get(),
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = decision.isPrivateSession,
                        canUsePersonalData = decision.canUsePersonalData,
                    )
                }
                else -> emptyList()
            }
            val provider = getSuggestionProvider(subtype)
            var refine: (suspend () -> List<SuggestionCandidate>?)? = null
            val suggestions = when {
                emojiSuggestions.isNotEmpty() && prefs.emoji.suggestionType.get().prefix.isNotEmpty() -> {
                    emptyList()
                }
                provider is NepaliRomanizedProvider -> {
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
                }
                else -> {
                    provider.suggest(
                        subtype = subtype,
                        content = content,
                        maxCandidateCount = 8,
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = decision.isPrivateSession,
                        canUsePersonalData = decision.canUsePersonalData,
                    )
                }
            }
            val shouldAssemble = internalSuggestionsGuard.withLock {
                if (reqSeq >= internalSuggestionsSeq && subtypeManager.activeSubtype.id == targetSubtypeId) {
                    internalSuggestionsSeq = reqSeq
                    internalSuggestionsSubtypeId = targetSubtypeId
                    internalSuggestions = buildList {
                        addAll(emojiSuggestions)
                        addAll(suggestions)
                    }
                    true
                } else {
                    false
                }
            }
            if (shouldAssemble) {
                assembleCandidates()
                lastSuggestedSubtypeId = targetSubtypeId
                lastSuggestedComposing = content.composingText
                lastSuggestedCanUsePersonalData = decision.canUsePersonalData
                lastSuggestedOverlayVersion = if (decision.canUsePersonalData) {
                    AksharLinguisticsStore.userOverlay.snapshot.version
                } else {
                    -1L
                }
            }
            // Second step: the rule-based row is on screen. Wait for the neural model on its own
            // thread and replace the row only if no newer request, clearing or subtype change came
            // in the meantime. Whatever goes wrong there, the row above stays.
            val refineStep = refine
            if (shouldAssemble && refineStep != null) {
                if (!neuralRowGuard.isCurrent(rowTicket)) return@launch
                val refined = refineStep() ?: return@launch
                val replaced = internalSuggestionsGuard.withLock {
                    reqSeq == internalSuggestionsSeq &&
                        reqSeq == suggestionRequestSeq.get() &&
                        subtypeManager.activeSubtype.id == targetSubtypeId &&
                        neuralRowGuard.replaceIfCurrent(rowTicket) {
                            internalSuggestions = buildList {
                                addAll(emojiSuggestions)
                                addAll(refined)
                            }
                        }
                }
                if (replaced) assembleCandidates()
            }
        }
    }

    fun suggestDirectly(suggestions: List<SuggestionCandidate>) {
        // This row comes from somewhere else (glide typing): the neural model must not replace it.
        neuralRowGuard.rowUsed()
        NeuralTransliteration.cancel()
        val reqSeq = suggestionRequestSeq.incrementAndGet()
        val targetSubtypeId = subtypeManager.activeSubtype.id
        val composingAtCall = editorInstance.activeContent.composingText
        runBlocking {
            internalSuggestionsGuard.withLock {
                if (reqSeq >= internalSuggestionsSeq) {
                    internalSuggestionsSeq = reqSeq
                    internalSuggestionsSubtypeId = targetSubtypeId
                    internalSuggestions = suggestions
                }
            }
        }
        scope.launch {
            assembleCandidates()
            lastSuggestedSubtypeId = targetSubtypeId
            lastSuggestedComposing = composingAtCall
        }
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
        NeuralTransliteration.endSession()
    }

    fun clearSuggestions() {
        // The word the neural model may still be working on is gone.
        neuralRowGuard.wordEnded()
        NeuralTransliteration.cancel()
        val reqSeq = suggestionRequestSeq.incrementAndGet()
        val targetSubtypeId = subtypeManager.activeSubtype.id
        runBlocking {
            internalSuggestionsGuard.withLock {
                internalSuggestionsSeq = reqSeq
                internalSuggestionsSubtypeId = targetSubtypeId
                internalSuggestions = emptyList()
            }
        }
        lastSuggestedSubtypeId = targetSubtypeId
        lastSuggestedComposing = null
        lastSuggestedCanUsePersonalData = false
        lastSuggestedOverlayVersion = -1L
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
        if (composing.isEmpty() || composing == lastRevertedRawWord) {
            return null
        }
        val activeSubtype = subtypeManager.activeSubtype
        val activeProviderId = activeSubtype.nlpProviders.suggestion
        val isRomanizedSubtype = AksharInputPolicy.isTransliterationInputMethod(activeProviderId)
        if (isRomanizedSubtype) {
            val decision = currentPrivacyDecision()
            val expectedOverlayVersion = if (decision.canUsePersonalData) {
                AksharLinguisticsStore.userOverlay.snapshot.version
            } else {
                -1L
            }
            val hasFreshRomanizedCandidates = lastSuggestedSubtypeId == activeSubtype.id &&
                lastSuggestedComposing == composing &&
                lastSuggestedCanUsePersonalData == decision.canUsePersonalData &&
                lastSuggestedOverlayVersion == expectedOverlayVersion &&
                activeCandidates.any {
                    AksharInputPolicy.isCandidateMatchingActiveSubtype(
                        candidateProviderId = it.sourceProvider?.providerId,
                        activeSubtypeProviderId = activeProviderId,
                    )
                }
            if (!hasFreshRomanizedCandidates) {
                return nepaliRomanizedProvider.resolveAutoCommitCandidateSync(
                    content = content,
                    allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                    isPrivateSession = decision.isPrivateSession,
                    canUsePersonalData = decision.canUsePersonalData,
                )
            }
        }
        val candidate = activeCandidates.firstOrNull { candidate ->
            candidate.isEligibleForAutoCommit &&
                AksharInputPolicy.isCandidateMatchingActiveSubtype(
                    candidateProviderId = candidate.sourceProvider?.providerId,
                    activeSubtypeProviderId = activeProviderId,
                )
        } ?: return null
        val isRomanizedProvider = candidate.sourceProvider?.providerId == NepaliRomanizedProvider.ProviderId
        if (!isRomanizedProvider && !prefs.correction.autoCorrect.get()) {
            return null
        }
        return candidate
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
                        suggest(subtypeManager.activeSubtype, editorInstance.activeContent)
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

    private fun assembleCandidates() {
        runBlocking {
            val isPasswordField = AksharInputPolicy.isPasswordField(
                keyVariation = keyboardManager.activeState.keyVariation,
                inputVariation = editorInstance.activeInfo.inputAttributes.variation,
            )
            val decision = currentPrivacyDecision()
            val clipboardPrivate = !decision.canUsePersonalData ||
                editorInstance.activeInfo.imeOptions.flagNoPersonalizedLearning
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
                        buildList {
                            internalSuggestionsGuard.withLock {
                                if (internalSuggestionsSubtypeId == subtypeManager.activeSubtype.id) {
                                    addAll(internalSuggestions)
                                }
                            }
                        }
                    }
                }
                else -> emptyList()
            }
            activeCandidates = candidates
            autoExpandCollapseSmartbarActions(candidates, NlpInlineAutofill.suggestions.value)
        }
    }

    fun autoExpandCollapseSmartbarActions(list1: List<*>?, list2: List<*>?) {
        if (!prefs.smartbar.enabled.get()) {// || !prefs.smartbar.sharedActionsAutoExpandCollapse.get()) {
            return
        }
        // TODO: this is a mess and needs to be cleaned up in v0.5 with the NLP development
        /*if (keyboardManager.inputEventDispatcher.isRepeatableCodeLastDown()
            && !keyboardManager.inputEventDispatcher.isPressed(KeyCode.DELETE)
            && !keyboardManager.inputEventDispatcher.isPressed(KeyCode.FORWARD_DELETE)
            || keyboardManager.activeState.isActionsOverflowVisible
        ) {
            return // We do not auto switch if a repeatable action key was last pressed or if the actions overflow
                   // menu is visible to prevent annoying UI changes
        }*/
        val hasRevertableAutoCommit = editorInstance.lastCommittedCandidate?.isAutoCommitted == true
        val isSelection = editorInstance.activeContent.selection.isSelectionMode
        val isExpanded = (list1.isNullOrEmpty() && list2.isNullOrEmpty() && !hasRevertableAutoCommit) || isSelection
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
        private var isInstanceAlive = AtomicBoolean(false)

        suspend fun createIfNecessary() {
            if (!isInstanceAlive.getAndSet(true)) provider.create()
        }

        suspend fun preload(subtype: Subtype) {
            provider.preload(subtype)
        }

        suspend fun destroyIfNecessary() {
            if (isInstanceAlive.getAndSet(false)) provider.destroy()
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

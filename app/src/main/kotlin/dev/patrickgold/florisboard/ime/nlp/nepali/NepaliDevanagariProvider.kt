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
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.AksharLanguageModels
import dev.patrickgold.florisboard.ime.nlp.BreakIteratorGroup
import dev.patrickgold.florisboard.ime.nlp.SpellingProvider
import dev.patrickgold.florisboard.ime.nlp.SpellingResult
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import org.akshar.linguistics.TransliterationCandidate

/**
 * Conservative Devanagari word completion, spelling-suggestion, and next-word prediction provider
 * for Traditional Nepali Bakaman (बकमान) and Direct Nepali Alphabet typing.
 *
 * Backed by the shared Nepali lexicon (size, sources and licences: `docs/LEXICON_PROVENANCE.md`) and the user's
 * personal dictionary overlay. Always remains suggestion-only (`isEligibleForAutoCommit = false`)
 * to preserve traditional typist accuracy, literary forms, and proper nouns.
 */
class NepaliDevanagariProvider(
    private val context: Context,
) : SpellingProvider, SuggestionProvider {
    companion object {
        const val ProviderId = "org.akshar.nlp.providers.nepali.devanagari"
    }

    private val editorInstance by context.editorInstance()
    private val keyboardManager by context.keyboardManager()
    private val nlpManager by context.nlpManager()
    @Volatile
    private var lastContextWordForLearn: String? = null

    override val providerId: String = ProviderId
    override val forcesSuggestionOn: Boolean get() = false

    override suspend fun create() {
        AksharLinguisticsStore.ensureLoaded(context)
    }

    override suspend fun preload(subtype: Subtype) {
        AksharLinguisticsStore.ensureLoaded(context)
        AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale)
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
        if (AksharLinguisticsStore.nepaliAutocorrect.isValidWord(word, overlay)) {
            return SpellingResult.validWord()
        }
        val corrections = AksharLinguisticsStore.nepaliAutocorrect.corrections(
            typed = word,
            maxCandidates = maxSuggestionCount.coerceIn(1, 5),
            allowPossiblyOffensive = allowPossiblyOffensive,
            overlay = overlay,
        ).map { it.word }
        return if (corrections.isNotEmpty()) {
            SpellingResult.typo(corrections.toTypedArray())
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
        if (AksharInputPolicy.isPasswordField(
                keyVariation = keyboardManager.activeState.keyVariation,
                inputVariation = editorInstance.activeInfo.inputAttributes.variation,
            )
        ) {
            return emptyList()
        }
        AksharLinguisticsStore.ensureLoaded(context)
        // Optional word language model: looked for once, off the typing path; null until it is
        // loaded, when no pack is installed, and in every field that takes no suggestions.
        AksharLanguageModels.ensureLoadedInBackground(context)
        val languageModel = AksharLanguageModels.typingModelFor(
            keyVariation = keyboardManager.activeState.keyVariation,
            inputVariation = editorInstance.activeInfo.inputAttributes.variation,
            inputType = editorInstance.activeInfo.inputAttributes.type,
        )
        val limit = maxCandidateCount.coerceIn(1, 8)
        val composing = content.composingText
        val overlay = if (canUsePersonalData) AksharLinguisticsStore.syncedOverlay(subtype.primaryLocale) else null
        val results: List<TransliterationCandidate> = if (composing.isNotBlank()) {
            val (prevWord, prevPrevWord) = extractPreviousTwoWords(content.textBeforeSelection, composing)
            lastContextWordForLearn = if (isPrivateSession) null else prevWord
            val completions = AksharLinguisticsStore.nepaliPredictor.predictCompletions(
                devanagariPrefix = composing,
                previousNepaliWord = prevWord,
                maxCandidates = limit,
                overlay = overlay,
                allowPossiblyOffensive = allowPossiblyOffensive,
                previousPreviousNepaliWord = prevPrevWord,
            )
            // Offer conservative Devanagari spelling suggestions (e.g., बिकाश -> विकास) alongside
            // completions when the typed word is not yet in the lexicon, without auto-committing.
            // Uses corrections() directly instead of suggest() so we never re-run isValidWord()
            // or duplicate the wordsWithPrefix() scan already performed by predictCompletions().
            val combined = LinkedHashMap<String, TransliterationCandidate>()
            for (c in completions) {
                combined[c.text] = c
            }
            if (composing.length >= 2 && !AksharLinguisticsStore.nepaliAutocorrect.isValidWord(composing, overlay)) {
                val corrections = AksharLinguisticsStore.nepaliAutocorrect.corrections(
                    typed = composing,
                    maxCandidates = limit,
                    allowPossiblyOffensive = allowPossiblyOffensive,
                    overlay = overlay,
                )
                for (c in corrections) {
                    if (c.word != composing && !combined.containsKey(c.word)) {
                        combined[c.word] = TransliterationCandidate(
                            text = c.word,
                            confidence = c.confidence,
                            isAutoCommit = false,
                            isVerbatim = false,
                        )
                    }
                }
            }
            combined.values.take(limit)
        } else {
            val textBefore = content.textBeforeSelection
            if (textBefore.endsWith(' ')) {
                val (prevWord, prevPrevWord) = extractPreviousTwoWords(textBefore, "")
                lastContextWordForLearn = if (isPrivateSession) null else prevWord
                if (prevWord != null) {
                    AksharLinguisticsStore.nepaliPredictor.predictNextWords(
                        previousNepaliWord = prevWord,
                        maxCandidates = limit,
                        overlay = overlay,
                        allowPossiblyOffensive = allowPossiblyOffensive,
                        previousPreviousNepaliWord = prevPrevWord,
                        languageModel = languageModel,
                    )
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
        }
        return results.map { candidate ->
            WordSuggestionCandidate(
                text = candidate.text,
                secondaryText = null,
                confidence = candidate.confidence.coerceIn(0.0, 1.0),
                // Conservative Bakaman/Devanagari default: suggest only, never force-replace
                isEligibleForAutoCommit = false,
                isEligibleForUserRemoval = !candidate.isVerbatim,
                sourceProvider = this,
                rawTypedText = composing.takeIf { it.isNotBlank() && candidate.text != it },
            )
        }
    }

    override suspend fun determineLocalComposing(
        subtype: Subtype,
        textBeforeSelection: CharSequence,
        breakIterators: BreakIteratorGroup,
        localLastCommitPosition: Int,
    ): EditorRange {
        return AksharInputPolicy.findDevanagariComposingRange(textBeforeSelection, localLastCommitPosition)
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

    override suspend fun getListOfWords(subtype: Subtype, canUsePersonalData: Boolean): List<String> = emptyList()

    override suspend fun getFrequencyForWord(
        subtype: Subtype,
        word: String,
        canUsePersonalData: Boolean,
    ): Double = 0.0

    private fun extractPreviousTwoWords(
        textBeforeSelection: String,
        currentComposing: String,
    ): Pair<String?, String?> {
        val prefix = textBeforeSelection.removeSuffix(currentComposing).trimEnd()
        if (prefix.isEmpty()) return null to null
        val breakChars = charArrayOf(' ', '\n', '\t', '.', '।', '॥', ',', '?', '!')
        val lastBreak = prefix.lastIndexOfAny(breakChars)
        val prev = (if (lastBreak >= 0) prefix.substring(lastBreak + 1) else prefix).takeIf { it.isNotBlank() }
        if (prev == null || lastBreak <= 0) return prev to null
        if (prefix[lastBreak] in charArrayOf('.', '।', '॥', '?', '!', '\n')) return prev to null
        val beforePrev = prefix.substring(0, lastBreak).trimEnd()
        if (beforePrev.isEmpty()) return prev to null
        val prevBreak = beforePrev.lastIndexOfAny(breakChars)
        val prevPrev = (if (prevBreak >= 0) beforePrev.substring(prevBreak + 1) else beforePrev).takeIf { it.isNotBlank() }
        return prev to prevPrev
    }
}

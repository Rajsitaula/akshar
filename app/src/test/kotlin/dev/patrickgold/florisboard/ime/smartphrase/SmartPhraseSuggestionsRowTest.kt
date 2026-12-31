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
package dev.patrickgold.florisboard.ime.smartphrase

import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.OperationUnit
import dev.patrickgold.florisboard.ime.nlp.DateSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.DateSuggestionRow
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyDecision
import dev.patrickgold.florisboard.ime.nlp.SmartPhraseSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionProvider
import dev.patrickgold.florisboard.ime.nlp.SuggestionRowStore
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.nepali.RomanizedComposingTracker
import dev.patrickgold.florisboard.ime.smartbar.AksharCandidatePresentation
import dev.patrickgold.florisboard.ime.smartbar.CandidateVisualRole
import dev.patrickgold.florisboard.ime.smartbar.CandidatesDisplayMode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SmartPhraseSuggestionsRowTest {
    private class StubProvider(override val providerId: String) : SuggestionProvider {
        override suspend fun create() = Unit
        override suspend fun preload(subtype: Subtype) = Unit
        override suspend fun destroy() = Unit
        override suspend fun suggest(
            subtype: Subtype,
            content: EditorContent,
            maxCandidateCount: Int,
            allowPossiblyOffensive: Boolean,
            isPrivateSession: Boolean,
            canUsePersonalData: Boolean,
        ): List<SuggestionCandidate> = emptyList()

        override suspend fun notifySuggestionAccepted(
            subtype: Subtype,
            candidate: SuggestionCandidate,
            isAutoCommitted: Boolean,
        ) = Unit

        override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) = Unit
        override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate) = false
        override suspend fun getListOfWords(subtype: Subtype, canUsePersonalData: Boolean) = emptyList<String>()
        override suspend fun getFrequencyForWord(subtype: Subtype, word: String, canUsePersonalData: Boolean) = 0.0
    }

    private val romanProvider = StubProvider("org.akshar.nlp.providers.nepali.romanized")
    private val latinProvider = StubProvider("org.florisboard.nlp.providers.latin")
    private val devanagariProvider = StubProvider("org.akshar.nlp.providers.nepali.devanagari")

    private val sickPhrase = SmartPhrase(
        id = 1L,
        text = "मलाई आज सञ्चो छैन ।",
        nepaliShortcut = "मसछ",
        romanShortcut = "ias",
    )
    private val sickCandidate = SmartPhraseSuggestionCandidate(SmartPhraseMatch(sickPhrase, "ias"))

    private fun word(
        text: String,
        provider: SuggestionProvider? = romanProvider,
        autoCommit: Boolean = false,
    ) = WordSuggestionCandidate(
        text = text,
        isEligibleForAutoCommit = autoCommit,
        sourceProvider = provider,
    )

    @Test
    fun `candidate keeps exact text, never learns, and is never eligible for auto commit`() {
        val raw = "  Line one\nLine two 🙏🏽  "
        val phrase = SmartPhrase(id = 9L, text = raw, romanShortcut = "sig")
        val candidate = SmartPhraseSuggestionCandidate(SmartPhraseMatch(phrase, "sig"))
        assertEquals(raw, candidate.text.toString())
        assertNull(candidate.secondaryText)
        assertNull(candidate.sourceProvider)
        assertNull(candidate.icon)
        assertFalse(candidate.isEligibleForAutoCommit)
        assertFalse(candidate.isEligibleForUserRemoval)
    }

    @Test
    fun `smart phrase comes first before words, dates, and emoji and works when base row is empty`() {
        val today = 20_817L
        val words = listOf(word("आज", romanProvider, autoCommit = true), word("aaja", romanProvider))
        val dates = DateSuggestionRow.candidatesFor("aaja", today, englishOnly = false, reading = "आज")
        val emoji = listOf(word("E", null))
        val baseRow = DateSuggestionRow.build("aaja", words, dates, emoji, isTransliterated = true)
        val withPhrase = SmartPhraseSuggestionsRow.buildRow(sickCandidate, baseRow)

        assertEquals(sickCandidate, withPhrase.first())
        assertEquals(baseRow, withPhrase.drop(1))
        assertTrue(withPhrase.any { it is DateSuggestionCandidate })

        // When the word pipeline yields nothing (e.g. /home or provider failure), the phrase still appears.
        val onlyPhrase = SmartPhraseSuggestionsRow.buildRow(sickCandidate, emptyList())
        assertEquals(listOf(sickCandidate), onlyPhrase)

        // When no phrase matches, the row is untouched.
        assertSame(baseRow, SmartPhraseSuggestionsRow.buildRow(null, baseRow))
    }

    @Test
    fun `space, enter, and punctuation auto-commit behaves identically with or without smart phrase`() {
        val storeWithout = SuggestionRowStore()
        val storeWith = SuggestionRowStore()
        val key = SuggestionRowStore.Key(
            subtypeId = 1L,
            composing = "ias",
            previousWords = null to null,
            canUsePersonalData = true,
            overlayVersion = 1L,
        )

        // Stage 1 (rule-based) and Stage 2 (neural refined) Romanized rows.
        val stage1Words = listOf(word("इआस", romanProvider, autoCommit = true), word("ias", romanProvider))
        val stage2Words = listOf(word("आइएस", romanProvider, autoCommit = true), word("ias", romanProvider))
        val seq1 = storeWithout.newRequest()
        val seq2 = storeWith.newRequest()
        storeWithout.publish(seq1, 1L, key, stage1Words)
        storeWith.publish(seq2, 1L, key, SmartPhraseSuggestionsRow.buildRow(sickCandidate, stage1Words))

        assertEquals(
            SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(
                storeWithout.freshRow(key),
                romanProvider.providerId,
            ),
            SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(
                storeWith.freshRow(key),
                romanProvider.providerId,
            ),
        )
        assertEquals(
            AutoCommitRowLookup.Resolved(stage1Words[0]),
            SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(
                storeWith.freshRow(key),
                romanProvider.providerId,
            ),
        )

        storeWithout.refine(seq1, stage2Words) { it(); true }
        storeWith.refine(seq2, SmartPhraseSuggestionsRow.buildRow(sickCandidate, stage2Words)) { it(); true }
        assertEquals(
            AutoCommitRowLookup.Resolved(stage2Words[0]),
            SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(
                storeWith.freshRow(key),
                romanProvider.providerId,
            ),
        )

        // Romanized verbatim-only row (e.g. /home): Space must NOT expand the Smart Phrase.
        val verbatimRow = SmartPhraseSuggestionsRow.buildRow(
            sickCandidate,
            listOf(word("/home", romanProvider, autoCommit = false)),
        )
        assertEquals(
            AutoCommitRowLookup.Resolved(null),
            SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(verbatimRow, romanProvider.providerId),
        )

        // Provider threw or returned empty: falls back to sync and never auto-commits the phrase.
        assertEquals(
            AutoCommitRowLookup.FallbackToSync,
            SmartPhraseSuggestionsRow.selectAutoCommitFromFreshRow(
                listOf(sickCandidate),
                romanProvider.providerId,
            ),
        )

        // Non-Romanized English with autocorrect ON and OFF.
        val englishAuto = word("the", latinProvider, autoCommit = true)
        val englishRow = SmartPhraseSuggestionsRow.buildRow(
            sickCandidate,
            listOf(englishAuto, word("teh", latinProvider)),
        )
        assertEquals(
            englishAuto,
            SmartPhraseSuggestionsRow.selectAutoCommitFromCandidates(
                englishRow,
                latinProvider.providerId,
                autoCorrectEnabled = true,
            ),
        )
        assertNull(
            SmartPhraseSuggestionsRow.selectAutoCommitFromCandidates(
                englishRow,
                latinProvider.providerId,
                autoCorrectEnabled = false,
            ),
        )

        // Non-Romanized Devanagari (never auto-commits).
        val devRow = SmartPhraseSuggestionsRow.buildRow(
            sickCandidate,
            listOf(word("मसला", devanagariProvider, autoCommit = false)),
        )
        assertNull(
            SmartPhraseSuggestionsRow.selectAutoCommitFromCandidates(
                devRow,
                devanagariProvider.providerId,
                autoCorrectEnabled = true,
            ),
        )
    }

    @Test
    fun `store changes update the visible row in SuggestionRowStore without losing words or fresh key`() {
        val store = SuggestionRowStore()
        val key = SuggestionRowStore.Key(
            subtypeId = 1L,
            composing = "ias",
            previousWords = null to null,
            canUsePersonalData = true,
            overlayVersion = 1L,
        )
        val words = listOf(word("इआस", romanProvider, autoCommit = true), word("ias", romanProvider))
        store.publish(store.newRequest(), 1L, key, words)

        // Add phrase -> appears at index 0 immediately while preserving words and fresh key.
        assertTrue(store.updateSmartPhrase(1L, sickCandidate))
        assertEquals(listOf(sickCandidate) + words, store.candidatesFor(1L))
        assertEquals(listOf(sickCandidate) + words, store.freshRow(key))

        // Unrelated change (same match) -> no-op.
        assertFalse(store.updateSmartPhrase(1L, sickCandidate))

        // Edit phrase text -> updated immediately.
        val edited = SmartPhraseSuggestionCandidate(
            SmartPhraseMatch(sickPhrase.copy(text = "आज मलाई सन्चो छैन"), "ias"),
        )
        assertTrue(store.updateSmartPhrase(1L, edited))
        assertEquals(listOf(edited) + words, store.candidatesFor(1L))

        // Delete phrase -> removed immediately, words & fresh key intact.
        assertTrue(store.updateSmartPhrase(1L, null))
        assertEquals(words, store.candidatesFor(1L))
        assertEquals(words, store.freshRow(key))

        // Undo restore -> back at index 0 immediately.
        assertTrue(store.updateSmartPhrase(1L, edited))
        assertEquals(listOf(edited) + words, store.candidatesFor(1L))

        // Different subtype before first suggest -> publishes Smart Phrase cleanly.
        assertTrue(store.updateSmartPhrase(2L, sickCandidate))
        assertEquals(listOf(sickCandidate), store.candidatesFor(2L))
    }

    @Test
    fun `presentation classifies Smart Phrase, previews cleanly, and hides secondary text`() {
        val multiline = SmartPhraseSuggestionCandidate(
            SmartPhraseMatch(SmartPhrase(4L, "Hello\n\tWorld   🙏🏽", romanShortcut = "hw"), "hw"),
        )
        assertEquals(CandidateVisualRole.SMART_PHRASE, AksharCandidatePresentation.classifyRole(multiline))
        assertEquals("Hello World 🙏🏽", AksharCandidatePresentation.formatDisplayLabel(multiline))
        for (mode in CandidatesDisplayMode.entries) {
            assertFalse(AksharCandidatePresentation.shouldShowSecondaryText(multiline, displayMode = mode))
        }
    }

    @Test
    fun `shadow buffer content from RomanizedComposingTracker matches, validates, and clears on commit`() {
        val tracker = RomanizedComposingTracker()
        val index = SmartPhraseIndex(
            listOf(
                sickPhrase,
                SmartPhrase(2L, "Kathmandu, Nepal", romanShortcut = "/home"),
            ),
        )

        // Type "/home" in a selection-less editor using the shadow tracker.
        for (ch in "at /home") tracker.onTextCommitted(ch.toString())
        val content = assertNotNull(tracker.syntheticEditorContent())
        val match = assertNotNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = content,
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
                isNoLearningField = false,
            ),
        )
        assertEquals("/home", match.typed)
        assertEquals("Kathmandu, Nepal", match.phrase.text)

        assertEquals(
            SmartPhraseCommitTarget.ShadowBuffer(deleteLength = 5),
            SmartPhraseSuggestions.resolveCommitTarget(
                content = EditorContent.Unspecified,
                isRawInputEditor = false,
                isShadowFallbackActive = true,
                shadowToken = tracker.currentToken,
                typed = match.typed,
                text = match.phrase.text,
            ),
        )

        // Backspace makes the previously shown match stale and rejected.
        tracker.onBackspace(OperationUnit.CHARACTERS)
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = EditorContent.Unspecified,
                isRawInputEditor = false,
                isShadowFallbackActive = true,
                shadowToken = tracker.currentToken,
                typed = match.typed,
                text = match.phrase.text,
            ),
        )

        // Retype 'e', commit via shadow buffer, and confirm shadow token clears cleanly.
        tracker.onTextCommitted("e")
        tracker.onCandidateCommitted(match.phrase.text, replacedLength = match.typed.length)
        assertNull(tracker.syntheticEditorContent())
    }

    @Test
    fun `live store add, edit, delete, and undo drive SuggestionRowStore immediately`(@TempDir dir: File) {
        val phraseStore = SmartPhraseStore(dir).apply { runBlocking { load() } }
        val rowStore = SuggestionRowStore()
        val words = listOf(word("इआस", romanProvider, autoCommit = true), word("ias", romanProvider))
        val key = SuggestionRowStore.Key(1L, "ias", null to null, canUsePersonalData = true, overlayVersion = 1L)
        val content = EditorContent(
            text = "ias",
            offset = 0,
            localSelection = dev.patrickgold.florisboard.ime.editor.EditorRange.cursor(3),
            localComposing = dev.patrickgold.florisboard.ime.editor.EditorRange(0, 3),
            localCurrentWord = dev.patrickgold.florisboard.ime.editor.EditorRange(0, 3),
        )
        rowStore.publish(rowStore.newRequest(), 1L, key, words)

        fun sync() {
            val candidate = SmartPhraseSuggestions.match(
                index = phraseStore.index.value,
                content = content,
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
                isNoLearningField = false,
            )?.let(::SmartPhraseSuggestionCandidate)
            rowStore.updateSmartPhrase(1L, candidate)
        }

        val added = (runBlocking {
            phraseStore.add(SmartPhraseDraft("मलाई आज सञ्चो छैन ।", "मसछ", "ias"))
        } as SmartPhraseResult.Saved).phrase
        sync()
        assertEquals("मलाई आज सञ्चो छैन ।", rowStore.candidatesFor(1L).first().text.toString())

        runBlocking { phraseStore.update(added.id, SmartPhraseDraft("सन्चो छैन आज", "मसछ", "ias")) }
        sync()
        assertEquals("सन्चो छैन आज", rowStore.candidatesFor(1L).first().text.toString())

        val deleted = assertNotNull(runBlocking { phraseStore.delete(added.id) })
        sync()
        assertEquals(words, rowStore.candidatesFor(1L))

        runBlocking { phraseStore.restore(deleted) }
        sync()
        assertEquals("सन्चो छैन आज", rowStore.candidatesFor(1L).first().text.toString())
    }
}

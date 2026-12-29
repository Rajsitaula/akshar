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

import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.personalization.PersonalizationStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Learning of Romanized choices as the keyboard does it: the candidates are the ones the provider
 * builds for the strip, a tap or an automatic commit goes through the provider's own recording
 * helper, and what was learned is written and read back by [PersonalizationStore], the way the
 * application does at a restart. The inputs are taken from the engine, not from a word list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RomanizedChoiceGlueTest {
    private val lexicon = NepaliCoreLexicon.default()
    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = EnglishWordEngine.builtIn(),
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    private fun row(input: String, overlay: UserLexiconOverlay?): List<TransliterationCandidate> =
        transliterator.transliterate(input, maxCandidates = 8, overlay = overlay)

    private fun devanagari(row: List<TransliterationCandidate>): List<String> =
        row.filter { !it.isVerbatim && it.text.none { c -> c in '\u0966'..'\u096F' } }.map { it.text }

    /** Inputs whose row leads with a Devanagari word and offers at least three of them. */
    private val inputs: List<String> = run {
        val found = LinkedHashSet<String>()
        for (entry in lexicon.topEntries(3_000)) {
            if (found.size >= 40) break
            val roman = RomanizedNepaliTransliterator.romanizeDevanagari(entry.word).lowercase()
            if (roman.length !in 2..14 || roman.any { it !in 'a'..'z' }) continue
            val shown = row(roman, null)
            if (shown.firstOrNull()?.isVerbatim == false && devanagari(shown).size >= 3) found.add(roman)
        }
        found.toList()
    }

    /** The candidate of the strip for [word], as `NepaliRomanizedProvider.toRow` builds it. */
    private fun candidate(typed: String, word: String, auto: Boolean = false) = WordSuggestionCandidate(
        text = word,
        secondaryText = typed,
        confidence = 0.5,
        isEligibleForAutoCommit = auto,
        isEligibleForUserRemoval = true,
        rawTypedText = typed,
    )

    private fun UserLexiconOverlay.accept(typed: String, word: String, auto: Boolean = false) {
        recordCommittedWord(word)
        NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
            candidate = candidate(typed, word, auto),
            accepted = word,
            isAutoCommitted = auto,
            overlay = this,
            transliterator = transliterator,
            epochDay = 20_000L,
        )
    }

    /** A store as the application builds it: no counts of typed words in the file. */
    private fun TestScope.store(directory: File, overlay: UserLexiconOverlay): PersonalizationStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return PersonalizationStore(
            directory = directory,
            overlay = overlay,
            isEnabled = { true },
            readLastDecayEpochDay = { 20_000L },
            writeLastDecayEpochDay = { },
            ioDispatcher = dispatcher,
            // Not `backgroundScope`: `advanceUntilIdle()` does not run work only that scope waits for.
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            epochDayProvider = { 20_000L },
            persistUsageHistory = false,
        )
    }

    private inline fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("akshar-romanized-choice-test-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the engine offers enough ambiguous inputs`() {
        assertTrue(inputs.size >= 30, "only ${inputs.size} inputs: $inputs")
    }

    @Test
    fun `three taps on a lower candidate make it first and what Space commits`() {
        for (input in inputs) {
            val before = row(input, null)
            val tapped = devanagari(before)[1]
            val overlay = UserLexiconOverlay()
            overlay.accept(input, tapped)
            assertEquals(before.first().text, row(input, overlay).first().text, "'$input' after one tap")
            repeat(2) { overlay.accept(input, tapped) }
            val after = row(input, overlay)
            assertEquals(tapped, after.first().text, "'$input' after three taps: ${devanagari(after)}")
            assertEquals(tapped, after.firstOrNull { it.isAutoCommit }?.text, "Space for '$input'")
        }
    }

    @Test
    fun `automatic commits teach nothing however often they happen`() {
        for (input in inputs) {
            val before = row(input, null)
            val overlay = UserLexiconOverlay()
            repeat(20) { overlay.accept(input, devanagari(before)[0], auto = true) }
            assertTrue(overlay.romanizedPreferences(input).isEmpty(), "'$input' learned from automatic commits")
            assertEquals(before.map { it.text }, row(input, overlay).map { it.text }, "'$input'")
        }
    }

    @Test
    fun `taps on a capitalised or upper case word teach the same choice`() {
        for (input in inputs) {
            val tapped = devanagari(row(input, null))[1]
            val overlay = UserLexiconOverlay()
            overlay.accept(input.replaceFirstChar { it.uppercaseChar() }, tapped)
            overlay.accept(input.uppercase(), tapped)
            overlay.accept(input, tapped)
            assertEquals(3, overlay.romanizedPreferences(input).single().acceptCount, "'$input'")
            assertEquals(tapped, row(input, overlay).first().text, "'$input'")
        }
    }

    @Test
    fun `a learned choice is still first after the keyboard restarts`() = runTest {
        withTempDir { root ->
            val directory = File(root, PersonalizationStore.DIRECTORY_NAME)
            val overlay = UserLexiconOverlay()
            for (input in inputs) repeat(3) { overlay.accept(input, devanagari(row(input, null))[1]) }
            val writer = store(directory, overlay)
            writer.markDirty()
            advanceUntilIdle()
            assertTrue(writer.dataFile.isFile, "the choices were written")
            val written = writer.dataFile.readText(Charsets.UTF_8)
            assertFalse(written.lineSequence().any { it.startsWith("usage\t") }, "typed word counts are not written")
            assertFalse(written.lineSequence().any { it.startsWith("bigram\t") }, "word pairs are not written")

            val restarted = UserLexiconOverlay()
            store(directory, restarted).loadIfEnabled()
            advanceUntilIdle()
            for (input in inputs) {
                val tapped = devanagari(row(input, null))[1]
                val after = row(input, restarted)
                assertEquals(tapped, after.first().text, "'$input' after the restart: ${devanagari(after)}")
                assertEquals(tapped, after.firstOrNull { it.isAutoCommit }?.text, "Space for '$input'")
            }
        }
    }

    @Test
    fun `clearing learned data removes the file and every choice`() = runTest {
        withTempDir { root ->
            val directory = File(root, PersonalizationStore.DIRECTORY_NAME)
            val overlay = UserLexiconOverlay()
            for (input in inputs) repeat(3) { overlay.accept(input, devanagari(row(input, null))[1]) }
            val writer = store(directory, overlay)
            writer.flushNow()
            advanceUntilIdle()
            assertTrue(writer.dataFile.isFile)

            writer.clearLearnedData()
            advanceUntilIdle()
            assertFalse(writer.dataFile.exists(), "the file is gone")
            for (input in inputs) {
                assertEquals(row(input, null).map { it.text }, row(input, overlay).map { it.text }, "'$input'")
            }
            val restarted = UserLexiconOverlay()
            store(directory, restarted).loadIfEnabled()
            advanceUntilIdle()
            assertTrue(restarted.snapshot.isEmpty, "nothing comes back after a restart")
        }
    }
}

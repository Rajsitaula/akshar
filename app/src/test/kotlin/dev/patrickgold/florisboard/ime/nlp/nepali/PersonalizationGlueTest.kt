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

import dev.patrickgold.florisboard.ime.dictionary.DictionaryManager
import dev.patrickgold.florisboard.ime.dictionary.UserDictionaryEntry
import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pure JVM tests for step B Android personalization glue (no Android framework calls):
 * - Cross-locale manual dictionary hydration without evicting other languages or learned words
 * - Explicit tap vs auto-commit Romanized preference plumbing and revert rejection
 */
class PersonalizationGlueTest {

    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = NepaliCoreLexicon.default(),
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    @Test
    fun `manual dictionary hydration keeps Nepali English and all-language entries without cross-locale eviction`() {
        val overlay = UserLexiconOverlay()
        overlay.addLearnedWord("साहित्यपोको", frequency = 160, localeTag = "ne", confirmCount = 3, lastUsedEpochDay = 100L)

        val initialEntries = listOf(
            UserDictionaryEntry(id = 1, word = "सितौला", freq = 200, locale = "ne_NP", shortcut = "सिन"),
            UserDictionaryEntry(id = 2, word = "Akshar", freq = 180, locale = "en_US", shortcut = "aks"),
            UserDictionaryEntry(id = 3, word = "नमस्कारम्", freq = 150, locale = null, shortcut = null),
            UserDictionaryEntry(id = 4, word = "PokharaLab", freq = 150, locale = null, shortcut = null),
        )

        val (syncedWords1, syncedShortcuts1) = AksharLinguisticsStore.applyManualDictionaryEntries(
            overlay = overlay,
            entries = initialEntries,
            previousWords = emptyMap(),
            previousShortcuts = emptyMap(),
        )

        // All locales stay present simultaneously with their own locale tags.
        assertEquals("ne_NP", overlay.personalWord("सितौला")?.localeTag)
        assertEquals("en_US", overlay.personalWord("Akshar")?.localeTag)
        assertEquals("ne", overlay.personalWord("नमस्कारम्")?.localeTag)
        // Untagged ("All languages") Latin entries are "und", never English.
        assertEquals("und", overlay.personalWord("PokharaLab")?.localeTag)
        assertEquals("सितौला", overlay.expansionFor("सिन"))
        assertEquals("Akshar", overlay.expansionFor("aks"))
        // Auto-learned word stays untouched.
        assertTrue(overlay.personalWord("साहित्यपोको")?.isExplicit == false)

        // Deleting only one manual English word removes only that word and its shortcut.
        val afterDelete = initialEntries.filterNot { it.word == "Akshar" }
        AksharLinguisticsStore.applyManualDictionaryEntries(
            overlay = overlay,
            entries = afterDelete,
            previousWords = syncedWords1,
            previousShortcuts = syncedShortcuts1,
        )

        assertFalse(overlay.isPersonalWord("Akshar"))
        assertEquals(null, overlay.expansionFor("aks"))
        assertTrue(overlay.isPersonalWord("सितौला"))
        assertTrue(overlay.isPersonalWord("नमस्कारम्"))
        assertTrue(overlay.isPersonalWord("PokharaLab"))
        assertTrue(overlay.isPersonalWord("साहित्यपोको"))
    }

    @Test
    fun `supported user entry locale filter includes Nepali English all-languages and active locale`() {
        assertTrue(DictionaryManager.isSupportedUserEntryLocale(null))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale(""))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale("ne"))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale("ne_NP"))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale("ne-NP"))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale("en"))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale("en_US"))
        assertFalse(DictionaryManager.isSupportedUserEntryLocale("fr_FR"))
        assertTrue(DictionaryManager.isSupportedUserEntryLocale("fr_FR", activeLanguage = "fr"))
    }

    @Test
    fun `explicit tap records Romanized preference while auto-commit only refreshes active recency`() {
        val overlay = UserLexiconOverlay()
        val devaCandidate = WordSuggestionCandidate(
            text = "काठमाडौँ",
            secondaryText = "kathmandu",
            confidence = 0.9,
            isEligibleForAutoCommit = true,
            isEligibleForUserRemoval = true,
            rawTypedText = "kathmandu",
        )

        // Auto-commit never creates a preference.
        NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
            candidate = devaCandidate,
            accepted = "काठमाडौँ",
            isAutoCommitted = true,
            overlay = overlay,
            transliterator = transliterator,
            epochDay = 20_000L,
        )
        assertTrue(overlay.romanizedPreferences("kathmandu").isEmpty())

        // Two explicit taps activate the preference.
        repeat(2) {
            NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
                candidate = devaCandidate,
                accepted = "काठमाडौँ",
                isAutoCommitted = false,
                overlay = overlay,
                transliterator = transliterator,
                epochDay = 20_001L,
            )
        }
        val active = overlay.romanizedPreferences("kathmandu").singleOrNull()
        assertNotNull(active)
        assertTrue(active.isActive)
        assertEquals(2, active.acceptCount)
        assertEquals(20_001L, active.lastUsedEpochDay)

        // Subsequent auto-commit only refreshes lastUsedEpochDay without incrementing acceptCount.
        NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
            candidate = devaCandidate,
            accepted = "काठमाडौँ",
            isAutoCommitted = true,
            overlay = overlay,
            transliterator = transliterator,
            epochDay = 20_010L,
        )
        val refreshed = overlay.romanizedPreferences("kathmandu").single()
        assertEquals(2, refreshed.acceptCount)
        assertEquals(20_010L, refreshed.lastUsedEpochDay)

        // Verbatim tap (rawTypedText == null, isEligibleForUserRemoval == false) records verbatim preference.
        val verbatimCandidate = WordSuggestionCandidate(
            text = "reply",
            secondaryText = null,
            confidence = 0.5,
            isEligibleForAutoCommit = false,
            isEligibleForUserRemoval = false,
            rawTypedText = null,
        )
        repeat(2) {
            NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
                candidate = verbatimCandidate,
                accepted = "reply",
                isAutoCommitted = false,
                overlay = overlay,
                transliterator = transliterator,
                epochDay = 20_002L,
            )
        }
        assertTrue(overlay.prefersVerbatimRoman("reply"))

        // Next-word prediction (rawTypedText == null, isEligibleForUserRemoval == true) never records a preference.
        val nextWordCandidate = WordSuggestionCandidate(
            text = "नाम",
            secondaryText = null,
            confidence = 0.8,
            isEligibleForAutoCommit = false,
            isEligibleForUserRemoval = true,
            rawTypedText = null,
        )
        NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
            candidate = nextWordCandidate,
            accepted = "नाम",
            isAutoCommitted = false,
            overlay = overlay,
            transliterator = transliterator,
            epochDay = 20_003L,
        )
        assertTrue(overlay.romanizedPreferences("नाम").isEmpty())

        // Revert records both correction rejection and Romanized preference rejection.
        NepaliRomanizedProvider.recordRejectionForReverted(
            candidate = devaCandidate,
            overlay = overlay,
            epochDay = 20_011L,
        )
        assertEquals(1, overlay.rejectionCount("kathmandu", "काठमाडौँ"))
        assertEquals(1, overlay.romanizedPreferences("kathmandu").single().rejectCount)
    }
}

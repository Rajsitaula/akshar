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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.akshar.linguistics.TieredTestLexicons.row
import org.akshar.linguistics.morph.NepaliMorphology

/**
 * The lexicon's table of word analyses holds words that were asked about, among them the candidate
 * words of what the user typed. A keyboard empties it at the end of an input session through
 * [NepaliCoreLexicon.clearRecognitionCache]; these tests say which tables that call reaches.
 */
class RecognitionCacheSessionTest {

    private val rows = listOf(
        row("घर", LexiconTier.COMMON, 700),
        row("पानी", LexiconTier.COMMON, 650),
        row("बाटो", LexiconTier.COMMON, 500),
    )

    @Test
    fun clearingEmptiesTheTableOfTheLexiconInEitherStorageForm() {
        for ((name, lexicon) in TieredTestLexicons.both(rows)) {
            lexicon.clearRecognitionCache()
            assertEquals(0, lexicon.recognitionCacheSize(), name)
            NepaliMorphology.recognise("घरलाई", lexicon)
            NepaliMorphology.recognise("पानीमा", lexicon)
            NepaliMorphology.recognise("कखग", lexicon)
            assertEquals(3, lexicon.recognitionCacheSize(), name)
            lexicon.clearRecognitionCache()
            assertEquals(0, lexicon.recognitionCacheSize(), name)
            // The table is a memory only: the answers are the same after it was emptied.
            assertTrue(NepaliMorphology.recognise("घरलाई", lexicon).isForm, name)
            lexicon.clearRecognitionCache()
        }
    }

    @Test
    fun aLexiconMadeFromAnotherHasItsOwnTableAndClearingItReachesBack() {
        val base = TieredTestLexicons.core(rows)
        val aliases = LexiconAliasTable.parse(TieredTestLexicons.aliasFile(Triple("बाटा", "बाटो", "misspelling")))
        assertTrue(!aliases.isEmpty)
        val more = listOf(row("किताब", LexiconTier.COMMON, 600))
        val made = listOf(
            "aliases" to base.withAliases(aliases),
            "eligibility" to base.withEligibility(LexiconEligibilityConfig.TIERS_OFF),
            "binary index" to AksharDictionaryLoader.loadNepaliBinaryLexicon(AksharBinaryLexicon.encode(more), base),
            "merged" to AksharDictionaryLoader.mergeIntoNepaliLexicon(base, more),
        )
        for ((name, derived) in made) {
            assertTrue(derived !== base, name)
            // Typed while only the base existed, as before the dictionary of an app has loaded.
            NepaliMorphology.recognise("घरलाई", base)
            assertEquals(1, base.recognitionCacheSize(), name)
            // Not copied: the new lexicon's own table is empty. Its count includes the base's table.
            assertEquals(0, derived.recognitionCache.size(), name)
            assertEquals(1, derived.recognitionCacheSize(), name)
            // Not shared: what is asked of the new lexicon is remembered there only.
            NepaliMorphology.recognise("पानीमा", derived)
            assertEquals(1, derived.recognitionCache.size(), name)
            assertEquals(1, base.recognitionCache.size(), name)
            assertEquals(2, derived.recognitionCacheSize(), name)
            // Clearing the lexicon the keyboard holds now empties both.
            derived.clearRecognitionCache()
            assertEquals(0, derived.recognitionCacheSize(), name)
            assertEquals(0, base.recognitionCacheSize(), name)
            // The other direction is not reached: the base does not know what was made from it.
            NepaliMorphology.recognise("पानीमा", derived)
            base.clearRecognitionCache()
            assertEquals(1, derived.recognitionCacheSize(), name)
            derived.clearRecognitionCache()
        }
    }

    @Test
    fun clearingTheLoadedLexiconEmptiesWhatTheRuleEngineFilledBeforeAndAfterLoading() {
        // The order of an app: engines on the starter lexicon first, then on the loaded one, which
        // is a binary index over the starter with the alias table attached.
        val starter = TieredTestLexicons.core(rows)
        val early = RomanizedNepaliTransliterator(starter, null, TransliterationEnhancementConfig.ARCHITECTURE_A)
        early.transliterate("gharma", maxCandidates = 5)
        val filledEarly = starter.recognitionCacheSize()
        assertTrue(filledEarly > 0, "the rule engine remembers its candidate words in the lexicon's table")

        val words = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            AksharBinaryLexicon.encode(listOf(row("किताब", LexiconTier.COMMON, 600))), starter,
        )
        val loaded = AksharDictionaryLoader.attachAliases(
            words, TieredTestLexicons.aliasFile(Triple("बाटा", "बाटो", "misspelling")),
        )
        assertTrue(loaded !== words && words !== starter)
        val late = RomanizedNepaliTransliterator(loaded, null, TransliterationEnhancementConfig.ARCHITECTURE_A)
        late.transliterate("panima", maxCandidates = 5)
        assertTrue(loaded.recognitionCache.size() > 0)
        assertEquals(filledEarly, starter.recognitionCacheSize())
        assertTrue(loaded.recognitionCacheSize() > filledEarly)

        loaded.clearRecognitionCache()
        assertEquals(0, loaded.recognitionCacheSize())
        assertEquals(0, words.recognitionCacheSize())
        assertEquals(0, starter.recognitionCacheSize())
    }
}

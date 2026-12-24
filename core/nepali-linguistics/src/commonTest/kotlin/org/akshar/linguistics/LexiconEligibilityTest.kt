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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LexiconEligibilityTest {

    private fun flagsOf(tier: LexiconTier, low: Int = 0): Int = LexiconTier.withTier(low, tier)

    @Test
    fun tierCodeRoundTripsAndKeepsTheLowNibble() {
        val low = DictionaryRow.FLAG_SECONDARY_VARIANT or DictionaryRow.FLAG_COMPOUND
        for (tier in LexiconTier.entries) {
            val flags = flagsOf(tier, low)
            assertEquals(low, flags and 0x0F, "low nibble for $tier")
            assertEquals(tier.code, (flags shr LexiconTier.SHIFT) and LexiconTier.MASK)
            if (tier != LexiconTier.UNCLASSIFIED) assertEquals(tier, LexiconTier.ofFlags(flags))
        }
        val retiered = LexiconTier.withTier(flagsOf(LexiconTier.COMMON, low), LexiconTier.RARE)
        assertEquals(flagsOf(LexiconTier.RARE, low), retiered)
    }

    @Test
    fun filesWithoutTiersAreReadConservatively() {
        assertEquals(LexiconTier.COMMON, LexiconTier.ofFlags(0))
        assertEquals(LexiconTier.COMMON, LexiconTier.ofFlags(DictionaryRow.FLAG_SECONDARY_VARIANT))
        assertEquals(LexiconTier.RARE, LexiconTier.ofFlags(DictionaryRow.FLAG_EXTENDED_VOCABULARY))
        // A code written by a newer build than this reader.
        assertEquals(LexiconTier.UNVERIFIED, LexiconTier.ofFlags(0x0F shl LexiconTier.SHIFT))
    }

    @Test
    fun everyRealWordIsRecognizedAndFoundByLookup() {
        val real = LexiconTier.entries - setOf(LexiconTier.FRAGMENT, LexiconTier.MISSPELLING)
        for (tier in real) for (feature in LexiconFeature.entries) {
            assertTrue(LexiconEligibilityPolicy.ofTier(feature, tier).recognized, "$tier in $feature")
        }
        for (tier in real) {
            assertTrue(LexiconEligibilityPolicy.ofTier(LexiconFeature.DICTIONARY_LOOKUP, tier).isCandidate, "$tier")
        }
    }

    @Test
    fun rareAndUnverifiedWordsNeverReplaceInputAsOrdinaryCandidates() {
        for (tier in listOf(LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.UNVERIFIED)) {
            val correction = LexiconEligibilityPolicy.ofTier(LexiconFeature.AUTOCORRECTION, tier)
            assertTrue(correction.recognized, "$tier stays valid when typed")
            assertTrue(correction.use < CandidateUse.NORMAL, "$tier is not an ordinary correction")
            assertFalse(correction.correctable, "$tier is not corrected away")
            val prediction = LexiconEligibilityPolicy.ofTier(LexiconFeature.NEXT_WORD_PREDICTION, tier)
            assertEquals(CandidateUse.NEVER, prediction.use, "$tier is not predicted")
        }
        assertEquals(
            CandidateUse.NEVER,
            LexiconEligibilityPolicy.ofTier(LexiconFeature.AUTOCORRECTION, LexiconTier.UNVERIFIED).use,
        )
        assertEquals(
            CandidateUse.EXACT_ONLY,
            LexiconEligibilityPolicy.ofTier(LexiconFeature.TRANSLITERATION, LexiconTier.UNVERIFIED).use,
        )
    }

    @Test
    fun commonInflectedAndProperNounEntriesAreOrdinaryCandidatesEverywhere() {
        for (tier in listOf(LexiconTier.COMMON, LexiconTier.INFLECTED, LexiconTier.PROPER_NOUN)) {
            for (feature in LexiconFeature.entries) {
                val use = LexiconEligibilityPolicy.ofTier(feature, tier).use
                assertEquals(CandidateUse.NORMAL, use, "$tier in $feature")
            }
        }
    }

    @Test
    fun boundMarkersAreTokensButNeverStandaloneCorrectionsOrPredictions() {
        val tier = LexiconTier.BOUND_MARKER
        assertEquals(CandidateUse.NEVER, LexiconEligibilityPolicy.ofTier(LexiconFeature.AUTOCORRECTION, tier).use)
        assertEquals(CandidateUse.NEVER, LexiconEligibilityPolicy.ofTier(LexiconFeature.NEXT_WORD_PREDICTION, tier).use)
        assertEquals(CandidateUse.NORMAL, LexiconEligibilityPolicy.ofTier(LexiconFeature.TRANSLITERATION, tier).use)
        assertEquals(CandidateUse.NORMAL, LexiconEligibilityPolicy.ofTier(LexiconFeature.VOICE_RECOGNITION, tier).use)
        assertTrue(LexiconEligibilityPolicy.ofTier(LexiconFeature.AUTOCORRECTION, tier).recognized)
    }

    @Test
    fun fragmentsAndMisspellingsAreNeverProducedAndOnlyAutocorrectMayFixThem() {
        for (tier in listOf(LexiconTier.FRAGMENT, LexiconTier.MISSPELLING)) {
            for (feature in LexiconFeature.entries) {
                val e = LexiconEligibilityPolicy.ofTier(feature, tier)
                assertFalse(e.recognized, "$tier in $feature")
                assertEquals(CandidateUse.NEVER, e.use, "$tier in $feature")
                assertEquals(feature == LexiconFeature.AUTOCORRECTION, e.correctable, "$tier in $feature")
            }
        }
    }

    @Test
    fun offensiveWordsStayTypableButAreNotOfferedUnsolicited() {
        val flags = flagsOf(LexiconTier.COMMON, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE)
        for (feature in LexiconFeature.entries) {
            val e = LexiconEligibilityPolicy.of(feature, flags)
            assertTrue(e.recognized, "typed or spoken offensive word is respected in $feature")
            assertTrue(e.use <= CandidateUse.EXACT_ONLY, "no unsolicited offensive word in $feature")
        }
        for (feature in listOf(
            LexiconFeature.AUTOCORRECTION,
            LexiconFeature.NEXT_WORD_PREDICTION,
            LexiconFeature.GLIDE_TYPING,
        )) {
            assertEquals(CandidateUse.NEVER, LexiconEligibilityPolicy.of(feature, flags).use, "$feature")
        }
        for (feature in LexiconFeature.entries) {
            assertEquals(
                CandidateUse.NORMAL,
                LexiconEligibilityPolicy.of(feature, flags, allowOffensive = true).use,
                "user allowed offensive words in $feature",
            )
        }
    }

    @Test
    fun theOffensiveBitNeverMakesAnEntryMoreEligible() {
        for (tier in LexiconTier.entries) for (feature in LexiconFeature.entries) {
            val plain = LexiconEligibilityPolicy.of(feature, flagsOf(tier))
            val offensive = LexiconEligibilityPolicy.of(feature, flagsOf(tier, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE))
            assertTrue(offensive.use <= plain.use, "$tier in $feature")
            assertEquals(plain.recognized, offensive.recognized, "$tier in $feature")
        }
    }

    @Test
    fun recognizedAndCorrectableNeverHoldTogether() {
        for (tier in LexiconTier.entries) for (feature in LexiconFeature.entries) {
            val e = LexiconEligibilityPolicy.ofTier(feature, tier)
            assertFalse(e.recognized && e.correctable, "$tier in $feature")
        }
    }
}

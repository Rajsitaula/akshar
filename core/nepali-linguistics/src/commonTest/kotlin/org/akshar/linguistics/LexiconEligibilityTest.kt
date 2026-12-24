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

    @Test
    fun completingAStartedWordKeepsRareWordsReachableButNeverInventsUnverifiedOnes() {
        fun use(tier: LexiconTier) = LexiconEligibilityPolicy.ofTier(LexiconFeature.WORD_COMPLETION, tier).use
        assertEquals(CandidateUse.PENALIZED, use(LexiconTier.RARE))
        assertEquals(CandidateUse.PENALIZED, use(LexiconTier.REGIONAL))
        assertEquals(CandidateUse.PENALIZED, use(LexiconTier.BOUND_MARKER))
        assertEquals(CandidateUse.NEVER, use(LexiconTier.UNVERIFIED))
        assertEquals(CandidateUse.NEVER, use(LexiconTier.FRAGMENT))
        assertEquals(CandidateUse.NEVER, use(LexiconTier.MISSPELLING))
        val offensive = flagsOf(LexiconTier.COMMON, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE)
        assertEquals(
            CandidateUse.NEVER,
            LexiconEligibilityPolicy.of(LexiconFeature.WORD_COMPLETION, offensive).use,
        )
        // A bound marker may be glided, after ordinary words, but is never a prediction.
        assertEquals(
            CandidateUse.PENALIZED,
            LexiconEligibilityPolicy.ofTier(LexiconFeature.GLIDE_TYPING, LexiconTier.BOUND_MARKER).use,
        )
    }

    @Test
    fun aPersonalWordOutranksItsTierButNotTheOffensiveRule() {
        for (tier in LexiconTier.entries) for (feature in LexiconFeature.entries) {
            val e = LexiconEligibilityPolicy.ofPersonal(feature, flagsOf(tier))
            assertTrue(e.recognized, "$tier in $feature")
            assertEquals(CandidateUse.NORMAL, e.use, "$tier in $feature")
            assertFalse(e.correctable, "$tier in $feature")
        }
        val offensive = flagsOf(LexiconTier.RARE, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE)
        assertEquals(
            CandidateUse.NEVER,
            LexiconEligibilityPolicy.ofPersonal(LexiconFeature.NEXT_WORD_PREDICTION, offensive).use,
        )
        assertEquals(
            CandidateUse.NORMAL,
            LexiconEligibilityPolicy.ofPersonal(
                LexiconFeature.NEXT_WORD_PREDICTION,
                offensive,
                allowOffensive = true,
            ).use,
        )
    }

    @Test
    fun withTiersOffOnlyTheExtendedAndOffensiveBitsAreRead() {
        val extended = DictionaryRow.FLAG_EXTENDED_VOCABULARY
        for (tier in LexiconTier.entries) for (feature in LexiconFeature.entries) {
            val plain = LexiconEligibilityPolicy.withoutTiers(feature, flagsOf(tier))
            assertTrue(plain.recognized, "$tier in $feature")
            assertEquals(CandidateUse.NORMAL, plain.use, "$tier in $feature")
            val ext = LexiconEligibilityPolicy.withoutTiers(feature, flagsOf(tier, extended))
            assertTrue(ext.recognized, "$tier in $feature")
            val untouched = feature == LexiconFeature.NEXT_WORD_PREDICTION ||
                feature == LexiconFeature.DICTIONARY_LOOKUP
            val expected = if (untouched) CandidateUse.NORMAL else CandidateUse.PENALIZED
            assertEquals(expected, ext.use, "$tier in $feature")
        }
        val offensive = flagsOf(LexiconTier.COMMON, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE)
        assertEquals(
            CandidateUse.NEVER,
            LexiconEligibilityPolicy.withoutTiers(LexiconFeature.AUTOCORRECTION, offensive).use,
        )
    }

    @Test
    fun theConfigurationSwitchChoosesBetweenTheTwoReadings() {
        val on = LexiconEligibilityConfig.DEFAULT
        val off = LexiconEligibilityConfig.TIERS_OFF
        assertTrue(on.tierEligibility)
        assertFalse(off.tierEligibility)
        // Everything but the switch is the same, so an ablation changes one thing.
        assertEquals(on, off.copy(tierEligibility = true))
        for (flags in 0..0xFF) for (feature in LexiconFeature.entries) {
            val label = "$flags in $feature"
            assertEquals(LexiconEligibilityPolicy.of(feature, flags), on.of(feature, flags), label)
            assertEquals(LexiconEligibilityPolicy.withoutTiers(feature, flags), off.of(feature, flags), label)
            assertEquals(LexiconEligibilityPolicy.rankClass(flags), on.rankClass(flags), "$flags")
        }
        val unverified = flagsOf(LexiconTier.UNVERIFIED)
        assertEquals(LexiconTier.UNVERIFIED, on.tierOf(unverified))
        assertEquals(LexiconTier.COMMON, off.tierOf(unverified))
        assertEquals(0, off.rankClass(unverified))
        assertEquals(1, off.rankClass(flagsOf(LexiconTier.COMMON, DictionaryRow.FLAG_EXTENDED_VOCABULARY)))
    }

    @Test
    fun aFileWithoutTierCodesReadsTheSameWithTheSwitchOnOrOffExceptForPrediction() {
        // Today's shipped lexicon has no tier codes. Wherever a word is produced, the two readings
        // must agree on it, so turning tiers on changes nothing until the data carries tiers.
        val on = LexiconEligibilityConfig.DEFAULT
        val off = LexiconEligibilityConfig.TIERS_OFF
        for (low in 0..0x0F) {
            for (feature in LexiconFeature.entries) {
                if (feature == LexiconFeature.NEXT_WORD_PREDICTION) continue
                assertEquals(off.of(feature, low), on.of(feature, low), "flags $low in $feature")
                assertEquals(off.of(feature, low, true), on.of(feature, low, true), "flags $low in $feature")
            }
            assertEquals(off.rankClass(low), on.rankClass(low), "flags $low")
        }
    }

    @Test
    fun poolOrderPutsOrdinaryCandidatesFirstAndUnproducibleEntriesLast() {
        fun rank(tier: LexiconTier) = LexiconEligibilityPolicy.rankClass(flagsOf(tier))
        val first = listOf(
            LexiconTier.COMMON,
            LexiconTier.INFLECTED,
            LexiconTier.PROPER_NOUN,
            LexiconTier.BOUND_MARKER,
        )
        for (tier in first) assertEquals(0, rank(tier), "$tier")
        assertEquals(1, rank(LexiconTier.RARE))
        assertEquals(1, rank(LexiconTier.REGIONAL))
        assertTrue(rank(LexiconTier.UNVERIFIED) > rank(LexiconTier.RARE))
        assertTrue(rank(LexiconTier.MISSPELLING) > rank(LexiconTier.UNVERIFIED))
        assertEquals(rank(LexiconTier.FRAGMENT), rank(LexiconTier.MISSPELLING))
    }

    @Test
    fun tierCodesOfTwoSourcesAreMergedAsNumbersNeverAsBits() {
        val rare = flagsOf(LexiconTier.RARE)
        val regional = flagsOf(LexiconTier.REGIONAL)
        // OR-ing the two codes (2 and 4) would give 6, a bound marker.
        fun merged(primary: Int, secondary: Int): LexiconTier =
            LexiconTier.ofFlags(LexiconTier.mergeFlags(primary, secondary, extended = false))
        assertEquals(LexiconTier.RARE, merged(rare, regional))
        assertEquals(LexiconTier.REGIONAL, merged(regional, rare))
        // A source without a code yields to the one that has one, whichever comes first.
        assertEquals(LexiconTier.RARE, merged(0, rare))
        assertEquals(LexiconTier.RARE, merged(rare, 0))
        assertEquals(0, LexiconTier.mergedTierBits(0, 0))
        // The low bits are OR-ed, except the extended bit, which the caller decides.
        val mixed = LexiconTier.mergeFlags(
            rare or DictionaryRow.FLAG_POSSIBLY_OFFENSIVE or DictionaryRow.FLAG_EXTENDED_VOCABULARY,
            DictionaryRow.FLAG_COMPOUND,
            extended = false,
        )
        assertEquals(rare or DictionaryRow.FLAG_POSSIBLY_OFFENSIVE or DictionaryRow.FLAG_COMPOUND, mixed)
        val kept = LexiconTier.mergeFlags(0, 0, extended = true)
        assertEquals(DictionaryRow.FLAG_EXTENDED_VOCABULARY, kept)
        val compoundRare = flagsOf(LexiconTier.RARE, DictionaryRow.FLAG_COMPOUND)
        assertEquals(DictionaryRow.FLAG_COMPOUND, LexiconTier.withoutTierCode(compoundRare))
    }
}

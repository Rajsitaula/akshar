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

import org.akshar.linguistics.TieredTestLexicons.aliasFile
import org.akshar.linguistics.TieredTestLexicons.bigram
import org.akshar.linguistics.TieredTestLexicons.both
import org.akshar.linguistics.TieredTestLexicons.row
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Autocorrection, conservative correction, word completion and next-word prediction ask the
 * eligibility policy. Every lexicon here is synthetic and carries explicit tiers.
 */
class LexiconPolicyTypingTest {

    private companion object {
        // Invented letter strings. BETWEEN is one phonetic slip away from ORDINARY and from RARE;
        // NEAR_RARE is one slip away from RARE and three from ORDINARY.
        const val ORDINARY = "बिसालुट"
        const val RARE = "विसालूट"
        const val BETWEEN = "बिसालूट"
        const val NEAR_RARE = "विशालूट"

        // SLIP is one phonetic slip away from TARGET, the word whose tier a test varies.
        const val TARGET = "किमालूड"
        const val SLIP = "किमालुड"

        // The same with three base letters, where a penalized word is too short to be trusted.
        const val SHORT_TARGET = "किमालू"
        const val SHORT_SLIP = "किमालु"

        // WRONG and RIGHT are far apart: only the alias table connects them.
        const val WRONG = "पटमालि"
        const val RIGHT = "फडमालीक"
        const val RIGHT_VARIANT = "फडमालिक"
        const val ALIAS_ONLY = "फडमालीख"

        const val PREVIOUS = "तिमालट"
        const val PREFIX = "नकाल"
        const val OFFENSIVE_NEXT = "नकालद"
        const val UNLISTED_NEXT = "नकालङ"
        private const val FINALS = "कटडपबगजमसर"

        /** One word per tier, all starting with [PREFIX]. */
        fun wordOf(tier: LexiconTier): String = PREFIX + FINALS[tier.code]

        val OFFENSIVE = DictionaryRow.FLAG_POSSIBLY_OFFENSIVE

        fun isCorrectionTarget(tier: LexiconTier): Boolean =
            tier in TieredTestLexicons.ORDINARY_TIERS || tier == LexiconTier.RARE || tier == LexiconTier.REGIONAL

        fun isWord(tier: LexiconTier): Boolean = tier != LexiconTier.FRAGMENT && tier != LexiconTier.MISSPELLING
    }

    // ---- Autocorrection --------------------------------------------------------------------------

    @Test
    fun autocorrectOffersOnlyEligibleTiersAndKeepsEveryRealWordThatIsTyped() {
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            for ((backing, lexicon) in both(listOf(row(TARGET, tier, 600)))) {
                val label = "$tier ($backing)"
                val engine = NepaliAutocorrectEngine(lexicon)
                val expected = isCorrectionTarget(tier)
                assertEquals(expected, engine.corrections(SLIP).any { it.word == TARGET }, label)
                val forSlip = engine.suggest(SLIP, conservativeAutocorrectOptIn = true)
                assertEquals(expected, forSlip.any { it.text == TARGET }, label)

                assertEquals(isWord(tier), engine.isValidWord(TARGET), label)
                if (isWord(tier)) {
                    val typed = engine.suggest(TARGET, conservativeAutocorrectOptIn = true)
                    assertEquals(TARGET, typed.first().text, label)
                    assertTrue(typed.first().isVerbatim, label)
                    assertTrue(typed.none { it.isAutoCommit }, label)
                }
            }
        }
    }

    @Test
    fun rareWordIsNotChosenOverACommonWordOneEditAwayWithoutStrongerEvidence() {
        // The rare word even has the larger weight: the tier decides, not the weight.
        val tiered = listOf(row(ORDINARY, LexiconTier.COMMON, 300), row(RARE, LexiconTier.RARE, 900))
        for ((backing, lexicon) in both(tiered)) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertEquals(listOf(ORDINARY, RARE), engine.corrections(BETWEEN).map { it.word }, backing)
            // Stronger evidence: the typed letters fit the rare word clearly better.
            assertEquals(RARE, engine.corrections(NEAR_RARE).first().word, backing)
            // The switch: without tier eligibility the larger weight wins, as it did before tiers.
            val off = NepaliAutocorrectEngine(lexicon.withEligibility(LexiconEligibilityConfig.TIERS_OFF))
            assertEquals(RARE, off.corrections(BETWEEN).first().word, backing)
        }
        val sameTier = listOf(row(ORDINARY, LexiconTier.COMMON, 300), row(RARE, LexiconTier.COMMON, 900))
        for ((backing, lexicon) in both(sameTier)) {
            assertEquals(RARE, NepaliAutocorrectEngine(lexicon).corrections(BETWEEN).first().word, backing)
        }
    }

    @Test
    fun theCorrectionMarginIsReadFromTheConfiguration() {
        val rows = listOf(row(ORDINARY, LexiconTier.COMMON, 300), row(RARE, LexiconTier.RARE, 900))
        val noMargin = LexiconEligibilityConfig.DEFAULT.copy(correctionMargin = 0.0)
        for ((backing, lexicon) in both(rows, config = noMargin)) {
            assertEquals(RARE, NepaliAutocorrectEngine(lexicon).corrections(BETWEEN).first().word, backing)
        }
    }

    @Test
    fun rareLiteraryWordTypedExactlyIsKept() {
        val rows = listOf(row(ORDINARY, LexiconTier.COMMON, 900), row(RARE, LexiconTier.RARE, 120))
        for ((backing, lexicon) in both(rows)) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertTrue(engine.isValidWord(RARE), backing)
            val suggestions = engine.suggest(RARE, conservativeAutocorrectOptIn = true)
            assertEquals(RARE, suggestions.first().text, backing)
            assertTrue(suggestions.first().isVerbatim, backing)
            assertTrue(suggestions.none { it.isAutoCommit }, backing)
            assertTrue(suggestions.none { it.text == ORDINARY }, backing)
        }
    }

    @Test
    fun aWeakRecognizedWordMayBeShownACommonNeighbourButIsNeverReplaced() {
        for (tier in listOf(LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.UNVERIFIED)) {
            val rows = listOf(row(SLIP, tier, 20), row(TARGET, LexiconTier.COMMON, 900))
            for ((backing, lexicon) in both(rows)) {
                val label = "$tier ($backing)"
                val suggestions = NepaliAutocorrectEngine(lexicon).suggest(SLIP, conservativeAutocorrectOptIn = true)
                assertTrue(suggestions.none { it.isAutoCommit }, label)
                assertTrue(suggestions.any { it.text == SLIP && it.isVerbatim }, label)
                assertTrue(suggestions.any { it.text == TARGET }, label)
            }
        }
    }

    @Test
    fun misspellingWithAnAliasIsCorrectedToItsPreferredForm() {
        val rows = listOf(row(WRONG, LexiconTier.MISSPELLING, 300), row(RIGHT, LexiconTier.COMMON, 500))
        val aliases = aliasFile(Triple(WRONG, RIGHT, "misspelling"), Triple(ALIAS_ONLY, RIGHT, "joiner"))
        for ((backing, lexicon) in both(rows, aliases = aliases)) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertTrue(engine.editCost(WRONG, RIGHT) > 1.5, "only the alias connects the two ($backing)")
            assertFalse(engine.isValidWord(WRONG), backing)
            val best = engine.corrections(WRONG).first()
            assertEquals(RIGHT, best.word, backing)
            assertTrue(best.confidence >= 0.95, backing)
            val suggestions = engine.suggest(WRONG, conservativeAutocorrectOptIn = true)
            assertEquals(RIGHT, suggestions.first().text, backing)
            assertTrue(suggestions.first().isAutoCommit, backing)
            assertTrue(suggestions.any { it.text == WRONG && it.isVerbatim }, backing)
            // An alias input that is not an entry at all leads to the preferred form as well.
            assertEquals(RIGHT, engine.corrections(ALIAS_ONLY).first().word, backing)
            assertTrue(engine.corrections(ALIAS_ONLY).first().confidence >= 0.95, backing)
        }
        // Without the alias file the misspelling is still not a word, and nothing far is invented.
        for ((backing, lexicon) in both(rows)) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertFalse(engine.isValidWord(WRONG), backing)
            assertTrue(engine.corrections(WRONG).none { it.word == RIGHT }, backing)
        }
    }

    @Test
    fun anAcceptedVariantSpellingIsNotCorrectedAway() {
        val rows = listOf(
            row(RIGHT, LexiconTier.COMMON, 500),
            row(RIGHT_VARIANT, LexiconTier.COMMON, 200, low = DictionaryRow.FLAG_SECONDARY_VARIANT),
        )
        val aliases = aliasFile(Triple(RIGHT_VARIANT, RIGHT, "variant"))
        for ((backing, lexicon) in both(rows, aliases = aliases)) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertTrue(engine.isValidWord(RIGHT_VARIANT), backing)
            assertNull(lexicon.preferredFormOf(RIGHT_VARIANT), backing)
            val suggestions = engine.suggest(RIGHT_VARIANT, conservativeAutocorrectOptIn = true)
            assertEquals(RIGHT_VARIANT, suggestions.first().text, backing)
            assertTrue(suggestions.none { it.isAutoCommit }, backing)
        }
    }

    @Test
    fun offensiveWordIsKeptWhenTypedAndNotSuggested() {
        for ((backing, lexicon) in both(listOf(row(TARGET, LexiconTier.COMMON, 800, low = OFFENSIVE)))) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertTrue(engine.isValidWord(TARGET), backing)
            val typed = engine.suggest(TARGET, conservativeAutocorrectOptIn = true)
            assertEquals(TARGET, typed.first().text, backing)
            assertTrue(typed.first().isVerbatim, backing)
            assertTrue(typed.none { it.isAutoCommit }, backing)
            assertTrue(engine.corrections(SLIP).isEmpty(), backing)
            assertTrue(engine.suggest(SLIP, conservativeAutocorrectOptIn = true).none { it.text == TARGET }, backing)
            // The user's setting turns the suggestion on.
            assertEquals(TARGET, engine.corrections(SLIP, allowPossiblyOffensive = true).first().word, backing)
        }
    }

    @Test
    fun aWordTheUserTaughtOutranksItsTier() {
        for (tier in listOf(LexiconTier.UNVERIFIED, LexiconTier.BOUND_MARKER, LexiconTier.FRAGMENT)) {
            for ((backing, lexicon) in both(listOf(row(TARGET, tier, 600)))) {
                val label = "$tier ($backing)"
                val engine = NepaliAutocorrectEngine(lexicon)
                val overlay = UserLexiconOverlay()
                overlay.addWord(TARGET)
                assertTrue(engine.corrections(SLIP).none { it.word == TARGET }, label)
                assertEquals(TARGET, engine.corrections(SLIP, overlay = overlay).first().word, label)
                assertTrue(engine.isValidWord(TARGET, overlay), label)
                assertTrue(lexicon.isRecognized(TARGET, overlay), label)
            }
        }
    }

    // ---- Conservative correction (speech text and other finished text) ----------------------------

    @Test
    fun conservativeCorrectorWritesOnlyEligibleTiers() {
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            for ((backing, lexicon) in both(listOf(row(TARGET, tier, 600)))) {
                val corrected = NepaliConservativeCorrector.correct(SLIP, null, null, lexicon)?.word
                assertEquals(if (isCorrectionTarget(tier)) TARGET else null, corrected, "$tier ($backing)")
            }
        }
    }

    @Test
    fun conservativeCorrectorNeedsALongerWordBeforeItWritesAPenalizedEntry() {
        for ((backing, lexicon) in both(listOf(row(SHORT_TARGET, LexiconTier.COMMON, 600)))) {
            assertEquals(
                SHORT_TARGET,
                NepaliConservativeCorrector.correct(SHORT_SLIP, null, null, lexicon)?.word,
                backing,
            )
        }
        for (tier in listOf(LexiconTier.RARE, LexiconTier.REGIONAL)) {
            for ((backing, lexicon) in both(listOf(row(SHORT_TARGET, tier, 600)))) {
                assertNull(NepaliConservativeCorrector.correct(SHORT_SLIP, null, null, lexicon), "$tier ($backing)")
            }
        }
    }

    @Test
    fun conservativeCorrectorNeverReplacesARecognizedWordAndRepairsACorrectableOne() {
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            val rows = listOf(row(SLIP, tier, 30), row(TARGET, LexiconTier.COMMON, 900))
            for ((backing, lexicon) in both(rows)) {
                val corrected = NepaliConservativeCorrector.correct(SLIP, null, null, lexicon)?.word
                assertEquals(if (isWord(tier)) null else TARGET, corrected, "$tier ($backing)")
            }
        }
    }

    @Test
    fun conservativeCorrectorFollowsTheAliasTable() {
        val rows = listOf(row(WRONG, LexiconTier.MISSPELLING, 300), row(RIGHT, LexiconTier.COMMON, 500))
        val aliases = aliasFile(Triple(WRONG, RIGHT, "misspelling"), Triple(ALIAS_ONLY, RIGHT, "joiner"))
        for ((backing, lexicon) in both(rows, aliases = aliases)) {
            assertEquals(RIGHT, NepaliConservativeCorrector.correct(WRONG, null, null, lexicon)?.word, backing)
            assertEquals(RIGHT, NepaliConservativeCorrector.correct(ALIAS_ONLY, null, null, lexicon)?.word, backing)
            assertNull(NepaliConservativeCorrector.correct(RIGHT, null, null, lexicon), backing)
        }
        for ((backing, lexicon) in both(rows)) {
            assertNull(NepaliConservativeCorrector.correct(WRONG, null, null, lexicon), backing)
        }
    }

    @Test
    fun conservativeCorrectorKeepsATypedOffensiveWordAndDoesNotWriteOneUnasked() {
        for ((backing, lexicon) in both(listOf(row(TARGET, LexiconTier.COMMON, 800, low = OFFENSIVE)))) {
            assertNull(NepaliConservativeCorrector.correct(TARGET, null, null, lexicon), backing)
            assertNull(NepaliConservativeCorrector.correct(SLIP, null, null, lexicon), backing)
            assertEquals(
                TARGET,
                NepaliConservativeCorrector.correct(SLIP, null, null, lexicon, allowOffensive = true)?.word,
                backing,
            )
        }
    }

    @Test
    fun conservativeCorrectorDoesNotPreferARareWordAndTrustsAPersonalOne() {
        val tiered = listOf(row(ORDINARY, LexiconTier.COMMON, 300), row(RARE, LexiconTier.RARE, 900))
        for ((backing, lexicon) in both(tiered)) {
            val corrected = NepaliConservativeCorrector.correct(BETWEEN, null, null, lexicon)?.word
            assertTrue(corrected == null || corrected == ORDINARY, "$corrected ($backing)")
        }
        for ((backing, lexicon) in both(listOf(row(TARGET, LexiconTier.UNVERIFIED, 600)))) {
            val overlay = UserLexiconOverlay()
            overlay.addWord(TARGET)
            assertNull(NepaliConservativeCorrector.correct(SLIP, null, null, lexicon), backing)
            assertEquals(TARGET, NepaliConservativeCorrector.correct(SLIP, null, null, lexicon, overlay)?.word, backing)
        }
    }

    // ---- Next-word prediction --------------------------------------------------------------------

    private fun predictionRows(): List<DictionaryRow> =
        TieredTestLexicons.WRITTEN_TIERS.map { row(wordOf(it), it, 500) } +
            row(PREVIOUS, LexiconTier.COMMON, 500) +
            row(OFFENSIVE_NEXT, LexiconTier.COMMON, 500, low = OFFENSIVE)

    /** The entries that must not be predicted get the larger pair weights. */
    private fun predictionBigrams(): List<NepaliCoreLexicon.Bigram> =
        TieredTestLexicons.WRITTEN_TIERS.map { tier ->
            bigram(PREVIOUS, wordOf(tier), if (tier in TieredTestLexicons.ORDINARY_TIERS) 40 else 90)
        } + bigram(PREVIOUS, OFFENSIVE_NEXT, 95) + bigram(PREVIOUS, UNLISTED_NEXT, 30)

    @Test
    fun nextWordPredictionOffersOnlyOrdinaryCandidates() {
        val ordinary = TieredTestLexicons.ORDINARY_TIERS.map { wordOf(it) }.toSet()
        for ((backing, lexicon) in both(predictionRows(), predictionBigrams())) {
            val predictor = NepaliWordPredictor(lexicon)
            fun predicted(overlay: UserLexiconOverlay? = null, allowOffensive: Boolean = false): Set<String> =
                predictor.predictNextWords(PREVIOUS, 20, overlay, allowOffensive).map { it.text }.toSet()

            // A word the lexicon does not list comes from the user's own text and is kept.
            assertEquals(ordinary + UNLISTED_NEXT, predicted(), backing)
            assertEquals(ordinary + UNLISTED_NEXT + OFFENSIVE_NEXT, predicted(allowOffensive = true), backing)

            val overlay = UserLexiconOverlay()
            overlay.addWord(wordOf(LexiconTier.RARE))
            assertEquals(ordinary + UNLISTED_NEXT + wordOf(LexiconTier.RARE), predicted(overlay), backing)

            // The switch: without tier eligibility only the offensive rule is left.
            val off = NepaliWordPredictor(lexicon.withEligibility(LexiconEligibilityConfig.TIERS_OFF))
            val all = TieredTestLexicons.WRITTEN_TIERS.map { wordOf(it) }.toSet() + UNLISTED_NEXT
            assertEquals(all, off.predictNextWords(PREVIOUS, 20).map { it.text }.toSet(), backing)
        }
    }

    // ---- Word completion -------------------------------------------------------------------------

    @Test
    fun completionFinishesRareWordsAfterOrdinaryOnesAndNeverInventsUnverifiedOnes() {
        val penalized = listOf(LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.BOUND_MARKER).map { wordOf(it) }
        val ordinary = TieredTestLexicons.ORDINARY_TIERS.map { wordOf(it) }
        for ((backing, lexicon) in both(predictionRows(), predictionBigrams())) {
            val predictor = NepaliWordPredictor(lexicon)
            val completions = predictor.predictCompletions(PREFIX, maxCandidates = 20).map { it.text }
            assertEquals((ordinary + penalized).toSet(), completions.toSet(), backing)
            val lastOrdinary = ordinary.maxOf { completions.indexOf(it) }
            val firstPenalized = penalized.minOf { completions.indexOf(it) }
            assertTrue(lastOrdinary < firstPenalized, "$completions ($backing)")

            // The context does not bring back what the policy rejected.
            val inContext = predictor.predictCompletions(PREFIX, PREVIOUS, 20).map { it.text }
            assertEquals((ordinary + penalized + UNLISTED_NEXT).toSet(), inContext.toSet(), backing)

            val allowed = predictor.predictCompletions(PREFIX, maxCandidates = 20, allowPossiblyOffensive = true)
            assertTrue(allowed.any { it.text == OFFENSIVE_NEXT }, backing)

            val overlay = UserLexiconOverlay()
            overlay.addWord(wordOf(LexiconTier.UNVERIFIED))
            val personal = predictor.predictCompletions(PREFIX, maxCandidates = 20, overlay = overlay)
            assertTrue(personal.any { it.text == wordOf(LexiconTier.UNVERIFIED) }, backing)

            val off = NepaliWordPredictor(lexicon.withEligibility(LexiconEligibilityConfig.TIERS_OFF))
            val all = TieredTestLexicons.WRITTEN_TIERS.map { wordOf(it) }.toSet()
            assertEquals(all, off.predictCompletions(PREFIX, maxCandidates = 20).map { it.text }.toSet(), backing)
        }
    }

    @Test
    fun autocorrectCompletionsFollowTheSamePolicy() {
        val suggestible = (TieredTestLexicons.ORDINARY_TIERS +
            listOf(LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.BOUND_MARKER)).map { wordOf(it) }.toSet()
        for ((backing, lexicon) in both(predictionRows())) {
            val engine = NepaliAutocorrectEngine(lexicon)
            val offered = engine.suggest(PREFIX, maxCandidates = 20).filter { !it.isVerbatim }.map { it.text }.toSet()
            assertEquals(suggestible, offered, backing)
            val allowed = engine.suggest(PREFIX, maxCandidates = 20, allowPossiblyOffensive = true)
            assertTrue(allowed.any { it.text == OFFENSIVE_NEXT }, backing)
        }
    }
}

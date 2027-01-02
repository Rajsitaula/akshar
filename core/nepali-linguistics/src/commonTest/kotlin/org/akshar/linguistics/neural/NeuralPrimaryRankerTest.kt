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

package org.akshar.linguistics.neural

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay

/**
 * The ranking alone, with hand-written model output: no model and no rule engine runs here. The
 * settings are written out, so that the tests say what each setting does and do not change when the
 * defaults are tuned.
 */
class NeuralPrimaryRankerTest {
    private val lexicon = NepaliCoreLexicon.default()
    private val settings = NeuralRankingConfig(
        frequencyWeight = 0.3,
        listedBonus = 2.0,
        confidentUnlistedBonus = 3.0,
        confidentLogProbability = -1.2,
        penalizedCost = 1.5,
        formBonus = 1.0,
        ruleMarginWeight = 2.0,
        ruleMarginCap = 6.0,
        modelDeficitCap = 6.0,
        gateSlope = 0.0,
        ruleBonus = 0.0,
        ruleFirstBonus = 0.0,
        contextScale = 1.0,
        personalScale = 3.0,
        softProperNouns = false,
        softProperNounLogProbability = -1.0,
    )
    private val ranker = NeuralPrimaryRanker(lexicon, settings)

    // Two spellings no lexicon lists, and one everyday word every lexicon lists.
    private val unlisted = "क्वान्टमपुर"
    private val unlistedOther = "क्वान्टमपूर"
    private val listed = "नमस्ते"

    private fun typed(text: String, confidence: Double = 0.01) =
        TransliterationCandidate(text, confidence, isAutoCommit = false, isVerbatim = true)

    private fun rule(text: String, confidence: Double = 0.5) =
        TransliterationCandidate(text, confidence, isAutoCommit = false, isVerbatim = false)

    @Test
    fun theTestWordsAreWhatTheTestsAssume() {
        assertNull(lexicon.entry(unlisted))
        assertNull(lexicon.entry(unlistedOther))
        assertNotNull(lexicon.entry(listed))
    }

    @Test
    fun theSwitchForProperNounsIsOffByDefault() {
        assertFalse(NeuralRankingConfig.DEFAULT.softProperNouns)
    }

    @Test
    fun aWordTheLexiconDoesNotListIsKeptAndCanLead() {
        val row = ranker.rank(
            NeuralRankingInput(
                token = "kwantampur",
                lowerQuery = "kwantampur",
                ruleCandidates = listOf(typed("kwantampur")),
                beam = listOf(unlisted to -0.3, unlistedOther to -2.5),
            ),
        )
        assertEquals(listOf(unlisted, unlistedOther, "kwantampur"), row.map { it.text })
        assertTrue(row[0].isAutoCommit)
        assertFalse(row[0].isVerbatim)
        assertTrue(row[2].isVerbatim)
    }

    @Test
    fun anUnlistedWordTheModelIsUnsureOfStillStaysInTheRow() {
        val row = ranker.rank(
            NeuralRankingInput(
                token = "namaste",
                lowerQuery = "namaste",
                ruleCandidates = listOf(rule(listed), typed("namaste")),
                beam = listOf(listed to -0.2, unlisted to -6.0),
            ),
        )
        assertEquals(listOf(listed, unlisted, "namaste"), row.map { it.text })
    }

    @Test
    fun aListedWordOutranksASlightlyMoreLikelyUnlistedSpelling() {
        val row = ranker.rank(
            NeuralRankingInput(
                token = "namaste",
                lowerQuery = "namaste",
                ruleCandidates = listOf(typed("namaste")),
                beam = listOf(unlisted to -0.5, listed to -0.9),
            ),
        )
        assertEquals(listOf(listed, unlisted, "namaste"), row.map { it.text })
    }

    @Test
    fun aReadingTheRuleEngineIsSureOfLeadsEvenWhenTheModelCannotWriteIt() {
        // One candidate far ahead of everything else in the rule engine's row: an alias, a short form.
        val input = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(rule(listed, 0.9), typed("kwantampur", 0.01)),
            beam = listOf(unlisted to -0.3),
        )
        assertEquals(listOf(listed, unlisted), ranker.scoreDevanagari(input).map { it.first })
        // Without the limit on how much the model may count against a candidate, the model wins.
        val unlimited = NeuralPrimaryRanker(lexicon, settings.copy(modelDeficitCap = 99.0))
        assertEquals(listOf(unlisted, listed), unlimited.scoreDevanagari(input).map { it.first })
        // And without the rule engine's judgement the word the model cannot write is last.
        val deaf = NeuralPrimaryRanker(lexicon, settings.copy(ruleMarginWeight = 0.0, modelDeficitCap = 99.0))
        assertEquals(listOf(unlisted, listed), deaf.scoreDevanagari(input).map { it.first })
    }

    @Test
    fun whereTheRuleEngineOnlyGuessesTheModelDecides() {
        // Two candidates the rule engine scores almost alike: its order carries almost no weight.
        val input = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(rule(unlistedOther, 0.30), rule(unlisted, 0.28), typed("kwantampur", 0.01)),
            beam = listOf(unlisted to -0.3, unlistedOther to -0.9),
        )
        assertEquals(listOf(unlisted, unlistedOther), ranker.scoreDevanagari(input).map { it.first })
        // The same two candidates with the rule engine sure of its first: now it decides.
        val sure = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(rule(unlistedOther, 0.90), rule(unlisted, 0.05), typed("kwantampur", 0.01)),
            beam = listOf(unlisted to -0.3, unlistedOther to -0.9),
        )
        assertEquals(listOf(unlistedOther, unlisted), ranker.scoreDevanagari(sure).map { it.first })
    }

    @Test
    fun aCandidateTheRuleEngineDidNotOfferIsRatedLikeItsLastOne() {
        // The model's own best is new to the rule engine, which only guesses between its two: the
        // new candidate loses no more than the rule engine's second and leads.
        val input = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(rule(unlistedOther, 0.30), rule("क्वान्टमपुरी", 0.28), typed("kwantampur", 0.01)),
            beam = listOf(unlisted to -0.3, unlistedOther to -1.0),
        )
        assertEquals(unlisted, ranker.scoreDevanagari(input).first().first)
    }

    @Test
    fun theGateOfTheModelsAuthorsCanBeSwitchedOn() {
        val gated = NeuralPrimaryRanker(lexicon, settings.copy(ruleMarginWeight = 0.0, gateSlope = 2.0))
        fun input(logProbability: Double) = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(rule(listed), typed("kwantampur")),
            beam = listOf(unlisted to -0.3),
            ruleLogProbabilities = mapOf(listed to logProbability),
        )
        assertEquals(listOf(unlisted, listed), gated.scoreDevanagari(input(-4.0)).map { it.first })
        // The same word leads when the model finds it about as likely as its own best.
        assertEquals(listed, gated.scoreDevanagari(input(-0.6)).first().first)
        // The gate takes its slope times what the word is behind the best, less the margin of one.
        val open = NeuralPrimaryRanker(lexicon, settings.copy(ruleMarginWeight = 0.0))
        fun scoreOf(ranker: NeuralPrimaryRanker) =
            ranker.scoreDevanagari(input(-4.0)).first { it.first == listed }.second
        assertEquals(2.0 * (3.7 - 1.0), scoreOf(open) - scoreOf(gated), 1.0e-9)
    }

    @Test
    fun textThatIsNotAWellFormedWordIsDropped() {
        val row = ranker.rank(
            NeuralRankingInput(
                token = "kam",
                lowerQuery = "kam",
                ruleCandidates = listOf(typed("kam")),
                beam = listOf("ाक" to -0.1, "क्् " to -0.2, "काम" to -0.5),
            ),
        )
        assertEquals(listOf("काम", "kam"), row.map { it.text })
    }

    @Test
    fun aWordTheUserBlockedIsDropped() {
        val overlay = UserLexiconOverlay()
        overlay.blockWord(unlisted)
        val row = ranker.rank(
            NeuralRankingInput(
                token = "kwantampur",
                lowerQuery = "kwantampur",
                ruleCandidates = listOf(typed("kwantampur")),
                beam = listOf(unlisted to -0.3, unlistedOther to -2.5),
                overlay = overlay,
            ),
        )
        assertEquals(listOf(unlistedOther, "kwantampur"), row.map { it.text })
    }

    @Test
    fun aWordTheUserSavedIsLiftedWithinItsBound() {
        val overlay = UserLexiconOverlay()
        overlay.addWord(unlistedOther)
        fun input(other: Double, saved: Boolean = true) = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(typed("kwantampur")),
            beam = listOf(unlisted to -0.3, unlistedOther to other),
            overlay = if (saved) overlay else null,
        )
        assertEquals(unlisted, ranker.scoreDevanagari(input(-1.0, saved = false)).first().first)
        assertEquals(unlistedOther, ranker.scoreDevanagari(input(-1.0)).first().first)
        // The lift is bounded: a saved word the model finds very unlikely does not lead.
        assertEquals(unlisted, ranker.scoreDevanagari(input(-14.0)).first().first)
    }

    @Test
    fun theTypedWordIsFirstForIntendedEnglishAndLastOtherwise() {
        fun row(englishFirst: Boolean) = ranker.rank(
            NeuralRankingInput(
                token = "kwantampur",
                lowerQuery = "kwantampur",
                ruleCandidates = listOf(typed("kwantampur")),
                beam = listOf(unlisted to -0.3, unlistedOther to -2.5),
                englishFirst = englishFirst,
            ),
        )
        val english = row(true)
        assertEquals(listOf("kwantampur", unlisted, unlistedOther), english.map { it.text })
        assertTrue(english[0].isVerbatim)
        assertFalse(english.any { it.isAutoCommit })
        val nepali = row(false)
        assertEquals(listOf(unlisted, unlistedOther, "kwantampur"), nepali.map { it.text })
    }

    @Test
    fun theRowNeverGrowsBeyondWhatWasAskedAndKeepsThePlaceOfTheTypedWord() {
        val beam = listOf(
            "काम" to -0.2, "कम" to -0.9, unlisted to -1.5, unlistedOther to -2.0, "क्वान्टमपुरी" to -2.6,
            "क्वान्टमपूरी" to -3.1,
        )
        val input = NeuralRankingInput("kam", "kam", listOf(typed("kam")), beam, maxCandidates = 5)
        val row = ranker.rank(input)
        assertEquals(5, row.size)
        assertEquals("kam", row.last().text)
        val one = ranker.rank(NeuralRankingInput("kam", "kam", listOf(typed("kam")), beam, maxCandidates = 1))
        assertEquals(1, one.size)
        assertFalse(one[0].isVerbatim)
    }

    @Test
    fun aNumberTheRuleEngineShowsKeepsItsPlaceBeforeTheTypedWord() {
        val rules = listOf(rule("सात", 0.6), rule("सत", 0.2), typed("sat"))
        val onScreen = listOf(rule("सात", 0.6), rule("सत", 0.2), rule("७", 0.1), typed("sat"))
        val input = NeuralRankingInput(
            token = "sat",
            lowerQuery = "sat",
            ruleCandidates = rules,
            beam = listOf("सात" to -0.2, "सत" to -1.0, "साट" to -2.0, "शत" to -2.5),
            immediateRow = onScreen,
        )
        val row = ranker.rank(input)
        assertEquals(5, row.size)
        assertEquals("सात", row[0].text)
        assertEquals(listOf("७", "sat"), row.takeLast(2).map { it.text })
        // The number is not one of the words the model is asked to score.
        assertEquals(emptyList<String>(), ranker.candidatesToScore(onScreen, input.beam))
    }

    @Test
    fun softProperNounsNeedTheSwitchAndAConfidentModel() {
        fun input(logProbability: Double, properNounOnly: Boolean = true) = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(typed("kwantampur")),
            beam = listOf(unlisted to logProbability, unlistedOther to logProbability - 2.0),
            englishFirst = true,
            properNounOnly = properNounOnly,
        )
        assertEquals("kwantampur", ranker.rank(input(-0.2)).first().text)

        val soft = NeuralPrimaryRanker(lexicon, settings.copy(softProperNouns = true))
        val confident = soft.rank(input(-0.2))
        assertEquals(listOf(unlisted, "kwantampur", unlistedOther), confident.map { it.text })
        assertTrue(confident[1].isVerbatim)
        assertEquals("kwantampur", soft.rank(input(-3.0)).first().text)
        assertEquals("kwantampur", soft.rank(input(-0.2, properNounOnly = false)).first().text)
    }

    @Test
    fun theFirstCandidatesOfTheRuleEngineCanBeGivenSupport() {
        fun input() = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(rule(unlistedOther), typed("kwantampur")),
            beam = listOf(unlisted to -0.5, unlistedOther to -0.9),
        )
        val plain = NeuralPrimaryRanker(lexicon, settings.copy(ruleMarginWeight = 0.0))
        assertEquals(unlisted, plain.scoreDevanagari(input()).first().first)
        val supported = NeuralPrimaryRanker(lexicon, settings.copy(ruleMarginWeight = 0.0, ruleFirstBonus = 1.0))
        assertEquals(unlistedOther, supported.scoreDevanagari(input()).first().first)
    }

    @Test
    fun theWordsBeforeTheCursorShiftTheScoresWithinTheirScale() {
        fun input(shift: Double) = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(typed("kwantampur")),
            beam = listOf(unlisted to -0.5, unlistedOther to -0.9),
            context = { scores -> scores[unlistedOther] = scores.getValue(unlistedOther) + shift },
        )
        assertEquals(unlistedOther, ranker.scoreDevanagari(input(1.0)).first().first)
        assertEquals(unlisted, ranker.scoreDevanagari(input(0.1)).first().first)
        val deaf = NeuralPrimaryRanker(lexicon, settings.copy(contextScale = 0.0))
        assertEquals(unlisted, deaf.scoreDevanagari(input(1.0)).first().first)
    }

    @Test
    fun aSpellingReadInRunningTextWinsACloseCallBetweenUnlistedSpellings() {
        fun input(evidence: ((String) -> Double)?) = NeuralRankingInput(
            token = "kwantampur",
            lowerQuery = "kwantampur",
            ruleCandidates = listOf(typed("kwantampur")),
            beam = listOf(unlisted to -0.5, unlistedOther to -0.9),
            spellingEvidence = evidence,
        )
        val seenOther: (String) -> Double = { word -> if (word == unlistedOther) 2.0 else 0.0 }
        assertEquals(unlisted, ranker.scoreDevanagari(input(null)).first().first)
        assertEquals(unlistedOther, ranker.scoreDevanagari(input(seenOther)).first().first)
        val deaf = NeuralPrimaryRanker(lexicon, settings.copy(spellingEvidenceWeight = 0.0))
        assertEquals(unlisted, deaf.scoreDevanagari(input(seenOther)).first().first)
    }

    @Test
    fun aListedWordGetsNothingForBeingReadOften() {
        fun score(evidence: ((String) -> Double)?) = ranker.scoreDevanagari(
            NeuralRankingInput(
                token = "namaste",
                lowerQuery = "namaste",
                ruleCandidates = listOf(typed("namaste")),
                beam = listOf(listed to -0.4, unlisted to -6.0),
                spellingEvidence = evidence,
            ),
        ).toMap()
        assertEquals(score(null), score { word -> if (word == listed) 9.0 else 0.0 })
    }

    @Test
    fun onlyRuleWordsTheModelHasNotFoundAreSentForScoring() {
        val rules = listOf(rule(listed), rule(unlisted), typed("namaste"), rule("काम"))
        assertEquals(listOf(listed, "काम"), ranker.candidatesToScore(rules, listOf(unlisted to -0.4)))
        val shallow = NeuralPrimaryRanker(lexicon, settings.copy(ruleDepth = 1))
        assertEquals(listOf(listed), shallow.candidatesToScore(rules, listOf(unlisted to -0.4)))
    }

    @Test
    fun withoutAnyDevanagariCandidateTheRuleRowIsReturned() {
        val rules = listOf(typed("xyz"))
        assertEquals(rules, ranker.rank(NeuralRankingInput("xyz", "xyz", rules, emptyList())))
    }
}

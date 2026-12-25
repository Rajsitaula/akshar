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

package org.akshar.linguistics.numbers

import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.SensitiveTokenFilter
import org.akshar.linguistics.UserLexiconOverlay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The number engine as typing, autocorrection and prediction use it. */
class NumberIntegrationTest {

    private val transliterator = RomanizedNepaliTransliterator()
    private val autocorrect = NepaliAutocorrectEngine()
    private val predictor = NepaliWordPredictor()

    // ---- Romanized typing --------------------------------------------------------------------------------

    @Test
    fun aNumberWordKeepsFirstPlaceAndOffersItsDigitsBelow() {
        for ((typed, word, digits) in listOf(
            Triple("dui", "दुई", "२"), Triple("tin", "तीन", "३"), Triple("char", "चार", "४"),
            Triple("pachas", "पचास", "५०"), Triple("hajar", "हजार", "१०००"),
        )) {
            val row = transliterator.transliterate(typed, maxCandidates = 5)
            assertEquals(word, row[0].text, typed)
            val at = row.indexOfFirst { it.text == digits }
            assertTrue(at > 0, "$typed: $digits is offered below the word in ${row.map { it.text }}")
            assertFalse(row[at].isAutoCommit, "$typed: digits are never auto-committed")
            assertFalse(row[at].isVerbatim)
            assertTrue(row.size <= 5)
            assertEquals(row.size, row.map { it.text }.distinct().size)
            // The typed letters are still in the row.
            assertTrue(row.any { it.isVerbatim && it.text == typed }, "$typed: ${row.map { it.text }}")
        }
    }

    @Test
    fun theDigitFormNeverChangesTheFirstCandidateOrItsAutoCommit() {
        val words = listOf("ek", "dui", "tin", "char", "panch", "sat", "aath", "nau", "das", "bis", "pachas", "saya")
        for (typed in words) {
            val wide = transliterator.transliterate(typed, maxCandidates = 5)
            val narrow = transliterator.transliterate(typed, maxCandidates = 2)
            // A row of two has no room for digits, so it shows what the first candidate was before.
            assertEquals(narrow[0], wide[0].copy(confidence = narrow[0].confidence), typed)
        }
    }

    @Test
    fun wordsThatAreNotNumbersGetNoDigits() {
        for (typed in listOf("namaste", "ghar", "ramro", "nepal", "cha", "chha")) {
            val row = transliterator.transliterate(typed, maxCandidates = 5)
            assertTrue(row.none { c -> c.text.any { NepaliDigits.isDigit(it) } }, "$typed: ${row.map { it.text }}")
        }
    }

    @Test
    fun typedDigitsStillPassThroughUntouched() {
        for (typed in listOf("12", "2081", "9841234567", "5kg", "12:30", "50%")) {
            val row = transliterator.transliterate(typed, maxCandidates = 5)
            assertEquals(1, row.size, typed)
            assertEquals(typed, row[0].text)
            assertTrue(row[0].isVerbatim)
            assertFalse(row[0].isAutoCommit)
        }
    }

    @Test
    fun typedDigitsCanBeOfferedInDevanagari() {
        assertEquals("२०८१", NepaliNumberEngine.devanagariDigits("2081"))
        assertEquals("१२:३०", NepaliNumberEngine.devanagariDigits("12:30"))
        assertEquals("१,२५,०००", NepaliNumberEngine.devanagariDigits("1,25,000"))
        assertEquals("२०८१/०१/१५", NepaliNumberEngine.devanagariDigits("2081/01/15"))
        assertEquals("५०%", NepaliNumberEngine.devanagariDigits("50%"))
        // Not a plain number: letters, a password-like token, an address, nothing at all.
        for (typed in listOf("5kg", "abc", "a1b2", "user@1.com", "B12", "", "-", "२०८१")) {
            assertEquals(null, NepaliNumberEngine.devanagariDigits(typed), typed)
        }
    }

    // ---- autocorrection ----------------------------------------------------------------------------------

    @Test
    fun numberWordsAreValidInEverySpellingAndNeverCorrected() {
        val words = listOf(
            "उनन्तीस", "उनन्चालीस", "सत्ताइस", "अट्ठाइस", "उनन्सत्तरी", "उनानब्बे", "बैसट्ठी", "पच्चिस", "अस्सी",
            "एकाउन्न", "त्रिपन्न", "छयहत्तर", "सय", "हजार", "लाख", "करोड", "साढे", "पौने", "पाँचौँ",
        )
        for (word in words) {
            assertTrue(autocorrect.isValidWord(word), word)
            assertTrue(autocorrect.corrections(word).isEmpty(), "$word: ${autocorrect.corrections(word)}")
            val row = autocorrect.suggest(word, conservativeAutocorrectOptIn = true, autoCommitThreshold = 0.0)
            assertTrue(row.none { it.isAutoCommit }, "$word: ${row.map { it.text }}")
            assertEquals(word, row.first { it.isVerbatim }.text)
            assertTrue(row[0].isVerbatim, "$word stays first: ${row.map { it.text }}")
        }
    }

    @Test
    fun anythingWrittenWithADigitIsNeverCorrected() {
        val tokens = listOf(
            "२०८१", "१२३", "५औँ", "२०८१मा", "९८४१२३४५६७", "५:३०", "१,२५,०००", "३.५", "रु.५००", "2081", "5kg",
        )
        for (token in tokens) {
            assertTrue(autocorrect.isValidWord(token), token)
            assertTrue(autocorrect.corrections(token).isEmpty(), token)
            val row = autocorrect.suggest(token, conservativeAutocorrectOptIn = true, autoCommitThreshold = 0.0)
            assertTrue(row.none { it.isAutoCommit }, "$token: ${row.map { it.text }}")
            assertTrue(row[0].isVerbatim, "$token stays first: ${row.map { it.text }}")
        }
    }

    @Test
    fun ordinaryMisspellingsAreStillCorrected() {
        // The guard is for numbers only: the correction the existing tests rely on still happens.
        val row = autocorrect.suggest("बिद्यार्थी", conservativeAutocorrectOptIn = true)
        assertTrue(row.any { it.text == "विद्यार्थी" }, row.map { it.text }.toString())
        assertFalse(autocorrect.isValidWord("नमसते"))
    }

    // ---- privacy -----------------------------------------------------------------------------------------

    @Test
    fun nothingTheEngineWritesWithDigitsIsLearnable() {
        // Personalization asks SensitiveTokenFilter before it learns a word. Every digit form the engine
        // produces must be refused there: an amount, a phone number, a date or a time is never learned.
        val written = listOf(
            NepaliNumberEngine.normalize("पाँच सय रुपैयाँ"),
            NepaliNumberEngine.normalize("नौ आठ चार एक दुई तीन चार पाँच छ सात"),
            NepaliNumberEngine.normalize("एक लाख पच्चीस हजार रुपैयाँ"),
            NepaliNumberEngine.normalize("साढे पाँच बजे", NumberOptions(time = TimeForm.CLOCK)),
            NepaliNumberEngine.normalize("वैशाख पन्ध्र गते"),
            NepaliNumberEngine.normalize("तीन दशमलव एक चार"),
            NepaliNumberEngine.normalize("पचास प्रतिशत", NumberOptions(percent = PercentForm.SYMBOL)),
            NepaliNumberEngine.normalize("पाँच सय", NumberOptions(digits = DigitSystem.INTERNATIONAL)),
        )
        var digitTokens = 0
        for (text in written) {
            for (token in text.split(' ')) {
                if (token.none { NepaliDigits.isDigit(it) }) continue
                digitTokens++
                assertFalse(SensitiveTokenFilter.isLearnable(token), "$token in '$text' must not be learnable")
            }
        }
        assertTrue(digitTokens >= written.size, "every sample holds a digit token: $written")
    }

    // ---- prediction --------------------------------------------------------------------------------------

    @Test
    fun afterANumberTheClassifiersAndUnitsAreOffered() {
        for (previous in listOf("पाँच", "बीस", "५", "25", "१२०")) {
            val next = predictor.predictNextWords(previous, maxCandidates = 5).map { it.text }
            assertTrue("जना" in next && "वटा" in next, "$previous: $next")
            assertEquals(next.size, next.distinct().size)
        }
        assertEquals("साल", predictor.predictNextWords("२०८१", maxCandidates = 5)[0].text)
        assertTrue("बजे" in predictor.predictNextWords("७", maxCandidates = 5).map { it.text })
        assertTrue("गते" in predictor.predictNextWords("पन्ध्र", maxCandidates = 5).map { it.text })
        assertTrue(predictor.predictNextWords("५", maxCandidates = 5).none { it.isAutoCommit })
    }

    @Test
    fun aLearnedContinuationStaysInFrontOfTheTable() {
        // With nothing learned the table's own words are offered after a number.
        val plain = predictor.predictNextWords("सन्तानब्बे", maxCandidates = 5).map { it.text }
        assertTrue("जना" in plain, plain.toString())
        // What the user has typed after this number twice outranks every word of the table.
        val overlay = UserLexiconOverlay()
        repeat(2) { overlay.recordCommittedBigram("सन्तानब्बे", "छोरी", isPrivateSession = false) }
        // The table's strongest word weighs 12 (NUMBER_FOLLOWER_WEIGHT).
        assertTrue(overlay.userBigramWeight("सन्तानब्बे", "छोरी") > 12)
        val learned = predictor.predictNextWords("सन्तानब्बे", maxCandidates = 5, overlay = overlay).map { it.text }
        assertEquals("छोरी", learned[0])
        assertTrue("जना" in learned, learned.toString())
        // A word the table also lists keeps the weight it has learned: the table adds nothing to it.
        repeat(2) { overlay.recordCommittedBigram("सन्तानब्बे", "लिटर", isPrivateSession = false) }
        val both = predictor.predictNextWords("सन्तानब्बे", maxCandidates = 5, overlay = overlay)
        assertEquals(setOf("छोरी", "लिटर"), both.take(2).map { it.text }.toSet())
        assertEquals(both[0].confidence, both[1].confidence, 1e-9)
        // A word that is not a number gets nothing from the table.
        val ordinary = predictor.predictNextWords("गरेका", maxCandidates = 5).map { it.text }
        assertFalse("जना" in ordinary, ordinary.toString())
    }

    @Test
    fun wordsThatAreNotNumbersGetNoFollowers() {
        for (previous in listOf("घर", "राम्रो", "पाँचौँ", "पहिलो", "सयौँ")) {
            val next = predictor.predictNextWords(previous, maxCandidates = 8).map { it.text }
            assertFalse("वटा" in next && "जना" in next && "रुपैयाँ" in next, "$previous: $next")
        }
        assertTrue(NepaliNumberEngine.followers("घर").isEmpty())
    }
}

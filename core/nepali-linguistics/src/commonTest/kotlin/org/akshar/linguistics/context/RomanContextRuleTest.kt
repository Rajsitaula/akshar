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
package org.akshar.linguistics.context

import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The kind of the previous word, the table of preferences and the bounded rule that uses them. */
class RomanContextRuleTest {
    private val lexicon = NepaliCoreLexicon.default()

    private fun kind(word: String) = PreviousWordKinds.of(word, lexicon)

    /** Preferences in the order NUMBER, MARKED, VERB, OTHER. */
    private fun table(vararg rows: Pair<String, DoubleArray>): RomanContextClassTable =
        RomanContextClassTable.load(RomanContextClassTable.write(mapOf(*rows)))

    private val classifier = "जना"
    private val verbForm = "जान"

    private fun counting(): RomanContextClassTable = table(
        classifier to doubleArrayOf(2.5, -1.0, -1.5, -2.0),
        verbForm to doubleArrayOf(-2.0, 0.25, 0.5, 0.25),
    )

    @Test
    fun numbersInDigitsAndWordsAndQuantifiersAreNumbers() {
        for (word in listOf("५", "10", "१,५००", "<num>", "पाँच", "दुई", "धेरै")) {
            assertEquals(PreviousWordKind.NUMBER, kind(word), word)
        }
    }

    @Test
    fun aWordTheMorphologyListsAsACopulaIsNotANumber() {
        // The copula is spelled like the numeral six; one word cannot tell them apart.
        assertEquals(PreviousWordKind.OTHER, kind("छ"))
    }

    @Test
    fun markedNounsMarkersAndDigitsWithAMarkerAreMarked() {
        for (word in listOf("घरमा", "घरहरू", "मा", "१०मा")) {
            assertEquals(PreviousWordKind.MARKED, kind(word), word)
        }
    }

    @Test
    fun verbFormsAreVerbs() {
        assertEquals(PreviousWordKind.VERB, kind("गर्छ"))
        assertEquals(PreviousWordKind.VERB, kind("गरेको"))
    }

    @Test
    fun bareNounsNamesLatinWordsAndNothingAreOther() {
        for (word in listOf("घर", "पोखरा", "office", "", "  ")) {
            assertEquals(PreviousWordKind.OTHER, kind(word), "[$word]")
        }
    }

    @Test
    fun tableGivesBackWhatWasWrittenToTheStep() {
        val table = counting()
        assertEquals(2, table.size)
        assertEquals(12 + 2 * 8 + 4, table.sizeBytes)
        assertEquals(2.5, table.preference(classifier, PreviousWordKind.NUMBER), 1e-9)
        assertEquals(-2.0, table.preference(classifier, PreviousWordKind.OTHER), 1e-9)
        assertEquals(0.5, table.preference(verbForm, PreviousWordKind.VERB), 1e-9)
        assertTrue(classifier in table)
        assertFalse("घर" in table)
        assertEquals(0.0, table.preference("घर", PreviousWordKind.NUMBER))
    }

    @Test
    fun valuesAreRoundedToASixteenthAndCutToOneByte() {
        val table = table("घर" to doubleArrayOf(0.26, 100.0, -100.0, 0.0))
        assertEquals(0.25, table.preference("घर", PreviousWordKind.NUMBER), 1e-9)
        assertEquals(127.0 / 16, table.preference("घर", PreviousWordKind.MARKED), 1e-9)
        assertEquals(-8.0, table.preference("घर", PreviousWordKind.VERB), 1e-9)
    }

    @Test
    fun aWordIsFoundWithOrWithoutShapingJoiners() {
        val table = table("श्री" to doubleArrayOf(1.0, 0.0, 0.0, 0.0))
        assertEquals(1.0, table.preference("श\u094D\u200Dरी", PreviousWordKind.NUMBER), 1e-9)
    }

    @Test
    fun damagedFilesAreRefused() {
        val bytes = RomanContextClassTable.write(mapOf(classifier to doubleArrayOf(1.0, 0.0, 0.0, 0.0)))
        val flipped = bytes.copyOf().also { it[14] = (it[14].toInt() xor 1).toByte() }
        assertFailsWith<IllegalArgumentException> { RomanContextClassTable.load(flipped) }
        assertNull(RomanContextClassTable.loadOrNull(flipped))
        assertNull(RomanContextClassTable.loadOrNull(bytes.copyOf(bytes.size - 1)))
        assertNull(RomanContextClassTable.loadOrNull(bytes.copyOf().also { it[0] = 'X'.code.toByte() }))
        assertNull(RomanContextClassTable.loadOrNull(ByteArray(3)))
        assertEquals(0, RomanContextClassTable.load(RomanContextClassTable.write(emptyMap())).size)
    }

    private fun scores() = hashMapOf(classifier to 4.0, verbForm to 4.2, "jana" to 3.0, "घर" to 1.0)

    @Test
    fun withoutAPreviousWordNothingMoves() {
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, numberFollowerBoost = 0.5))
        val scores = scores()
        rule.apply(scores, null, lexicon)
        assertEquals(scores(), scores)
    }

    @Test
    fun theShippedConfigurationMovesNothing() {
        val rule = RomanContextRule(counting())
        assertFalse(rule.config.isActive)
        val scores = scores()
        rule.apply(scores, "५", lexicon)
        assertEquals(scores(), scores)
    }

    @Test
    fun afterANumberTheTableMovesEachCandidateByItsBoundedPreference() {
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, cap = 2.0))
        val scores = scores()
        rule.apply(scores, "५", lexicon)
        // 2.5 is cut to the cap of 2: +0.5. The other reading has -2: -0.5.
        assertEquals(4.5, scores.getValue(classifier), 1e-9)
        assertEquals(3.7, scores.getValue(verbForm), 1e-9)
        assertEquals(3.0, scores.getValue("jana"), 1e-9)
        assertEquals(1.0, scores.getValue("घर"), 1e-9)
    }

    @Test
    fun aLeadOfMoreThanTwiceWeightTimesCapIsNeverOverturned() {
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, cap = 2.0))
        val scores = hashMapOf(classifier to 3.0, verbForm to 4.05)
        rule.apply(scores, "५", lexicon)
        assertTrue(scores.getValue(verbForm) > scores.getValue(classifier))
        for ((word, before) in mapOf(classifier to 3.0, verbForm to 4.05)) {
            assertTrue(abs(scores.getValue(word) - before) <= 0.25 * 2.0 + 1e-9)
        }
    }

    @Test
    fun aKindThatIsNotAskedMovesNothing() {
        val config = RomanContextConfig(weight = 0.25, kinds = setOf(PreviousWordKind.NUMBER))
        val rule = RomanContextRule(counting(), config)
        val scores = scores()
        rule.apply(scores, "घरमा", lexicon)
        assertEquals(scores(), scores)
        rule.apply(scores, "५", lexicon)
        assertTrue(scores.getValue(classifier) > 4.0)
    }

    @Test
    fun theFollowerBoostNeedsNoTableAndOnlyActsAfterANumber() {
        val rule = RomanContextRule(null, RomanContextConfig(numberFollowerBoost = 0.4))
        val afterNumber = scores()
        rule.apply(afterNumber, "५", lexicon)
        assertEquals(4.4, afterNumber.getValue(classifier), 1e-9)
        assertEquals(4.2, afterNumber.getValue(verbForm), 1e-9)
        val afterQuantifier = scores()
        rule.apply(afterQuantifier, "धेरै", lexicon)
        assertEquals(4.4, afterQuantifier.getValue(classifier), 1e-9)
        val afterNoun = scores()
        rule.apply(afterNoun, "पोखरा", lexicon)
        assertEquals(scores(), afterNoun)
    }

    @Test
    fun theTransliteratorRanksByTheRuleOnlyWithAPreviousWord() {
        val transliterator = RomanizedNepaliTransliterator(lexicon)
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, cap = 2.0))
        fun typed(previous: String?, with: RomanContextRule?) =
            transliterator.transliterate("jana", previous, maxCandidates = 8, contextRule = with).map { it.text }

        assertEquals(typed(null, null), typed(null, rule))
        val afterNumber = typed("५", rule)
        assertTrue(classifier in afterNumber && verbForm in afterNumber, afterNumber.toString())
        assertTrue(afterNumber.indexOf(classifier) < afterNumber.indexOf(verbForm), afterNumber.toString())
        val reversed = RomanContextRule(
            table(verbForm to doubleArrayOf(2.0, 0.0, 0.0, 0.0), classifier to doubleArrayOf(-2.0, 0.0, 0.0, 0.0)),
            RomanContextConfig(weight = 0.25, cap = 2.0),
        )
        val other = typed("५", reversed)
        assertTrue(other.indexOf(verbForm) < other.indexOf(classifier), other.toString())
        assertEquals(typed("५", null), typed("५", RomanContextRule(counting())))
    }
}

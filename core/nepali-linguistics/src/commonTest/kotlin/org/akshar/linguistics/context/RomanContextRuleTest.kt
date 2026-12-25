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
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.numbers.NepaliNumberEngine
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
    fun theShippedConfigurationAsksNoTableAndLiftsOnlyFollowersAfterANumber() {
        val rule = RomanContextRule(counting())
        assertEquals(0.0, rule.config.weight)
        val boost = RomanContextConfig.DEFAULT_NUMBER_FOLLOWER_BOOST
        assertTrue(boost > 0.0 && boost <= 0.5, "the follower term is on and bounded")
        for (previous in listOf("५", "<num>", "तीन", "धेरै")) {
            val scores = scores()
            rule.apply(scores, previous, lexicon)
            assertEquals(4.0 + boost, scores.getValue(classifier), 1e-9, previous)
            assertEquals(scores() - classifier, scores - classifier, previous)
        }
        for (previous in listOf("पोखरा", "घरमा", "गर्छ", "छ", "office")) {
            val scores = scores()
            rule.apply(scores, previous, lexicon)
            assertEquals(scores(), scores, previous)
        }
        val alone = scores()
        RomanContextRule.DEFAULT.apply(alone, null, lexicon)
        assertEquals(scores(), alone)
    }

    @Test
    fun isNumberIsTheNumberKindWithoutALexicon() {
        val words = listOf(
            "५", "10", "१,५००", "<num>", "पाँच", "दुई", "धेरै", "कति", "छ", "घर", "घरमा", "मा", "१०मा", "गर्छ",
            "पोखरा", "office", "", "  ", "<foreign>", "जना",
        )
        for (word in words) {
            assertEquals(kind(word) == PreviousWordKind.NUMBER, PreviousWordKinds.isNumber(word), "[$word]")
        }
    }

    @Test
    fun whatTheNumberEngineOffersAfterANumberIsAFollower() {
        for (number in listOf("५", "१२", "२०८१", "३०", "१००")) {
            for (word in NepaliNumberEngine.followers(number, 64)) {
                assertTrue(NepaliNumberEngine.isFollower(word), "$word after $number")
            }
        }
        assertTrue(NepaliNumberEngine.isFollower(classifier))
        for (word in listOf(verbForm, "घर", "मा", "छ", "")) assertFalse(NepaliNumberEngine.isFollower(word), word)
        val all = NepaliNumberEngine.followerWords()
        assertTrue(classifier in all && all.all { NepaliNumberEngine.isFollower(it) } && all == all.sorted())
        assertTrue(all.containsAll(NepaliNumberEngine.followers("५", 64)))
    }

    @Test
    fun afterANumberTheTableMovesEachCandidateByItsBoundedPreference() {
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, cap = 2.0, numberFollowerBoost = 0.0))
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
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, cap = 2.0, numberFollowerBoost = 0.0))
        val scores = hashMapOf(classifier to 3.0, verbForm to 4.05)
        rule.apply(scores, "५", lexicon)
        assertTrue(scores.getValue(verbForm) > scores.getValue(classifier))
        for ((word, before) in mapOf(classifier to 3.0, verbForm to 4.05)) {
            assertTrue(abs(scores.getValue(word) - before) <= 0.25 * 2.0 + 1e-9)
        }
    }

    @Test
    fun aKindThatIsNotAskedMovesNothing() {
        val config = RomanContextConfig(
            weight = 0.25,
            kinds = setOf(PreviousWordKind.NUMBER),
            numberFollowerBoost = 0.0,
        )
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
        val rule = RomanContextRule(counting(), RomanContextConfig(weight = 0.25, cap = 2.0, numberFollowerBoost = 0.0))
        fun typed(previous: String?, with: RomanContextRule?) =
            transliterator.transliterate("jana", previous, maxCandidates = 8, contextRule = with).map { it.text }

        assertEquals(typed(null, null), typed(null, rule))
        val afterNumber = typed("५", rule)
        assertTrue(classifier in afterNumber && verbForm in afterNumber, afterNumber.toString())
        assertTrue(afterNumber.indexOf(classifier) < afterNumber.indexOf(verbForm), afterNumber.toString())
        val reversed = RomanContextRule(
            table(verbForm to doubleArrayOf(2.0, 0.0, 0.0, 0.0), classifier to doubleArrayOf(-2.0, 0.0, 0.0, 0.0)),
            RomanContextConfig(weight = 0.25, cap = 2.0, numberFollowerBoost = 0.0),
        )
        val other = typed("५", reversed)
        assertTrue(other.indexOf(verbForm) < other.indexOf(classifier), other.toString())
        assertEquals(typed("५", null), typed("५", RomanContextRule(counting())))
    }

    @Test
    fun theTransliteratorLiftsAFollowerAfterANumberAndNowhereElse() {
        val transliterator = RomanizedNepaliTransliterator(lexicon)
        val off = RomanContextRule(null, RomanContextConfig(numberFollowerBoost = 0.0))
        val strong = RomanContextRule(null, RomanContextConfig(numberFollowerBoost = 0.5))
        fun typed(previous: String?, with: RomanContextRule?) =
            transliterator.transliterate("jana", previous, maxCandidates = 8, contextRule = with).map { it.text }

        for (previous in listOf(null, "पोखरा", "घरमा")) assertEquals(typed(previous, off), typed(previous, null))
        for (number in listOf("५", "5", "तीन", "धेरै")) {
            val without = typed(number, off)
            val shipped = typed(number, null)
            assertTrue(classifier in without && classifier in shipped, "$number: $without $shipped")
            assertTrue(shipped.indexOf(classifier) <= without.indexOf(classifier), "$number: $without $shipped")
            assertEquals(classifier, typed(number, strong).first { it == classifier || it == verbForm }, number)
        }
    }

    @Test
    fun theFollowerBoostIsTheSameShareOfAWeightOnEveryRankingScale() {
        val boost = RomanContextConfig.DEFAULT_NUMBER_FOLLOWER_BOOST
        assertEquals(boost, RomanContextConfig.numberFollowerBoostFor(RomanContextConfig.FREQUENCY_SCORE_WEIGHT), 1e-12)
        val twice = RomanContextConfig.numberFollowerBoostFor(2 * RomanContextConfig.FREQUENCY_SCORE_WEIGHT)
        assertEquals(2 * boost, twice, 1e-12)
    }

    @Test
    fun afterANumberACompletionThatIsAFollowerLeadsAndElsewhereTheHeavierWordDoes() {
        // The classifier is stored lighter than the verb form, as the dictionary build stores it.
        val predictor = NepaliWordPredictor(NepaliCoreLexicon.fromText("$classifier 596\n$verbForm 667\nघर 600\n"))
        fun completed(previous: String?) = predictor.predictCompletions("ज", previous).map { it.text }
        for (previous in listOf(null, "घर", "पोखरा")) assertEquals(listOf(verbForm, classifier), completed(previous))
        for (number in listOf("५", "5", "तीन", "धेरै")) assertEquals(listOf(classifier, verbForm), completed(number))
    }

    @Test
    fun afterANumberFollowersOfOnePairWeightKeepTheNumberEnginesOrder() {
        val order = NepaliNumberEngine.followers("एक", 64)
        val later = order.last { it != classifier && NepaliNumberEngine.isFollower(it) }
        assertTrue(order.indexOf(classifier) < order.indexOf(later))
        // The later follower is the heavier word, and so is a word that is no follower.
        val lexicon = NepaliCoreLexicon.fromText(
            "$classifier 300\n$later 700\nकिताब 900\nएक 800\nघर 600\n",
            "एक $classifier 40\nएक $later 40\nएक किताब 40\nघर $classifier 40\nघर $later 40\nघर किताब 40\n",
        )
        val predictor = NepaliWordPredictor(lexicon)
        fun next(previous: String) = predictor.predictNextWords(previous, maxCandidates = 3).map { it.text }
        assertEquals(listOf("किताब", later, classifier), next("घर"))
        // After a number the two followers swap among their own places; the other word stays.
        assertEquals(listOf("किताब", classifier, later), next("एक"))
    }

    // A pair table: rows for a word after one previous word.

    private fun pairs(vararg rows: Pair<Pair<String, String>, Double>): RomanContextClassTable =
        RomanContextClassTable.load(RomanContextClassTable.writePairs(mapOf(*rows)))

    private fun pairRule(table: RomanContextClassTable, weight: Double = 0.2, cap: Double = 2.0) = RomanContextRule(
        table = null,
        config = RomanContextConfig(numberFollowerBoost = 0.0, pairWeight = weight, pairCap = cap),
        pairTable = table,
    )

    @Test
    fun aPairTableGivesBackItsRowsAndNothingForAnotherPair() {
        val table = pairs(("पोखरा" to verbForm) to 1.5, ("<num>" to classifier) to 2.0)
        assertEquals(RomanContextClassTable.Rows.WORD_AFTER_WORD, table.rows)
        assertEquals(2, table.size)
        assertEquals(12 + 2 * 5 + 4, table.sizeBytes)
        assertEquals(1.5, table.pairPreference("पोखरा", verbForm), 1e-9)
        assertEquals(2.0, table.pairPreference("<num>", classifier), 1e-9)
        assertEquals(0.0, table.pairPreference(verbForm, "पोखरा"))
        assertEquals(0.0, table.pairPreference("पोखरा", classifier))
        // The two kinds of table do not answer for each other.
        assertEquals(0.0, table.preference(verbForm, PreviousWordKind.OTHER))
        assertFalse(verbForm in table)
        assertEquals(RomanContextClassTable.Rows.WORD_BY_KIND, counting().rows)
        assertEquals(0.0, counting().pairPreference("पोखरा", verbForm))
    }

    @Test
    fun aPairFileWithAnUnknownKindOfRowsIsRefused() {
        val bytes = RomanContextClassTable.writePairs(mapOf(("पोखरा" to verbForm) to 1.0))
        assertEquals(1, bytes[7].toInt())
        assertNull(RomanContextClassTable.loadOrNull(bytes.copyOf().also { it[7] = 2 }))
    }

    @Test
    fun thePreviousWordOfAPairIsTheNumberTokenForDigitsAndTheLookupFormOfAWord() {
        assertEquals("<num>", PreviousWordKinds.contextToken("५"))
        assertEquals("<num>", PreviousWordKinds.contextToken("1,500"))
        assertEquals("<num>", PreviousWordKinds.contextToken("<num>"))
        assertEquals("मा", PreviousWordKinds.contextToken("१०मा"))
        assertEquals("श्री", PreviousWordKinds.contextToken(" श\u094D\u200Dरी "))
        for (none in listOf("office", "", "  ", "<foreign>")) assertNull(PreviousWordKinds.contextToken(none), none)
    }

    @Test
    fun aPairRowRaisesItsWordAfterItsPreviousWordOnlyAndByWeightTimesCapAtMost() {
        val rule = pairRule(pairs(("पोखरा" to classifier) to 5.0, ("<num>" to verbForm) to 1.0))
        val after = scores().also { rule.apply(it, "पोखरा", lexicon) }
        assertEquals(4.0 + 0.2 * 2.0, after.getValue(classifier), 1e-9)
        assertEquals(4.2, after.getValue(verbForm), 1e-9)
        assertEquals(3.0, after.getValue("jana"), 1e-9)
        val afterNumber = scores().also { rule.apply(it, "७", lexicon) }
        assertEquals(4.0, afterNumber.getValue(classifier), 1e-9)
        assertEquals(4.2 + 0.2 * 1.0, afterNumber.getValue(verbForm), 1e-9)
        for (previous in listOf(null, "घर", "office")) {
            assertEquals(scores(), scores().also { rule.apply(it, previous, lexicon) }, previous.toString())
        }
    }

    @Test
    fun aPairTableIsNotAskedInTheShippedConfigurationOrInAFieldWithoutSuggestions() {
        val table = pairs(("पोखरा" to classifier) to 5.0)
        val shipped = RomanContextRule(null, RomanContextConfig.DEFAULT, table)
        assertEquals(scores(), scores().also { shipped.apply(it, "पोखरा", lexicon) })
        val rule = pairRule(table)
        assertTrue(rule.forField(suggestionsAllowed = true) === rule)
        val silent = rule.forField(suggestionsAllowed = false)
        assertNull(silent.table)
        assertNull(silent.pairTable)
        assertEquals(scores(), scores().also { silent.apply(it, "पोखरा", lexicon) })
        // What the shipped rule does without a table stays: a follower after a number.
        assertEquals(
            scores().also { RomanContextRule.DEFAULT.apply(it, "७", lexicon) },
            scores().also { silent.apply(it, "७", lexicon) },
        )
    }

    @Test
    fun theTransliteratorRanksByAPairRowOnlyAfterItsPreviousWord() {
        val transliterator = RomanizedNepaliTransliterator(lexicon)
        fun typed(previous: String?, with: RomanContextRule?) =
            transliterator.transliterate("jana", previous, maxCandidates = 8, contextRule = with).map { it.text }
        val plain = typed("घर", null)
        assertTrue(classifier in plain && verbForm in plain, plain.toString())
        val (ahead, behind) = listOf(classifier, verbForm).sortedBy { plain.indexOf(it) }
        val rule = pairRule(pairs(("घर" to behind) to 5.0), weight = 1.0, cap = 5.0)
        val moved = typed("घर", rule)
        assertTrue(moved.indexOf(behind) < moved.indexOf(ahead), moved.toString())
        assertEquals(typed("पोखरा", null), typed("पोखरा", rule))
        assertEquals(typed(null, null), typed(null, rule))
    }
}

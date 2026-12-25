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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The tool that counts which reading of a key follows which previous word and writes the pair table. */
class ContextPairTableBuilderTest {
    private val lexicon = NepaliCoreLexicon.default()
    private val classifier = "जना"
    private val verbForm = "जान"
    private val keyOptions = ContextPairTableBuilder.KeyOptions(minWordCount = 2, minReadingCount = 10)
    private val options =
        ContextPairTableBuilder.Options(minCount = 3, minDocuments = 3, minGroups = 2, smoothing = 1.0)

    /** Sentences with the document they are in and the group of that document. */
    private class Text {
        val lines = ArrayList<Triple<String, Long, String?>>()
        private var document = 0L

        /** [times] documents of one sentence each, shared out over [groups] groups. */
        fun add(sentence: String, times: Int, groups: List<String?> = listOf(null)) {
            repeat(times) { lines.add(Triple(sentence, ++document, groups[it % groups.size])) }
        }

        /** One document that repeats one sentence. */
        fun addOneDocument(sentence: String, times: Int, group: String? = null) {
            document++
            repeat(times) { lines.add(Triple(sentence, document, group)) }
        }
    }

    private fun text(): Text = Text().apply {
        // The verb form is the more frequent reading of the key; after a number the classifier leads.
        add("हामी पोखरा $verbForm चाहन्छौँ", 40, listOf("a", "b", "c"))
        add("त्यहाँ <num> $classifier थिए", 20, listOf("a", "b", "c"))
        add("घर $verbForm", 6, listOf("a", "b"))
        add("घर $classifier", 2, listOf("a"))
    }

    private fun counted(text: Text, keys: ContextPairTableBuilder.KeyOptions = keyOptions): ContextPairTableBuilder {
        val builder = ContextPairTableBuilder(lexicon)
        for ((line, _, _) in text.lines) builder.countWords(line.split(' '))
        builder.chooseKeys(keys)
        for ((line, document, group) in text.lines) builder.countPairs(line.split(' '), document, group)
        return builder
    }

    @Test
    fun aKeyWithTwoCommonReadingsGetsARowWhereTheLeadIsNotItsDefault() {
        val result = counted(text()).build(options)
        val key = result.keys.single()
        assertEquals(listOf(verbForm, classifier), key.readings)
        assertEquals(listOf(46, 22), key.counts)
        val row = result.rows.single()
        assertEquals("<num>", row.previous)
        assertEquals(classifier, row.word)
        assertEquals(key.key, row.key)
        assertEquals(20, row.count)
        assertEquals(20, row.documents)
        assertEquals(3, row.groups)
        assertEquals(20, row.contextCount)
        assertTrue(row.preference > 0.9, row.preference.toString())
        // Three contexts pass the limits; two of them lead to the default and need no row.
        assertEquals(3, result.contextsWithEvidence)
    }

    @Test
    fun theReaderGivesTheBuiltRowsAndTheRuleUsesThem() {
        val result = counted(text()).build(options)
        val table = RomanContextClassTable.load(result.bytes)
        assertEquals(RomanContextClassTable.Rows.WORD_AFTER_WORD, table.rows)
        assertEquals(1, table.size)
        assertTrue(table.pairPreference("<num>", classifier) > 0.9)
        assertEquals(0.0, table.pairPreference("<num>", verbForm))
        assertEquals(0.0, table.pairPreference("पोखरा", verbForm))
        val rule = RomanContextRule(null, RomanContextConfig(numberFollowerBoost = 0.0, pairWeight = 1.0), table)
        val scores = hashMapOf(classifier to 4.0, verbForm to 4.2)
        rule.apply(scores, "५", lexicon)
        assertTrue(scores.getValue(classifier) > scores.getValue(verbForm))
    }

    @Test
    fun allRowsKeepsTheLeadOfEveryContext() {
        val rows = counted(text()).build(options.copy(decisionRowsOnly = false)).rows.map { it.previous to it.word }
        assertEquals(setOf("<num>" to classifier, "पोखरा" to verbForm, "घर" to verbForm), rows.toSet())
    }

    @Test
    fun aPairOfOneDocumentOrOfOneGroupGetsNoRow() {
        val oneDocument = Text().apply {
            add("हामी पोखरा $verbForm चाहन्छौँ", 40, listOf("a", "b", "c"))
            addOneDocument("त्यहाँ <num> $classifier थिए", 20, "a")
        }
        assertTrue(counted(oneDocument).build(options).rows.isEmpty())
        val oneGroup = Text().apply {
            add("हामी पोखरा $verbForm चाहन्छौँ", 40, listOf("a", "b", "c"))
            add("त्यहाँ <num> $classifier थिए", 20, listOf("a"))
        }
        assertTrue(counted(oneGroup).build(options).rows.isEmpty())
        assertEquals(1, counted(oneGroup).build(options.copy(minGroups = 1)).rows.size)
        // Documents without a group are groups of their own.
        val noGroups = Text().apply {
            add("हामी पोखरा $verbForm चाहन्छौँ", 40)
            add("त्यहाँ <num> $classifier थिए", 20)
        }
        assertEquals(1, counted(noGroups).build(options).rows.size)
    }

    @Test
    fun aShareOrAMarginTheLeadDoesNotReachGivesNoRow() {
        val mixed = text().apply { add("त्यहाँ <num> $verbForm थिए", 8, listOf("a", "b")) }
        val builder = counted(mixed)
        val row = builder.build(options).rows.single()
        assertEquals(20, row.count)
        assertEquals(28, row.contextCount)
        assertEquals(1, builder.build(options.copy(minShare = 0.7)).rows.size)
        assertTrue(builder.build(options.copy(minShare = 0.75)).rows.isEmpty())
        assertEquals(1, builder.build(options.copy(margin = 2.5)).rows.size)
        assertTrue(builder.build(options.copy(margin = 2.6)).rows.isEmpty())
    }

    @Test
    fun aKeyWhoseSecondReadingIsRareIsNotCounted() {
        val builder = counted(text(), keyOptions.copy(minReadingCount = 30))
        assertTrue(builder.build(options).keys.isEmpty())
        assertEquals(0L, builder.pairTokens)
        val byRatio = counted(text(), keyOptions.copy(minReadingRatio = 0.6))
        assertTrue(byRatio.build(options).keys.isEmpty())
    }

    @Test
    fun wordsAndPairsHandedInAsListsAreLeftOut() {
        val builder = counted(text())
        assertTrue(builder.build(options.copy(excludedPrevious = setOf("<num>"))).rows.isEmpty())
        assertTrue(builder.build(options.copy(excludedPairs = setOf("<num>" to classifier))).rows.isEmpty())
        val both = builder.build(options.copy(nameWords = setOf("<num>", classifier)))
        assertTrue(both.rows.isEmpty())
        assertEquals(1, both.droppedByLists)
        assertEquals(1, builder.build(options.copy(nameWords = setOf(classifier))).rows.size)
        // An excluded word is no reading, so its key has one reading left and is not counted.
        val without = counted(text(), keyOptions.copy(excludedWords = setOf(classifier)))
        assertTrue(without.build(options).keys.isEmpty())
    }

    @Test
    fun theCheckCountsWhatTheTableCorrectsAndBreaks() {
        val result = counted(text()).build(options)
        val table = RomanContextClassTable.load(result.bytes)
        val check = ContextPairTableCheck(result.keys, lexicon)
        val counts = ContextPairTableCheck.Counts()
        for (line in listOf("त्यहाँ <num> $classifier थिए", "म <num> $verbForm", "घर $classifier", "पोखरा $verbForm")) {
            check.count(line.split(' '), table, counts)
        }
        assertEquals(4, counts.tokens)
        assertEquals(2, counts.defaultRight)
        assertEquals(2, counts.tableRight)
        assertEquals(2, counts.withRow)
        assertEquals(1, counts.corrected)
        assertEquals(1, counts.broken)
        assertEquals(1, counts.correctedByKind[PreviousWordKind.NUMBER.ordinal])
        assertEquals(1, counts.brokenByKind[PreviousWordKind.NUMBER.ordinal])
        assertEquals(listOf(1, 1), counts.byKey.getValue(result.keys.single().key).toList())
    }
}

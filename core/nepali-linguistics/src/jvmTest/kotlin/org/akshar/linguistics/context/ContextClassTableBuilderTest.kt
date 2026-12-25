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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The tool that counts the kind of the previous word and writes the table. */
class ContextClassTableBuilderTest {
    private val lexicon = NepaliCoreLexicon.default()
    private val options = ContextClassTableBuilder.Options(minCount = 5, minPreference = 0.3, smoothing = 1.0)

    private fun counted(): ContextClassTableBuilder {
        val builder = ContextClassTableBuilder(lexicon)
        repeat(30) { builder.addLine("त्यहाँ <num> जना थिए") }
        repeat(6) { builder.addLine("पोखरा जना") }
        repeat(30) { builder.addLine("हामी पोखरा जान चाहन्छौँ") }
        repeat(1) { builder.addLine("<num> जान") }
        repeat(40) { builder.addLine("घर राम्रो छ") }
        repeat(40) { builder.addLine("<num> <foreign> कखगघङ") }
        return builder
    }

    @Test
    fun aWordSeenAfterNumbersPrefersNumbersAndItsRivalDoesNot() {
        val result = counted().build(options)
        val rows = result.rows.associateBy { it.word }
        val classifier = rows.getValue("जना")
        val verbForm = rows.getValue("जान")
        assertEquals(classifier.key, verbForm.key)
        assertTrue(classifier.preferences[PreviousWordKind.NUMBER.ordinal] > 1.0)
        assertTrue(classifier.preferences[PreviousWordKind.OTHER.ordinal] < 0.0)
        assertTrue(verbForm.preferences[PreviousWordKind.NUMBER.ordinal] < 0.0)
        assertTrue(verbForm.preferences[PreviousWordKind.OTHER.ordinal] > 0.0)
        assertEquals(30, classifier.counts[PreviousWordKind.NUMBER.ordinal])
        assertEquals(6, classifier.counts[PreviousWordKind.OTHER.ordinal])
    }

    @Test
    fun theReaderGivesTheBuiltPreferencesToTheStep() {
        val result = counted().build(options)
        val table = RomanContextClassTable.load(result.bytes)
        assertEquals(result.rows.size, table.size)
        for (row in result.rows) {
            for (kind in PreviousWordKind.entries) {
                val wanted = row.preferences[kind.ordinal].coerceIn(-8.0, 127.0 / 16)
                assertTrue(abs(table.preference(row.word, kind) - wanted) <= 1.0 / 32 + 1e-9, row.word)
            }
        }
    }

    @Test
    fun onlyWordsWithARivalOnTheSameKeyGetARowUnlessAskedOtherwise() {
        val builder = counted()
        val withRival = builder.build(options).rows.map { it.word }.toSet()
        assertEquals(setOf("जना", "जान"), withRival)
        val all = builder.build(options.copy(needsCompetitor = false)).rows.map { it.word }.toSet()
        assertTrue(all.containsAll(withRival) && all.size > withRival.size, all.toString())
    }

    @Test
    fun classTokensAreContextAndNotWordsAndUnknownWordsGetNoRow() {
        val builder = counted()
        val result = builder.build(options.copy(needsCompetitor = false, minPreference = 0.0))
        // 30*3 + 6*2 + 30*4 + 1*1 + 40*3 + 40*1 word tokens; the class tokens are not among them.
        assertEquals(383L, result.totals.sum())
        // A word after a class token at the start of a line follows that token, not the line start.
        assertEquals(30L + 6L + 30L + 40L, result.totals[ContextClassTableBuilder.START])
        assertEquals(30L + 1L, result.totals[PreviousWordKind.NUMBER.ordinal])
        assertNull(result.rows.firstOrNull { it.word == "कखगघङ" })
        assertNull(result.rows.firstOrNull { it.word.startsWith("<") })
        assertEquals(30L + 6L + 30L + 1L + 40L + 40L, builder.sentences)
    }

    @Test
    fun numberAgainstRestPoolsTheOtherKindsIntoOnePreference() {
        val four = counted().build(options).rows.associateBy { it.word }
        val two = counted().build(options.copy(numberAgainstRest = true)).rows.associateBy { it.word }
        val number = PreviousWordKind.NUMBER.ordinal
        for (word in listOf("जना", "जान")) {
            val pooled = two.getValue(word).preferences
            // The number column is the same question in both tables.
            assertEquals(four.getValue(word).preferences[number], pooled[number], 1e-12, word)
            val rest = PreviousWordKind.entries.filter { it != PreviousWordKind.NUMBER }.map { pooled[it.ordinal] }
            assertTrue(rest.all { it == rest[0] }, word)
        }
        // A classifier is rare after anything but a number; its rival is not.
        assertTrue(two.getValue("जना").preferences[PreviousWordKind.OTHER.ordinal] < -0.5)
        assertTrue(abs(two.getValue("जान").preferences[PreviousWordKind.OTHER.ordinal]) < 0.5)
    }

    @Test
    fun rareWordsAndWordsWithoutAPreferenceGetNoRow() {
        val builder = counted()
        assertTrue(builder.build(options.copy(minCount = 37)).rows.isEmpty())
        assertTrue(builder.build(options.copy(minPreference = 7.0)).rows.isEmpty())
    }

    @Test
    fun theSameTextGivesTheSameFile() {
        assertContentEquals(counted().build(options).bytes, counted().build(options).bytes)
    }
}

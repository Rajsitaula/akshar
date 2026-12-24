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

package org.akshar.linguistics.benchmark

import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.NepaliCoreLexicon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AksharWordCoverageTest {

    private val lexicon = NepaliCoreLexicon.default()

    @Test
    fun aListedWordIsKnownFromTheLexicon() {
        val word = AksharBenchmarkCli.describeWord("घर", lexicon)

        assertTrue(word.known)
        assertEquals("lexicon", word.how)
        assertTrue(word.frequency > 0)
        assertEquals("", word.root)
    }

    @Test
    fun aNounWithAPostpositionIsKnownFromMorphology() {
        assertFalse("घरबाटनै" in lexicon)

        val word = AksharBenchmarkCli.describeWord("घरबाटनै", lexicon)

        assertTrue(word.known)
        assertEquals("morphology", word.how)
        assertEquals("घर", word.root)
        assertEquals("बाटनै", word.suffix)
        assertEquals("", word.tier)
    }

    @Test
    fun aNonWordIsUnknownInBothSenses() {
        val word = AksharBenchmarkCli.describeWord("क्ष्वझठ", lexicon)

        assertFalse(word.known)
        assertFalse(word.typingKnown)
        assertFalse(word.ranked)
        assertEquals("unknown", word.how)
    }

    @Test
    fun aWordIsLookedUpAsWrittenBecauseTheDecoderDoesNotReorderMarks() {
        // The nasal mark typed before the vowel sign: the composer would repair it, the decoder does not.
        val misordered = "कहँा"
        assertEquals("कहाँ", DevanagariUnicodeComposer.normalizeDevanagari(misordered))
        assertTrue("कहाँ" in lexicon)
        assertFalse(misordered in lexicon)

        val word = AksharBenchmarkCli.describeWord(misordered, lexicon)

        assertFalse(word.how == "lexicon")
        assertEquals(misordered, word.word)
    }

    @Test
    fun everyRowHasTheColumnsOfTheHeader() {
        val columns = AksharBenchmarkCli.WORD_COVERAGE_HEADER.split('\t').size

        for (word in listOf("घर", "घरबाट", "क्ष्वझठ")) {
            assertEquals(columns, AksharBenchmarkCli.describeWord(word, lexicon).toTsv().split('\t').size)
        }
    }
}

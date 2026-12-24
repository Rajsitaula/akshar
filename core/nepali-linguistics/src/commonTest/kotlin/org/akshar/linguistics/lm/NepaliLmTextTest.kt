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

package org.akshar.linguistics.lm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NepaliLmTextTest {

    @Test
    fun punctuationAndSymbolsSeparateWordsAndAreDropped() {
        assertEquals(
            listOf("रमेश", "पसल", "गयो", "र", "तरकारी", "किन्यो"),
            NepaliLmText.tokenize("रमेश, पसल गयो; र \"तरकारी\" (किन्यो)..."),
        )
        assertEquals(listOf("नेपाल", "भारत", "सीमा"), NepaliLmText.tokenize("नेपाल-भारत सीमा"))
        assertEquals(listOf("डा", "शर्मा"), NepaliLmText.tokenize("डा. शर्मा"))
    }

    @Test
    fun sentencesEndAtDandaQuestionExclamationAndLineBreakButNotAtAFullStop() {
        assertEquals(
            listOf(listOf("म", "घर", "जान्छु"), listOf("तिमी", "आउँछौ"), listOf("हो"), listOf("राम्रो", "छ")),
            NepaliLmText.sentences("म घर जान्छु। तिमी आउँछौ? हो!\nराम्रो छ॥"),
        )
        assertEquals(listOf(listOf("रु", "<num>", "तिर्नु", "पर्छ")), NepaliLmText.sentences("रु. 3.5 तिर्नु पर्छ"))
        assertTrue(NepaliLmText.sentences(" ।। ? \n").isEmpty())
    }

    @Test
    fun numbersAndLatinWordsBecomeClassTokens() {
        assertEquals(
            listOf("सन्", "<num>", "मा", "<num>", "जना", "आए"),
            NepaliLmText.tokenize("सन् 2020 मा १०,००० जना आए"),
        )
        assertEquals(listOf("मिति", "<num>", "गते"), NepaliLmText.tokenize("मिति २०७७/०१/१५ गते"))
        assertEquals(listOf("म", "<foreign>", "चलाउँछु"), NepaliLmText.tokenize("म Facebook Messenger चलाउँछु"))
        assertEquals(listOf("<foreign>"), NepaliLmText.tokenize("don't café"))
    }

    @Test
    fun aTokenThatMixesClassesIsSplit() {
        assertEquals(listOf("<num>", "को", "बजेट"), NepaliLmText.tokenize("२०७७को बजेट"))
        assertEquals(listOf("कोभिड", "<num>"), NepaliLmText.tokenize("कोभिड१९"))
        assertEquals(listOf("<foreign>", "<num>", "<foreign>"), NepaliLmText.tokenize("covid19x"))
    }

    @Test
    fun aRunOfTheSameClassTokenIsWrittenOnceWithinASentence() {
        assertEquals(listOf("<num>", "र", "<num>"), NepaliLmText.tokenize("10 20 30 र 40"))
        assertEquals(listOf(listOf("<num>"), listOf("<num>")), NepaliLmText.sentences("10। 20"))
    }

    @Test
    fun devanagariTokensAreRepairedLikeTheKeyboardDoes() {
        // base + sign written as two code points, alternate eyelash-ra, stray joiner
        assertEquals(listOf("आमा"), NepaliLmText.tokenize("अामा"))
        assertEquals(listOf("गर्\u200Dयो"), NepaliLmText.tokenize("गऱ्यो"))
        assertEquals(listOf("घर"), NepaliLmText.tokenize("घ\u200Dर"))
        assertEquals(listOf("गर्\u200Dयो"), NepaliLmText.tokenize("गर्\u200Dयो"))
    }

    @Test
    fun tokensThatCannotBeWordsBecomeUnknown() {
        assertEquals(listOf("<unk>", "घर"), NepaliLmText.tokenize("ँ घर"))
        assertEquals(listOf("<unk>"), NepaliLmText.tokenize("क".repeat(NepaliLmText.MAX_WORD_CHARS + 1)))
        assertEquals(listOf("क".repeat(NepaliLmText.MAX_WORD_CHARS)), NepaliLmText.tokenize("क".repeat(32)))
        assertTrue(NepaliLmText.tokenize("\u200D \u200C").isEmpty())
        assertTrue(NepaliLmText.tokenize("中文 العربية").isEmpty())
    }

    @Test
    fun contextTokensAreTheWordsOfTheSentenceBeingWritten() {
        assertEquals(listOf("आज", "म"), NepaliLmText.contextTokens("हिजो पानी पर्‍यो। आज म"))
        assertTrue(NepaliLmText.contextTokens("हिजो पानी पर्‍यो। ").isEmpty())
        assertTrue(NepaliLmText.contextTokens("").isEmpty())
        assertEquals(listOf("किन"), NepaliLmText.contextTokens("के भयो?\nकिन"))
    }

    @Test
    fun wordKeyDropsJoinersOnly() {
        assertEquals("गर्यो", NepaliLmText.wordKey("गर्\u200Dयो"))
        assertEquals("उद्गम", NepaliLmText.wordKey("उद्\u200Cगम"))
        assertEquals("घर", NepaliLmText.wordKey("घर"))
    }

    @Test
    fun modelWordsNeedABaseLetterAndOnlyDevanagari() {
        assertTrue(NepaliLmText.isModelWord("घर"))
        assertTrue(NepaliLmText.isModelWord("ॐ"))
        assertTrue(NepaliLmText.isModelWord("अ"))
        assertFalse(NepaliLmText.isModelWord(""))
        assertFalse(NepaliLmText.isModelWord("ा"))
        assertFalse(NepaliLmText.isModelWord("घर1"))
        assertFalse(NepaliLmText.isModelWord("२०"))
        assertFalse(NepaliLmText.isModelWord("घर।"))
    }
}

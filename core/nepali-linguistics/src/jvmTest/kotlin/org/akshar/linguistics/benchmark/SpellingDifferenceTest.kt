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

import kotlin.test.Test
import kotlin.test.assertEquals

/** The names the measurements give to the difference between two spellings. */
class SpellingDifferenceTest {
    private fun of(first: String, second: String) = SpellingDifference.of(first, second)

    @Test
    fun oneClassOfConfusionIsNamed() {
        assertEquals(SpellingDifference.SAME, of("पानी", "पानी"))
        assertEquals(SpellingDifference.I_LENGTH, of("दिन", "दीन"))
        assertEquals(SpellingDifference.U_LENGTH, of("फुल", "फूल"))
        assertEquals(SpellingDifference.A_LENGTH, of("कम", "काम"))
        assertEquals(SpellingDifference.SIBILANT, of("विकास", "विकाश"))
        assertEquals(SpellingDifference.NA_NNA, of("निर्णय", "निर्नय"))
        assertEquals(SpellingDifference.BA_VA, of("विकास", "बिकास"))
        assertEquals(SpellingDifference.NASAL_SIGN, of("हाँस", "हांस"))
        assertEquals(SpellingDifference.HALANT_OR_CONJUNCT, of("नमस्ते", "नमसते"))
    }

    @Test
    fun theOrderOfTheWordsDoesNotMatter() {
        for ((first, second) in listOf("दिन" to "दीन", "नमस्ते" to "नमसते", "पानी" to "पान", "घर" to "वन")) {
            assertEquals(of(first, second), of(second, first))
        }
    }

    @Test
    fun severalClassesTogetherAreNotOneOfThem() {
        assertEquals(SpellingDifference.SEVERAL, of("विकास", "बिकाश"))
    }

    @Test
    fun oneCharacterMoreOrLessOfNoClass() {
        assertEquals(SpellingDifference.MISSING_OR_EXTRA, of("पानी", "पान"))
        assertEquals(SpellingDifference.MISSING_OR_EXTRA, of("सागर", "सागरर"))
    }

    @Test
    fun anotherWordIsOther() {
        assertEquals(SpellingDifference.OTHER, of("घर", "वन"))
        assertEquals(SpellingDifference.OTHER, of("पानी", "खाना"))
    }
}

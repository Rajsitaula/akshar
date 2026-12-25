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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NepaliNumberWordsTest {

    private val engine = NepaliNumberEngine

    /** Written out by hand, independently of the engine's table: the word the engine must write for 0 to 99. */
    private val expected: List<String> = listOf(
        "शून्य", "एक", "दुई", "तीन", "चार", "पाँच", "छ", "सात", "आठ", "नौ",
        "दश", "एघार", "बाह्र", "तेह्र", "चौध", "पन्ध्र", "सोह्र", "सत्र", "अठार", "उन्नाइस",
        "बीस", "एक्काइस", "बाइस", "तेइस", "चौबीस", "पच्चीस", "छब्बीस", "सत्ताइस", "अट्ठाइस", "उनन्तीस",
        "तीस", "एकतीस", "बत्तीस", "तेत्तीस", "चौँतीस", "पैँतीस", "छत्तीस", "सैँतीस", "अठतीस", "उनन्चालीस",
        "चालीस", "एकचालीस", "बयालीस", "त्रिचालीस", "चवालीस", "पैँतालीस", "छयालीस", "सतचालीस", "अठचालीस", "उनन्चास",
        "पचास", "एकाउन्न", "बाउन्न", "त्रिपन्न", "चवन्न", "पचपन्न", "छपन्न", "सन्ताउन्न", "अन्ठाउन्न", "उनन्साठी",
        "साठी", "एकसट्ठी", "बैसट्ठी", "त्रिसट्ठी", "चौसट्ठी", "पैँसट्ठी", "छैसट्ठी", "सतसट्ठी", "अठसट्ठी", "उनन्सत्तरी",
        "सत्तरी", "एकहत्तर", "बहत्तर", "त्रिहत्तर", "चौहत्तर", "पचहत्तर", "छयहत्तर", "सतहत्तर", "अठहत्तर", "उनासी",
        "असी", "एकासी", "बयासी", "त्रियासी", "चौरासी", "पचासी", "छयासी", "सतासी", "अठासी", "उनानब्बे",
        "नब्बे", "एकानब्बे", "बयानब्बे", "त्रियानब्बे", "चौरानब्बे", "पन्चानब्बे", "छयानब्बे", "सन्तानब्बे",
        "अन्ठानब्बे",
        "उनान्सय",
    )

    @Test
    fun tableOfZeroToNinetyNineBothWays() {
        assertEquals(100, expected.size)
        for (value in 0..99) {
            assertEquals(expected[value], NepaliNumberWords.cardinal(value), "word for $value")
            assertEquals(expected[value], NepaliNumberWords.cardinalWords(value.toLong()), "words for $value")
            assertEquals(value.toLong(), NepaliNumberWords.valueOfWord(expected[value]), "value of ${expected[value]}")
            assertEquals(value.toLong(), engine.valueOf(expected[value]), "parse of ${expected[value]}")
        }
    }

    @Test
    fun everyListedSpellingReadsAsItsOwnValueOnly() {
        val seen = HashMap<String, Int>()
        for (value in 0..99) {
            for (spelling in NepaliNumberWords.spellings(value)) {
                assertEquals(value.toLong(), NepaliNumberWords.valueOfWord(spelling), spelling)
                val key = NepaliNumberWords.fold(spelling)
                val other = seen.put(key, value)
                assertTrue(other == null || other == value, "$spelling folds onto the word for $other")
            }
        }
    }

    @Test
    fun spellingVariantsAreRead() {
        val variants = mapOf(
            "छः" to 6, "सत्ह्र" to 17, "उनन्चालिस" to 39, "बिस" to 20, "वीस" to 20, "तिन" to 3, "दुइ" to 2, "दस" to 10,
            "पांच" to 5, "पाच" to 5, "पंध्र" to 15, "चौंतीस" to 34, "चौतिस" to 34, "पैंतालिस" to 45, "अठ्ठाइस" to 28,
            "अट्ठाईस" to 28, "एक्काईस" to 21, "पञ्चानब्बे" to 95, "पंचानब्बे" to 95, "अस्सी" to 80, "उनान्नब्बे" to 89,
            "छयसट्ठी" to 66, "बयसट्ठी" to 62, "पैंसठ्ठी" to 65, "साठि" to 60, "नव्बे" to 90, "शुन्य" to 0,
            "सुन्ना" to 0,
            "एकाउन्\u200Dन" to 51, "उनान्सै" to 99, "छ्यानब्बे" to 96, "उनान्असी" to 79,
        )
        for ((word, value) in variants) assertEquals(value.toLong(), NepaliNumberWords.valueOfWord(word), word)
    }

    @Test
    fun wordsThatLookLikeNumbersAreNotNumbers() {
        val words = listOf(
            "छन्", "छु", "छौँ", "तिनी", "साथी", "बार", "तेर", "दशैँ", "एकता", "एकदम", "नौलो", "सातु", "आठै", "चारै",
            "दुवै", "एउटा", "दुइटा", "तीनवटा", "सयकडा", "लाखे", "हजुर", "नील", "पद्मा", "अरबी", "करोडपति", "एक्लो",
            "बाटो", "वटा", "बाट", "मार्ग", "ऋण", "पानी", "किताब", "नेपाल", "आधार", "साढु", "पौवा",
            // Common words that sound like a number: suddenly, to hear.
            "एक्कासी", "एक्कासि", "सुन्न",
        )
        for (word in words) {
            assertNull(NepaliNumberWords.valueOfWord(word), word)
        }
        assertFalse(engine.isNumberWord("छन्"))
        assertFalse(engine.isNumberWord("बार"))
        assertFalse(engine.isNumberWord("ऋण"))
    }

    @Test
    fun scaleWords() {
        assertEquals(100L, engine.valueOf("सय"))
        assertEquals(100L, engine.valueOf("एक सय"))
        assertEquals(1_000L, engine.valueOf("हजार"))
        assertEquals(100_000L, engine.valueOf("एक लाख"))
        assertEquals(10_000_000L, engine.valueOf("एक करोड"))
        assertEquals(1_000_000_000L, engine.valueOf("एक अर्ब"))
        assertEquals(100_000_000_000L, engine.valueOf("एक खर्ब"))
        assertEquals(10_000_000_000_000L, engine.valueOf("एक नील"))
        assertEquals(1_000_000_000_000_000L, engine.valueOf("एक पद्म"))
        assertEquals(100_000_000_000_000_000L, engine.valueOf("एक शङ्ख"))
        assertEquals("लाख", NepaliNumberWords.scaleWord(NepaliNumberWords.LAKH))
        assertNull(NepaliNumberWords.scaleWord(5))
    }

    @Test
    fun compoundCardinals() {
        val cases = mapOf(
            "एक सय एक" to 101L,
            "पाँच सय" to 500L,
            "नौ सय उनान्सय" to 999L,
            "एक हजार" to 1_000L,
            "एक हजार पाँच सय" to 1_500L,
            "पन्ध्र सय" to 1_500L,
            "उन्नाइस सय नब्बे" to 1_990L,
            "दुई हजार एकासी" to 2_081L,
            "बाह्र हजार तीन सय पैँतालीस" to 12_345L,
            "एक लाख" to 100_000L,
            "एक लाख पच्चीस हजार" to 125_000L,
            "एक करोड तेइस लाख पैँतालीस हजार छ सय अठहत्तर" to 12_345_678L,
            "पाँच सय करोड" to 5_000_000_000L,
            "एक हजार करोड" to 10_000_000_000L,
            "दुई हजार पाँच सय करोड" to 25_000_000_000L,
            "एक खर्ब पचास अर्ब" to 150_000_000_000L,
            "डेढ सय" to 150L,
            "अढाई हजार" to 2_500L,
            "साढे तीन सय" to 350L,
            "साढे तीन लाख" to 350_000L,
            "सवा लाख" to 125_000L,
            "पौने दुई लाख" to 175_000L,
            "सवा दुई करोड" to 22_500_000L,
            "शून्य" to 0L,
        )
        for ((words, value) in cases) assertEquals(value, engine.valueOf(words), words)
    }

    @Test
    fun wordsOfLargeNumbers() {
        assertEquals("एक सय", NepaliNumberWords.cardinalWords(100))
        assertEquals("एक हजार पाँच सय", NepaliNumberWords.cardinalWords(1_500))
        assertEquals(
            "एक करोड तेइस लाख पैँतालीस हजार छ सय अठहत्तर",
            NepaliNumberWords.cardinalWords(12_345_678),
        )
        assertEquals("दश लाख", NepaliNumberWords.cardinalWords(1_000_000))
        assertEquals("एक अर्ब", NepaliNumberWords.cardinalWords(1_000_000_000))
        assertEquals("एक खर्ब एक", NepaliNumberWords.cardinalWords(100_000_000_001))
    }

    @Test
    fun illFormedNumbersAreNotRead() {
        val bad = listOf(
            "दुई चार", "बीस पाँच", "एक सय शून्य", "सय सय", "पाँच सय दुई सय", "हजार लाख करोड अर्ब", "पाँच लाख दुई करोड",
            "एक हजार सय", "दुई हजार बीस एक्काइस", "शून्य पाँच", "साढे", "साढे शून्य", "साढे तीन सय पचास",
            "तीन दशमलव", "दशमलव पाँच", "तीन दशमलव पाँच सय", "एक सय हजारौँ", "एक दुई तीन", "पाँच र छ",
        )
        for (words in bad) assertNull(engine.valueOf(words), words)
    }

    @Test
    fun roundTripOfEveryValueUpToTwentyThousand() {
        for (value in 0L..20_000L) {
            val words = NepaliNumberWords.cardinalWords(value)
            assertEquals(value, engine.valueOf(words), words)
        }
    }

    @Test
    fun roundTripOfAGeneratedRangeUpToTheLargestLong() {
        // A fixed linear congruential generator: the same 37,500 values on every run and every platform.
        var state = 0x2545F4914F6CDD1DL
        var limit = 100_000L
        var checked = 0
        while (true) {
            repeat(2_500) {
                state = state * 6364136223846793005L + 1442695040888963407L
                val value = (state ushr 1) % limit
                val words = NepaliNumberWords.cardinalWords(value)
                assertEquals(value, engine.valueOf(words), words)
                checked++
            }
            if (limit == Long.MAX_VALUE) break
            limit = if (limit > Long.MAX_VALUE / 10) Long.MAX_VALUE else limit * 10
        }
        assertEquals(37_500, checked)
        for (value in listOf(Long.MAX_VALUE, Long.MAX_VALUE - 1, 99_999_999_999_999L, 100_000_000_000_000_000L)) {
            assertEquals(value, engine.valueOf(NepaliNumberWords.cardinalWords(value)), value.toString())
        }
        // Every round number of the Nepali system and its neighbours.
        var scale = 1L
        while (scale <= Long.MAX_VALUE / 10) {
            for (value in listOf(scale - 1, scale, scale + 1, scale * 9, scale * 5 + scale / 2)) {
                if (value >= 0) assertEquals(
                    value, engine.valueOf(NepaliNumberWords.cardinalWords(value)), value.toString(),
                )
            }
            scale *= 10
        }
    }

    @Test
    fun ordinals() {
        val irregular = mapOf(1L to "पहिलो", 2L to "दोस्रो", 3L to "तेस्रो", 4L to "चौथो", 6L to "छैटौँ", 9L to "नवौँ")
        for ((rank, word) in irregular) assertEquals(word, NepaliNumberWords.ordinalWords(rank))
        assertEquals("पाँचौँ", NepaliNumberWords.ordinalWords(5))
        assertEquals("दशौँ", NepaliNumberWords.ordinalWords(10))
        assertEquals("बीसौँ", NepaliNumberWords.ordinalWords(20))
        assertEquals("साठीऔँ", NepaliNumberWords.ordinalWords(60))
        assertEquals("एक सय एकौँ", NepaliNumberWords.ordinalWords(101))
        assertEquals("एक सय छैटौँ", NepaliNumberWords.ordinalWords(106))
        for (rank in 1L..1_200L) {
            val words = NepaliNumberWords.ordinalWords(rank)
            val parsed = engine.parse(words)
            assertEquals(NumberExpression.Ordinal(rank), parsed, words)
        }
        for (word in listOf("पहिली", "दोस्रा", "तेस्री", "चौथा", "पाँचौं", "दसौं", "सातौं")) {
            assertNotNull(engine.parse(word) as? NumberExpression.Ordinal, word)
        }
        // सयौँ and हजारौँ mean "hundreds" and "thousands", not the hundredth.
        assertNull(engine.parse("सयौँ"))
        assertNull(engine.parse("हजारौँ"))
    }
}

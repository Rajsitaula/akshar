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

package org.akshar.linguistics

import org.akshar.linguistics.BundledNamesTest.Companion.ENGINE
import org.akshar.linguistics.BundledNamesTest.Companion.LEXICON
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Roman spellings that ship with the lexicon (`akshar_ne_roman_v1.tsv`), in the engine as the app loads it. */
class BundledRomanSpellingsTest {
    private fun first(roman: String, overlay: UserLexiconOverlay? = null): String =
        ENGINE.transliterate(roman, overlay = overlay).first().text

    @Test
    fun namesAndLoanwordsAreReadByTheirOwnSpelling() {
        val expected = mapOf("messi" to "मेस्सी", "huawei" to "हुवावे")
        assertEquals(expected, expected.mapValues { (roman, _) -> first(roman) })
    }

    @Test
    fun endingsJoinAListedWord() {
        assertEquals("मेस्सीको", first("messiko"))
        assertEquals("मेस्सीले", first("messile"))
    }

    @Test
    fun aCommonNepaliWordKeepsItsPlace() {
        val expected = mapOf(
            "man" to "मन", "nagar" to "नगर", "huna" to "हुन", "safa" to "सफा", "purna" to "पूर्ण",
            "bahira" to "बाहिर", "karan" to "कारण", "manis" to "मानिस", "sangita" to "संगीत", "prashnapatramai" to "प्रश्नपत्रमै",
        )
        assertEquals(expected, expected.mapValues { (roman, _) -> first(roman) })
    }

    @Test
    fun anEnglishWordStaysFirstAndTheNepaliSpellingIsOffered() {
        val pairs = mapOf("stadium" to "स्टेडियम", "diana" to "डायना", "nigeria" to "नाइजेरिया", "off" to "अफ")
        for ((roman, nepali) in pairs) {
            val row = ENGINE.transliterate(roman).map { it.text }
            assertEquals(roman, row.first())
            assertTrue(nepali in row, "$row")
        }
    }

    @Test
    fun aLearnedChoiceBeatsTheList() {
        val overlay = UserLexiconOverlay()
        val other = ENGINE.transliterate("messi").map { it.text }.first { it != "मेस्सी" && it != "messi" }
        repeat(3) { overlay.recordRomanizedPreference("messi", other) }
        assertEquals(other, first("messi", overlay))
    }

    @Test
    fun everyListedWordIsAnEntry() {
        val lines = BundledNamesTest.DICTIONARIES.resolve("ne_NP/akshar_ne_roman_v1.tsv").readLines().drop(1)
        assertTrue(lines.size > 10_000)
        for (line in lines) {
            val (roman, words) = line.split('\t')
            assertEquals(words.split(' '), LEXICON.aliases.wordsSpelled(roman))
            for (word in words.split(' ')) assertTrue(LEXICON.contains(word), line)
        }
    }
}

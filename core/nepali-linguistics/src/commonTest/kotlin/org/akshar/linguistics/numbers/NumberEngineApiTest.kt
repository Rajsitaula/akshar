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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What autocorrection, the Romanized candidates and the prediction row ask the engine. */
class NumberEngineApiTest {

    private val engine = NepaliNumberEngine

    @Test
    fun protectedTokensAreNumberWordsAndAnythingWithADigit() {
        val protected = listOf(
            "पच्चीस", "पच्चिस", "उनन्तीस", "सत्ताइस", "सय", "हजार", "साढे", "पाँचौँ", "५००", "500", "१,२५,०००", "३.१४",
            "९८४१२३४५६७", "२०८१/०१/१५", "५:३०", "५०%", "रु.५००", "५औँ", "B12",
        )
        for (token in protected) assertTrue(engine.isProtected(token), token)
        for (token in listOf(
            "पानी", "किताब", "छन्", "बार", "hello", "", "नेपाल",
        )) assertFalse(engine.isProtected(token), token)
    }

    @Test
    fun digitFormOfASingleNumberWord() {
        assertEquals("५०", engine.digitForm("पचास"))
        assertEquals("50", engine.digitForm("पचास", DigitSystem.INTERNATIONAL))
        assertEquals("१", engine.digitForm("एक"))
        assertEquals("१००", engine.digitForm("सय"))
        assertEquals("२५", engine.digitForm("पच्चिस"))
        for (word in listOf("पानी", "साढे", "पाँचौँ", "दशमलव", "एक सय", "")) assertNull(engine.digitForm(word), word)
    }

    @Test
    fun followersAfterANumber() {
        val afterFive = engine.followers("५")
        assertTrue(
            afterFive.containsAll(listOf("जना", "वटा", "रुपैयाँ", "प्रतिशत", "बजे", "गते")), afterFive.toString(),
        )
        assertEquals(afterFive, engine.followers("पाँच"))
        assertEquals(afterFive, engine.followers("5"))
        assertTrue("बजे" !in engine.followers("५००"))
        assertTrue("गते" !in engine.followers("५००"))
        assertEquals("साल", engine.followers("२०८१").first())
        assertTrue(engine.followers("पानी").isEmpty())
        assertTrue(engine.followers("").isEmpty())
        assertTrue(engine.followers("पहिलो").isEmpty())
        assertEquals(3, engine.followers("५", limit = 3).size)
        assertEquals(engine.followers("५").distinct(), engine.followers("५"))
    }

    @Test
    fun valueOfWordsAndDigits() {
        assertEquals(105L, engine.valueOf("एक सय पाँच"))
        assertEquals(105L, engine.valueOf("१०५"))
        assertEquals(105L, engine.valueOf(" 105 "))
        assertEquals(-5L, engine.valueOf("माइनस पाँच"))
        assertNull(engine.valueOf("पाँच रुपैयाँ"))
        assertNull(engine.valueOf("तीन दशमलव पाँच"))
        assertNull(engine.valueOf("पानी"))
    }

    @Test
    fun theEngineKeepsNothing() {
        // The same phone number twice gives the same answer, and an unrelated call in between changes nothing:
        // there is no state to carry anything over.
        val phone = "नौ आठ चार एक दुई तीन चार पाँच छ सात"
        val first = engine.analyze(phone)
        engine.analyze("पाँच सय रुपैयाँ")
        assertEquals(first, engine.analyze(phone))
    }

    @Test
    fun digitsAndLettersMeetOnlyWhereNepaliWritingJoinsThem() {
        // A plain digit string and a word without digits are never a break.
        for (word in listOf("२०८१", "2081", "पचास", "एघार", "", "५", "5kg", "mp3")) {
            assertEquals(0, engine.digitLetterBreaks(word), word)
        }
        // Endings that Nepali writes right after digits.
        for (word in listOf("५औँ", "१२औं", "२०८१मा", "५०को", "१०वटा", "५जना", "५जनाले", "१२बजे", "३०गते")) {
            assertEquals(0, engine.digitLetterBreaks(word), word)
        }
        // A digit after a letter, or digits with letters that are no ending: half a number in digits.
        for (word in listOf("ए१", "पचा०", "सो६", "८सी", "७त्तरी", "एक४१")) {
            assertEquals(1, engine.digitLetterBreaks(word), word)
        }
        for (word in listOf("४या६", "स७ासी", "त्र४३स")) assertEquals(2, engine.digitLetterBreaks(word), word)
    }
}

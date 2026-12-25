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

package dev.patrickgold.florisboard.ime.voice.text

import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.NepaliNumberEngine
import org.akshar.linguistics.numbers.NumberExpression
import org.akshar.linguistics.numbers.NumberStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dictated numbers in the voice text stage: the three styles, and number words that must not be "repaired". */
class VoiceNumberTextTest {

    private val lexicon = VoiceTextTestSupport.lexicon
    private val words = VoiceTextTestSupport.processor
    private val smart = NepaliSpeechPostProcessor(lexicon, numbers = VoiceNumberStyle.SMART.options())
    private val digits = NepaliSpeechPostProcessor(lexicon, numbers = VoiceNumberStyle.DIGITS.options())
    private val international = NepaliSpeechPostProcessor(
        lexicon, numbers = VoiceNumberStyle.SMART.options(internationalDigits = true),
    )

    @Test
    fun `the style maps to the engine options`() {
        assertNull(VoiceNumberStyle.WORDS.options())
        assertEquals(NumberStyle.DIGITS_WHERE_NUMERIC, VoiceNumberStyle.SMART.options()!!.style)
        assertEquals(NumberStyle.ALWAYS_DIGITS, VoiceNumberStyle.DIGITS.options()!!.style)
        assertEquals(DigitSystem.DEVANAGARI, VoiceNumberStyle.SMART.options()!!.digits)
        assertEquals(DigitSystem.INTERNATIONAL, VoiceNumberStyle.SMART.options(internationalDigits = true)!!.digits)
    }

    @Test
    fun `as spoken leaves every number in words`() {
        for (text in listOf(
            "पाँच सय रुपैयाँ", "एक हजार पाँच सय", "पचास प्रतिशत", "वैशाख पन्ध्र गते", "बिहान सात बजे",
            "नौ आठ चार एक दुई तीन चार पाँच छ सात",
        )) {
            // Word for word the same numbers; a word may get the dictionary's spelling of its number.
            val spoken = text.split(" ")
            val written = words.process(text).split(" ")
            assertEquals(spoken.size, written.size, text)
            for (i in spoken.indices) {
                val value = NepaliNumberEngine.valueOf(spoken[i])
                if (value == null) assertEquals(spoken[i], written[i]) else {
                    assertEquals(value, NepaliNumberEngine.valueOf(written[i]), text)
                    assertTrue(written[i].none { it in '०'..'९' || it in '0'..'9' }, written[i])
                }
            }
        }
    }

    @Test
    fun `digits where the form is clearly a number`() {
        assertEquals("५०० रुपैयाँ", smart.process("पाँच सय रुपैयाँ"))
        assertEquals("१५००", smart.process("एक हजार पाँच सय"))
        assertEquals("५० प्रतिशत", smart.process("पचास प्रतिशत"))
        assertEquals("वैशाख १५ गते", smart.process("वैशाख पन्ध्र गते"))
        assertEquals("बिहान ७ बजे", smart.process("बिहान सात बजे"))
        assertEquals("५ किलो चामल", smart.process("पाँच किलो चामल"))
        assertEquals("९८४१२३४५६७", smart.process("नौ आठ चार एक दुई तीन चार पाँच छ सात"))
        assertEquals("500 रुपैयाँ", international.process("पाँच सय रुपैयाँ"))
    }

    @Test
    fun `words stay where the number reads as a word`() {
        for (text in listOf(
            "बीस जना आए", "एक दिन म आउनेछु", "दुई चार कुरा", "सात समुद्र पारि", "पहिलो पटक", "यो राम्रो छ",
            "सयौँ मानिस आए", "आधा घण्टा",
        )) {
            assertEquals(words.process(text), smart.process(text), text)
        }
        // Always digits still keeps an indefinite एक and an idiom.
        assertEquals("६ जना आए", digits.process("छ जना आए"))
        assertEquals("२० जना आए", digits.process("बीस जना आए"))
        assertEquals("मैले ५०० रुपैयाँ तिरेँ", digits.process("मैले पाँच सय रुपैयाँ तिरेँ"))
        assertEquals(words.process("एक दिन म आउनेछु"), digits.process("एक दिन म आउनेछु"))
        assertEquals(words.process("सात समुद्र पारि"), digits.process("सात समुद्र पारि"))
    }

    @Test
    fun `text without a number is the same with and without the engine`() {
        for (text in listOf("म घर जान्छु", "हामीले धेरै काम गर्यौँ", "विद्यार्थीहरू कक्षामा छन्", "hello world", "")) {
            assertEquals(words.process(text), smart.process(text), text)
            assertEquals(words.process(text), digits.process(text), text)
        }
    }

    @Test
    fun `processing the output again changes nothing`() {
        for (text in listOf(
            "पाँच सय रुपैयाँ", "एक हजार पाँच सय", "साढे पाँच किलो", "वैशाख पन्ध्र गते", "मसँग पाँच सय छ",
            "नौ आठ चार एक दुई तीन चार पाँच छ सात", "बीस जना आए",
        )) {
            for (processor in listOf(smart, digits, international)) {
                val once = processor.process(text)
                assertEquals(once, processor.process(once), text)
            }
        }
    }

    @Test
    fun `number words are never repaired into other words`() {
        // Every cardinal from 0 to 100 in the engine's spelling, alone and in a sentence: the text stage
        // may write the dictionary's spelling of the same number, never another word.
        for (value in 0L..100L) {
            val word = NepaliNumberEngine.words(NumberExpression.Plain(value))
            assertEquals(value, NepaliNumberEngine.valueOf(words.process(word)), word)
            val sentence = words.process("$word जना आए")
            assertTrue(sentence.endsWith(" जना आए"), sentence)
            assertEquals(value, NepaliNumberEngine.valueOf(sentence.removeSuffix(" जना आए")), sentence)
        }
        // Accepted spellings the lexicon may not list.
        for (word in listOf("पच्चिस", "अस्सी", "एघाह्र", "उनान्तीस", "छयसट्ठी", "सत्ताइस", "अट्ठाइस", "उनन्सत्तरी")) {
            assertTrue(NepaliNumberEngine.isNumberWord(word), word)
            assertEquals(NepaliNumberEngine.valueOf(word), NepaliNumberEngine.valueOf(words.process(word)), word)
        }
        for (text in listOf("हजार", "लाख", "करोड", "साढे तीन", "पौने दुई", "पाँचौँ", "दुई हजार एकासी")) {
            assertEquals(text, words.process(text))
        }
    }

    @Test
    fun `a dictation commits the digits and one closing mark`() {
        val composer = VoiceCommitComposer(smart, "")
        val first = composer.onSegment("मैले पाँच सय रुपैयाँ तिरेँ", 900, false)
        val end = composer.onEnd(cancelled = false)
        assertEquals("मैले ५०० रुपैयाँ तिरेँ", first)
        assertTrue(end.length <= 1, "at most one closing mark: '$end'")
    }
}

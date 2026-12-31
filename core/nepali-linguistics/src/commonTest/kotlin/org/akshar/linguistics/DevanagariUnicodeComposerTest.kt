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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DevanagariUnicodeComposerTest {

    private val zwj = "\u200D"
    private val zwnj = "\u200C"

    /** The 19 validation words of the Bakaman specification. */
    private val complexWords = listOf(
        "संस्कृति", "दृष्टिकोण", "श्रद्धाञ्जली", "राष्ट्र", "राष्ट्रियता", "प्रज्ञा", "स्वतन्त्रता",
        "कर्तव्य", "साहित्य", "विद्यार्थी", "स्वास्थ्य", "उत्कृष्ट", "शृङ्खला", "सङ्ग्रह", "सङ्घर्ष",
        "अन्तर्राष्ट्रिय", "प्रतिनिधित्व", "जिम्मेवारी", "तपाईं",
    )

    private fun apply(text: String, action: ComposeAction): String =
        text.dropLast(action.deleteCharsBeforeCursor) + action.insertText

    private fun type(inputs: List<String>, preeti: Boolean = false): String {
        var text = ""
        for (input in inputs) text = apply(text, DevanagariUnicodeComposer.compose(text, input, preeti))
        return text
    }

    private fun typeCodepoints(word: String, preeti: Boolean = false): String = type(word.map { it.toString() }, preeti)

    // ---------------------------------------------------------------------------------------------
    // Logical Unicode entry

    @Test
    fun logicalEntryOfAllComplexWords() {
        assertEquals(19, complexWords.size)
        for (word in complexWords) {
            assertEquals(word, typeCodepoints(word), "logical entry of $word")
            assertEquals(word, DevanagariUnicodeComposer.normalizeDevanagari(word), "$word is canonical")
        }
    }

    @Test
    fun complexWordsTypedAsKeyOutputs() {
        assertEquals("स्वतन्त्रता", type(listOf("स", "्", "व", "त", "न", "्", "त्र", "त", "ा")))
        assertEquals("प्रज्ञा", type(listOf("प", "्", "र", "ज्ञ", "ा")))
        assertEquals("श्रद्धाञ्जली", type(listOf("श्र", "द्ध", "ा", "ञ", "्", "ज", "ल", "ी")))
        assertEquals("विद्यार्थी", type(listOf("व", "ि", "द्य", "ा", "र्", "थ", "ी")))
    }

    @Test
    fun prebaseIkarInLogicalOrder() {
        assertEquals(ComposeAction(0, "ि"), DevanagariUnicodeComposer.compose("क", "ि"))
        assertEquals("कि", type(listOf("क", "ि")))
        assertEquals("क्षि", type(listOf("क्ष", "ि")))
        assertEquals("स्ति", type(listOf("स", "्", "त", "ि")))
    }

    @Test
    fun rephRakarAndEyelashRa() {
        assertEquals("कर्म", type(listOf("क", "र्", "म")))
        assertEquals("क्र", type(listOf("क", "्र")))
        assertEquals("प्रकृति", type(listOf("प", "्र", "क", "ृ", "त", "ि")))
        assertEquals("गर्${zwj}यो", type(listOf("ग", "र्", zwj, "य", "ो")))
        assertEquals("गऱ्यो", type(listOf("ग", "ऱ", "्", "य", "ो")))
        assertEquals("गर्${zwj}यो", DevanagariUnicodeComposer.toPreferredEyelashRa("गऱ्यो"))
    }

    @Test
    fun zwjAndZwnjAfterVirama() {
        assertEquals("क्${zwj}ष", type(listOf("क", "्", zwj, "ष")))
        assertEquals("क्${zwnj}ष", type(listOf("क", "्", zwnj, "ष")))
        assertEquals(ComposeAction(0, zwj), DevanagariUnicodeComposer.compose("क्", zwj))
    }

    @Test
    fun vowelModifiers() {
        assertEquals("आउँछु", type(listOf("आ", "उ", "ँ", "छ", "ु")))
        assertEquals("संसार", type(listOf("स", "ं", "स", "ा", "र")))
        assertEquals("दुःख", type(listOf("द", "ु", "ः", "ख")))
        assertEquals("हुँ", type(listOf("ह", "ु", "ँ")))
    }

    // ---------------------------------------------------------------------------------------------
    // Double-virama guard

    @Test
    fun doubleViramaIsSwallowed() {
        assertEquals(ComposeAction(0, ""), DevanagariUnicodeComposer.compose("क्", "्"))
        assertEquals("क्", type(listOf("क", "्", "्")))
        assertEquals("क्ष", type(listOf("क", "्", "्", "ष")))
        // Rakar after a virama keeps a single virama.
        assertEquals("क्र", type(listOf("क", "्", "्र")))
    }

    @Test
    fun doubleViramaGuardRespectsJoinersAndValidConjuncts() {
        assertEquals(ComposeAction(0, "्"), DevanagariUnicodeComposer.compose("क्$zwj", "्"))
        assertEquals(ComposeAction(0, "्"), DevanagariUnicodeComposer.compose("क", "्"))
        assertEquals("राष्ट्र", type(listOf("र", "ा", "ष", "्", "ट", "्", "र")))
        assertEquals("अन्तर्राष्ट्रिय", typeCodepoints("अन्तर्राष्ट्रिय"))
        assertEquals(ComposeAction(0, ""), DevanagariUnicodeComposer.compose("abc", ""))
    }

    // ---------------------------------------------------------------------------------------------
    // Preeti ikar reorder

    @Test
    fun preetiReorderSpecTrace() {
        val c = DevanagariUnicodeComposer
        assertEquals("ि", apply("", c.compose("", "ि", preetiIkarReorder = true)))
        assertEquals("सि", apply("ि", c.compose("ि", "स", preetiIkarReorder = true)))
        assertEquals("स्ि", apply("सि", c.compose("सि", "्", preetiIkarReorder = true)))
        assertEquals("स्ति", apply("स्ि", c.compose("स्ि", "त", preetiIkarReorder = true)))
        assertEquals("क्षि", apply("ि", c.compose("ि", "क्ष", preetiIkarReorder = true)))
        assertEquals(ComposeAction(1, "कि"), c.compose("ि", "क", preetiIkarReorder = true))
    }

    @Test
    fun preetiReorderConjunctsAndRakar() {
        assertEquals("क्षि", type(listOf("ि", "क", "्", "ष"), preeti = true))
        assertEquals("क्रि", type(listOf("ि", "क", "्र"), preeti = true))
        assertEquals("स्ति", type(listOf("ि", "स्", "त"), preeti = true))
        // Double virama guard in the pending state.
        assertEquals("स्ि", type(listOf("ि", "स", "्", "्"), preeti = true))
    }

    @Test
    fun preetiReorderComplexWords() {
        assertEquals("स्थिति", type(listOf("ि", "स", "्", "थ", "ि", "त"), preeti = true))
        assertEquals("दृष्टिकोण", type(listOf("द", "ृ", "ि", "ष", "्", "ट", "क", "ो", "ण"), preeti = true))
        assertEquals("स्वतन्त्रता", type(listOf("स", "्", "व", "त", "न", "्", "त", "्", "र", "त", "ा"), preeti = true))
        assertEquals("व्यक्ति", type(listOf("व", "्", "य", "ि", "क", "्", "त"), preeti = true))
        assertEquals("राष्ट्रियता", type(listOf("र", "ा", "ि", "ष", "्", "ट", "्", "र", "य", "त", "ा"), preeti = true))
        assertEquals("किताब", type(listOf("ि", "क", "त", "ा", "ब"), preeti = true))
        assertEquals("मिति", type(listOf("ि", "म", "ि", "त"), preeti = true))
    }

    @Test
    fun preetiPendingIkarAfterConsonantUsesVisibleMarker() {
        assertEquals(ComposeAction(0, "$zwnj\u093F"), DevanagariUnicodeComposer.compose("व्य", "ि", preetiIkarReorder = true))
        assertEquals(ComposeAction(2, "कि"), DevanagariUnicodeComposer.compose("व्य${zwnj}ि", "क", preetiIkarReorder = true))
        assertEquals("सकिन्छ", type(listOf("स", "ि", "क", "न", "्", "छ"), preeti = true))
    }

    @Test
    fun preetiModeLeavesOrdinaryTypingAlone() {
        assertEquals("नमस्ते", type(listOf("न", "म", "स", "्", "त", "े"), preeti = true))
        assertEquals("कि", type(listOf("ि", "क"), preeti = true))
        assertEquals("सित", type(listOf("ि", "स", "त"), preeti = true))
    }

    // ---------------------------------------------------------------------------------------------
    // Canonicalisation

    @Test
    fun precomposedNuktaLettersAreNormalized() {
        assertEquals("\u0915\u093C", DevanagariUnicodeComposer.normalizeDevanagari("\u0958"))
        assertEquals("\u0921\u093C\u093F", DevanagariUnicodeComposer.normalizeDevanagari("\u095C\u093F"))
        assertEquals("\u0929", DevanagariUnicodeComposer.normalizeDevanagari("\u0928\u093C"))
        assertEquals("\u0931", DevanagariUnicodeComposer.normalizeDevanagari("\u0930\u093C"))
        assertEquals("\u0934", DevanagariUnicodeComposer.normalizeDevanagari("\u0933\u093C"))
        assertEquals(ComposeAction(1, "\u0929"), DevanagariUnicodeComposer.compose("\u0928", "\u093C"))
        assertEquals(ComposeAction(0, "\u092B\u093C"), DevanagariUnicodeComposer.compose("", "\u095E"))
    }

    @Test
    fun markOrderIsCanonical() {
        // Nukta before virama.
        assertEquals("\u0915\u093C\u094D", DevanagariUnicodeComposer.normalizeDevanagari("\u0915\u094D\u093C"))
        // Nukta typed after a matra moves next to the consonant.
        assertEquals("\u0921\u093C\u093F", DevanagariUnicodeComposer.normalizeDevanagari("\u0921\u093F\u093C"))
        assertEquals(ComposeAction(1, "\u093C\u093F"), DevanagariUnicodeComposer.compose("\u0921\u093F", "\u093C"))
        // Anusvara/candrabindu after the matra.
        assertEquals("कां", DevanagariUnicodeComposer.normalizeDevanagari("कंा"))
        assertEquals(ComposeAction(1, "ां"), DevanagariUnicodeComposer.compose("कं", "ा"))
        assertEquals("हुँ", DevanagariUnicodeComposer.normalizeDevanagari("हँु"))
    }

    @Test
    fun normalizationIsIdempotentAndLeavesOtherTextAlone() {
        val samples = complexWords + listOf("क़ि", "कंा", "Hello, world!", "नमस्ते 👋 hi", "")
        for (s in samples) {
            val once = DevanagariUnicodeComposer.normalizeDevanagari(s)
            assertEquals(once, DevanagariUnicodeComposer.normalizeDevanagari(once), "idempotent for $s")
        }
        assertEquals("Hello, world!", DevanagariUnicodeComposer.normalizeDevanagari("Hello, world!"))
        assertEquals("नमस्ते 👋 hi", DevanagariUnicodeComposer.normalizeDevanagari("नमस्ते 👋 hi"))
    }

    @Test
    fun canonicalTextReturnsSameStringInstance() {
        val canonical = complexWords + listOf(
            "",
            "Hello, world!",
            "नमस्ते 👋 hi",
            "\u0929",
            "\u0931\u094D",
            "\u0934\u093F",
            "\u0915\u093C\u093F\u0902\u0951",
            "\u0915\u093C\u093C",
            "\u0929\u093C",
            "\u0902\uA8E0",
            "\u093C",
        )
        for (s in canonical) {
            val copy = StringBuilder(s).toString()
            assertSame(copy, DevanagariUnicodeComposer.normalizeDevanagari(copy), "same instance for $s")
        }
        // Non-canonical edge cases must still normalize identically.
        assertEquals("\u0929\u093C\u094D", DevanagariUnicodeComposer.normalizeDevanagari("\u0929\u094D\u093C"))
        assertEquals("\u0929\u094D", DevanagariUnicodeComposer.normalizeDevanagari("\u0928\u094D\u093C"))
        assertEquals("\u0929\u093C", DevanagariUnicodeComposer.normalizeDevanagari("\u0928\u093C\u093C"))
        assertEquals("\u0902\uA8E0", DevanagariUnicodeComposer.normalizeDevanagari("\uA8E0\u0902"))
        assertEquals("\u0929\uA8E0", DevanagariUnicodeComposer.normalizeDevanagari("\u0928\uA8E0\u093C"))
    }

    @Test
    fun containsDevanagari() {
        assertTrue(DevanagariUnicodeComposer.containsDevanagari("hello नमस्ते"))
        assertTrue(DevanagariUnicodeComposer.containsDevanagari(StringBuilder("।")))
        assertFalse(DevanagariUnicodeComposer.containsDevanagari("hello"))
        assertFalse(DevanagariUnicodeComposer.containsDevanagari(""))
    }

    // ---------------------------------------------------------------------------------------------
    // DevanagariScript

    @Test
    fun scriptClassifiers() {
        val s = DevanagariScript
        assertTrue(s.isConsonant('क') && s.isConsonant('ह') && s.isConsonant('\u0958'))
        assertFalse(s.isConsonant('अ') || s.isConsonant('ा'))
        assertTrue(s.isDependentVowel('ा') && s.isDependentVowel('ि') && s.isDependentVowel('ौ') && s.isDependentVowel('ृ'))
        assertFalse(s.isDependentVowel('्') || s.isDependentVowel('ं'))
        assertTrue(s.isCombiningMark('ँ') && s.isCombiningMark('ं') && s.isCombiningMark('ः'))
        assertTrue(s.isCombiningMark('़') && s.isCombiningMark('्') && s.isCombiningMark('ि'))
        assertFalse(s.isCombiningMark('क') || s.isCombiningMark('ऽ') || s.isCombiningMark('a'))
        assertTrue(s.isVirama('्') && s.isNukta('़'))
        assertTrue(s.isNepaliDigit('०') && s.isNepaliDigit('९') && !s.isNepaliDigit('9'))
        assertTrue(s.isDevanagari('।') && s.isDevanagari('ॐ') && !s.isDevanagari('a') && !s.isDevanagari(zwj[0]))
    }

    @Test
    fun digitConversion() {
        assertEquals("२०८१-०१-१५", DevanagariScript.toNepaliDigits("2081-01-15"))
        assertEquals("2081-01-15", DevanagariScript.toAsciiDigits("२०८१-०१-१५"))
        assertEquals("v१.२", DevanagariScript.toNepaliDigits("v1.2"))
        assertEquals("abc", DevanagariScript.toAsciiDigits("abc"))
    }
}

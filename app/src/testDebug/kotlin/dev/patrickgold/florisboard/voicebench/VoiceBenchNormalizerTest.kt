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

package dev.patrickgold.florisboard.voicebench

import dev.patrickgold.florisboard.voicebench.VoiceBenchNormalizer.Profile
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The examples are the ones of `benchmarks/voice/tools/test_voice_normalize.py`, so the Kotlin
 * port and the Python scorer are held to the same behaviour.
 */
class VoiceBenchNormalizerTest {
    private companion object {
        const val ZWJ = "\u200d"
        const val ZWNJ = "\u200c"
        const val EYELASH = "गर्" + ZWJ + "यो"
        const val REPH = "गर्यो"
    }

    private fun one(text: String, rule: String) = VoiceBenchNormalizer.applyRules(text, listOf(rule))

    private fun norm(text: String, profile: Profile = Profile.NORMALIZED) =
        VoiceBenchNormalizer.normalize(text, profile)

    private fun words(text: String, profile: Profile = Profile.NORMALIZED) = VoiceBenchNormalizer.words(text, profile)

    @Test
    fun `the version and fingerprint are the ones the Python scorer pins`() {
        val source = VoiceBenchTestFiles.repoFile("benchmarks/voice/tools/voice_normalize.py").readText()
        val tests = VoiceBenchTestFiles.repoFile("benchmarks/voice/tools/test_voice_normalize.py").readText()
        val version = Regex("NORMALIZATION_VERSION = \"([^\"]+)\"").find(source)!!.groupValues[1]
        val pinned = Regex("PINNED_FINGERPRINT = \"([0-9a-f]{64})\"").find(tests)!!.groupValues[1]
        // If this fails the scorer's rules changed: port the change to VoiceBenchNormalizer.
        assertEquals(version, VoiceBenchNormalizer.VERSION, "normalisation version of the Python scorer")
        assertEquals(pinned, VoiceBenchNormalizer.fingerprint(), "behaviour fingerprint of the Python scorer")
    }

    @Test
    fun `profiles hold the same rules in the same order`() {
        assertEquals(listOf("nfc", "collapse_whitespace"), Profile.STRICT.rules)
        assertEquals(
            listOf(
                "nfc", "remove_zero_width", "nukta_form", "unify_digits", "digit_grouping", "hyphen_as_space",
                "remove_punctuation", "lowercase_latin", "collapse_whitespace",
            ),
            Profile.NORMALIZED.rules,
        )
        assertEquals(VoiceBenchNormalizer.RULE_NAMES, Profile.LENIENT_ORTHOGRAPHY.rules)
    }

    @Test
    fun `nfc composes and uses one nukta form`() {
        assertEquals("\u0929", one("\u0928\u093c", "nfc"))
        assertEquals("\u0915\u093c", one("\u0958", "nfc"))
        assertEquals("क\u093c\u094d", one("क\u094d\u093c", "nfc"))
        assertNotEquals(one("का\u0902", "nfc"), one("क\u0902\u093e", "nfc"))
    }

    @Test
    fun `nukta is never dropped`() {
        assertEquals("\u0928\u093c", norm("\u0929"))
        assertNotEquals(norm("क"), norm("क\u093c"))
    }

    @Test
    fun `zero width characters and the eyelash ra`() {
        assertEquals(REPH, one(EYELASH, "remove_zero_width"))
        assertEquals("क्ष", one("क्" + ZWNJ + "ष", "remove_zero_width"))
        assertNotEquals(norm(REPH, Profile.STRICT), norm(EYELASH, Profile.STRICT))
        assertEquals(norm(REPH), norm(EYELASH))
    }

    @Test
    fun `digits and digit grouping`() {
        assertEquals("2026 साल", one("२०२६ साल", "unify_digits"))
        assertEquals("रु 100000 र 100000", norm("रु. १,००,००० र 100,000"))
        assertEquals("3.5 बजे 10:30", norm("3.5 बजे 10:30"))
        assertEquals("1 2", norm("१,२"))
        assertNotEquals(norm("35"), norm("3.5"))
    }

    @Test
    fun `a hyphen splits words`() {
        assertEquals(listOf("आमा", "बुबा"), words("आमा-बुबा"))
        assertEquals(listOf("आमा", "बुबा"), words("आमा\u2013बुबा"))
        assertEquals("आमा-बुबा", one("आमा-बुबा", "remove_punctuation"))
    }

    @Test
    fun `punctuation becomes a space and spoken symbols stay`() {
        assertEquals("हो भन्यो के वाह अनि a b", norm("\u201cहो\u201d, भन्यो। के? वाह! (अनि) ॥ a|b"))
        assertEquals("हो तर डा राम its", norm("हो,तर डा.राम it's"))
        assertEquals("50% & @ #", norm("५०% & @ #"))
    }

    @Test
    fun `a suffix after a closing bracket stays attached`() {
        assertEquals(listOf("ftirमार्फत"), words("(FTIR)मार्फत"))
        assertEquals(listOf("सगरमाथाको"), words("\u201cसगरमाथा\u201dको"))
        assertEquals(listOf("हो", "अनि"), words("हो(अनि)"))
    }

    @Test
    fun `latin is lower cased`() {
        assertEquals("wifi छ", one("WiFi छ", "lowercase_latin"))
    }

    @Test
    fun `real spelling differences survive normalisation`() {
        val pairs = listOf("आँ" to "आं", "दिन" to "दीन", "शेष" to "सेस", "वन" to "बन", "संघ" to "सङ्घ", "दुःख" to "दुख")
        for ((a, b) in pairs) {
            assertNotEquals(norm(b), norm(a), a)
        }
    }

    @Test
    fun `the lenient profile folds them`() {
        val pairs = listOf(
            "आँ" to "आं", "दीन" to "दिन", "ऊन" to "उन", "शेष" to "सेस", "वन" to "बन", "सङ्घ" to "संघ",
            "हिन्दी" to "हिंदि",
        )
        for ((a, b) in pairs) {
            assertEquals(norm(b, Profile.LENIENT_ORTHOGRAPHY), norm(a, Profile.LENIENT_ORTHOGRAPHY), a)
        }
        assertEquals("साम्य", one("साम्य", "fold_nasals"))
    }

    @Test
    fun `white space follows the Python definition`() {
        assertEquals("क ख ग", norm("  क \t\n ख\u00a0ग ", Profile.STRICT))
        assertEquals(listOf("क", "ख"), words("क\u2003ख\u3000", Profile.STRICT))
        assertEquals(emptyList(), words("  \u0964 ?! "))
    }

    @Test
    fun `strict is nfc and white space only`() {
        val text = "\u201cहो\u201d, २ WiFi" + ZWJ + " ।"
        assertEquals(Normalizer.normalize(text, Normalizer.Form.NFC), norm(text, Profile.STRICT))
    }

    @Test
    fun `words are not merged or split without a rule`() {
        val text = "सबैजना सँगै जाऔँला हिमशृङ्खला मातृभाषाको गर्" + ZWJ + "यौँ २०७८ सालमा"
        for (profile in Profile.entries) assertEquals(8, words(text, profile).size, profile.id)
    }

    @Test
    fun `combining marks are preserved`() {
        for (mark in "\u0901\u0902\u0903\u093c\u093e\u093f\u094d") {
            assertEquals(mark, norm("क" + mark + "ख")[1])
        }
    }

    @Test
    fun `normalising twice changes nothing`() {
        val lines = listOf(
            "(FTIR)मार्फत \u201cक\u201dले", "हो,तर आमा-बुबा it's \u201cWiFi\u201d | ॥ । ?!",
            "५०% र & @ # \$ ~ \u00bd (उदाहरण) डा.राम", "  सङ्घ   संघ आँ ई ऊ की कू शेष वन  ", "१,००,००० 3.5 10:30",
        )
        for (line in lines) {
            for (profile in Profile.entries) {
                val once = norm(line, profile)
                assertEquals(once, norm(once, profile), "${profile.id}: $line")
            }
        }
    }

    @Test
    fun `an unknown rule is an error`() {
        assertFailsWith<IllegalArgumentException> { VoiceBenchNormalizer.applyRules("क", listOf("drop_hard_words")) }
    }

    @Test
    fun `text outside the basic plane is handled by code point`() {
        // U+1D7D7 is a mathematical digit (category Nd) and U+1F600 an emoji: neither may be cut in half.
        val text = "क \ud835\udfd7.\ud835\udfd7 \ud83d\ude00 ख"
        assertEquals("क \ud835\udfd7.\ud835\udfd7 \ud83d\ude00 ख", norm(text))
        assertTrue(norm("क\ud83d\ude00,ख").contains("\ud83d\ude00"))
    }
}

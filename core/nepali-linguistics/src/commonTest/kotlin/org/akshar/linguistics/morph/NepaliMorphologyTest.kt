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

package org.akshar.linguistics.morph

import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.NepaliVerbForms.Person
import org.akshar.linguistics.UserLexiconOverlay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One group of tests per rule family of [NepaliMorphology], each with forms that must be read, the
 * root they must lead to, and near misses that must be refused. The lexicon holds roots only, so
 * nothing here can pass because an inflected form happens to be listed.
 */
class NepaliMorphologyTest {

    private val lexicon = NepaliCoreLexicon.fromText(
        ROOTS.trim().split(Regex("\\s+")).joinToString("\n") { "$it 600" },
        "",
    )

    private fun root(word: String): String? = NepaliMorphology.analyze(word, lexicon, upTo = Spelling.VARIANT)?.root

    private fun accepts(root: String, vararg forms: String) {
        for (form in forms) assertEquals(root, root(form), form)
    }

    private fun refuses(vararg words: String) {
        for (word in words) assertNull(NepaliMorphology.analyze(word, lexicon, upTo = Spelling.VARIANT), word)
    }

    // ---- Verbs: one test per stem class ----------------------------------------------------------

    @Test
    fun aListedPluralIsNoRoot() {
        val lexicon = NepaliCoreLexicon.fromText("अनुभव 600\nअनुभवहरू 500\nअनुभवहरूको 400")
        assertEquals("अनुभव", NepaliMorphology.analyze("अनुभवहरूको", lexicon)?.root)
        assertEquals("अनुभव", NepaliMorphology.analyze("अनुभवहरू", lexicon)?.root)
    }

    @Test
    fun consonantStems() {
        accepts(
            "गर्नु", "गर्छु", "गर्छौँ", "गर्छ", "गर्दछ", "गर्दैन", "गर्दिनँ", "गर्थ्यो",
            "गर्दैनथ्यो", "गर्नेछु", "गर्नेछैन",
            "गर्ला", "गरौँला", "गरुँला", "गरेँ",
            "गरिन्", "गरेन", "गरेछ", "गरूँ", "गरोस्", "गरून्", "गरेको", "गर्दै",
            "गर्दा", "गरेर", "गरी", "गर्ने", "गर्न", "गर्नै", "गर्‍यो", "गर्‍यौँ",
        )
        accepts("बस्नु", "बस्यो", "बसे", "बस्दै", "बस")
        // Endings of vowel stems, a dropped halanta, a joiner after a letter that takes none.
        refuses("गरन्छ", "गरछ", "गर्न्छ", "गर्यो", "गरँदै", "गर्एको", "गर्ऊ", "बस्‍यो", "गर्न्न", "गर्थक")
    }

    @Test
    fun clusterStems() {
        accepts("फर्कनु", "फर्कन्छ", "फर्कँदै", "फर्कँदैन", "फर्कने", "फर्केर", "फर्क्यो", "फर्कन्थ्यो", "फर्किन्")
        accepts("सम्झनु", "सम्झन्छु", "सम्झेको", "सम्झौँ")
        accepts("रहनु", "रहन्छ", "रहँदै", "रहेको", "रह्यो")
        refuses("फर्क्छ", "फर्क्दै", "फर्कदै", "फर्कउँछ", "रह्छ", "रहदै")
    }

    @Test
    fun stemsInU() {
        accepts("आउनु", "आउँछ", "आउँदैन", "आउने", "आयो", "आएको", "आएर", "आऊ", "आऊँ", "आओस्", "आउला", "आउन्न")
        accepts("बनाउनु", "बनाउँछन्", "बनाए", "बनाई", "बनाऔँ")
        accepts("पिउनु", "पिउँछ", "पियो", "पिएको", "पिउँदै")
        // Listed only in its purposive form.
        accepts("पुर्‍याउनु", "पुर्‍याउँछ", "पुर्‍याएको")
        refuses("आउन्छ", "आउछ", "आउयो", "आउएको", "आउदै", "पिउयो")
    }

    @Test
    fun oneSyllableVerbs() {
        accepts("जानु", "जान्छु", "जाँदै", "गएको", "गयो", "जानेछौँ", "जाऔँला", "जाऊ", "जाला", "गइन्")
        accepts("हुनु", "हुन्छ", "हुँदैन", "भयो", "भएको", "होला", "होऊन्", "हुनेछ", "छैन", "थियो", "भई")
        accepts("दिनु", "दिन्छ", "दिँदै", "दियो", "दिएको", "देला", "देऊ", "दिऊँ")
        accepts("खानु", "खान्छ", "खाँदिनँ", "खायो", "खाऔँ", "खान्न")
        accepts("रुनु", "रुन्छ", "रोयो", "रोएको", "रुँदै")
        accepts("धुनु", "धोएर", "धुन्छ")
        accepts("लैजानु", "लैजान्छ", "लैजाने", "लैजाँदै")
        // The other stem of a verb whose stem changes.
        refuses("जायो", "जाएको", "गन्छ", "हुयो", "भन्छ", "रुयो", "रोन्छ", "जान्दै", "लैगयो", "खाछ", "खाको", "दिला")
    }

    // ---- Verbs: derived stems --------------------------------------------------------------------

    @Test
    fun passivesAndCausatives() {
        accepts("गर्नु", "गरिन्छ", "गरिएको", "गरियो", "गरिने", "गरिएला", "गरियोस्", "गराउँछ", "गराएको", "गराइन्छ")
        accepts("खानु", "खाइन्छ", "खाइएको")
        assertEquals(
            listOf(MorphTag.CAUSATIVE, MorphTag.PASSIVE, MorphTag.VERB_ENDING),
            NepaliMorphology.analyze("गराइएको", lexicon)?.morphs?.map { it.tag },
        )
        refuses("हालाउँछ", "गरीन्छ", "गर्इन्छ")
    }

    @Test
    fun compoundVerbs() {
        accepts("गर्नु", "गरिरहेको", "गरिसक्यो", "गरिदिनुहोस्", "गरिहाल्छु", "गरिदियो", "गरिरहन्छ")
        accepts("हुनु", "भइसकेको", "भइरहेको", "भइनसकेको")
        accepts("जानु", "गइरहेको", "गइसक्यो")
        accepts("आउनु", "आइपुग्यो", "आइरहेका")
        refuses("गररहेको", "गरीरहेको", "गरेसक्यो", "गरिखायो", "घरिरहेको")
    }

    @Test
    fun honorificAndObligation() {
        accepts("गर्नु", "गर्नुहुन्छ", "गर्नुभयो", "गर्नुहोस्", "गर्नुपर्छ", "गर्नुपर्‍यो", "गर्नुपर्ने", "गरिनुपर्छ")
        val form = assertNotNull(NepaliMorphology.analyze("गर्नुभयो", lexicon)?.verb)
        assertEquals(Person.HONORIFIC, form.person)
        assertEquals(VerbTense.SIMPLE_PAST, form.tense)
        refuses("गर्नहुन्छ", "गर्नेभयो", "गर्नुजान्छ", "घरनुहोस्")
    }

    @Test
    fun negation() {
        accepts("गर्नु", "नगर्ने", "नगरेको", "नगर", "नगरोस्", "नगर्नुहोस्", "नगरी", "नगर्ला")
        accepts("हुनु", "नभएको", "नहोला", "नहुने")
        assertEquals(true, NepaliMorphology.analyze("नगरेको", lexicon)?.verb?.isNegative)
        assertEquals(true, NepaliMorphology.analyze("गर्दैन", lexicon)?.verb?.isNegative)
        // The present and future are negated by their endings, not by न.
        refuses("नगर्छ", "नगर्नेछ", "नगर्दैन", "नगर्थ्यो", "नघर")
    }

    // ---- Nouns -----------------------------------------------------------------------------------

    @Test
    fun caseAndPlural() {
        accepts("घर", "घरमा", "घरबाट", "घरको", "घरहरू", "घरहरूमा", "घरतिर", "घरै", "घरभित्रको", "घरसम्म")
        accepts("विद्यार्थी", "विद्यार्थीले", "विद्यार्थीलाई", "विद्यार्थीहरूको", "विद्यार्थीहरूमध्ये")
        accepts("पुस्तक", "पुस्तकहरू", "पुस्तकको")
        accepts("साथी", "साथीसँगको", "साथीहरूसँगै")
        assertEquals(
            listOf("हरू" to MorphTag.PLURAL, "को" to MorphTag.CASE),
            NepaliMorphology.analyze("विद्यार्थीहरूको", lexicon)?.morphs?.map { it.surface to it.tag },
        )
        // Two cases, wrong order, a word that is written apart, a damaged root or suffix.
        refuses(
            "घरमाले", "घरकोमा", "घरकोहरू", "घरसँगमा", "घरमाहरू", "घरपनि", "घरलागि", "घरहरूहरू", "घरमक",
            "विद्यार्थिले", "घरवाट", "घरलाइ",
        )
    }

    @Test
    fun nounsThatEndLikeACase() {
        accepts("परिषद्", "परिषद्ले", "परिषद्हरूको")
        // The lexicon shows that these are nouns: it lists their own case forms or no shorter root.
        accepts("भूमिका", "भूमिकाको", "भूमिकामा")
        accepts("प्रतिमा", "प्रतिमाले")
        // घरको is a form of घर even when a lexicon lists it.
        val listed = NepaliCoreLexicon.fromText("घर 900\nघरको 700", "")
        assertNull(NepaliMorphology.analyze("घरकोले", listed))
    }

    @Test
    fun obliqueStemsAndAgreement() {
        accepts("केटो", "केटा", "केटाको", "केटाहरू")
        accepts("राम्रो", "राम्रा")
        val withPlural = NepaliCoreLexicon.fromText("राम्रो 900\nराम्रा 800", "")
        assertEquals("राम्रो", NepaliMorphology.analyze("राम्री", withPlural)?.root)
        assertEquals("राम्रो", NepaliMorphology.analyze("राम्रै", withPlural)?.root)
        // A noun in ो has no feminine.
        assertEquals("राम्रो", NepaliMorphology.analyze("राम्रैदेखि", withPlural)?.root)
        assertNull(NepaliMorphology.analyze("राम्रैमा", withPlural))
        refuses("केटौ", "राम्रे", "बाटी")
    }

    @Test
    fun pronouns() {
        accepts("उस", "उसले", "उसको", "उसलाई")
        accepts("यस", "यसबाट", "यसको")
        accepts("हामी", "हामीहरूको", "हामीले")
        accepts("म", "मसँग", "मलाई", "मबाट")
        accepts("यी", "यीमध्ये")
        accepts("उनी", "उनीसँग", "उनीबाट")
        refuses("उनीको", "उनीका", "यीले", "मले", "मको", "महरू", "योले", "त्योको", "ऊले", "कोले", "मेरोलाई", "मपनि")
    }

    @Test
    fun numerals() {
        accepts("पाँच", "पाँचवटा", "पाँचजना", "पाँचौँ")
        assertEquals("२५", root("२५औँ"))
        assertEquals("२०७२", root("२०७२को"))
        refuses("घरवटा", "घरौँ", "पाँचऔँ", "२५हरू")
    }

    @Test
    fun participlesAsNouns() {
        accepts("गर्नु", "गरेकोमा", "गरेकाले", "गरेकाहरूलाई", "गर्नेहरूले", "गर्नेको", "गर्नको", "गरेपछि", "गर्दासम्म")
        accepts("गर्नु", "गर्नुअघि", "गर्नुको", "गरेपछिको")
        refuses("गरेकोको", "गर्छको", "गर्छहरू", "गर्योको", "गरेरले", "गर्दैको")
    }

    @Test
    fun derivation() {
        accepts("चुनौती", "चुनौतीपूर्ण", "चुनौतीपूर्णको")
        accepts("विकास", "विकासकर्ता")
        accepts("महानगर", "उपमहानगर")
        accepts("उपयोगी", "उपयोगिता")
        accepts("सुन्दर", "सुन्दरता")
        accepts("पुस्तक", "पुस्तकालय", "पुस्तकालयमा")
        // The long vowel is kept, the root is too short, or the parts are not words.
        refuses("उपयोगीता", "घरपूर्ण", "उपघर", "क्षफपूर्ण", "सुन्दरताता")
    }

    @Test
    fun verbalNouns() {
        accepts("बस्नु", "बसाइको", "बसाइले")
        refuses("घराइको", "बसाईको")
    }

    // ---- Spelling levels -------------------------------------------------------------------------

    @Test
    fun spellingLevels() {
        fun level(word: String) = NepaliMorphology.analyze(word, lexicon)?.spelling
        assertEquals(Spelling.STANDARD, level("गर्छौँ"))
        assertEquals(Spelling.VARIANT, level("गर्छौं"))
        assertEquals(Spelling.VARIANT, level("गरुन्"))
        assertEquals(Spelling.JOINED, level("गर्दैछ"))
        assertEquals(Spelling.JOINED, level("गरेकोथियो"))
        assertEquals(Spelling.JOINED, level("घरनै"))
        // The short plural marker is in common use: an accepted alternative, not a mistake.
        assertEquals(Spelling.ALTERNATIVE, level("घरहरु"))
        assertEquals(Spelling.ALTERNATIVE, level("घरहरुको"))
        assertEquals(Spelling.ALTERNATIVE, level("हरु"))
        assertEquals(Spelling.MISSPELT, level("गर्यो"))
        // Not a word to prefer or to produce; a word to leave alone.
        assertFalse(NepaliMorphology.isRecognised("घरहरु", lexicon))
        assertFalse(NepaliMorphology.isRecognised("घरहरु", lexicon, upTo = Spelling.JOINED))
        assertTrue(NepaliMorphology.isRecognised("घरहरु", lexicon, upTo = Spelling.ALTERNATIVE))
        assertEquals("घरहरू", NepaliMorphology.standardForm("घरहरु", lexicon))
        assertEquals("घरहरूको", NepaliMorphology.standardForm("घरहरुको", lexicon))
        assertEquals("हरू", NepaliMorphology.standardForm("हरु", lexicon))
        for (word in listOf("घरहरू", "घर", "गर्यो", "गर्दैछ")) {
            assertNull(NepaliMorphology.standardForm(word, lexicon), word)
        }
    }

    @Test
    fun joinedWordsAreSparedButNotRewarded() {
        assertTrue(NepaliMorphologyEngine.isValidInflectedDevanagari("घरमा", lexicon))
        assertTrue(NepaliMorphologyEngine.isValidInflectedDevanagari("गर्दैछ", lexicon))
        assertFalse(NepaliMorphology.isRecognised("गर्दैछ", lexicon))
    }

    // ---- Personal words --------------------------------------------------------------------------

    @Test
    fun personalWordsInflectAndBlockedWordsDoNot() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("झिल्केपुर")
        assertTrue(NepaliMorphology.isRecognised("झिल्केपुरमा", lexicon, overlay))
        assertFalse(NepaliMorphology.isRecognised("झिल्केपुरमा", lexicon))
        overlay.blockWord("घरमा")
        assertFalse(NepaliMorphology.isRecognised("घरमा", lexicon, overlay))
    }

    // ---- Generation ------------------------------------------------------------------------------

    @Test
    fun generatedFormsAreStandardAndReadBack() {
        for (root in ROOTS.trim().split(Regex("\\s+"))) {
            for (form in NepaliMorphology.generate(root, lexicon, maxRarity = 2)) {
                val back = NepaliMorphology.analyze(form.surface, lexicon)
                assertNotNull(back, "$root -> ${form.surface}")
                assertEquals(Spelling.STANDARD, back.spelling, "$root -> ${form.surface}")
            }
        }
    }

    @Test
    fun generatorMakesTheExpectedForms() {
        fun forms(root: String) = NepaliMorphology.generate(root, lexicon, maxRarity = 1).map { it.surface }.toSet()
        assertTrue(forms("घर").containsAll(listOf("घरमा", "घरबाट", "घरको", "घरहरू", "घरहरूलाई")))
        val expected = listOf("गर्छु", "गर्‍यो", "गरेको", "गर्नेछ", "गर्नुहुन्छ", "गर्नुपर्छ")
        assertTrue(forms("गर्नु").containsAll(expected))
        assertTrue(forms("जानु").containsAll(listOf("जान्छु", "गयो", "जाँदै", "जाऔँला")))
        assertTrue(forms("आउनु").containsAll(listOf("आउँछ", "आयो", "आएको", "आओस्")))
        assertTrue("गर्यो" !in forms("गर्नु") && "गर्छौं" !in forms("गर्नु"))
        assertEquals(emptyList(), NepaliMorphology.generate("नभएकोशब्द", lexicon))
    }

    private companion object {
        const val ROOTS = """
            गर्नु बस्नु फर्कनु सम्झनु आउनु बनाउनु पिउनु जानु हुनु दिनु लिनु खानु रुनु धुनु छुनु सक्नु रहनु लैजानु हाल्नु
            पुग्नु पुर्‍याउन
            घर विद्यार्थी पुस्तक साथी भूमिका प्रतिमा केटो राम्रो बाटो पाँच चुनौती विकास महानगर उपयोगी
            सुन्दर पूर्ण परिषद्
        """
    }
}

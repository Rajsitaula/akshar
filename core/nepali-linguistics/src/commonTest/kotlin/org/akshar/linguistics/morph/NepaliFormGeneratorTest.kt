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
import org.akshar.linguistics.NepaliOrthography
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.morph.NepaliFormGenerator.LemmaClass
import org.akshar.linguistics.morph.NepaliFormGenerator.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The generator that knows a lemma only by its word class, and the rules an audit asked to pin. */
class NepaliFormGeneratorTest {

    private fun forms(
        lemma: String,
        kind: LemmaClass,
        options: NepaliFormGenerator.Options = NepaliFormGenerator.Options(),
    ): Map<String, FormCell> {
        val out = LinkedHashMap<String, FormCell>()
        val refusal = NepaliFormGenerator.forms(lemma, kind, options) { surface, cell ->
            if (surface !in out) out[surface] = cell
        }
        assertNull(refusal, lemma)
        return out
    }

    private fun refusal(lemma: String, kind: LemmaClass) = NepaliFormGenerator.forms(lemma, kind) { _, _ -> }

    private fun lexiconOf(vararg words: String) = NepaliCoreLexicon.fromText(words.joinToString("\n") { "$it 600" })

    /** Every verb class and noun shape, by lemma. */
    private val lemmas = listOf(
        "पढ्नु" to LemmaClass.VERB, "सर्नु" to LemmaClass.VERB, "उत्रनु" to LemmaClass.VERB,
        "सहनु" to LemmaClass.VERB, "उम्लिनु" to LemmaClass.VERB, "पठाउनु" to LemmaClass.VERB,
        "पुर्‍याउनु" to LemmaClass.VERB, "जानु" to LemmaClass.VERB, "हुनु" to LemmaClass.VERB,
        "छुनु" to LemmaClass.VERB, "खानु" to LemmaClass.VERB, "लैजानु" to LemmaClass.VERB,
        "किताब" to LemmaClass.NOUN, "केटो" to LemmaClass.NOUN, "परिषद्" to LemmaClass.NOUN,
        "नेपाल" to LemmaClass.PROPER_NOUN, "राम्रो" to LemmaClass.ADJECTIVE, "पाँच" to LemmaClass.NUMERAL,
    ) + PRONOUNS.map { it to LemmaClass.PRONOUN }

    @Test
    fun everyFormIsWellFormedAndReadBack() {
        for ((lemma, kind) in lemmas) {
            val lexicon = if (kind == LemmaClass.ADJECTIVE) lexiconOf(lemma, "राम्रा") else lexiconOf(lemma)
            for ((surface, cell) in forms(lemma, kind)) {
                assertTrue(NepaliFormGenerator.isWellFormed(surface), "$lemma -> $surface")
                assertEquals(Spelling.STANDARD, cell.spelling, surface)
                if (surface == lemma || cell.category == "PRONOUN.OWN_STEM") continue
                val back = NepaliMorphology.analyze(surface, lexicon, upTo = Spelling.STANDARD)
                assertNotNull(back, "$lemma -> $surface ${cell.label}")
            }
        }
    }

    /** Observed and generated words can be matched by rule only when both sides name the rule alike. */
    @Test
    fun analyserAndGeneratorNameTheRuleAlike() {
        val lemmas = listOf(
            "गर्नु" to LemmaClass.VERB, "बनाउनु" to LemmaClass.VERB, "फर्कनु" to LemmaClass.VERB_KEEPS_VOWEL,
            "उम्लिनु" to LemmaClass.VERB, "दिनु" to LemmaClass.VERB, "जानु" to LemmaClass.VERB,
            "किताब" to LemmaClass.NOUN,
            "केटो" to LemmaClass.NOUN, "राम्रो" to LemmaClass.ADJECTIVE, "यो" to LemmaClass.PRONOUN,
            "तीन" to LemmaClass.NUMERAL,
        )
        for ((lemma, kind) in lemmas) {
            val lexicon = lexiconOf(lemma, "राम्रा")
            val labels = HashMap<String, MutableSet<String>>()
            NepaliFormGenerator.forms(lemma, kind) { surface, cell ->
                labels.getOrPut(surface) { HashSet() } += cell.label
            }
            val other = labels.entries.mapNotNull { (surface, own) ->
                val label = NepaliMorphology.analyze(surface, lexicon)?.label ?: return@mapNotNull null
                if (label in own) null else "$surface $label, not $own"
            }
            assertTrue(other.size * 50 <= labels.size, "$lemma: ${other.size} of ${labels.size}: ${other.take(8)}")
        }
    }

    @Test
    fun guessedRootsAreHypothesesOnly() {
        val lexicon = lexiconOf("घर", "गर्नु")
        for ((word, root) in listOf(
            "टिकटकहरूमा" to "टिकटक", "टिकटकको" to "टिकटक", "टिकटकबाट" to "टिकटक", "गुगलेको" to "गुगल्नु",
            "टिकटकिरहेको" to "टिकटक्नु",
        )) {
            assertEquals(root, NepaliMorphology.guessRoot(word, lexicon)?.root, word)
            assertFalse(NepaliMorphology.isRecognised(word, lexicon), word)
            assertNull(NepaliMorphology.analyze(word, lexicon), word)
        }
        for (word in listOf("टिकटक", "भूमिका", "महिमा", "निर्भर", "इन्टरनेट")) {
            assertNull(NepaliMorphology.guessRoot(word, lexicon), word)
        }
    }

    @Test
    fun verbParadigmOfTheReference() {
        // Rows of references/kriya-vakya.md, section 1.
        val made = forms("पढ्नु", LemmaClass.VERB)
        val rows = """
            पढेँ पढिनँ पढ्थेँ पढ्दिनथेँ पढेछु पढेनछु पढ्छु पढ्दिनँ पढ्नेछु पढ्नेछैनँ
            पढ्यौँ पढेनौँ पढ्थ्यौँ पढ्दैनथ्यौँ पढेछौँ पढेनछौँ पढ्छौँ पढ्दैनौँ पढ्नेछौँ पढ्नेछैनौँ
            पढिस् पढिनस् पढ्थिस् पढ्दैनथिस् पढेछस् पढेनछस् पढ्छस् पढ्दैनस् पढ्नेछस् पढ्नेछैनस्
            पढ्यौ पढेनौ पढ्थ्यौ पढ्दैनथ्यौ पढेछौ पढेनछौ पढ्छौ पढ्दैनौ पढ्नेछौ पढ्नेछैनौ
            पढ्यो पढेन पढ्थ्यो पढ्दैनथ्यो पढेछ पढेनछ पढ्छ पढ्दैन पढ्नेछ पढ्नेछैन
            पढी पढिन पढ्थी पढ्दिनथी पढिछे पढिनछे पढ्छे पढ्दिन पढ्नेछे
            पढे पढेनन् पढ्थे पढ्दैनथे पढेछन् पढेनछन् पढ्छन् पढ्दैनन् पढ्नेछन् पढ्नेछैनन्
            पढिन् पढिनन् पढ्थिन् पढ्दिनथिन् पढिछिन् पढिनछिन् पढ्छिन् पढ्दिनन् पढ्नेछिन्
            पढ्नुभयो पढ्नुभएन पढ्नुहुन्थ्यो पढ्नुहुन्नथ्यो पढ्नुभएछ पढ्नुभएनछ पढ्नुहुन्छ पढ्नुहुन्न पढ्नुहुनेछ
            पढ्नुहुनेछैन पढ्नुहुँदैन
        """
        for (form in rows.trim().split(Regex("\\s+"))) assertTrue(form in made, form)
    }

    // ---- Rules the audit of the shipped dictionary asked for -------------------------------------

    @Test
    fun pronounsTakeTheObliqueStem() {
        val markers = listOf("ले", "लाई", "को", "मा", "बाट", "सँग", "सँगै", "भन्दा", "द्वारा", "प्रति")
        val lexicon = lexiconOf(*PRONOUNS.toTypedArray())
        for ((direct, oblique) in listOf("यो" to "यस", "त्यो" to "त्यस", "जो" to "जस", "को" to "कस", "ऊ" to "उस")) {
            val made = forms(direct, LemmaClass.PRONOUN)
            for (m in markers) {
                assertTrue(oblique + m in made, oblique + m)
                assertTrue(NepaliMorphology.isRecognised(oblique + m, lexicon), oblique + m)
                if (direct + m == "ऊसँग") continue // the reference has it beside उससँग
                assertFalse(direct + m in made, direct + m)
                assertNull(NepaliMorphology.analyze(direct + m, lexicon), direct + m)
            }
        }
        for (word in listOf("उनको", "उनले", "उनीसँग", "उनीहरूको", "हाम्रो", "हामीहरूको", "मैले", "कसैलाई", "केले")) {
            assertTrue(PRONOUNS.any { word in forms(it, LemmaClass.PRONOUN) }, word)
        }
        for (word in listOf("उनीको", "हामीको", "तिमीको", "आफूको", "मले", "तँको", "केहरू")) {
            assertTrue(PRONOUNS.none { word in forms(it, LemmaClass.PRONOUN) }, word)
            assertFalse(NepaliMorphology.isRecognised(word, lexicon), word)
        }
        // A mistake with one certain repair is known as such, so that no corrector guesses at it.
        assertEquals(Spelling.MISSPELT, NepaliMorphology.analyze("उनीको", lexicon)?.spelling)
    }

    @Test
    fun secondPersonLowPast() {
        // The unknown past of तँ is made on the stem in ए: पढेछस्, छोएछस्, आएछस्.
        val expected = mapOf(
            "छुनु" to "छोए", "धुनु" to "धोए", "पढ्नु" to "पढे", "पठाउनु" to "पठाए", "जानु" to "गए",
            "उम्लिनु" to "उम्लिए",
        )
        for ((lemma, stem) in expected) {
            val made = forms(lemma, LemmaClass.VERB, NepaliFormGenerator.Options(variants = true))
            val wrong = stem.dropLast(1) + if (stem.endsWith('ए')) "इछस्" else "िछस्"
            assertTrue(stem + "छस्" in made, stem + "छस्")
            assertFalse(wrong in made, wrong)
            assertNull(NepaliMorphology.analyze(wrong, lexiconOf(lemma)), wrong)
        }
    }

    @Test
    fun eyelashAfterRa() {
        for (lemma in listOf("सर्नु", "मार्नु", "फेर्नु")) {
            val stem = lemma.removeSuffix("्नु")
            val made = forms(lemma, LemmaClass.VERB)
            val lexicon = lexiconOf(lemma)
            for (ending in listOf("यो", "यौ", "यौँ")) {
                val standard = stem + "्\u200D" + ending
                val plain = stem + "्" + ending
                assertTrue(standard in made && plain !in made, standard)
                // The plain spelling is understood, marked, and has the eyelash form as its repair.
                val read = NepaliMorphology.analyze(plain, lexicon)
                assertEquals(lemma to Spelling.MISSPELT, read?.root to read?.spelling)
                assertEquals(standard, NepaliOrthography.normalizeEyelashRa(plain, lexicon))
            }
        }
        // A subjoined र and other consonants take none, and an infinitive typed without it gets it.
        assertTrue("उत्र्यो" in forms("उत्रनु", LemmaClass.VERB))
        assertTrue("पढ्यो" in forms("पढ्नु", LemmaClass.VERB))
        assertTrue("पुर्‍याउँछ" in forms("पुर्याउनु", LemmaClass.VERB))
        val plainList = lexiconOf("ओइर्याउनु")
        assertEquals("ओइर्‍याउनु", NepaliMorphology.analyze("ओइर्‍याउँछ", plainList)?.root)
        assertTrue("भित्र्याउँछ" in forms("भित्र्याउनु", LemmaClass.VERB))
    }

    @Test
    fun aBareStemIsAWordOnlyAsAnImperative() {
        val lexicon = lexiconOf(
            "पढ्नु", "फर्कनु", "पठाउनु", "उम्लिनु", "हुनु", "दिनु", "रुनु", "धुनु", "छुनु", "जानु", "खानु",
        )
        // Stems no reader would take for a word of their own.
        for (stem in listOf("पठाउ", "उम्लि", "हु", "दि", "रु", "रो", "धु", "धो", "छो", "ग", "भ", "फर्क्")) {
            assertNull(NepaliMorphology.analyze(stem, lexicon), stem)
        }
        for (word in listOf("पढ", "पढ्", "फर्क", "जा", "खा")) {
            assertEquals(true, NepaliMorphology.analyze(word, lexicon)?.verb?.isImperative, word)
        }
        for ((surface, cell) in forms("पढ्नु", LemmaClass.VERB)) {
            if (surface == "पढ" || surface == "पढ्") assertEquals("VERB.IMPERATIVE.SECOND", cell.category)
        }
    }

    @Test
    fun boundMarkersAreMarkers() {
        val lexicon = lexiconOf("को", "मा", "ले", "लाई", "बाट", "सँग", "लिनु", "लाउनु")
        for (marker in listOf("को", "का", "की", "मा", "ले", "लाई", "बाट", "सँग", "हरू")) {
            assertEquals(RootClass.MARKER, NepaliMorphology.analyze(marker, lexicon)?.rootClass, marker)
            if (marker != "को") assertEquals(Refusal.MARKER, refusal(marker, LemmaClass.NOUN), marker)
            // Two markers do not make a word.
            for (other in listOf("ले", "मा", "हरू")) assertNull(NepaliMorphology.analyze(marker + other, lexicon))
        }
        assertEquals(emptyList(), NepaliMorphology.generate("मा", lexicon))
    }

    @Test
    fun irregularVerbsHaveTheirWholeParadigm() {
        val expected = mapOf(
            "जानु" to "जान्छ जाँदै जाने जानेछ जाला जाऔँला जाऊ गयो गएको गएर गई गइन् नगएको जानुहुन्छ गएपछि गइरहेको",
            "हुनु" to "हुन्छ हुँदै हुने हुनेछ होला होस् भयो भएको भएर भई नभएको हुनुहुन्छ भएपछि भइरहेको भइसकेको",
            "आउनु" to "आउँछ आउँदै आउने आउनेछ आउला आऊ आयो आएको आएर आई नआएको आउनुहुन्छ आएपछि आइरहेको",
            "दिनु" to "दिन्छ दिँदै दिने देला देऊ दियो दिएको दिएर नदिने दिनुहुन्छ दिइन्छ दिइरहेको",
            "लिनु" to "लिन्छ लिँदै लिने लेला लेऊ लियो लिएको लिएर नलिने लिनुहुन्छ लिइन्छ लिइसकेको",
            "खानु" to "खान्छ खाँदै खाने खाला खाऊ खायो खाएको खाएर नखाने खानुहुन्छ खाइन्छ खाइरहेको",
            "रुनु" to "रुन्छ रुँदै रुने रोला रोऊ रोयो रोएको रोएर नरुने रुनुहुन्छ रोइरहेको",
            "धुनु" to "धुन्छ धुँदै धुने धोला धोऊ धोयो धोएको धोएर नधुने धुनुहुन्छ धोइन्छ धोइरहेको",
            "छुनु" to "छुन्छ छुँदै छुने छोला छोऊ छोयो छोएको छोएर नछुने छुनुहुन्छ छोइन्छ छोइरहेको",
            "लानु" to "लान्छ लाँदै लाने लाला लाऊ नलाने लानुहुन्छ",
            "लैजानु" to "लैजान्छ लैजाँदै लैजाने लैजाला लैजाऊ लैजानुहुन्छ",
            "गरिदिनु" to "गरिदिन्छ गरिदिने गरिदियो गरिदिएको गरिदिनुहोस्",
        )
        for ((lemma, words) in expected) {
            val made = forms(lemma, LemmaClass.VERB)
            for (w in words.split(' ')) assertTrue(w in made, "$lemma -> $w")
        }
        val never = mapOf(
            "जानु" to "जायो", "हुनु" to "हुयो", "रुनु" to "रुयो", "लानु" to "लायो", "लैजानु" to "लैगयो",
        )
        for ((lemma, wrong) in never) {
            assertFalse(wrong in forms(lemma, LemmaClass.VERB), wrong)
        }
    }

    @Test
    fun aKnownMistakeIsNotAnUnknownWord() {
        // Otherwise the corrector turns उनीका into ऊनीका, which is one letter away.
        assertTrue(NepaliWordForms.isKnown("उनीका", lexiconOf("उनी", "ऊन")))
    }

    @Test
    fun unsureRulesWaitForRealText() {
        fun split(lemma: String, kind: LemmaClass, vararg text: String): Pair<Set<String>, Set<UnsureRule?>> {
            val held = HashSet<UnsureRule?>()
            val options = NepaliFormGenerator.Options(
                attested = { it in text },
                withheld = { _, cell -> held += cell.unsure },
            )
            return forms(lemma, kind, options).keys to held
        }
        val (water, waterHeld) = split("पानी", LemmaClass.NOUN)
        assertTrue("पानीमा" in water && "पानीहरू" !in water)
        assertEquals(setOf<UnsureRule?>(UnsureRule.PLURAL), waterHeld)
        // One plural in real text is enough for all of them.
        assertTrue("किताबहरूको" in split("किताब", LemmaClass.NOUN, "किताबहरूमा").first)
        val (road, roadHeld) = split("बाटो", LemmaClass.NOUN, "बाटोमा")
        assertTrue("बाटोको" in road && "बाटाको" !in road && UnsureRule.OBLIQUE_SINGULAR in roadHeld)
        val (sit, sitHeld) = split("बस्नु", LemmaClass.VERB)
        assertTrue("बसिरहेको" in sit && "नबसे" in sit && "बसिन्छ" !in sit && "नबस्यो" !in sit)
        val rules = setOf<UnsureRule?>(
            UnsureRule.PASSIVE, UnsureRule.AUXILIARY_GIVE, UnsureRule.AUXILIARY_HASTE, UnsureRule.NEGATED_PAST,
        )
        assertEquals(rules, sitHeld)
        assertTrue("गरिएको" in split("गर्नु", LemmaClass.VERB, "गरिन्छ").first)
    }

    // ---- The rest of the generator ---------------------------------------------------------------

    /** The infinitive does not tell ओइलिनु, a stem in इ, from a compound with लिनु. */
    @Test
    fun aStemThatLooksLikeACompoundGetsOnlySafeForms() {
        val wilt = forms("ओइलिनु", LemmaClass.VERB)
        for (w in listOf("ओइलिन्छ", "ओइलिएको", "ओइलियो", "ओइलिने", "ओइलिनेछ", "नओइलिएको")) assertTrue(w in wilt, w)
        for (w in listOf("ओइलेला", "ओइले", "ओइलेऊ", "ओइलेओस्")) assertFalse(w in wilt, w)
        val give = forms("गरिदिनु", LemmaClass.VERB)
        for (w in listOf("गरिदिन्छ", "गरिदियो", "गरिदिएको", "गरिदिनेछ")) assertTrue(w in give, w)
        for (w in listOf("गरिदिएला", "गरिदिइने")) assertFalse(w in give, w)
    }

    @Test
    fun compoundVerbsAndPassive() {
        val made = forms("गर्नु", LemmaClass.VERB)
        val expected = listOf(
            "गरिरहेको", "गरिरहन्छ", "गरिसक्यो", "गरिदिए", "गरिहाल्यो", "गरिन्छ", "गरिएको", "गरेपछि", "नगर्नुहोस्",
        )
        for (w in expected) assertTrue(w in made, w)
        assertFalse("सकिसक्यो" in forms("सक्नु", LemmaClass.VERB))
        assertFalse("लैगयो" in forms("लैजानु", LemmaClass.VERB))
    }

    @Test
    fun nounsAndNames() {
        val book = forms("किताब", LemmaClass.NOUN)
        for (w in listOf("किताब", "किताबहरू", "किताबको", "किताबहरूमा", "किताबसँगको")) assertTrue(w in book, w)
        val boy = forms("केटो", LemmaClass.NOUN)
        assertTrue("केटाहरू" in boy && "केटालाई" in boy && "केटोहरू" !in boy)
        assertTrue(forms("नेपाल", LemmaClass.PROPER_NOUN).keys.none { "हरू" in it })
        assertTrue("परिषद्हरू" in forms("परिषद्", LemmaClass.NOUN))
        assertEquals(setOf("राम्रो", "राम्रा", "राम्री", "राम्रै"), forms("राम्रो", LemmaClass.ADJECTIVE).keys)
        assertEquals(setOf("सुन्दर"), forms("सुन्दर", LemmaClass.ADJECTIVE).keys)
        assertEquals(setOf("अचानक"), forms("अचानक", LemmaClass.INDECLINABLE).keys)
    }

    @Test
    fun derivedWordsNeedRealText() {
        val text = setOf("राष्ट्रवाद", "उपराष्ट्र", "पढाउनु", "पढाएको")
        val options = NepaliFormGenerator.Options(attested = { it in text })
        val made = forms("राष्ट्र", LemmaClass.NOUN, options)
        assertTrue("राष्ट्रवाद" in made && "राष्ट्रयुक्त" !in made)
        assertTrue("राष्ट्रवाद" !in forms("राष्ट्र", LemmaClass.NOUN))
        assertTrue("पढाउँछ" in forms("पढ्नु", LemmaClass.VERB, options))
        assertTrue("पढाउँछ" !in forms("पढ्नु", LemmaClass.VERB))
    }

    @Test
    fun refusals() {
        assertEquals(Refusal.AMBIGUOUS_STEM, refusal("उघारनु", LemmaClass.VERB))
        assertNull(refusal("दौडनु", LemmaClass.VERB_KEEPS_VOWEL))
        for (w in listOf("फर्क्नु", "चाह्नु", "घर", "गाँउनु")) {
            assertTrue(refusal(w, LemmaClass.VERB) in setOf(Refusal.NOT_AN_INFINITIVE, Refusal.AMBIGUOUS_STEM), w)
        }
        assertEquals(Refusal.INFLECTED, refusal("मानिसहरू", LemmaClass.NOUN))
        for (w in listOf("उस्", "विकास्")) assertEquals(Refusal.FINAL_HALANTA, refusal(w, LemmaClass.NOUN), w)
        assertNull(refusal("परिषद्", LemmaClass.NOUN))
        assertEquals(Refusal.UNKNOWN_PRONOUN, refusal("यस", LemmaClass.PRONOUN))
        for (w in listOf("ाघर", "घर्ा", "घरा\u093F", "घर ", "ghar", "घट्\u200Dक", "गर्अ")) {
            assertEquals(Refusal.MALFORMED, refusal(w, LemmaClass.NOUN), w)
        }
    }

    private companion object {
        val PRONOUNS = listOf(
            "म", "तँ", "हामी", "तिमी", "तपाईं", "उहाँ", "आफू", "ऊ", "यो", "त्यो", "को", "जो", "कोही", "उनी",
            "यिनी", "तिनी", "के", "जे", "केही", "सबै", "अरू",
        )
    }
}

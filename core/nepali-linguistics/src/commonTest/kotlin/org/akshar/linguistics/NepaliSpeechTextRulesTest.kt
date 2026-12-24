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

import org.akshar.linguistics.NepaliSentenceBoundary.Mark
import org.akshar.linguistics.NepaliVerbForms.Finiteness
import org.akshar.linguistics.NepaliVerbForms.Person
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The reusable written-Nepali rules behind the voice text stage, exercised on the built-in starter
 * lexicon: sequence repair, the verb paradigm, eyelash-ra, joining and splitting, agreement and
 * sentence boundaries. Each family has cases that must change and cases that must not.
 */
class NepaliSpeechTextRulesTest {

    private val lexicon = NepaliCoreLexicon.default()
    private val zwj = "\u200D"

    private fun padayog(vararg words: String): List<String> {
        val list = words.toMutableList()
        NepaliPadayog.apply(list, emptyList(), lexicon)
        return list
    }

    private fun agree(vararg words: String): List<String> {
        val list = words.toMutableList()
        NepaliGrammarPostProcessor.agreeSpokenClause(list, lexicon)
        return list
    }

    private fun mark(sentence: String, next: String?, silenceMs: Int = 900): Mark =
        NepaliSentenceBoundary.decide(sentence.split(' '), next?.split(' '), silenceMs, lexicon)

    // ---- Unicode sequence repair -----------------------------------------------------------------

    @Test
    fun sequenceRepairFixesIllFormedSequences() {
        // A vowel sign before a virama cannot be rendered: the conjunct is what was meant.
        assertEquals("गर्यौँ", DevanagariTextNormalizer.normalizeWord("गरि्यौँ"))
        assertEquals("की", DevanagariTextNormalizer.normalizeWord("कीी"))
        assertEquals("क्ष", DevanagariTextNormalizer.normalizeWord("क््ष"))
        assertEquals("खोज", DevanagariTextNormalizer.normalizeWord("खाेज"))
        assertEquals("आम", DevanagariTextNormalizer.normalizeWord("ाम"))
        assertEquals("घर", DevanagariTextNormalizer.normalizeWord("घर$zwj"))
        assertEquals("गर्${zwj}यो", DevanagariTextNormalizer.normalizeWord("गऱ्यो"))
        assertEquals("म घर जान्छु", DevanagariTextNormalizer.normalizeText("  म   घर \t जान्छु  "))
    }

    @Test
    fun sequenceRepairLeavesWellFormedWordsAlone() {
        val wellFormed = listOf(
            "विद्यालय", "हिँड्नु", "श्रीमान्", "गर्${zwj}यो", "ज्ञान", "क्षत्रिय", "संस्कृति", "दुःख",
            "computer", "2081",
        )
        for (word in wellFormed) {
            assertEquals(word, DevanagariTextNormalizer.normalizeWord(word))
        }
        assertFalse(DevanagariTextNormalizer.hasViramaAfterMatra("विद्यालय"))
        assertTrue(DevanagariTextNormalizer.hasViramaAfterMatra("गरि्यौँ"))
    }

    // ---- Verb paradigm ---------------------------------------------------------------------------

    @Test
    fun finiteVerbFormsAreRecognised() {
        val finite = listOf(
            "गर्छु", "जान्छ", "खाँदैन", "गर्${zwj}यो", "गएँ", "आउनुहुन्छ", "गर्नुपर्छ", "जानेछ", "गरौँ", "होला", "छैन",
            "थियो", "जान्नँ", "गर्थेँ", "बस्नुहोस्", "पढ्दिनँ", "लेखिन्", "आयौ", "खानुभयो", "दिइन्",
        )
        for (word in finite) {
            assertEquals(Finiteness.FINITE, NepaliVerbForms.analyze(word, lexicon)?.finiteness, word)
        }
        assertEquals("जानु", NepaliVerbForms.analyze("गएँ", lexicon)?.infinitive)
        assertEquals("आउनु", NepaliVerbForms.analyze("आयो", lexicon)?.infinitive)
        assertEquals(Person.FIRST_PLURAL, NepaliVerbForms.analyze("गर्छौँ", lexicon)?.person)
        assertEquals(Person.FIRST_SINGULAR, NepaliVerbForms.analyze("गर्छु", lexicon)?.person)
        assertEquals(Person.HONORIFIC, NepaliVerbForms.analyze("आउनुहुन्छ", lexicon)?.person)
        assertTrue(NepaliVerbForms.analyze("गर्दैन", lexicon)?.isNegative == true)
        assertTrue(NepaliVerbForms.analyze("बस्नुहोस्", lexicon)?.isImperative == true)
    }

    @Test
    fun dependentFormsAndNounsAreNotFinite() {
        for (word in listOf("गरेको", "गर्न", "गरेर", "जाँदै", "खाने", "आउनु")) {
            assertEquals(Finiteness.NON_FINITE, NepaliVerbForms.analyze(word, lexicon)?.finiteness, word)
        }
        // `गए` is "they went" and also "if ... goes": it is not enough to end a sentence.
        assertEquals(Finiteness.WEAK, NepaliVerbForms.analyze("गए", lexicon)?.finiteness)
        for (word in listOf("घर", "किताब", "नेपाल", "राम्रो", "विद्यालय", "पानी", "computer")) {
            assertFalse(NepaliVerbForms.isFinite(word, lexicon), word)
        }
    }

    @Test
    fun morphologyEngineAcceptsTheFullVerbParadigm() {
        for (word in listOf("जान्नँ", "गर्थेँ", "गरौँ", "गर्नुपर्छ", "आउनुभएन")) {
            assertTrue(NepaliMorphologyEngine.isValidInflectedDevanagari(word, lexicon), word)
        }
        assertFalse(NepaliMorphologyEngine.isValidInflectedDevanagari("गर्थक", lexicon))
    }

    // ---- Eyelash-ra and plural suffix ------------------------------------------------------------

    @Test
    fun eyelashRaIsWrittenAfterAVerbStem() {
        assertEquals("गर्${zwj}यो", NepaliOrthography.normalizeEyelashRa("गर्यो", lexicon))
        assertEquals("पर्${zwj}यो", NepaliOrthography.normalizeEyelashRa("पर्यो", lexicon))
        assertEquals("गर्${zwj}यौँ", NepaliOrthography.normalizeEyelashRa("गर्यौँ", lexicon))
        assertEquals("गर्नुपर्${zwj}यो", NepaliOrthography.normalizeEyelashRa("गर्नुपर्यो", lexicon))
        assertEquals("गर्${zwj}यौँ", NepaliOrthography.normalizeWord("गरि्यौँ", lexicon))
    }

    @Test
    fun rephStaysInSanskritWords() {
        for (word in listOf("कार्य", "कार्यक्रम", "कार्यालय", "आर्य")) {
            assertEquals(word, NepaliOrthography.normalizeEyelashRa(word, lexicon), word)
        }
        // A correct eyelash-ra is kept.
        assertEquals("गर्${zwj}यो", NepaliOrthography.normalizeEyelashRa("गर्${zwj}यो", lexicon))
    }

    @Test
    fun romanizedCandidatesGetTheEyelashRa() {
        assertEquals("गर्${zwj}यो", NikitInspiredEnhancements.canonicalizeOrthography("गर्यो", "garyo", lexicon))
        assertEquals("कार्य", NikitInspiredEnhancements.canonicalizeOrthography("कार्य", "karya", lexicon))
    }

    @Test
    fun pluralSuffixIsSpelledWithLongU() {
        assertEquals("घरहरू", NepaliOrthography.normalizeWord("घरहरु", lexicon))
        assertEquals("साथीहरूलाई", NepaliOrthography.normalizeWord("साथीहरुलाई", lexicon))
        assertEquals("घरहरू", NepaliOrthography.normalizeWord("घरहरू", lexicon))
    }

    // ---- Known words -----------------------------------------------------------------------------

    @Test
    fun inflectedWordsAreKnown() {
        for (word in listOf("घरमा", "किताबहरूको", "गर्दिनँ", "साथीलाई", "विद्यालयबाट", "जानुपर्छ", "राम्रा")) {
            assertTrue(NepaliWordForms.isKnown(word, lexicon), word)
        }
        for (word in listOf("घरमक", "कितव", "गर्थक", "xyz")) {
            assertFalse(NepaliWordForms.isKnown(word, lexicon), word)
        }
    }

    // ---- Conservative correction -----------------------------------------------------------------

    @Test
    fun unknownWordWithOneSameSoundNeighbourIsCorrected() {
        assertEquals("किताब", NepaliConservativeCorrector.correct("किताव", null, null, lexicon)?.word)
        assertEquals("नेपाली", NepaliConservativeCorrector.correct("नेपालि", null, null, lexicon)?.word)
    }

    @Test
    fun knownWordsNamesAndForeignWordsAreNotCorrected() {
        for (word in listOf("किताब", "घरमा", "गर्छु", "computer", "2081", "क")) {
            assertNull(NepaliConservativeCorrector.correct(word, null, null, lexicon), word)
        }
        // Nothing in the lexicon is one edit away: the word is kept as it is.
        assertNull(NepaliConservativeCorrector.correct("झ्याउँकिरी", null, null, lexicon))
    }

    // ---- Joining and splitting -------------------------------------------------------------------

    @Test
    fun boundFormsAreJoined() {
        assertEquals(listOf("घरमा"), padayog("घर", "मा"))
        assertEquals(listOf("मान्छेहरूले"), padayog("मान्छे", "हरु", "ले"))
        assertEquals(listOf("साथीलाई", "किताब", "दिएँ"), padayog("साथी", "लाई", "किताब", "दिएँ"))
        assertEquals(listOf("जानुपर्छ"), padayog("जानु", "पर्छ"))
        assertEquals(listOf("आउनेछ"), padayog("आउने", "छ"))
        assertEquals(listOf("रामको", "घर", "हो"), padayog("राम", "को", "घर", "हो"))
        assertEquals(listOf("तपाईं", "कहाँ", "जानुहुन्छ"), padayog("तपाईं", "कहाँ", "जानु", "हुन्छ"))
    }

    @Test
    fun auxiliariesAndParticlesAreSeparated() {
        assertEquals(listOf("जाँदै", "छ"), padayog("जाँदैछ"))
        assertEquals(listOf("गरेको", "छु"), padayog("गरेकोछु"))
        assertEquals(listOf("गरेको", "थियो"), padayog("गरेकोथियो"))
    }

    @Test
    fun validWordSequencesAreNotJoined() {
        assertEquals(listOf("यो", "को", "हो"), padayog("यो", "को", "हो"))
        assertEquals(listOf("गरे", "र", "खाए"), padayog("गरे", "र", "खाए"))
        assertEquals(listOf("चिया", "कि", "पानी"), padayog("चिया", "कि", "पानी"))
        assertEquals(listOf("म", "घर", "जान्छु"), padayog("म", "घर", "जान्छु"))
        // Without an honorific subject `बस्नु हुन्छ` may mean "it is fine to sit".
        assertEquals(listOf("यहाँ", "बस्नु", "हुन्छ"), padayog("यहाँ", "बस्नु", "हुन्छ"))
        // English words do not take a joined case marker.
        assertEquals(listOf("computer", "मा"), padayog("computer", "मा"))
        assertNull(NepaliPadayog.split("गर्दैन", lexicon))
        assertNull(NepaliPadayog.split("किताब", lexicon))
    }

    // ---- Agreement -------------------------------------------------------------------------------

    @Test
    fun firstPersonPluralAgreement() {
        assertEquals(listOf("हामी", "स्कुल", "जान्छौँ"), agree("हामी", "स्कुल", "जान्छौ"))
        assertEquals(listOf("हामी", "भोलि", "जाऔँला"), agree("हामी", "भोलि", "जाउँला"))
        assertEquals(listOf("तिमी", "स्कुल", "जान्छौ"), agree("तिमी", "स्कुल", "जान्छौँ"))
    }

    @Test
    fun agreementLeavesOtherClausesAlone() {
        assertEquals(listOf("म", "भोलि", "जाउँला"), agree("म", "भोलि", "जाउँला"))
        assertEquals(listOf("तिमी", "स्कुल", "जान्छौ"), agree("तिमी", "स्कुल", "जान्छौ"))
        assertEquals(listOf("म", "गए", "पनि", "हुन्छ"), agree("म", "गए", "पनि", "हुन्छ"))
        assertEquals(listOf("म", "आए", "भने", "भन"), agree("म", "आए", "भने", "भन"))
        // Rules that only make sense for Romanized typing stay off.
        assertEquals(listOf("शिक्षकले", "चिठी", "पठाउनुभयो"), agree("शिक्षकले", "चिठी", "पठाउनुभयो"))
        assertEquals(listOf("चिया", "कि", "पानी"), agree("चिया", "कि", "पानी"))
    }

    @Test
    fun firstPersonSingularGovernsItsOwnClauseOnly() {
        fun words(text: String): List<String> = text.split(' ')
        // The subject's own verb is completed. The next clause has its own subject, and its `ए`
        // forms are ordinary third-person pasts.
        assertEquals(
            words("म घर गएँ र केटाहरू स्कुल गए रे"),
            agree(*words("म घर गए र केटाहरू स्कुल गए रे").toTypedArray()),
        )
        assertEquals(
            words("म बिरामी थिएँ र डाक्टरहरू आए अनि गए रे"),
            agree(*words("म बिरामी थिए र डाक्टरहरू आए अनि गए रे").toTypedArray()),
        )
        // The price: a second verb that does share the subject is left as it was heard.
        assertEquals(
            words("म घर गएँ र खाना खाए अनि सुते रे"),
            agree(*words("म घर गए र खाना खाए अनि सुते रे").toTypedArray()),
        )
        // Without the limit the subject stays in force to the end of the words.
        val unlimited = words("म घर गए र केटाहरू स्कुल गए रे").toMutableList()
        NepaliGrammarPostProcessor.agreeSpokenClause(unlimited, lexicon, firstPersonOwnClause = false)
        assertEquals(words("म घर गएँ र केटाहरू स्कुल गएँ रे"), unlimited)
    }

    // ---- Sentence boundaries ---------------------------------------------------------------------

    @Test
    fun fullStopNeedsAFiniteVerbAndAPause() {
        assertEquals(Mark.DANDA, mark("म घर जान्छु", "तिमी पनि आऊ"))
        assertEquals(Mark.DANDA, mark("म घर जान्छु", null))
        assertEquals(Mark.NONE, mark("म घर जान्छु", "तिमी पनि आऊ", silenceMs = 100))
        assertEquals(Mark.NONE, mark("म भोलि बिहान", "घर जान्छु"))
        assertEquals(Mark.NONE, mark("घर गएर", "खाना खान्छु"))
        assertEquals(Mark.NONE, mark("भोलि बिहान", null))
    }

    @Test
    fun aContinuingClauseKeepsTheSentenceOpen() {
        assertEquals(Mark.NONE, mark("म घर गएँ", "र खाना खाएँ"))
        assertEquals(Mark.NONE, mark("उसले भोलि आउँछु", "भन्यो"))
        assertEquals(Mark.NONE, mark("म आउँछु", "भनेर उसले भन्यो"))
        assertEquals(Mark.NONE, mark("म घर बस्छु", "किनभने पानी परेको छ"))
    }

    @Test
    fun questionMarkNeedsAQuestionSignal() {
        assertEquals(Mark.QUESTION, mark("तिमी कहाँ जान्छौ", "म घर जान्छु"))
        assertEquals(Mark.QUESTION, mark("तपाईंको नाम के हो", null))
        assertEquals(Mark.QUESTION, mark("तिमी आउँछौ कि आउँदैनौ", null))
        assertEquals(Mark.QUESTION, mark("यो को हो", null))
        assertEquals(Mark.DANDA, mark("ऊ कहाँ गयो मलाई थाहा छैन", null))
        assertEquals(Mark.DANDA, mark("म कहिले पनि जान्नँ", null))
        assertEquals(Mark.DANDA, mark("तिमी घर जान्छौ", null))
    }

    @Test
    fun exclamationAndCommaHaveNarrowTriggers() {
        assertEquals(Mark.INTERJECTION, mark("ओहो", "कति राम्रो फूल"))
        assertEquals(Mark.EXCLAMATION, mark("ओहो कति राम्रो फूल", null))
        assertEquals(Mark.COMMA, mark("पानी परेको छ", "त्यसैले म घर बस्छु"))
        assertEquals(Mark.COMMA, mark("म गएँ", "तर ऊ आएन"))
        assertEquals(Mark.COMMA, mark("हो", "म भोलि आउँछु"))
        assertEquals(Mark.COMMA, mark("आमा", "तपाईं कहिले आउनुहुन्छ"))
        assertEquals(Mark.COMMA, mark("जब म घर आएँ", "आमा सुत्नुभएको थियो"))
        assertEquals(Mark.NONE, mark("आमा", "बजार जानुभयो"))
        assertEquals(Mark.NONE, mark("घरमा", "तर"))
        assertNotNull(Mark.DANDA.text)
    }
}

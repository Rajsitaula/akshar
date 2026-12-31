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

import org.akshar.linguistics.NepaliVoiceContextCorrector
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The text stage on the bundled lexicon. Every rule family has inputs that must change and inputs
 * that look similar and must not.
 */
class NepaliSpeechPostProcessorTest {

    private val processor = VoiceTextTestSupport.processor
    private val zwj = VoiceTextTestSupport.ZWJ

    private fun fix(text: String): String = processor.process(text)

    private fun assertUnchanged(vararg texts: String) {
        for (text in texts) assertEquals(text, fix(text))
    }

    @Test
    fun `ill-formed unicode sequences are repaired`() {
        // The recogniser's word pieces can put a virama after a vowel sign.
        assertEquals("हामीले धेरै काम गर्${zwj}यौँ", fix("हामीले धेरै काम गरि्यौँ"))
        assertEquals("उसले किताब पढ्यो", fix("उसले किताब पढि्यो"))
        assertEquals("म घर जान्छु", fix("  म   घर  जान्छु "))
        assertUnchanged("विद्यार्थीहरू कक्षामा छन्", "श्रीमान् र श्रीमती आउनुभयो", "उसको ज्ञान र बुद्धि राम्रो छ")
    }

    @Test
    fun `eyelash ra follows the verb stem and reph stays in loanwords`() {
        assertEquals("हिजो ठूलो पानी पर्${zwj}यो", fix("हिजो ठूलो पानी पर्यो"))
        assertEquals("उसले राम्रो काम गर्${zwj}यो", fix("उसले राम्रो काम गर्यो"))
        assertEquals("मैले त्यो काम गर्नुपर्${zwj}यो", fix("मैले त्यो काम गर्नुपर्यो"))
        assertEquals("पात भुइँमा झर्${zwj}यो", fix("पात भुइँमा झर्यो"))
        assertEquals("उसले खबर पुर्${zwj}याउँछ", fix("उसले खबर पुर्याउँछ"))
        assertUnchanged(
            "यो कार्य सजिलो छैन",
            "सूर्य पूर्वबाट उदाउँछ",
            "उसको धैर्य ठूलो छ",
            "हामीसँग पर्याप्त समय छ",
            "कार्यालय दश बजे खुल्छ",
            "आचार्यले पाठ पढाउनुभयो",
            "नेपालको सौन्दर्य अनुपम छ",
        )
    }

    @Test
    fun `plural suffix is spelled with long u`() {
        assertEquals("केटाकेटीहरू खेल्दै छन्", fix("केटाकेटीहरु खेल्दै छन्"))
        assertEquals("मैले साथीहरूलाई बोलाएँ", fix("मैले साथीहरुलाई बोलाएँ"))
    }

    @Test
    fun `a non-word with one close lexicon neighbour is corrected`() {
        // Same sound, different letter.
        assertEquals("मैले नयाँ किताब किनेँ", fix("मैले नयाँ किताव किनेँ"))
        assertEquals("ऊ नेपाली भाषा बोल्छ", fix("ऊ नेपालि भाषा बोल्छ"))
        assertEquals("भोलि परीक्षा छ", fix("भोलि परिक्षा छ"))
        // One vowel sign lost.
        assertEquals("बिरामीलाई अस्पताल लगियो", fix("बिरामीलाई अस्पतल लगियो"))
        assertEquals("ऊ पुस्तकालय गयो", fix("ऊ पुस्तकलय गयो"))
        // One member of a conjunct lost.
        assertEquals("आजको कार्यक्रम राम्रो भयो", fix("आजको कायक्रम राम्रो भयो"))
        assertEquals("आजको कार्यक्रम राम्रो भयो", fix("आजको कार्यकम राम्रो भयो"))
        // The vowel sign of a case marker lost.
        assertEquals("नेपालको राजधानी काठमाडौँ हो", fix("नेपालक राजधानी काठमाडौँ हो"))
        assertEquals("सरकारले नयाँ नियम बनायो", fix("सरकारल नयाँ नियम बनायो"))
        // A neighbour that makes a lexicon compound outranks the case marker reading (`नागरको`).
        assertEquals("यो आमनागरिक समस्या हो", fix("यो आम नागरक समस्या हो"))
        // `बहुआयामिक` is a correct word that the default word list does not hold (it is admitted
        // in the share-alike pack only), so without the compound the case marker reading stands.
        assertEquals("यो बहु आयामको समस्या हो", fix("यो बहु आयामक समस्या हो"))
        // A genitive is not restored at the end of a clause or before the verb.
        assertEquals("ऊ आयामक गयो", fix("ऊ आयामक गयो"))
    }

    @Test
    fun `words that are valid or ambiguous are left alone`() {
        assertUnchanged(
            // Accepted spelling variants are not turned into each other.
            "ठूलो घर", "ठुलो घर", "मिठो फल", "मीठो फल", "दुध तात्यो", "दूध तात्यो",
            "महत्वपूर्ण कुरा", "महत्त्वपूर्ण कुरा",
            // A non-word with more than one neighbour stays as the recogniser wrote it.
            "यो ठूलो समस्य हो", "हिमल हेर्न जाऔँ",
            // Names, rare words and English.
            "सुलोचना र किसन आए", "झ्याउँकिरी कराउँदै छ", "म computer मा email पठाउँछु", "यो WiFi को password के हो",
            "मेरो फोन नम्बर ९८४१२३४५६७ हो",
        )
    }

    @Test
    fun `personal words are never corrected`() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("अस्पतल")
        val personal = NepaliSpeechPostProcessor(VoiceTextTestSupport.lexicon, overlay)
        assertEquals("ऊ अस्पतल गयो", personal.process("ऊ अस्पतल गयो"))
        assertEquals("ऊ अस्पताल गयो", fix("ऊ अस्पतल गयो"))
    }

    @Test
    fun `bound forms are joined`() {
        assertEquals("घरमा धेरै मान्छेहरू छन्", fix("घर मा धेरै मान्छे हरु छन्"))
        assertEquals("सुलोचनाले खाना पकाइन्", fix("सुलोचना ले खाना पकाइन्"))
        assertEquals("मैले भाइलाई किताब दिएँ", fix("मैले भाइ लाई किताब दिएँ"))
        assertEquals("ऊ पोखराबाट काठमाडौँसम्म हिँड्यो", fix("ऊ पोखरा बाट काठमाडौँ सम्म हिँड्यो"))
        assertEquals("यो रामको घर हो", fix("यो राम को घर हो"))
        assertEquals("मभन्दा भाइ अग्लो छ", fix("म भन्दा भाइ अग्लो छ"))
    }

    @Test
    fun `compound verbs are joined and auxiliaries separated`() {
        assertEquals("मैले यो काम गर्नुपर्छ", fix("मैले यो काम गर्नु पर्छ"))
        assertEquals("तपाईं कहाँ जानुहुन्छ", fix("तपाईं कहाँ जानु हुन्छ"))
        assertEquals("बुबाले चिठी लेख्नुभयो", fix("बुबाले चिठी लेख्नु भयो"))
        assertEquals("ऊ भोलि आउनेछ", fix("ऊ भोलि आउने छ"))
        assertEquals("ऊ गीत गाउँदै छ", fix("ऊ गीत गाउँदैछ"))
        assertEquals("मैले खाना खाएको छु", fix("मैले खाना खाएकोछु"))
        assertEquals("म पनि जान्छु", fix("मपनि जान्छु"))
    }

    @Test
    fun `valid word sequences are not joined or split`() {
        assertUnchanged(
            "यो को हो",
            "त्यहाँ को छ",
            "गरे र खाए",
            "हुन सक्छ ऊ आउँछ",
            "चिया कि कफी",
            "यहाँ बस्नु हुन्छ",
            "उसले भन्दा म हाँसेँ",
            "सबैजना सँगै गए",
            "ऊ आउँदैन",
            "म computer मा काम गर्छु",
            "प्रधान न्यायाधीश आउनुभयो",
        )
    }

    @Test
    fun `a word boundary one syllable group off is moved`() {
        assertEquals("ऊ पुस्तकालय गयो", fix("ऊ पुस्त कालय गयो"))
        assertEquals("हामी विश्वविद्यालय जान्छौँ", fix("हामी विश्ववि द्यालय जान्छौँ"))
    }

    @Test
    fun `subject and verb agree`() {
        assertEquals("हामी स्कुल जान्छौँ", fix("हामी स्कुल जान्छौ"))
        assertEquals("हामी भोलि पोखरा जाऔँला", fix("हामी भोलि पोखरा जाउँला"))
        assertEquals("तिमी कहिले आउँछौ", fix("तिमी कहिले आउँछौँ"))
        assertUnchanged("म भोलि पोखरा जाउँला", "तिमी स्कुल जान्छौ", "म गए पनि हुन्छ", "म आए भने तिमी पनि आऊ")
    }

    @Test
    fun `a first person subject governs its own clause only`() {
        // One segment can hold several clauses. Only the subject's own verb is completed.
        assertEquals(
            "म हिजो बजार गएँ र त्यहाँ धेरै मानिसहरू थिए भनेर छक्क परेँ",
            fix("म हिजो बजार गए र त्यहाँ धेरै मानिसहरू थिए भनेर छक्क परेँ"),
        )
        assertEquals("म बिरामी थिएँ र डाक्टरहरू आए अनि गए रे", fix("म बिरामी थिए र डाक्टरहरू आए अनि गए रे"))
        // The same holds when the subject's clause was committed by an earlier segment.
        assertEquals(
            listOf("र", "केटाहरू", "स्कुल", "गए", "रे"),
            processor.processSegment("र केटाहरू स्कुल गए रे", listOf("म", "घर", "गएँ")),
        )
        // The benchmark can switch the limit off to measure it.
        val unlimited = NepaliSpeechPostProcessor(
            VoiceTextTestSupport.lexicon,
            rules = NepaliSpeechPostProcessor.Rules(firstPersonOwnClause = false),
        )
        assertEquals("म घर गएँ र केटाहरू स्कुल गएँ रे", unlimited.process("म घर गए र केटाहरू स्कुल गए रे"))
        assertEquals("म घर गएँ र केटाहरू स्कुल गए रे", fix("म घर गए र केटाहरू स्कुल गए रे"))
    }

    @Test
    fun `agreement reads the committed part of the sentence`() {
        assertEquals(listOf("पोखरा", "जान्छौँ"), processor.processSegment("पोखरा जान्छौ", listOf("हामी", "भोलि")))
        assertEquals(listOf("पोखरा", "जान्छौ"), processor.processSegment("पोखरा जान्छौ", listOf("तिमी", "भोलि")))
    }

    @Test
    fun `processing is a fixed point`() {
        val inputs = listOf(
            "हामीले धेरै काम गरि्यौँ",
            "घर मा धेरै मान्छे हरु छन्",
            "ऊ गीत गाउँदैछ र म सुन्दैछु",
            "मैले यो काम गर्नु पर्छ",
            "आजको कायक्रम राम्रो भयो",
            "नेपालक राजधानी काठमाडौँ हो",
            "हामी भोलि पोखरा जाउँला",
            "ऊ पुस्त कालय गयो",
            "यो ठूलो समस्य हो",
            "म computer मा email पठाउँछु",
            "हिजो ठूलो पानी पर्यो र बाटो बिग्रियो",
            "तपाईं कहाँ जानु हुन्छ",
        ) + VoiceTextEvaluationCorpus.DICTATIONS.map { it.replace(Regex("[\u0964?!,/]"), " ") }
        for (input in inputs) {
            val once = fix(input)
            assertEquals(once, fix(once), "not a fixed point for: $input")
        }
    }

    @Test
    fun `empty and blank input`() {
        assertEquals("", fix(""))
        assertEquals("", fix("   "))
        assertEquals(emptyList(), processor.processSegment("\n", emptyList()))
    }

    private class ContextTestModel(
        words: List<String>,
        private val unigrams: Map<String, Float> = emptyMap(),
        private val bigrams: Map<Pair<String, String>, Float> = emptyMap(),
        private val reportedVocabSize: Int = 60_000,
    ) : NepaliLanguageModel {
        private val vocab = listOf("<unk>") + words.distinct()
        private val ids = vocab.withIndex().associate { (i, w) -> w to i }

        override val order: Int = 2
        override val vocabularySize: Int get() = reportedVocabSize
        override val startState: Long = 1L

        override fun wordId(word: CharSequence): Int = ids[word.toString()] ?: NepaliLanguageModel.UNKNOWN
        override fun wordOf(id: Int): String? = if (id in 1 until vocab.size) vocab[id] else null
        override fun nextState(state: Long, wordId: Int): Long =
            if (wordId in 1 until vocab.size) wordId.toLong() + 10L else 0L

        override fun logProb(state: Long, wordId: Int): Float {
            if (wordId == NepaliLanguageModel.UNKNOWN) return -14f
            val word = vocab.getOrNull(wordId) ?: return -14f
            val prev = if (state >= 10L) vocab.getOrNull((state - 10L).toInt()) else null
            if (prev != null) bigrams[prev to word]?.let { return it }
            return unigrams[word] ?: -7f
        }

        override fun unknownWordLogProb(state: Long, word: CharSequence): Float = -14f
        override fun logProbEnd(state: Long): Float = -3f
        override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> = emptyList()
    }

    @Test
    fun `context repair fixes misheard non-words while keeping correct sentences byte-identical`() {
        val model = ContextTestModel(
            words = listOf(
                "उनले", "धैर्य", "धार्य", "राख्नुपर्छ", "मेरो", "काम", "नाम", "राम्रो", "छ",
                "दिन", "तीन", "साथ", "हात", "मन", "धन", "पानी", "पनि", "आजको", "कार्यक्रम", "भयो",
            ),
            unigrams = mapOf(
                "नाम" to -1f, "तीन" to -1f, "हात" to -1f, "धन" to -1f, "पनि" to -1f,
                "काम" to -10f, "दिन" to -10f, "साथ" to -10f, "मन" to -10f, "पानी" to -10f,
                "धैर्य" to -6f, "धार्य" to -6f, "कार्यक्रम" to -3f,
            ),
            bigrams = mapOf(
                ("मेरो" to "नाम") to -0.5f,
                ("धैर्य" to "राख्नुपर्छ") to -1.0f,
                ("धार्य" to "राख्नुपर्छ") to -7.5f,
                ("आजको" to "कार्यक्रम") to -1.5f,
                ("कार्यक्रम" to "राम्रो") to -1.5f,
            ),
        )
        val withLm = NepaliSpeechPostProcessor(VoiceTextTestSupport.lexicon, languageModel = model)

        // Without LM, ambiguous non-word धर्य stays untouched.
        assertEquals("उनले धर्य राख्नुपर्छ", fix("उनले धर्य राख्नुपर्छ"))
        // With LM, right context selects धैर्य, and aspiration confusion खार्यक्रम becomes कार्यक्रम.
        val fixed = withLm.process("उनले धर्य राख्नुपर्छ")
        assertEquals("उनले धैर्य राख्नुपर्छ", fixed)
        assertEquals(fixed, withLm.process(fixed))

        val fixedAsp = withLm.process("आजको खार्यक्रम राम्रो भयो")
        assertEquals("आजको कार्यक्रम राम्रो भयो", fixedAsp)
        assertEquals(fixedAsp, withLm.process(fixedAsp))

        // Correct sentences (including common words one sound away from a more common one) stay byte-identical.
        val correct = listOf(
            "मेरो काम राम्रो छ",
            "राम्रो दिन छ",
            "मेरो साथ राम्रो छ",
            "मेरो मन राम्रो छ",
            "पानी राम्रो छ",
            "सुलोचना र किसन आए",
            "म computer मा email पठाउँछु",
            "उनन्तीस जना आए",
        )
        for (sentence in correct) {
            assertEquals(sentence, withLm.process(sentence), "correct sentence changed: $sentence")
        }

        // Personal words stay untouched even with LM active.
        val overlay = UserLexiconOverlay()
        overlay.addWord("धर्य")
        val withPersonal = NepaliSpeechPostProcessor(
            VoiceTextTestSupport.lexicon, overlay = overlay, languageModel = model,
        )
        assertEquals("उनले धर्य राख्नुपर्छ", withPersonal.process("उनले धर्य राख्नुपर्छ"))
    }
}

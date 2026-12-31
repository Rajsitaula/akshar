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

import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Unit tests for [NepaliVoiceContextCorrector]: safety on correct Nepali text (including common
 * words one sound away from a more common one), context-driven repair of misheard non-words,
 * N-best rival resolution, vocabulary/size guards, user words, bounded work, and idempotency.
 */
class NepaliVoiceContextCorrectorTest {

    /**
     * Minimal deterministic bigram language model for tests. [reportedVocabSize] controls the
     * minimum-vocabulary guard independently of the small test vocabulary.
     */
    private class StubLanguageModel(
        words: List<String>,
        private val unigrams: Map<String, Float> = emptyMap(),
        private val bigrams: Map<Pair<String, String>, Float> = emptyMap(),
        private val reportedVocabSize: Int = 60_000,
    ) : NepaliLanguageModel {
        private val vocab = listOf("<unk>") + words.distinct()
        private val ids = vocab.withIndex().associate { (index, w) -> w to index }
        var queries = 0

        override val order: Int = 2
        override val vocabularySize: Int get() = reportedVocabSize
        override val startState: Long = 1L

        override fun wordId(word: CharSequence): Int = ids[word.toString()] ?: NepaliLanguageModel.UNKNOWN

        override fun wordOf(id: Int): String? = if (id in 1 until vocab.size) vocab[id] else null

        override fun nextState(state: Long, wordId: Int): Long =
            if (wordId in 1 until vocab.size) wordId.toLong() + 10L else 0L

        override fun logProb(state: Long, wordId: Int): Float {
            queries++
            if (wordId == NepaliLanguageModel.UNKNOWN) return -14f
            val word = vocab.getOrNull(wordId) ?: return -14f
            val prev = if (state >= 10L) vocab.getOrNull((state - 10L).toInt()) else null
            if (prev != null) {
                bigrams[prev to word]?.let { return it }
            }
            return unigrams[word] ?: -7f
        }

        override fun unknownWordLogProb(state: Long, word: CharSequence): Float {
            queries++
            return -14f
        }

        override fun logProbEnd(state: Long): Float = -3f

        override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> = emptyList()
    }

    private val lexicon: NepaliCoreLexicon = AksharDictionaryLoader.mergeIntoNepaliLexicon(
        NepaliCoreLexicon.default(),
        AksharDictionaryLoader.parseTsv(
            listOf(
                "अभद्रशब्द\t300\t1",
                "धैर्य\t400",
                "धार्य\t300",
                "दुर्लभनाम\t40",
            ).joinToString("\n") + "\n",
        ),
    )

    @Test
    fun `a rival that merges two words never loses the known second word`() {
        val model = StubLanguageModel(
            words = listOf("उनले", "धैर्य", "छ"),
            bigrams = mapOf(("उनले" to "धैर्य") to -1f, ("धैर्य" to "छ") to -1f),
        )
        val rival = NepaliVoiceContextCorrector.Rival(listOf("उनले", "धैर्य"), 0.1)
        val repaired = NepaliVoiceContextCorrector.repairText("उनले धर्य छ", "", lexicon, model, listOf(rival))
        assertEquals("उनले धैर्य छ", repaired)
    }

    @Test
    fun `off when language model is null or too small`() {
        val smallModel = StubLanguageModel(
            words = listOf("आज", "धैर्य", "राख", "मेरो", "किताब"),
            bigrams = mapOf(("आज" to "धैर्य") to -1f, ("धैर्य" to "राख") to -1f),
            reportedVocabSize = 4_761,
        )
        val input = "आज धर्य राख"
        assertEquals(input, NepaliVoiceContextCorrector.repairText(input, "", lexicon, null))
        assertEquals(input, NepaliVoiceContextCorrector.repairText(input, "", lexicon, smallModel))
        assertEquals(0, smallModel.queries)
    }

    @Test
    fun `correct sentences stay byte-identical including words one sound away from a more common one`() {
        // Make every more-common neighbour overwhelmingly likely in the LM, and also pass them as
        // zero-gap rivals. Every input word is valid and must remain byte-identical.
        val model = StubLanguageModel(
            words = listOf(
                "मेरो", "बाल", "पाल", "दिन", "तीन", "काम", "नाम", "मन", "धन", "साथ", "हात",
                "घर", "भर", "पानी", "पनि", "चिया", "दिया", "बजार", "हजार", "राम्रो", "छ",
                "ठूलो", "ठुलो", "मीठो", "मिठो", "फल", "बल",
            ),
            unigrams = mapOf(
                "पाल" to -1f, "तीन" to -1f, "नाम" to -1f, "धन" to -1f, "हात" to -1f,
                "भर" to -1f, "पनि" to -1f, "दिया" to -1f, "हजार" to -1f, "बल" to -1f,
                "बाल" to -11f, "दिन" to -11f, "काम" to -11f, "मन" to -11f, "साथ" to -11f,
                "घर" to -11f, "पानी" to -11f, "चिया" to -11f, "बजार" to -11f, "फल" to -11f,
            ),
            bigrams = mapOf(
                ("मेरो" to "नाम") to -0.5f,
                ("नाम" to "राम्रो") to -0.5f,
                ("राम्रो" to "तीन") to -0.5f,
                ("मेरो" to "धन") to -0.5f,
                ("मेरो" to "हात") to -0.5f,
            ),
        )
        val sentences = listOf(
            "मेरो काम राम्रो छ",
            "राम्रो दिन छ",
            "मेरो मन राम्रो छ",
            "मेरो साथ राम्रो छ",
            "मेरो घर राम्रो छ",
            "चिया पानी राम्रो छ",
            "बजार राम्रो छ",
            "ठूलो फल मीठो छ",
            "ठुलो फल मिठो छ",
            "मेरो बाल राम्रो छ",
        )
        for (sentence in sentences) {
            val rivals = listOf(
                NepaliVoiceContextCorrector.Rival(listOf("मेरो", "नाम", "राम्रो", "छ"), scoreGap = 0.0),
                NepaliVoiceContextCorrector.Rival(listOf("राम्रो", "तीन", "छ"), scoreGap = 0.0),
                NepaliVoiceContextCorrector.Rival(listOf("मेरो", "धन", "राम्रो", "छ"), scoreGap = 0.0),
                NepaliVoiceContextCorrector.Rival(listOf("मेरो", "हात", "राम्रो", "छ"), scoreGap = 0.0),
            )
            assertEquals(
                sentence,
                NepaliVoiceContextCorrector.repairText(sentence, "", lexicon, model, rivals),
                "correct sentence must never change: $sentence",
            )
        }
    }

    @Test
    fun `names rare words English numbers and user words stay untouched`() {
        val model = StubLanguageModel(
            words = listOf("मेरो", "अस्पताल", "नेपाल", "जाने", "छ", "नयाँ", "जिलिङ"),
            unigrams = mapOf("अस्पताल" to -1f, "नेपाल" to -1f, "जिलिङ" to -9f),
        )
        val overlay = UserLexiconOverlay()
        overlay.addWord("अस्पतल")

        // Personal word stays untouched even though अस्पताल is one edit away and high probability.
        assertEquals(
            "मेरो अस्पतल जाने छ",
            NepaliVoiceContextCorrector.repairText("मेरो अस्पतल जाने छ", "", lexicon, model, overlay = overlay),
        )
        // Word already in LM vocabulary (even if absent from lexicon) stays untouched.
        assertEquals(
            "नयाँ जिलिङ छ",
            NepaliVoiceContextCorrector.repairText("नयाँ जिलिङ छ", "", lexicon, model),
        )
        // English, digits and Nepali numbers stay untouched.
        for (s in listOf("म computer चलाउँछु", "मेरो फोन ९८४१२३४५६७ हो", "उनन्तीस जना आए")) {
            assertEquals(s, NepaliVoiceContextCorrector.repairText(s, "", lexicon, model))
        }
        // Rare lexicon word stays untouched.
        assertEquals(
            "नयाँ दुर्लभनाम छ",
            NepaliVoiceContextCorrector.repairText("नयाँ दुर्लभनाम छ", "", lexicon, model),
        )
    }

    @Test
    fun `misheard non-word with multiple candidates is disambiguated by left and right context`() {
        // धर्य is a non-word with two near-sound neighbours: धैर्य and धार्य.
        // Left context alone (`उनले`) does not decide; right context (`राख्नुपर्छ`) picks धैर्य.
        val model = StubLanguageModel(
            words = listOf("उनले", "धैर्य", "धार्य", "राख्नुपर्छ", "गर्नुपर्छ"),
            unigrams = mapOf("धैर्य" to -6f, "धार्य" to -6f),
            bigrams = mapOf(
                ("धैर्य" to "राख्नुपर्छ") to -1.2f,
                ("धार्य" to "राख्नुपर्छ") to -7.5f,
            ),
        )
        val fixed = NepaliVoiceContextCorrector.repairText("उनले धर्य राख्नुपर्छ", "", lexicon, model)
        assertEquals("उनले धैर्य राख्नुपर्छ", fixed)
        // Processing twice changes nothing.
        assertEquals(fixed, NepaliVoiceContextCorrector.repairText(fixed, "", lexicon, model))
    }

    @Test
    fun `ambiguous non-word without clear margin stays unchanged`() {
        val model = StubLanguageModel(
            words = listOf("उनले", "धैर्य", "धार्य", "गरे"),
            unigrams = mapOf("धैर्य" to -5.0f, "धार्य" to -5.3f),
        )
        val input = "उनले धर्य गरे"
        assertEquals(input, NepaliVoiceContextCorrector.repairText(input, "", lexicon, model))
    }

    @Test
    fun `aspiration and vowel confusion repairs four-letter non-word but not three-letter one`() {
        val model = StubLanguageModel(
            words = listOf("आजको", "कार्यक्रम", "राम्रो", "छ", "नेपाल"),
            unigrams = mapOf("कार्यक्रम" to -3f, "नेपाल" to -2f),
            bigrams = mapOf(
                ("आजको" to "कार्यक्रम") to -1.5f,
                ("कार्यक्रम" to "राम्रो") to -1.5f,
                ("आजको" to "नेपाल") to -1.5f,
                ("नेपाल" to "राम्रो") to -1.5f,
            ),
        )
        // `खार्‍यक्रम` -> `कार्यक्रम` via 1 aspiration confusion (4+ base letters: क, र, य, क, र, म).
        val fixed = NepaliVoiceContextCorrector.repairText("आजको खार्यक्रम राम्रो छ", "", lexicon, model)
        assertEquals("आजको कार्यक्रम राम्रो छ", fixed)
        assertEquals(fixed, NepaliVoiceContextCorrector.repairText(fixed, "", lexicon, model))

        // 3 base letters (`नेफाल` -> `नेपाल`): below minExtraConfusionLetters (4), stays unchanged.
        assertEquals(
            "आजको नेफाल राम्रो छ",
            NepaliVoiceContextCorrector.repairText("आजको नेफाल राम्रो छ", "", lexicon, model),
        )
    }

    @Test
    fun `close n-best rival repairs non-word while distant rival is ignored`() {
        val model = StubLanguageModel(
            words = listOf("बिरामीलाई", "अस्पताल", "लगियो"),
            unigrams = mapOf("अस्पताल" to -4f),
            bigrams = mapOf(
                ("बिरामीलाई" to "अस्पताल") to -1.5f,
                ("अस्पताल" to "लगियो") to -1.5f,
            ),
        )
        // Two edits away from अस्पताल so confusion edits alone cannot reach it; close rival can.
        val input = "बिरामीलाई असपखल लगियो"
        val closeRival = listOf(
            NepaliVoiceContextCorrector.Rival(listOf("बिरामीलाई", "अस्पताल", "लगियो"), scoreGap = 0.6),
        )
        val fixed = NepaliVoiceContextCorrector.repairText(input, "", lexicon, model, closeRival)
        assertEquals("बिरामीलाई अस्पताल लगियो", fixed)
        assertEquals(fixed, NepaliVoiceContextCorrector.repairText(fixed, "", lexicon, model, closeRival))

        val distantRival = listOf(
            NepaliVoiceContextCorrector.Rival(listOf("बिरामीलाई", "अस्पताल", "लगियो"), scoreGap = 2.5),
        )
        assertEquals(input, NepaliVoiceContextCorrector.repairText(input, "", lexicon, model, distantRival))
    }

    @Test
    fun `close multi-word rival splits merged non-word`() {
        val model = StubLanguageModel(
            words = listOf("यो", "राम्रो", "दिन", "हो"),
            bigrams = mapOf(("यो" to "राम्रो") to -1.5f, ("राम्रो" to "दिन") to -1.2f, ("दिन" to "हो") to -1.5f),
        )
        val input = "यो राम्रदिन हो"
        val splitRival = listOf(
            NepaliVoiceContextCorrector.Rival(listOf("यो", "राम्रो", "दिन", "हो"), scoreGap = 0.5),
        )
        val fixed = NepaliVoiceContextCorrector.repairText(input, "", lexicon, model, splitRival)
        assertEquals("यो राम्रो दिन हो", fixed)
        assertEquals(fixed, NepaliVoiceContextCorrector.repairText(fixed, "", lexicon, model, splitRival))
    }

    @Test
    fun `offensive and blocked words are respected`() {
        val model = StubLanguageModel(
            words = listOf("यो", "अभद्रशब्द", "अस्पताल", "हो"),
            unigrams = mapOf("अभद्रशब्द" to -1f, "अस्पताल" to -1f),
            bigrams = mapOf(("यो" to "अभद्रशब्द") to -1f, ("अभद्रशब्द" to "हो") to -1f),
        )
        val offensiveInput = "यो अभद्रशबद हो"
        assertEquals(
            offensiveInput,
            NepaliVoiceContextCorrector.repairText(offensiveInput, "", lexicon, model, allowOffensive = false),
        )
        assertEquals(
            "यो अभद्रशब्द हो",
            NepaliVoiceContextCorrector.repairText(offensiveInput, "", lexicon, model, allowOffensive = true),
        )

        val overlay = UserLexiconOverlay()
        overlay.blockWord("अस्पताल")
        assertEquals(
            "यो अस्पतल हो",
            NepaliVoiceContextCorrector.repairText("यो अस्पतल हो", "", lexicon, model, overlay = overlay),
        )
    }

    @Test
    fun `repair budget bounds work per segment`() {
        val model = StubLanguageModel(
            words = listOf("अस्पताल"),
            unigrams = mapOf("अस्पताल" to -2f),
        )
        val words = MutableList(12) { "अस्पतल" }
        val config = NepaliVoiceContextCorrector.Config(maxRepairsPerSegment = 3)
        val changed = NepaliVoiceContextCorrector.repairSegment(words, emptyList(), lexicon, model, config = config)
        assertTrue(changed)
        assertEquals(3, words.count { it == "अस्पताल" })
        assertEquals(9, words.count { it == "अस्पतल" })
    }

    @Test
    fun `adjacent non-words converge in a single call so processing twice changes nothing`() {
        // Without right context `अस्पताल`, `धर्य` is tied between `धैर्य` and `धार्य`; once the
        // right neighbour `अस्पतल` repairs to `अस्पताल`, the second convergence pass resolves
        // `धर्य` -> `धैर्य` in the same call, making a second call a strict no-op.
        val model = StubLanguageModel(
            words = listOf("धैर्य", "धार्य", "अस्पताल", "छ"),
            unigrams = mapOf("धैर्य" to -4f, "धार्य" to -4f, "अस्पताल" to -3f, "छ" to -2f),
            bigrams = mapOf(
                ("धैर्य" to "अस्पताल") to -1.0f,
                ("धार्य" to "अस्पताल") to -6.0f,
                ("अस्पताल" to "छ") to -1.5f,
            ),
        )
        val once = NepaliVoiceContextCorrector.repairText("धर्य अस्पतल छ", "", lexicon, model)
        assertEquals("धैर्य अस्पताल छ", once)
        val twice = NepaliVoiceContextCorrector.repairText(once, "", lexicon, model)
        assertEquals(once, twice)
    }

    @Test
    fun `empty segment returns false without querying model`() {
        val model = StubLanguageModel(words = listOf("घर"))
        val words = ArrayList<String>()
        assertFalse(NepaliVoiceContextCorrector.repairSegment(words, emptyList(), lexicon, model))
        assertEquals(0, model.queries)
    }
}

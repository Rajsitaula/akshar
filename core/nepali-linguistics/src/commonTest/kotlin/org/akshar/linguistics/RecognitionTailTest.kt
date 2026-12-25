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

import org.akshar.linguistics.TieredTestLexicons.row
import org.akshar.linguistics.morph.NepaliMorphology
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The recognition tail of the binary lexicon: words that are known and never offered. The words
 * are invented letter strings, so no rule of the engine and no real entry decides a case.
 */
class RecognitionTailTest {
    private companion object {
        const val OFFERED = "किमालूड"
        const val TAIL_ONLY = "गोसानेप"
        const val TAIL_NEIGHBOUR = "गोसानेपट"
        const val IN_BOTH = "फडमालीक"
        const val ABSENT = "झुपालेङ"

        fun roman(word: String): String = RomanizedNepaliTransliterator.romanizeDevanagari(word)

        val rows = listOf(row(OFFERED, LexiconTier.COMMON, 500), row(IN_BOTH, LexiconTier.COMMON, 450))

        /** Forty filler words on both sides of the probes, so that the tail has several blocks. */
        val filler = (0 until 40).map { "गोसा" + ('क' + it) + "म" } + (0 until 40).map { "टठ" + ('क' + it) + "ल" }

        fun image(): ByteArray = AksharBinaryLexicon.withRecognitionTail(
            AksharBinaryLexicon.encode(rows),
            filler + listOf(TAIL_ONLY, TAIL_NEIGHBOUR, IN_BOTH),
        )

        fun lexicon(): NepaliCoreLexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            image(),
            NepaliCoreLexicon(emptyList(), emptyList(), emptyList(), null, LexiconEligibilityConfig.DEFAULT),
        )
    }

    @Test
    fun aTailWordIsFoundAndAWordWithARecordIsNotRepeatedInTheTail() {
        val binary = AksharBinaryLexicon.fromBytes(image())
        assertEquals(2, binary.wordCount)
        assertEquals(filler.size + 2, binary.recognitionTailCount)
        for (word in filler + listOf(TAIL_ONLY, TAIL_NEIGHBOUR)) assertTrue(binary.inRecognitionTail(word), word)
        assertFalse(binary.inRecognitionTail(IN_BOTH))
        assertFalse(binary.inRecognitionTail(ABSENT))
        assertFalse(binary.inRecognitionTail(TAIL_ONLY.dropLast(1)))
        assertTrue(TAIL_ONLY in binary)
        assertTrue(binary.wordId(TAIL_ONLY) < 0)
        assertEquals(AksharBinaryLexicon.RECOGNITION_TAIL_FLAGS, binary.flagsOf(TAIL_ONLY))
        assertEquals(LexiconTier.COMMON, LexiconTier.ofFlags(binary.flagsOf(IN_BOTH)))
    }

    @Test
    fun aFileWithoutATailReadsAsBeforeAndABrokenTailIsRefused() {
        val plain = AksharBinaryLexicon.encode(rows)
        assertEquals(0, AksharBinaryLexicon.fromBytes(plain).recognitionTailCount)
        assertTrue(AksharBinaryLexicon.withRecognitionTail(plain, listOf(OFFERED)).contentEquals(plain))
        val broken = image()
        broken[broken.size - 1] = (broken[broken.size - 1] + 1).toByte()
        assertTrue(runCatching { AksharBinaryLexicon.fromBytes(broken) }.isFailure)
    }

    @Test
    fun aTailWordIsRecognizedAndLeftAloneAndNoFeatureOffersIt() {
        val lexicon = lexicon()
        assertEquals(2, lexicon.size)
        assertEquals(filler.size + 2, lexicon.recognitionOnlySize)
        assertTrue(lexicon.isRecognitionOnly(TAIL_ONLY))
        assertFalse(lexicon.isRecognitionOnly(IN_BOTH))
        assertFalse(lexicon.isRecognitionOnly(ABSENT))

        val entry = assertNotNull(lexicon.entry(TAIL_ONLY))
        assertEquals(LexiconTier.UNVERIFIED, LexiconTier.ofFlags(entry.flags))
        assertNull(lexicon.entry(ABSENT))
        val recognition = NepaliMorphology.recognise(TAIL_ONLY, lexicon)
        assertTrue(recognition.isListed)
        assertTrue(recognition.isKnown())
        for (feature in listOf(
            LexiconFeature.NEXT_WORD_PREDICTION,
            LexiconFeature.WORD_COMPLETION,
            LexiconFeature.GLIDE_TYPING,
            LexiconFeature.AUTOCORRECTION,
        )) {
            assertEquals(CandidateUse.NEVER, recognition.eligibility(feature)?.use, feature.name)
        }

        val autocorrect = NepaliAutocorrectEngine(lexicon = lexicon)
        assertTrue(autocorrect.isValidWord(TAIL_ONLY))
        assertFalse(autocorrect.isValidWord(ABSENT))
        // One letter away from a tail word: the tail word is not a correction.
        assertTrue(autocorrect.corrections(TAIL_ONLY.dropLast(1) + "ब").none { it.word == TAIL_ONLY })

        assertTrue(lexicon.wordsWithPrefix(TAIL_ONLY.take(3), 50).none { it.word == TAIL_ONLY })
        assertTrue(lexicon.swipeEntries(1000).none { it.word == TAIL_ONLY || it.word == TAIL_NEIGHBOUR })
        val completions = NepaliWordPredictor(lexicon = lexicon).predictCompletions(TAIL_ONLY.take(3))
        assertTrue(completions.none { it.text == TAIL_ONLY })
        val typed = RomanizedNepaliTransliterator(lexicon = lexicon).transliterate(roman(OFFERED), maxCandidates = 5)
        assertEquals(OFFERED, typed.first().text)
    }

    @Test
    fun aTailWordIsTheRootOfNoFormUnlessTheConfigurationSaysSo() {
        val lexicon = lexicon()
        val formOfOffered = OFFERED + "हरूको"
        val formOfTail = TAIL_ONLY + "हरूको"
        assertFalse(lexicon.eligibility.recognitionTailRoots)
        assertTrue(NepaliMorphology.isRecognised(formOfOffered, lexicon))
        assertTrue(NepaliMorphology.isRecognised(TAIL_ONLY, lexicon))
        assertFalse(NepaliMorphology.isRecognised(formOfTail, lexicon))
        assertFalse(NepaliAutocorrectEngine(lexicon = lexicon).isValidWord(formOfTail))
        assertNull(NepaliMorphologyEngine.decomposeDevanagari(formOfTail, lexicon))

        val withRoots = lexicon.withEligibility(lexicon.eligibility.copy(recognitionTailRoots = true))
        assertTrue(NepaliMorphology.isRecognised(formOfOffered, withRoots))
        assertTrue(NepaliMorphology.isRecognised(formOfTail, withRoots))
        // Known, and still offered by no feature: a form of an unverified root is unverified.
        val recognition = NepaliMorphology.recognise(formOfTail, withRoots)
        assertEquals(CandidateUse.NEVER, recognition.eligibility(LexiconFeature.WORD_COMPLETION)?.use)
    }
}

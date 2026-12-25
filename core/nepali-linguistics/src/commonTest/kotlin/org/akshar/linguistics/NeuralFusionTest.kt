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

/** [HybridTransliterationCoordinator.fuseWithNeural]: the provisional merge of a neural beam into a row. */
class NeuralFusionTest {
    private val lexicon = NepaliCoreLexicon.default()
    private val english = EnglishWordEngine.builtIn()
    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = english,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    /** No engine: the caller computes the beam, the coordinator only merges. */
    private val coordinator = HybridTransliterationCoordinator(
        lexicon = lexicon,
        englishEngine = english,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    private fun stage1(word: String) = transliterator.transliterate(word, maxCandidates = 5)

    @Test
    fun aSpellingTheLexiconDoesNotListSurvivesAndLeads() {
        val unlisted = "सगरमाथाक्षेत्रवासी"
        assertEquals(null, lexicon.entry(unlisted), "the test needs a word the lexicon does not list")
        val first = stage1("sagarmathaksetrabasi")
        val row = coordinator.fuseWithNeural("sagarmathaksetrabasi", first, listOf(unlisted to -0.3))
        assertEquals(unlisted, row.first().text)
        assertTrue(row.first().isAutoCommit)
        assertTrue(row.any { it.isVerbatim && it.text == "sagarmathaksetrabasi" }, "the typed letters stay offered")
    }

    @Test
    fun aVeryUnlikelySpellingIsStillOffered() {
        val weak = "मुस्ताङबासी"
        val row = coordinator.fuseWithNeural("mustangbasi", stage1("mustangbasi"), listOf(weak to -9.0))
        assertTrue(row.any { it.text == weak }, "a low log-probability removes nothing: $row")
    }

    @Test
    fun theSpellingIsKeptAsTheModelWroteIt() {
        // With the snap of the two-stage path this spelling would be rewritten to the lexicon's own.
        val written = "नमस्ति"
        val row = coordinator.fuseWithNeural("namasti", stage1("namasti"), listOf(written to -0.2))
        assertTrue(row.any { it.text == written }, "$row")
    }

    @Test
    fun aListedWordIsRaisedAboveAnUnlistedOneOfTheSameProbability() {
        val row = coordinator.fuseWithNeural(
            "kathmandau",
            emptyList(),
            listOf("काठमान्दौ" to -0.7, "काठमाडौं" to -0.7),
            maxCandidates = 5,
        )
        assertEquals("काठमाडौं", row.first().text, "lexicon membership raises a spelling: $row")
    }

    @Test
    fun englishKeptByTheFirstStageStaysFirst() {
        val first = stage1("meeting")
        assertTrue(first.first().isVerbatim)
        val row = coordinator.fuseWithNeural("meeting", first, listOf("मिटिङ" to -0.1))
        assertEquals("meeting", row.first().text)
        assertTrue(row.first().isVerbatim)
        assertTrue(row.any { it.text == "मिटिङ" })
        assertFalse(row.any { it.isAutoCommit && !it.isVerbatim }, "no Devanagari auto-commit over kept English")
    }

    @Test
    fun aWordTheUserBlockedIsNotBroughtBack() {
        val overlay = UserLexiconOverlay()
        overlay.blockWord("मुस्ताङबासी")
        val row = coordinator.fuseWithNeural(
            "mustangbasi",
            stage1("mustangbasi"),
            listOf("मुस्ताङबासी" to -0.2, "मुस्ताङवासी" to -0.9),
            overlay = overlay,
        )
        assertFalse(row.any { it.text == "मुस्ताङबासी" })
        assertTrue(row.any { it.text == "मुस्ताङवासी" })
    }

    @Test
    fun anEmptyBeamOrABlankWordChangesNothing() {
        val first = stage1("namaste")
        assertSame(first, coordinator.fuseWithNeural("namaste", first, emptyList()))
        assertSame(first, coordinator.fuseWithNeural("  ", first, listOf("नमस्ते" to -0.1)))
    }

    @Test
    fun theRowIsNoLongerThanAsked() {
        val beam = listOf("कखग" to -0.1, "कखघ" to -0.5, "कखङ" to -0.9, "कखच" to -1.2, "कखछ" to -1.5)
        val row = coordinator.fuseWithNeural("kakhaga", stage1("kakhaga"), beam, maxCandidates = 4)
        assertEquals(4, row.size)
        assertEquals(1, row.count { it.isVerbatim })
        assertEquals(row.map { it.text }.distinct(), row.map { it.text })
    }

    @Test
    fun theModelIsAskedAboutTheLowercaseWordWithoutElongation() {
        assertEquals("namaste", coordinator.neuralQueryFor("  Namaste "))
        assertEquals(
            NikitInspiredEnhancements.normalizeElongation("khoiii"),
            coordinator.neuralQueryFor("Khoiii"),
        )
    }
}

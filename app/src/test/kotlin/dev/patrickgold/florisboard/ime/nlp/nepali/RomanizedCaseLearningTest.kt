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

package dev.patrickgold.florisboard.ime.nlp.nepali

import dev.patrickgold.florisboard.ime.nlp.WordSuggestionCandidate
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The keyboard remembers one choice for a Roman word, however its letters were capitalised. */
class RomanizedCaseLearningTest {

    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = NepaliCoreLexicon.default(),
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    private fun candidate(typed: String, text: String) = WordSuggestionCandidate(
        text = text,
        confidence = 0.9,
        isEligibleForAutoCommit = false,
        isEligibleForUserRemoval = true,
        rawTypedText = typed,
    )

    private fun accept(overlay: UserLexiconOverlay, typed: String, text: String) =
        NepaliRomanizedProvider.recordRomanizedPreferenceForAccepted(
            candidate = candidate(typed, text),
            accepted = text,
            isAutoCommitted = false,
            overlay = overlay,
            transliterator = transliterator,
            epochDay = 20_000L,
        )

    @Test
    fun `case variants of a known word share one preference and one rejection`() {
        val overlay = UserLexiconOverlay()
        val variants = listOf("kathmandu", "Kathmandu", "KATHMANDU", "kathManDu")
        variants.forEach { accept(overlay, it, "काठमाडौँ") }
        assertEquals(variants.size, overlay.romanizedPreferences("kathmandu").single().acceptCount)

        for (typed in variants) {
            NepaliRomanizedProvider.recordRejectionForReverted(
                candidate = candidate(typed, "काठमाडौँ"),
                overlay = overlay,
                epochDay = 20_001L,
                transliterator = transliterator,
            )
        }
        assertEquals(variants.size, overlay.rejectionCount("kathmandu", "काठमाडौँ"))
    }

    @Test
    fun `mixed case letters that are no known word are not learned`() {
        val overlay = UserLexiconOverlay()
        for (typed in listOf("qXzWvKp", "getText")) {
            accept(overlay, typed, "काठमाडौँ")
            assertTrue(overlay.romanizedPreferences(typed).isEmpty(), typed)
        }
    }
}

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

package dev.patrickgold.florisboard.ime.voice.shrota

import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DictionaryRow
import org.akshar.linguistics.LexiconEligibilityConfig
import org.akshar.linguistics.LexiconTier
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The voice bridge answers through the lexicon's eligibility policy. The lexicons are synthetic. */
class ShrotaCoreLexiconTest {
    private companion object {
        // Invented letter strings, not vocabulary.
        const val WORD = "किमालूड"
        const val UNLISTED = "झुपालेङ"
    }

    private fun lexiconOf(tier: LexiconTier, low: Int = 0): NepaliCoreLexicon =
        AksharDictionaryLoader.mergeIntoNepaliLexicon(
            NepaliCoreLexicon.fromText(""),
            listOf(DictionaryRow(WORD, 500, LexiconTier.withTier(low, tier))),
        )

    private val share = LexiconEligibilityConfig.DEFAULT.voicePenalizedBonus.toFloat()

    @Test
    fun `an ordinary word gets the full bonus, a penalized one a share and an unfavoured one none`() {
        assertTrue(share > 0f && share < 1f)
        for (tier in LexiconTier.entries) {
            val expected = when (tier) {
                LexiconTier.UNCLASSIFIED, LexiconTier.COMMON, LexiconTier.INFLECTED, LexiconTier.PROPER_NOUN,
                LexiconTier.BOUND_MARKER -> 1f
                LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.UNVERIFIED -> share
                LexiconTier.FRAGMENT, LexiconTier.MISSPELLING -> 0f
            }
            val lexicon = lexiconOf(tier)
            val bridge = ShrotaCoreLexicon { lexicon }
            assertEquals(expected, bridge.bonusShare(WORD), "$tier")
            assertEquals(expected > 0f, bridge.contains(WORD), "$tier")
        }
    }

    @Test
    fun `a file written before tiers reads extended vocabulary as penalized`() {
        val lexicon = lexiconOf(LexiconTier.UNCLASSIFIED, DictionaryRow.FLAG_EXTENDED_VOCABULARY)
        assertEquals(share, ShrotaCoreLexicon { lexicon }.bonusShare(WORD))
    }

    @Test
    fun `an offensive word gets no bonus unless the user allows such suggestions`() {
        val lexicon = lexiconOf(LexiconTier.COMMON, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE)
        val byDefault = ShrotaCoreLexicon { lexicon }
        assertEquals(0f, byDefault.bonusShare(WORD))
        assertFalse(byDefault.contains(WORD))
        var allowed = true
        val bySetting = ShrotaCoreLexicon(allowOffensive = { allowed }) { lexicon }
        assertEquals(1f, bySetting.bonusShare(WORD))
        // The setting is read on every call.
        allowed = false
        assertEquals(0f, bySetting.bonusShare(WORD))
    }

    @Test
    fun `a word the user taught is an ordinary known word whatever its tier`() {
        val overlay = UserLexiconOverlay()
        overlay.addWord(WORD)
        overlay.addWord(UNLISTED)
        for (tier in listOf(LexiconTier.RARE, LexiconTier.UNVERIFIED, LexiconTier.FRAGMENT, LexiconTier.MISSPELLING)) {
            val lexicon = lexiconOf(tier)
            val bridge = ShrotaCoreLexicon(overlay = { overlay }) { lexicon }
            assertEquals(1f, bridge.bonusShare(WORD), "$tier")
            assertEquals(1f, bridge.bonusShare(UNLISTED), "$tier")
            assertEquals(0f, ShrotaCoreLexicon { lexicon }.bonusShare(UNLISTED), "$tier")
        }
    }

    @Test
    fun `the share and the switch come from the lexicon configuration`() {
        val quarter = LexiconEligibilityConfig.DEFAULT.copy(voicePenalizedBonus = 0.25)
        val rare = lexiconOf(LexiconTier.RARE).withEligibility(quarter)
        assertEquals(0.25f, ShrotaCoreLexicon { rare }.bonusShare(WORD))
        // Without tier eligibility every listed word is known, as before tiers.
        val off = lexiconOf(LexiconTier.MISSPELLING).withEligibility(LexiconEligibilityConfig.TIERS_OFF)
        assertEquals(1f, ShrotaCoreLexicon { off }.bonusShare(WORD))
    }

    @Test
    fun `an unlisted word is put to the strict morphology question unless the lenient check is asked for`() {
        val lexicon = NepaliCoreLexicon.default()
        val strict = ShrotaCoreLexicon { lexicon }
        val lenient = ShrotaCoreLexicon(strictMorphology = false) { lexicon }
        var asked = 0
        for (word in listOf("नेपालको", "नेपालहरूलाई", "नेपालकोको", "नेपालहरुमा", "नपलक")) {
            if (lexicon.entry(word) != null) continue
            asked++
            assertEquals(NepaliMorphology.isRecognised(word, lexicon, null), strict.contains(word), word)
            assertEquals(NepaliMorphologyEngine.isValidInflectedDevanagari(word, lexicon), lenient.contains(word), word)
        }
        assertTrue(asked >= 3)
    }

    @Test
    fun `a regular inflection of a listed word is known and an unknown string is not`() {
        val bridge = ShrotaCoreLexicon { NepaliCoreLexicon.default() }
        assertEquals(1f, bridge.bonusShare("नेपाल"))
        assertEquals(1f, bridge.bonusShare("नेपालको"))
        assertEquals(0f, bridge.bonusShare("नपलक"))
        assertEquals(0f, bridge.bonusShare(""))
    }
}

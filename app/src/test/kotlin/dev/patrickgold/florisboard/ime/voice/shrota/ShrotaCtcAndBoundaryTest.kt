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

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ShrotaCtcAndBoundaryTest {
    private val tokenizer = ShrotaTokenizer(listOf("<blank>", "<unk>", "\u2581", "\u2581क", "म", "ल", "\u2581छ"))

    /** Builds log-probs whose best path is [path], one token id per frame. */
    private fun logProbs(vararg path: Int): ShrotaLogProbs {
        val vocab = tokenizer.size
        val data = FloatArray(path.size * vocab) { -10f }
        for ((t, id) in path.withIndex()) data[t * vocab + id] = -0.1f
        return ShrotaLogProbs(data, path.size, vocab)
    }

    @Test
    fun `greedy decoding collapses repeats and drops blanks`() {
        assertContentEquals(intArrayOf(3, 4, 5), tokenizer.greedyIds(logProbs(0, 3, 3, 0, 4, 4, 4, 5, 0, 0)))
    }

    @Test
    fun `a blank between identical tokens keeps both`() {
        assertContentEquals(intArrayOf(4, 4), tokenizer.greedyIds(logProbs(4, 0, 4)))
    }

    @Test
    fun `word start markers become single spaces`() {
        assertEquals("कमल छ", tokenizer.greedyText(logProbs(3, 4, 5, 0, 2, 2, 0, 6)))
    }

    @Test
    fun `empty and all-blank input decode to empty text`() {
        assertEquals("", tokenizer.greedyText(logProbs()))
        assertEquals("", tokenizer.greedyText(logProbs(0, 0, 0)))
    }

    @Test
    fun `a model with a different vocabulary size is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            tokenizer.greedyIds(ShrotaLogProbs(FloatArray(8), 2, 4))
        }
    }

    @Test
    fun `tokenizer json is parsed`() {
        val parsed = ShrotaTokenizer.fromJson("{\"pieces\": [\"<blank>\", \"<unk>\", \"\u2581\", \"\u2581क\"]}")
        assertEquals(4, parsed.size)
        assertEquals("क", parsed.textOf(intArrayOf(3)))
    }

    private val rules = ShrotaBoundaryRules.fromJson(
        """
        {
          "schema_version": "boundary-rules.v1",
          "postpositions_attach": ["को", "मा", "ले", "लाई"],
          "no_attach_prev": ["र", "पनि"],
          "aux_bare_chha_stems": ["गरेको"],
          "keep_merged_aux": ["गर्नुपर्नेछ"],
          "keep_split_postposition_pairs": ["आखिर को"],
          "merge_pairs": ["अधि कार"]
        }
        """.trimIndent(),
    )

    @Test
    fun `standalone postpositions attach to the previous Devanagari word`() {
        assertEquals("घरमा छ", rules.apply("घर मा छ"))
        assertEquals("नेपालको राजधानी", rules.apply("नेपाल को राजधानी"))
    }

    @Test
    fun `postpositions do not attach after excluded words, short words, or non-Devanagari words`() {
        assertEquals("पनि को", rules.apply("पनि को"))
        assertEquals("म को", rules.apply("म को"))
        assertEquals("abc मा", rules.apply("abc मा"))
        assertEquals("आखिर को", rules.apply("आखिर को"))
    }

    @Test
    fun `merged auxiliaries are split unless explicitly kept`() {
        assertEquals("गरेको छ", rules.apply("गरेकोछ"))
        assertEquals("जानु पर्ने छ", rules.apply("जानुपर्नेछ"))
        assertEquals("खानु पर्ने", rules.apply("खानुपर्ने"))
        assertEquals("गर्नुपर्नेछ", rules.apply("गर्नुपर्नेछ"))
    }

    @Test
    fun `high confidence compounds are merged`() {
        assertEquals("अधिकार", rules.apply("अधि कार"))
    }

    @Test
    fun `only spaces ever change`() {
        val input = "नेपाल को घर मा गरेकोछ र अधि कार पनि"
        assertEquals(input.replace(" ", ""), rules.apply(input).replace(" ", ""))
    }

    @Test
    fun `empty rules and blank text are passed through`() {
        assertEquals("घर मा छ", ShrotaBoundaryRules.NONE.apply("  घर   मा छ "))
        assertEquals("", rules.apply("   "))
    }
}

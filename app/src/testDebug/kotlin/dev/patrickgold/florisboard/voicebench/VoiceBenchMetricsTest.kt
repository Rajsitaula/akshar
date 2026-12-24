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

package dev.patrickgold.florisboard.voicebench

import dev.patrickgold.florisboard.voicebench.VoiceBenchNormalizer.Profile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceBenchMetricsTest {
    private class Case(val ref: String, val hyp: String, val sub: Int, val ins: Int, val del: Int)

    /** The hand-computed cases of `benchmarks/voice/tools/test_voice_metrics.py`. */
    private val cases = listOf(
        Case("म घर जान्छु", "म घर जान्छु", 0, 0, 0),
        Case("म घर जान्छु", "म घर जान्छ", 1, 0, 0),
        Case("म घर जान्छु", "घर जान्छु", 0, 0, 1),
        Case("म घर जान्छु", "म घर घर जान्छु", 0, 1, 0),
        Case("म घर जान्छु", "", 0, 0, 3),
        Case("धन्यवाद", "धन्य वाद", 1, 1, 0),
        Case("सबैजना सँगै जाऔँला", "सबैजनासँगै जाऔँला", 1, 0, 1),
        Case("आज मौसम राम्रो छ", "आज मोसम राम्रो थियो", 2, 0, 0),
        Case("तिमी कहाँ छौ", "तिमी कहा छौ नि", 1, 1, 0),
        Case("हामी पोखरा जान्छौँ", "पोखरा जान्छौँ अब", 0, 1, 1),
        Case("नेपाल सुन्दर देश हो", "नेपाली सुन्दर देस", 2, 0, 1),
        Case("क ख ग घ", "घ ग ख क", 4, 0, 0),
        Case("मलाई पानी देऊ", "पानी", 0, 0, 2),
        Case("ढोका बन्द गर", "अब ढोका बन्द गर है", 0, 2, 0),
    )

    private fun split(text: String) = text.split(" ").filter { it.isNotEmpty() }

    @Test
    fun `hand computed cases of the scorer`() {
        for (case in cases) {
            val ref = split(case.ref)
            val counts = VoiceBenchMetrics.counts(VoiceBenchMetrics.align(ref, split(case.hyp)), ref.size)
            assertEquals(
                listOf(case.sub, case.ins, case.del),
                listOf(counts.substitutions, counts.insertions, counts.deletions),
                "${case.ref} / ${case.hyp}",
            )
            assertEquals(ref.size, counts.reference)
        }
    }

    @Test
    fun `ties prefer substitution then deletion`() {
        fun kinds(ref: List<String>, hyp: List<String>) = VoiceBenchMetrics.align(ref, hyp).map { it.kind }
        assertEquals(listOf(AlignKind.DEL, AlignKind.SUB), kinds(listOf("क", "ख"), listOf("ग")))
        assertEquals(listOf(AlignKind.INS, AlignKind.SUB), kinds(listOf("क"), listOf("ग", "घ")))
    }

    @Test
    fun `operations index both sides in order`() {
        val ops = VoiceBenchMetrics.align(split("हामी पोखरा जान्छौँ"), split("पोखरा जान्छौँ अब"))
        assertEquals(
            listOf(
                AlignOp(AlignKind.DEL, 0, -1), AlignOp(AlignKind.OK, 1, 0), AlignOp(AlignKind.OK, 2, 1),
                AlignOp(AlignKind.INS, -1, 2),
            ),
            ops,
        )
        assertTrue(VoiceBenchMetrics.align(emptyList<String>(), emptyList()).isEmpty())
    }

    @Test
    fun `strict counts punctuation and normalized does not`() {
        val reference = "आमा, आज खाना के पकाउने?"
        val hypothesis = "आमा आज खाना के पकाउने "
        val strict = VoiceBenchMetrics.score(reference, hypothesis, Profile.STRICT)
        val normalized = VoiceBenchMetrics.score(reference, hypothesis, Profile.NORMALIZED)
        assertEquals(2, strict.words.errors)
        assertEquals(2.0 / 5.0, strict.words.rate)
        assertEquals(0, normalized.words.errors)
        assertTrue(normalized.exact)
        assertFalse(strict.exact)
        // Characters: the comma and the question mark are missing, nothing else.
        assertEquals(ErrorCounts(0, 0, 2, 19), strict.chars)
        assertEquals(0, normalized.chars!!.errors)
    }

    @Test
    fun `cer ignores spaces and counts code points`() {
        // A missing space is one word substitution and one deletion, but no character error.
        val score = VoiceBenchMetrics.score("सबैजना सँगै", "सबैजनासँगै", Profile.NORMALIZED)
        assertEquals(ErrorCounts(1, 0, 1, 2), score.words)
        val chars = assertNotNull(score.chars)
        assertEquals(0, chars.errors)
        assertEquals("सबैजनासँगै".length, chars.reference)
        // A character outside the basic plane is one unit, not two.
        val emoji = VoiceBenchMetrics.score("क \ud83d\ude00", "क", Profile.STRICT)
        assertEquals(ErrorCounts(0, 0, 1, 2), emoji.chars)
    }

    @Test
    fun `an empty hypothesis is all deletions and an empty reference has no rate`() {
        val empty = VoiceBenchMetrics.score("म घर जान्छु", "", Profile.NORMALIZED)
        assertEquals(ErrorCounts(0, 0, 3, 3), empty.words)
        assertEquals(1.0, empty.words.rate)
        val noReference = VoiceBenchMetrics.score("।", "म", Profile.NORMALIZED)
        assertNull(noReference.words.rate)
        assertEquals(1, noReference.words.insertions)
    }

    @Test
    fun `the rate can exceed one`() {
        assertEquals(2.0, VoiceBenchMetrics.score("हो", "हो त नि", Profile.NORMALIZED).words.rate)
    }

    @Test
    fun `diff marks wrong missing and inserted words`() {
        val score = VoiceBenchMetrics.score("हामी पोखरा जान्छौँ है", "पोखरा जान्छौ है त", Profile.NORMALIZED)
        assertEquals(
            listOf(
                DiffToken(DiffKind.MISSING, "हामी", null),
                DiffToken(DiffKind.MATCH, "पोखरा", "पोखरा"),
                DiffToken(DiffKind.WRONG, "जान्छौँ", "जान्छौ"),
                DiffToken(DiffKind.MATCH, "है", "है"),
                DiffToken(DiffKind.INSERTED, null, "त"),
            ),
            VoiceBenchMetrics.diff(score),
        )
    }

    @Test
    fun `stage comparison says which words the text stage fixed and broke`() {
        val reference = "म भोलि घर जान्छु होला"
        val raw = VoiceBenchMetrics.score(reference, "म भोली घर जान्छु", Profile.NORMALIZED)
        val live = VoiceBenchMetrics.score(reference, "म भोलि गर जान्छु।", Profile.NORMALIZED)
        val stage = VoiceBenchMetrics.compareStages(raw, live)
        assertEquals(
            listOf(
                StageEffect.KEPT_CORRECT, StageEffect.FIXED, StageEffect.BROKEN, StageEffect.KEPT_CORRECT,
                StageEffect.KEPT_WRONG,
            ),
            stage.effects.map { it.effect },
        )
        assertEquals(WordEffect(1, "भोलि", "भोली", "भोलि", StageEffect.FIXED), stage.effects[1])
        assertEquals(WordEffect(2, "घर", "घर", "गर", StageEffect.BROKEN), stage.effects[2])
        assertEquals(VoiceBenchMetrics.DELETED, stage.effects[4].after)
        assertEquals(1, stage.count(StageEffect.FIXED))
        assertEquals(1, stage.count(StageEffect.BROKEN))
        assertEquals(0, stage.errorChange)
    }

    @Test
    fun `a word that stays wrong but changes is reported as changed`() {
        val reference = "राम्रो छ"
        val raw = VoiceBenchMetrics.score(reference, "रामरो छ", Profile.NORMALIZED)
        val live = VoiceBenchMetrics.score(reference, "राम्रै छ", Profile.NORMALIZED)
        assertEquals(StageEffect.CHANGED_STILL_WRONG, VoiceBenchMetrics.compareStages(raw, live).effects[0].effect)
    }

    @Test
    fun `stages scored against different references cannot be compared`() {
        val a = VoiceBenchMetrics.score("क ख", "क", Profile.NORMALIZED)
        val b = VoiceBenchMetrics.score("क ग", "क", Profile.NORMALIZED)
        assertFailsWith<IllegalArgumentException> { VoiceBenchMetrics.compareStages(a, b) }
    }

    @Test
    fun `mean and spread`() {
        assertNull(VoiceBenchMetrics.spread(emptyList()))
        assertEquals(Spread(1, 0.25, 0.25, 0.25, null), VoiceBenchMetrics.spread(listOf(0.25)))
        val spread = VoiceBenchMetrics.spread(listOf(0.1, 0.2, 0.3))!!
        assertEquals(3, spread.n)
        assertEquals(0.2, spread.mean, 1e-12)
        assertEquals(0.1, spread.min)
        assertEquals(0.3, spread.max)
        assertEquals(0.1, spread.stdDev!!, 1e-12)
    }

    @Test
    fun `consistency counts differing pairs`() {
        assertEquals(Consistency(1, 1, 0, 0, 1), VoiceBenchMetrics.consistency(listOf("क")))
        assertEquals(Consistency(3, 1, 3, 0, 3), VoiceBenchMetrics.consistency(listOf("क", "क", "क")))
        // Two of four attempts agree: five of the six pairs differ.
        assertEquals(Consistency(4, 3, 6, 5, 2), VoiceBenchMetrics.consistency(listOf("क", "ख", "क", "ग")))
    }

    @Test
    fun `very long texts skip the character alignment instead of exhausting memory`() {
        val long = "क".repeat(5000)
        val score = VoiceBenchMetrics.score(long, long, Profile.STRICT)
        assertEquals(0, score.words.errors)
        assertNull(score.chars)
    }
}

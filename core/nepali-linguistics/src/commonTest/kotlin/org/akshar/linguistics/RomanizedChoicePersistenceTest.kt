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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a learned Romanized choice is made of, how it survives a restart (the learned state is
 * written out and read back as the platform does), and how it is removed again.
 */
class RomanizedChoicePersistenceTest {
    private val stages = TwoStageRows()
    private val inputs = stages.ambiguousInputs(limit = 60)

    private fun devanagari(row: List<TransliterationCandidate>) = TwoStageRows.devanagari(row)

    private fun UserLexiconOverlay.pick(input: String, word: String, day: Long = 20_000L) =
        with(TwoStageRows) { pick(input, word, day) }

    private fun taught(picks: Int = 3): UserLexiconOverlay {
        val overlay = UserLexiconOverlay()
        for (input in inputs) repeat(picks) { overlay.pick(input, devanagari(stages.neuralRow(input, null))[1]) }
        return overlay
    }

    @Test
    fun theChoiceGrowsWithConsistentPicksAndIsConfirmedAtThree() {
        val input = inputs.first()
        val (default, chosen) = devanagari(stages.neuralRow(input, null))
        val overlay = UserLexiconOverlay()
        assertNull(overlay.romanizedChoice(input))
        val strengths = ArrayList<Double>()
        for (picks in 1..6) {
            overlay.pick(input, chosen)
            val choice = assertNotNull(overlay.romanizedChoice(input))
            assertEquals(chosen, choice.targetWord)
            assertEquals(minOf(picks, UserLexiconOverlay.CHOICE_EVIDENCE_CAP), choice.evidence)
            assertEquals(picks >= UserLexiconOverlay.CHOICE_CONFIRM_PICKS, choice.isConfirmed, "after $picks picks")
            strengths.add(choice.strength)
        }
        assertEquals(strengths.sorted(), strengths, "the strength never falls with further picks")
        assertTrue(strengths.first() < strengths.last())

        // The other word, picked again and again: the first choice fades and the new one is confirmed.
        overlay.pick(input, default)
        assertEquals(chosen, overlay.romanizedChoice(input)?.targetWord, "one opposing pick changes nothing")
        assertTrue(overlay.romanizedChoice(input)?.isConfirmed == true)
        repeat(3) { overlay.pick(input, default) }
        val reversed = assertNotNull(overlay.romanizedChoice(input))
        assertEquals(default, reversed.targetWord)
        assertTrue(reversed.isConfirmed)
    }

    @Test
    fun aRejectedOrBlockedTargetIsNoChoice() {
        val input = inputs.first()
        val chosen = devanagari(stages.neuralRow(input, null))[1]
        val rejected = UserLexiconOverlay()
        repeat(3) { rejected.pick(input, chosen) }
        repeat(3) { rejected.recordRomanizedPreferenceRejection(input, chosen, epochDay = 20_001L) }
        assertNull(rejected.romanizedChoice(input))

        val blocked = UserLexiconOverlay()
        repeat(3) { blocked.pick(input, chosen) }
        blocked.blockWord(chosen)
        assertNull(blocked.romanizedChoice(input))
        for ((stage, row) in stages.rows(input, blocked)) {
            assertFalse(chosen in row.map { it.text }, "$stage row of '$input' offers a blocked word")
        }
    }

    @Test
    fun learnedChoicesGiveTheSameRowsAfterARestart() {
        val before = taught()
        val saved = before.exportLearnedStateTsv()
        val after = UserLexiconOverlay()
        assertTrue(after.importLearnedStateTsv(saved) > 0)
        for (input in inputs) {
            val chosen = devanagari(stages.neuralRow(input, null))[1]
            assertEquals(before.romanizedChoice(input), after.romanizedChoice(input), "'$input'")
            val restored = stages.rows(input, after)
            // Same words in the same order, and the same word for Space. The confidences may differ
            // by the use count of a word the filter does not keep (a one-letter word).
            assertEquals(
                stages.rows(input, before).map { (stage, row) -> stage to row.map { it.text to it.isAutoCommit } },
                restored.map { (stage, row) -> stage to row.map { it.text to it.isAutoCommit } },
                "rows of '$input' after the restart",
            )
            for ((stage, row) in restored) {
                assertEquals(chosen, row.first().text, "$stage row of '$input' after the restart")
                assertEquals(chosen, row.firstOrNull { it.isAutoCommit }?.text, "$stage row of '$input'")
            }
        }
        // Writing the restored state gives the same bytes: nothing is lost or reordered on the way.
        assertEquals(saved, after.exportLearnedStateTsv())
    }

    @Test
    fun explicitChoicesAloneCanBeSavedWithoutTheHistoryOfTypedWords() {
        val before = taught()
        val saved = before.exportLearnedStateTsv(includeUsageHistory = false)
        assertFalse(saved.lineSequence().any { it.startsWith("usage\t") }, "no word usage rows")
        assertTrue(saved.lineSequence().count { it.startsWith("roman_pref\t") } >= inputs.size)
        val after = UserLexiconOverlay()
        after.importLearnedStateTsv(saved)
        assertTrue(after.snapshot.userWordUsageList.isEmpty())
        for (input in inputs) {
            val chosen = devanagari(stages.neuralRow(input, null))[1]
            for ((stage, row) in stages.rows(input, after)) {
                assertEquals(chosen, row.first().text, "$stage row of '$input' after the restart")
                assertEquals(chosen, row.firstOrNull { it.isAutoCommit }?.text, "$stage row of '$input'")
            }
        }
    }

    @Test
    fun clearingLearnedDataBringsEveryDefaultBack() {
        val overlay = taught(picks = 5)
        overlay.clearLearnedHistory()
        assertTrue(overlay.snapshot.romanPreferenceList.isEmpty())
        for (input in inputs) {
            assertNull(overlay.romanizedChoice(input))
            assertEquals(stages.rows(input, null), stages.rows(input, overlay), "'$input' after clearing")
        }
    }

    @Test
    fun deletingASavedWordForgetsTheChoicesThatPointedAtIt() {
        val overlay = UserLexiconOverlay()
        val input = inputs.first()
        val own = "अक्षरकोशब्द"
        overlay.addWord(own)
        repeat(3) { overlay.pick(input, own) }
        for ((stage, row) in stages.rows(input, overlay)) {
            assertEquals(own, row.first().text, "$stage row of '$input': ${row.map { it.text }}")
        }
        val other = inputs[1]
        repeat(3) { overlay.pick(other, devanagari(stages.neuralRow(other, null))[1]) }

        overlay.removeWord(own)
        assertNull(overlay.romanizedChoice(input))
        assertTrue(overlay.romanizedPreferences(input).isEmpty())
        for ((stage, row) in stages.rows(input, overlay)) {
            assertFalse(own in row.map { it.text }, "$stage row of '$input' still offers the deleted word")
        }
        assertNotNull(overlay.romanizedChoice(other), "choices for other words stay")
    }
}

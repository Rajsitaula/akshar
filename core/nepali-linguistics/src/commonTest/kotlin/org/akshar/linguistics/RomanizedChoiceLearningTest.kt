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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The two stages of Romanized typing for one typed word, as the keyboard runs them: the rule row
 * (shown at once, and what Space commits before the model has answered) and the neural-primary row.
 *
 * The model is a stand-in that backs the engine's default strongly: its candidates are the rule
 * engine's own, in its order, the first far ahead of the rest. That is the hard case for learning,
 * since everything but the user's choice says the default is right.
 */
internal class TwoStageRows(
    val lexicon: NepaliCoreLexicon = NepaliCoreLexicon.default(),
    val english: EnglishWordEngine = EnglishWordEngine.builtIn(),
) {
    val rule = RomanizedNepaliTransliterator(lexicon, english, TransliterationEnhancementConfig.ARCHITECTURE_A)

    private inner class DefaultBackingModel : NeuralFallbackEngine {
        override val isLoaded: Boolean = true

        override fun ensureLoaded(): Boolean = true

        override fun releaseMemory() = Unit

        override fun estimatedMemoryBytes(): Long = 0L

        override fun cancelInFlight(): Long = 1L

        override fun currentGeneration(): Long = 1L

        override fun beamSearch(
            roman: String,
            beamSize: Int,
            maxResults: Int,
            cancelGen: Long,
        ): List<Pair<String, Double>> =
            devanagari(rule.transliterate(roman, maxCandidates = ROW)).take(maxResults)
                .mapIndexed { rank, word -> word to if (rank == 0) -0.05 else -4.0 - 1.5 * rank }

        override fun scoreCandidates(roman: String, candidates: List<String>, cancelGen: Long): DoubleArray =
            DoubleArray(candidates.size) { -12.0 }
    }

    private val coordinator = NeuralPrimaryCoordinator(
        lexicon = lexicon,
        englishEngine = english,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        neuralEngine = DefaultBackingModel(),
    )

    fun ruleRow(input: String, overlay: UserLexiconOverlay?, previous: String? = null) =
        coordinator.stage1Immediate(
            input, previousNepaliWord = previous, maxCandidates = ROW, overlay = overlay, isPrivateSession = true,
        ).candidates

    fun neuralRow(
        input: String,
        overlay: UserLexiconOverlay?,
        previous: String? = null,
    ): List<TransliterationCandidate> {
        val stage1 = coordinator.stage1Immediate(
            input, previousNepaliWord = previous, maxCandidates = ROW, overlay = overlay, isPrivateSession = true,
        )
        return coordinator.stage2Refine(
            input, stage1, previousNepaliWord = previous, maxCandidates = ROW, overlay = overlay,
            isPrivateSession = true,
        ).candidates
    }

    /** Both rows, named, for assertions that must hold in each. */
    fun rows(input: String, overlay: UserLexiconOverlay?, previous: String? = null) = listOf(
        "rule" to ruleRow(input, overlay, previous),
        "neural" to neuralRow(input, overlay, previous),
    )

    /**
     * Ambiguous inputs taken from the engine itself: the plain Romanization of the lexicon's most
     * frequent words, kept when both rows lead with a Devanagari word and offer at least [depth]
     * of them. No word is named here; the list changes with the lexicon.
     */
    fun ambiguousInputs(limit: Int, depth: Int = 3): List<String> {
        val inputs = LinkedHashSet<String>()
        for (entry in lexicon.topEntries(4_000)) {
            if (inputs.size >= limit) break
            val roman = RomanizedNepaliTransliterator.romanizeDevanagari(entry.word).lowercase()
            if (roman.length !in 2..14 || roman.any { it !in 'a'..'z' } || roman in inputs) continue
            val usable = rows(roman, null).all { (_, row) ->
                row.firstOrNull()?.isVerbatim == false && devanagari(row).size >= depth
            }
            if (usable) inputs.add(roman)
        }
        return inputs.toList()
    }

    companion object {
        const val ROW = 8

        /** The Devanagari words of a row, in its order: not the typed letters, not a number in digits. */
        fun devanagari(row: List<TransliterationCandidate>): List<String> =
            row.filter { !it.isVerbatim && it.text.none { c -> c in '\u0966'..'\u096F' } }.map { it.text }

        /** What the keyboard records when the user taps [word] in the row of [input]. */
        fun UserLexiconOverlay.pick(input: String, word: String, day: Long = 20_000L) {
            recordCommittedWord(word)
            recordRomanizedPreference(input, word, isVerbatim = false, epochDay = day)
        }
    }
}

/**
 * Personalized learning of Romanized choices: picking a lower candidate again and again raises it
 * step by step until it leads the row and is what Space commits, in the rule row and in the
 * neural-primary row alike; one stray pick changes no first place; later picks of the old default
 * reverse the choice. Checked over inputs the engine itself finds ambiguous, not over a word list.
 */
class RomanizedChoiceLearningTest {
    private val stages = TwoStageRows()
    private val inputs = stages.ambiguousInputs(limit = 120)

    private fun devanagari(row: List<TransliterationCandidate>) = TwoStageRows.devanagari(row)

    private fun UserLexiconOverlay.pick(input: String, word: String, day: Long = 20_000L) =
        with(TwoStageRows) { pick(input, word, day) }

    @Test
    fun theEngineOffersEnoughAmbiguousInputs() {
        assertTrue(inputs.size >= 80, "only ${inputs.size} ambiguous inputs: $inputs")
    }

    @Test
    fun repeatedPicksRaiseALowerCandidateStepByStepToFirstPlaceInBothStages() {
        var checked = 0
        for (input in inputs) {
            val shown = devanagari(stages.neuralRow(input, null))
            for (position in 1..minOf(3, shown.size - 1)) {
                val chosen = shown[position]
                val overlay = UserLexiconOverlay()
                val rankBefore = HashMap<String, Int>()
                for ((stage, row) in stages.rows(input, null)) {
                    rankBefore[stage] = devanagari(row).indexOf(chosen).let { if (it < 0) Int.MAX_VALUE else it }
                }
                for (picks in 1..5) {
                    overlay.pick(input, chosen)
                    for ((stage, row) in stages.rows(input, overlay)) {
                        val where = "$stage row of '$input' after $picks picks of '$chosen': ${devanagari(row)}"
                        val rank = devanagari(row).indexOf(chosen)
                        // One pick moves nothing, so a word the row did not show stays out until the second.
                        if (rank < 0 && picks == 1 && rankBefore.getValue(stage) == Int.MAX_VALUE) continue
                        assertTrue(rank >= 0, "the chosen word is offered: $where")
                        assertTrue(rank <= rankBefore.getValue(stage), "a pick never lowers the word: $where")
                        rankBefore[stage] = rank
                        if (picks >= UserLexiconOverlay.CHOICE_CONFIRM_PICKS) {
                            assertEquals(chosen, row.first().text, "the chosen word leads: $where")
                            assertEquals(chosen, row.firstOrNull { it.isAutoCommit }?.text, "Space commits it: $where")
                        }
                    }
                }
                checked++
            }
        }
        assertTrue(checked >= 200, "checked only $checked choices")
    }

    @Test
    fun oneStrayPickNeverChangesTheFirstCandidateOrWhatSpaceCommits() {
        for (input in inputs) {
            val before = stages.rows(input, null).associate { (stage, row) -> stage to row }
            for (stray in devanagari(before.getValue("neural")).drop(1).take(3)) {
                val overlay = UserLexiconOverlay()
                overlay.pick(input, stray)
                for ((stage, row) in stages.rows(input, overlay)) {
                    val was = before.getValue(stage)
                    val where = "$stage row of '$input' after one pick of '$stray': ${devanagari(row)}"
                    assertEquals(was.first().text, row.first().text, where)
                    assertEquals(
                        was.firstOrNull { it.isAutoCommit }?.text, row.firstOrNull { it.isAutoCommit }?.text, where,
                    )
                }
            }
        }
    }

    @Test
    fun oneStrayPickOfTheOldDefaultDoesNotUndoAConfirmedChoice() {
        for (input in inputs) {
            val shown = devanagari(stages.neuralRow(input, null))
            val default = shown[0]
            val chosen = shown[1]
            val overlay = UserLexiconOverlay()
            repeat(UserLexiconOverlay.CHOICE_CONFIRM_PICKS) { overlay.pick(input, chosen) }
            overlay.pick(input, default, day = 20_001L)
            for ((stage, row) in stages.rows(input, overlay)) {
                assertEquals(chosen, row.first().text, "$stage row of '$input': ${devanagari(row)}")
            }
        }
    }

    @Test
    fun laterPicksOfTheOldDefaultReverseTheChoiceWithinAFewPicks() {
        val needed = HashMap<Int, Int>()
        for (input in inputs) {
            val shown = devanagari(stages.neuralRow(input, null))
            val default = shown[0]
            val chosen = shown[1]
            for (learnedPicks in listOf(3, 5, 40)) {
                val overlay = UserLexiconOverlay()
                repeat(learnedPicks) { overlay.pick(input, chosen) }
                var picks = 0
                while (picks < 6 && stages.rows(input, overlay).any { (_, row) -> row.first().text != default }) {
                    overlay.pick(input, default, day = 20_001L)
                    picks++
                }
                assertTrue(
                    picks in 2..4,
                    "'$input': $picks picks of '$default' to reverse $learnedPicks picks of '$chosen'",
                )
                for ((stage, row) in stages.rows(input, overlay)) {
                    assertEquals(default, row.firstOrNull { it.isAutoCommit }?.text, "$stage row of '$input'")
                }
                needed[picks] = (needed[picks] ?: 0) + 1
            }
        }
        assertTrue(needed.isNotEmpty())
    }

    @Test
    fun aChoiceOfAThirdWordReplacesAnEarlierChoice() {
        for (input in inputs) {
            val shown = devanagari(stages.neuralRow(input, null))
            val first = shown[1]
            val second = shown[2]
            val overlay = UserLexiconOverlay()
            repeat(5) { overlay.pick(input, first) }
            repeat(4) { overlay.pick(input, second, day = 20_002L) }
            for ((stage, row) in stages.rows(input, overlay)) {
                assertEquals(second, row.first().text, "$stage row of '$input': ${devanagari(row)}")
                assertEquals(second, row.firstOrNull { it.isAutoCommit }?.text, "$stage row of '$input'")
            }
        }
    }

    @Test
    fun everyCapitalisationOfTheInputTeachesAndUsesTheSameChoice() {
        for (input in inputs) {
            val chosen = devanagari(stages.neuralRow(input, null))[1]
            val variants = listOf(
                input.replaceFirstChar { it.uppercaseChar() },
                input.mapIndexed { index, c -> if (index % 2 == 1) c.uppercaseChar() else c }.joinToString(""),
                input.uppercase(),
            )
            val overlay = UserLexiconOverlay()
            for (variant in variants) overlay.pick(variant, chosen)
            val stored = overlay.romanizedPreferences(input)
            assertEquals(1, stored.size, "'$input' has one preference for $variants: $stored")
            assertEquals(variants.size, stored.single().acceptCount, "'$input': every variant counted")
            for (variant in variants + input) {
                assertEquals(stored, overlay.romanizedPreferences(variant), "looked up as '$variant'")
                assertTrue(overlay.romanizedPreferenceBoost(variant, chosen) > 0.0, "boost as '$variant'")
            }
            for ((stage, row) in stages.rows(input, overlay)) {
                assertEquals(chosen, row.first().text, "$stage row of '$input': ${devanagari(row)}")
            }
        }
    }

    @Test
    fun anExplicitChoiceOverridesAnEarlierUndoOfTheSameWord() {
        for (input in inputs.take(40)) {
            val chosen = devanagari(stages.neuralRow(input, null))[1]
            val overlay = UserLexiconOverlay()
            overlay.recordRejection(input, chosen, isPrivateSession = false)
            repeat(UserLexiconOverlay.CHOICE_CONFIRM_PICKS) { overlay.pick(input, chosen) }
            for ((stage, row) in stages.rows(input, overlay)) {
                assertEquals(chosen, row.first().text, "$stage row of '$input': ${devanagari(row)}")
                assertEquals(chosen, row.firstOrNull { it.isAutoCommit }?.text, "$stage row of '$input'")
            }
        }
    }

    @Test
    fun aPrivateSessionRecordsNothingAndChangesNoRow() {
        for (input in inputs.take(40)) {
            val before = stages.rows(input, null).map { (_, row) -> row }
            val chosen = devanagari(before[1])[1]
            val overlay = UserLexiconOverlay()
            repeat(5) {
                overlay.recordCommittedWord(chosen, isPrivateSession = true)
                overlay.recordRomanizedPreference(
                    input, chosen, isVerbatim = false, epochDay = 1L, isPrivateSession = true,
                )
            }
            assertTrue(overlay.snapshot.isEmpty, "'$input': a private session left data behind")
            assertEquals(before, stages.rows(input, overlay).map { (_, row) -> row }, "'$input'")
        }
    }

    @Test
    fun choicesForOtherInputsLeaveRowsAndTheirContextAlone() {
        val overlay = UserLexiconOverlay()
        val taught = inputs.take(20)
        for (input in taught) repeat(5) { overlay.pick(input, devanagari(stages.neuralRow(input, null))[1]) }
        val taughtWords = taught.map { devanagari(stages.neuralRow(it, null))[1] }.toSet()
        val contexts = listOf(null, "म", "नेपाल", "राम्रो")
        var compared = 0
        for (input in inputs.drop(20)) {
            // A word that was itself picked carries its own use count; such rows are not compared.
            if (devanagari(stages.neuralRow(input, null)).any { it in taughtWords }) continue
            for (previous in contexts) {
                assertEquals(
                    stages.rows(input, null, previous).map { (_, row) -> row.map { it.text } },
                    stages.rows(input, overlay, previous).map { (_, row) -> row.map { it.text } },
                    "'$input' after '$previous'",
                )
                compared++
            }
        }
        assertTrue(compared >= 100, "compared only $compared rows")
    }

    @Test
    fun aConfirmedVerbatimChoiceStillPutsTheTypedWordFirst() {
        for (input in inputs.take(40)) {
            val overlay = UserLexiconOverlay()
            repeat(2) { overlay.recordRomanizedPreference(input, input, isVerbatim = true, epochDay = 20_000L) }
            for ((stage, row) in stages.rows(input, overlay)) {
                assertEquals(input, row.first().text, "$stage row of '$input': ${row.map { it.text }}")
                assertTrue(row.none { it.isAutoCommit }, "$stage row of '$input' commits no Devanagari word")
            }
            // A Devanagari word chosen afterwards, consistently, takes the row back.
            val chosen = devanagari(stages.neuralRow(input, null))[1]
            repeat(5) { overlay.pick(input, chosen, day = 20_001L) }
            for ((stage, row) in stages.rows(input, overlay)) {
                assertNotEquals(input, row.first().text, "$stage row of '$input'")
                assertEquals(chosen, row.first().text, "$stage row of '$input': ${row.map { it.text }}")
            }
        }
    }

    @Test
    fun theStoreOfChoicesStaysBounded() {
        val overlay = UserLexiconOverlay()
        for (index in 0 until 4_000) {
            val input = "kura" + index.toString().map { 'a' + (it - '0') }.joinToString("")
            repeat(3) { overlay.recordRomanizedPreference(input, "कुरा", isVerbatim = false, epochDay = 20_000L) }
        }
        assertEquals(UserLexiconOverlay.MAX_ROMAN_PREFERENCES, overlay.snapshot.romanPreferenceList.size)
        val input = inputs.first()
        for (word in devanagari(stages.ruleRow(input, null)) + listOf("एक", "दुई", "तीन", "चार", "पाँच")) {
            overlay.recordRomanizedPreference(input, word, isVerbatim = false, epochDay = 20_000L)
        }
        assertTrue(overlay.romanizedPreferences(input).size <= UserLexiconOverlay.MAX_ROMAN_PREFS_PER_INPUT)
    }
}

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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NeuralPrimaryCoordinator
import org.akshar.linguistics.Stage1Result
import org.akshar.linguistics.Stage2Result
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.neural.NeuralRankingConfig

/**
 * The neural-primary ranker of the keyboard: the core's [NeuralPrimaryCoordinator] on top of the
 * model of one [NeuralTransliterationController], with its remembered rows handed to that
 * controller. From then on one call of the controller ends a session for both: the core requires
 * that the platform calls `NeuralPrimaryCoordinator.endSession()` when an input session ends, and
 * `NeuralTransliterationController.endSession` (reached from `NlpManager.onInputSessionEnded`) does.
 *
 * The ranking settings are the core's defaults, unchanged. The one setting exposed is the
 * experiment with English proper nouns ([softProperNouns]), a developer switch that is off.
 */
class NeuralPrimaryRows(
    val lexicon: NepaliCoreLexicon,
    val englishEngine: EnglishWordEngine,
    val softProperNouns: Boolean,
    private val controller: NeuralTransliterationController,
) : NeuralRowMemory {
    /** The core's defaults, and nothing changed but the experiment when it is switched on. */
    val rankingConfig: NeuralRankingConfig =
        if (softProperNouns) NeuralRankingConfig(softProperNouns = true) else NeuralRankingConfig.DEFAULT

    val coordinator = NeuralPrimaryCoordinator(
        lexicon = lexicon,
        englishEngine = englishEngine,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        config = rankingConfig,
        neuralEngine = controller.rankingEngine,
    )

    init {
        controller.rowMemory = this
    }

    /** `true` when this ranker was built for exactly these parts and can go on being used. */
    fun isFor(
        lexicon: NepaliCoreLexicon,
        englishEngine: EnglishWordEngine,
        softProperNouns: Boolean,
        controller: NeuralTransliterationController,
    ): Boolean = this.lexicon === lexicon && this.englishEngine === englishEngine &&
        this.softProperNouns == softProperNouns && this.controller === controller

    override fun endSession() = coordinator.endSession()

    override fun clear() = coordinator.clearCache()

    override fun size(): Int = coordinator.cacheSize()

    override val rankerName: String get() = if (softProperNouns) RANKER_SOFT_PROPER_NOUNS else RANKER

    /**
     * What the keyboard does with the answer of stage 2 for the row of [stage1] that is on screen.
     *
     * The model is asked for English words too, so that the places behind the typed word hold its
     * best Devanagari candidates. The first cell of such a row is what Space commits and what the
     * user is looking at, so it must not move: a ranked row whose first cell differs from a typed
     * word that stage 1 put first is refused here, whatever the ranker returned. The one exception
     * is the experiment with proper names, whose purpose is to let the Devanagari spelling lead.
     */
    fun verdict(stage1: Stage1Result, refined: Stage2Result?): RowVerdict {
        if (refined == null || refined.cancelled) return RowVerdict.KEEP
        if (!refined.neuralExecuted && !refined.servedFromCache) return RowVerdict.KEEP
        if (refined.candidates === stage1.candidates || refined.candidates.isEmpty()) return RowVerdict.KEEP
        val shown = stage1.candidates.firstOrNull()
        val firstCellMoves = shown != null && shown.isVerbatim && refined.candidates.first().text != shown.text
        return if (firstCellMoves && !softProperNouns) RowVerdict.REFUSED_FIRST_CELL else RowVerdict.REPLACE
    }

    /** See [verdict]. */
    enum class RowVerdict {
        /** Nothing new came back: the shown row stays. */
        KEEP,

        /** The ranked row may replace the shown one (through the late-result guard). */
        REPLACE,

        /** The ranked row would move a typed word out of the first cell: the shown row stays. */
        REFUSED_FIRST_CELL,
    }

    companion object {
        const val RANKER = "neural-primary"
        const val RANKER_SOFT_PROPER_NOUNS = "neural-primary+soft-proper-nouns"
    }
}

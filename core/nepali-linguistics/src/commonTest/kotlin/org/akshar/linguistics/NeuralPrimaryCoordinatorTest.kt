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
import org.akshar.linguistics.context.RomanContextRule
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import org.akshar.linguistics.neural.NeuralRankingConfig

/**
 * The neural-primary coordinator with a stand-in engine that answers from a table. The rule engine and
 * the lexicon are the real ones. The weights are written out, so that these tests of the plumbing do
 * not change when the defaults are tuned: unless a test says otherwise the rule engine's own judgement
 * carries no weight here.
 */
class NeuralPrimaryCoordinatorTest {

    /** A language model that knows no word: enough to be a language model the rows were ranked with. */
    private object NoLanguageModel : NepaliLanguageModel {
        override val order: Int = 1
        override val vocabularySize: Int = 1
        override val startState: Long = 0L

        override fun wordId(word: CharSequence): Int = NepaliLanguageModel.UNKNOWN

        override fun wordOf(id: Int): String? = null

        override fun logProb(state: Long, wordId: Int): Float = -1f

        override fun nextState(state: Long, wordId: Int): Long = 0L

        override fun logProbEnd(state: Long): Float = -1f

        override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> = emptyList()
    }

    private class TableEngine(
        private val beams: Map<String, List<Pair<String, Double>>> = emptyMap(),
        private val loads: Boolean = true,
        private val ruleScore: Double = -9.0,
        private val scores: Map<String, Double> = emptyMap(),
    ) : NeuralFallbackEngine {
        override var isLoaded: Boolean = false
            private set
        var loadCalls = 0
        var beamCalls = 0
        var scoreCalls = 0
        var released = 0
        var duringBeam: (() -> Unit)? = null
        private var generation = 1L

        override fun ensureLoaded(): Boolean {
            loadCalls++
            isLoaded = loads
            return loads
        }

        override fun releaseMemory() {
            released++
            isLoaded = false
        }

        override fun estimatedMemoryBytes(): Long = if (isLoaded) 1L else 0L

        override fun cancelInFlight(): Long = ++generation

        override fun currentGeneration(): Long = generation

        override fun beamSearch(
            roman: String,
            beamSize: Int,
            maxResults: Int,
            cancelGen: Long,
        ): List<Pair<String, Double>> {
            if (cancelGen != 0L && cancelGen != generation) return emptyList()
            beamCalls++
            duringBeam?.invoke()
            return beams[roman].orEmpty().take(maxResults)
        }

        override fun scoreCandidates(roman: String, candidates: List<String>, cancelGen: Long): DoubleArray {
            if (cancelGen != 0L && cancelGen != generation) return DoubleArray(0)
            scoreCalls++
            return DoubleArray(candidates.size) { scores[candidates[it]] ?: ruleScore }
        }
    }

    private val lexicon = NepaliCoreLexicon.default()
    private val english = EnglishWordEngine.builtIn()
    private val modelLed = NeuralRankingConfig(
        ruleMarginWeight = 0.0, modelDeficitCap = 6.0, gateSlope = 0.0, refineEnglishRows = false,
    )
    private val place = "सगरमाथाक्षेत्र"
    private val beams = mapOf(
        "sagarmathaksetra" to listOf(place to -0.25, "सागरमाथाक्षेत्र" to -1.8),
        "namaste" to listOf("नमस्ते" to -0.2, "नमास्ते" to -3.0),
    )

    private fun coordinator(
        engine: NeuralFallbackEngine?,
        config: NeuralRankingConfig = modelLed,
        englishEngine: EnglishWordEngine = english,
        mode: TransliterationMode = TransliterationMode.BILINGUAL_MIXED,
    ) = NeuralPrimaryCoordinator(
        lexicon = lexicon,
        englishEngine = englishEngine,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A.copy(mode = mode),
        config = config,
        neuralEngine = engine,
    )

    @Test
    fun theModelIsAskedForEveryWordAndLeadsTheRow() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)

        val first = coordinator.stage1Immediate("sagarmathaksetra")
        assertTrue(first.shouldRunNeural)
        assertNull(first.skipReason)
        assertEquals(0, engine.loadCalls)
        val refined = coordinator.stage2Refine("sagarmathaksetra", first)
        assertTrue(refined.neuralExecuted)
        assertEquals(place, refined.candidates.first().text)
        assertTrue(refined.candidates.first().isAutoCommit)
        assertEquals("sagarmathaksetra", refined.candidates.last().text)
        assertTrue(refined.candidates.last().isVerbatim)
        assertTrue(refined.candidates.size <= 5)

        // A frequent everyday word is not skipped either, and stays first.
        val common = coordinator.stage1Immediate("namaste")
        assertTrue(common.shouldRunNeural)
        assertEquals("नमस्ते", coordinator.stage2Refine("namaste", common).candidates.first().text)
        assertEquals(1, engine.loadCalls)
        assertEquals(2, engine.beamCalls)
    }

    @Test
    fun aReadingTheRuleEngineIsSureOfStaysFirstAgainstAnUnknownSpelling() {
        // The model prefers a spelling nobody lists and finds the everyday word less likely.
        val odd = "धन्यबाड"
        assertNull(lexicon.entry(odd))
        val engine = TableEngine(mapOf("dhanyabad" to listOf(odd to -0.3)), scores = mapOf("धन्यवाद" to -1.5))
        val weighing = coordinator(engine, modelLed.copy(ruleMarginWeight = 2.0))
        val stage1 = weighing.stage1Immediate("dhanyabad")
        assertEquals("धन्यवाद", stage1.candidates.first().text)
        val row = weighing.stage2Refine("dhanyabad", stage1).candidates
        assertEquals("धन्यवाद", row.first().text)
        // The unknown spelling is not removed: it is in the row, below.
        assertTrue(row.any { it.text == odd })
        assertEquals(1, engine.scoreCalls)
    }

    @Test
    fun theRuleRowIsTheAnswerWithoutAModel() {
        val absent = coordinator(null)
        val row = absent.stage1Immediate("namaste")
        assertFalse(row.shouldRunNeural)
        assertEquals(GateSkipReason.NEURAL_DISABLED, row.skipReason)
        assertEquals("नमस्ते", row.candidates.first().text)
        assertEquals(row.candidates, absent.stage2Refine("namaste", row).candidates)

        val broken = TableEngine(beams, loads = false)
        val unloaded = coordinator(broken)
        val stage1 = unloaded.stage1Immediate("namaste")
        val stage2 = unloaded.stage2Refine("namaste", stage1)
        assertFalse(stage2.neuralExecuted)
        assertEquals(stage1.candidates, stage2.candidates)
        assertEquals(0, broken.beamCalls)

        // A word the model has nothing for keeps the rule row too.
        val silent = TableEngine(emptyMap())
        val quiet = coordinator(silent)
        val before = quiet.stage1Immediate("namaste")
        val after = quiet.stage2Refine("namaste", before)
        assertTrue(after.neuralExecuted)
        assertEquals(before.candidates, after.candidates)
    }

    @Test
    fun aPrivateSessionAsksTheModelAndRemembersNothing() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)

        val private1 = coordinator.stage1Immediate("sagarmathaksetra", isPrivateSession = true)
        assertTrue(private1.shouldRunNeural)
        val private2 = coordinator.stage2Refine("sagarmathaksetra", private1, isPrivateSession = true)
        assertTrue(private2.neuralExecuted)
        assertEquals(place, private2.candidates.first().text)
        assertEquals(0, coordinator.cacheSize())

        val open1 = coordinator.stage1Immediate("sagarmathaksetra")
        coordinator.stage2Refine("sagarmathaksetra", open1)
        assertEquals(1, coordinator.cacheSize())
        val again = coordinator.stage1Immediate("sagarmathaksetra")
        assertEquals(GateSkipReason.CACHE_HIT, again.skipReason)
        assertEquals(place, again.candidates.first().text)

        // What an open session remembered is not served to a private one, and a session's end clears it.
        val privateAgain = coordinator.stage1Immediate("sagarmathaksetra", isPrivateSession = true)
        assertFalse(privateAgain.servedFromCache)
        assertTrue(privateAgain.shouldRunNeural)
        coordinator.endSession()
        assertEquals(0, coordinator.cacheSize())
    }

    @Test
    fun aRequestThatOutlivesItsSessionStoresNothing() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)
        val key = NepaliWordForms.lookupKey(place)

        // An ordinary request leaves its row in the memory and its candidate in the lexicon's table.
        coordinator.stage2Refine("sagarmathaksetra", coordinator.stage1Immediate("sagarmathaksetra"))
        assertEquals(1, coordinator.cacheSize())
        assertNotNull(lexicon.recognitionCache.get(key))
        coordinator.endSession()
        assertEquals(0, coordinator.cacheSize())
        assertNull(lexicon.recognitionCache.get(key))

        // The session ends while the model works, and nothing tells the request (no generation is
        // passed): its row goes back to its caller and is kept nowhere.
        val stage1 = coordinator.stage1Immediate("sagarmathaksetra")
        engine.duringBeam = { coordinator.endSession() }
        val late = coordinator.stage2Refine("sagarmathaksetra", stage1)
        engine.duringBeam = null
        assertTrue(late.neuralExecuted)
        assertEquals(place, late.candidates.first().text)
        assertEquals(0, coordinator.cacheSize())
        assertNull(lexicon.recognitionCache.get(key))
        assertFalse(coordinator.stage1Immediate("sagarmathaksetra").servedFromCache)

        // The same with clearCache, and with a request that does notice (a generation is passed).
        engine.duringBeam = { coordinator.clearCache() }
        coordinator.stage2Refine("sagarmathaksetra", coordinator.stage1Immediate("sagarmathaksetra"))
        assertEquals(0, coordinator.cacheSize())
        val current = coordinator.cancelPending()
        engine.duringBeam = { coordinator.endSession() }
        val noticed = coordinator.stage2Refine(
            "sagarmathaksetra", coordinator.stage1Immediate("sagarmathaksetra"), cancelGen = current,
        )
        engine.duringBeam = null
        assertTrue(noticed.cancelled)
        assertEquals(0, coordinator.cacheSize())
        assertNull(lexicon.recognitionCache.get(key))

        // The next session remembers its own rows as before.
        coordinator.stage2Refine("sagarmathaksetra", coordinator.stage1Immediate("sagarmathaksetra"))
        assertEquals(1, coordinator.cacheSize())
        assertTrue(coordinator.stage1Immediate("sagarmathaksetra").servedFromCache)
        coordinator.endSession()
    }

    @Test
    fun rowsRankedWithAnotherLanguageModelOrContextRuleAreNotServed() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)
        val word = "sagarmathaksetra"
        val before = coordinator.stage1Immediate(word, previousNepaliWord = "म")
        coordinator.stage2Refine(word, before, previousNepaliWord = "म")
        assertEquals(1, coordinator.cacheSize())
        assertTrue(coordinator.stage1Immediate(word, previousNepaliWord = "म").servedFromCache)

        // A context rule arrives (a pack finished loading): the old row is not served, the word is
        // ranked again, and the memory then holds only rows ranked with the new rule.
        val rule = RomanContextRule(null)
        val after = coordinator.stage1Immediate(word, previousNepaliWord = "म", contextRule = rule)
        assertFalse(after.servedFromCache)
        assertTrue(after.shouldRunNeural)
        val calls = engine.beamCalls
        val ranked = coordinator.stage2Refine(word, after, previousNepaliWord = "म", contextRule = rule)
        assertFalse(ranked.servedFromCache)
        assertEquals(calls + 1, engine.beamCalls)
        assertEquals(1, coordinator.cacheSize())
        assertTrue(coordinator.stage1Immediate(word, previousNepaliWord = "म", contextRule = rule).servedFromCache)
        assertFalse(coordinator.stage1Immediate(word, previousNepaliWord = "म").servedFromCache)

        // The same for a language model.
        val model = NepaliTypingLanguageModel(NoLanguageModel)
        val withModel = coordinator.stage1Immediate(
            word, previousNepaliWord = "म", contextRule = rule, languageModel = model,
        )
        assertFalse(withModel.servedFromCache)
        coordinator.stage2Refine(word, withModel, previousNepaliWord = "म", contextRule = rule, languageModel = model)
        assertEquals(1, coordinator.cacheSize())
        assertTrue(
            coordinator.stage1Immediate(
                word, previousNepaliWord = "म", contextRule = rule, languageModel = model,
            ).servedFromCache,
        )
        assertFalse(coordinator.stage1Immediate(word, previousNepaliWord = "म", contextRule = rule).servedFromCache)
        coordinator.endSession()
    }

    @Test
    fun aPasswordFieldNeverAsksTheModel() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)
        val row = coordinator.stage1Immediate("sagarmathaksetra", isSensitiveField = true)
        assertFalse(row.shouldRunNeural)
        assertEquals(GateSkipReason.PRIVACY_OR_SENSITIVE, row.skipReason)
        val after = coordinator.stage2Refine("sagarmathaksetra", row)
        assertFalse(after.neuralExecuted)
        assertEquals(0, engine.loadCalls)
        assertEquals(0, engine.beamCalls)
        assertEquals(0, coordinator.cacheSize())
    }

    @Test
    fun whatTheRuleEngineLeavesAloneIsLeftAlone() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)
        assertEquals(GateSkipReason.BYPASSED_TOKEN, coordinator.stage1Immediate("https://projectakshar.org").skipReason)
        assertEquals(GateSkipReason.TOO_SHORT, coordinator.stage1Immediate("k").skipReason)
        val meeting = coordinator.stage1Immediate("meeting")
        assertEquals(GateSkipReason.INTENTIONAL_ENGLISH, meeting.skipReason)
        assertEquals("meeting", meeting.candidates.first().text)
        assertEquals(0, engine.beamCalls)
    }

    @Test
    fun anEnglishWordStaysFirstAndTheModelFillsThePlacesBehindIt() {
        val word = "मिटिङ"
        val engine = TableEngine(mapOf("meeting" to listOf(word to -0.3, "मीटिङ" to -1.4)))
        val coordinator = coordinator(engine, modelLed.copy(refineEnglishRows = true))
        val stage1 = coordinator.stage1Immediate("meeting")
        assertTrue(stage1.shouldRunNeural)
        assertNull(stage1.skipReason)
        assertEquals("meeting", stage1.candidates.first().text)
        val row = coordinator.stage2Refine("meeting", stage1).candidates
        assertEquals("meeting", row[0].text)
        assertTrue(row[0].isVerbatim)
        assertTrue(row.drop(1).any { it.text == word })
        assertEquals(1, engine.beamCalls)
    }

    @Test
    fun aKeyPressedMeanwhileKeepsTheRuleRow() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)
        val stage1 = coordinator.stage1Immediate("sagarmathaksetra")
        val old = coordinator.cancelPending()
        coordinator.cancelPending()
        val late = coordinator.stage2Refine("sagarmathaksetra", stage1, cancelGen = old)
        assertTrue(late.cancelled)
        assertFalse(late.neuralExecuted)
        assertEquals(stage1.candidates, late.candidates)
        assertEquals(0, coordinator.cacheSize())
        val current = coordinator.cancelPending()
        val fresh = coordinator.stage2Refine("sagarmathaksetra", stage1, cancelGen = current)
        assertEquals(place, fresh.candidates.first().text)
    }

    @Test
    fun nepaliOnlyModeKeepsTheTypedWordLast() {
        val coordinator = coordinator(TableEngine(beams), mode = TransliterationMode.NEPALI_ONLY)
        val stage1 = coordinator.stage1Immediate("sagarmathaksetra")
        val row = coordinator.stage2Refine("sagarmathaksetra", stage1).candidates
        assertEquals(place, row.first().text)
        assertTrue(row.last().isVerbatim)
    }

    @Test
    fun aLowerCaseInputThatIsEnglishOnlyAsAProperNounKeepsLatinFirstUnlessTheSettingIsOn() {
        val names = EnglishWordEngine.fromTsv("# akshar-dict-v1 locale=en-US license=test\nZorvath\t200\t0\n")
        val word = "जोर्वाथ"
        val table = mapOf("zorvath" to listOf(word to -0.2))

        val today = TableEngine(table)
        val unchanged = coordinator(today, englishEngine = names).stage1Immediate("zorvath")
        assertEquals("zorvath", unchanged.candidates.first().text)
        assertEquals(GateSkipReason.INTENTIONAL_ENGLISH, unchanged.skipReason)
        assertEquals(0, today.beamCalls)

        val soft = coordinator(TableEngine(table), modelLed.copy(softProperNouns = true), names)
        val stage1 = soft.stage1Immediate("zorvath")
        assertTrue(stage1.shouldRunNeural)
        assertEquals("zorvath", stage1.candidates.first().text)
        val row = soft.stage2Refine("zorvath", stage1).candidates
        assertEquals(word, row[0].text)
        assertEquals("zorvath", row[1].text)
        assertTrue(row[1].isVerbatim)

        // Typed with a capital, the word is English: the row is not touched.
        assertEquals(GateSkipReason.INTENTIONAL_ENGLISH, soft.stage1Immediate("Zorvath").skipReason)

        // A model that is not confident leaves the typed word first.
        val unsure = coordinator(
            TableEngine(mapOf("zorvath" to listOf(word to -3.5))), modelLed.copy(softProperNouns = true), names,
        )
        val kept = unsure.stage2Refine("zorvath", unsure.stage1Immediate("zorvath")).candidates
        assertEquals("zorvath", kept[0].text)
        assertEquals(word, kept[1].text)
    }

    @Test
    fun releasingMemoryUnloadsTheModel() {
        val engine = TableEngine(beams)
        val coordinator = coordinator(engine)
        coordinator.stage2Refine("namaste", coordinator.stage1Immediate("namaste"))
        assertEquals(1, coordinator.cacheSize())
        coordinator.releaseMemory()
        assertEquals(0, coordinator.cacheSize())
        assertEquals(1, engine.released)
    }
}

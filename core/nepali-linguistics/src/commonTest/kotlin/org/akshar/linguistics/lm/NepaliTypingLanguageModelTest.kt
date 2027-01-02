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

package org.akshar.linguistics.lm

import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TieredTestLexicons
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology
import kotlin.math.abs
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The typing side of the language model on a small model written out in the test: one previous
 * word of history, pair probabilities given by hand, every other pair backed off.
 */
class NepaliTypingLanguageModelTest {

    /** [pairs]: ln P(second | first). [single]: ln P(word) with no history. */
    private class PairModel(
        words: List<String>,
        private val single: Map<String, Float>,
        private val pairs: Map<Pair<String, String>, Float>,
    ) : NepaliLanguageModel {
        private val vocabulary = listOf("<unk>") + words
        override val order: Int = 2
        override val vocabularySize: Int = vocabulary.size
        override val startState: Long = 0L
        var questions = 0

        override fun wordId(word: CharSequence): Int = vocabulary.indexOf(word.toString()).coerceAtLeast(0)

        override fun wordOf(id: Int): String? = if (id > 0) vocabulary.getOrNull(id) else null

        override fun nextState(state: Long, wordId: Int): Long =
            if (pairs.keys.any { it.first == vocabulary[wordId] }) wordId.toLong() else 0L

        override fun logProb(state: Long, wordId: Int): Float {
            questions++
            val word = vocabulary[wordId]
            val alone = single[word] ?: UNSEEN
            if (state == 0L) return alone
            return pairs[vocabulary[state.toInt()] to word] ?: (alone + BACKOFF)
        }

        override fun logProbEnd(state: Long): Float = UNSEEN

        override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> =
            (1 until vocabularySize)
                .map { NepaliWordPrediction(it, vocabulary[it], logProb(state, it)) }
                .sortedByDescending { it.logProb }
                .take(limit)

        companion object {
            const val UNSEEN = -12f
            const val BACKOFF = -1f
        }
    }

    private val lexicon: NepaliCoreLexicon = AksharDictionaryLoader.mergeIntoNepaliLexicon(
        NepaliCoreLexicon.default(),
        AksharDictionaryLoader.parseTsv("$OFFENSIVE\t300\t1\n"),
    )
    private val predictor = NepaliWordPredictor(lexicon)

    private fun usable(word: String, overlay: UserLexiconOverlay? = null, allowOffensive: Boolean = false): Boolean {
        val use = NepaliMorphology.recognise(word, lexicon, overlay)
            .eligibility(LexiconFeature.NEXT_WORD_PREDICTION, allowOffensive)?.use
        return use != null && use >= CandidateUse.PENALIZED
    }

    /** A model that has seen [CONTEXT] followed by ordinary words, an offensive one and an unlisted one. */
    private fun nextWordModel(): PairModel {
        val followers = listOf(OFFENSIVE, UNLISTED, "घर", "पानी", "किताब", "राम्रो", "काम", "मान्छे")
        val pairs = HashMap<Pair<String, String>, Float>()
        followers.forEachIndexed { index, word -> pairs[CONTEXT to word] = -1f - index }
        return PairModel(listOf(CONTEXT) + followers, emptyMap(), pairs)
    }

    @Test
    fun spellingEvidenceGrowsWithHowOftenAWordWasReadAndIsZeroForAnUnknownOne() {
        val typing = NepaliTypingLanguageModel(
            PairModel(listOf("घर", UNLISTED), mapOf("घर" to -7f, UNLISTED to -14f), emptyMap()),
        )
        assertEquals(0.0, typing.spellingEvidence("पानी"))
        assertTrue(typing.spellingEvidence(UNLISTED) > 0.0)
        assertTrue(typing.spellingEvidence("घर") > typing.spellingEvidence(UNLISTED) + 5.0)
    }

    @Test
    fun withoutAModelEveryPredictionIsWhatItWas() {
        for (previous in listOf("मेरो", "के", "नेपाल", CONTEXT)) {
            assertEquals(
                predictor.predictNextWords(previous, 5),
                predictor.predictNextWords(previous, 5, languageModel = null),
            )
        }
    }

    @Test
    fun theShippedPredictionsComeFirstAndEmptySlotsAreFilledByThePolicy() {
        assertTrue(usable("घर") && usable("पानी"), "the test needs ordinary lexicon words")
        assertFalse(usable(OFFENSIVE))
        assertTrue(usable(OFFENSIVE, allowOffensive = true))
        assertFalse(usable(UNLISTED))

        val typing = NepaliTypingLanguageModel(nextWordModel())
        val shipped = predictor.predictNextWords(CONTEXT, 5)
        assertTrue(shipped.size < 5, "the test needs a context the tables do not fill")
        val filled = predictor.predictNextWords(CONTEXT, 5, languageModel = typing)

        assertEquals(5, filled.size)
        assertEquals(shipped, filled.take(shipped.size), "shipped predictions keep their place and confidence")
        val added = filled.drop(shipped.size)
        assertTrue(added.isNotEmpty())
        for (candidate in added) {
            assertTrue(usable(candidate.text), "${candidate.text} is not allowed for next-word prediction")
            assertFalse(candidate.isAutoCommit)
        }
        assertFalse(OFFENSIVE in filled.map { it.text })
        assertFalse(UNLISTED in filled.map { it.text })
        assertEquals(filled.map { it.text }.distinct(), filled.map { it.text })
        for (i in maxOf(1, shipped.size) until filled.size) {
            assertTrue(filled[i].confidence <= filled[i - 1].confidence, "confidence rises at $i")
        }
    }

    @Test
    fun anOffensiveWordIsFilledOnlyWhenTheUserAllowsIt() {
        val typing = NepaliTypingLanguageModel(nextWordModel())
        val allowed = predictor.predictNextWords(CONTEXT, 8, allowPossiblyOffensive = true, languageModel = typing)
        assertTrue(OFFENSIVE in allowed.map { it.text })
    }

    @Test
    fun aBlockedWordIsNeverFilledAndAPersonalWordIs() {
        val typing = NepaliTypingLanguageModel(nextWordModel())
        val overlay = UserLexiconOverlay()
        overlay.blockWord("घर")
        overlay.addWord(UNLISTED)
        val words = predictor.predictNextWords(CONTEXT, 8, overlay = overlay, languageModel = typing).map { it.text }
        assertFalse("घर" in words)
        assertTrue("पानी" in words)
        assertTrue(UNLISTED in words, "a word the user taught the keyboard is the user's to be offered")
    }

    @Test
    fun aWordOnlyTheModelKnowsNeedsTheOtherRule() {
        val any = TypingLanguageModelConfig.DEFAULT.copy(nextWordRule = ModelNextWordRule.ANY_MODEL_WORD)
        val words = predictor
            .predictNextWords(CONTEXT, 8, languageModel = NepaliTypingLanguageModel(nextWordModel(), any))
            .map { it.text }
        assertTrue(UNLISTED in words)
        assertFalse(OFFENSIVE in words, "a listed offensive word stays out under either rule")
    }

    @Test
    fun aContextTheModelHasNotSeenFillsNothing() {
        val typing = NepaliTypingLanguageModel(nextWordModel())
        val previous = "पानी" // known to the model, but nothing was seen after it
        val shipped = predictor.predictNextWords(previous, 5)
        assertEquals(shipped, predictor.predictNextWords(previous, 5, languageModel = typing))

        val always = TypingLanguageModelConfig.DEFAULT.copy(nextWordNeedsSeenContext = false)
        val anyContext = NepaliTypingLanguageModel(typing.model, always)
        val more = predictor.predictNextWords(previous, 5, languageModel = anyContext)
        assertTrue(more.size >= shipped.size)
    }

    @Test
    fun aFullListIsReturnedAsItIs() {
        val typing = NepaliTypingLanguageModel(nextWordModel())
        val offered = predictor.predictNextWords("मेरो", 2)
        assertEquals(2, offered.size, "the test needs a context the tables fill")
        assertSame(
            offered,
            typing.fillNextWords(offered, 2, "मेरो", null, lexicon),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Romanized candidates

    private val transliterator = RomanizedNepaliTransliterator(lexicon)

    /** The two leading Devanagari readings of [typed] after [previous], and how far apart their scores are. */
    private fun leaders(typed: String, previous: String): Triple<String, String, Double> {
        val candidates = transliterator.transliterate(typed, previousNepaliWord = previous, maxCandidates = 5)
            .filter { DevanagariUnicodeComposer.containsDevanagari(it.text) }
        assertTrue(candidates.size >= 2, "the test needs a key with two readings: $typed")
        // The confidences are a softmax of the scores, so the score gap is the log of their ratio.
        return Triple(candidates[0].text, candidates[1].text, ln(candidates[0].confidence / candidates[1].confidence))
    }

    private fun contextModel(first: String, second: String): PairModel = PairModel(
        words = listOf(ROMAN_CONTEXT, first, second),
        single = mapOf(first to -6f, second to -6f),
        // The second reading is what follows the context; the first was never seen after it.
        pairs = mapOf((ROMAN_CONTEXT to second) to -1f),
    )

    private fun top(typed: String, previous: String?, typing: NepaliTypingLanguageModel?): String =
        transliterator.transliterate(typed, previousNepaliWord = previous, maxCandidates = 5, languageModel = typing)
            .first().text

    @Test
    fun contextEvidenceMovesAReadingOnlyWithinItsBound() {
        val (first, second, gap) = leaders(ROMAN_KEY, ROMAN_CONTEXT)
        assertTrue(gap > 0.0, "the test needs two readings with different scores")
        val model = contextModel(first, second)
        // Evidence: second = -1 - (-6) = +5; first was not seen after the context and is not moved.
        fun typing(weight: Double) = NepaliTypingLanguageModel(
            model,
            TypingLanguageModelConfig.DEFAULT.copy(romanContextWeight = weight, romanContextCap = 5.0),
        )
        assertEquals(first, top(ROMAN_KEY, ROMAN_CONTEXT, typing(0.0)), "weight zero changes nothing")
        assertEquals(first, top(ROMAN_KEY, ROMAN_CONTEXT, typing(gap / 5.0 * 0.5)), "too little evidence for this lead")
        assertEquals(second, top(ROMAN_KEY, ROMAN_CONTEXT, typing(gap / 5.0 * 1.5)), "enough evidence for this lead")
    }

    @Test
    fun theCapBoundsWhatAnyEvidenceCanDo() {
        val (first, second, gap) = leaders(ROMAN_KEY, ROMAN_CONTEXT)
        val model = contextModel(first, second)
        // With cap c a candidate rises by weight * c at most, however strong the evidence.
        val weight = 1.0
        val bounded = NepaliTypingLanguageModel(
            model,
            TypingLanguageModelConfig.DEFAULT.copy(romanContextWeight = weight, romanContextCap = gap * 0.5),
        )
        assertEquals(first, top(ROMAN_KEY, ROMAN_CONTEXT, bounded))

        val typing = NepaliTypingLanguageModel(model)
        val state = typing.stateAfter(null, ROMAN_CONTEXT)
        assertTrue(abs(typing.contextEvidence(state, second) - 5.0) < 1e-6)
        assertEquals(0.0, typing.contextEvidence(state, first), "a word not seen after the context is not evidence")
        assertEquals(0.0, typing.contextEvidence(state, "टटठठडड"), "a word the model does not know is not evidence")
        assertEquals(0.0, typing.contextEvidence(NepaliTypingLanguageModel.NO_HISTORY, second))
    }

    @Test
    fun withoutPreviousWordsOrWithAnUnseenContextNothingChanges() {
        val (first, second, _) = leaders(ROMAN_KEY, ROMAN_CONTEXT)
        val model = contextModel(first, second)
        val strong = NepaliTypingLanguageModel(
            model,
            TypingLanguageModelConfig.DEFAULT.copy(romanContextWeight = 5.0, romanContextCap = 10.0),
        )
        for (typed in listOf(ROMAN_KEY, "ghar", "pani", "namaste", "kathmandu")) {
            assertEquals(
                transliterator.transliterate(typed, maxCandidates = 5),
                transliterator.transliterate(typed, maxCandidates = 5, languageModel = strong),
                "isolated $typed",
            )
            // A previous word the model has nothing after.
            val unseen = "किताब"
            assertEquals(
                transliterator.transliterate(typed, unseen, maxCandidates = 5),
                transliterator.transliterate(typed, unseen, maxCandidates = 5, languageModel = strong),
                "$typed after an unseen context",
            )
        }
        assertEquals(0, model.questions, "the model is not asked when there is no context it has seen")
    }

    @Test
    fun theShippedConfigurationLeavesRomanizedCandidatesToTheMeasuredWeight() {
        val config = TypingLanguageModelConfig.DEFAULT
        assertEquals(TypingLanguageModelConfig.DEFAULT_ROMAN_CONTEXT_WEIGHT, config.romanContextWeight)
        assertTrue(config.fillNextWords)
        assertEquals(ModelNextWordRule.LEXICON_WORDS, config.nextWordRule)
        assertTrue(config.nextWordNeedsSeenContext)
        // The largest shift of one candidate stays below the boost of an explicit personal word (1.0).
        assertTrue(config.romanContextWeight * config.romanContextCap < 1.0)
    }

    // ---- A spelling replacement and the words before it ---------------------------------------

    private val corrector = NepaliAutocorrectEngine()

    /** A model that finds [likely] probable and [unlikely] improbable, alone and after [CONTEXT]. */
    private fun replacementModel(likely: String, unlikely: String): NepaliTypingLanguageModel =
        replacementModel(likely, unlikely, TypingLanguageModelConfig.DEFAULT)

    private fun replacementModel(
        likely: String,
        unlikely: String,
        config: TypingLanguageModelConfig,
    ): NepaliTypingLanguageModel = NepaliTypingLanguageModel(
        PairModel(
            words = listOf(CONTEXT, likely, unlikely),
            single = mapOf(likely to -2f, unlikely to -9f),
            pairs = mapOf((CONTEXT to likely) to -1f, (CONTEXT to unlikely) to -8f),
        ),
        config,
    )

    private fun replaced(previous: String?, typing: NepaliTypingLanguageModel?): List<TransliterationCandidate> =
        corrector.suggest(MISSPELT, previous, conservativeAutocorrectOptIn = true, languageModel = typing)

    @Test
    fun aReplacementTheWordsBeforeDoNotSupportIsWithheldAndStaysFirst() {
        assertEquals(NepaliAutocorrectEngine.SpellingConfidence.UNRECOGNISED, corrector.spellingConfidence(MISSPELT))
        assertEquals(NepaliAutocorrectEngine.SpellingConfidence.RECOGNISED, corrector.spellingConfidence(CORRECTED))
        assertFalse(corrector.corrections(MISSPELT).first().isRecorded, "the test needs a correction found by distance")
        val against = replacementModel(likely = MISSPELT, unlikely = CORRECTED)
        for (previous in listOf(null, CONTEXT)) {
            val alone = replaced(previous, null)
            assertEquals(CORRECTED, alone.first().text)
            assertTrue(alone.first().isAutoCommit, "the test needs a word the corrector replaces by itself")
            val withheld = replaced(previous, against)
            assertTrue(withheld.none { it.isAutoCommit }, "after $previous")
            // The same words in the same places with the same confidence: only the commit is withheld.
            assertEquals(alone.map { it.copy(isAutoCommit = false) }, withheld, "after $previous")
        }
    }

    @Test
    fun aReplacementTheWordsBeforeSupportIsMadeAsItWasWithoutAModel() {
        val supporting = replacementModel(likely = CORRECTED, unlikely = MISSPELT)
        // A model that knows neither word has nothing to say, and a model is not asked without the opt-in.
        val silent = NepaliTypingLanguageModel(PairModel(listOf(CONTEXT), emptyMap(), emptyMap()))
        val against = replacementModel(likely = MISSPELT, unlikely = CORRECTED)
        for (previous in listOf(null, CONTEXT)) {
            assertEquals(replaced(previous, null), replaced(previous, supporting), "after $previous")
            assertEquals(replaced(previous, null), replaced(previous, silent), "after $previous")
            assertEquals(
                corrector.suggest(MISSPELT, previous),
                corrector.suggest(MISSPELT, previous, languageModel = against),
                "after $previous",
            )
        }
        // A recognized word is not looked at again, whatever the model would prefer.
        assertEquals(
            corrector.suggest(CORRECTED, CONTEXT, conservativeAutocorrectOptIn = true),
            corrector.suggest(CORRECTED, CONTEXT, conservativeAutocorrectOptIn = true, languageModel = against),
        )
    }

    @Test
    fun theMarginSaysHowMuchMoreProbableTheReplacementMustBe() {
        // The model of the test finds the replacement more probable by exactly 7.
        val enough = replacementModel(CORRECTED, MISSPELT, TypingLanguageModelConfig(replacementMargin = 7.0))
        val notEnough = replacementModel(CORRECTED, MISSPELT, TypingLanguageModelConfig(replacementMargin = 7.5))
        assertTrue(enough.replacementStands(MISSPELT, CORRECTED, CONTEXT, null))
        assertFalse(notEnough.replacementStands(MISSPELT, CORRECTED, CONTEXT, null))
        assertTrue(replaced(CONTEXT, enough).first().isAutoCommit)
        assertTrue(replaced(CONTEXT, notEnough).none { it.isAutoCommit })
        assertEquals(CORRECTED, replaced(CONTEXT, notEnough).first().text)
        assertEquals(0.0, TypingLanguageModelConfig.DEFAULT.replacementMargin)
    }

    @Test
    fun aCorrectionTheAliasTableRecordsIsNotPutToTheModel() {
        val recorded = AksharDictionaryLoader.attachAliases(
            NepaliCoreLexicon.default(),
            TieredTestLexicons.aliasFile(Triple(MISSPELT, CORRECTED, "misspelling")),
        )
        val engine = NepaliAutocorrectEngine(recorded)
        assertTrue(engine.corrections(MISSPELT).first().isRecorded)
        val against = replacementModel(likely = MISSPELT, unlikely = CORRECTED)
        val alone = engine.suggest(MISSPELT, CONTEXT, conservativeAutocorrectOptIn = true)
        assertTrue(alone.first().isAutoCommit)
        assertEquals(
            alone,
            engine.suggest(MISSPELT, CONTEXT, conservativeAutocorrectOptIn = true, languageModel = against),
        )
    }

    private companion object {
        const val CONTEXT = "झिलिमिली"
        const val OFFENSIVE = "गालीशब्द"
        const val UNLISTED = "टटठठडड"
        const val ROMAN_CONTEXT = "पोखरा"
        const val ROMAN_KEY = "jana"
        const val MISSPELT = "बिद्यार्थी"
        const val CORRECTED = "विद्यार्थी"
    }
}

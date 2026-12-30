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

import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliWordPrediction
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShrotaLanguageModelDecoderTest {
    private companion object {
        const val K = 3 // ▁क
        const val M = 4
        const val L = 5
        const val CHA = 6 // ▁छ
        const val KM = 10 // ▁कम
        const val ML = 11 // मल
        const val UNKNOWN_LOG_PROB = -12f
    }

    private val tokenizer = ShrotaTokenizer(
        listOf("<blank>", "<unk>", "\u2581", "\u2581क", "म", "ल", "\u2581छ", "ि", "्", "य", "\u2581कम", "मल"),
    )

    /**
     * A bigram table. Word ids follow the order of [words], starting at 1. A pair that is not in
     * [bigrams] costs [fallback]; a word that is not in [words] costs [UNKNOWN_LOG_PROB].
     */
    private class TableModel(
        private val words: List<String>,
        private val bigrams: Map<Pair<String, String>, Double>,
        private val fallback: Double = 0.001,
    ) : NepaliLanguageModel {
        var lookups = 0
        override val order = 2
        override val vocabularySize get() = words.size + 1
        override val startState = -1L
        override fun wordId(word: CharSequence) = words.indexOf(word.toString()) + 1
        override fun wordOf(id: Int) = words.getOrNull(id - 1)
        override fun nextState(state: Long, wordId: Int) = wordId.toLong()
        override fun logProbEnd(state: Long) = ln(0.5f)
        override fun predict(state: Long, limit: Int) = emptyList<NepaliWordPrediction>()

        override fun logProb(state: Long, wordId: Int): Float {
            lookups++
            if (wordId == NepaliLanguageModel.UNKNOWN) return UNKNOWN_LOG_PROB
            val before = if (state <= 0L) "" else words[state.toInt() - 1]
            return ln(bigrams[before to words[wordId - 1]] ?: fallback).toFloat()
        }
    }

    /** One frame per map: piece id to probability. Everything else shares what is left. */
    private fun logProbs(vararg frames: Map<Int, Double>): ShrotaLogProbs {
        val vocab = tokenizer.size
        val data = FloatArray(frames.size * vocab)
        for ((t, frame) in frames.withIndex()) {
            val rest = (1.0 - frame.values.sum()).coerceAtLeast(1e-6) / (vocab - frame.size)
            for (v in 0 until vocab) data[t * vocab + v] = ln(frame[v] ?: rest).toFloat()
        }
        return ShrotaLogProbs(data, frames.size, vocab)
    }

    private val blank = mapOf(0 to 0.98)

    /** The second letter is undecided: 55 percent for the non-word, 43 percent for the word. */
    private val undecided = logProbs(mapOf(K to 0.97), blank, mapOf(L to 0.55, M to 0.43), blank, mapOf(L to 0.97))

    /** The same, followed by a second word. */
    private val undecidedThenCha = logProbs(
        mapOf(K to 0.97), blank, mapOf(L to 0.55, M to 0.43), blank, mapOf(L to 0.97), mapOf(CHA to 0.97),
    )
    /** The audio is clear about the non-word: 99 percent against 0.2 percent for the word. */
    private val clearNonWord = logProbs(
        mapOf(K to 0.97), blank, mapOf(L to 0.99, M to 0.002), blank, mapOf(L to 0.97),
    )

    private val model = TableModel(
        words = listOf("कमल", "छ", "कल"),
        bigrams = mapOf(("" to "कमल") to 0.5, ("कमल" to "छ") to 0.8, ("" to "छ") to 0.01, ("" to "कल") to 0.1),
    )

    private fun decoder(
        config: ShrotaDecoderConfig,
        languageModel: NepaliLanguageModel? = model,
        lexicon: ShrotaLexicon? = null,
        userWords: ShrotaLexicon? = null,
        prefixBound: ShrotaPrefixBound? = null,
    ) = ShrotaLexiconDecoder(tokenizer, lexicon, config, languageModel, userWords, prefixBound)

    private val fused = ShrotaDecoderConfig(lmWeight = 0.5f, wordInsertion = 1f)

    private fun assertNear(expected: Double, actual: Double, tolerance: Double = 1e-4) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected but got $actual")

    @Test
    fun `language model settings do nothing when no model is attached`() {
        val plain = ShrotaLexiconDecoder(tokenizer, null)
        val configured = decoder(
            fused.copy(rescoreLmWeight = 1f, endOfSentenceWeight = 1f, contextMaxSilenceMs = 5000),
            languageModel = null,
        )
        for (frames in listOf(undecided, undecidedThenCha, clearNonWord)) {
            assertEquals(plain.decode(frames), configured.decode(frames))
            val request = ShrotaDecodeRequest(frames, frames.frames, isFinal = true, previousText = "कमल")
            assertEquals(plain.decode(frames), configured.decode(request))
        }
        assertEquals("कलल", configured.decode(undecided))
    }

    @Test
    fun `a model with both weights off leaves the result unchanged`() {
        val plain = ShrotaLexiconDecoder(tokenizer, null)
        val attached = decoder(ShrotaDecoderConfig())
        for (frames in listOf(undecided, undecidedThenCha, clearNonWord)) {
            assertEquals(plain.decode(frames), attached.decode(frames))
        }
    }

    @Test
    fun `fusion picks the likely word when the audio is undecided`() {
        assertEquals("कलल", decoder(ShrotaDecoderConfig()).decode(undecided))
        assertEquals("कमल", decoder(fused).decode(undecided))
    }

    @Test
    fun `every finished word adds the weighted probability and the insertion score`() {
        val hypotheses = decoder(fused).decodeNBest(undecidedThenCha, 0, undecidedThenCha.frames, 8)
        assertTrue(hypotheses.size >= 2)
        for (h in hypotheses) {
            assertNear(h.acoustic + h.lexical + 0.5 * h.lmLogProb + 1.0 * h.words, h.score)
        }
        val best = hypotheses.first()
        assertEquals("कमल छ", best.text)
        assertEquals(2, best.words)
        assertNear(ln(0.5) + ln(0.8), best.lmLogProb)
        // The acoustic score is the probability of the text, summed over its alignments.
        assertNear(ln(0.97 * 0.98 * 0.43 * 0.98 * 0.97 * 0.97), best.acoustic, 2e-2)
    }

    @Test
    fun `the language model state belongs to each hypothesis`() {
        val hypotheses = decoder(fused).decodeNBest(undecidedThenCha, 0, undecidedThenCha.frames, 8)
        val known = hypotheses.first { it.text == "कमल छ" }
        val unknown = hypotheses.first { it.text == "कलल छ" }
        // After the known word the second word is likely; after the unknown one it is not.
        assertNear(ln(0.5) + ln(0.8), known.lmLogProb)
        assertNear(UNKNOWN_LOG_PROB + ln(0.01), unknown.lmLogProb)
    }

    @Test
    fun `clear audio wins against the language model`() {
        assertEquals("कलल", decoder(fused).decode(clearNonWord))
    }

    @Test
    fun `a made up name is written when nothing known is close`() {
        val name = logProbs(mapOf(CHA to 0.985), blank, mapOf(M to 0.985), blank, mapOf(L to 0.985))
        assertEquals("छमल", decoder(fused).decode(name))
        assertEquals("छमल", decoder(ShrotaDecoderConfig(rescoreLmWeight = 0.5f)).decode(name))
        assertEquals("छमल", decoder(fused.copy(beamWidth = 32, mergeSameText = true)).decode(name))
    }

    @Test
    fun `an unknown word costs at most the floor so a clear name beats a known neighbour`() {
        // The audio prefers the unknown word by ln(0.99 / 0.002) = 6.2. The model prefers the known
        // one by 0.5 * (ln 0.5 + 12) = 5.7 with the full unknown-word cost, and by much less with a floor.
        // The shorter neighbour is no word here, so that only these two readings compete.
        val names = TableModel(listOf("कमल", "छ"), mapOf(("" to "कमल") to 0.5))
        assertEquals("कलल", decoder(fused, names).decode(clearNonWord))
        assertEquals("कमल", decoder(fused.copy(lmWeight = 0.6f), names).decode(clearNonWord))
        assertEquals("कलल", decoder(fused.copy(lmWeight = 0.6f, lmFloor = -6f), names).decode(clearNonWord))
        val floored = decoder(fused.copy(lmFloor = -6f), names).decodeNBest(clearNonWord, 0, clearNonWord.frames, 4)
        assertNear(-6.0, floored.first { it.text == "कलल" }.lmLogProb)
    }

    @Test
    fun `rescoring ranks the acoustic alternatives with the probability of the whole sentence`() {
        val config = ShrotaDecoderConfig(rescoreLmWeight = 0.5f, rescoreWordInsertion = 1f, endOfSentenceWeight = 0.25f)
        val hypotheses = decoder(config).decodeNBest(undecidedThenCha, 0, undecidedThenCha.frames, 8)
        assertEquals("कमल छ", hypotheses.first().text)
        for (h in hypotheses) {
            // Every state of the table model ends a sentence with probability one half.
            assertNear(h.acoustic + h.lexical + 0.5 * h.lmLogProb + 1.0 * h.words + 0.25 * ln(0.5), h.score)
        }
        assertEquals("कमल छ", decoder(config).decode(undecidedThenCha))
        // The search itself was not helped by the model: without rescoring the non-word stays first.
        assertEquals("कलल छ", decoder(ShrotaDecoderConfig()).decodeNBest(undecidedThenCha, 0, 6, 8).first().text)
    }

    @Test
    fun `a segment that does not end with a pause gets no end of sentence score`() {
        val config = ShrotaDecoderConfig(rescoreLmWeight = 0.5f, endOfSentenceWeight = 1f)
        val ended = decoder(config).decodeNBest(undecided, 0, undecided.frames, 4, endsWithPause = true)
        val cut = decoder(config).decodeNBest(undecided, 0, undecided.frames, 4, endsWithPause = false)
        assertNear(ended.first().score - ln(0.5), cut.first().score)
    }

    @Test
    fun `alternatives are ordered, distinct and start with the decoded text`() {
        val configs = listOf(
            ShrotaDecoderConfig(), fused, fused.copy(mergeSameText = true), fused.copy(beamWidth = 32),
        )
        for (config in configs) {
            val subject = decoder(config, lexicon = { it == "कमल" })
            for (frames in listOf(undecided, undecidedThenCha, clearNonWord)) {
                val hypotheses = subject.decodeNBest(frames, 0, frames.frames, 64)
                assertTrue(hypotheses.isNotEmpty() && hypotheses.size <= config.beamWidth)
                assertEquals(subject.decode(frames), hypotheses.first().text)
                assertEquals(hypotheses.size, hypotheses.map { it.text }.toSet().size)
                for (i in 1 until hypotheses.size) assertTrue(hypotheses[i - 1].score >= hypotheses[i].score)
                val firstTwo = subject.decodeNBest(frames, 0, frames.frames, 2).map { it.text }
                assertEquals(hypotheses.take(2).map { it.text }, firstTwo)
            }
        }
    }

    @Test
    fun `the same text spelled with different pieces is one hypothesis when merging is on`() {
        // Two spellings of one word: (▁क, म, ल) and (▁कम, blank, ल). Neither alone beats (▁क, blank, ल).
        val frames = logProbs(mapOf(K to 0.5, KM to 0.45), mapOf(M to 0.42, 0 to 0.53), mapOf(L to 0.9))
        val separate = decoder(ShrotaDecoderConfig(illFormedPenalty = 0f), languageModel = null)
        val merged = decoder(ShrotaDecoderConfig(illFormedPenalty = 0f, mergeSameText = true), languageModel = null)
        assertEquals("कल", separate.decode(frames))
        assertEquals("कमल", merged.decode(frames))
        val word = merged.decodeNBest(frames, 0, frames.frames, 8).first { it.text == "कमल" }
        assertNear(0.5 * 0.42 * 0.9 + 0.45 * 0.53 * 0.9, exp(word.acoustic), 0.01)
        val single = separate.decodeNBest(frames, 0, frames.frames, 8).first { it.text == "कमल" }
        assertNear(0.45 * 0.53 * 0.9, exp(single.acoustic), 0.01)
    }

    @Test
    fun `spellings that end in different pieces are added up at the end`() {
        // (▁क, मल) and (▁क, म, ल) spell the same word but can not share a beam slot.
        val frames = logProbs(mapOf(K to 0.97), mapOf(ML to 0.5, M to 0.4), mapOf(L to 0.55, 0 to 0.40))
        val merged = decoder(ShrotaDecoderConfig(illFormedPenalty = 0f, mergeSameText = true), languageModel = null)
        val separate = decoder(ShrotaDecoderConfig(illFormedPenalty = 0f), languageModel = null)
        assertEquals("कमलल", separate.decode(frames))
        assertEquals("कमल", merged.decode(frames))
    }

    @Test
    fun `merging never changes what a language model charges`() {
        val frames = logProbs(mapOf(K to 0.5, KM to 0.45), mapOf(M to 0.42, 0 to 0.53), mapOf(L to 0.9))
        val word = decoder(fused.copy(mergeSameText = true)).decodeNBest(frames, 0, frames.frames, 8).first()
        assertEquals("कमल", word.text)
        assertNear(ln(0.5), word.lmLogProb)
        assertNear(word.acoustic + 0.5 * ln(0.5) + 1.0, word.score)
    }

    @Test
    fun `decoding is deterministic and a reused decoder gives the same alternatives`() {
        val config = fused.copy(beamWidth = 16, mergeSameText = true, rescoreLmWeight = 0.7f)
        val first = decoder(config)
        val second = decoder(config)
        repeat(3) {
            for (frames in listOf(undecided, undecidedThenCha, clearNonWord)) {
                val a = first.decodeNBest(frames, 0, frames.frames, 16)
                val b = second.decodeNBest(frames, 0, frames.frames, 16)
                assertEquals(a.map { it.text }, b.map { it.text })
                assertEquals(a.map { it.score }, b.map { it.score })
            }
        }
    }

    @Test
    fun `the words before are context only when the speech went on`() {
        // Only the second word is spoken here. After the first word it is likely, alone it is not.
        val frames = logProbs(mapOf(CHA to 0.5, K to 0.45), blank)
        val subject = decoder(fused.copy(contextMaxSilenceMs = 1000))
        fun request(continuation: Boolean, silenceMs: Int, previous: String = "कमल") =
            ShrotaDecodeRequest(frames, frames.frames, true, continuation, silenceMs, previous)
        assertEquals("कमल", subject.contextOf(request(continuation = true, silenceMs = 0)))
        assertEquals("कमल", subject.contextOf(request(continuation = false, silenceMs = 900)))
        assertEquals("", subject.contextOf(request(continuation = false, silenceMs = 1500)))
        assertEquals("", subject.contextOf(request(continuation = true, silenceMs = 0, previous = "")))
        // By default a pause always starts a new sentence, and a cut segment always continues.
        assertEquals("", decoder(fused).contextOf(request(continuation = false, silenceMs = 0)))
        assertEquals("कमल", decoder(fused).contextOf(request(continuation = true, silenceMs = 0)))

        val withContext = subject.decodeNBest(frames, 0, frames.frames, 4, context = "कमल").first { it.text == "छ" }
        val alone = subject.decodeNBest(frames, 0, frames.frames, 4).first { it.text == "छ" }
        assertNear(ln(0.8), withContext.lmLogProb)
        assertNear(ln(0.01), alone.lmLogProb)
        assertEquals("छ", subject.decode(request(continuation = true, silenceMs = 0)))
        // Only the last words of a long context matter, and unknown context words are harmless.
        assertEquals("छ", subject.decode(request(continuation = true, silenceMs = 0, previous = "यो नयाँ कमल")))
    }

    @Test
    fun `look ahead keeps the start of a likely word that is not a word yet`() {
        // With one beam every letter must survive on its own. "क" and "कल" are words, "कम" is not.
        val letters = TableModel(
            listOf("कमल", "छ", "कल", "क"), mapOf(("" to "कमल") to 0.5, ("" to "कल") to 0.1, ("" to "क") to 0.3),
        )
        val bound = ShrotaPrefixBound { prefix ->
            when {
                "कमल".startsWith(prefix) -> ln(0.5f)
                "कल".startsWith(prefix) -> ln(0.1f)
                else -> ShrotaPrefixBound.NONE
            }
        }
        val narrow = fused.copy(beamWidth = 1, lmWeight = 1f)
        assertEquals("कल", decoder(narrow, letters).decode(undecided))
        // Without a source of bounds, look-ahead is the same as scoring the unfinished word as a word.
        assertEquals("कल", decoder(narrow.copy(partialWord = ShrotaPartialWord.LOOK_AHEAD), letters).decode(undecided))
        val ahead = decoder(narrow.copy(partialWord = ShrotaPartialWord.LOOK_AHEAD), letters, prefixBound = bound)
        assertEquals("कमल", ahead.decode(undecided))
        // Whatever the look-ahead promised, the finished word is charged its real probability.
        val best = ahead.decodeNBest(undecided, 0, undecided.frames, 1).first()
        assertNear(best.acoustic + ln(0.5) + 1.0, best.score)
    }

    @Test
    fun `an unfinished word may also wait until it is finished`() {
        val waiting = decoder(fused.copy(beamWidth = 1, lmWeight = 1f, partialWord = ShrotaPartialWord.NONE))
        val best = waiting.decodeNBest(undecided, 0, undecided.frames, 1).first()
        // The audio decides while the word is unfinished; the finished word is still charged in full.
        assertEquals("कलल", best.text)
        assertNear(best.acoustic + UNKNOWN_LOG_PROB + 1.0, best.score)
    }

    @Test
    fun `previews can be decoded without the language model and with fewer beams`() {
        val subject = decoder(fused.copy(previewLanguageModel = false, previewBeamWidth = 2))
        val preview = ShrotaDecodeRequest(undecided, undecided.frames, isFinal = false)
        val final = ShrotaDecodeRequest(undecided, undecided.frames, isFinal = true)
        model.lookups = 0
        assertEquals("कलल", subject.decode(preview))
        assertEquals(0, model.lookups)
        assertEquals("कमल", subject.decode(final))
        assertTrue(model.lookups > 0)
        assertEquals("कलल", subject.decode(preview))
    }

    @Test
    fun `a word from the user's list gets its own bonus`() {
        val user = ShrotaLexicon { it == "कमल" }
        val plain = ShrotaDecoderConfig()
        assertEquals("कलल", decoder(plain.copy(userWordBonus = 0.3f), languageModel = null).decode(undecided))
        assertEquals("कमल", decoder(plain.copy(userWordBonus = 0.3f), null, userWords = user).decode(undecided))
        assertEquals("कलल", decoder(plain, languageModel = null, userWords = user).decode(undecided))
        // A listed word is preferred over an unlisted one the audio barely favours, never over clear audio.
        assertEquals("कलल", decoder(plain.copy(userWordBonus = 0.3f), null, userWords = user).decode(clearNonWord))
    }

    @Test
    fun `an inflected form the model has not seen is charged through its stem`() {
        val lexicon = object : ShrotaLexicon {
            override fun contains(word: String) = word == "कलल"
            override fun stemOf(word: String) = if (word == "कलल") "कल" else null
        }
        val config = fused.copy(knownWordBonus = 0f, inflectionLogProb = -1f)
        val through = decoder(config, lexicon = lexicon).decodeNBest(undecided, 0, undecided.frames, 4)
        assertNear(ln(0.1) - 1.0, through.first { it.text == "कलल" }.lmLogProb)
        val without = decoder(config.copy(inflectionLogProb = null), lexicon = lexicon)
            .decodeNBest(undecided, 0, undecided.frames, 4)
        assertNear(UNKNOWN_LOG_PROB.toDouble(), without.first { it.text == "कलल" }.lmLogProb)
    }

    @Test
    fun `decodeWithRivals matches decode and keeps only close alternatives`() {
        val subject = decoder(fused)
        val finalReq = ShrotaDecodeRequest(undecided, undecided.frames, isFinal = true)
        val decoded = subject.decodeWithRivals(finalReq)
        assertEquals(subject.decode(finalReq), decoded.text)
        assertTrue(decoded.rivals.all { it.scoreGap in 0.0..1.0 })

        // Speech cut off without a pause gives the same first answer as well.
        val cutReq = ShrotaDecodeRequest(undecided, undecided.frames, isFinal = true, endsWithPause = false)
        assertEquals(subject.decode(cutReq), subject.decodeWithRivals(cutReq).text)

        // Previews never return rivals.
        val previewReq = ShrotaDecodeRequest(undecided, undecided.frames, isFinal = false)
        val preview = subject.decodeWithRivals(previewReq)
        assertEquals(subject.decode(previewReq), preview.text)
        assertTrue(preview.rivals.isEmpty())
    }
}

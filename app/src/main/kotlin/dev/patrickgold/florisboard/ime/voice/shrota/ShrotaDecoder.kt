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

import org.akshar.linguistics.NepaliVoiceContextCorrector
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.numbers.NepaliNumberEngine
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Word knowledge the decoder may consult. The keyboard backs this with its own Nepali dictionary
 * (see `ShrotaAksharLexicon`); the decoder itself knows nothing about where the words come from.
 */
fun interface ShrotaLexicon {
    /** True when [word] is a Nepali word the keyboard knows, in any inflected form. */
    fun contains(word: String): Boolean

    /**
     * The dictionary word that [word] is a regular inflection of (`नेपालको` gives `नेपाल`), or null
     * when [word] is not an inflected form or the lexicon cannot tell. Only used to give an
     * inflected form the language model has never seen the benefit of its stem.
     */
    fun stemOf(word: String): String? = null

    /**
     * Share of the known-word bonus [word] should get: 1 for an ordinary known word, less for a word
     * the lexicon's policy wants favoured less (rare, regional, unverified), 0 for a word that gets
     * none. The decoder multiplies [ShrotaDecoderConfig.knownWordBonus] by it. 0 never forbids a word.
     */
    fun bonusShare(word: String): Float = if (contains(word)) 1f else 0f
}

/**
 * Optional help for the language model while a word is still being spelled: the best natural-log
 * probability any single word that starts with a prefix can have. With it, the first pieces of a
 * long but likely word are not pruned just because they are not a word yet.
 */
fun interface ShrotaPrefixBound {
    /** The bound for words starting with [prefix], or [NONE] when no known word starts with it. */
    fun bound(prefix: CharSequence): Float

    companion object {
        const val NONE: Float = Float.NEGATIVE_INFINITY
    }
}

/**
 * [ShrotaPrefixBound] over the vocabulary of a language model: for a prefix, the highest
 * probability at the start of a sentence of any word that begins with it.
 *
 * The words are kept once, sorted, in one character array, with a range-maximum tree of their
 * scores over them: about 2 characters and 12 bytes a word, no object per word. A lookup is two
 * binary searches and a walk up the tree; it allocates nothing. Immutable after construction.
 */
class ShrotaVocabularyBound private constructor(
    private val text: CharArray,
    private val starts: IntArray,
    private val tree: FloatArray,
    private val leaves: Int,
) : ShrotaPrefixBound {
    /** Number of words indexed. */
    val size: Int get() = starts.size - 1

    override fun bound(prefix: CharSequence): Float {
        var from = firstIndex(prefix, past = false) + leaves
        var to = firstIndex(prefix, past = true) + leaves
        var best = Float.NEGATIVE_INFINITY
        while (from < to) {
            if (from and 1 == 1) best = max(best, tree[from++])
            if (to and 1 == 1) best = max(best, tree[--to])
            from = from ushr 1
            to = to ushr 1
        }
        return if (best == Float.NEGATIVE_INFINITY) ShrotaPrefixBound.NONE else best
    }

    /** The first word that starts with [prefix] or sorts after it; with [past], the first one after them. */
    private fun firstIndex(prefix: CharSequence, past: Boolean): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            val order = compare(mid, prefix)
            if (order < 0 || (past && order == 0)) low = mid + 1 else high = mid
        }
        return low
    }

    /** Negative when word [index] sorts before the words with [prefix], 0 when it is one of them. */
    private fun compare(index: Int, prefix: CharSequence): Int {
        val start = starts[index]
        val length = starts[index + 1] - start
        val shared = if (length < prefix.length) length else prefix.length
        for (k in 0 until shared) {
            val difference = text[start + k] - prefix[k]
            if (difference != 0) return difference
        }
        return if (length >= prefix.length) 0 else -1
    }

    companion object {
        /**
         * The index for dictation with [model], or null when there is no model, when the model is
         * too small to be used ([ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS]), or when the index
         * cannot be built. Null only costs the look-ahead; it never stops a dictation.
         */
        fun forDictation(
            model: NepaliLanguageModel?,
            minWords: Int = ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS,
        ): ShrotaVocabularyBound? {
            if (model == null || model.vocabularySize < minWords) return null
            return try {
                of(model)
            } catch (_: Throwable) {
                null
            }
        }

        /** The index of every word of [model]. Reads the whole vocabulary once: build it off the main thread. */
        fun of(model: NepaliLanguageModel): ShrotaVocabularyBound {
            val words = ArrayList<String>(model.vocabularySize)
            val scores = ArrayList<Float>(model.vocabularySize)
            val start = model.startState
            for (id in 0 until model.vocabularySize) {
                val word = model.wordOf(id) ?: continue
                words.add(word)
                scores.add(model.logProb(start, id))
            }
            val order = words.indices.sortedBy { words[it] }
            val starts = IntArray(words.size + 1)
            for (i in order.indices) starts[i + 1] = starts[i] + words[order[i]].length
            val text = CharArray(starts[words.size])
            var leaves = 1
            while (leaves < words.size) leaves = leaves shl 1
            val tree = FloatArray(leaves * 2) { Float.NEGATIVE_INFINITY }
            for (i in order.indices) {
                val word = words[order[i]]
                word.toCharArray(text, starts[i], 0, word.length)
                tree[leaves + i] = scores[order[i]]
            }
            for (i in leaves - 1 downTo 1) tree[i] = max(tree[2 * i], tree[2 * i + 1])
            return ShrotaVocabularyBound(text, starts, tree, leaves)
        }
    }
}

/** How the language model treats the last word of a hypothesis while it may still grow. */
enum class ShrotaPartialWord {
    /** Scored as if it ended here. Simple, but the start of a long word looks like an unknown word. */
    AS_WORD,

    /** Not scored until it is finished. */
    NONE,

    /** Scored with the best word it can still become ([ShrotaPrefixBound]), or as if it ended here. */
    LOOK_AHEAD,
}

/**
 * Settings of [ShrotaLexiconDecoder]. The defaults are the decoder without a language model: two
 * weights tuned on the FLEURS Nepali `dev` split only and checked on its held-out `test` split
 * (`benchmarks/reports/shrota-asr-accuracy.md`). The language model settings are described in
 * `benchmarks/reports/shrota-decoder-lm.md`; every one of them is neutral by default.
 */
data class ShrotaDecoderConfig(
    /** Prefixes kept after every frame. */
    val beamWidth: Int = 8,
    /** Non-blank pieces expanded per frame, most likely first. */
    val maxTokensPerFrame: Int = 5,
    /** Pieces with a log-probability below this are never expanded. */
    val tokenFloor: Float = -7.0f,
    /** A frame whose blank log-probability is above this only extends the blank path. */
    val blankSkip: Float = -0.002f,
    /** Score added per character of a word the lexicon knows, times [ShrotaLexicon.bonusShare]. */
    val knownWordBonus: Float = 0.15f,
    /** Score removed for every place where a word breaks Devanagari syllable structure. */
    val illFormedPenalty: Float = 2.0f,
    /**
     * Two prefixes that spell the same text with different pieces and end in the same piece are
     * one hypothesis: their probabilities are added and they use one beam slot.
     */
    val mergeSameText: Boolean = false,
    /** Shallow fusion: weight of `ln P(word | words before)` added when a word is finished. 0 is off. */
    val lmWeight: Float = 0f,
    /** Shallow fusion: score added per finished word, to balance what the language model costs. */
    val wordInsertion: Float = 0f,
    /** Shallow fusion: what the last, possibly unfinished word of a hypothesis is charged. */
    val partialWord: ShrotaPartialWord = ShrotaPartialWord.AS_WORD,
    /**
     * The least `ln P` any single word is charged, known or not. It keeps a clearly spoken name
     * the model has never seen writable: an unknown word costs at most `lmWeight * lmFloor`.
     */
    val lmFloor: Float = -20f,
    /**
     * N-best rescoring: when set, the finished hypotheses are ranked with this language model
     * weight instead of [lmWeight] (which may be 0 so that the search itself is purely acoustic).
     */
    val rescoreLmWeight: Float? = null,
    /** N-best rescoring: per-word score that goes with [rescoreLmWeight]. */
    val rescoreWordInsertion: Float = 0f,
    /** N-best rescoring: weight of `ln P(end of sentence)` for a segment that ended with a pause. */
    val endOfSentenceWeight: Float = 0f,
    /**
     * When set, a word the language model does not know but the lexicon recognises as an inflected
     * form is charged `ln P(stem) + inflectionLogProb` instead of the unknown-word score.
     */
    val inflectionLogProb: Float? = null,
    /** Score added per character of a word from the user's own word list. */
    val userWordBonus: Float = 0f,
    /**
     * Score added per character of a Nepali number word (`NepaliNumberEngine.isNumberWord`), on top of
     * [knownWordBonus]. 0 is off. Chosen with [mixedDigitPenalty] on the `dev` takes of the spoken-number
     * set: the largest gain there that does not raise the FLEURS `dev` word error rate, on the whole split
     * or on either half (`benchmarks/reports/shrota-numbers.md`).
     */
    val numberWordBonus: Float = 0.4f,
    /**
     * Score removed for every place where a word joins a digit and a letter in a way Nepali writing does
     * not use (`NepaliNumberEngine.digitLetterBreaks`): `ए१` and `पचा०` cost, `५औँ` and `२०८१मा` do not.
     * 0 is off.
     */
    val mixedDigitPenalty: Float = 4f,
    /**
     * Above 0, a number is written only when the audio decides which number it is. Where the best
     * alternative is a number and another alternative of the same search reads as a different number
     * within this much of its total score, the segment is decoded once more without the two number
     * settings and that answer is kept. 0 is off: one search, as before. Off by default: on the `dev`
     * takes of the spoken-number set it removes most of the wrong numbers the two settings add and part
     * of their gain, and it does not bring wrong numbers down to the count without the settings
     * (`benchmarks/reports/shrota-numbers.md`, section 10). [ShrotaLexiconDecoder.decodeNBest] is not
     * affected.
     */
    val numberRivalMargin: Float = 0f,
    /**
     * The words of the previous segment are the language model's context when the pause between
     * the two was at most this long. A segment cut out of continuous speech always has context.
     * A negative value never carries context across a pause.
     */
    val contextMaxSilenceMs: Int = -1,
    /** Whether previews are decoded with the language model too, or only final text. */
    val previewLanguageModel: Boolean = true,
    /** Beam width for previews. 0 means [beamWidth]. */
    val previewBeamWidth: Int = 0,
) {
    companion object {
        /**
         * The settings used when a language model is loaded: shallow fusion on top of the lexicon
         * bonus, and a bonus for the user's own words. The two fusion weights were chosen on the
         * FLEURS Nepali `dev` split, each half checked against the other, in a region where the
         * neighbouring weights score the same (`benchmarks/reports/shrota-decoder-lm.md`).
         *
         * The unfinished word is scored by look-ahead. That needs a [ShrotaPrefixBound]
         * ([ShrotaVocabularyBound]); a decoder that is given none scores the unfinished word as if
         * it ended there, which is what [ShrotaPartialWord.AS_WORD] does.
         */
        val LANGUAGE_MODEL: ShrotaDecoderConfig = ShrotaDecoderConfig(
            lmWeight = 0.2f,
            wordInsertion = 0.5f,
            partialWord = ShrotaPartialWord.LOOK_AHEAD,
            userWordBonus = 0.2f,
            // Measured with the final model files on the `dev` splits: every number bonus above 0 costs
            // words on FLEURS `dev` half B, so both stay 0 here (`benchmarks/reports/shrota-numbers.md`,
            // section 10).
            numberWordBonus = 0f, mixedDigitPenalty = 0f,
        )

        /**
         * A language model that knows fewer words than this is not used for dictation. Measured: a
         * model of 4,761 words made words outside the lexicon come out wrong more often than it
         * helped, one of 94,301 words did not. Nothing in between was measured; the value is a
         * guard, not a tuned weight.
         */
        const val MIN_LANGUAGE_MODEL_WORDS: Int = 50_000
    }
}

/**
 * One finished alternative of [ShrotaLexiconDecoder.decodeNBest].
 *
 * @property text normalized text with single spaces.
 * @property acoustic natural-log probability the acoustic model gives this text, summed over all
 *   its alignments.
 * @property lexical what the lexicon bonus, the well-formedness penalty and the user word bonus
 *   added.
 * @property lmLogProb `ln P` of the words under the language model, 0 when none is attached.
 * @property words number of words.
 * @property score the total the alternatives are ranked by.
 */
class ShrotaHypothesis(
    val text: String,
    val acoustic: Double,
    val lexical: Double,
    val lmLogProb: Double,
    val words: Int,
    val score: Double,
)

/**
 * CTC prefix beam search that scores whole words while it searches.
 *
 * Greedy decoding picks the single most likely piece per frame and so writes whatever the
 * acoustic model found most likely, even a string that is not a word and even a sequence that is
 * not valid Devanagari (a vowel sign followed by a virama, two vowel signs in a row). This decoder
 * keeps several alternative transcripts alive, adds a small bonus for every word the lexicon
 * knows and a penalty for impossible character sequences, and returns the best total. Nothing is
 * ever replaced blindly: an alternative can only win if the per-frame acoustic evidence for it is
 * nearly as strong as for the greedy path.
 *
 * With a [languageModel] it can also weigh every finished word against the words before it
 * (shallow fusion, [ShrotaDecoderConfig.lmWeight]) and rank the finished alternatives with the
 * probability of the whole word sequence (N-best rescoring,
 * [ShrotaDecoderConfig.rescoreLmWeight]). A word the model does not know is never forbidden: it
 * is charged [NepaliLanguageModel.unknownWordLogProb], limited by [ShrotaDecoderConfig.lmFloor].
 * Without a language model, or with both weights off, the result is exactly the lexicon-only
 * decoder described above.
 *
 * Not thread-safe: use one instance per worker thread.
 */
class ShrotaLexiconDecoder(
    private val tokenizer: ShrotaTokenizer,
    private val lexicon: ShrotaLexicon?,
    val config: ShrotaDecoderConfig = ShrotaDecoderConfig(),
    private val languageModel: NepaliLanguageModel? = null,
    /** Words the user added. They get [ShrotaDecoderConfig.userWordBonus]. */
    private val userWords: ShrotaLexicon? = null,
    private val prefixBound: ShrotaPrefixBound? = null,
) : ShrotaSegmentDecoder {
    companion object {
        private const val NEG = -1e30
        private const val MEMO_LIMIT = 16_384
        private const val NO_WORD = -1
        private const val FNV_OFFSET = -0x340d631b7bdddcdbL
        private const val FNV_PRIME = 0x100000001b3L

        private fun logSumExp(a: Double, b: Double): Double {
            if (a <= NEG) return b
            if (b <= NEG) return a
            return if (a > b) a + ln(1.0 + exp(b - a)) else b + ln(1.0 + exp(a - b))
        }

        private const val OTHER = 0
        private const val CONSONANT = 1
        private const val VOWEL = 2
        private const val SIGN = 3
        private const val VIRAMA = 4
        private const val NUKTA = 5
        private const val BINDU = 6

        private fun classOf(c: Char): Int = when (c) {
            '\u094D' -> VIRAMA
            '\u093C' -> NUKTA
            '\u0901', '\u0902', '\u0903' -> BINDU
            in '\u0915'..'\u0939', in '\u0958'..'\u095F', in '\u0978'..'\u097F' -> CONSONANT
            in '\u0904'..'\u0914', '\u0960', '\u0961', in '\u0972'..'\u0977' -> VOWEL
            in '\u093A'..'\u093B', in '\u093E'..'\u094C', '\u094E', '\u094F', '\u0962', '\u0963' -> SIGN
            else -> OTHER
        }

        /**
         * Number of places where [word] breaks Devanagari syllable structure: a vowel sign, virama
         * or nukta that does not follow a consonant, or a nasal or visarga mark that follows
         * nothing it can sit on. Latin letters, digits and well-formed words score 0.
         */
        fun illFormedCount(word: String): Int {
            var bad = 0
            var previous = OTHER
            for (c in word) {
                val current = classOf(c)
                val ok = when (current) {
                    SIGN -> previous == CONSONANT || previous == NUKTA
                    VIRAMA -> previous == CONSONANT || previous == NUKTA
                    NUKTA -> previous == CONSONANT
                    BINDU -> previous == CONSONANT || previous == VOWEL || previous == SIGN || previous == NUKTA
                    else -> true
                }
                if (!ok) bad++
                previous = current
            }
            return bad
        }
    }

    /** What is known about one word, whatever stands before it. */
    private class WordInfo(val lexical: Float, val lmId: Int, val stemId: Int, val known: Boolean)

    private val vocab = tokenizer.size
    private val model: NepaliLanguageModel? = languageModel
    private val fusion = model != null && config.lmWeight != 0f
    private val rescoring = model != null && config.rescoreLmWeight != null
    private val merging = config.mergeSameText
    private val scoring = lexicon != null || config.illFormedPenalty != 0f || fusion ||
        (userWords != null && config.userWordBonus != 0f) ||
        config.numberWordBonus != 0f || config.mixedDigitPenalty != 0f
    private val guardNumbers = config.numberRivalMargin > 0f &&
        (config.numberWordBonus != 0f || config.mixedDigitPenalty != 0f)

    /** This decoder without the number settings; made when [ShrotaDecoderConfig.numberRivalMargin] first needs it. */
    private var plainDecoder: ShrotaLexiconDecoder? = null
    private val beamCap = max(config.beamWidth, config.previewBeamWidth).coerceAtLeast(1)
    private val tokenCap = config.maxTokensPerFrame.coerceIn(1, vocab - 1)

    // Prefix trie. Node 0 is the empty prefix; every other node is its parent plus one piece.
    private var nodeParent = IntArray(1024)
    private var nodeToken = IntArray(1024)
    private var nodeChild = IntArray(1024)
    private var nodeSibling = IntArray(1024)
    private var nodeSeen = IntArray(1024)
    private var nodeSlot = IntArray(1024)

    /**
     * Score of the finished words of a prefix ([nodeDone]) and of its last word: what it is
     * charged while it may still grow ([nodeCurrent]) and what it costs if it ends here
     * ([nodeComplete]). The two differ only for [ShrotaPartialWord.NONE] and
     * [ShrotaPartialWord.LOOK_AHEAD].
     */
    private var nodeDone = FloatArray(1024)
    private var nodeCurrent = FloatArray(1024)
    private var nodeComplete = FloatArray(1024)

    /** Language model state before the last word, and that word's id ([NO_WORD] when it is empty). */
    private var nodeState = LongArray(if (model != null) 1024 else 0)
    private var nodeWordId = IntArray(if (model != null) 1024 else 0)

    /** Hash of the text of a prefix and the length of its last word, for [ShrotaDecoderConfig.mergeSameText]. */
    private var nodeHash = LongArray(if (merging) 1024 else 0)
    private var nodeWordLength = IntArray(if (merging) 1024 else 0)
    private var nodeCount = 0

    private val beamNode = IntArray(beamCap)
    private val beamBlank = DoubleArray(beamCap)
    private val beamNonBlank = DoubleArray(beamCap)
    private var beams = 0

    private val candCap = beamCap * (tokenCap + 1) + 1
    private val candNode = IntArray(candCap)
    private val candBlank = DoubleArray(candCap)
    private val candNonBlank = DoubleArray(candCap)
    private var candCount = 0

    private val topToken = IntArray(tokenCap)
    private val topValue = FloatArray(tokenCap)
    private val pickSlot = IntArray(beamCap)
    private val pickScore = DoubleArray(beamCap)

    private val mergeSize = if (merging) Integer.highestOneBit(candCap * 4) * 2 else 0
    private val mergeStamp = IntArray(mergeSize)
    private val mergeSlot = IntArray(mergeSize)
    private var mergeRound = 0

    private val wordMemo = HashMap<String, WordInfo>()
    private val boundMemo = HashMap<String, Float>()
    private val wordBuilder = StringBuilder()
    private var pieceStack = IntArray(32)

    /** Set per call: whether this search consults the language model, and its start state. */
    private var fusing = false
    private var startState = 0L

    /** Decodes all frames of [logProbs]. Returns normalized text with single spaces. */
    fun decode(logProbs: ShrotaLogProbs): String = decode(logProbs, 0, logProbs.frames)

    /** Decodes output frames `[fromFrame, toFrame)` only, as final text at the start of a sentence. */
    fun decode(logProbs: ShrotaLogProbs, fromFrame: Int, toFrame: Int): String =
        best(logProbs, fromFrame, toFrame, context = "", isFinal = true, endsWithPause = true)

    /**
     * What the recognizer calls. Previews may be decoded more cheaply than final text
     * ([ShrotaDecoderConfig.previewLanguageModel], [ShrotaDecoderConfig.previewBeamWidth]), and the
     * words of the previous segment are the language model's context when the request says the
     * speech went on ([ShrotaDecoderConfig.contextMaxSilenceMs]).
     */
    override fun decode(request: ShrotaDecodeRequest): String = best(
        request.logProbs, 0, request.frames, contextOf(request), request.isFinal, endsWithPause = request.isFinal,
    )

    override fun decodeWithRivals(request: ShrotaDecodeRequest): ShrotaDecodedSegment {
        if (!request.isFinal || model == null || !fusion) return ShrotaDecodedSegment(decode(request))
        // The same question [decode] asks of final text, so the first answer is the same too.
        val endsWithPause = request.isFinal
        val context = contextOf(request)
        val width = config.beamWidth.coerceIn(1, beamCap)
        search(request.logProbs, 0, request.frames, context, width, useModel = true)
        val list = ranked(endsWithPause, useModel = true)
        val top = list.firstOrNull()
        val contested = guardNumbers && numberIsContested(endsWithPause, useModel = true)
        if (wordMemo.size > MEMO_LIMIT) clearMemos()
        if (contested) {
            val fallback = plain().best(
                request.logProbs, 0, request.frames, context, isFinal = true, endsWithPause = endsWithPause,
            )
            return ShrotaDecodedSegment(fallback)
        }
        if (top == null || top.text.isEmpty()) return ShrotaDecodedSegment("")
        val maxGap = NepaliVoiceContextCorrector.Config.DEFAULT.maxScoreGap
        val maxRivals = NepaliVoiceContextCorrector.Config.DEFAULT.maxRivals
        val rivals = ArrayList<NepaliVoiceContextCorrector.Rival>()
        for (i in 1 until list.size) {
            if (rivals.size >= maxRivals) break
            val alt = list[i]
            val gap = top.score - alt.score
            if (gap > maxGap) break
            if (alt.text.isEmpty() || alt.text == top.text) continue
            rivals.add(NepaliVoiceContextCorrector.Rival(alt.text.split(' '), gap))
        }
        return ShrotaDecodedSegment(top.text, rivals)
    }

    /**
     * The best alternatives for output frames `[fromFrame, toFrame)`, best first, at most [limit]
     * and never two with the same text. [context] is text that was spoken just before, or empty at
     * the start of a sentence. The first entry is what [decode] returns for the same input.
     */
    fun decodeNBest(
        logProbs: ShrotaLogProbs,
        fromFrame: Int,
        toFrame: Int,
        limit: Int,
        context: String = "",
        endsWithPause: Boolean = true,
    ): List<ShrotaHypothesis> {
        search(logProbs, fromFrame, toFrame, context, beamCap, model != null)
        val ranked = ranked(endsWithPause)
        if (wordMemo.size > MEMO_LIMIT) clearMemos()
        return if (ranked.size > limit) ranked.subList(0, max(limit, 0)) else ranked
    }

    /** The text [request] should be decoded after, or empty when it starts a new sentence. */
    fun contextOf(request: ShrotaDecodeRequest): String {
        if (model == null || request.previousText.isEmpty()) return ""
        val carried = request.continuation ||
            (config.contextMaxSilenceMs >= 0 && request.silenceBeforeMs <= config.contextMaxSilenceMs)
        return if (carried) request.previousText else ""
    }

    private fun best(
        logProbs: ShrotaLogProbs,
        fromFrame: Int,
        toFrame: Int,
        context: String,
        isFinal: Boolean,
        endsWithPause: Boolean,
    ): String {
        val useModel = model != null && (isFinal || config.previewLanguageModel)
        val width = if (isFinal || config.previewBeamWidth <= 0) config.beamWidth else config.previewBeamWidth
        search(logProbs, fromFrame, toFrame, context, width.coerceIn(1, beamCap), useModel)
        val text = if (merging || (rescoring && useModel)) {
            ranked(endsWithPause, useModel).firstOrNull()?.text ?: ""
        } else {
            // Exactly the lexicon-only decoder: the first of the best totals wins.
            var best = 0
            var bestScore = NEG * 2
            for (i in 0 until beams) {
                val node = beamNode[i]
                val score = logSumExp(beamBlank[i], beamNonBlank[i]) + nodeDone[node] + nodeComplete[node]
                if (score > bestScore) {
                    bestScore = score
                    best = node
                }
            }
            textOfNode(best)
        }
        val contested = guardNumbers && numberIsContested(endsWithPause, useModel)
        if (wordMemo.size > MEMO_LIMIT) clearMemos()
        return if (contested) plain().best(logProbs, fromFrame, toFrame, context, isFinal, endsWithPause) else text
    }

    private fun plain(): ShrotaLexiconDecoder = plainDecoder ?: ShrotaLexiconDecoder(
        tokenizer, lexicon, config.copy(numberWordBonus = 0f, mixedDigitPenalty = 0f, numberRivalMargin = 0f),
        languageModel, userWords, prefixBound,
    ).also { plainDecoder = it }

    /**
     * Whether the best alternative of the search that just ran is a number while another alternative
     * within [ShrotaDecoderConfig.numberRivalMargin] of its score reads as a different number.
     */
    private fun numberIsContested(endsWithPause: Boolean, useModel: Boolean): Boolean {
        val list = ranked(endsWithPause, useModel)
        val top = list.firstOrNull() ?: return false
        val reading = numberReading(top.text) ?: return false
        for (i in 1 until list.size) {
            val other = list[i]
            if (top.score - other.score >= config.numberRivalMargin) break
            val otherReading = numberReading(other.text) ?: continue
            if (otherReading != reading) return true
        }
        return false
    }

    /** The value of every word of [text] when each of them is a number in words or digits, else null. */
    private fun numberReading(text: String): List<Long>? {
        if (text.isEmpty()) return null
        val values = ArrayList<Long>()
        for (word in text.split(' ')) values.add(NepaliNumberEngine.valueOf(word) ?: return null)
        return values
    }

    private fun clearMemos() {
        wordMemo.clear()
        boundMemo.clear()
    }

    /** Runs the beam search and leaves the surviving prefixes in the beam arrays, best first. */
    private fun search(
        logProbs: ShrotaLogProbs,
        fromFrame: Int,
        toFrame: Int,
        context: String,
        width: Int,
        useModel: Boolean,
    ) {
        require(logProbs.vocab == vocab) { "Model vocab ${logProbs.vocab} != tokenizer $vocab" }
        require(fromFrame >= 0 && toFrame <= logProbs.frames) { "Frame range outside the tensor" }
        val data = logProbs.data
        fusing = fusion && useModel
        startState = if (model != null && useModel) stateAfter(context) else 0L
        nodeCount = 0
        newNode(parent = -1, token = -1)
        beamNode[0] = 0
        beamBlank[0] = 0.0
        beamNonBlank[0] = NEG
        beams = 1

        for (t in fromFrame until toFrame) {
            val base = t * vocab
            val blank = data[base + ShrotaTokenizer.BLANK]
            if (blank > config.blankSkip) {
                // Certain silence between pieces: no prefix can change or overtake another.
                for (i in 0 until beams) {
                    beamBlank[i] = logSumExp(beamBlank[i], beamNonBlank[i]) + blank
                    beamNonBlank[i] = NEG
                }
                continue
            }
            val tokens = selectTokens(data, base)
            val stamp = t + 1
            candCount = 0
            for (i in 0 until beams) {
                val node = beamNode[i]
                val pBlank = beamBlank[i]
                val pNonBlank = beamNonBlank[i]
                val total = logSumExp(pBlank, pNonBlank)
                val last = nodeToken[node]
                val stay = slotOf(node, stamp)
                candBlank[stay] = logSumExp(candBlank[stay], total + blank)
                for (k in 0 until tokens) {
                    val token = topToken[k]
                    val value = topValue[k].toDouble()
                    val child = slotOf(childOf(node, token), stamp)
                    if (token == last) {
                        // A repeat without a blank in between extends the same piece.
                        candNonBlank[stay] = logSumExp(candNonBlank[stay], pNonBlank + value)
                        candNonBlank[child] = logSumExp(candNonBlank[child], pBlank + value)
                    } else {
                        candNonBlank[child] = logSumExp(candNonBlank[child], total + value)
                    }
                }
            }
            if (merging) mergeCandidates()
            beams = keepBest(width)
        }
    }

    /** The language model state after the words of [context], which may be empty. */
    private fun stateAfter(context: String): Long {
        val lm = model ?: return 0L
        var state = lm.startState
        if (context.isEmpty()) return state
        // Only the last words can matter to an n-gram model.
        val words = context.split(' ').filter { it.isNotEmpty() }
        for (word in words.subList(max(0, words.size - max(lm.order - 1, 1)), words.size)) {
            state = lm.nextState(state, lm.wordId(word))
        }
        return state
    }

    /** Fills [topToken] and [topValue] with the most likely non-blank pieces of one frame. */
    private fun selectTokens(data: FloatArray, base: Int): Int {
        var count = 0
        val floor = config.tokenFloor
        for (v in 1 until vocab) {
            val value = data[base + v]
            if (value <= floor) continue
            if (count == tokenCap && value <= topValue[count - 1]) continue
            var pos = if (count < tokenCap) count++ else tokenCap - 1
            while (pos > 0 && value > topValue[pos - 1]) {
                topValue[pos] = topValue[pos - 1]
                topToken[pos] = topToken[pos - 1]
                pos--
            }
            topValue[pos] = value
            topToken[pos] = v
        }
        return count
    }

    private fun slotOf(node: Int, stamp: Int): Int {
        if (nodeSeen[node] == stamp) return nodeSlot[node]
        val slot = candCount++
        nodeSeen[node] = stamp
        nodeSlot[node] = slot
        candNode[slot] = node
        candBlank[slot] = NEG
        candNonBlank[slot] = NEG
        return slot
    }

    /**
     * Adds up candidates that are the same hypothesis reached through different pieces: the same
     * text and the same last piece, so the CTC recursion cannot tell them apart from here on. The
     * first one keeps the sum and the others are emptied. Texts are compared by a 64-bit hash.
     */
    private fun mergeCandidates() {
        mergeRound++
        val mask = mergeSize - 1
        for (slot in 0 until candCount) {
            val node = candNode[slot]
            val hash = nodeHash[node]
            val token = nodeToken[node]
            var at = ((hash xor (hash ushr 29)) * 31 + token).toInt() and mask
            while (true) {
                if (mergeStamp[at] != mergeRound) {
                    mergeStamp[at] = mergeRound
                    mergeSlot[at] = slot
                    break
                }
                val first = mergeSlot[at]
                val other = candNode[first]
                if (nodeHash[other] == hash && nodeToken[other] == token) {
                    candBlank[first] = logSumExp(candBlank[first], candBlank[slot])
                    candNonBlank[first] = logSumExp(candNonBlank[first], candNonBlank[slot])
                    candBlank[slot] = NEG
                    candNonBlank[slot] = NEG
                    break
                }
                at = (at + 1) and mask
            }
        }
    }

    private fun keepBest(width: Int): Int {
        var kept = 0
        for (slot in 0 until candCount) {
            val node = candNode[slot]
            val acoustic = logSumExp(candBlank[slot], candNonBlank[slot])
            if (merging && acoustic <= NEG) continue
            val score = acoustic + nodeDone[node] + nodeCurrent[node]
            if (kept == width && score <= pickScore[kept - 1]) continue
            var pos = if (kept < width) kept++ else width - 1
            while (pos > 0 && score > pickScore[pos - 1]) {
                pickScore[pos] = pickScore[pos - 1]
                pickSlot[pos] = pickSlot[pos - 1]
                pos--
            }
            pickScore[pos] = score
            pickSlot[pos] = slot
        }
        for (i in 0 until kept) {
            val slot = pickSlot[i]
            beamNode[i] = candNode[slot]
            beamBlank[i] = candBlank[slot]
            beamNonBlank[i] = candNonBlank[slot]
        }
        return kept
    }

    private fun childOf(node: Int, token: Int): Int {
        var child = nodeChild[node]
        while (child != -1) {
            if (nodeToken[child] == token) return child
            child = nodeSibling[child]
        }
        child = newNode(node, token)
        nodeSibling[child] = nodeChild[node]
        nodeChild[node] = child
        val startsWord = tokenizer.startsWord(token)
        if (merging) hashChild(node, child, token, startsWord)
        if (scoring) {
            // A piece that starts a word finishes the word before it.
            nodeDone[child] = if (startsWord) nodeDone[node] + nodeComplete[node] else nodeDone[node]
            if (fusing) {
                val wordId = nodeWordId[node]
                nodeState[child] = if (startsWord && wordId != NO_WORD) {
                    model!!.nextState(nodeState[node], wordId)
                } else {
                    nodeState[node]
                }
            }
            scoreLastWord(child)
        }
        return child
    }

    private fun hashChild(node: Int, child: Int, token: Int, startsWord: Boolean) {
        var hash = nodeHash[node]
        var length = nodeWordLength[node]
        if (startsWord && length > 0) {
            hash = (hash xor ' '.code.toLong()) * FNV_PRIME
            length = 0
        }
        val text = tokenizer.bareText(token)
        for (c in text) hash = (hash xor c.code.toLong()) * FNV_PRIME
        nodeHash[child] = hash
        nodeWordLength[child] = length + text.length
    }

    /** Sets what the last word of the prefix at [node] is charged, now and if it ends here. */
    private fun scoreLastWord(node: Int) {
        val word = currentWord(node)
        if (word.isEmpty()) {
            nodeCurrent[node] = 0f
            nodeComplete[node] = 0f
            if (fusing) nodeWordId[node] = NO_WORD
            return
        }
        val info = wordInfo(word)
        if (!fusing) {
            nodeCurrent[node] = info.lexical
            nodeComplete[node] = info.lexical
            return
        }
        nodeWordId[node] = info.lmId
        val asWord = config.lmWeight * wordLogProb(nodeState[node], info, word) + config.wordInsertion
        nodeComplete[node] = info.lexical + asWord
        nodeCurrent[node] = info.lexical + when (config.partialWord) {
            ShrotaPartialWord.AS_WORD -> asWord
            ShrotaPartialWord.NONE -> 0f
            ShrotaPartialWord.LOOK_AHEAD -> max(asWord, lookAhead(word))
        }
    }

    /** The most a word starting with [prefix] can be worth, or a very low value when there is none. */
    private fun lookAhead(prefix: String): Float {
        val source = prefixBound ?: return Float.NEGATIVE_INFINITY
        val bound = boundMemo.getOrPut(prefix) { source.bound(prefix) }
        if (bound == ShrotaPrefixBound.NONE) return Float.NEGATIVE_INFINITY
        return config.lmWeight * max(bound, config.lmFloor) + config.wordInsertion
    }

    /** `ln P(word | state)`, never below [ShrotaDecoderConfig.lmFloor]. */
    private fun wordLogProb(state: Long, info: WordInfo, word: String): Float {
        val lm = model!!
        val logProb = when {
            info.lmId != NepaliLanguageModel.UNKNOWN -> lm.logProb(state, info.lmId)
            info.stemId != NepaliLanguageModel.UNKNOWN -> max(
                lm.logProb(state, info.stemId) + config.inflectionLogProb!!, lm.unknownWordLogProb(state, word),
            )
            else -> lm.unknownWordLogProb(state, word)
        }
        return max(logProb, config.lmFloor)
    }

    private fun newNode(parent: Int, token: Int): Int {
        if (nodeCount == nodeParent.size) grow()
        val id = nodeCount++
        nodeParent[id] = parent
        nodeToken[id] = token
        nodeChild[id] = -1
        nodeSibling[id] = -1
        nodeSeen[id] = 0
        nodeDone[id] = 0f
        nodeCurrent[id] = 0f
        nodeComplete[id] = 0f
        if (model != null) {
            nodeState[id] = startState
            nodeWordId[id] = NO_WORD
        }
        if (merging) {
            nodeHash[id] = FNV_OFFSET
            nodeWordLength[id] = 0
        }
        return id
    }

    private fun grow() {
        val size = nodeParent.size * 2
        nodeParent = nodeParent.copyOf(size)
        nodeToken = nodeToken.copyOf(size)
        nodeChild = nodeChild.copyOf(size)
        nodeSibling = nodeSibling.copyOf(size)
        nodeSeen = nodeSeen.copyOf(size)
        nodeSlot = nodeSlot.copyOf(size)
        nodeDone = nodeDone.copyOf(size)
        nodeCurrent = nodeCurrent.copyOf(size)
        nodeComplete = nodeComplete.copyOf(size)
        if (model != null) {
            nodeState = nodeState.copyOf(size)
            nodeWordId = nodeWordId.copyOf(size)
        }
        if (merging) {
            nodeHash = nodeHash.copyOf(size)
            nodeWordLength = nodeWordLength.copyOf(size)
        }
    }

    /** The last word of the prefix ending at [node], which may still be growing. */
    private fun currentWord(node: Int): String {
        var depth = 0
        var cursor = node
        while (cursor > 0) {
            if (depth == pieceStack.size) pieceStack = pieceStack.copyOf(depth * 2)
            val token = nodeToken[cursor]
            pieceStack[depth++] = token
            if (tokenizer.startsWord(token)) break
            cursor = nodeParent[cursor]
        }
        wordBuilder.setLength(0)
        for (i in depth - 1 downTo 0) wordBuilder.append(tokenizer.bareText(pieceStack[i]))
        return wordBuilder.toString()
    }

    private fun wordInfo(word: String): WordInfo {
        wordMemo[word]?.let { return it }
        val bad = illFormedCount(word)
        var lexical = -config.illFormedPenalty * bad
        val share = if (bad != 0 || lexicon == null) 0f else lexicon.bonusShare(word)
        val known = share > 0f
        if (known) lexical += config.knownWordBonus * word.length * share
        if (config.userWordBonus != 0f && userWords != null && userWords.contains(word)) {
            lexical += config.userWordBonus * word.length
        }
        if (config.numberWordBonus != 0f && bad == 0 && NepaliNumberEngine.isNumberWord(word)) {
            lexical += config.numberWordBonus * word.length
        }
        if (config.mixedDigitPenalty != 0f) {
            lexical -= config.mixedDigitPenalty * NepaliNumberEngine.digitLetterBreaks(word)
        }
        var lmId = NepaliLanguageModel.UNKNOWN
        var stemId = NepaliLanguageModel.UNKNOWN
        val lm = model
        if (lm != null) {
            lmId = lm.wordId(word)
            if (lmId == NepaliLanguageModel.UNKNOWN && known && config.inflectionLogProb != null) {
                lexicon!!.stemOf(word)?.let { stem -> if (stem != word) stemId = lm.wordId(stem) }
            }
        }
        val info = WordInfo(lexical, lmId, stemId, known)
        wordMemo[word] = info
        return info
    }

    private class Finished(val text: String, var acoustic: Double, var search: Double)

    /**
     * The surviving prefixes as finished alternatives, best first. Prefixes with the same text
     * are one alternative: with [ShrotaDecoderConfig.mergeSameText] their probabilities are added,
     * otherwise the better one is kept, as the plain search does.
     */
    private fun ranked(endsWithPause: Boolean, useModel: Boolean = model != null): List<ShrotaHypothesis> {
        val byText = LinkedHashMap<String, Finished>()
        for (i in 0 until beams) {
            val node = beamNode[i]
            val acoustic = logSumExp(beamBlank[i], beamNonBlank[i])
            val search = acoustic + nodeDone[node] + nodeComplete[node]
            val text = textOfNode(node)
            val seen = byText[text]
            when {
                seen == null -> byText[text] = Finished(text, acoustic, search)
                merging -> {
                    val sum = logSumExp(seen.acoustic, acoustic)
                    seen.search += sum - seen.acoustic
                    seen.acoustic = sum
                }
                search > seen.search -> {
                    seen.acoustic = acoustic
                    seen.search = search
                }
            }
        }
        val lm = if (useModel) model else null
        val rescore = if (rescoring && lm != null) config.rescoreLmWeight else null
        val out = ArrayList<ShrotaHypothesis>(byText.size)
        for (finished in byText.values) {
            var lexical = 0.0
            var lmLogProb = 0.0
            var words = 0
            var state = startState
            if (finished.text.isNotEmpty()) for (word in finished.text.split(' ')) {
                val info = wordInfo(word)
                lexical += info.lexical
                words++
                if (lm != null) {
                    lmLogProb += wordLogProb(state, info, word)
                    state = lm.nextState(state, info.lmId)
                }
            }
            var score = finished.search
            if (rescore != null) {
                score = finished.acoustic + lexical + rescore * lmLogProb + config.rescoreWordInsertion * words
                if (endsWithPause && config.endOfSentenceWeight != 0f) {
                    score += config.endOfSentenceWeight * max(lm!!.logProbEnd(state), config.lmFloor)
                }
            }
            out.add(ShrotaHypothesis(finished.text, finished.acoustic, lexical, lmLogProb, words, score))
        }
        // Stable: equal totals stay in search order, so the result never depends on hash order.
        out.sortWith { a, b -> b.score.compareTo(a.score) }
        return out
    }

    private fun textOfNode(node: Int): String {
        var depth = 0
        var cursor = node
        while (cursor > 0) {
            depth++
            cursor = nodeParent[cursor]
        }
        val ids = IntArray(depth)
        cursor = node
        for (i in depth - 1 downTo 0) {
            ids[i] = nodeToken[cursor]
            cursor = nodeParent[cursor]
        }
        return tokenizer.textOf(ids)
    }
}

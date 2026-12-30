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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Acoustic model: `frames` rows of [ShrotaFeatures.NUM_MELS] features in, CTC log-probs out. */
interface ShrotaAcousticModel : AutoCloseable {
    fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs
}

/** All durations are counted in 16 kHz samples so behavior is deterministic and testable. */
data class ShrotaRecognizerConfig(
    /** A segment that reaches this length without a pause is split between two words. */
    val maxSegmentSamples: Int = 20 * ShrotaFeatures.SAMPLE_RATE,
    /** Trailing silence that finalizes the current segment. */
    val endpointSilenceSamples: Int = 700 * ShrotaFeatures.SAMPLE_RATE / 1000,
    /** New audio required between two preview decodes of the same segment. */
    val partialIntervalSamples: Int = 800 * ShrotaFeatures.SAMPLE_RATE / 1000,
    /** Silence kept in front of speech so word onsets are not clipped. */
    val prerollSamples: Int = 320 * ShrotaFeatures.SAMPLE_RATE / 1000,
    /** How far back from the end a forced split may look for a word boundary. */
    val splitSearchSamples: Int = 6 * ShrotaFeatures.SAMPLE_RATE,
    /** Speech blocks (20 ms each) required before a segment is worth decoding. */
    val minSpeechBlocks: Int = 8,
    /**
     * Absolute RMS floor (full scale = 1.0) below which a block is never speech: -66 dBFS. It is
     * this low because the model still understands speech recorded 30 dB quieter than usual, and
     * a detector that ignores it throws those words away.
     */
    val minSpeechRms: Float = 0.0005f,
    /** A block starts speech when it is this many times louder than the background noise. */
    val speechOnRatio: Float = 1.6f,
    /** Once speech has started, a block continues it while it is this many times louder. */
    val speechOffRatio: Float = 1.3f,
    /**
     * A second of sound whose loudest 20 ms block is at most this many times its quietest is
     * steady background noise, not speech. Steady noise stays below 1.4; speech in noise as
     * loud as itself still exceeds 1.5 in all but a few windows.
     */
    val steadyNoiseRatio: Float = 1.5f,
    /**
     * A preview is skipped until this many times the duration of the last decode has passed, so
     * previews never take more than about one third of the processor on a slow phone.
     */
    val previewCostFactor: Int = 3,
)

sealed interface ShrotaResult {
    /** Nothing new to show. */
    data object None : ShrotaResult

    /** Preview of the segment still being spoken. It may change and must never be committed. */
    data class Partial(val text: String) : ShrotaResult

    /**
     * Final text of a finished segment. Empty when the segment held no recognizable speech.
     * [silenceBeforeMs] is the pause between the previous non-empty segment's last speech and
     * this segment's first speech (0 for the first segment). [forcedSplit] is true when this
     * segment continues the previous one without a pause because that one grew too long.
     */
    data class Final(
        val text: String,
        val silenceBeforeMs: Int = 0,
        val forcedSplit: Boolean = false,
    ) : ShrotaResult
}

/**
 * What the recognizer asks a [ShrotaSegmentDecoder] to write down: the model output of the segment
 * so far, and what is known about where it stands in the dictation.
 *
 * @property logProbs model output; only the first [frames] rows belong to the request.
 * @property isFinal false for a preview of a segment that is still being spoken.
 * @property continuation true when the segment continues the previous one without a pause.
 * @property silenceBeforeMs pause between the previous segment's last speech and this one's first.
 * @property previousText final text of the previous non-empty segment of this dictation, or empty.
 * @property endsWithPause true when the speaker stopped after the last frame (never for a preview
 *   or for the first part of a segment that was cut because it grew too long).
 */
class ShrotaDecodeRequest(
    val logProbs: ShrotaLogProbs,
    val frames: Int,
    val isFinal: Boolean,
    val continuation: Boolean = false,
    val silenceBeforeMs: Int = 0,
    val previousText: String = "",
    val endsWithPause: Boolean = isFinal,
)

/** One decoded segment: its best transcript and optional close rivals from the beam search. */
class ShrotaDecodedSegment(
    val text: String,
    val rivals: List<NepaliVoiceContextCorrector.Rival> = emptyList(),
)

/** Turns the model output of one segment into text. [ShrotaLexiconDecoder] is the shipped one. */
fun interface ShrotaSegmentDecoder {
    /** Normalized text with single spaces for the first `request.frames` output frames. */
    fun decode(request: ShrotaDecodeRequest): String

    /** Same as [decode], optionally returning close alternative hypotheses for a second pass. */
    fun decodeWithRivals(request: ShrotaDecodeRequest): ShrotaDecodedSegment = ShrotaDecodedSegment(decode(request))
}

/**
 * Turns a live microphone stream into finalized Nepali text segments using Shrota's offline
 * Conformer-CTC model.
 *
 * Audio accumulates in a bounded in-memory segment. While the user speaks, the whole segment is
 * re-decoded periodically for a preview ([ShrotaResult.Partial]). The segment is finalized
 * ([ShrotaResult.Final]) after a pause. A segment that reaches the maximum length is cut between
 * two words, at the quietest point between the two places where the model emitted them, so no
 * word is cut in half, lost or written twice. Finalized text is never revised, and audio is
 * dropped as soon as it is no longer needed. Nothing is written to disk.
 *
 * Not thread-safe: confine each instance to one worker thread.
 */
class ShrotaRecognizer(
    private val model: ShrotaAcousticModel,
    private val features: ShrotaFeatures,
    private val tokenizer: ShrotaTokenizer,
    private val boundaryRules: ShrotaBoundaryRules,
    private val config: ShrotaRecognizerConfig = ShrotaRecognizerConfig(),
    /** Lexicon-aware decoder for previews and final text. Null means plain greedy decoding. */
    private val decoder: ShrotaSegmentDecoder? = null,
    private val nanoTime: () -> Long = System::nanoTime,
    /** Optional worker-thread context repair for finalized segments (off when null). */
    private val contextRepair: (
        (text: String, rivals: List<NepaliVoiceContextCorrector.Rival>, context: String) -> String
    )? = null,
) {
    companion object {
        /** Energy analysis block: 20 ms. */
        const val BLOCK = 320

        /** Largest chunk [accept] takes in one call. */
        const val MAX_CHUNK = ShrotaFeatures.SAMPLE_RATE

        /** Chunk size the keyboard reads from the microphone and feeds to [accept]: 50 ms. */
        const val CAPTURE_CHUNK = ShrotaFeatures.SAMPLE_RATE / 20

        /** Audio samples per model output frame (four 10 ms feature frames). */
        const val FRAME_SAMPLES = 4 * ShrotaFeatures.HOP

        private const val MIN_DECODE_FRAMES = 20
        private const val SILENCE_TRIM_SLACK = ShrotaFeatures.SAMPLE_RATE
        private const val FORCED_SPLIT_GUARD = ShrotaFeatures.SAMPLE_RATE / 2
        private const val NOISE_FLOOR_START = 0.0007f
        private const val NOISE_FLOOR_MIN = 1e-4f
        private const val NOISE_FLOOR_MAX = 0.3f

        /** One second of blocks: the window used to tell steady noise from speech. */
        private const val STEADY_BLOCKS = 50
        private const val NANOS_PER_SAMPLE = 1_000_000_000L / ShrotaFeatures.SAMPLE_RATE
    }

    private val capacity = config.maxSegmentSamples + 2 * MAX_CHUNK
    private val pcm = FloatArray(capacity)
    private var length = 0

    private val mel = FloatArray(ShrotaFeatures.frameCount(capacity) * ShrotaFeatures.NUM_MELS)
    private var melFrames = 0

    private val blockRms = FloatArray(capacity / BLOCK + 1)
    private val blockSpeech = BooleanArray(capacity / BLOCK + 1)
    private var blocks = 0
    private var noiseFloor = NOISE_FLOOR_START
    private var speechRun = 0
    private var inSpeech = false

    private var speechBlocks = 0
    private var firstSpeechStart = 0
    private var lastSpeechEnd = 0
    private var lengthAtLastDecode = 0
    private var lastDecodeNanos = 0L

    /** True while the segment continues one that was split without a pause. */
    private var continuation = false

    /** Samples removed from the front of the buffer since the session started. */
    private var dropped = 0L

    /** Session position where the last non-empty segment's speech ended, or -1. */
    private var previousSpeechEnd = -1L

    /** Final text of the last non-empty segment of this session: context for the decoder. */
    private var previousText = ""

    private var alignIds = IntArray(capacity / FRAME_SAMPLES + 2)
    private var alignFrames = IntArray(capacity / FRAME_SAMPLES + 2)

    /** Samples received since the last block classified as speech (across segments). */
    var samplesSinceSpeech: Long = 0
        private set

    /** RMS of the most recent 20 ms block. */
    @Volatile
    var level: Float = 0f
        private set

    /** Appends up to [MAX_CHUNK] 16-bit mono samples. Call [step] after every chunk. */
    fun accept(samples: ShortArray, count: Int) {
        require(count in 0..MAX_CHUNK && count <= samples.size) { "Chunk too large" }
        check(length + count <= capacity) { "step() must run after every accept()" }
        for (i in 0 until count) pcm[length + i] = samples[i] / 32768f
        length += count
        while ((blocks + 1) * BLOCK <= length) classifyBlock()
    }

    private fun classifyBlock() {
        val start = blocks * BLOCK
        var sum = 0.0
        for (i in start until start + BLOCK) sum += pcm[i] * pcm[i]
        val rms = sqrt(sum / BLOCK).toFloat()
        val ratio = if (inSpeech) config.speechOffRatio else config.speechOnRatio
        val isSpeech = rms > max(config.minSpeechRms, noiseFloor * ratio)
        inSpeech = isSpeech
        noiseFloor = if (isSpeech) noiseFloor * 1.0005f else 0.95f * noiseFloor + 0.05f * rms
        noiseFloor = min(max(noiseFloor, NOISE_FLOOR_MIN), NOISE_FLOOR_MAX)
        blockRms[blocks] = rms
        blockSpeech[blocks] = isSpeech
        blocks++
        level = rms
        if (isSpeech) {
            if (speechBlocks == 0) firstSpeechStart = start
            speechBlocks++
            speechRun++
            lastSpeechEnd = blocks * BLOCK
            samplesSinceSpeech = 0
            if (speechRun >= STEADY_BLOCKS) releaseSteadyNoise()
        } else {
            speechRun = 0
            samplesSinceSpeech += BLOCK
        }
    }

    /**
     * A full second that was classified as speech but whose loudness barely changed is steady
     * background noise (a fan, traffic, a noisier room than a moment ago), not speech. Without
     * this the detector would stay stuck on "speech" and never find the end of a sentence.
     */
    private fun releaseSteadyNoise() {
        val from = blocks - STEADY_BLOCKS
        if (from < 0) return
        var low = blockRms[from]
        var high = low
        for (b in from + 1 until blocks) {
            low = min(low, blockRms[b])
            high = max(high, blockRms[b])
        }
        if (high > low * config.steadyNoiseRatio) return
        var sum = 0f
        for (b in from until blocks) sum += blockRms[b]
        noiseFloor = min(sum / STEADY_BLOCKS, NOISE_FLOOR_MAX)
        for (b in from until blocks) blockSpeech[b] = false
        speechRun = 0
        inSpeech = false
        samplesSinceSpeech += STEADY_BLOCKS.toLong() * BLOCK
        recountSpeech()
    }

    private fun recountSpeech() {
        speechBlocks = 0
        firstSpeechStart = 0
        lastSpeechEnd = 0
        for (b in 0 until blocks) {
            if (blockSpeech[b]) {
                if (speechBlocks == 0) firstSpeechStart = b * BLOCK
                speechBlocks++
                lastSpeechEnd = (b + 1) * BLOCK
            }
        }
    }

    /**
     * Advances segmentation after new audio. [allowPartial] should be false while the caller is
     * behind real time so preview decodes never delay finalization.
     */
    fun step(allowPartial: Boolean = true): ShrotaResult {
        if (speechBlocks == 0 && !continuation) {
            // Only silence so far: keep a short pre-roll and drop the rest.
            if (length > config.prerollSamples + SILENCE_TRIM_SLACK) dropLeading(length - config.prerollSamples)
            return ShrotaResult.None
        }
        if (length - lastSpeechEnd >= config.endpointSilenceSamples) {
            val result = finalResult(if (worthDecoding()) decode(length, isFinal = true) else "", lastSpeechEnd)
            dropLeading(length - min(config.prerollSamples, length - lastSpeechEnd))
            continuation = false
            return result
        }
        if (length >= config.maxSegmentSamples) return forcedSplit()
        val newAudio = length - lengthAtLastDecode
        val due = newAudio >= config.partialIntervalSamples &&
            newAudio * NANOS_PER_SAMPLE >= lastDecodeNanos * config.previewCostFactor
        if (allowPartial && due && worthDecoding()) return ShrotaResult.Partial(decode(length, isFinal = false))
        return ShrotaResult.None
    }

    /** Finalizes whatever is buffered (the user pressed stop) and clears the segment. */
    fun finish(): ShrotaResult.Final {
        val result = finalResult(if (worthDecoding()) decode(length, isFinal = true) else "", lastSpeechEnd)
        reset()
        return result
    }

    /** Discards all buffered audio without decoding (cancel) and starts a new session. */
    fun reset() {
        java.util.Arrays.fill(pcm, 0, length, 0f)
        length = 0
        melFrames = 0
        blocks = 0
        speechBlocks = 0
        speechRun = 0
        inSpeech = false
        firstSpeechStart = 0
        lastSpeechEnd = 0
        lengthAtLastDecode = 0
        lastDecodeNanos = 0L
        continuation = false
        dropped = 0L
        previousSpeechEnd = -1L
        previousText = ""
        noiseFloor = NOISE_FLOOR_START
        samplesSinceSpeech = 0
        level = 0f
    }

    /** A continued segment is known to hold words, however little energy the detector saw. */
    private fun worthDecoding(): Boolean = continuation || speechBlocks >= config.minSpeechBlocks

    /** Pause between the previous non-empty segment's last speech and this segment's first. */
    private fun silenceBeforeMs(): Int {
        val start = dropped + firstSpeechStart
        val silence = if (continuation || previousSpeechEnd < 0) 0L else max(0L, start - previousSpeechEnd)
        return (silence * 1000 / ShrotaFeatures.SAMPLE_RATE).toInt()
    }

    private fun finalResult(text: String, speechEnd: Int): ShrotaResult.Final {
        val result = ShrotaResult.Final(
            text = text,
            silenceBeforeMs = silenceBeforeMs(),
            forcedSplit = continuation && text.isNotEmpty(),
        )
        if (text.isNotEmpty()) {
            previousSpeechEnd = dropped + speechEnd
            previousText = text
        }
        return result
    }

    /**
     * Cuts a segment that reached the maximum length. The whole segment is decoded once; the cut
     * goes to the quietest 20 ms between the last piece of one word and the first piece of the
     * next. Words before the cut are final and their audio is dropped; the audio after the cut
     * starts the next segment. No audio is ever decoded into text twice.
     */
    private fun forcedSplit(): ShrotaResult.Final {
        val logProbs = logProbs(length)
        var cut = -1
        var cutFrame = 0
        if (logProbs != null) {
            if (alignIds.size < logProbs.frames) {
                alignIds = IntArray(logProbs.frames)
                alignFrames = IntArray(logProbs.frames)
            }
            val count = tokenizer.greedyAlignment(logProbs, alignIds, alignFrames)
            val windowStart = length - config.splitSearchSamples
            val windowEnd = length - FORCED_SPLIT_GUARD
            var quietest = Float.MAX_VALUE
            for (k in 1 until count) {
                if (!tokenizer.startsWord(alignIds[k])) continue
                // Stay a frame away from both pieces so neither can land on the wrong side.
                val from = max((alignFrames[k - 1] + 1) * FRAME_SAMPLES, windowStart)
                val to = min(alignFrames[k] * FRAME_SAMPLES - FRAME_SAMPLES / 2, windowEnd)
                for (b in (from + BLOCK - 1) / BLOCK until min(to / BLOCK, blocks)) {
                    if (blockRms[b] <= quietest) {
                        quietest = blockRms[b]
                        cut = b * BLOCK
                        cutFrame = alignFrames[k]
                    }
                }
            }
        }
        val result: ShrotaResult.Final
        if (logProbs != null && cut > 0) {
            result = finalResult(textOf(logProbs, cutFrame, isFinal = true, endsWithPause = false), cut)
            dropLeading(cut)
        } else {
            // No word boundary was found (noise, or one very long word): cut at the quietest block.
            val split = quietestSplitPoint()
            val text = if (logProbs == null) "" else {
                textOf(logProbs, min(logProbs.frames, split / FRAME_SAMPLES), isFinal = true, endsWithPause = false)
            }
            result = finalResult(text, split)
            dropLeading(split)
        }
        continuation = true
        return result
    }

    /** Block-aligned start of the quietest block in the recent search window. */
    private fun quietestSplitPoint(): Int {
        val lastBlock = max(1, (length - FORCED_SPLIT_GUARD) / BLOCK)
        val firstBlock = max(1, min(lastBlock, (length - config.splitSearchSamples) / BLOCK))
        var best = firstBlock
        for (b in firstBlock until min(lastBlock, blocks)) {
            if (blockRms[b] < blockRms[best]) best = b
        }
        return best * BLOCK
    }

    private fun logProbs(samples: Int): ShrotaLogProbs? {
        val frames = ShrotaFeatures.frameCount(samples)
        lengthAtLastDecode = length
        if (frames < MIN_DECODE_FRAMES) return null
        val started = nanoTime()
        if (frames > melFrames) {
            features.compute(pcm, length, melFrames, frames - melFrames, mel, melFrames * ShrotaFeatures.NUM_MELS)
            melFrames = frames
        }
        val result = model.logProbs(mel, frames)
        lastDecodeNanos = nanoTime() - started
        return result
    }

    private fun decode(samples: Int, isFinal: Boolean): String {
        val logProbs = logProbs(samples) ?: return ""
        return textOf(logProbs, logProbs.frames, isFinal, endsWithPause = isFinal)
    }

    /** Text of the first [frames] output frames. */
    private fun textOf(logProbs: ShrotaLogProbs, frames: Int, isFinal: Boolean, endsWithPause: Boolean): String {
        val activeDecoder = decoder
            ?: return boundaryRules.apply(tokenizer.greedyText(logProbs, 0, frames))
        val request = ShrotaDecodeRequest(
            logProbs, frames, isFinal, continuation, silenceBeforeMs(), previousText, endsWithPause,
        )
        val repair = if (isFinal) contextRepair else null
        if (repair == null) return boundaryRules.apply(activeDecoder.decode(request))
        val decoded = activeDecoder.decodeWithRivals(request)
        val top = boundaryRules.apply(decoded.text)
        if (top.isEmpty()) return ""
        val rivals = if (decoded.rivals.isEmpty()) {
            emptyList()
        } else {
            val out = ArrayList<NepaliVoiceContextCorrector.Rival>(decoded.rivals.size)
            for (rival in decoded.rivals) {
                val applied = boundaryRules.apply(rival.words.joinToString(" "))
                if (applied.isEmpty() || applied == top) continue
                out.add(NepaliVoiceContextCorrector.Rival(applied.split(' '), rival.scoreGap))
            }
            out
        }
        return repair(top, rivals, if (continuation) previousText else "")
    }

    /** Removes the first [requested] samples (rounded down to a whole block) from the segment. */
    private fun dropLeading(requested: Int) {
        val dropBlocks = min(max(requested, 0) / BLOCK, blocks)
        val drop = dropBlocks * BLOCK
        if (drop == 0) return
        val oldLength = length
        System.arraycopy(pcm, drop, pcm, 0, length - drop)
        length -= drop
        dropped += drop
        // Zero the vacated tail so no finalized audio lingers in memory.
        java.util.Arrays.fill(pcm, length, oldLength, 0f)
        System.arraycopy(blockRms, dropBlocks, blockRms, 0, blocks - dropBlocks)
        System.arraycopy(blockSpeech, dropBlocks, blockSpeech, 0, blocks - dropBlocks)
        blocks -= dropBlocks
        recountSpeech()
        // Features are causal from the segment start, so the shifted segment is recomputed lazily.
        melFrames = 0
        lengthAtLastDecode = 0
    }
}

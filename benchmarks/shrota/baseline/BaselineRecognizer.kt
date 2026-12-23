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

/*
 * FROZEN COPY, benchmark only. Do not edit and do not use in the app.
 *
 * This is ShrotaRecognizer.kt exactly as it was on main at commit 51039463 (v0.8 voice typing as
 * first tested on a phone): 12 s segments, a forced split at the quietest 20 ms block, a fixed
 * 0.006 speech floor, greedy decoding. Only the package and the class names were changed so that it
 * can be compiled next to the current recognizer. The benchmark feeds both the same audio to show
 * what the changes to the live path did.
 */

package shrotabench.baseline

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAcousticModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaFeatures
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaResult
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaTokenizer

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** All durations are counted in 16 kHz samples so behavior is deterministic and testable. */
data class BaselineRecognizerConfig(
    /** A segment that reaches this length without a pause is split at its quietest recent point. */
    val maxSegmentSamples: Int = 12 * ShrotaFeatures.SAMPLE_RATE,
    /** Trailing silence that finalizes the current segment. */
    val endpointSilenceSamples: Int = 700 * ShrotaFeatures.SAMPLE_RATE / 1000,
    /** New audio required between two preview decodes of the same segment. */
    val partialIntervalSamples: Int = 800 * ShrotaFeatures.SAMPLE_RATE / 1000,
    /** Silence kept in front of speech so word onsets are not clipped. */
    val prerollSamples: Int = 320 * ShrotaFeatures.SAMPLE_RATE / 1000,
    /** How far back from the end a forced split may look for a quiet point. */
    val splitSearchSamples: Int = 4 * ShrotaFeatures.SAMPLE_RATE,
    /** Speech blocks (20 ms each) required before a segment is worth decoding. */
    val minSpeechBlocks: Int = 8,
    /** Absolute RMS floor (full scale = 1.0) below which a block is never speech. */
    val minSpeechRms: Float = 0.006f,
)

/**
 * Turns a live microphone stream into finalized Nepali text segments using Shrota's offline
 * Conformer-CTC model.
 *
 * Audio accumulates in a bounded in-memory segment. While the user speaks, the whole segment is
 * re-decoded periodically for a preview ([ShrotaResult.Partial]). The segment is finalized
 * ([ShrotaResult.Final]) after a pause, or split at its quietest recent point when it reaches the
 * maximum length. Finalized text is never revised, and audio is dropped as soon as its segment is
 * finalized. Nothing is written to disk.
 *
 * Not thread-safe: confine each instance to one worker thread.
 */
class BaselineRecognizer(
    private val model: ShrotaAcousticModel,
    private val features: ShrotaFeatures,
    private val tokenizer: ShrotaTokenizer,
    private val boundaryRules: ShrotaBoundaryRules,
    private val config: BaselineRecognizerConfig = BaselineRecognizerConfig(),
) {
    companion object {
        /** Energy analysis block: 20 ms. */
        const val BLOCK = 320

        /** Largest chunk [accept] takes in one call. */
        const val MAX_CHUNK = ShrotaFeatures.SAMPLE_RATE

        private const val MIN_DECODE_FRAMES = 20
        private const val SILENCE_TRIM_SLACK = ShrotaFeatures.SAMPLE_RATE
        private const val FORCED_SPLIT_GUARD = ShrotaFeatures.SAMPLE_RATE / 2
        private const val NOISE_FLOOR_MIN = 1e-4f
        private const val NOISE_FLOOR_MAX = 0.05f
        private const val NOISE_SPEECH_RATIO = 3f
    }

    private val capacity = config.maxSegmentSamples + 2 * MAX_CHUNK
    private val pcm = FloatArray(capacity)
    private var length = 0

    private val mel = FloatArray(ShrotaFeatures.frameCount(capacity) * ShrotaFeatures.NUM_MELS)
    private var melFrames = 0

    private val blockRms = FloatArray(capacity / BLOCK + 1)
    private val blockSpeech = BooleanArray(capacity / BLOCK + 1)
    private var blocks = 0
    private var noiseFloor = 0.003f

    private var speechBlocks = 0
    private var lastSpeechEnd = 0
    private var lengthAtLastDecode = 0

    /** Samples received since the last block classified as speech (across segments). */
    var samplesSinceSpeech: Long = 0
        private set

    /** RMS of the most recent 20 ms block, for a level meter. */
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
        val isSpeech = rms > max(config.minSpeechRms, noiseFloor * NOISE_SPEECH_RATIO)
        noiseFloor = if (isSpeech) noiseFloor * 1.0005f else 0.95f * noiseFloor + 0.05f * rms
        noiseFloor = min(max(noiseFloor, NOISE_FLOOR_MIN), NOISE_FLOOR_MAX)
        blockRms[blocks] = rms
        blockSpeech[blocks] = isSpeech
        blocks++
        level = rms
        if (isSpeech) {
            speechBlocks++
            lastSpeechEnd = blocks * BLOCK
            samplesSinceSpeech = 0
        } else {
            samplesSinceSpeech += BLOCK
        }
    }

    /**
     * Advances segmentation after new audio. [allowPartial] should be false while the caller is
     * behind real time so preview decodes never delay finalization.
     */
    fun step(allowPartial: Boolean = true): ShrotaResult {
        if (speechBlocks == 0) {
            // Only silence so far: keep a short pre-roll and drop the rest.
            if (length > config.prerollSamples + SILENCE_TRIM_SLACK) dropLeading(length - config.prerollSamples)
            return ShrotaResult.None
        }
        if (length - lastSpeechEnd >= config.endpointSilenceSamples) {
            val text = if (speechBlocks >= config.minSpeechBlocks) decode(length) else ""
            dropLeading(length - min(config.prerollSamples, length - lastSpeechEnd))
            return ShrotaResult.Final(text)
        }
        if (length >= config.maxSegmentSamples) {
            val split = quietestSplitPoint()
            val text = decode(split)
            dropLeading(split)
            return ShrotaResult.Final(text)
        }
        val due = length - lengthAtLastDecode >= config.partialIntervalSamples
        if (allowPartial && due && speechBlocks >= config.minSpeechBlocks) {
            return ShrotaResult.Partial(decode(length))
        }
        return ShrotaResult.None
    }

    /** Finalizes whatever is buffered (the user pressed stop) and clears the segment. */
    fun finish(): ShrotaResult.Final {
        val text = if (speechBlocks >= config.minSpeechBlocks) decode(length) else ""
        reset()
        return ShrotaResult.Final(text)
    }

    /** Discards all buffered audio without decoding (cancel). */
    fun reset() {
        java.util.Arrays.fill(pcm, 0, length, 0f)
        length = 0
        melFrames = 0
        blocks = 0
        speechBlocks = 0
        lastSpeechEnd = 0
        lengthAtLastDecode = 0
        level = 0f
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

    private fun decode(samples: Int): String {
        val frames = ShrotaFeatures.frameCount(samples)
        lengthAtLastDecode = length
        if (frames < MIN_DECODE_FRAMES) return ""
        if (frames > melFrames) {
            features.compute(pcm, length, melFrames, frames - melFrames, mel, melFrames * ShrotaFeatures.NUM_MELS)
            melFrames = frames
        }
        return boundaryRules.apply(tokenizer.greedyText(model.logProbs(mel, frames)))
    }

    /** Removes the first [requested] samples (rounded down to a whole block) from the segment. */
    private fun dropLeading(requested: Int) {
        val dropBlocks = min(max(requested, 0) / BLOCK, blocks)
        val drop = dropBlocks * BLOCK
        if (drop == 0) return
        val oldLength = length
        System.arraycopy(pcm, drop, pcm, 0, length - drop)
        length -= drop
        // Zero the vacated tail so no finalized audio lingers in memory.
        java.util.Arrays.fill(pcm, length, oldLength, 0f)
        System.arraycopy(blockRms, dropBlocks, blockRms, 0, blocks - dropBlocks)
        System.arraycopy(blockSpeech, dropBlocks, blockSpeech, 0, blocks - dropBlocks)
        blocks -= dropBlocks
        speechBlocks = 0
        lastSpeechEnd = 0
        for (b in 0 until blocks) {
            if (blockSpeech[b]) {
                speechBlocks++
                lastSpeechEnd = (b + 1) * BLOCK
            }
        }
        // Features are causal from the segment start, so the shifted segment is recomputed lazily.
        melFrames = 0
        lengthAtLastDecode = 0
    }
}

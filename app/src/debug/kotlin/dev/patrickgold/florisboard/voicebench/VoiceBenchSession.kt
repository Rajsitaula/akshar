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

/** The production controller's state, reduced to what the bench reacts to. */
enum class EngineSignal { PREPARING, LISTENING, PARTIAL, FINISHING, IDLE, ERROR }

enum class AttemptPhase {
    /** Record was tapped; the audio source is not open yet. */
    STARTING,
    LISTENING,

    /** Capture has ended and the last words are being recognised. */
    FINISHING,
    DONE,
    CANCELLED,
    FAILED,
    ;

    val isRunning: Boolean get() = this == STARTING || this == LISTENING || this == FINISHING
}

enum class AttemptSource { LIVE, REPLAY }

enum class AttemptStatus {
    OK,

    /** Marked by the tester as not a fair reading (misread, interrupted). Kept, listed, not scored. */
    VOID,
    CANCELLED,
    ERROR,
}

/** One finished recogniser segment as the pipeline delivered it, before the text stage. */
data class BenchSegment(val text: String, val silenceBeforeMs: Int, val forcedSplit: Boolean)

/**
 * Timing of one attempt, all from one monotonic clock. A null value was not measured for this
 * attempt (it is exported as `NOT_MEASURED`); the reason is in the field's description.
 *
 * @property sourceOpenMs Record tap to the audio source being open (microphone or replay).
 * @property firstAudioMs Record tap to the first 50 ms chunk being handed to the pipeline.
 * @property firstPreviewMs Record tap to the first preview the controller showed. Null when no
 *  preview was observed (short utterances may have none).
 * @property firstSegmentMs Record tap to the first finished segment.
 * @property stopToFinalMs Stop tap to the end of the dictation. Null when the dictation ended by
 *  itself (silence, maximum length, end of a replay).
 * @property finalizeMs The controller's "finishing" state to the end of the dictation. Null when
 *  that state was not observed.
 * @property totalMs Record tap to the end of the dictation.
 * @property audioSec Length of the audio the pipeline read.
 * @property modelCold True when the pipeline had to open the model for this attempt.
 * @property modelOpenMs Time inside the platform's model open call, for a cold attempt.
 * @property inferMs Total time inside the acoustic model, previews included. Null when the loaded
 *  model was not the instrumented one (it was loaded by the keyboard before the bench started).
 * @property textStageMs Time inside the grammar and punctuation stage.
 */
data class AttemptTiming(
    val sourceOpenMs: Double?,
    val firstAudioMs: Double?,
    val firstPreviewMs: Double?,
    val firstSegmentMs: Double?,
    val stopToFinalMs: Double?,
    val finalizeMs: Double?,
    val totalMs: Double?,
    val audioSec: Double,
    val modelCold: Boolean,
    val modelOpenMs: Double?,
    val inferMs: Double?,
    val inferCalls: Int,
    val textStageMs: Double,
    val javaHeapPeakMb: Double?,
    val nativeHeapPeakMb: Double?,
) {
    /** Acoustic model time over audio time. Not the whole pipeline: see [inferMs]. */
    val modelRealTimeFactor: Double?
        get() = if (inferMs != null && audioSec > 0.0) inferMs / 1000.0 / audioSec else null
}

/**
 * Follows one attempt from the tap on Record to its end and takes the timestamps. It is a plain
 * state machine: the Android side feeds it the controller's state changes and listener calls, all
 * on the main thread. Events that arrive after the end are ignored.
 */
class VoiceBenchAttemptTracker(private val nanoTime: () -> Long, val probe: VoiceBenchProbe) {
    var phase: AttemptPhase = AttemptPhase.STARTING
        private set
    var endReason: String? = null
        private set
    var errorMessage: String? = null
        private set
    var preview: String = ""
        private set

    private val startedNanos = nanoTime()
    private var stopNanos = NOT_SET
    private var firstPreviewNanos = NOT_SET
    private var firstSegmentNanos = NOT_SET
    private var finishingNanos = NOT_SET
    private var endNanos = NOT_SET
    private var textStageNanos = 0L
    private var javaPeakBytes = -1L
    private var nativePeakBytes = -1L
    private val segmentList = ArrayList<BenchSegment>()
    private val committed = StringBuilder()

    val segments: List<BenchSegment> get() = segmentList

    /** The recogniser's segments joined by one space: the text before the grammar stage. */
    val rawText: String get() = segmentList.joinToString(" ") { it.text }

    /** Exactly what the keyboard would have written into an empty text field. */
    val liveText: String get() = committed.toString()

    val elapsedMs: Double get() = ms(startedNanos, if (endNanos != NOT_SET) endNanos else nanoTime()) ?: 0.0

    fun onEngineState(signal: EngineSignal, previewText: String? = null) {
        if (!phase.isRunning) return
        when (signal) {
            EngineSignal.LISTENING -> if (phase == AttemptPhase.STARTING) phase = AttemptPhase.LISTENING
            EngineSignal.PARTIAL -> {
                if (firstPreviewNanos == NOT_SET) firstPreviewNanos = nanoTime()
                if (phase == AttemptPhase.STARTING) phase = AttemptPhase.LISTENING
                preview = previewText.orEmpty()
            }
            EngineSignal.FINISHING -> {
                if (finishingNanos == NOT_SET) finishingNanos = nanoTime()
                phase = AttemptPhase.FINISHING
            }
            EngineSignal.PREPARING, EngineSignal.IDLE, EngineSignal.ERROR -> Unit
        }
    }

    /** The tester tapped Stop. Only the first tap counts. */
    fun onStopRequested() {
        if (phase.isRunning && stopNanos == NOT_SET) stopNanos = nanoTime()
    }

    fun onSegment(segment: BenchSegment) {
        if (!phase.isRunning) return
        if (firstSegmentNanos == NOT_SET) firstSegmentNanos = nanoTime()
        segmentList.add(segment)
        preview = ""
    }

    /** Text the production writer committed, in order. */
    fun onCommitted(text: String) {
        if (phase.isRunning) committed.append(text)
    }

    fun addTextStageNanos(nanos: Long) {
        textStageNanos += nanos
    }

    /** A reading of the Java and native heap in use, taken whenever it is cheap to do so. */
    fun onMemorySample(javaBytes: Long, nativeBytes: Long) {
        if (javaBytes > javaPeakBytes) javaPeakBytes = javaBytes
        if (nativeBytes > nativePeakBytes) nativePeakBytes = nativeBytes
    }

    /** The dictation ended. [reason] is the name of the production end reason. */
    fun onEnd(reason: String, message: String? = null) {
        if (!phase.isRunning) return
        endNanos = nanoTime()
        endReason = reason
        errorMessage = message
        phase = when (reason) {
            REASON_CANCELLED -> AttemptPhase.CANCELLED
            REASON_ERROR -> AttemptPhase.FAILED
            else -> AttemptPhase.DONE
        }
    }

    fun timing(): AttemptTiming {
        val stoppedByTap = stopNanos != NOT_SET && endReason == REASON_STOPPED
        return AttemptTiming(
            sourceOpenMs = ms(startedNanos, probe.sourceOpenedNanos),
            firstAudioMs = ms(startedNanos, probe.firstSamplesNanos),
            firstPreviewMs = ms(startedNanos, firstPreviewNanos),
            firstSegmentMs = ms(startedNanos, firstSegmentNanos),
            stopToFinalMs = if (stoppedByTap) ms(stopNanos, endNanos) else null,
            finalizeMs = ms(finishingNanos, endNanos),
            totalMs = ms(startedNanos, endNanos),
            audioSec = probe.samples.toDouble() / VoiceBenchWav.SAMPLE_RATE,
            modelCold = probe.modelOpened,
            modelOpenMs = if (probe.modelOpened) probe.modelOpenNanos / NANOS_PER_MS else null,
            inferMs = if (probe.inferCalls > 0) probe.inferNanos / NANOS_PER_MS else null,
            inferCalls = probe.inferCalls,
            textStageMs = textStageNanos / NANOS_PER_MS,
            javaHeapPeakMb = if (javaPeakBytes >= 0) javaPeakBytes / BYTES_PER_MB else null,
            nativeHeapPeakMb = if (nativePeakBytes >= 0) nativePeakBytes / BYTES_PER_MB else null,
        )
    }

    private fun ms(from: Long, to: Long): Double? =
        if (from == NOT_SET || to == NOT_SET) null else (to - from) / NANOS_PER_MS

    companion object {
        const val REASON_STOPPED = "STOPPED"
        const val REASON_CANCELLED = "CANCELLED"
        const val REASON_ERROR = "ERROR"
        private const val NOT_SET = VoiceBenchProbe.NOT_SET
        private const val NANOS_PER_MS = 1_000_000.0
        private const val BYTES_PER_MB = 1024.0 * 1024.0
    }
}

/** Where the kept audio of an attempt is, and its identity. */
data class KeptAudio(val fileName: String, val relativePath: String, val sha256: String, val samples: Int)

/** All four alignments of one attempt, and what the text stage did between raw and live. */
class AttemptScores(reference: String, rawText: String, liveText: String) {
    val rawStrict: TextScore = VoiceBenchMetrics.score(reference, rawText, Profile.STRICT)
    val rawNormalized: TextScore = VoiceBenchMetrics.score(reference, rawText, Profile.NORMALIZED)
    val liveStrict: TextScore = VoiceBenchMetrics.score(reference, liveText, Profile.STRICT)
    val liveNormalized: TextScore = VoiceBenchMetrics.score(reference, liveText, Profile.NORMALIZED)

    /** Effect of the text stage on each reference word, in the normalised profile. */
    val stage: StageComparison = VoiceBenchMetrics.compareStages(rawNormalized, liveNormalized)
}

/**
 * One finished attempt.
 *
 * @property seq number of the attempt in the session, from 1, unique
 * @property attempt number among the live attempts on the same prompt and condition, from 1. A
 *  replay carries the number of the attempt whose audio it replayed.
 * @property replayOf [seq] of the attempt whose kept audio was replayed, or null. A replay of an
 *  imported file has [source] REPLAY and no [replayOf].
 * @property rawText recogniser segments joined; null in collection mode, where text is discarded
 * @property liveText what the keyboard would have committed; null in collection mode
 */
class BenchAttempt(
    val seq: Int,
    val attempt: Int,
    val prompt: BenchPrompt,
    val source: AttemptSource,
    val replayOf: Int?,
    val condition: BenchCondition?,
    val deviceClass: BenchDeviceClass?,
    val speaker: String?,
    val collection: Boolean,
    val status: AttemptStatus,
    val endReason: String,
    val errorMessage: String?,
    val rawText: String?,
    val liveText: String?,
    val segments: List<BenchSegment>,
    val timing: AttemptTiming,
    val audio: KeptAudio?,
    val take: Int = 0,
) {
    /** Null when there is no text to score (collection mode, cancelled or failed attempts). */
    val scores: AttemptScores? by lazy {
        if (rawText == null || liveText == null || status == AttemptStatus.CANCELLED || status == AttemptStatus.ERROR) {
            null
        } else {
            AttemptScores(prompt.text, rawText, liveText)
        }
    }

    val forcedSplits: Int get() = segments.count { it.forcedSplit }

    /** Counts towards statistics and the exported hypothesis file. */
    val isScored: Boolean get() = status == AttemptStatus.OK && !collection && rawText != null && liveText != null

    fun withStatus(newStatus: AttemptStatus): BenchAttempt = BenchAttempt(
        seq, attempt, prompt, source, replayOf, condition, deviceClass, speaker, collection, newStatus, endReason,
        errorMessage, rawText, liveText, segments, timing, audio, take,
    )
}

/** Mean and spread over the repeated attempts on one sentence, and how often the text differed. */
class RepeatSummary(
    val attempts: Int,
    val liveWerNormalized: Spread?,
    val liveWerStrict: Spread?,
    val liveCerNormalized: Spread?,
    val rawWerNormalized: Spread?,
    val stopToFinalMs: Spread?,
    val firstAudioMs: Spread?,
    /** Agreement of the committed text, compared after NFC and white space only. */
    val liveTextStrict: Consistency,
    /** Agreement of the committed text in the normalised profile (punctuation ignored). */
    val liveTextNormalized: Consistency,
    val rawTextStrict: Consistency,
)

/**
 * The attempts of one visit to the screen. Everything is in memory; nothing here is written to
 * disk. [code] is a random label for the session and identifies neither a person nor a device.
 */
class VoiceBenchSession(val code: String) {
    private val list = ArrayList<BenchAttempt>()

    val attempts: List<BenchAttempt> get() = list

    fun nextSeq(): Int = list.size + 1

    /** The number the next live attempt on this prompt and condition gets. */
    fun nextAttemptNumber(promptId: String, condition: BenchCondition?): Int =
        list.count { it.source == AttemptSource.LIVE && it.prompt.id == promptId && it.condition == condition } + 1

    fun add(attempt: BenchAttempt) {
        require(attempt.seq == nextSeq()) { "attempts must be added in order" }
        list.add(attempt)
    }

    /** Marks an attempt as void or valid again. Cancelled and failed attempts cannot change. */
    fun setVoid(seq: Int, void: Boolean) {
        val index = list.indexOfFirst { it.seq == seq }
        if (index < 0) return
        val current = list[index]
        val changed = when {
            void && current.status == AttemptStatus.OK -> AttemptStatus.VOID
            !void && current.status == AttemptStatus.VOID -> AttemptStatus.OK
            else -> return
        }
        list[index] = current.withStatus(changed)
    }

    fun find(seq: Int): BenchAttempt? = list.firstOrNull { it.seq == seq }

    fun attemptsFor(promptId: String, condition: BenchCondition?): List<BenchAttempt> =
        list.filter { it.prompt.id == promptId && it.condition == condition }

    /**
     * Summary of the scored attempts of one kind on a prompt and condition. Live readings and
     * replays are never mixed: a replay is the same audio again, not another reading.
     */
    fun repeatSummary(promptId: String, condition: BenchCondition?, source: AttemptSource): RepeatSummary? {
        val scored = attemptsFor(promptId, condition).filter { it.isScored && it.source == source }
        if (scored.isEmpty()) return null
        val scores = scored.mapNotNull { it.scores }
        fun strict(text: String?) = VoiceBenchNormalizer.normalize(text.orEmpty(), Profile.STRICT)
        return RepeatSummary(
            attempts = scored.size,
            liveWerNormalized = VoiceBenchMetrics.spread(scores.mapNotNull { it.liveNormalized.words.rate }),
            liveWerStrict = VoiceBenchMetrics.spread(scores.mapNotNull { it.liveStrict.words.rate }),
            liveCerNormalized = VoiceBenchMetrics.spread(scores.mapNotNull { it.liveNormalized.chars?.rate }),
            rawWerNormalized = VoiceBenchMetrics.spread(scores.mapNotNull { it.rawNormalized.words.rate }),
            stopToFinalMs = VoiceBenchMetrics.spread(scored.mapNotNull { it.timing.stopToFinalMs }),
            firstAudioMs = VoiceBenchMetrics.spread(scored.mapNotNull { it.timing.firstAudioMs }),
            liveTextStrict = VoiceBenchMetrics.consistency(scored.map { strict(it.liveText) }),
            liveTextNormalized = VoiceBenchMetrics.consistency(
                scored.map { VoiceBenchNormalizer.normalize(it.liveText.orEmpty(), Profile.NORMALIZED) },
            ),
            rawTextStrict = VoiceBenchMetrics.consistency(scored.map { strict(it.rawText) }),
        )
    }

    companion object {
        private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        /** A random five-character label. It is not derived from the device, the app or the time. */
        fun newCode(random: java.util.Random = java.security.SecureRandom()): String =
            (1..5).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")
    }
}

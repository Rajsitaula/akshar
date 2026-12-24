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

import android.content.Context
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAcousticModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAudioSource
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLogProbs
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaRuntime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * What the platform layer did during one attempt. Written by the pipeline's microphone and worker
 * threads, read on the main thread once the attempt has ended. Times are values of [nanoTime], a
 * monotonic clock; [NOT_SET] means the event did not happen.
 *
 * @param replay samples to play instead of opening the microphone, or null for a live attempt
 * @param keepAudio whether the samples the pipeline reads are copied into [audio]
 */
class VoiceBenchProbe(
    val nanoTime: () -> Long,
    val replay: ShortArray? = null,
    keepAudio: Boolean = false,
    maxSamples: Int = MAX_SAMPLES,
) {
    /** The audio the pipeline read, when it is kept. Stays in memory until the caller saves it. */
    val audio: PcmBuffer? = if (keepAudio) PcmBuffer(maxSamples) else null

    private val claimed = AtomicBoolean(false)
    private val sampleCount = AtomicLong(0)
    private val inferenceNanos = AtomicLong(0)
    private val inferenceCalls = AtomicInteger(0)

    @Volatile var sourceOpenStartNanos: Long = NOT_SET
        private set

    @Volatile var sourceOpenedNanos: Long = NOT_SET
        private set

    /** When the first chunk of audio was handed to the pipeline (the end of its first 50 ms). */
    @Volatile var firstSamplesNanos: Long = NOT_SET
        private set

    @Volatile var sourceClosed: Boolean = false
        private set

    /** True when the pipeline had to open the model for this attempt (a cold start). */
    @Volatile var modelOpened: Boolean = false
        private set

    /** Time spent inside the platform's `openModel`, when [modelOpened]. */
    @Volatile var modelOpenNanos: Long = NOT_SET
        private set

    val samples: Long get() = sampleCount.get()

    /** Total time inside the acoustic model, previews included. 0 calls means it was not seen. */
    val inferNanos: Long get() = inferenceNanos.get()
    val inferCalls: Int get() = inferenceCalls.get()

    /** Only the first audio source request of an attempt is served. */
    internal fun claim(): Boolean = claimed.compareAndSet(false, true)

    internal fun onSourceOpening() {
        sourceOpenStartNanos = nanoTime()
    }

    internal fun onSourceOpened() {
        sourceOpenedNanos = nanoTime()
    }

    internal fun onSamples(buffer: ShortArray, count: Int) {
        if (firstSamplesNanos == NOT_SET) firstSamplesNanos = nanoTime()
        sampleCount.addAndGet(count.toLong())
        audio?.append(buffer, count)
    }

    internal fun onSourceClosed() {
        sourceClosed = true
    }

    internal fun onModelOpened(nanos: Long) {
        modelOpenNanos = nanos
        modelOpened = true
    }

    internal fun onInference(nanos: Long) {
        inferenceNanos.addAndGet(nanos)
        inferenceCalls.incrementAndGet()
    }

    companion object {
        const val NOT_SET = Long.MIN_VALUE

        /** The pipeline ends a dictation after 300 s, so this is all one attempt can hold. */
        const val MAX_SAMPLES = 300 * VoiceBenchWav.SAMPLE_RATE + VoiceBenchWav.SAMPLE_RATE
    }
}

/**
 * The measuring points of the bench, free of Android types so they can be tested: it wraps
 * whatever opens the audio source and the model.
 *
 * - A live audio source is put behind a [TeeAudioSource] that counts (and, if asked, copies) the
 *   samples the pipeline reads.
 * - For a replay the pipeline is handed a [ReplayAudioSource] instead and the real opener is
 *   never called, so no microphone is opened.
 * - The model is put behind a pass-through that adds up the time spent in it.
 *
 * Set [current] to the probe of an attempt right before starting the dictation. Without a waiting
 * probe no audio source is opened at all.
 */
class VoiceBenchTap(
    private val nanoTime: () -> Long = System::nanoTime,
    private val replayRealTime: Boolean = true,
) {
    @Volatile
    var current: VoiceBenchProbe? = null

    fun openModel(open: () -> ShrotaAcousticModel): ShrotaAcousticModel {
        val started = nanoTime()
        val model = open()
        current?.onModelOpened(nanoTime() - started)
        return TimedModel(model)
    }

    fun openSource(openMicrophone: () -> ShrotaAudioSource): ShrotaAudioSource {
        val probe = current?.takeIf { it.claim() }
            ?: throw IllegalStateException("No bench attempt is waiting for audio")
        probe.onSourceOpening()
        val replay = probe.replay
        val source = if (replay != null) {
            ReplayAudioSource(replay, realTime = replayRealTime, nanoTime = nanoTime)
        } else {
            openMicrophone()
        }
        probe.onSourceOpened()
        return TeeAudioSource(source, tap = probe::onSamples, onClose = probe::onSourceClosed)
    }

    /**
     * Adds no behaviour: it only measures. The loaded model is shared by every controller of the
     * process for a while, so the time goes to whichever attempt is [current] when it is spent.
     */
    private inner class TimedModel(private val model: ShrotaAcousticModel) : ShrotaAcousticModel {
        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            val started = nanoTime()
            try {
                return model.logProbs(features, frames)
            } finally {
                current?.onInference(nanoTime() - started)
            }
        }

        override fun close() = model.close()
    }
}

/**
 * The production voice runtime seen through a [VoiceBenchTap]. The production controller takes its
 * runtime as a constructor argument, so this needs no change to production code: the microphone,
 * the model and everything between them are the production ones.
 */
class VoiceBenchRuntime(private val delegate: ShrotaRuntime, val tap: VoiceBenchTap) : ShrotaRuntime {
    override val isSupported: Boolean get() = delegate.isSupported

    override fun openModel(context: Context, threads: Int): ShrotaAcousticModel =
        tap.openModel { delegate.openModel(context, threads) }

    override fun openMicrophone(context: Context): ShrotaAudioSource =
        tap.openSource { delegate.openMicrophone(context) }
}

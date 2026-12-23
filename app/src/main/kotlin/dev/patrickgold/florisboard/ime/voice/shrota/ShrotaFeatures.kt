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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Log-mel feature front end matching the upstream Shrota ASR reference (`js/features.js`):
 * 16 kHz mono, 25 ms periodic Hann window, 10 ms hop, 400-point power spectrum, 80 area-normalized
 * triangular mel filters over 20 to 7600 Hz, natural log with a 1e-10 floor, then global CMVN.
 *
 * Pure Kotlin with no Android dependencies so numeric parity is unit-tested on the JVM against
 * vectors produced by the Python reference pipeline.
 */
class ShrotaFeatures(mean: FloatArray, std: FloatArray) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW = 400
        const val HOP = 160
        const val NUM_MELS = 80

        /** Zero samples of left context the reference prepends before the first frame. */
        const val HISTORY = WINDOW - HOP

        private const val BINS = WINDOW / 2 + 1
        private const val MEL_LOW_HZ = 20.0
        private const val MEL_HIGH_HZ = 7600.0
        private const val LOG_FLOOR = 1e-10

        /** Number of complete frames for [samples] samples of audio after the zero history. */
        fun frameCount(samples: Int): Int {
            val total = HISTORY + samples
            return if (total < WINDOW) 0 else (total - WINDOW) / HOP + 1
        }

        private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)

        private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
    }

    private val mean = DoubleArray(NUM_MELS) { mean[it].toDouble() }
    private val invStd = DoubleArray(NUM_MELS) { 1.0 / max(std[it].toDouble(), 1e-5) }
    private val window = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2.0 * PI * it / WINDOW) }
    private val cosTable = DoubleArray(WINDOW) { cos(2.0 * PI * it / WINDOW) }
    private val sinTable = DoubleArray(WINDOW) { sin(2.0 * PI * it / WINDOW) }

    // Sparse triangular filters: filter i covers bins [filterStart[i], filterStart[i] + weights.size).
    private val filterStart = IntArray(NUM_MELS)
    private val filterWeights: Array<DoubleArray>

    private val windowed = DoubleArray(WINDOW)
    private val power = DoubleArray(BINS)

    init {
        require(mean.size == NUM_MELS && std.size == NUM_MELS) { "CMVN must have $NUM_MELS entries" }
        val lowMel = hzToMel(MEL_LOW_HZ)
        val highMel = hzToMel(MEL_HIGH_HZ)
        val edges = DoubleArray(NUM_MELS + 2) { melToHz(lowMel + (highMel - lowMel) * it / (NUM_MELS + 1)) }
        val binHz = SAMPLE_RATE.toDouble() / WINDOW
        filterWeights = Array(NUM_MELS) { i ->
            val left = edges[i]
            val center = edges[i + 1]
            val right = edges[i + 2]
            val norm = 2.0 / max(right - left, 1e-8)
            val dense = DoubleArray(BINS) { k ->
                val f = k * binHz
                val rising = (f - left) / max(center - left, 1e-8)
                val falling = (right - f) / max(right - center, 1e-8)
                // The reference stores the filterbank as float32, so round the same way.
                (max(0.0, min(rising, falling)) * norm).toFloat().toDouble()
            }
            var first = 0
            while (first < BINS && dense[first] == 0.0) first++
            var last = BINS - 1
            while (last >= first && dense[last] == 0.0) last--
            filterStart[i] = min(first, BINS - 1)
            if (last < first) DoubleArray(0) else dense.copyOfRange(first, last + 1)
        }
    }

    /**
     * Computes frames `[firstFrame, firstFrame + count)` of the utterance held in [pcm] (the first
     * [pcmLength] samples, values in -1..1) and writes them to [out] starting at
     * `outOffset`, [NUM_MELS] floats per frame. Frame `f` covers samples
     * `[f * HOP - HISTORY, f * HOP - HISTORY + WINDOW)`; indices before 0 read as silence.
     */
    fun compute(pcm: FloatArray, pcmLength: Int, firstFrame: Int, count: Int, out: FloatArray, outOffset: Int) {
        require(firstFrame >= 0 && count >= 0 && firstFrame + count <= frameCount(pcmLength))
        for (f in 0 until count) {
            val start = (firstFrame + f) * HOP - HISTORY
            for (n in 0 until WINDOW) {
                val idx = start + n
                windowed[n] = if (idx < 0) 0.0 else pcm[idx] * window[n]
            }
            powerSpectrum()
            val base = outOffset + f * NUM_MELS
            for (m in 0 until NUM_MELS) {
                val weights = filterWeights[m]
                val first = filterStart[m]
                var acc = 0.0
                for (k in weights.indices) acc += weights[k] * power[first + k]
                out[base + m] = ((ln(max(acc, LOG_FLOOR)) - mean[m]) * invStd[m]).toFloat()
            }
        }
    }

    /**
     * Direct 400-point real DFT. The window is not a power of two, and at 100 frames per second the
     * 80k multiply-adds per frame cost far less than the acoustic model, so a table-driven DFT keeps
     * the code exact and dependency-free.
     */
    private fun powerSpectrum() {
        for (k in 0 until BINS) {
            var re = 0.0
            var im = 0.0
            var phase = 0
            for (n in 0 until WINDOW) {
                val x = windowed[n]
                re += x * cosTable[phase]
                im -= x * sinTable[phase]
                phase += k
                if (phase >= WINDOW) phase -= WINDOW
            }
            power[k] = re * re + im * im
        }
    }
}

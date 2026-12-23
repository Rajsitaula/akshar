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

package dev.patrickgold.florisboard.ime.voice

import kotlin.math.roundToInt

/**
 * Turns the loudness Android's recognizer reports (`RecognitionListener.onRmsChanged`, in dB) into
 * a smoothed level between 0 and 1 for the listening animation.
 *
 * Recognition services report roughly -2 dB for silence and 10 dB for loud speech. The level rises
 * quickly and falls slowly, so the animation follows speech without flickering between syllables.
 */
class VoiceLevelMeter(
    private val minDb: Float = DEFAULT_MIN_DB,
    private val maxDb: Float = DEFAULT_MAX_DB,
    private val attack: Float = DEFAULT_ATTACK,
    private val release: Float = DEFAULT_RELEASE,
) {
    companion object {
        const val DEFAULT_MIN_DB = -2f
        const val DEFAULT_MAX_DB = 10f
        const val DEFAULT_ATTACK = 0.6f
        const val DEFAULT_RELEASE = 0.2f

        /** Maps [rmsDb] linearly from [minDb]..[maxDb] to 0..1. Values that are not numbers give 0. */
        fun normalize(rmsDb: Float, minDb: Float = DEFAULT_MIN_DB, maxDb: Float = DEFAULT_MAX_DB): Float {
            if (rmsDb.isNaN() || maxDb <= minDb) return 0f
            return ((rmsDb - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
        }
    }

    var level: Float = 0f
        private set

    /** Feeds one loudness report and returns the new smoothed level. */
    fun update(rmsDb: Float): Float {
        val target = normalize(rmsDb, minDb, maxDb)
        val factor = if (target > level) attack else release
        level = (level + (target - level) * factor).coerceIn(0f, 1f)
        return level
    }

    fun reset() {
        level = 0f
    }
}

/**
 * The most recent microphone levels, oldest first, for the scrolling waveform. One instance is
 * only ever touched from the main thread.
 */
class VoiceWaveformHistory(val capacity: Int) {
    private val levels = FloatArray(capacity.coerceAtLeast(1))
    private var next = 0

    var size: Int = 0
        private set

    fun push(level: Float) {
        levels[next] = if (level.isNaN()) 0f else level.coerceIn(0f, 1f)
        next = (next + 1) % levels.size
        if (size < levels.size) size++
    }

    /** Level at [index], where 0 is the oldest kept level and [size] - 1 the newest. */
    operator fun get(index: Int): Float {
        require(index in 0 until size) { "index $index outside 0 until $size" }
        val start = if (size < levels.size) 0 else next
        return levels[(start + index) % levels.size]
    }

    fun clear() {
        levels.fill(0f)
        next = 0
        size = 0
    }
}

/** How the microphone level is drawn. */
enum class VoiceWaveformMode {
    /** A waveform that scrolls with the measured level. */
    ANIMATED,

    /** A level bar without any movement besides its fill. Used when the user turned animations off. */
    STATIC_BAR,
}

object VoiceWaveformPolicy {
    /** Bars keep a small height in silence so the waveform never disappears. */
    const val MIN_BAR_FRACTION = 0.08f

    /** Number of segments of the static level bar. */
    const val LEVEL_BAR_SEGMENTS = 8

    /** How often the waveform samples the level while the microphone is open. */
    const val SAMPLE_INTERVAL_MS = 50L

    /** The static bar refreshes more slowly so it reads as a meter, not as an animation. */
    const val STATIC_SAMPLE_INTERVAL_MS = 250L

    /**
     * [animatorDurationScale] is the system's animator duration scale. Android sets it to 0 for
     * "Remove animations" and for animations turned off in developer options.
     */
    fun mode(animatorDurationScale: Float): VoiceWaveformMode {
        val reduced = animatorDurationScale.isNaN() || animatorDurationScale <= 0f
        return if (reduced) VoiceWaveformMode.STATIC_BAR else VoiceWaveformMode.ANIMATED
    }

    /** Height of one waveform bar as a fraction of the available height. */
    fun barFraction(level: Float): Float {
        val safe = if (level.isNaN()) 0f else level.coerceIn(0f, 1f)
        return MIN_BAR_FRACTION + (1f - MIN_BAR_FRACTION) * safe
    }

    /** Number of lit segments of the static level bar. Any audible level lights at least one. */
    fun litSegments(level: Float, segments: Int = LEVEL_BAR_SEGMENTS): Int {
        if (segments <= 0 || level.isNaN() || level <= 0f) return 0
        return (level.coerceIn(0f, 1f) * segments).roundToInt().coerceIn(1, segments)
    }

    /** How many bars fit into [widthPx] for bars of [barWidthPx] separated by [gapPx]. */
    fun barCount(widthPx: Float, barWidthPx: Float, gapPx: Float, maxBars: Int): Int {
        if (widthPx <= 0f || barWidthPx <= 0f || maxBars <= 0) return 0
        val fit = ((widthPx + gapPx) / (barWidthPx + gapPx.coerceAtLeast(0f))).toInt()
        return fit.coerceIn(0, maxBars)
    }
}

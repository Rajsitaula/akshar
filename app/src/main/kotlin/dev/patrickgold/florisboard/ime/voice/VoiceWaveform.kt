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

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private const val MAX_WAVEFORM_BARS = 48
private const val QUIET_ALPHA = 0.35f
private val MaxWaveformHeight = 64.dp

/** Reads the system animator duration scale. 0 means the user turned animations off. */
internal fun readAnimatorDurationScale(context: Context): Float = try {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
} catch (_: Exception) {
    1f
}

/** The waveform, or the static level bar when the user turned animations off. Read once per panel. */
@Composable
internal fun rememberVoiceWaveformMode(): VoiceWaveformMode {
    val context = LocalContext.current
    return remember(context) { VoiceWaveformPolicy.mode(readAnimatorDurationScale(context)) }
}

/**
 * Draws the real microphone level. Nothing here moves by itself: with [active] false, or while the
 * level is 0, the drawing is flat and still.
 *
 * [level] is sampled on a timer instead of collected, because a state flow does not emit while the
 * level stays the same and the waveform has to keep scrolling through silence.
 *
 * The level only invalidates the drawing. It never causes recomposition or layout.
 */
@Composable
internal fun VoiceLevelIndicator(
    level: StateFlow<Float>,
    active: Boolean,
    mode: VoiceWaveformMode,
    color: Color,
    modifier: Modifier = Modifier,
) {
    when (mode) {
        VoiceWaveformMode.ANIMATED -> VoiceWaveform(level, active, color, modifier)
        VoiceWaveformMode.STATIC_BAR -> VoiceLevelBar(level, active, color, modifier)
    }
}

@Composable
private fun VoiceWaveform(
    level: StateFlow<Float>,
    active: Boolean,
    color: Color,
    modifier: Modifier,
) {
    val history = remember { VoiceWaveformHistory(MAX_WAVEFORM_BARS) }
    var frame by remember { mutableIntStateOf(0) }

    LaunchedEffect(level, active) {
        if (!active) {
            history.clear()
            frame++
            return@LaunchedEffect
        }
        while (true) {
            history.push(level.value)
            frame++
            delay(VoiceWaveformPolicy.SAMPLE_INTERVAL_MS)
        }
    }

    Canvas(modifier = modifier.clearAndSetSemantics { }) {
        // Reading the frame counter here redraws on every sample without recomposing.
        if (frame < 0) return@Canvas
        val barWidth = 3.dp.toPx()
        val gap = 3.dp.toPx()
        val count = VoiceWaveformPolicy.barCount(size.width, barWidth, gap, history.capacity)
        if (count <= 0 || size.height <= 0f) return@Canvas
        val totalWidth = count * barWidth + (count - 1) * gap
        val left = (size.width - totalWidth) / 2f
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        // Tall keyboards must not turn the waveform into a wall of bars.
        val fullHeight = size.height.coerceAtMost(MaxWaveformHeight.toPx())
        for (bar in 0 until count) {
            // The newest level is the rightmost bar; bars without a sample yet stay flat.
            val index = history.size - count + bar
            val barLevel = if (index >= 0) history[index] else 0f
            val barHeight = (fullHeight * VoiceWaveformPolicy.barFraction(barLevel)).coerceAtLeast(barWidth)
            drawRoundRect(
                color = if (barLevel > 0f) color else color.copy(alpha = color.alpha * QUIET_ALPHA),
                topLeft = Offset(left + bar * (barWidth + gap), (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun VoiceLevelBar(
    level: StateFlow<Float>,
    active: Boolean,
    color: Color,
    modifier: Modifier,
) {
    var shown by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(level, active) {
        if (!active) {
            shown = 0f
            return@LaunchedEffect
        }
        while (true) {
            shown = level.value
            delay(VoiceWaveformPolicy.STATIC_SAMPLE_INTERVAL_MS)
        }
    }

    Canvas(modifier = modifier.clearAndSetSemantics { }) {
        val segments = VoiceWaveformPolicy.LEVEL_BAR_SEGMENTS
        val lit = VoiceWaveformPolicy.litSegments(shown, segments)
        val gap = 4.dp.toPx()
        val barHeight = 8.dp.toPx().coerceAtMost(size.height)
        val maxWidth = 240.dp.toPx().coerceAtMost(size.width)
        val segmentWidth = (maxWidth - (segments - 1) * gap) / segments
        if (segmentWidth <= 0f || barHeight <= 0f) return@Canvas
        val left = (size.width - maxWidth) / 2f
        val radius = CornerRadius(barHeight / 2f, barHeight / 2f)
        for (segment in 0 until segments) {
            drawRoundRect(
                color = if (segment < lit) color else color.copy(alpha = color.alpha * QUIET_ALPHA),
                topLeft = Offset(left + segment * (segmentWidth + gap), (size.height - barHeight) / 2f),
                size = Size(segmentWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

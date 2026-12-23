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

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class VoiceLevelTest {
    private fun assertNear(expected: Float, actual: Float, message: String? = null) {
        assertTrue(abs(expected - actual) < 1e-4f, "${message ?: "value"}: expected $expected but was $actual")
    }

    @Test
    fun `loudness is normalised to zero through one`() {
        assertNear(0f, VoiceLevelMeter.normalize(-2f))
        assertNear(1f, VoiceLevelMeter.normalize(10f))
        assertNear(0.5f, VoiceLevelMeter.normalize(4f))
        assertNear(0f, VoiceLevelMeter.normalize(-120f))
        assertNear(1f, VoiceLevelMeter.normalize(90f))
        assertNear(0f, VoiceLevelMeter.normalize(Float.NaN))
        assertNear(0f, VoiceLevelMeter.normalize(Float.NEGATIVE_INFINITY))
        assertNear(1f, VoiceLevelMeter.normalize(Float.POSITIVE_INFINITY))
        // A range that is empty or upside down gives silence, not a division by zero.
        assertNear(0f, VoiceLevelMeter.normalize(5f, minDb = 3f, maxDb = 3f))
        assertNear(0f, VoiceLevelMeter.normalize(5f, minDb = 10f, maxDb = -2f))
        assertNear(0.25f, VoiceLevelMeter.normalize(5f, minDb = 0f, maxDb = 20f))
    }

    @Test
    fun `level rises fast and falls slowly`() {
        val meter = VoiceLevelMeter()
        assertNear(0f, meter.level)
        assertNear(0.6f, meter.update(10f))
        assertNear(0.84f, meter.update(10f))
        // Silence: one step of the slower release.
        assertNear(0.672f, meter.update(-2f))
        assertNear(0.672f, meter.level)
        meter.reset()
        assertNear(0f, meter.level)
    }

    @Test
    fun `level stays inside zero and one and settles on a steady input`() {
        val meter = VoiceLevelMeter()
        val inputs = listOf(200f, -200f, Float.NaN, 10f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 3f)
        for (input in inputs) {
            val level = meter.update(input)
            assertTrue(level in 0f..1f, "level $level for input $input")
        }
        repeat(60) { meter.update(4f) }
        assertNear(0.5f, meter.level, "steady 4 dB")
        repeat(80) { meter.update(-2f) }
        assertNear(0f, meter.level, "steady silence")
    }

    @Test
    fun `custom range and smoothing are honoured`() {
        val meter = VoiceLevelMeter(minDb = 0f, maxDb = 20f, attack = 1f, release = 1f)
        assertNear(0.5f, meter.update(10f))
        assertNear(0f, meter.update(0f))
    }

    @Test
    fun `history keeps the newest levels oldest first`() {
        val history = VoiceWaveformHistory(3)
        assertEquals(3, history.capacity)
        assertEquals(0, history.size)
        history.push(0.1f)
        history.push(0.2f)
        assertEquals(2, history.size)
        assertNear(0.1f, history[0])
        assertNear(0.2f, history[1])
        history.push(0.3f)
        history.push(0.4f)
        history.push(0.5f)
        assertEquals(3, history.size)
        assertNear(0.3f, history[0])
        assertNear(0.4f, history[1])
        assertNear(0.5f, history[2])
        history.clear()
        assertEquals(0, history.size)
        history.push(0.9f)
        assertNear(0.9f, history[0])
    }

    @Test
    fun `history clamps bad levels and refuses bad indexes`() {
        val history = VoiceWaveformHistory(2)
        history.push(7f)
        history.push(Float.NaN)
        assertNear(1f, history[0])
        assertNear(0f, history[1])
        history.push(-3f)
        assertNear(0f, history[1])
        assertFailsWith<IllegalArgumentException> { history[2] }
        assertFailsWith<IllegalArgumentException> { history[-1] }
        assertFailsWith<IllegalArgumentException> { VoiceWaveformHistory(4)[0] }
        // A capacity that makes no sense still gives a working one-slot history.
        val tiny = VoiceWaveformHistory(0)
        tiny.push(0.4f)
        tiny.push(0.6f)
        assertEquals(1, tiny.size)
        assertNear(0.6f, tiny[0])
    }

    @Test
    fun `animations turned off choose the static level bar`() {
        assertEquals(VoiceWaveformMode.STATIC_BAR, VoiceWaveformPolicy.mode(0f))
        assertEquals(VoiceWaveformMode.STATIC_BAR, VoiceWaveformPolicy.mode(-1f))
        assertEquals(VoiceWaveformMode.STATIC_BAR, VoiceWaveformPolicy.mode(Float.NaN))
        assertEquals(VoiceWaveformMode.ANIMATED, VoiceWaveformPolicy.mode(1f))
        assertEquals(VoiceWaveformMode.ANIMATED, VoiceWaveformPolicy.mode(0.5f))
        assertEquals(VoiceWaveformMode.ANIMATED, VoiceWaveformPolicy.mode(10f))
    }

    @Test
    fun `bars never vanish and never overflow`() {
        assertNear(VoiceWaveformPolicy.MIN_BAR_FRACTION, VoiceWaveformPolicy.barFraction(0f))
        assertNear(1f, VoiceWaveformPolicy.barFraction(1f))
        assertNear(0.54f, VoiceWaveformPolicy.barFraction(0.5f))
        assertNear(VoiceWaveformPolicy.MIN_BAR_FRACTION, VoiceWaveformPolicy.barFraction(Float.NaN))
        assertNear(VoiceWaveformPolicy.MIN_BAR_FRACTION, VoiceWaveformPolicy.barFraction(-4f))
        assertNear(1f, VoiceWaveformPolicy.barFraction(4f))
    }

    @Test
    fun `static bar lights segments by level`() {
        assertEquals(0, VoiceWaveformPolicy.litSegments(0f))
        assertEquals(0, VoiceWaveformPolicy.litSegments(-1f))
        assertEquals(0, VoiceWaveformPolicy.litSegments(Float.NaN))
        assertEquals(1, VoiceWaveformPolicy.litSegments(0.01f))
        assertEquals(4, VoiceWaveformPolicy.litSegments(0.5f))
        assertEquals(8, VoiceWaveformPolicy.litSegments(1f))
        assertEquals(8, VoiceWaveformPolicy.litSegments(3f))
        assertEquals(0, VoiceWaveformPolicy.litSegments(0.7f, segments = 0))
        assertEquals(2, VoiceWaveformPolicy.litSegments(0.5f, segments = 4))
        var previous = 0
        for (step in 0..100) {
            val lit = VoiceWaveformPolicy.litSegments(step / 100f)
            assertTrue(lit >= previous, "segments must not drop as the level rises")
            previous = lit
        }
    }

    @Test
    fun `bar count fits the width and respects the cap`() {
        assertEquals(17, VoiceWaveformPolicy.barCount(widthPx = 100f, barWidthPx = 4f, gapPx = 2f, maxBars = 64))
        assertEquals(10, VoiceWaveformPolicy.barCount(widthPx = 100f, barWidthPx = 4f, gapPx = 2f, maxBars = 10))
        assertEquals(1, VoiceWaveformPolicy.barCount(widthPx = 4f, barWidthPx = 4f, gapPx = 2f, maxBars = 64))
        assertEquals(0, VoiceWaveformPolicy.barCount(widthPx = 3f, barWidthPx = 4f, gapPx = 2f, maxBars = 64))
        assertEquals(0, VoiceWaveformPolicy.barCount(widthPx = 0f, barWidthPx = 4f, gapPx = 2f, maxBars = 64))
        assertEquals(0, VoiceWaveformPolicy.barCount(widthPx = 100f, barWidthPx = 0f, gapPx = 2f, maxBars = 64))
        assertEquals(0, VoiceWaveformPolicy.barCount(widthPx = 100f, barWidthPx = 4f, gapPx = 2f, maxBars = 0))
    }
}

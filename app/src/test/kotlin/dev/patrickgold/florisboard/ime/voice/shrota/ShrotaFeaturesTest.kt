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
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShrotaFeaturesTest {
    private fun tones(samples: Int): FloatArray = FloatArray(samples) { n ->
        (0.5 * sin(2.0 * PI * 437.0 * n / 16000.0) + 0.25 * sin(2.0 * PI * 1810.0 * n / 16000.0)).toFloat()
    }

    private fun identityCmvn() = ShrotaFeatures(FloatArray(80), FloatArray(80) { 1f })

    @Test
    fun `frame count follows the reference convention of 240 samples of zero history`() {
        assertEquals(0, ShrotaFeatures.frameCount(0))
        assertEquals(0, ShrotaFeatures.frameCount(159))
        assertEquals(1, ShrotaFeatures.frameCount(160))
        assertEquals(10, ShrotaFeatures.frameCount(1600))
        assertEquals(100, ShrotaFeatures.frameCount(16000))
    }

    @Test
    fun `log-mel values match the Python reference pipeline`() {
        // Expected values were produced by the numpy port of upstream js/features.js for the same
        // two-tone signal with an identity CMVN.
        val expected = listOf(
            Triple(0, 0, -1.026651),
            Triple(0, 12, 1.014843),
            Triple(0, 40, 0.127732),
            Triple(4, 5, -12.332384),
            Triple(4, 12, -4.354570),
            Triple(4, 13, 3.107996),
            Triple(4, 38, -8.205919),
            Triple(4, 60, -23.025851),
            Triple(9, 12, -4.353673),
            Triple(9, 39, -1.330101),
            Triple(9, 79, -23.025851),
        )
        val pcm = tones(1600)
        val out = FloatArray(10 * ShrotaFeatures.NUM_MELS)
        identityCmvn().compute(pcm, pcm.size, 0, 10, out, 0)
        for ((frame, mel, value) in expected) {
            val actual = out[frame * ShrotaFeatures.NUM_MELS + mel].toDouble()
            assertTrue(abs(actual - value) < 2e-3, "frame $frame mel $mel: expected $value but was $actual")
        }
    }

    @Test
    fun `frames computed incrementally equal frames computed in one pass`() {
        val pcm = tones(4000)
        val features = identityCmvn()
        val frames = ShrotaFeatures.frameCount(pcm.size)
        val whole = FloatArray(frames * ShrotaFeatures.NUM_MELS)
        features.compute(pcm, pcm.size, 0, frames, whole, 0)
        val pieces = FloatArray(frames * ShrotaFeatures.NUM_MELS)
        features.compute(pcm, pcm.size, 0, 7, pieces, 0)
        features.compute(pcm, pcm.size, 7, frames - 7, pieces, 7 * ShrotaFeatures.NUM_MELS)
        assertTrue(whole.contentEquals(pieces))
    }

    @Test
    fun `cmvn is applied as mean subtraction and division by std`() {
        val pcm = tones(1600)
        val plain = FloatArray(10 * ShrotaFeatures.NUM_MELS)
        identityCmvn().compute(pcm, pcm.size, 0, 10, plain, 0)
        val scaled = FloatArray(10 * ShrotaFeatures.NUM_MELS)
        ShrotaFeatures(FloatArray(80) { 1f }, FloatArray(80) { 2f }).compute(pcm, pcm.size, 0, 10, scaled, 0)
        for (i in plain.indices) {
            assertTrue(abs((plain[i] - 1f) / 2f - scaled[i]) < 1e-4f)
        }
    }

    @Test
    fun `cmvn json from the model pack is parsed`() {
        val mean = (0 until 80).joinToString(",") { "0.0" }
        val std = (0 until 80).joinToString(",") { "1.0" }
        val features = ShrotaModelPack.featuresFromCmvnJson("{\"mean\":[$mean],\"std\":[$std]}")
        val pcm = tones(1600)
        val a = FloatArray(10 * ShrotaFeatures.NUM_MELS)
        val b = FloatArray(10 * ShrotaFeatures.NUM_MELS)
        features.compute(pcm, pcm.size, 0, 10, a, 0)
        identityCmvn().compute(pcm, pcm.size, 0, 10, b, 0)
        assertTrue(a.contentEquals(b))
    }
}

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

import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceBenchFormatTest {
    @Test
    fun `a value that was not measured is written in words`() {
        assertEquals("NOT_MEASURED", VoiceBenchFormat.ms(null))
        assertEquals("NOT_MEASURED", VoiceBenchFormat.megabytes(null))
        assertEquals("NOT_MEASURED", VoiceBenchFormat.factor(null))
        assertEquals("NOT_MEASURED", VoiceBenchFormat.rateSpread(null))
        assertEquals("NOT_MEASURED", VoiceBenchFormat.msSpread(null))
        assertEquals("no reference", VoiceBenchFormat.percent(null))
    }

    @Test
    fun `times rates and sizes`() {
        assertEquals("0 ms", VoiceBenchFormat.ms(0.4))
        assertEquals("95 ms", VoiceBenchFormat.ms(95.2))
        assertEquals("1.25 s", VoiceBenchFormat.ms(1250.0))
        assertEquals("12.3 s", VoiceBenchFormat.ms(12_340.0))
        assertEquals("2.05 s", VoiceBenchFormat.seconds(2.05))
        assertEquals("25.0%", VoiceBenchFormat.percent(0.25))
        assertEquals("200.0%", VoiceBenchFormat.percent(2.0))
        assertEquals("0.250", VoiceBenchFormat.factor(0.25))
        assertEquals("31.5 MB", VoiceBenchFormat.megabytes(31.5))
        assertEquals("64 kB", VoiceBenchFormat.bytes(65_536))
        assertEquals("9.2 MB", VoiceBenchFormat.bytes(9_600_044))
        assertEquals("0:00.0", VoiceBenchFormat.clock(0.0))
        assertEquals("0:03.4", VoiceBenchFormat.clock(3456.0))
        assertEquals("2:05.0", VoiceBenchFormat.clock(125_000.0))
    }

    @Test
    fun `error lines name every count`() {
        assertEquals(
            "WER 25.0% (S 1, I 0, D 0 of 4 words)",
            VoiceBenchFormat.errors("WER", ErrorCounts(1, 0, 0, 4), "words"),
        )
        assertEquals(
            "CER no reference (S 0, I 2, D 0 of 0 characters)",
            VoiceBenchFormat.errors("CER", ErrorCounts(0, 2, 0, 0), "characters"),
        )
        assertEquals(
            "CER NOT_MEASURED (text too long to align on the phone)",
            VoiceBenchFormat.errors("CER", null, "characters"),
        )
    }

    @Test
    fun `spread and consistency lines`() {
        assertEquals(
            "mean 18.8%, min 0.0%, max 50.0%, sd 23.9%, n 4",
            VoiceBenchFormat.rateSpread(VoiceBenchMetrics.spread(listOf(0.0, 0.25, 0.0, 0.5))),
        )
        assertEquals(
            "mean 25.0%, min 25.0%, max 25.0%, n 1",
            VoiceBenchFormat.rateSpread(VoiceBenchMetrics.spread(listOf(0.25))),
        )
        assertEquals(
            "mean 200 ms, min 100 ms, max 300 ms, sd 100 ms, n 3",
            VoiceBenchFormat.msSpread(VoiceBenchMetrics.spread(listOf(100.0, 200.0, 300.0))),
        )
        assertEquals("one attempt, nothing to compare", VoiceBenchFormat.consistency(Consistency(1, 1, 0, 0, 1)))
        assertEquals("the same text in all 3 attempts", VoiceBenchFormat.consistency(Consistency(3, 1, 3, 0, 3)))
        assertEquals(
            "3 different texts in 4 attempts (5 of 6 pairs differ)",
            VoiceBenchFormat.consistency(Consistency(4, 3, 6, 5, 2)),
        )
    }
}

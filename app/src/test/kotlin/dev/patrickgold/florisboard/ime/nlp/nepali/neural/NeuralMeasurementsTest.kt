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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The numbers of the device report: which durations are kept, that a private session adds none,
 * and that the report is made of counters and durations and never of typed text.
 */
class NeuralMeasurementsTest {
    private class Fixture(heapSteps: List<Long> = emptyList()) {
        val runtime = FakeSeq2SeqRuntime()
        private val heap = heapSteps.iterator()
        val controller = NeuralTransliterationController(
            load = { NeuralLoad.Loaded(runtime.asLoaded()) },
            config = NeuralControllerConfig(idleReleaseMillis = 0L),
            nativeHeapBytes = { if (heap.hasNext()) heap.next() else NeuralDeviceReport.UNKNOWN_BYTES },
        )

        fun ask(word: String, mayRemember: Boolean = true): NeuralBeam = runBlocking {
            controller.beam(word, controller.newRequest(), mayRemember)
        }
    }

    @Test
    fun `a window keeps the newest durations and counts all of them`() {
        val window = NeuralDurationWindow(capacity = 4)
        assertEquals(NeuralDurationSummary.EMPTY, window.summary())
        for (ms in listOf(100.0, 1.0, 2.0, 3.0, 4.0)) window.add(ms)
        val summary = window.summary()
        assertEquals(5L, summary.total)
        assertEquals(4, summary.samples)
        // The oldest value (100) has been pushed out.
        assertEquals(4.0, summary.max)
        assertEquals(2.5, summary.mean)
        assertEquals(3.0, summary.p50)
        assertEquals(4.0, summary.p95)
        window.clear()
        assertEquals(NeuralDurationSummary.EMPTY, window.summary())
    }

    @Test
    fun `percentiles are in order and are those of the desktop measurements`() {
        val window = NeuralDurationWindow()
        for (i in 1..100) window.add(i.toDouble())
        val summary = window.summary()
        assertEquals(100, summary.samples)
        // Index floor(p * n) of the sorted samples.
        assertEquals(51.0, summary.p50)
        assertEquals(91.0, summary.p90)
        assertEquals(96.0, summary.p95)
        assertEquals(100.0, summary.p99)
        assertEquals(100.0, summary.max)
    }

    @Test
    fun `every decoded word adds a duration, a remembered word and a stopped request add none`() {
        val f = Fixture()
        try {
            f.ask("namaste")
            f.ask("ghar")
            f.ask("namaste") // answered from memory: the model did not run
            val stale = f.controller.newRequest()
            f.controller.newRequest()
            runBlocking { f.controller.beam("pani", stale, mayRemember = true) }
            val status = f.controller.status()
            assertEquals(2L, status.inferenceTimes.total)
            assertEquals(2L, status.waitTimes.total)
            assertEquals(1L, status.loadTimes.total)
            assertTrue(status.inferenceTimes.p50 <= status.inferenceTimes.p95)
            assertTrue(status.inferenceTimes.p95 <= status.inferenceTimes.max)
            assertEquals(status.lastLoadMillis, status.firstLoadMillis)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a private session adds no duration at all`() {
        val f = Fixture()
        try {
            f.ask("namaste", mayRemember = false)
            f.ask("ghar", mayRemember = false)
            val status = f.controller.status()
            assertEquals(2L, status.inferences)
            assertEquals(0L, status.inferenceTimes.total)
            assertEquals(0L, status.waitTimes.total)
            assertEquals(0.0, status.lastInferenceMillis)
            assertEquals(0, status.cachedWords)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `the native heap is read around the load and after the warm-up word`() {
        val mib = 1024L * 1024L
        // Before the load, after the load, after the warm-up word.
        val f = Fixture(heapSteps = listOf(40 * mib, 52 * mib, 55 * mib))
        try {
            f.controller.warmUp()
            f.controller.awaitIdle()
            val status = f.controller.status()
            assertEquals(12 * mib, status.nativeHeapGrowthOnLoadBytes)
            assertEquals(15 * mib, status.nativeHeapGrowthWarmBytes)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `without a heap reading the report says so and guesses nothing`() {
        val f = Fixture()
        try {
            f.ask("namaste")
            val status = f.controller.status()
            assertEquals(NeuralDeviceReport.UNKNOWN_BYTES, status.nativeHeapGrowthOnLoadBytes)
            val text = NeuralDeviceReport.formatStatus(status, f.controller.config, "Test runtime")
            assertTrue("native heap growth by load not read" in text, text)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `clearing resets the durations and keeps the model`() {
        val f = Fixture()
        try {
            f.ask("namaste")
            f.controller.resetMeasurements()
            val status = f.controller.status()
            assertEquals(0L, status.inferenceTimes.total)
            assertEquals(0L, status.loadTimes.total)
            assertEquals(NeuralState.READY, status.state)
            assertFalse(f.runtime.closed)
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `the report holds numbers and names of the build, and no typed word`() {
        val f = Fixture()
        try {
            val typed = listOf("namaste", "ghar", "kathmandu")
            for (word in typed) f.ask(word)
            val facts = NeuralDeviceFacts(
                appPackage = "org.projectakshar.keyboard.debug.neural",
                appVersion = "0.9.0-alpha.1",
                build = "offline voice edition, debug, neural build",
                device = "Maker Model",
                android = "Android 14 (API 34)",
                abis = "arm64-v8a",
                cores = 8,
                totalRamBytes = 6L * 1024L * 1024L * 1024L,
                lowRamDevice = false,
                nativeHeapBytes = 64L * 1024L * 1024L,
                javaHeapUsedBytes = 20L * 1024L * 1024L,
                processPssBytes = 150L * 1024L * 1024L + 512L * 1024L,
            )
            val report = NeuralDeviceReport.format(
                facts = facts,
                status = f.controller.status(),
                config = f.controller.config,
                runtimeName = "Test runtime",
                rows = NeuralRowCounts(replaced = 2, dropped = 1),
            )
            assertTrue("rows replaced by the model 2, late answers dropped 1" in report, report)
            assertTrue("app: org.projectakshar.keyboard.debug.neural 0.9.0-alpha.1" in report, report)
            assertTrue("RAM 6144.0 MiB" in report, report)
            assertTrue("PSS 150.5 MiB" in report, report)
            assertTrue("words 3" in report, report)
            assertTrue("model ms per word: p50 " in report, report)
            assertTrue("(newest 3 of 3)" in report, report)
            for (word in typed) {
                assertFalse(word in report, "the report holds the typed word $word")
                assertFalse(FakeSeq2SeqRuntime.bestSpelling(word) in report, "the report holds a spelling of $word")
            }
            val header = NeuralDeviceReport.asExportHeader(report)
            assertTrue(header.lineSequence().filter { it.isNotEmpty() }.all { it.startsWith("# ") }, header)
            assertTrue(header.endsWith("\n"))
        } finally {
            f.controller.shutdown()
        }
    }

    @Test
    fun `a report before the first use says that the model was not used`() {
        val facts = NeuralDeviceFacts(
            appPackage = "p", appVersion = "v", build = "b", device = "d", android = "a", abis = "x", cores = 4,
            totalRamBytes = NeuralDeviceReport.UNKNOWN_BYTES, lowRamDevice = true,
            nativeHeapBytes = 0L, javaHeapUsedBytes = 0L, processPssBytes = 0L,
        )
        val report = NeuralDeviceReport.format(facts, null, NeuralControllerConfig(), "Test runtime")
        assertTrue("state: not used yet in this process" in report, report)
        assertTrue("RAM not read, low-RAM device" in report, report)
    }
}

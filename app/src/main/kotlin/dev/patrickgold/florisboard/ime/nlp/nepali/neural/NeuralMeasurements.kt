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

/**
 * Summary of a set of durations in milliseconds. Numbers only: nothing here can hold typed text.
 *
 * @property total durations ever added.
 * @property samples the newest durations, from which the other values are computed.
 */
data class NeuralDurationSummary(
    val total: Long,
    val samples: Int,
    val mean: Double,
    val p50: Double,
    val p90: Double,
    val p95: Double,
    val p99: Double,
    val max: Double,
) {
    companion object {
        val EMPTY = NeuralDurationSummary(0L, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    }
}

/**
 * The newest [capacity] durations of one kind (model time per word, waiting time, load time), kept in
 * memory only, for the device report of the developer tools. A percentile is the value at index
 * `floor(p * n)` of the sorted samples, the definition the desktop measurements use.
 */
class NeuralDurationWindow(private val capacity: Int = DEFAULT_CAPACITY) {
    private val values = DoubleArray(capacity)
    private var total = 0L

    @Synchronized
    fun add(millis: Double) {
        values[(total % capacity).toInt()] = millis
        total++
    }

    @Synchronized
    fun summary(): NeuralDurationSummary {
        val n = minOf(total, capacity.toLong()).toInt()
        if (n == 0) return NeuralDurationSummary.EMPTY
        val sorted = values.copyOf(n)
        sorted.sort()
        fun at(p: Double): Double = sorted[minOf(n - 1, (p * n).toInt())]
        return NeuralDurationSummary(
            total = total,
            samples = n,
            mean = sorted.sum() / n,
            p50 = at(0.50),
            p90 = at(0.90),
            p95 = at(0.95),
            p99 = at(0.99),
            max = sorted[n - 1],
        )
    }

    @Synchronized
    fun clear() {
        total = 0L
    }

    companion object {
        const val DEFAULT_CAPACITY = 512
    }
}

/** How often the model's answer replaced the rule row, and how often a late answer was dropped. */
data class NeuralRowCounts(val replaced: Long, val dropped: Long)

/**
 * What the device report says about the device and the build. Gathered by the Android side; this
 * class and [NeuralDeviceReport.format] are plain values and text, so the report is unit-tested.
 */
data class NeuralDeviceFacts(
    val appPackage: String,
    val appVersion: String,
    val build: String,
    val device: String,
    val android: String,
    val abis: String,
    val cores: Int,
    val totalRamBytes: Long,
    val lowRamDevice: Boolean,
    val nativeHeapBytes: Long,
    val javaHeapUsedBytes: Long,
    val processPssBytes: Long,
)

/**
 * The device report of neural transliteration: load times, time per word, waiting time and memory,
 * as the owner reads them off a phone. It is built from counters and durations. No typed word, no
 * candidate and no field name is part of it, so it may be shown and exported whether or not the
 * diagnostics log is switched on.
 */
object NeuralDeviceReport {
    /** A byte count that could not be read on this platform. */
    const val UNKNOWN_BYTES = -1L

    private const val BYTES_PER_MIB = 1024.0 * 1024.0

    /**
     * Why the model is not used in this process, in the words of the status line ("no runtime (this
     * build has no runtime)"), or `null` while it can be used. The detail names files, sizes and
     * exception classes; no typed text can be in it.
     */
    fun formatUnavailable(status: NeuralStatus): String? {
        val reason = status.unavailable ?: return null
        val name = reason.name.lowercase().replace('_', ' ')
        return if (status.detail.isEmpty()) name else "$name (${status.detail})"
    }

    /**
     * The model's part of the report: what the status line of the developer tools shows.
     *
     * @param rows how often the model's answer replaced the rule row and how often a late answer was
     *   dropped (`NeuralRowGuard`), or `null` when no keyboard has typed yet.
     */
    fun formatStatus(
        status: NeuralStatus,
        config: NeuralControllerConfig,
        runtimeName: String,
        rows: NeuralRowCounts? = null,
    ): String =
        buildString {
            append(TransliterationModelPack.DISPLAY_NAME).append(", ").append(runtimeName)
            append(", threads ").append(config.threads).append(", beam ").append(config.beamWidth).append('\n')
            append("state: ").append(status.state.name.lowercase().replace('_', ' '))
            formatUnavailable(status)?.let { append(": ").append(it) }
            append('\n')
            if (status.ranker.isNotEmpty()) append("ranker: ").append(status.ranker).append('\n')
            append("loads ").append(status.loads)
            append(", releases ").append(status.releases)
            append(", sessions ended ").append(status.sessionsEnded).append('\n')
            append("load ms: first ").append(oneDecimal(status.firstLoadMillis))
            append(", last ").append(oneDecimal(status.lastLoadMillis))
            append(", max ").append(oneDecimal(status.loadTimes.max)).append('\n')
            append("words ").append(status.inferences)
            append(", stopped ").append(status.cancelled)
            append(", remembered now ").append(status.cachedWords).append('\n')
            if (rows != null) {
                append("rows replaced by the model ").append(rows.replaced)
                append(", late answers dropped ").append(rows.dropped).append('\n')
            }
            append("model ms per word: ").append(durations(status.inferenceTimes)).append('\n')
            append("wait ms before the model started: ").append(durations(status.waitTimes)).append('\n')
            append("model files ").append(mib(status.modelBytes))
            append(", native heap growth by load ").append(mib(status.nativeHeapGrowthOnLoadBytes))
            append(", after the warm-up word ").append(mib(status.nativeHeapGrowthWarmBytes))
        }

    /**
     * The whole report: the device and build, then [formatStatus], then the parity self-test.
     *
     * @param parity the last result of [NeuralParitySelfTest] in this process, or `null`.
     */
    fun format(
        facts: NeuralDeviceFacts,
        status: NeuralStatus?,
        config: NeuralControllerConfig,
        runtimeName: String,
        rows: NeuralRowCounts? = null,
        parity: NeuralParityResult? = null,
    ): String = buildString {
        append("Akshar neural transliteration: device report\n")
        append("app: ").append(facts.appPackage).append(' ').append(facts.appVersion)
        append(" (").append(facts.build).append(")\n")
        append("device: ").append(facts.device).append(", ").append(facts.android)
        append(", ").append(facts.abis).append(", ").append(facts.cores).append(" cores")
        append(", RAM ").append(mib(facts.totalRamBytes))
        if (facts.lowRamDevice) append(", low-RAM device")
        append('\n')
        append("process now: native heap ").append(mib(facts.nativeHeapBytes))
        append(", Java heap used ").append(mib(facts.javaHeapUsedBytes))
        append(", PSS ").append(mib(facts.processPssBytes)).append('\n')
        if (status == null) {
            append(TransliterationModelPack.DISPLAY_NAME).append(", ").append(runtimeName).append('\n')
            append("state: not used yet in this process")
        } else {
            append(formatStatus(status, config, runtimeName, rows))
        }
        append('\n')
        if (parity == null) {
            append("parity self-test: not run in this process")
        } else {
            append(NeuralParitySelfTest.format(parity))
        }
    }

    /** [report] as comment lines, to stand in front of the exported diagnostics log. */
    fun asExportHeader(report: String): String =
        report.lineSequence().joinToString(separator = "") { "# $it\n" }

    private fun durations(summary: NeuralDurationSummary): String {
        if (summary.samples == 0) return "no sample yet"
        return "p50 ${oneDecimal(summary.p50)}, p90 ${oneDecimal(summary.p90)}, p95 ${oneDecimal(summary.p95)}, " +
            "p99 ${oneDecimal(summary.p99)}, max ${oneDecimal(summary.max)}, mean ${oneDecimal(summary.mean)} " +
            "(newest ${summary.samples} of ${summary.total})"
    }

    private fun mib(bytes: Long): String =
        if (bytes == UNKNOWN_BYTES) "not read" else oneDecimal(bytes / BYTES_PER_MIB) + " MiB"

    private fun oneDecimal(value: Double): String {
        val tenths = Math.round(value * 10.0)
        val sign = if (tenths < 0) "-" else ""
        val magnitude = Math.abs(tenths)
        return sign + (magnitude / 10) + "." + (magnitude % 10)
    }
}

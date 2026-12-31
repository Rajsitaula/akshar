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

package org.akshar.bench

import com.sun.management.OperatingSystemMXBean
import com.sun.management.ThreadMXBean
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType

/**
 * Process memory, GC, thread CPU, and thread allocation telemetry for the JVM benchmark runner.
 * Separates live JVM heap (after GC) from Linux resident anonymous (`RssAnon`), file-backed
 * mapped pages (`RssFile`), proportional set size (`Pss`), private dirty pages, and peak RSS
 * (`VmHWM`).
 */
object ProcMemoryMetrics {
    private val threadBean: ThreadMXBean? =
        ManagementFactory.getThreadMXBean() as? ThreadMXBean

    private val osBean: OperatingSystemMXBean? =
        ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean

    init {
        try {
            if (threadBean?.isThreadAllocatedMemorySupported == true &&
                !threadBean.isThreadAllocatedMemoryEnabled
            ) {
                threadBean.isThreadAllocatedMemoryEnabled = true
            }
            if (threadBean?.isThreadCpuTimeSupported == true &&
                !threadBean.isThreadCpuTimeEnabled
            ) {
                threadBean.isThreadCpuTimeEnabled = true
            }
        } catch (_: Throwable) {
            // Leave flags as reported by the runtime.
        }
    }

    val isAllocSupported: Boolean
        get() = threadBean?.isThreadAllocatedMemorySupported == true &&
            threadBean.isThreadAllocatedMemoryEnabled

    fun currentThreadAllocatedBytes(): Long {
        if (!isAllocSupported) return -1L
        return threadBean?.currentThreadAllocatedBytes ?: -1L
    }

    fun currentThreadCpuNanos(): Long {
        return try {
            threadBean?.currentThreadCpuTime ?: -1L
        } catch (_: Throwable) {
            -1L
        }
    }

    fun processCpuNanos(): Long {
        return try {
            osBean?.processCpuTime ?: -1L
        } catch (_: Throwable) {
            -1L
        }
    }

    fun jvmUptimeMs(): Long = ManagementFactory.getRuntimeMXBean().uptime

    fun settleLiveHeap() {
        repeat(3) {
            System.gc()
            try {
                Thread.sleep(25L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    data class GcCounters(val count: Long, val timeMs: Long)

    fun readGcCounters(): GcCounters {
        var count = 0L
        var timeMs = 0L
        for (gc in ManagementFactory.getGarbageCollectorMXBeans()) {
            val c = gc.collectionCount
            val t = gc.collectionTime
            if (c > 0) count += c
            if (t > 0) timeMs += t
        }
        return GcCounters(count, timeMs)
    }

    fun resetPeakPools() {
        for (pool in ManagementFactory.getMemoryPoolMXBeans()) {
            try {
                pool.resetPeakUsage()
            } catch (_: Throwable) {
                // Ignore unsupported pools.
            }
        }
    }

    fun peakHeapUsedBytes(): Long {
        var sum = 0L
        for (pool in ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.type == MemoryType.HEAP) {
                val u = pool.peakUsage?.used ?: 0L
                if (u > 0) sum += u
            }
        }
        return sum
    }

    fun captureSnapshot(forceGc: Boolean, mappedAklmBytes: Long): JsonObject {
        if (forceGc) settleLiveHeap()
        val memBean = ManagementFactory.getMemoryMXBean()
        val heap = memBean.heapMemoryUsage
        val nonHeap = memBean.nonHeapMemoryUsage
        val status = parseProcKeyValuesKb(File("/proc/self/status"))
        val smaps = parseProcKeyValuesKb(File("/proc/self/smaps_rollup"))
        return buildJsonObject {
            put("forced_gc", forceGc)
            put("live_heap_bytes", heap.used)
            put("heap_committed_bytes", heap.committed)
            put("heap_max_bytes", heap.max)
            put("peak_heap_pools_bytes", peakHeapUsedBytes())
            put("non_heap_bytes", nonHeap.used)
            put("rss_total_kb", status["VmRSS"] ?: -1L)
            put("vm_hwm_kb", status["VmHWM"] ?: -1L)
            put("rss_anon_kb", status["RssAnon"] ?: -1L)
            put("rss_file_kb", status["RssFile"] ?: -1L)
            put("rss_shmem_kb", status["RssShmem"] ?: -1L)
            put("pss_total_kb", smaps["Pss"] ?: -1L)
            put("pss_anon_kb", smaps["Pss_Anon"] ?: -1L)
            put("pss_file_kb", smaps["Pss_File"] ?: -1L)
            put("private_dirty_kb", smaps["Private_Dirty"] ?: -1L)
            put("private_clean_kb", smaps["Private_Clean"] ?: -1L)
            put("shared_clean_kb", smaps["Shared_Clean"] ?: -1L)
            put("swap_kb", smaps["Swap"] ?: -1L)
            put("mapped_aklm_bytes", mappedAklmBytes)
        }
    }

    private fun parseProcKeyValuesKb(file: File): Map<String, Long> {
        if (!file.isFile) return emptyMap()
        val out = HashMap<String, Long>(24)
        try {
            for (line in file.readLines(Charsets.UTF_8)) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).trim()
                val rest = line.substring(colon + 1).trim()
                val firstToken = rest.split(Regex("\\s+")).firstOrNull() ?: continue
                val value = firstToken.toLongOrNull() ?: continue
                out[key] = value
            }
        } catch (_: Throwable) {
            // Return whatever was parsed.
        }
        return out
    }
}

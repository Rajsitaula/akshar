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

package org.florisboard.libnative

/**
 * Experimental offline JNI bridge into Akshar's stripped Rust INT8/INT4 seq2seq fallback
 * compiled inside `libfl_native.so`.
 *
 * Strictly offline and zero-asset by default: no model weights for this bridge are bundled in any
 * build (the TransliterationLM files of the keyboard run through ONNX Runtime, not through this
 * bridge). Callers must pass local filesystem paths (e.g., developer-sideloaded weights during
 * Android Studio device profiling or a future Akshar-owned openly-licensed model).
 */
object AksharNeuralBridge {
    @Volatile
    private var nativeAvailable: Boolean = false

    init {
        nativeAvailable = try {
            System.loadLibrary("fl_native")
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isNativeLibraryAvailable(): Boolean = nativeAvailable

    fun loadModel(weightsPath: String, metaPath: String): Boolean {
        if (!nativeAvailable) return false
        return try {
            nativeLoadModel(weightsPath, metaPath)
        } catch (_: Throwable) {
            false
        }
    }

    fun unloadModel() {
        if (!nativeAvailable) return
        try {
            nativeUnloadModel()
        } catch (_: Throwable) {
        }
    }

    fun isModelLoaded(): Boolean {
        if (!nativeAvailable) return false
        return try {
            nativeIsModelLoaded()
        } catch (_: Throwable) {
            false
        }
    }

    fun modelMemoryBytes(): Long {
        if (!nativeAvailable) return 0L
        return try {
            nativeModelMemoryBytes()
        } catch (_: Throwable) {
            0L
        }
    }

    fun cancelAll(): Long {
        if (!nativeAvailable) return 0L
        return try {
            nativeCancelAll()
        } catch (_: Throwable) {
            0L
        }
    }

    fun currentGeneration(): Long {
        if (!nativeAvailable) return 0L
        return try {
            nativeCurrentGeneration()
        } catch (_: Throwable) {
            0L
        }
    }

    fun beamSearch(
        roman: String,
        beamSize: Int = 3,
        maxResults: Int = 5,
        cancelGen: Long = 0L,
    ): List<Pair<String, Double>> {
        if (!nativeAvailable || roman.isEmpty()) return emptyList()
        val encoded = try {
            nativeBeamSearch(roman, beamSize, maxResults, cancelGen)
        } catch (_: Throwable) {
            return emptyList()
        }
        if (encoded.isEmpty()) return emptyList()
        val out = ArrayList<Pair<String, Double>>()
        for (line in encoded.split('\n')) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val word = line.substring(0, tab)
            val score = line.substring(tab + 1).toDoubleOrNull() ?: continue
            out.add(word to score)
        }
        return out
    }

    fun scoreCandidates(
        roman: String,
        candidates: List<String>,
        cancelGen: Long = 0L,
    ): DoubleArray {
        if (!nativeAvailable || roman.isEmpty() || candidates.isEmpty()) return DoubleArray(0)
        return try {
            nativeScoreCandidates(roman, candidates.joinToString("\n"), cancelGen)
        } catch (_: Throwable) {
            DoubleArray(0)
        }
    }

    @JvmStatic
    private external fun nativeLoadModel(weightsPath: String, metaPath: String): Boolean

    @JvmStatic
    private external fun nativeUnloadModel()

    @JvmStatic
    private external fun nativeIsModelLoaded(): Boolean

    @JvmStatic
    private external fun nativeModelMemoryBytes(): Long

    @JvmStatic
    private external fun nativeCancelAll(): Long

    @JvmStatic
    private external fun nativeCurrentGeneration(): Long

    @JvmStatic
    private external fun nativeBeamSearch(
        roman: String,
        beamSize: Int,
        maxResults: Int,
        cancelGen: Long,
    ): String

    @JvmStatic
    private external fun nativeScoreCandidates(
        roman: String,
        candidatesNewline: String,
        cancelGen: Long,
    ): DoubleArray
}

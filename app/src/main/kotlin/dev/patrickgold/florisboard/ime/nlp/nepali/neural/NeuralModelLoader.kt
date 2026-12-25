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

import org.akshar.linguistics.neural.LoadedNeuralModel
import java.io.IOException

/**
 * Opens the bundled model, and never throws: every way in which the files or the runtime can let
 * the keyboard down ends in a [NeuralLoad.Failed] with a reason for the developer tools, and the
 * keyboard then types with its rule engine as if neural transliteration were switched off.
 *
 * | What happens | Reason | Tried again in this process |
 * | --- | --- | --- |
 * | the package has no runtime library for this device (x86, a stripped package) | `NO_RUNTIME` | no |
 * | no model file in the package | `NOT_BUNDLED` | no |
 * | some model files are missing | `INCOMPLETE` | no |
 * | a file differs from its pinned size or SHA-256 | `CHECKSUM_MISMATCH` | no |
 * | a file cannot be read, memory runs out, the runtime refuses the model | `LOAD_FAILED` | once more |
 *
 * The class has no Android dependency: the files come through [read], so each row of the table is
 * tested on the JVM.
 */
object NeuralModelLoader {
    /**
     * @param read returns the whole asset at a path of the package, or `null` when there is none.
     *   It may throw: an [IOException] counts as "not there", anything else as a failed load.
     * @param threads threads one inference call may use.
     */
    fun load(read: (String) -> ByteArray?, runtime: NeuralRuntimeProvider, threads: Int): NeuralLoad {
        return try {
            if (!runtime.isSupported) {
                return NeuralLoad.Failed(NeuralUnavailable.NO_RUNTIME, "this build has no runtime", permanent = true)
            }
            val lookup = NeuralModelFiles.lookUp { entry ->
                try {
                    read(entry.assetPath)
                } catch (_: IOException) {
                    null
                }
            }
            when (lookup) {
                is NeuralModelLookup.Missing -> NeuralLoad.Failed(lookup.reason, lookup.detail, permanent = true)
                is NeuralModelLookup.Found -> open(lookup.files, runtime, threads)
            }
        } catch (t: Throwable) {
            if (t is LinkageError) {
                // A class of the runtime is not in this package, or cannot be linked on this device.
                NeuralLoad.Failed(NeuralUnavailable.NO_RUNTIME, "runtime: ${t.javaClass.simpleName}", permanent = true)
            } else {
                // Reading or checking the files failed in a way nobody planned for (no memory, a broken
                // package). The model is not loaded; the cause may pass, so one more try is allowed.
                NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, "files: ${t.javaClass.simpleName}", permanent = false)
            }
        }
    }

    /** Hands the verified files to the runtime. See [load]. */
    fun open(files: VerifiedModelFiles, runtime: NeuralRuntimeProvider, threads: Int): NeuralLoad {
        return try {
            NeuralLoad.Loaded(
                LoadedNeuralModel(
                    runtime = runtime.open(files, threads),
                    vocabulary = files.vocabulary,
                    maxSourceLength = files.settings.maxSourceLength,
                    reverseTarget = files.settings.reverseTarget,
                    memoryBytes = files.weightBytes,
                ),
            )
        } catch (t: Throwable) {
            // A runtime that cannot be loaded on this device (no native library for its ABI, a
            // library the system refuses to link) will not load on a second try either.
            val permanent = t is UnsupportedOperationException || t is LinkageError
            val reason = if (permanent) NeuralUnavailable.NO_RUNTIME else NeuralUnavailable.LOAD_FAILED
            NeuralLoad.Failed(reason, "${safeName(runtime)}: ${t.javaClass.simpleName}", permanent)
        }
    }

    private fun safeName(runtime: NeuralRuntimeProvider): String = try {
        runtime.runtimeName
    } catch (_: Throwable) {
        "runtime"
    }
}

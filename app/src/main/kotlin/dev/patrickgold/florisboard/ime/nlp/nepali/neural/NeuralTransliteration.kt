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

import android.content.Context
import android.content.res.AssetManager
import org.akshar.linguistics.neural.LoadedNeuralModel
import java.io.IOException

/**
 * The neural transliteration model of the process: one [NeuralTransliterationController] for the
 * bundled [TransliterationModelPack], opened from the package's own assets.
 *
 * Nothing here opens a socket, a URL or a file outside the package: the only input is the asset
 * directory of the installed app, and every file is compared with its pinned SHA-256 before the
 * runtime sees it. A build without the model files, an edition without a runtime and a device the
 * runtime cannot run on all end in "unavailable", and the keyboard keeps its rule-based candidates.
 */
object NeuralTransliteration {
    @Volatile
    private var instance: NeuralTransliterationController? = null

    /** Receives load, release and failure events of the model. Set by the diagnostics; no typed text. */
    @Volatile
    var lifecycleListener: NeuralLifecycleListener? = null

    /** The controller, created on first use. Creating it loads nothing. */
    fun controller(context: Context): NeuralTransliterationController {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val assets = (context.applicationContext ?: context).assets
                NeuralTransliterationController(
                    load = { load(assets, NeuralRuntimePlatform, NeuralControllerConfig().threads) },
                    listener = { event, detail, millis -> lifecycleListener?.onEvent(event, detail, millis) },
                ).also { instance = it }
            }
        }
    }

    /** The controller if anything has asked for it yet. Never creates one. */
    fun existing(): NeuralTransliterationController? = instance

    /** A new request token that makes every earlier request stale. Creates the controller. */
    fun newRequest(context: Context): Long = controller(context).newRequest()

    /** Stops running and waiting requests, for instance when the composing word is gone. */
    fun cancel() {
        instance?.cancel()
    }

    /** `android.app.Service.onTrimMemory`: see [NeuralTransliterationController.trimMemory]. */
    fun trimMemory(level: Int) {
        instance?.trimMemory(level)
    }

    /** `android.app.Service.onLowMemory`: the model is closed; the next word loads it again. */
    fun onLowMemory() {
        instance?.release("low-memory")
    }

    /** The user switched neural transliteration off: give the memory back now. */
    fun switchedOff() {
        instance?.release("switched-off")
    }

    /** One paragraph for the developer screen: what is bundled and what the model is doing. */
    fun statusText(): String {
        val head = "${TransliterationModelPack.DISPLAY_NAME} · ${NeuralRuntimePlatform.runtimeName}"
        val status = instance?.status() ?: return "$head\nnot used yet in this process"
        return buildString {
            append(head).append('\n')
            append(status.state.name.lowercase().replace('_', ' '))
            if (status.unavailable != null) {
                append(": ").append(status.unavailable.name.lowercase().replace('_', ' '))
                if (status.detail.isNotEmpty()) append(" (").append(status.detail).append(')')
            }
            append('\n')
            append("loads ").append(status.loads)
            append(", releases ").append(status.releases)
            append(", last load ").append(status.lastLoadMillis.toLong()).append(" ms\n")
            append("words ").append(status.inferences)
            append(", stopped ").append(status.cancelled)
            append(", last word ").append(status.lastInferenceMillis.toLong()).append(" ms")
            append(", remembered ").append(status.cachedWords)
        }
    }

    internal fun load(assets: AssetManager, runtime: NeuralRuntimeProvider, threads: Int): NeuralLoad {
        if (!runtime.isSupported) {
            return NeuralLoad.Failed(NeuralUnavailable.NO_RUNTIME, "this edition has no runtime", permanent = true)
        }
        val lookup = NeuralModelFiles.lookUp { entry ->
            try {
                assets.open(entry.assetPath).use { it.readBytes() }
            } catch (_: IOException) {
                null
            }
        }
        return when (lookup) {
            is NeuralModelLookup.Missing -> NeuralLoad.Failed(lookup.reason, lookup.detail, permanent = true)
            is NeuralModelLookup.Found -> open(lookup.files, runtime, threads)
        }
    }

    internal fun open(files: VerifiedModelFiles, runtime: NeuralRuntimeProvider, threads: Int): NeuralLoad {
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
            // A runtime that cannot be loaded on this device will not load on a second try either.
            val permanent = t is UnsupportedOperationException || t is LinkageError
            val reason = if (permanent) NeuralUnavailable.NO_RUNTIME else NeuralUnavailable.LOAD_FAILED
            NeuralLoad.Failed(reason, "${runtime.runtimeName}: ${t.javaClass.simpleName}", permanent)
        }
    }
}

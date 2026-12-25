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

import android.app.ActivityManager
import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import android.os.Debug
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

    /** The counters of the keyboard's row guard, for the device report. Set by the keyboard. */
    @Volatile
    var rowCounts: (() -> NeuralRowCounts)? = null

    /** The controller, created on first use. Creating it loads nothing. */
    fun controller(context: Context): NeuralTransliterationController {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val assets = (context.applicationContext ?: context).assets
                NeuralTransliterationController(
                    load = { load(assets, NeuralRuntimePlatform, NeuralControllerConfig().threads) },
                    listener = { event, detail, millis -> lifecycleListener?.onEvent(event, detail, millis) },
                    nativeHeapBytes = { Debug.getNativeHeapAllocatedSize() },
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

    /**
     * The input session ended (field left, keyboard hidden, private mode switched): the pending
     * request is stopped and every remembered spelling is forgotten. The model stays loaded.
     */
    fun endSession() {
        instance?.endSession()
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

    /** For the developer screen: what is bundled, what the model is doing and how long it takes. */
    fun statusText(): String {
        val controller = instance
            ?: return "${TransliterationModelPack.DISPLAY_NAME}, ${NeuralRuntimePlatform.runtimeName}\n" +
                "state: not used yet in this process"
        return NeuralDeviceReport.formatStatus(
            controller.status(),
            controller.config,
            NeuralRuntimePlatform.runtimeName,
            rowCounts?.invoke(),
        )
    }

    /**
     * The device report: the device, the build, the process memory and the model's load times,
     * time per word and waiting time. Counters and durations only; no typed text is in it.
     *
     * @param build what the caller knows about the build (edition flags, build type).
     */
    fun deviceReport(context: Context, build: String): String {
        val controller = instance
        return NeuralDeviceReport.format(
            facts = deviceFacts(context.applicationContext ?: context, build),
            status = controller?.status(),
            config = controller?.config ?: NeuralControllerConfig(),
            runtimeName = NeuralRuntimePlatform.runtimeName,
            rows = rowCounts?.invoke(),
        )
    }

    /** Forgets the durations of the device report. */
    fun resetMeasurements() {
        instance?.resetMeasurements()
    }

    private fun deviceFacts(context: Context, build: String): NeuralDeviceFacts {
        val unknown = NeuralDeviceReport.UNKNOWN_BYTES
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val memory = ActivityManager.MemoryInfo()
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        manager?.getMemoryInfo(memory)
        val runtime = Runtime.getRuntime()
        return NeuralDeviceFacts(
            appPackage = context.packageName,
            appVersion = version,
            build = build,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            abis = Build.SUPPORTED_ABIS.joinToString("/"),
            cores = runtime.availableProcessors(),
            totalRamBytes = if (manager != null) memory.totalMem else unknown,
            lowRamDevice = manager?.isLowRamDevice == true,
            nativeHeapBytes = Debug.getNativeHeapAllocatedSize(),
            javaHeapUsedBytes = runtime.totalMemory() - runtime.freeMemory(),
            // Proportional set size of the whole keyboard process, in kB. Read only when the report is
            // asked for: it is too slow for the typing path.
            processPssBytes = Debug.getPss() * BYTES_PER_KIB,
        )
    }

    private const val BYTES_PER_KIB = 1024L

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

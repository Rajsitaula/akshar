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
import java.io.File
import java.io.IOException

/**
 * The neural transliteration model of the process: one [NeuralTransliterationController] for the
 * bundled [TransliterationModelPack], opened from the package's own assets.
 *
 * Nothing here opens a socket, a URL or a file outside the app: the only input is the asset
 * directory of the installed package, and every file is compared with its pinned SHA-256 before the
 * runtime sees it. A package without the model files, a device the runtime cannot run on and a
 * model that fails in any other way all end in "unavailable", and the keyboard keeps its rule-based
 * candidates exactly as if the setting were switched off ([NeuralModelLoader], [NeuralLoadGuard]).
 * The one file written here is the start guard's: four numbers, nothing typed.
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

    /** The last result of the parity self-test in this process, for the device report. */
    @Volatile
    var lastParity: NeuralParityResult? = null
        private set

    /** The controller, created on first use. Creating it loads nothing. */
    fun controller(context: Context): NeuralTransliterationController {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val appContext = context.applicationContext ?: context
                val assets = appContext.assets
                NeuralTransliterationController(
                    load = { load(assets, NeuralRuntimePlatform, NeuralControllerConfig().threads) },
                    listener = { event, detail, millis -> lifecycleListener?.onEvent(event, detail, millis) },
                    nativeHeapBytes = { Debug.getNativeHeapAllocatedSize() },
                    guard = startGuard(appContext),
                ).also { instance = it }
            }
        }
    }

    /** The controller if anything has asked for it yet. Never creates one. */
    fun existing(): NeuralTransliterationController? = instance

    /**
     * A new request token that makes every earlier request stale. Creates the controller. `0` when
     * that fails: the caller then asks for the rule-based row alone.
     */
    fun newRequest(context: Context): Long = try {
        controller(context).newRequest()
    } catch (_: Throwable) {
        NO_REQUEST
    }

    /** The token of "no request for the model". Never handed out by a controller. */
    const val NO_REQUEST = 0L

    @Volatile
    private var guard: NeuralLoadGuard? = null

    /**
     * The guard against a model that ends the process ([NeuralStartGuard]), or `null` when the
     * app's storage cannot be reached. Its file is in the folder that no backup copies: the count
     * belongs to this device and this installation.
     */
    private fun startGuard(context: Context): NeuralLoadGuard? {
        guard?.let { return it }
        return try {
            val file = File(File(context.noBackupFilesDir, "neural"), NeuralStartGuard.FILE_NAME)
            NeuralStartGuard(file, appVersionCode(context)).also { guard = it }
        } catch (_: Throwable) {
            null
        }
    }

    private fun appVersionCode(context: Context): Long = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toLong()
    } catch (_: Throwable) {
        0L
    }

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

    /**
     * The user switched neural transliteration off: give the memory back now. Switching it off and
     * on is also how the user asks for another try after the model was stopped because its starts
     * ended with the keyboard process ([NeuralLoadGuard]): the count is forgotten here.
     */
    fun switchedOff(context: Context) {
        val controller = instance
        if (controller != null) {
            controller.release("switched-off")
            controller.retryUnstable()
        } else {
            try {
                startGuard(context.applicationContext ?: context)?.reset()
            } catch (_: Throwable) {
                // Nothing to forget, or no storage to forget it in.
            }
        }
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
            parity = lastParity,
        )
    }

    /**
     * Runs the parity self-test ([NeuralParitySelfTest]) and remembers its result for the report.
     *
     * The test opens the bundled model a second time, next to the keyboard's own, and closes it
     * again: typing is not disturbed, its timings are not touched, and the test words never pass
     * through the keyboard. It takes a few seconds; call it off the main thread. A build without
     * the reference answers (every build but a debug build) answers "not run".
     */
    @Synchronized
    fun runParitySelfTest(context: Context): NeuralParityResult {
        val assets = (context.applicationContext ?: context).assets
        val result = try {
            paritySelfTest(assets)
        } catch (t: Throwable) {
            NeuralParityResult(NeuralParityVerdict.FAILED, "the test stopped: ${t.javaClass.simpleName}")
        }
        lastParity = result
        return result
    }

    private fun paritySelfTest(assets: AssetManager): NeuralParityResult {
        val text = try {
            assets.open(NeuralParitySelfTest.ASSET_PATH).use { it.readBytes() }.toString(Charsets.UTF_8)
        } catch (_: IOException) {
            return NeuralParityResult.notRun("this build carries no reference answers")
        }
        val vectors = NeuralParityVectors.parse(text)
        return when (val load = load(assets, NeuralRuntimePlatform, NeuralControllerConfig().threads)) {
            is NeuralLoad.Failed -> NeuralParityResult.notRun("the model did not load: ${load.detail}")
            is NeuralLoad.Loaded -> try {
                NeuralParitySelfTest.run(
                    vectors,
                    load.model,
                    encoderSha256 = TransliterationModelPack.entry(TransliterationModelPack.Role.ENCODER).sha256,
                    decoderSha256 = TransliterationModelPack.entry(TransliterationModelPack.Role.DECODER).sha256,
                )
            } finally {
                load.model.runtime.close()
            }
        }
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

    /** [NeuralModelLoader.load] on the assets of the installed package. Never throws. */
    internal fun load(assets: AssetManager, runtime: NeuralRuntimeProvider, threads: Int): NeuralLoad =
        NeuralModelLoader.load(
            read = { path ->
                try {
                    assets.open(path).use { it.readBytes() }
                } catch (_: IOException) {
                    null
                }
            },
            runtime = runtime,
            threads = threads,
        )
}

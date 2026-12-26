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

package dev.patrickgold.florisboard.ime.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VoiceLanguage(val localeTag: String, val label: String) {
    NEPALI("ne-NP", "नेपाली (ne-NP)"),
    ENGLISH("en-US", "English (en-US)"),
}

/** Engine behind Nepali voice typing. The user picks it explicitly; Akshar never switches silently. */
enum class VoiceProvider {
    /** On-device Shrota ASR model. No network is ever used. Offline Complete and Full Editions. */
    SHROTA_OFFLINE,

    /** Android's system speech recognition service, which may use the network. Full Edition only. */
    SYSTEM,
}

/** Why a dictation failed, for the parts of the panel that react to more than the message. */
enum class VoiceErrorReason {
    OTHER,

    /** Nothing was said, or nothing could be understood. */
    NO_SPEECH,

    /** The recognizer needs a network connection or its servers failed. */
    NETWORK,

    /** The microphone permission is missing. */
    PERMISSION,

    /**
     * Android's on-device recognizer has no model for the language. The panel may offer the default
     * recognizer, under the consent rule, but never moves to it without the user knowing.
     */
    ON_DEVICE_LANGUAGE_UNAVAILABLE,
}

sealed interface VoiceState {
    data object Idle : VoiceState

    /**
     * The engine is getting ready: the on-device model is loading, or Android's recognizer is
     * connecting. Nothing is heard yet.
     */
    data object Preparing : VoiceState
    data object Listening : VoiceState
    data class Partial(val text: String) : VoiceState

    /** Recording has stopped and the last words are being recognized. */
    data object Finishing : VoiceState
    data class Error(
        val message: String,
        val isNetworkError: Boolean = false,
        val reason: VoiceErrorReason = if (isNetworkError) VoiceErrorReason.NETWORK else VoiceErrorReason.OTHER,
    ) : VoiceState
}

/**
 * Main-thread-safe wrapper around Android's [SpeechRecognizer] for in-IME voice typing.
 * Full Edition permits both [SystemRecognizerMode.ON_DEVICE] and consented
 * [SystemRecognizerMode.DEFAULT_PREFER_OFFLINE]; Offline Complete Edition permits strictly
 * [SystemRecognizerMode.ON_DEVICE] for [VoiceLanguage.ENGLISH] and refuses every other mode
 * or language; Strict Offline Edition refuses every call and touches nothing.
 *
 * Lifecycle guarantees:
 * - No recognizer exists while idle. One is created by [startListening] and destroyed as soon as
 *   its dictation ends, fails, or is cancelled, so the microphone is never held in the background.
 * - A new [startListening] destroys the previous recognizer first, so two can never run at once.
 * - After [cancel] or [destroy] no result is delivered.
 * - A recognizer that stops answering is destroyed by a watchdog instead of leaving the panel
 *   stuck in "connecting" or "processing".
 */
class VoiceInputController(context: Context) {
    companion object {
        /** A recognition service that never reports "ready" is given up on after this long. */
        const val CONNECT_TIMEOUT_MS = 10_000L

        /** After stop, the final result is awaited for this long. */
        const val FINISH_TIMEOUT_MS = 8_000L

        /** Safety cleanup delay for an API 33 one-shot model download trigger. */
        private const val MODEL_DOWNLOAD_DISPATCH_CLEANUP_MS = 3_000L

        /** Safety cleanup timeout for an API 34+ model download listener. */
        private const val MODEL_DOWNLOAD_TIMEOUT_MS = 15_000L

        const val MESSAGE_NOT_IN_EDITION =
            "यो संस्करणमा Android स्पिच छैन। " +
                "Android speech is not part of this Akshar edition."
        const val MESSAGE_PERMISSION =
            "माइक्रोफोन अनुमति चाहिन्छ। " +
                "Microphone permission is needed."
        const val MESSAGE_NO_SERVICE =
            "यो फोनमा Android स्पिच सेवा भेटिएन। " +
                "No Android speech service was found on this device."
        const val MESSAGE_START_FAILED =
            "Android स्पिच सुरु गर्न सकिएन। " +
                "Android speech could not be started."
        const val MESSAGE_NETWORK =
            "Android स्पिचलाई इन्टरनेट वा अफलाइन भाषा प्याक चाहिन्छ। " +
                "Android speech needs a connection or an offline language pack."
        const val MESSAGE_MIC_FAILED =
            "माइक खोल्न सकिएन। " +
                "The microphone could not be opened. Another app may be using it."
        const val MESSAGE_NO_SPEECH =
            "केही सुनिएन। " +
                "Nothing was heard."
        const val MESSAGE_BUSY =
            "स्पिच सेवा व्यस्त छ। " +
                "The speech service is busy. Try again in a moment."
        const val MESSAGE_LANGUAGE_UNAVAILABLE =
            "यो भाषाको स्पिच प्याक यो फोनमा छैन। " +
                "This language has no speech pack on this device."
        const val MESSAGE_TIMEOUT =
            "स्पिच सेवाले जवाफ दिएन। " +
                "The speech service did not respond."
        const val MESSAGE_FAILED =
            "आवाज चिन्न सकिएन। " +
                "Voice recognition failed. Please try again."

        /** Whether the device has a default speech recognition service. */
        fun isRecognitionAvailable(context: Context): Boolean =
            runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

        /** Whether the platform's on-device recognizer exists (API 31+). */
        fun isOnDeviceRecognitionAvailable(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
            return runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        }

        /** Whether Android can trigger an on-device speech pack download directly (API 33+). */
        fun isModelDownloadSupported(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isOnDeviceRecognitionAvailable(context)

        /** Settings screens where the user can enable or install offline speech recognition. */
        fun speechSettingsIntents(): List<Intent> = listOf(
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_LOCALE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )

        /** Opens Android's speech or language settings where offline English can be installed. */
        fun openSpeechSettings(context: Context): Boolean {
            for (intent in speechSettingsIntents()) {
                if (runCatching { context.startActivity(intent) }.isSuccess) return true
            }
            return false
        }
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _level = MutableStateFlow(0f)

    /** Smoothed microphone level in 0..1 while the recognizer is hearing, 0 otherwise. */
    val level: StateFlow<Float> = _level.asStateFlow()

    private val levelMeter = VoiceLevelMeter()

    private var speechRecognizer: SpeechRecognizer? = null
    private var onFinalResultCallback: ((String) -> Unit)? = null
    private var watchdog: Runnable? = null
    private var activeMode: SystemRecognizerMode? = null
    private var downloadRecognizer: SpeechRecognizer? = null
    private var downloadCleanup: Runnable? = null

    fun isRecognitionAvailable(context: Context): Boolean = Companion.isRecognitionAvailable(context)

    /**
     * Starts one dictation. [mode] is chosen by [VoiceEngineSelector], which is also where the
     * consent rule for [SystemRecognizerMode.DEFAULT_PREFER_OFFLINE] lives; this class never
     * changes the mode by itself. [onFinalResult] runs on the main thread, at most once.
     */
    fun startListening(language: VoiceLanguage, mode: SystemRecognizerMode, onFinalResult: (String) -> Unit) {
        runOnMain {
            val allowed = when (mode) {
                SystemRecognizerMode.ON_DEVICE ->
                    BuildConfig.HAS_SYSTEM_VOICE ||
                        (BuildConfig.HAS_ONDEVICE_ENGLISH_VOICE && language == VoiceLanguage.ENGLISH)
                SystemRecognizerMode.DEFAULT_PREFER_OFFLINE -> BuildConfig.HAS_SYSTEM_VOICE
            }
            if (!allowed) {
                fail(VoiceState.Error(MESSAGE_NOT_IN_EDITION))
                return@runOnMain
            }

            val hasPermission = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                fail(VoiceState.Error(MESSAGE_PERMISSION, reason = VoiceErrorReason.PERMISSION))
                return@runOnMain
            }

            destroyRecognizerInternal()

            val recognizer = runCatching { createRecognizer(mode) }.getOrNull()
            if (recognizer == null) {
                val onDevice = mode == SystemRecognizerMode.ON_DEVICE
                fail(if (onDevice) onDeviceUnavailable() else VoiceState.Error(MESSAGE_NO_SERVICE))
                return@runOnMain
            }

            speechRecognizer = recognizer
            activeMode = mode
            onFinalResultCallback = onFinalResult
            recognizer.setRecognitionListener(createRecognitionListener(recognizer, mode))

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
                if (mode == SystemRecognizerMode.DEFAULT_PREFER_OFFLINE) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }

            levelMeter.reset()
            _level.value = 0f
            _state.value = VoiceState.Preparing
            armWatchdog(CONNECT_TIMEOUT_MS)
            runCatching {
                recognizer.startListening(intent)
            }.onFailure {
                fail(VoiceState.Error(MESSAGE_START_FAILED))
            }
        }
    }

    /** Stops hearing and lets the recognizer finish what was said. */
    fun stopListening() {
        runOnMain {
            val recognizer = speechRecognizer ?: return@runOnMain
            when (_state.value) {
                VoiceState.Preparing -> {
                    // Nothing was heard yet, so there is nothing to finish.
                    runCatching { recognizer.cancel() }
                    destroyRecognizerInternal()
                    _state.value = VoiceState.Idle
                }
                VoiceState.Listening, is VoiceState.Partial -> {
                    quietLevel()
                    _state.value = VoiceState.Finishing
                    armWatchdog(FINISH_TIMEOUT_MS)
                    runCatching { recognizer.stopListening() }
                }
                else -> Unit
            }
        }
    }

    /**
     * Asks Android's on-device speech service (API 33+) to download the offline model for
     * [language]. Executed by Android's system speech provider; Akshar itself requires zero
     * `INTERNET` permission. [onResult] runs on the main thread with `true` when Android
     * accepted or scheduled the download, and `false` otherwise.
     */
    fun requestOnDeviceModelDownload(language: VoiceLanguage, onResult: (Boolean) -> Unit) {
        runOnMain {
            val allowed = BuildConfig.HAS_SYSTEM_VOICE ||
                (BuildConfig.HAS_ONDEVICE_ENGLISH_VOICE && language == VoiceLanguage.ENGLISH)
            if (!allowed || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                !isOnDeviceRecognitionAvailable(appContext)
            ) {
                onResult(false)
                return@runOnMain
            }
            destroyDownloadRecognizerInternal()
            val recognizer = runCatching {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            }.getOrNull()
            if (recognizer == null) {
                onResult(false)
                return@runOnMain
            }
            downloadRecognizer = recognizer
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                var finished = false
                fun finish(ok: Boolean) {
                    if (finished) return
                    finished = true
                    if (downloadRecognizer === recognizer) {
                        destroyDownloadRecognizerInternal()
                    } else {
                        runCatching { recognizer.destroy() }
                    }
                    onResult(ok)
                }
                val cleanup = Runnable { finish(false) }
                downloadCleanup = cleanup
                mainHandler.postDelayed(cleanup, MODEL_DOWNLOAD_TIMEOUT_MS)
                val dispatched = runCatching {
                    recognizer.triggerModelDownload(
                        intent,
                        ContextCompat.getMainExecutor(appContext),
                        object : ModelDownloadListener {
                            override fun onProgress(completedPercent: Int) = Unit
                            override fun onSuccess() = finish(true)
                            override fun onScheduled() = finish(true)
                            override fun onError(error: Int) = finish(false)
                        },
                    )
                }.isSuccess
                if (!dispatched) finish(false)
            } else {
                val dispatched = runCatching {
                    recognizer.triggerModelDownload(intent)
                }.isSuccess
                if (dispatched) {
                    // Leave the binder alive briefly so Android's async service connection delivers
                    // MSG_TRIGGER_MODEL_DOWNLOAD before the handle is torn down.
                    val cleanup = Runnable {
                        if (downloadRecognizer === recognizer) {
                            destroyDownloadRecognizerInternal()
                        }
                    }
                    downloadCleanup = cleanup
                    mainHandler.postDelayed(cleanup, MODEL_DOWNLOAD_DISPATCH_CLEANUP_MS)
                    onResult(true)
                } else {
                    destroyDownloadRecognizerInternal()
                    onResult(false)
                }
            }
        }
    }

    /** Stops at once and discards everything that was not delivered yet. */
    fun cancel() {
        runOnMain {
            runCatching { speechRecognizer?.cancel() }
            destroyRecognizerInternal()
            _state.value = VoiceState.Idle
        }
    }

    /** Releases any active recognizer and any pending model-download handle when the panel closes. */
    fun destroy() {
        runOnMain {
            runCatching { speechRecognizer?.cancel() }
            destroyRecognizerInternal()
            destroyDownloadRecognizerInternal()
            _state.value = VoiceState.Idle
        }
    }

    fun clearError() {
        runOnMain {
            if (_state.value is VoiceState.Error) {
                _state.value = VoiceState.Idle
            }
        }
    }

    private fun createRecognizer(mode: SystemRecognizerMode): SpeechRecognizer? = when (mode) {
        SystemRecognizerMode.ON_DEVICE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } else {
            null
        }
        SystemRecognizerMode.DEFAULT_PREFER_OFFLINE -> if (BuildConfig.HAS_SYSTEM_VOICE && isRecognitionAvailable(appContext)) {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        } else {
            null
        }
    }

    private fun onDeviceUnavailable() = VoiceState.Error(
        message = MESSAGE_LANGUAGE_UNAVAILABLE,
        reason = VoiceErrorReason.ON_DEVICE_LANGUAGE_UNAVAILABLE,
    )

    private fun fail(error: VoiceState.Error) {
        destroyRecognizerInternal()
        _state.value = error
    }

    private fun quietLevel() {
        levelMeter.reset()
        _level.value = 0f
    }

    private fun armWatchdog(timeoutMs: Long) {
        disarmWatchdog()
        val recognizer = speechRecognizer ?: return
        val task = Runnable {
            if (speechRecognizer === recognizer) {
                val unusable = VoiceEngineSelector.isOnDeviceRecognizerUnusable(
                    mode = activeMode,
                    failedBeforeHearing = _state.value == VoiceState.Preparing,
                    reason = VoiceErrorReason.OTHER,
                    retryable = false,
                )
                runCatching { recognizer.cancel() }
                fail(if (unusable) onDeviceUnavailable() else VoiceState.Error(MESSAGE_TIMEOUT))
            }
        }
        watchdog = task
        mainHandler.postDelayed(task, timeoutMs)
    }

    private fun disarmWatchdog() {
        watchdog?.let { mainHandler.removeCallbacks(it) }
        watchdog = null
    }

    private fun destroyRecognizerInternal() {
        disarmWatchdog()
        quietLevel()
        onFinalResultCallback = null
        activeMode = null
        val recognizer = speechRecognizer
        speechRecognizer = null
        if (recognizer != null) {
            runCatching { recognizer.destroy() }
        }
    }

    private fun destroyDownloadRecognizerInternal() {
        downloadCleanup?.let { mainHandler.removeCallbacks(it) }
        downloadCleanup = null
        val recognizer = downloadRecognizer
        downloadRecognizer = null
        if (recognizer != null) {
            runCatching { recognizer.destroy() }
        }
    }

    /**
     * Every callback first checks that [recognizer] is still the current one. A recognizer that was
     * cancelled or replaced can therefore never change the state or deliver text.
     */
    private fun createRecognitionListener(
        recognizer: SpeechRecognizer,
        mode: SystemRecognizerMode,
    ): RecognitionListener {
        return object : RecognitionListener {
            private fun isCurrent() = speechRecognizer === recognizer

            /** Any sign that the service is hearing counts as ready, not only "ready for speech". */
            private fun markReady() {
                if (_state.value == VoiceState.Preparing) {
                    disarmWatchdog()
                    _state.value = VoiceState.Listening
                }
            }

            override fun onReadyForSpeech(params: Bundle?) {
                if (isCurrent()) markReady()
            }

            override fun onBeginningOfSpeech() {
                if (isCurrent()) markReady()
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isCurrent()) return
                markReady()
                val hearing = _state.value == VoiceState.Listening || _state.value is VoiceState.Partial
                if (hearing) _level.value = levelMeter.update(rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (!isCurrent()) return
                quietLevel()
                if (_state.value == VoiceState.Listening || _state.value is VoiceState.Partial) {
                    _state.value = VoiceState.Finishing
                    armWatchdog(FINISH_TIMEOUT_MS)
                }
            }

            override fun onError(error: Int) {
                if (!isCurrent()) return
                val mapped = mapRecognitionError(error, mode)
                val unusable = VoiceEngineSelector.isOnDeviceRecognizerUnusable(
                    mode = mode,
                    failedBeforeHearing = _state.value == VoiceState.Preparing,
                    reason = mapped.reason,
                    retryable = isRetryableError(error),
                )
                fail(if (unusable) onDeviceUnavailable() else mapped)
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent()) return
                val finalText = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                val callback = onFinalResultCallback
                destroyRecognizerInternal()
                if (!finalText.isNullOrEmpty()) {
                    callback?.invoke(finalText)
                }
                // The callback may have cancelled or restarted this controller.
                if (speechRecognizer == null && _state.value !is VoiceState.Error) {
                    _state.value = VoiceState.Idle
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent()) return
                markReady()
                val partialText = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                val hearing = _state.value == VoiceState.Listening || _state.value is VoiceState.Partial
                if (hearing && !partialText.isNullOrEmpty()) {
                    _state.value = VoiceState.Partial(partialText)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
    }

    private fun mapRecognitionError(error: Int, mode: SystemRecognizerMode): VoiceState.Error {
        return when (error) {
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            -> VoiceState.Error(MESSAGE_NETWORK, isNetworkError = true)
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                VoiceState.Error(MESSAGE_PERMISSION, reason = VoiceErrorReason.PERMISSION)
            SpeechRecognizer.ERROR_AUDIO -> VoiceState.Error(MESSAGE_MIC_FAILED)
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            -> VoiceState.Error(MESSAGE_NO_SPEECH, reason = VoiceErrorReason.NO_SPEECH)
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> VoiceState.Error(MESSAGE_BUSY)
            else -> mapNewerRecognitionError(error, mode)
        }
    }

    /** Failures that say nothing about whether the recognizer can serve the language. */
    private fun isRetryableError(error: Int): Boolean = when (error) {
        SpeechRecognizer.ERROR_AUDIO,
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        -> true
        else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && error == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS
    }

    /** Error codes that exist from API 31 on. Their values never collide with older codes. */
    private fun mapNewerRecognitionError(error: Int, mode: SystemRecognizerMode): VoiceState.Error {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return VoiceState.Error(MESSAGE_FAILED)
        return when (error) {
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            -> if (mode == SystemRecognizerMode.ON_DEVICE) {
                onDeviceUnavailable()
            } else {
                VoiceState.Error(MESSAGE_NETWORK, isNetworkError = true)
            }
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> VoiceState.Error(MESSAGE_NETWORK, isNetworkError = true)
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> VoiceState.Error(MESSAGE_BUSY)
            else -> VoiceState.Error(MESSAGE_FAILED)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}

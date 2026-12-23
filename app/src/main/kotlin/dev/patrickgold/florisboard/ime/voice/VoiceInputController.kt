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
    /** On-device Shrota ASR model. No network is ever used. Full Edition only. */
    SHROTA_OFFLINE,

    /** Android's system speech recognition service, which may use the network. */
    SYSTEM,
}

sealed interface VoiceState {
    data object Idle : VoiceState

    /** The on-device model is being verified and loaded. The microphone is not open yet. */
    data object Preparing : VoiceState
    data object Listening : VoiceState
    data class Partial(val text: String) : VoiceState

    /** Recording has stopped and the last words are being recognized. */
    data object Finishing : VoiceState
    data class Error(val message: String, val isNetworkError: Boolean = false) : VoiceState
}

/**
 * Main-thread-safe wrapper around Android's [SpeechRecognizer] for in-IME voice typing.
 *
 * Always call [destroy] when the host panel leaves composition so the microphone is never
 * retained in the background.
 */
class VoiceInputController(context: Context) {
    companion object {
        fun isRecognitionAvailable(context: Context): Boolean =
            SpeechRecognizer.isRecognitionAvailable(context)
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var onFinalResultCallback: ((String) -> Unit)? = null

    fun isRecognitionAvailable(context: Context): Boolean =
        SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening(language: VoiceLanguage, onFinalResult: (String) -> Unit) {
        runOnMain {
            if (!BuildConfig.HAS_SYSTEM_VOICE) {
                _state.value = VoiceState.Error(
                    message = "System voice recognition is not part of this Akshar edition.",
                    isNetworkError = false,
                )
                return@runOnMain
            }

            val hasPermission = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                _state.value = VoiceState.Error(
                    message = "Microphone permission is required for voice typing.",
                    isNetworkError = false,
                )
                return@runOnMain
            }

            if (!isRecognitionAvailable(appContext)) {
                _state.value = VoiceState.Error(
                    message = "No speech recognition service is installed on this device.",
                    isNetworkError = false,
                )
                return@runOnMain
            }

            destroyRecognizerInternal()
            onFinalResultCallback = onFinalResult

            val recognizer = runCatching {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }.getOrElse { error ->
                _state.value = VoiceState.Error(
                    message = error.localizedMessage ?: "Failed to initialize speech recognizer.",
                    isNetworkError = false,
                )
                return@runOnMain
            }

            speechRecognizer = recognizer
            recognizer.setRecognitionListener(createRecognitionListener(language))

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            }

            _state.value = VoiceState.Listening
            runCatching {
                recognizer.startListening(intent)
            }.onFailure { error ->
                destroyRecognizerInternal()
                _state.value = VoiceState.Error(
                    message = error.localizedMessage ?: "Unable to start speech recognition.",
                    isNetworkError = false,
                )
            }
        }
    }

    fun stopListening() {
        runOnMain {
            runCatching { speechRecognizer?.stopListening() }
        }
    }

    fun cancel() {
        runOnMain {
            runCatching { speechRecognizer?.cancel() }
            destroyRecognizerInternal()
            _state.value = VoiceState.Idle
        }
    }

    fun destroy() {
        runOnMain {
            runCatching { speechRecognizer?.cancel() }
            destroyRecognizerInternal()
            _state.value = VoiceState.Idle
        }
    }

    fun clearError() {
        if (_state.value is VoiceState.Error) {
            _state.value = VoiceState.Idle
        }
    }

    private fun destroyRecognizerInternal() {
        onFinalResultCallback = null
        val recognizer = speechRecognizer
        speechRecognizer = null
        if (recognizer != null) {
            runCatching { recognizer.destroy() }
        }
    }

    private fun createRecognitionListener(language: VoiceLanguage): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = VoiceState.Listening
            }

            override fun onBeginningOfSpeech() {
                if (_state.value !is VoiceState.Partial) {
                    _state.value = VoiceState.Listening
                }
            }

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                val mappedError = mapRecognitionError(error, language)
                destroyRecognizerInternal()
                _state.value = mappedError
            }

            override fun onResults(results: Bundle?) {
                val finalText = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                val callback = onFinalResultCallback
                destroyRecognizerInternal()
                _state.value = VoiceState.Idle
                if (!finalText.isNullOrEmpty()) {
                    callback?.invoke(finalText)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partialText = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                if (!partialText.isNullOrEmpty()) {
                    _state.value = VoiceState.Partial(partialText)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
    }

    private fun mapRecognitionError(error: Int, language: VoiceLanguage): VoiceState.Error {
        return when (error) {
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            -> {
                val msg = if (language == VoiceLanguage.NEPALI) {
                    "Network required: Nepali (ne-NP) speech recognition requires an internet connection when an offline speech pack is unavailable."
                } else {
                    "Network required: speech recognition requires an internet connection when an offline speech pack is unavailable."
                }
                VoiceState.Error(message = msg, isNetworkError = true)
            }
            SpeechRecognizer.ERROR_SERVER -> VoiceState.Error(
                message = "Speech recognition service returned a server error. Check your connection and try again.",
                isNetworkError = true,
            )
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceState.Error(
                message = "Microphone permission denied. Please grant RECORD_AUDIO permission to use voice typing.",
                isNetworkError = false,
            )
            SpeechRecognizer.ERROR_AUDIO -> VoiceState.Error(
                message = "Microphone recording error. Make sure no other app is exclusively using the microphone.",
                isNetworkError = false,
            )
            SpeechRecognizer.ERROR_NO_MATCH -> VoiceState.Error(
                message = "No speech matched. Tap Speak and try again clearly.",
                isNetworkError = false,
            )
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceState.Error(
                message = "No speech detected. Tap Speak when you are ready.",
                isNetworkError = false,
            )
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> VoiceState.Error(
                message = "Speech service is busy. Wait a moment and try again.",
                isNetworkError = false,
            )
            SpeechRecognizer.ERROR_CLIENT -> VoiceState.Error(
                message = "Voice recognition was interrupted. Tap Speak to try again.",
                isNetworkError = false,
            )
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    when (error) {
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        -> VoiceState.Error(
                            message = "${language.label} speech pack is unavailable on this device. Connect to the internet or switch language.",
                            isNetworkError = true,
                        )
                        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> VoiceState.Error(
                            message = "Disconnected from the speech recognition service. Please try again.",
                            isNetworkError = true,
                        )
                        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> VoiceState.Error(
                            message = "Too many speech recognition requests. Please wait a moment.",
                            isNetworkError = true,
                        )
                        else -> VoiceState.Error(
                            message = "Speech recognition failed (error $error). Please try again.",
                            isNetworkError = false,
                        )
                    }
                } else {
                    VoiceState.Error(
                        message = "Speech recognition failed (error $error). Please try again.",
                        isNetworkError = false,
                    )
                }
            }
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

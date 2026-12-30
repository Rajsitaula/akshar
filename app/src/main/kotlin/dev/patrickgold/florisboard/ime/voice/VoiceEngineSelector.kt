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

/** The recognizer that runs one dictation. */
enum class VoiceEngine {
    /** Akshar's bundled Shrota model. Nepali only. Audio never leaves the device. */
    ON_DEVICE,

    /**
     * Android's `SpeechRecognizer`. Offline Complete uses [SystemRecognizerMode.ON_DEVICE] for
     * English layouts only; Full Edition also supports Nepali and consented fallback.
     */
    SYSTEM,
}

/** How Android's recognizer is created for one dictation. */
enum class SystemRecognizerMode {
    /** The platform's on-device recognizer (API 31+). Recognition is guaranteed to stay on the device. */
    ON_DEVICE,

    /**
     * The device's default recognizer, asked to prefer offline recognition. Its provider may still
     * send audio to its servers, so this mode needs the user's one-time consent.
     */
    DEFAULT_PREFER_OFFLINE,
}

/** What this build and this device can do. Constant while the voice panel is open. */
data class VoiceEnvironment(
    /** `BuildConfig.HAS_ONDEVICE_VOICE`. */
    val hasOnDeviceVoice: Boolean,
    /** `BuildConfig.HAS_SYSTEM_VOICE`. */
    val hasSystemVoice: Boolean,
    /** The bundled model can run on this device (false on x86). */
    val onDeviceSupported: Boolean,
    /** Android's on-device recognizer exists on this device (API 31+). */
    val systemOnDeviceAvailable: Boolean,
    /** Android's default recognizer exists on this device. */
    val systemDefaultAvailable: Boolean,
    /** `BuildConfig.HAS_ONDEVICE_ENGLISH_VOICE` (Offline Complete and Full Editions). */
    val hasOnDeviceEnglishVoice: Boolean = hasSystemVoice,
) {
    val hasAnyVoice: Boolean get() = hasOnDeviceVoice || hasSystemVoice || hasOnDeviceEnglishVoice
    val hasAnySystemRecognizer: Boolean get() = hasSystemVoice && (systemOnDeviceAvailable || systemDefaultAvailable)
}

/** An engine and language the user picked explicitly inside the panel. Wins over every default. */
data class VoiceChoice(val engine: VoiceEngine, val language: VoiceLanguage)

/** Everything that can change while the voice panel is open. */
data class VoiceRequest(
    /** Language code of the active keyboard subtype, for example `ne` or `en`. */
    val keyboardLanguage: String,
    /** Saved engine for Nepali (`voice__nepali_provider`). Honoured in the Full Edition only. */
    val nepaliProvider: VoiceProvider = VoiceProvider.SHROTA_OFFLINE,
    /** The user accepted the notice about recognizers that may send audio to their provider. */
    val systemConsentGiven: Boolean = false,
    /** Password, PIN, OTP or payment field. */
    val blockedField: Boolean = false,
    val choice: VoiceChoice? = null,
    /** Languages Android's on-device recognizer already refused in this process. */
    val systemOnDeviceFailedLanguages: Set<VoiceLanguage> = emptySet(),
    /** Incognito is on, or the app asked keyboards not to learn from this field. */
    val privateSession: Boolean = false,
)

/** What the voice panel must do for a microphone tap. */
sealed interface VoiceDecision {
    /** Strict Offline Edition: no microphone, no voice typing. */
    data object NoVoiceInEdition : VoiceDecision

    /** Sensitive field. Nothing starts. */
    data object BlockedField : VoiceDecision

    /** Start listening now. [systemMode] is set exactly when [engine] is [VoiceEngine.SYSTEM]. */
    data class Start(
        val engine: VoiceEngine,
        val language: VoiceLanguage,
        val systemMode: SystemRecognizerMode? = null,
    ) : VoiceDecision

    /** The only usable recognizer may send audio off the device and the user has not agreed yet. */
    data class NeedsSystemConsent(val language: VoiceLanguage) : VoiceDecision

    /**
     * Private session, and the only usable recognizer may send audio off the device. It does not
     * start here, whatever was agreed to earlier.
     */
    data class PrivateSessionOnDeviceOnly(val canDictateNepali: Boolean) : VoiceDecision

    /** English keyboard in an edition without any English recognizer. */
    data class EnglishNotInEdition(val canDictateNepali: Boolean) : VoiceDecision

    /**
     * Offline Complete Edition on an English layout when Android's on-device English recognizer
     * is unavailable or missing its offline speech pack. Never falls back to cloud recognition.
     * [canDownloadModel] is true when the device exposes an on-device recognition service (API 31+)
     * that could not serve English (typically because the offline English pack is not installed).
     */
    data class OnDeviceEnglishUnavailable(
        val canDownloadModel: Boolean,
        val canDictateNepali: Boolean,
    ) : VoiceDecision

    /** The bundled model cannot run on this device. Akshar never moves to another engine by itself. */
    data class OnDeviceUnsupported(val canUseSystem: Boolean) : VoiceDecision

    /** The Full Edition found no Android speech recognizer on this device. */
    data class SystemUnavailable(val language: VoiceLanguage, val canDictateNepali: Boolean) : VoiceDecision
}

/** One entry of the secondary engine chooser. */
data class VoiceEngineOption(val engine: VoiceEngine, val language: VoiceLanguage, val selected: Boolean) {
    val choice: VoiceChoice get() = VoiceChoice(engine, language)
}

/**
 * Picks the speech engine for a microphone tap from the active keyboard language. There is no
 * language or engine picker in front of listening: this function is the whole selection.
 *
 * Privacy rules encoded here:
 * - Nepali defaults to the on-device model. The saved engine is honoured in the Full Edition only.
 * - A recognizer that is not guaranteed to stay on the device never starts without consent.
 * - In a private session (incognito, no-learning field) such a recognizer never starts at all.
 * - A missing on-device engine is reported. It is never replaced by another engine silently.
 */
object VoiceEngineSelector {
    /** Every layout that is not English dictates Nepali: Akshar's own layouts are all Nepali. */
    fun languageFor(keyboardLanguage: String): VoiceLanguage {
        val code = keyboardLanguage.trim().lowercase().substringBefore('-').substringBefore('_')
        return if (code == "en") VoiceLanguage.ENGLISH else VoiceLanguage.NEPALI
    }

    fun decide(env: VoiceEnvironment, request: VoiceRequest): VoiceDecision {
        if (!env.hasAnyVoice) return VoiceDecision.NoVoiceInEdition
        if (request.blockedField) return VoiceDecision.BlockedField
        val language = request.choice?.language ?: languageFor(request.keyboardLanguage)
        val nepaliOnDeviceUsable = env.hasOnDeviceVoice && env.onDeviceSupported
        if (language == VoiceLanguage.ENGLISH) {
            // The bundled Shrota model is Nepali only, so English uses Android's recognizer.
            if (env.hasSystemVoice) {
                return decideSystem(env, request, language, canDictateNepali = nepaliOnDeviceUsable)
            }
            if (!env.hasOnDeviceEnglishVoice) {
                return VoiceDecision.EnglishNotInEdition(canDictateNepali = nepaliOnDeviceUsable)
            }
            // Offline Complete Edition: strictly Android's on-device recognizer for English,
            // never falling back to DEFAULT_PREFER_OFFLINE or cloud speech.
            val onDeviceUsable = env.systemOnDeviceAvailable &&
                VoiceLanguage.ENGLISH !in request.systemOnDeviceFailedLanguages
            return if (onDeviceUsable) {
                VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE)
            } else {
                VoiceDecision.OnDeviceEnglishUnavailable(
                    canDownloadModel = env.systemOnDeviceAvailable,
                    canDictateNepali = nepaliOnDeviceUsable,
                )
            }
        }
        return when (preferredNepaliEngine(env, request)) {
            VoiceEngine.ON_DEVICE -> if (nepaliOnDeviceUsable) {
                VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)
            } else {
                VoiceDecision.OnDeviceUnsupported(canUseSystem = env.hasAnySystemRecognizer)
            }
            VoiceEngine.SYSTEM -> decideSystem(env, request, language, canDictateNepali = nepaliOnDeviceUsable)
        }
    }

    /** The two entries of the engine chooser, or an empty list when there is nothing to choose. */
    fun engineOptions(env: VoiceEnvironment, request: VoiceRequest): List<VoiceEngineOption> {
        val choiceExists = env.hasOnDeviceVoice && env.onDeviceSupported && env.hasAnySystemRecognizer
        if (!choiceExists || request.blockedField) return emptyList()
        val keyboardVoiceLanguage = languageFor(request.keyboardLanguage)
        val activeLanguage = request.choice?.language ?: keyboardVoiceLanguage
        val activeEngine = if (activeLanguage == VoiceLanguage.ENGLISH) {
            VoiceEngine.SYSTEM
        } else {
            preferredNepaliEngine(env, request)
        }
        return listOf(
            VoiceEngineOption(
                engine = VoiceEngine.ON_DEVICE,
                language = VoiceLanguage.NEPALI,
                selected = activeEngine == VoiceEngine.ON_DEVICE,
            ),
            VoiceEngineOption(
                engine = VoiceEngine.SYSTEM,
                language = keyboardVoiceLanguage,
                selected = activeEngine == VoiceEngine.SYSTEM,
            ),
        )
    }

    /**
     * Whether a failure of Android's on-device recognizer means it cannot serve the language now,
     * so the next tap falls under the consent rule for the default recognizer instead of failing
     * the same way again. True when the recognizer says so itself, and when it fails before it
     * heard anything for a reason that is neither the microphone nor a busy service ([retryable]).
     * A failure in the middle of speech is an ordinary error and changes nothing.
     *
     * This only changes what the next tap does. The panel never starts the other recognizer by
     * itself: it shows the consent notice, or (when consent was given earlier) the privacy line
     * of the default recognizer, and waits for a tap.
     */
    fun isOnDeviceRecognizerUnusable(
        mode: SystemRecognizerMode?,
        failedBeforeHearing: Boolean,
        reason: VoiceErrorReason,
        retryable: Boolean,
    ): Boolean {
        if (mode != SystemRecognizerMode.ON_DEVICE) return false
        if (reason == VoiceErrorReason.ON_DEVICE_LANGUAGE_UNAVAILABLE) return true
        val setupFailure = reason == VoiceErrorReason.OTHER || reason == VoiceErrorReason.NETWORK
        return failedBeforeHearing && !retryable && setupFailure
    }

    private fun preferredNepaliEngine(env: VoiceEnvironment, request: VoiceRequest): VoiceEngine {
        val wanted = request.choice?.engine
            ?: if (request.nepaliProvider == VoiceProvider.SYSTEM) VoiceEngine.SYSTEM else VoiceEngine.ON_DEVICE
        return when {
            // Offline Complete Edition uses Shrota for Nepali, whatever a restored preference says.
            !env.hasSystemVoice -> VoiceEngine.ON_DEVICE
            !env.hasOnDeviceVoice -> VoiceEngine.SYSTEM
            else -> wanted
        }
    }

    private fun decideSystem(
        env: VoiceEnvironment,
        request: VoiceRequest,
        language: VoiceLanguage,
        canDictateNepali: Boolean,
    ): VoiceDecision {
        val onDeviceUsable = env.systemOnDeviceAvailable && language !in request.systemOnDeviceFailedLanguages
        return when {
            onDeviceUsable -> VoiceDecision.Start(VoiceEngine.SYSTEM, language, SystemRecognizerMode.ON_DEVICE)
            !env.systemDefaultAvailable -> VoiceDecision.SystemUnavailable(language, canDictateNepali)
            request.privateSession -> VoiceDecision.PrivateSessionOnDeviceOnly(canDictateNepali)
            !request.systemConsentGiven -> VoiceDecision.NeedsSystemConsent(language)
            else -> VoiceDecision.Start(VoiceEngine.SYSTEM, language, SystemRecognizerMode.DEFAULT_PREFER_OFFLINE)
        }
    }
}

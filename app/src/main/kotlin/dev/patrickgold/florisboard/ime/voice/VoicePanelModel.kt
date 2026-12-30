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

/** What the body of the voice panel shows. Exactly one screen at a time. */
sealed interface VoicePanelScreen {
    /** Strict Offline Edition: an explanation and nothing else. */
    data object NoVoiceInEdition : VoicePanelScreen

    data object BlockedField : VoicePanelScreen

    /** One explanation and one button. [onDevice] picks the wording about where audio goes. */
    data class PermissionNeeded(
        val status: VoicePermissionStatus,
        val action: VoicePermissionAction,
        val onDevice: Boolean,
    ) : VoicePanelScreen

    /** The one-time notice before a recognizer that may send audio to its provider. */
    data class SystemConsent(val language: VoiceLanguage) : VoicePanelScreen

    data class EnglishNotInEdition(val canDictateNepali: Boolean) : VoicePanelScreen

    data class OnDeviceEnglishUnavailable(
        val canDownloadModel: Boolean,
        val canDictateNepali: Boolean,
    ) : VoicePanelScreen

    data class OnDeviceUnsupported(val canUseSystem: Boolean) : VoicePanelScreen

    data class SystemUnavailable(val language: VoiceLanguage, val canDictateNepali: Boolean) : VoicePanelScreen

    data class PrivateSessionOnDeviceOnly(val canDictateNepali: Boolean) : VoicePanelScreen

    /** The listening interface for [start]. What it shows inside follows [VoiceCapturePhase]. */
    data class Capture(val start: VoiceDecision.Start) : VoicePanelScreen
}

/** The states of the listening interface. */
enum class VoiceCapturePhase {
    /** Nothing is running. Shows the Speak button. */
    IDLE,

    /** The model is loading or the recognizer is connecting. */
    INITIALISING,

    /** The microphone is open. Includes the live preview. */
    LISTENING,

    /** Recording stopped, the last words are being recognized. */
    PROCESSING,

    /** Shows the message and a retry button. */
    ERROR,
}

/** Which arrangement fits the space the keyboard gives the panel. */
enum class VoicePanelLayout {
    /** Status, waveform, preview and Stop stacked. */
    REGULAR,

    /** Status, waveform and preview beside the Stop button, for short keyboards and landscape. */
    COMPACT,
}

/** Every label of the voice panel, bilingual in the style the panel has always used. */
object VoicePanelStrings {
    const val TITLE = "भ्वाइस टाइपिङ / Voice typing"
    const val BACK = "किबोर्डमा फर्कनुहोस् / Back to keyboard"
    const val BACKSPACE = "मेट्नुहोस् / Backspace"
    const val CHOOSE_ENGINE = "स्पिच इन्जिन छान्नुहोस् / Choose speech engine"

    const val STATUS_IDLE = "बोल्न माइक थिच्नुहोस् / Tap the mic to speak"
    const val STATUS_LOADING = "तयार हुँदैछ... / Getting ready"
    const val STATUS_CONNECTING = "जोडिँदैछ... / Connecting"
    const val STATUS_LISTENING_NEPALI = "सुन्दै छु, बोल्नुहोस् / Listening"
    const val STATUS_LISTENING_ENGLISH = "Listening, speak now / सुन्दै छु"
    const val STATUS_PROCESSING = "प्रशोधन हुँदैछ... / Processing"

    const val STOP = "रोक्नुहोस् / Stop"
    const val SPEAK = "बोल्नुहोस् / Speak"
    const val RETRY = "फेरि प्रयास गर्नुहोस् / Try again"
    const val CONTINUE = "जारी राख्नुहोस् / Continue"
    const val CANCEL = "रद्द गर्नुहोस् / Cancel"
    const val ALLOW_MICROPHONE = "माइक्रोफोन अनुमति दिनुहोस् / Allow microphone"
    const val OPEN_APP_SETTINGS = "एप सेटिङ खोल्नुहोस् / Open app settings"
    const val DICTATE_NEPALI = "नेपालीमा बोल्नुहोस् / Dictate in Nepali"
    const val USE_ANDROID_SPEECH = "Android स्पिच प्रयोग गर्नुहोस् / Use Android speech"
    const val SWITCH_VOICE_KEYBOARD = "अर्को भ्वाइस किबोर्ड / Switch to system voice keyboard"
    const val DOWNLOAD_OFFLINE_ENGLISH = "अफलाइन अङ्ग्रेजी डाउनलोड गर्नुहोस् / Download offline English"
    const val OPEN_SPEECH_SETTINGS = "स्पिच सेटिङ खोल्नुहोस् / Open speech settings"

    const val BLOCKED_FIELD =
        "पासवर्ड, PIN र भुक्तानी फिल्डमा भ्वाइस टाइपिङ बन्द छ। " +
            "Voice typing is off in password, PIN and payment fields."
    const val PERMISSION_ON_DEVICE =
        "बोलेर टाइप गर्न माइक्रोफोन चाहिन्छ। आवाज यही फोनमै चिनिन्छ, कतै पठाइँदैन। " +
            "Voice typing needs the microphone. Speech is recognized on this phone and never sent anywhere."
    const val PERMISSION_SYSTEM =
        "बोलेर टाइप गर्न माइक्रोफोन चाहिन्छ। माइक तपाईंले माइक थिच्दा मात्र खुल्छ। " +
            "Voice typing needs the microphone. It opens only after you tap the mic."
    const val PERMISSION_DENIED =
        "माइक्रोफोन अनुमति दिइएन। " +
            "Microphone access was not allowed."
    const val PERMISSION_PERMANENTLY_DENIED =
        "माइक्रोफोन अनुमति बन्द छ। एप सेटिङबाट खोल्नुहोस्। " +
            "Microphone access is turned off. Turn it on in the app settings."
    const val SYSTEM_CONSENT =
        "Android को स्पिच सेवाले तपाईंको आवाज आफ्नो सर्भरमा पठाउन सक्छ। अक्षर आफैँले केही पठाउँदैन। " +
            "Android's speech service may send your voice to its provider's servers. Akshar itself sends nothing."
    const val ENGLISH_NOT_IN_EDITION =
        "यो संस्करणमा अङ्ग्रेजी भ्वाइस टाइपिङ छैन। " +
            "English dictation is not part of this edition."
    const val ON_DEVICE_ENGLISH_MODEL_MISSING =
        "यो फोनमा अफलाइन अङ्ग्रेजी स्पिच प्याक राखिएको छैन। Android सेटिङ (System -> Languages & input -> On-device speech recognition) बाट English (US) डाउनलोड गर्नुहोस्। अक्षर क्लाउड स्पिचमा जाँदैन। " +
            "Offline English speech is not installed on this phone. Install English (US) in Android Settings (System -> Languages & input -> On-device speech recognition). Akshar will not switch to cloud speech."
    const val ON_DEVICE_ENGLISH_UNAVAILABLE =
        "यो फोनमा Android को अफलाइन अङ्ग्रेजी स्पिच सक्रिय वा उपलब्ध छैन (Android 12+)। समर्थित फोनमा Android सेटिङ (System -> Languages & input -> On-device speech recognition) बाट यसलाई खोल्नुहोस्। अक्षर क्लाउड स्पिचमा जाँदैन। " +
            "Android's on-device English speech recognition (Android 12+) is unavailable or turned off on this phone. Where supported, enable or install English (US) in Android Settings (System -> Languages & input -> On-device speech recognition). Akshar will not switch to cloud speech."
    const val DOWNLOAD_ENGLISH_REQUESTED =
        "Android लाई अफलाइन अङ्ग्रेजी प्याक डाउनलोड गर्न अनुरोध पठाइयो। तयार भएपछि फेरि प्रयास गर्नुहोस्। " +
            "Asked Android to download the offline English speech pack. Try again once it finishes."
    const val DOWNLOAD_ENGLISH_FAILED =
        "अफलाइन अङ्ग्रेजी डाउनलोड सुरु गर्न सकिएन। स्पिच सेटिङ खोलेर English (US) डाउनलोड गर्नुहोस्। " +
            "Could not start the offline English download. Open speech settings to install English (US)."
    const val ON_DEVICE_UNSUPPORTED =
        "यो फोनमा अफलाइन आवाज टाइपिङ चल्दैन। " +
            "On-device voice typing is not supported on this device."
    const val SYSTEM_UNAVAILABLE =
        "यो फोनमा Android स्पिच सेवा भेटिएन। " +
            "No Android speech service was found on this device."
    const val PRIVATE_SESSION =
        "गोप्य मोडमा आवाज फोनबाहिर पठाउन सक्ने स्पिच सेवा चल्दैन। " +
            "In private mode, a speech service that may send your voice off this phone stays off."
    const val NO_VOICE_IN_EDITION =
        "Akshar Strict Offline Edition has zero network and zero microphone permissions. " +
            "Use your device's system voice input method instead."

    const val PRIVACY_ON_DEVICE =
        "अडियो फोनबाहिर जाँदैन, सुरक्षित गरिँदैन। " +
            "Audio never leaves this phone and is never saved."
    const val PRIVACY_SYSTEM_ON_DEVICE =
        "Android को अन-डिभाइस स्पिचले यही फोनमै चिन्छ। " +
            "Recognized on this phone by Android's on-device speech."
    const val PRIVACY_SYSTEM_DEFAULT =
        "Android स्पिच सेवाले अडियो आफ्नो सर्भरमा पठाउन सक्छ। " +
            "Android's speech service may send audio to its provider."

    const val ENGINE_ON_DEVICE = "यही फोनमै (अक्षर) / On-device (Akshar)"
    const val ENGINE_SYSTEM = "Android स्पिच / Android speech"
    const val LANGUAGE_NEPALI = "नेपाली"
    const val LANGUAGE_ENGLISH = "English"
}

/** Decisions of the voice panel that need no Android and no Compose, so they can be unit tested. */
object VoicePanelModel {
    /** Below this body height the stacked layout would clip, so the side-by-side layout is used. */
    const val REGULAR_MIN_BODY_HEIGHT_DP = 200f

    /** How much of what a dictation wrote is compared with the field after an input restart. */
    const val WRITTEN_TAIL_CHARS = 12

    const val PREVIEW_CHARS_REGULAR = 90
    const val PREVIEW_CHARS_COMPACT = 56

    private const val ELLIPSIS = "\u2026"

    /**
     * The body of the panel. Notices that do not need the microphone come first, then the
     * permission, then the consent notice, and only then the listening interface.
     */
    fun screen(decision: VoiceDecision, permission: VoicePermissionStatus): VoicePanelScreen {
        val granted = permission == VoicePermissionStatus.GRANTED
        return when (decision) {
            VoiceDecision.NoVoiceInEdition -> VoicePanelScreen.NoVoiceInEdition
            VoiceDecision.BlockedField -> VoicePanelScreen.BlockedField
            is VoiceDecision.EnglishNotInEdition -> VoicePanelScreen.EnglishNotInEdition(decision.canDictateNepali)
            is VoiceDecision.OnDeviceEnglishUnavailable -> VoicePanelScreen.OnDeviceEnglishUnavailable(
                canDownloadModel = decision.canDownloadModel,
                canDictateNepali = decision.canDictateNepali,
            )
            is VoiceDecision.OnDeviceUnsupported -> VoicePanelScreen.OnDeviceUnsupported(decision.canUseSystem)
            is VoiceDecision.SystemUnavailable ->
                VoicePanelScreen.SystemUnavailable(decision.language, decision.canDictateNepali)
            is VoiceDecision.PrivateSessionOnDeviceOnly ->
                VoicePanelScreen.PrivateSessionOnDeviceOnly(decision.canDictateNepali)
            is VoiceDecision.NeedsSystemConsent -> if (granted) {
                VoicePanelScreen.SystemConsent(decision.language)
            } else {
                permissionScreen(permission, onDevice = false)
            }
            is VoiceDecision.Start -> if (granted) {
                VoicePanelScreen.Capture(decision)
            } else {
                permissionScreen(
                    permission,
                    onDevice = decision.engine == VoiceEngine.ON_DEVICE ||
                        decision.systemMode == SystemRecognizerMode.ON_DEVICE,
                )
            }
        }
    }

    private fun permissionScreen(permission: VoicePermissionStatus, onDevice: Boolean) =
        VoicePanelScreen.PermissionNeeded(permission, VoicePermissionPolicy.action(permission), onDevice)

    fun phase(state: VoiceState): VoiceCapturePhase = when (state) {
        VoiceState.Idle -> VoiceCapturePhase.IDLE
        VoiceState.Preparing -> VoiceCapturePhase.INITIALISING
        VoiceState.Listening, is VoiceState.Partial -> VoiceCapturePhase.LISTENING
        VoiceState.Finishing -> VoiceCapturePhase.PROCESSING
        is VoiceState.Error -> VoiceCapturePhase.ERROR
    }

    /** True while an engine is running in any way. A second start is refused during that time. */
    fun isBusy(state: VoiceState): Boolean = when (phase(state)) {
        VoiceCapturePhase.IDLE, VoiceCapturePhase.ERROR -> false
        else -> true
    }

    /**
     * Whether listening starts now. [startRequested] is true after an explicit tap only: the
     * microphone key that opened the panel, Speak, Try again, Continue on the consent notice, or
     * an entry of the engine chooser. Nothing else may set it. No engine may be running, so a new
     * dictation never overlaps one that is still finishing.
     */
    fun shouldStart(startRequested: Boolean, screen: VoicePanelScreen, vararg engineStates: VoiceState): Boolean =
        startRequested && screen is VoicePanelScreen.Capture && engineStates.none { isBusy(it) }

    /**
     * The only condition under which recognized text may be written into the app.
     * [startFieldIdentity] is the field the dictation was started in, or null when no dictation is
     * active any more (stopped by the lifecycle, cancelled, or the panel is gone).
     */
    fun canCommit(startFieldIdentity: String?, currentFieldIdentity: String, blockedField: Boolean): Boolean =
        startFieldIdentity != null && !blockedField && startFieldIdentity == currentFieldIdentity

    /**
     * Whether the voice panel survives an input restart. Some apps restart input on the same
     * field after every commit, and a dictation has to live through that. But a restart is also
     * what an app sends when focus moves between fields that share one view (web pages, Compose,
     * Flutter) or when it replaces the text, and then nothing may be dictated into what is there
     * now. So the panel stays only when a dictation is running ([startFieldIdentity] is not null),
     * the field looks the same and is not a sensitive one, the dictation has written something
     * ([writtenTail]), and the text in front of the cursor still ends with it. Anything that
     * cannot be verified ([textBeforeCursor] is null) closes the panel, as every restart did
     * before dictation could survive one.
     */
    fun keepsPanelOnRestart(
        startFieldIdentity: String?,
        newFieldIdentity: String,
        blockedField: Boolean,
        writtenTail: String,
        textBeforeCursor: String?,
    ): Boolean = canCommit(startFieldIdentity, newFieldIdentity, blockedField) &&
        writtenTail.isNotEmpty() && textBeforeCursor != null && textBeforeCursor.endsWith(writtenTail)

    /**
     * A panel that appears because the keyboard view was rebuilt (for example by a rotation) while
     * the voice panel was showing was not opened by a tap, so it must not start listening.
     */
    fun startsOnOpen(recreatedWithoutTap: Boolean): Boolean = !recreatedWithoutTap

    fun layout(bodyHeightDp: Float): VoicePanelLayout =
        if (bodyHeightDp >= REGULAR_MIN_BODY_HEIGHT_DP) VoicePanelLayout.REGULAR else VoicePanelLayout.COMPACT

    /** The status line, which is also what a screen reader announces when the phase changes. */
    fun statusLabel(phase: VoiceCapturePhase, engine: VoiceEngine, language: VoiceLanguage): String = when (phase) {
        VoiceCapturePhase.IDLE -> VoicePanelStrings.STATUS_IDLE
        VoiceCapturePhase.INITIALISING -> if (engine == VoiceEngine.ON_DEVICE) {
            VoicePanelStrings.STATUS_LOADING
        } else {
            VoicePanelStrings.STATUS_CONNECTING
        }
        VoiceCapturePhase.LISTENING -> if (language == VoiceLanguage.ENGLISH) {
            VoicePanelStrings.STATUS_LISTENING_ENGLISH
        } else {
            VoicePanelStrings.STATUS_LISTENING_NEPALI
        }
        VoiceCapturePhase.PROCESSING -> VoicePanelStrings.STATUS_PROCESSING
        // The error message itself is shown and announced instead.
        VoiceCapturePhase.ERROR -> ""
    }

    /** The one-line privacy statement under the listening interface. */
    fun privacyLine(start: VoiceDecision.Start): String = when {
        start.engine == VoiceEngine.ON_DEVICE -> VoicePanelStrings.PRIVACY_ON_DEVICE
        start.systemMode == SystemRecognizerMode.ON_DEVICE -> VoicePanelStrings.PRIVACY_SYSTEM_ON_DEVICE
        else -> VoicePanelStrings.PRIVACY_SYSTEM_DEFAULT
    }

    fun onDeviceEnglishUnavailableMessage(canDownloadModel: Boolean): String = if (canDownloadModel) {
        VoicePanelStrings.ON_DEVICE_ENGLISH_MODEL_MISSING
    } else {
        VoicePanelStrings.ON_DEVICE_ENGLISH_UNAVAILABLE
    }

    fun permissionMessage(screen: VoicePanelScreen.PermissionNeeded): String = when (screen.status) {
        VoicePermissionStatus.PERMANENTLY_DENIED -> VoicePanelStrings.PERMISSION_PERMANENTLY_DENIED
        VoicePermissionStatus.DENIED -> VoicePanelStrings.PERMISSION_DENIED
        else -> if (screen.onDevice) VoicePanelStrings.PERMISSION_ON_DEVICE else VoicePanelStrings.PERMISSION_SYSTEM
    }

    /**
     * Label of one chooser entry. The language is named only when the two entries would dictate
     * different languages, which is the case on an English keyboard.
     */
    fun engineLabel(option: VoiceEngineOption, options: List<VoiceEngineOption>): String {
        val engine = if (option.engine == VoiceEngine.ON_DEVICE) {
            VoicePanelStrings.ENGINE_ON_DEVICE
        } else {
            VoicePanelStrings.ENGINE_SYSTEM
        }
        if (options.map { it.language }.distinct().size < 2) return engine
        val language = if (option.language == VoiceLanguage.ENGLISH) {
            VoicePanelStrings.LANGUAGE_ENGLISH
        } else {
            VoicePanelStrings.LANGUAGE_NEPALI
        }
        return "$engine \u00B7 $language"
    }

    /**
     * The end of a live preview, because the newest words are the ones the speaker checks. Cuts at
     * a space when there is one, and never between a letter and its vowel sign or inside a
     * surrogate pair.
     */
    fun previewTail(text: String, maxChars: Int): String {
        val trimmed = text.trim()
        if (maxChars <= 0) return ""
        if (trimmed.length <= maxChars) return trimmed
        var start = trimmed.length - maxChars
        val space = trimmed.indexOf(' ', start)
        if (space in start until trimmed.length - 1) {
            start = space + 1
        } else {
            while (start < trimmed.length && isContinuation(trimmed[start])) start++
        }
        return ELLIPSIS + trimmed.substring(start)
    }

    private fun isContinuation(char: Char): Boolean {
        if (Character.isLowSurrogate(char)) return true
        return when (Character.getType(char)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> char == '\u200D' || char == '\u200C'
        }
    }
}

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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceEngineSelectorTest {
    private val offline = VoiceEnvironment(
        hasOnDeviceVoice = false,
        hasSystemVoice = false,
        onDeviceSupported = false,
        systemOnDeviceAvailable = false,
        systemDefaultAvailable = false,
        hasOnDeviceEnglishVoice = false,
    )
    private val voice = VoiceEnvironment(
        hasOnDeviceVoice = true,
        hasSystemVoice = false,
        onDeviceSupported = true,
        systemOnDeviceAvailable = true,
        systemDefaultAvailable = false,
        hasOnDeviceEnglishVoice = true,
    )
    private val voiceNoOnDeviceEnglish = voice.copy(systemOnDeviceAvailable = false)
    private val voiceLegacyNoEnglish = VoiceEnvironment(
        hasOnDeviceVoice = true,
        hasSystemVoice = false,
        onDeviceSupported = true,
        systemOnDeviceAvailable = false,
        systemDefaultAvailable = false,
        hasOnDeviceEnglishVoice = false,
    )
    private val full = VoiceEnvironment(
        hasOnDeviceVoice = true,
        hasSystemVoice = true,
        onDeviceSupported = true,
        systemOnDeviceAvailable = true,
        systemDefaultAvailable = true,
        hasOnDeviceEnglishVoice = true,
    )
    private val fullDefaultOnly = full.copy(systemOnDeviceAvailable = false)
    private val fullNoRecognizer = full.copy(systemOnDeviceAvailable = false, systemDefaultAvailable = false)

    private fun decide(env: VoiceEnvironment, request: VoiceRequest) = VoiceEngineSelector.decide(env, request)

    @Test
    fun `keyboard language maps to the dictation language`() {
        for (code in listOf("en", "EN", "en-US", "en_GB", " en ")) {
            assertEquals(VoiceLanguage.ENGLISH, VoiceEngineSelector.languageFor(code), code)
        }
        for (code in listOf("ne", "ne-NP", "NE_np", "", "hi", "eng", "new")) {
            assertEquals(VoiceLanguage.NEPALI, VoiceEngineSelector.languageFor(code), code)
        }
    }

    @Test
    fun `strict offline edition has no voice typing at all`() {
        assertEquals(VoiceDecision.NoVoiceInEdition, decide(offline, VoiceRequest("ne")))
        assertEquals(VoiceDecision.NoVoiceInEdition, decide(offline, VoiceRequest("en", blockedField = true)))
        assertTrue(VoiceEngineSelector.engineOptions(offline, VoiceRequest("ne")).isEmpty())
    }

    @Test
    fun `sensitive fields never start anything`() {
        for (env in listOf(voice, full, fullDefaultOnly)) {
            for (code in listOf("ne", "en")) {
                val request = VoiceRequest(code, blockedField = true, systemConsentGiven = true)
                assertEquals(VoiceDecision.BlockedField, decide(env, request))
                assertTrue(VoiceEngineSelector.engineOptions(env, request).isEmpty())
            }
        }
    }

    @Test
    fun `nepali keyboard starts the on-device model without any question`() {
        val expected = VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)
        assertEquals(expected, decide(voice, VoiceRequest("ne")))
        assertEquals(expected, decide(full, VoiceRequest("ne")))
        assertEquals(expected, decide(full, VoiceRequest("ne-NP")))
        assertEquals(null, expected.systemMode)
    }

    @Test
    fun `offline voice edition ignores a saved system engine`() {
        val request = VoiceRequest("ne", nepaliProvider = VoiceProvider.SYSTEM, systemConsentGiven = true)
        assertEquals(VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI), decide(voice, request))
    }

    @Test
    fun `offline complete edition uses android on-device recognizer for english without cloud fallback`() {
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE),
            decide(voice, VoiceRequest("en")),
        )
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE),
            decide(voice, VoiceRequest("en-US", nepaliProvider = VoiceProvider.SYSTEM)),
        )
        // Missing offline English pack on an API 31+ device: never falls back to cloud or consent.
        val voiceEvenWithDefault = voice.copy(systemDefaultAvailable = true)
        assertEquals(
            VoiceDecision.OnDeviceEnglishUnavailable(canDownloadModel = true, canDictateNepali = true),
            decide(
                voiceEvenWithDefault,
                VoiceRequest(
                    "en",
                    systemConsentGiven = true,
                    systemOnDeviceFailedLanguages = setOf(VoiceLanguage.ENGLISH),
                ),
            ),
        )
        // Device without on-device recognition service (API < 31 or disabled): never falls back to cloud.
        assertEquals(
            VoiceDecision.OnDeviceEnglishUnavailable(canDownloadModel = false, canDictateNepali = true),
            decide(
                voiceNoOnDeviceEnglish.copy(systemDefaultAvailable = true),
                VoiceRequest("en", systemConsentGiven = true),
            ),
        )
        // Unsupported Shrota device still reports canDictateNepali = false on English notice.
        assertEquals(
            VoiceDecision.OnDeviceEnglishUnavailable(canDownloadModel = false, canDictateNepali = false),
            decide(voiceNoOnDeviceEnglish.copy(onDeviceSupported = false), VoiceRequest("en")),
        )
        // The one tap offered on that notice switches to Shrota Nepali.
        val nepaliChoice = VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)
        assertEquals(
            VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
            decide(voiceNoOnDeviceEnglish, VoiceRequest("en", choice = nepaliChoice)),
        )
    }

    @Test
    fun `edition without any english voice explains english and offers nepali`() {
        assertEquals(
            VoiceDecision.EnglishNotInEdition(canDictateNepali = true),
            decide(voiceLegacyNoEnglish, VoiceRequest("en")),
        )
        val unsupported = voiceLegacyNoEnglish.copy(onDeviceSupported = false)
        assertEquals(
            VoiceDecision.EnglishNotInEdition(canDictateNepali = false),
            decide(unsupported, VoiceRequest("en")),
        )
        val nepaliChoice = VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)
        assertEquals(
            VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
            decide(voiceLegacyNoEnglish, VoiceRequest("en", choice = nepaliChoice)),
        )
    }

    @Test
    fun `unsupported device is reported and never replaced silently`() {
        assertEquals(
            VoiceDecision.OnDeviceUnsupported(canUseSystem = false),
            decide(voice.copy(onDeviceSupported = false), VoiceRequest("ne")),
        )
        val fullUnsupported = full.copy(onDeviceSupported = false)
        assertEquals(
            VoiceDecision.OnDeviceUnsupported(canUseSystem = true),
            decide(fullUnsupported, VoiceRequest("ne", systemConsentGiven = true)),
        )
        assertEquals(
            VoiceDecision.OnDeviceUnsupported(canUseSystem = false),
            decide(fullNoRecognizer.copy(onDeviceSupported = false), VoiceRequest("ne")),
        )
        // Only the explicit button on that notice moves to Android's recognizer.
        val systemChoice = VoiceChoice(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI)
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI, SystemRecognizerMode.ON_DEVICE),
            decide(fullUnsupported, VoiceRequest("ne", choice = systemChoice)),
        )
        assertEquals(
            VoiceDecision.NeedsSystemConsent(VoiceLanguage.NEPALI),
            decide(fullUnsupported.copy(systemOnDeviceAvailable = false), VoiceRequest("ne", choice = systemChoice)),
        )
    }

    @Test
    fun `full edition honours the saved nepali engine`() {
        val saved = VoiceRequest("ne", nepaliProvider = VoiceProvider.SYSTEM)
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI, SystemRecognizerMode.ON_DEVICE),
            decide(full, saved),
        )
        assertEquals(VoiceDecision.NeedsSystemConsent(VoiceLanguage.NEPALI), decide(fullDefaultOnly, saved))
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI, SystemRecognizerMode.DEFAULT_PREFER_OFFLINE),
            decide(fullDefaultOnly, saved.copy(systemConsentGiven = true)),
        )
        assertEquals(
            VoiceDecision.SystemUnavailable(VoiceLanguage.NEPALI, canDictateNepali = true),
            decide(fullNoRecognizer, saved),
        )
    }

    @Test
    fun `english keyboard in the full edition prefers the on-device system recognizer`() {
        val onDevice = VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE)
        assertEquals(onDevice, decide(full, VoiceRequest("en")))
        assertEquals(onDevice, decide(full, VoiceRequest("en-US", systemConsentGiven = true)))
        // The saved Nepali engine says nothing about English.
        assertEquals(onDevice, decide(full, VoiceRequest("en", nepaliProvider = VoiceProvider.SYSTEM)))
    }

    @Test
    fun `a recognizer that may go online needs consent first`() {
        val english = VoiceRequest("en")
        assertEquals(VoiceDecision.NeedsSystemConsent(VoiceLanguage.ENGLISH), decide(fullDefaultOnly, english))
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.DEFAULT_PREFER_OFFLINE),
            decide(fullDefaultOnly, VoiceRequest("en", systemConsentGiven = true)),
        )
        assertEquals(
            VoiceDecision.SystemUnavailable(VoiceLanguage.ENGLISH, canDictateNepali = true),
            decide(fullNoRecognizer, VoiceRequest("en", systemConsentGiven = true)),
        )
    }

    @Test
    fun `a failed on-device language falls under the consent rule and only for that language`() {
        val failedEnglish = setOf(VoiceLanguage.ENGLISH)
        assertEquals(
            VoiceDecision.NeedsSystemConsent(VoiceLanguage.ENGLISH),
            decide(full, VoiceRequest("en", systemOnDeviceFailedLanguages = failedEnglish)),
        )
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.DEFAULT_PREFER_OFFLINE),
            decide(full, VoiceRequest("en", systemConsentGiven = true, systemOnDeviceFailedLanguages = failedEnglish)),
        )
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE),
            decide(full, VoiceRequest("en", systemOnDeviceFailedLanguages = setOf(VoiceLanguage.NEPALI))),
        )
        assertEquals(
            VoiceDecision.SystemUnavailable(VoiceLanguage.ENGLISH, canDictateNepali = true),
            decide(
                full.copy(systemDefaultAvailable = false),
                VoiceRequest("en", systemConsentGiven = true, systemOnDeviceFailedLanguages = failedEnglish),
            ),
        )
    }

    @Test
    fun `an explicit choice wins over the keyboard language and the saved engine`() {
        val nepali = VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)
        assertEquals(
            VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
            decide(full, VoiceRequest("en", nepaliProvider = VoiceProvider.SYSTEM, choice = nepali)),
        )
        val english = VoiceChoice(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH)
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE),
            decide(full, VoiceRequest("en", choice = english)),
        )
    }

    @Test
    fun `a private session keeps speech on the device even after consent`() {
        val english = VoiceRequest("en", systemConsentGiven = true, privateSession = true)
        assertEquals(
            VoiceDecision.PrivateSessionOnDeviceOnly(canDictateNepali = true),
            decide(fullDefaultOnly, english),
        )
        // Engines that stay on the phone are not affected.
        assertEquals(
            VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE),
            decide(full, english),
        )
        assertEquals(
            VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
            decide(fullDefaultOnly, VoiceRequest("ne", privateSession = true)),
        )
    }

    @Test
    fun `no combination breaks the privacy rules`() {
        val booleans = listOf(false, true)
        val choices = listOf(
            null,
            VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
            VoiceChoice(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI),
            VoiceChoice(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH),
        )
        val failedSets = listOf(emptySet(), setOf(VoiceLanguage.ENGLISH), setOf(VoiceLanguage.NEPALI))
        var checked = 0
        for (onDeviceVoice in booleans) for (systemVoice in booleans) for (supported in booleans) {
            for (sysOnDevice in booleans) for (sysDefault in booleans) for (onDeviceEnglish in booleans) {
                val env = VoiceEnvironment(
                    hasOnDeviceVoice = onDeviceVoice,
                    hasSystemVoice = systemVoice,
                    onDeviceSupported = supported,
                    systemOnDeviceAvailable = sysOnDevice,
                    systemDefaultAvailable = sysDefault,
                    hasOnDeviceEnglishVoice = onDeviceEnglish,
                )
                for (code in listOf("ne", "en")) for (provider in VoiceProvider.entries) {
                    for (consent in booleans) for (blocked in booleans) for (choice in choices) {
                        for (failed in failedSets) for (isPrivate in booleans) {
                            val request =
                                VoiceRequest(code, provider, consent, blocked, choice, failed, isPrivate)
                            checkRules(env, request, decide(env, request))
                            checkOptions(env, request)
                            checked++
                        }
                    }
                }
            }
        }
        assertEquals(64 * 2 * 2 * 2 * 2 * 4 * 3 * 2, checked)
    }

    private fun checkRules(env: VoiceEnvironment, request: VoiceRequest, decision: VoiceDecision) {
        val context = "$env $request -> $decision"
        if (!env.hasOnDeviceVoice && !env.hasSystemVoice && !env.hasOnDeviceEnglishVoice) {
            assertEquals(VoiceDecision.NoVoiceInEdition, decision, context)
        }
        if (decision !is VoiceDecision.Start) return
        assertFalse(request.blockedField, context)
        when (decision.engine) {
            VoiceEngine.ON_DEVICE -> {
                assertTrue(env.hasOnDeviceVoice && env.onDeviceSupported, context)
                assertEquals(VoiceLanguage.NEPALI, decision.language, context)
                assertEquals(null, decision.systemMode, context)
            }
            VoiceEngine.SYSTEM -> {
                when (decision.systemMode) {
                    SystemRecognizerMode.ON_DEVICE -> {
                        val allowed = env.hasSystemVoice ||
                            (env.hasOnDeviceEnglishVoice && decision.language == VoiceLanguage.ENGLISH)
                        assertTrue(allowed, context)
                        assertTrue(env.systemOnDeviceAvailable, context)
                        assertFalse(decision.language in request.systemOnDeviceFailedLanguages, context)
                    }
                    SystemRecognizerMode.DEFAULT_PREFER_OFFLINE -> {
                        // Offline Complete must NEVER reach DEFAULT_PREFER_OFFLINE / cloud fallback.
                        assertTrue(env.hasSystemVoice, context)
                        assertTrue(env.systemDefaultAvailable, context)
                        assertTrue(request.systemConsentGiven, context)
                        assertFalse(request.privateSession, context)
                    }
                    null -> throw AssertionError("system engine without a mode: $context")
                }
                // Nepali reaches Android's recognizer only in Full Edition by a saved or explicit choice.
                val askedForSystem = request.choice?.engine == VoiceEngine.SYSTEM ||
                    (request.choice == null && request.nepaliProvider == VoiceProvider.SYSTEM) ||
                    !env.hasOnDeviceVoice
                if (decision.language == VoiceLanguage.NEPALI) {
                    assertTrue(env.hasSystemVoice && askedForSystem, context)
                }
            }
        }
    }

    private fun checkOptions(env: VoiceEnvironment, request: VoiceRequest) {
        val options = VoiceEngineSelector.engineOptions(env, request)
        val context = "$env $request -> $options"
        val choiceExists = env.hasOnDeviceVoice && env.onDeviceSupported && env.hasSystemVoice &&
            (env.systemOnDeviceAvailable || env.systemDefaultAvailable) && !request.blockedField
        if (!choiceExists) {
            assertTrue(options.isEmpty(), context)
            return
        }
        assertEquals(2, options.size, context)
        assertEquals(1, options.count { it.selected }, context)
        assertEquals(VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI), options[0].choice, context)
        assertEquals(VoiceEngine.SYSTEM, options[1].engine, context)
        assertEquals(VoiceEngineSelector.languageFor(request.keyboardLanguage), options[1].language, context)
    }

    @Test
    fun `an on-device recognizer that cannot start is marked unusable, a hiccup is not`() {
        fun unusable(
            mode: SystemRecognizerMode? = SystemRecognizerMode.ON_DEVICE,
            beforeHearing: Boolean = true,
            reason: VoiceErrorReason = VoiceErrorReason.OTHER,
            retryable: Boolean = false,
        ) = VoiceEngineSelector.isOnDeviceRecognizerUnusable(mode, beforeHearing, reason, retryable)

        assertTrue(unusable())
        assertTrue(unusable(reason = VoiceErrorReason.NETWORK))
        // The recognizer said it has no model for the language: true at any point.
        assertTrue(unusable(beforeHearing = false, reason = VoiceErrorReason.ON_DEVICE_LANGUAGE_UNAVAILABLE))
        // Busy service, microphone in use, nothing said, permission: try again with the same engine.
        assertFalse(unusable(retryable = true))
        assertFalse(unusable(reason = VoiceErrorReason.NO_SPEECH))
        assertFalse(unusable(reason = VoiceErrorReason.PERMISSION))
        // It worked and then failed in the middle of speech.
        assertFalse(unusable(beforeHearing = false))
        assertFalse(unusable(beforeHearing = false, reason = VoiceErrorReason.NETWORK))
        // Only the on-device recognizer has something to fall back from.
        for (reason in VoiceErrorReason.entries) {
            assertFalse(unusable(mode = SystemRecognizerMode.DEFAULT_PREFER_OFFLINE, reason = reason))
            assertFalse(unusable(mode = null, reason = reason))
        }
    }

    @Test
    fun `engine chooser exists only where there is a choice and marks the active engine`() {
        assertTrue(VoiceEngineSelector.engineOptions(voice, VoiceRequest("ne")).isEmpty())
        assertTrue(VoiceEngineSelector.engineOptions(fullNoRecognizer, VoiceRequest("ne")).isEmpty())
        val unsupported = full.copy(onDeviceSupported = false)
        assertTrue(VoiceEngineSelector.engineOptions(unsupported, VoiceRequest("ne")).isEmpty())

        val nepali = VoiceEngineSelector.engineOptions(full, VoiceRequest("ne"))
        assertEquals(listOf(true, false), nepali.map { it.selected })
        assertEquals(listOf(VoiceLanguage.NEPALI, VoiceLanguage.NEPALI), nepali.map { it.language })

        val saved = VoiceEngineSelector.engineOptions(full, VoiceRequest("ne", nepaliProvider = VoiceProvider.SYSTEM))
        assertEquals(listOf(false, true), saved.map { it.selected })

        val english = VoiceEngineSelector.engineOptions(full, VoiceRequest("en"))
        assertEquals(listOf(false, true), english.map { it.selected })
        assertEquals(listOf(VoiceLanguage.NEPALI, VoiceLanguage.ENGLISH), english.map { it.language })

        val englishDictatingNepali = VoiceEngineSelector.engineOptions(
            full,
            VoiceRequest("en", choice = VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)),
        )
        assertEquals(listOf(true, false), englishDictatingNepali.map { it.selected })
    }
}

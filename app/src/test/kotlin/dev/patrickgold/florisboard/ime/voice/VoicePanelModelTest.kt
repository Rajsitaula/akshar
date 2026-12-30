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

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoicePanelModelTest {
    private val onDeviceStart = VoiceDecision.Start(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI)
    private val systemOnDeviceStart =
        VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.ON_DEVICE)
    private val systemDefaultStart =
        VoiceDecision.Start(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, SystemRecognizerMode.DEFAULT_PREFER_OFFLINE)
    private val capture = VoicePanelScreen.Capture(onDeviceStart)

    @Test
    fun `notices that need no microphone show whatever the permission is`() {
        for (permission in VoicePermissionStatus.entries) {
            assertEquals(
                VoicePanelScreen.NoVoiceInEdition,
                VoicePanelModel.screen(VoiceDecision.NoVoiceInEdition, permission),
            )
            assertEquals(VoicePanelScreen.BlockedField, VoicePanelModel.screen(VoiceDecision.BlockedField, permission))
            assertEquals(
                VoicePanelScreen.EnglishNotInEdition(canDictateNepali = true),
                VoicePanelModel.screen(VoiceDecision.EnglishNotInEdition(true), permission),
            )
            assertEquals(
                VoicePanelScreen.OnDeviceEnglishUnavailable(canDownloadModel = true, canDictateNepali = true),
                VoicePanelModel.screen(
                    VoiceDecision.OnDeviceEnglishUnavailable(canDownloadModel = true, canDictateNepali = true),
                    permission,
                ),
            )
            assertEquals(
                VoicePanelScreen.OnDeviceUnsupported(canUseSystem = false),
                VoicePanelModel.screen(VoiceDecision.OnDeviceUnsupported(false), permission),
            )
            assertEquals(
                VoicePanelScreen.SystemUnavailable(VoiceLanguage.ENGLISH, canDictateNepali = true),
                VoicePanelModel.screen(VoiceDecision.SystemUnavailable(VoiceLanguage.ENGLISH, true), permission),
            )
        }
    }

    @Test
    fun `granted permission goes straight to listening`() {
        assertEquals(capture, VoicePanelModel.screen(onDeviceStart, VoicePermissionStatus.GRANTED))
        assertEquals(
            VoicePanelScreen.Capture(systemDefaultStart),
            VoicePanelModel.screen(systemDefaultStart, VoicePermissionStatus.GRANTED),
        )
    }

    @Test
    fun `missing permission shows one notice with one action`() {
        assertEquals(
            VoicePanelScreen.PermissionNeeded(
                VoicePermissionStatus.NOT_REQUESTED,
                VoicePermissionAction.REQUEST,
                onDevice = true,
            ),
            VoicePanelModel.screen(onDeviceStart, VoicePermissionStatus.NOT_REQUESTED),
        )
        assertEquals(
            VoicePanelScreen.PermissionNeeded(
                VoicePermissionStatus.DENIED,
                VoicePermissionAction.REQUEST,
                onDevice = true,
            ),
            VoicePanelModel.screen(systemOnDeviceStart, VoicePermissionStatus.DENIED),
        )
        assertEquals(
            VoicePanelScreen.PermissionNeeded(
                VoicePermissionStatus.NOT_REQUESTED,
                VoicePermissionAction.REQUEST,
                onDevice = false,
            ),
            VoicePanelModel.screen(systemDefaultStart, VoicePermissionStatus.NOT_REQUESTED),
        )
        assertEquals(
            VoicePanelScreen.PermissionNeeded(
                VoicePermissionStatus.PERMANENTLY_DENIED,
                VoicePermissionAction.OPEN_APP_SETTINGS,
                onDevice = true,
            ),
            VoicePanelModel.screen(onDeviceStart, VoicePermissionStatus.PERMANENTLY_DENIED),
        )
    }

    @Test
    fun `consent notice comes after the permission and never instead of it`() {
        val decision = VoiceDecision.NeedsSystemConsent(VoiceLanguage.ENGLISH)
        assertEquals(
            VoicePanelScreen.SystemConsent(VoiceLanguage.ENGLISH),
            VoicePanelModel.screen(decision, VoicePermissionStatus.GRANTED),
        )
        assertEquals(
            VoicePanelScreen.PermissionNeeded(
                VoicePermissionStatus.NOT_REQUESTED,
                VoicePermissionAction.REQUEST,
                onDevice = false,
            ),
            VoicePanelModel.screen(decision, VoicePermissionStatus.NOT_REQUESTED),
        )
    }

    @Test
    fun `engine states map to the phases of the listening interface`() {
        assertEquals(VoiceCapturePhase.IDLE, VoicePanelModel.phase(VoiceState.Idle))
        assertEquals(VoiceCapturePhase.INITIALISING, VoicePanelModel.phase(VoiceState.Preparing))
        assertEquals(VoiceCapturePhase.LISTENING, VoicePanelModel.phase(VoiceState.Listening))
        assertEquals(VoiceCapturePhase.LISTENING, VoicePanelModel.phase(VoiceState.Partial("नमस्ते")))
        assertEquals(VoiceCapturePhase.PROCESSING, VoicePanelModel.phase(VoiceState.Finishing))
        assertEquals(VoiceCapturePhase.ERROR, VoicePanelModel.phase(VoiceState.Error("x")))

        assertFalse(VoicePanelModel.isBusy(VoiceState.Idle))
        assertFalse(VoicePanelModel.isBusy(VoiceState.Error("x")))
        assertTrue(VoicePanelModel.isBusy(VoiceState.Preparing))
        assertTrue(VoicePanelModel.isBusy(VoiceState.Listening))
        assertTrue(VoicePanelModel.isBusy(VoiceState.Partial("")))
        assertTrue(VoicePanelModel.isBusy(VoiceState.Finishing))
    }

    @Test
    fun `error state keeps its reason and stays compatible with the short form`() {
        assertEquals(VoiceErrorReason.OTHER, VoiceState.Error("x").reason)
        assertEquals(VoiceErrorReason.NETWORK, VoiceState.Error("x", isNetworkError = true).reason)
        val unavailable = VoiceState.Error("x", reason = VoiceErrorReason.ON_DEVICE_LANGUAGE_UNAVAILABLE)
        assertEquals(VoiceErrorReason.ON_DEVICE_LANGUAGE_UNAVAILABLE, unavailable.reason)
        assertFalse(unavailable.isNetworkError)
    }

    @Test
    fun `listening starts only after a tap on the capture screen with idle engines`() {
        assertTrue(VoicePanelModel.shouldStart(true, capture, VoiceState.Idle, VoiceState.Idle))
        assertTrue(VoicePanelModel.shouldStart(true, capture, VoiceState.Error("x"), VoiceState.Idle))
        // No tap, no start: recomposition, a permission grant or a subtype change are not taps.
        assertFalse(VoicePanelModel.shouldStart(false, capture, VoiceState.Idle, VoiceState.Idle))

        val permission = VoicePanelScreen.PermissionNeeded(
            VoicePermissionStatus.NOT_REQUESTED,
            VoicePermissionAction.REQUEST,
            onDevice = true,
        )
        val notCapture = listOf(
            VoicePanelScreen.NoVoiceInEdition,
            VoicePanelScreen.BlockedField,
            permission,
            VoicePanelScreen.SystemConsent(VoiceLanguage.ENGLISH),
            VoicePanelScreen.EnglishNotInEdition(true),
            VoicePanelScreen.OnDeviceEnglishUnavailable(canDownloadModel = true, canDictateNepali = true),
            VoicePanelScreen.OnDeviceUnsupported(true),
            VoicePanelScreen.SystemUnavailable(VoiceLanguage.ENGLISH, true),
            VoicePanelScreen.PrivateSessionOnDeviceOnly(true),
        )
        for (screen in notCapture) {
            assertFalse(VoicePanelModel.shouldStart(true, screen, VoiceState.Idle, VoiceState.Idle), "$screen")
        }

        // Rapid taps and engine switches never overlap two dictations.
        val busy = listOf(VoiceState.Preparing, VoiceState.Listening, VoiceState.Partial("क"), VoiceState.Finishing)
        for (state in busy) {
            assertFalse(VoicePanelModel.shouldStart(true, capture, state, VoiceState.Idle), "$state")
            assertFalse(VoicePanelModel.shouldStart(true, capture, VoiceState.Idle, state), "$state")
        }
    }

    @Test
    fun `text is committed only into the field the dictation started in`() {
        assertTrue(VoicePanelModel.canCommit("app:7", "app:7", blockedField = false))
        assertFalse(VoicePanelModel.canCommit("app:7", "app:8", blockedField = false))
        assertFalse(VoicePanelModel.canCommit("app:7", "app:7", blockedField = true))
        // Cancelled, stopped by the lifecycle, or the panel is gone.
        assertFalse(VoicePanelModel.canCommit(null, "app:7", blockedField = false))
        assertFalse(VoicePanelModel.canCommit(null, "", blockedField = false))
    }

    @Test
    fun `a panel rebuilt without a tap does not start listening`() {
        assertTrue(VoicePanelModel.startsOnOpen(recreatedWithoutTap = false))
        assertFalse(VoicePanelModel.startsOnOpen(recreatedWithoutTap = true))
    }

    @Test
    fun `an input restart keeps the panel only for a dictation that already wrote into this text`() {
        fun keeps(
            start: String? = "field",
            now: String = "field",
            blocked: Boolean = false,
            tail: String = "जान्छु",
            before: String? = "म घर जान्छु",
        ) = VoicePanelModel.keepsPanelOnRestart(start, now, blocked, tail, before)

        // The app restarted input on the same field after a commit.
        assertTrue(keeps())
        // No dictation is running: the panel is idle, or was stopped.
        assertFalse(keeps(start = null))
        // Another field, also when it shares the view and looks alike but holds other text.
        assertFalse(keeps(now = "other"))
        assertFalse(keeps(before = ""))
        assertFalse(keeps(before = "नाम"))
        // A password field that reuses the view.
        assertFalse(keeps(blocked = true))
        // Nothing written yet, so nothing proves it is the same text.
        assertFalse(keeps(tail = "", before = ""))
        // The app does not say what is in the field.
        assertFalse(keeps(before = null))
    }

    @Test
    fun `short keyboards and landscape get the compact layout`() {
        assertEquals(VoicePanelLayout.REGULAR, VoicePanelModel.layout(260f))
        assertEquals(VoicePanelLayout.REGULAR, VoicePanelModel.layout(VoicePanelModel.REGULAR_MIN_BODY_HEIGHT_DP))
        assertEquals(VoicePanelLayout.COMPACT, VoicePanelModel.layout(199.5f))
        assertEquals(VoicePanelLayout.COMPACT, VoicePanelModel.layout(120f))
        assertEquals(VoicePanelLayout.COMPACT, VoicePanelModel.layout(0f))
        assertEquals(VoicePanelLayout.COMPACT, VoicePanelModel.layout(Float.NaN))
    }

    @Test
    fun `status line names what is happening for each engine`() {
        fun label(phase: VoiceCapturePhase, engine: VoiceEngine, language: VoiceLanguage) =
            VoicePanelModel.statusLabel(phase, engine, language)

        assertEquals(
            VoicePanelStrings.STATUS_LOADING,
            label(VoiceCapturePhase.INITIALISING, VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
        )
        assertEquals(
            VoicePanelStrings.STATUS_CONNECTING,
            label(VoiceCapturePhase.INITIALISING, VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH),
        )
        assertEquals(
            VoicePanelStrings.STATUS_LISTENING_NEPALI,
            label(VoiceCapturePhase.LISTENING, VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
        )
        assertEquals(
            VoicePanelStrings.STATUS_LISTENING_ENGLISH,
            label(VoiceCapturePhase.LISTENING, VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH),
        )
        assertEquals(
            VoicePanelStrings.STATUS_PROCESSING,
            label(VoiceCapturePhase.PROCESSING, VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
        )
        assertEquals(
            VoicePanelStrings.STATUS_IDLE,
            label(VoiceCapturePhase.IDLE, VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI),
        )
        assertEquals("", label(VoiceCapturePhase.ERROR, VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH))
    }

    @Test
    fun `privacy line tells where the audio goes`() {
        assertEquals(VoicePanelStrings.PRIVACY_ON_DEVICE, VoicePanelModel.privacyLine(onDeviceStart))
        assertEquals(VoicePanelStrings.PRIVACY_SYSTEM_ON_DEVICE, VoicePanelModel.privacyLine(systemOnDeviceStart))
        assertEquals(VoicePanelStrings.PRIVACY_SYSTEM_DEFAULT, VoicePanelModel.privacyLine(systemDefaultStart))
        assertTrue(VoicePanelStrings.PRIVACY_SYSTEM_DEFAULT.contains("may send"))
        assertTrue(VoicePanelStrings.SYSTEM_CONSENT.contains("may send"))
        assertTrue(VoicePanelStrings.PRIVACY_ON_DEVICE.contains("never leaves"))
    }

    @Test
    fun `permission message follows the status and the engine`() {
        fun message(status: VoicePermissionStatus, onDevice: Boolean) = VoicePanelModel.permissionMessage(
            VoicePanelScreen.PermissionNeeded(status, VoicePermissionPolicy.action(status), onDevice),
        )
        assertEquals(VoicePanelStrings.PERMISSION_ON_DEVICE, message(VoicePermissionStatus.NOT_REQUESTED, true))
        assertEquals(VoicePanelStrings.PERMISSION_SYSTEM, message(VoicePermissionStatus.NOT_REQUESTED, false))
        assertEquals(VoicePanelStrings.PERMISSION_DENIED, message(VoicePermissionStatus.DENIED, true))
        assertEquals(
            VoicePanelStrings.PERMISSION_PERMANENTLY_DENIED,
            message(VoicePermissionStatus.PERMANENTLY_DENIED, false),
        )
        // Only the on-device wording may promise that speech stays on the phone.
        assertFalse(VoicePanelStrings.PERMISSION_SYSTEM.contains("never sent"))
        assertEquals(
            VoicePanelStrings.ON_DEVICE_ENGLISH_MODEL_MISSING,
            VoicePanelModel.onDeviceEnglishUnavailableMessage(canDownloadModel = true),
        )
        assertEquals(
            VoicePanelStrings.ON_DEVICE_ENGLISH_UNAVAILABLE,
            VoicePanelModel.onDeviceEnglishUnavailableMessage(canDownloadModel = false),
        )
    }

    @Test
    fun `chooser names the language only when the two entries differ in it`() {
        val nepaliKeyboard = listOf(
            VoiceEngineOption(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI, selected = true),
            VoiceEngineOption(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI, selected = false),
        )
        assertEquals(VoicePanelStrings.ENGINE_ON_DEVICE, VoicePanelModel.engineLabel(nepaliKeyboard[0], nepaliKeyboard))
        assertEquals(VoicePanelStrings.ENGINE_SYSTEM, VoicePanelModel.engineLabel(nepaliKeyboard[1], nepaliKeyboard))

        val englishKeyboard = listOf(
            VoiceEngineOption(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI, selected = false),
            VoiceEngineOption(VoiceEngine.SYSTEM, VoiceLanguage.ENGLISH, selected = true),
        )
        assertEquals(
            VoicePanelStrings.ENGINE_ON_DEVICE + " \u00B7 " + VoicePanelStrings.LANGUAGE_NEPALI,
            VoicePanelModel.engineLabel(englishKeyboard[0], englishKeyboard),
        )
        assertEquals(
            VoicePanelStrings.ENGINE_SYSTEM + " \u00B7 " + VoicePanelStrings.LANGUAGE_ENGLISH,
            VoicePanelModel.engineLabel(englishKeyboard[1], englishKeyboard),
        )
        assertTrue(VoicePanelStrings.ENGINE_ON_DEVICE.contains("On-device (Akshar)"))
        assertTrue(VoicePanelStrings.ENGINE_SYSTEM.contains("Android speech"))
    }

    @Test
    fun `preview shows the newest words and cuts at a word boundary`() {
        assertEquals("", VoicePanelModel.previewTail("", 10))
        assertEquals("", VoicePanelModel.previewTail("नमस्ते", 0))
        assertEquals("नमस्ते", VoicePanelModel.previewTail("  नमस्ते  ", 10))
        assertEquals("\u2026three four", VoicePanelModel.previewTail("one two three four", 12))
        assertEquals("\u2026four", VoicePanelModel.previewTail("one two three four", 5))
        assertEquals("\u2026संसार", VoicePanelModel.previewTail("नमस्ते संसार", 7))
    }

    @Test
    fun `preview never starts on a vowel sign or half of a surrogate pair`() {
        // 10 code units: KA, I, TA, AA, BA, HA, RA, UU, MA, AA.
        val word = "किताबहरूमा"
        assertEquals(10, word.length)
        assertEquals("\u2026रूमा", VoicePanelModel.previewTail(word, 4))
        // The cut would land on the vowel sign UU, so it moves to the next letter.
        assertEquals("\u2026मा", VoicePanelModel.previewTail(word, 3))

        val emoji = "ab\uD83D\uDE00cd"
        assertEquals("\u2026cd", VoicePanelModel.previewTail(emoji, 3))
        assertEquals("\u2026\uD83D\uDE00cd", VoicePanelModel.previewTail(emoji, 4))

        val sentence = "म आज बिहान सबेरै उठेर विद्यालय गएँ र साथीहरूसँग धेरै कुरा गरेँ"
        for (max in 1..sentence.length) {
            val tail = VoicePanelModel.previewTail(sentence, max)
            assertTrue(tail.length <= max + 1, "max $max gave ${tail.length} code units")
            val first = tail.removePrefix("\u2026").firstOrNull() ?: continue
            val type = Character.getType(first)
            assertFalse(type == Character.NON_SPACING_MARK.toInt(), "max $max starts on a mark")
            assertFalse(type == Character.COMBINING_SPACING_MARK.toInt(), "max $max starts on a vowel sign")
            assertFalse(first == ' ', "max $max starts on a space")
        }
    }

    @Test
    fun `every label is present, bilingual where it should be, and free of em dashes`() {
        val fields = VoicePanelStrings::class.java.declaredFields.filter {
            it.type == String::class.java && Modifier.isStatic(it.modifiers)
        }
        assertTrue(fields.size >= 30, "expected the label constants, found ${fields.size}")
        val devanagari = Regex("[\u0900-\u097F]")
        val latin = Regex("[A-Za-z]")
        val singleLanguage = setOf("LANGUAGE_NEPALI", "LANGUAGE_ENGLISH", "NO_VOICE_IN_EDITION")
        for (field in fields) {
            field.isAccessible = true
            val value = field.get(null) as String
            assertTrue(value.isNotBlank(), "${field.name} is blank")
            assertFalse(value.contains('\u2014'), "${field.name} contains an em dash")
            if (field.name in singleLanguage) continue
            assertTrue(devanagari.containsMatchIn(value), "${field.name} has no Nepali text")
            assertTrue(latin.containsMatchIn(value), "${field.name} has no English text")
        }
    }
}

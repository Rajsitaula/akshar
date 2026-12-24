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


package dev.patrickgold.florisboard.app.setup

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MicrophoneSetupStepTest {
    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull {
            File(it, "src/main/res/values/strings.xml").isFile
        } ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun stringNamesAndValues(file: File): List<Pair<String, String>> {
        assertTrue(file.isFile, "Missing strings.xml at ${file.path}")
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val result = ArrayList<Pair<String, String>>(nodes.length)
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            result.add(element.getAttribute("name").orEmpty() to element.textContent.orEmpty())
        }
        return result
    }

    private fun initialStep(
        offersVoiceTyping: Boolean,
        microphoneState: MicrophonePermissionState,
        requiresNotificationPermission: Boolean = true,
        notificationState: NotificationPermissionState = NotificationPermissionState.GRANTED,
        hasConfirmedLayouts: Boolean = false,
    ) = SetupWizard.resolveInitialStep(
        hasChosenLanguage = true,
        isImeEnabled = true,
        isImeSelected = true,
        requiresNotificationPermission = requiresNotificationPermission,
        notificationPermissionState = notificationState,
        hasConfirmedLayouts = hasConfirmedLayouts,
        offersVoiceTyping = offersVoiceTyping,
        microphoneState = microphoneState,
    )

    @Test
    fun `microphone step exists only in the editions with voice typing`() {
        for (notifications in listOf(false, true)) {
            val offline = SetupWizard.steps(requiresNotificationPermission = notifications, offersVoiceTyping = false)
            assertFalse(SetupWizardStep.MICROPHONE in offline)
            // The default keeps every existing caller on the flow without the step.
            assertEquals(offline, SetupWizard.steps(requiresNotificationPermission = notifications))
        }
        assertEquals(
            listOf(
                SetupWizardStep.CHOOSE_LANGUAGE,
                SetupWizardStep.ENABLE_IME,
                SetupWizardStep.SELECT_IME,
                SetupWizardStep.NOTIFICATIONS,
                SetupWizardStep.MICROPHONE,
                SetupWizardStep.CHOOSE_LAYOUTS,
                SetupWizardStep.CUSTOMIZE_APPEARANCE,
            ),
            SetupWizard.steps(requiresNotificationPermission = true, offersVoiceTyping = true),
        )
        assertEquals(
            listOf(
                SetupWizardStep.CHOOSE_LANGUAGE,
                SetupWizardStep.ENABLE_IME,
                SetupWizardStep.SELECT_IME,
                SetupWizardStep.MICROPHONE,
                SetupWizardStep.CHOOSE_LAYOUTS,
                SetupWizardStep.CUSTOMIZE_APPEARANCE,
            ),
            SetupWizard.steps(requiresNotificationPermission = false, offersVoiceTyping = true),
        )
    }

    @Test
    fun `microphone step is asked once and never blocks setup`() {
        assertEquals(SetupWizardStep.MICROPHONE, initialStep(true, MicrophonePermissionState.NOT_SET))
        // Already granted or already skipped: straight on.
        assertEquals(SetupWizardStep.CHOOSE_LAYOUTS, initialStep(true, MicrophonePermissionState.GRANTED))
        assertEquals(SetupWizardStep.CHOOSE_LAYOUTS, initialStep(true, MicrophonePermissionState.DENIED))
        assertEquals(
            SetupWizardStep.CUSTOMIZE_APPEARANCE,
            initialStep(true, MicrophonePermissionState.DENIED, hasConfirmedLayouts = true),
        )
        // Strict Offline Edition never lands on it.
        assertEquals(SetupWizardStep.CHOOSE_LAYOUTS, initialStep(false, MicrophonePermissionState.NOT_SET))
        // Notifications are asked first, and the microphone also comes without that step.
        assertEquals(
            SetupWizardStep.NOTIFICATIONS,
            initialStep(
                offersVoiceTyping = true,
                microphoneState = MicrophonePermissionState.NOT_SET,
                notificationState = NotificationPermissionState.NOT_SET,
            ),
        )
        assertEquals(
            SetupWizardStep.MICROPHONE,
            initialStep(true, MicrophonePermissionState.NOT_SET, requiresNotificationPermission = false),
        )
    }

    @Test
    fun `microphone step sits between notifications and layouts`() {
        val steps = SetupWizard.steps(requiresNotificationPermission = true, offersVoiceTyping = true)
        assertEquals(SetupWizardStep.MICROPHONE, SetupWizard.nextStep(steps, SetupWizardStep.NOTIFICATIONS))
        assertEquals(SetupWizardStep.CHOOSE_LAYOUTS, SetupWizard.nextStep(steps, SetupWizardStep.MICROPHONE))
        assertEquals(SetupWizardStep.NOTIFICATIONS, SetupWizard.previousStep(steps, SetupWizardStep.MICROPHONE))
        assertEquals(5 to 7, SetupWizard.progress(steps, SetupWizardStep.MICROPHONE))

        val offline = SetupWizard.steps(requiresNotificationPermission = true)
        assertNull(SetupWizard.nextStep(offline, SetupWizardStep.MICROPHONE))
        assertEquals(
            SetupWizardStep.CHOOSE_LAYOUTS,
            SetupWizard.fromNameOrDefault(SetupWizardStep.MICROPHONE.name, offline, SetupWizardStep.CHOOSE_LAYOUTS),
        )
        assertEquals(
            SetupWizardStep.MICROPHONE,
            SetupWizard.fromNameOrDefault(SetupWizardStep.MICROPHONE.name, steps, SetupWizardStep.CHOOSE_LAYOUTS),
        )
    }

    @Test
    fun `continue is free once the step was answered either way`() {
        fun canContinue(state: MicrophonePermissionState) = SetupWizard.canContinueDirectly(
            step = SetupWizardStep.MICROPHONE,
            isImeEnabled = true,
            isImeSelected = true,
            notificationPermissionState = NotificationPermissionState.GRANTED,
            microphoneState = state,
        )
        assertFalse(canContinue(MicrophonePermissionState.NOT_SET))
        assertTrue(canContinue(MicrophonePermissionState.GRANTED))
        assertTrue(canContinue(MicrophonePermissionState.DENIED))
    }

    @Test
    fun `a permission the system already holds shows as done`() {
        for (stored in MicrophonePermissionState.entries) {
            assertEquals(
                MicrophonePermissionState.GRANTED,
                SetupWizard.microphoneStepState(systemGranted = true, stored = stored),
            )
        }
        assertEquals(
            MicrophonePermissionState.NOT_SET,
            SetupWizard.microphoneStepState(systemGranted = false, stored = MicrophonePermissionState.NOT_SET),
        )
        assertEquals(
            MicrophonePermissionState.DENIED,
            SetupWizard.microphoneStepState(systemGranted = false, stored = MicrophonePermissionState.DENIED),
        )
        // Granted earlier, then revoked in system settings: ask again.
        assertEquals(
            MicrophonePermissionState.NOT_SET,
            SetupWizard.microphoneStepState(systemGranted = false, stored = MicrophonePermissionState.GRANTED),
        )
    }

    @Test
    fun `buttons offer grant and skip first, then continue with a way back to granting`() {
        val grant = SetupWizard.MicrophoneStepAction.GRANT
        val proceed = SetupWizard.MicrophoneStepAction.CONTINUE
        val settings = SetupWizard.MicrophoneStepAction.OPEN_APP_SETTINGS

        assertEquals(grant, SetupWizard.microphonePrimaryAction(MicrophonePermissionState.NOT_SET))
        // Skip is always there while the step is open, whatever the system would do.
        assertEquals(proceed, SetupWizard.microphoneSecondaryAction(MicrophonePermissionState.NOT_SET, false))
        assertEquals(proceed, SetupWizard.microphoneSecondaryAction(MicrophonePermissionState.NOT_SET, true))

        assertEquals(proceed, SetupWizard.microphonePrimaryAction(MicrophonePermissionState.GRANTED))
        assertNull(SetupWizard.microphoneSecondaryAction(MicrophonePermissionState.GRANTED, false))
        assertNull(SetupWizard.microphoneSecondaryAction(MicrophonePermissionState.GRANTED, true))

        assertEquals(proceed, SetupWizard.microphonePrimaryAction(MicrophonePermissionState.DENIED))
        assertEquals(grant, SetupWizard.microphoneSecondaryAction(MicrophonePermissionState.DENIED, false))
        assertEquals(settings, SetupWizard.microphoneSecondaryAction(MicrophonePermissionState.DENIED, true))
    }

    @Test
    fun `microphone step strings exist in both languages right after the voice edition line`() {
        val appDir = resolveAppDir()
        val expectedOrder = listOf(
            "akshar__privacy__edition_voice",
            "akshar__setup__microphone__title",
            "akshar__setup__microphone__description",
            "akshar__setup__microphone__grant_btn",
            "akshar__setup__microphone__open_settings_btn",
        )
        for (folder in listOf("values", "values-ne")) {
            val entries = stringNamesAndValues(File(appDir, "src/main/res/$folder/strings.xml"))
            val names = entries.map { it.first }
            val start = names.indexOf(expectedOrder.first())
            assertTrue(start >= 0, "$folder: missing ${expectedOrder.first()}")
            assertEquals(expectedOrder, names.subList(start, start + expectedOrder.size), folder)
            for (name in expectedOrder) {
                assertEquals(1, names.count { it == name }, "$folder: '$name' must be defined once")
                val value = assertNotNull(entries.firstOrNull { it.first == name }?.second, "$folder: $name")
                assertTrue(value.isNotBlank(), "$folder: blank '$name'")
                assertFalse(value.contains('\u2014'), "$folder: '$name' must not contain an em dash")
            }
        }
        val english = stringNamesAndValues(File(appDir, "src/main/res/values/strings.xml")).toMap()
        val nepali = stringNamesAndValues(File(appDir, "src/main/res/values-ne/strings.xml")).toMap()
        // The step must say where recognition happens.
        assertTrue(english.getValue("akshar__setup__microphone__description").contains("on this phone"))
        assertTrue(Regex("[\u0900-\u097F]").containsMatchIn(nepali.getValue("akshar__setup__microphone__description")))
        // Skip reuses the wizard's existing label.
        assertNotNull(english["akshar__setup__skip_btn"])
        assertNotNull(nepali["akshar__setup__skip_btn"])
    }
}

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

enum class SetupWizardStep {
    CHOOSE_LANGUAGE,
    ENABLE_IME,
    SELECT_IME,
    NOTIFICATIONS,

    /** Microphone for voice typing. Offline Complete and Full Editions only, and always skippable. */
    MICROPHONE,
    CHOOSE_LAYOUTS,
    CUSTOMIZE_APPEARANCE,
}

object SetupWizard {
    /** Quick one-tap height presets offered on the onboarding Theme & Keyboard Height screen. */
    val ONBOARDING_HEIGHT_PRESET_PERCENTS: List<Int> = listOf(85, 100, 115, 130)

    /**
     * [offersVoiceTyping] is true in the editions that contain voice typing. The Strict Offline
     * Edition has no microphone permission in its manifest, so it never gets the microphone step.
     */
    fun steps(
        requiresNotificationPermission: Boolean,
        offersVoiceTyping: Boolean = false,
    ): List<SetupWizardStep> = buildList {
        add(SetupWizardStep.CHOOSE_LANGUAGE)
        add(SetupWizardStep.ENABLE_IME)
        add(SetupWizardStep.SELECT_IME)
        if (requiresNotificationPermission) {
            add(SetupWizardStep.NOTIFICATIONS)
        }
        if (offersVoiceTyping) {
            add(SetupWizardStep.MICROPHONE)
        }
        add(SetupWizardStep.CHOOSE_LAYOUTS)
        add(SetupWizardStep.CUSTOMIZE_APPEARANCE)
    }

    fun resolveInitialStep(
        hasChosenLanguage: Boolean,
        isImeEnabled: Boolean,
        isImeSelected: Boolean,
        requiresNotificationPermission: Boolean,
        notificationPermissionState: NotificationPermissionState,
        hasConfirmedLayouts: Boolean,
        offersVoiceTyping: Boolean = false,
        microphoneState: MicrophonePermissionState = MicrophonePermissionState.NOT_SET,
    ): SetupWizardStep = when {
        !hasChosenLanguage -> SetupWizardStep.CHOOSE_LANGUAGE
        !isImeEnabled -> SetupWizardStep.ENABLE_IME
        !isImeSelected -> SetupWizardStep.SELECT_IME
        requiresNotificationPermission && notificationPermissionState == NotificationPermissionState.NOT_SET -> {
            SetupWizardStep.NOTIFICATIONS
        }
        // Asked once. Already granted or already skipped never comes back by itself.
        offersVoiceTyping && microphoneState == MicrophonePermissionState.NOT_SET -> SetupWizardStep.MICROPHONE
        !hasConfirmedLayouts -> SetupWizardStep.CHOOSE_LAYOUTS
        else -> SetupWizardStep.CUSTOMIZE_APPEARANCE
    }

    fun nextStep(
        steps: List<SetupWizardStep>,
        current: SetupWizardStep,
    ): SetupWizardStep? {
        val index = steps.indexOf(current)
        if (index < 0 || index >= steps.lastIndex) return null
        return steps[index + 1]
    }

    fun previousStep(
        steps: List<SetupWizardStep>,
        current: SetupWizardStep,
    ): SetupWizardStep? {
        val index = steps.indexOf(current)
        if (index <= 0) return null
        return steps[index - 1]
    }

    fun progress(
        steps: List<SetupWizardStep>,
        current: SetupWizardStep,
    ): Pair<Int, Int> {
        val total = steps.size.coerceAtLeast(1)
        val index = steps.indexOf(current).coerceAtLeast(0)
        return (index + 1) to total
    }

    fun canContinueDirectly(
        step: SetupWizardStep,
        isImeEnabled: Boolean,
        isImeSelected: Boolean,
        notificationPermissionState: NotificationPermissionState,
        microphoneState: MicrophonePermissionState = MicrophonePermissionState.NOT_SET,
    ): Boolean = when (step) {
        SetupWizardStep.CHOOSE_LANGUAGE -> true
        SetupWizardStep.ENABLE_IME -> isImeEnabled
        SetupWizardStep.SELECT_IME -> isImeSelected
        SetupWizardStep.NOTIFICATIONS -> notificationPermissionState != NotificationPermissionState.NOT_SET
        SetupWizardStep.MICROPHONE -> microphoneState != MicrophonePermissionState.NOT_SET
        SetupWizardStep.CHOOSE_LAYOUTS -> true
        SetupWizardStep.CUSTOMIZE_APPEARANCE -> true
    }

    /**
     * The state the microphone step shows. A permission the system already holds counts as granted
     * whatever the wizard stored, so the step shows as done and never asks a second time. A stored
     * grant that the system no longer holds (revoked in settings) is asked again.
     */
    fun microphoneStepState(
        systemGranted: Boolean,
        stored: MicrophonePermissionState,
    ): MicrophonePermissionState = when {
        systemGranted -> MicrophonePermissionState.GRANTED
        stored == MicrophonePermissionState.DENIED -> MicrophonePermissionState.DENIED
        else -> MicrophonePermissionState.NOT_SET
    }

    /** What the buttons of the microphone step do. Skipping is offered until the step is done. */
    enum class MicrophoneStepAction { GRANT, OPEN_APP_SETTINGS, CONTINUE }

    /**
     * The main button of the microphone step. Declining never blocks setup: once the step was
     * skipped or refused the main button is Continue, and granting moves to the secondary button.
     */
    fun microphonePrimaryAction(state: MicrophonePermissionState): MicrophoneStepAction = when (state) {
        MicrophonePermissionState.NOT_SET -> MicrophoneStepAction.GRANT
        MicrophonePermissionState.GRANTED, MicrophonePermissionState.DENIED -> MicrophoneStepAction.CONTINUE
    }

    /**
     * The secondary button of the microphone step, or null when there is none. [permanentlyDenied]
     * means the system no longer shows its dialog, so only its settings page can grant.
     */
    fun microphoneSecondaryAction(
        state: MicrophonePermissionState,
        permanentlyDenied: Boolean,
    ): MicrophoneStepAction? = when (state) {
        // Skip.
        MicrophonePermissionState.NOT_SET -> MicrophoneStepAction.CONTINUE
        MicrophonePermissionState.GRANTED -> null
        MicrophonePermissionState.DENIED -> if (permanentlyDenied) {
            MicrophoneStepAction.OPEN_APP_SETTINGS
        } else {
            MicrophoneStepAction.GRANT
        }
    }

    fun fromNameOrDefault(
        name: String,
        steps: List<SetupWizardStep>,
        fallback: SetupWizardStep,
    ): SetupWizardStep {
        val parsed = SetupWizardStep.entries.firstOrNull { it.name == name }
        return if (parsed != null && parsed in steps) parsed else fallback
    }
}

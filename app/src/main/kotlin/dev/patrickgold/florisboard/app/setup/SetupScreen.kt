/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisAppActivity
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.settings.AksharAppLanguage
import dev.patrickgold.florisboard.app.settings.AksharAppLanguagePolicy
import dev.patrickgold.florisboard.app.settings.AksharAppLanguageToggle
import dev.patrickgold.florisboard.app.settings.keyboard.KeyboardHeightPreviewCard
import dev.patrickgold.florisboard.app.settings.keyboard.PercentSliderSection
import dev.patrickgold.florisboard.app.settings.localization.AksharLayoutPresetChecklist
import dev.patrickgold.florisboard.app.settings.theme.ThemePreviewCard
import dev.patrickgold.florisboard.app.settings.theme.ThemePreviewEntry
import dev.patrickgold.florisboard.app.settings.theme.rememberThemePreviewAssetResolvers
import dev.patrickgold.florisboard.app.settings.theme.rememberThemePreviewStylesheets
import dev.patrickgold.florisboard.app.settings.theme.themeDisplaySortTier
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.ime.theme.ThemeMode
import dev.patrickgold.florisboard.ime.theme.migrateLegacyThemeId
import dev.patrickgold.florisboard.ime.window.AksharWindowConfigHelper
import dev.patrickgold.florisboard.ime.window.ImeWindowConfig
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.lib.util.InputMethodUtils
import dev.patrickgold.florisboard.lib.util.launchActivity
import dev.patrickgold.florisboard.lib.util.launchUrl
import dev.patrickgold.florisboard.themeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.florisboard.lib.android.AndroidVersion
import org.florisboard.lib.compose.FlorisBulletSpacer
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.florisVerticalScroll
import org.florisboard.lib.compose.stringRes
import java.util.Locale

private const val WELCOME_ILLUSTRATION_HEIGHT_DP = 120f
private const val WELCOME_ILLUSTRATION_MIN_WIDTH_DP = 340f
private const val WELCOME_ILLUSTRATION_MIN_HEIGHT_DP = 600f

internal fun shouldShowWelcomeIllustration(
    availableWidthDp: Float,
    availableHeightDp: Float,
): Boolean = availableWidthDp >= WELCOME_ILLUSTRATION_MIN_WIDTH_DP &&
    availableHeightDp >= WELCOME_ILLUSTRATION_MIN_HEIGHT_DP

private data class WizardPrimaryAction(
    val label: String,
    val onClick: () -> Unit,
)

@Composable
fun SetupScreen() = FlorisScreen {
    title = stringRes(R.string.setup__title)
    navigationIconVisible = false
    scrollable = false

    val navController = LocalNavController.current
    val context = LocalContext.current

    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()

    val isFlorisBoardEnabled by InputMethodUtils.observeIsFlorisboardEnabled(foregroundOnly = true)
    val isFlorisBoardSelected by InputMethodUtils.observeIsFlorisboardSelected(foregroundOnly = true)
    val hasNotificationPermission by prefs.internal.notificationPermissionState.collectAsState()
    val hasChosenAppLanguage by prefs.internal.hasChosenAppLanguage.collectAsState()
    val storedSettingsLanguage by prefs.other.settingsLanguage.collectAsState()

    val requiresNotificationPermission = AndroidVersion.ATLEAST_API33_T
    // The Strict Offline Edition has no microphone permission, so it has no microphone step.
    val offersVoiceTyping = BuildConfig.HAS_ONDEVICE_VOICE || BuildConfig.HAS_SYSTEM_VOICE
    val microphoneStep = rememberMicrophoneSetupStep()
    val wizardSteps = remember(requiresNotificationPermission, offersVoiceTyping) {
        SetupWizard.steps(
            requiresNotificationPermission = requiresNotificationPermission,
            offersVoiceTyping = offersVoiceTyping,
        )
    }

    var hasConfirmedLayouts by rememberSaveable { mutableStateOf(false) }
    var pendingEnableAutoAdvance by rememberSaveable { mutableStateOf(false) }
    var pendingSelectAutoAdvance by rememberSaveable { mutableStateOf(false) }
    var pendingNotificationAutoAdvance by rememberSaveable { mutableStateOf(false) }
    var pendingMicrophoneAutoAdvance by rememberSaveable { mutableStateOf(false) }

    val initialStep = SetupWizard.resolveInitialStep(
        hasChosenLanguage = hasChosenAppLanguage,
        isImeEnabled = isFlorisBoardEnabled,
        isImeSelected = isFlorisBoardSelected,
        requiresNotificationPermission = requiresNotificationPermission,
        notificationPermissionState = hasNotificationPermission,
        hasConfirmedLayouts = hasConfirmedLayouts,
        offersVoiceTyping = offersVoiceTyping,
        microphoneState = microphoneStep.state,
    )
    var currentStepName by rememberSaveable { mutableStateOf(initialStep.name) }
    val currentStep = SetupWizard.fromNameOrDefault(
        name = currentStepName,
        steps = wizardSteps,
        fallback = initialStep,
    )

    val prevStep = SetupWizard.previousStep(wizardSteps, currentStep)
    val nextStep = SetupWizard.nextStep(wizardSteps, currentStep)
    val (stepNumber, totalSteps) = SetupWizard.progress(wizardSteps, currentStep)

    fun goTo(step: SetupWizardStep?) {
        if (step != null) {
            currentStepName = step.name
        }
    }

    fun finishToGuide() {
        scope.launch { prefs.internal.isImeSetUp.set(true) }
        navController.navigate(Routes.Settings.QuickGuide(fromSetup = true)) {
            popUpTo(Routes.Setup.Screen) {
                inclusive = true
            }
        }
    }

    val requestNotification =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            scope.launch {
                if (isGranted) {
                    prefs.internal.notificationPermissionState.set(NotificationPermissionState.GRANTED)
                } else {
                    prefs.internal.notificationPermissionState.set(NotificationPermissionState.DENIED)
                }
            }
        }

    val systemLanguage = Locale.getDefault().language
    val activeLanguage = AksharAppLanguagePolicy.resolveActiveLanguage(
        storedTag = storedSettingsLanguage,
        systemLanguage = systemLanguage,
    )

    var prevImeEnabled by remember { mutableStateOf(isFlorisBoardEnabled) }
    LaunchedEffect(currentStep, isFlorisBoardEnabled, pendingEnableAutoAdvance) {
        if (currentStep == SetupWizardStep.ENABLE_IME &&
            isFlorisBoardEnabled &&
            (pendingEnableAutoAdvance || !prevImeEnabled)
        ) {
            pendingEnableAutoAdvance = false
            goTo(SetupWizard.nextStep(wizardSteps, SetupWizardStep.ENABLE_IME))
        } else if (prevImeEnabled &&
            !isFlorisBoardEnabled &&
            currentStep != SetupWizardStep.CHOOSE_LANGUAGE &&
            currentStep != SetupWizardStep.ENABLE_IME
        ) {
            goTo(SetupWizardStep.ENABLE_IME)
        }
        prevImeEnabled = isFlorisBoardEnabled
    }

    var prevImeSelected by remember { mutableStateOf(isFlorisBoardSelected) }
    LaunchedEffect(currentStep, isFlorisBoardSelected, pendingSelectAutoAdvance) {
        if (currentStep == SetupWizardStep.SELECT_IME &&
            isFlorisBoardSelected &&
            (pendingSelectAutoAdvance || !prevImeSelected)
        ) {
            pendingSelectAutoAdvance = false
            goTo(SetupWizard.nextStep(wizardSteps, SetupWizardStep.SELECT_IME))
        }
        prevImeSelected = isFlorisBoardSelected
    }

    var prevNotificationState by remember { mutableStateOf(hasNotificationPermission) }
    LaunchedEffect(currentStep, hasNotificationPermission, pendingNotificationAutoAdvance) {
        if (currentStep == SetupWizardStep.NOTIFICATIONS &&
            hasNotificationPermission != NotificationPermissionState.NOT_SET &&
            (pendingNotificationAutoAdvance || prevNotificationState == NotificationPermissionState.NOT_SET)
        ) {
            pendingNotificationAutoAdvance = false
            goTo(SetupWizard.nextStep(wizardSteps, SetupWizardStep.NOTIFICATIONS))
        }
        prevNotificationState = hasNotificationPermission
    }

    // Move on once the system dialog was answered, whatever the answer was.
    LaunchedEffect(currentStep, microphoneStep.state, pendingMicrophoneAutoAdvance) {
        if (currentStep == SetupWizardStep.MICROPHONE &&
            microphoneStep.state != MicrophonePermissionState.NOT_SET &&
            pendingMicrophoneAutoAdvance
        ) {
            pendingMicrophoneAutoAdvance = false
            goTo(SetupWizard.nextStep(wizardSteps, SetupWizardStep.MICROPHONE))
        }
    }

    // Return automatically from the Android system IME enabler activity once Akshar is enabled.
    LaunchedEffect(currentStep, isFlorisBoardEnabled) {
        if (currentStep != SetupWizardStep.ENABLE_IME || isFlorisBoardEnabled) return@LaunchedEffect
        while (true) {
            delay(200L)
            if (InputMethodUtils.isFlorisboardEnabled(context)) {
                context.launchActivity(FlorisAppActivity::class) {
                    it.flags = (Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                break
            }
        }
    }

    BackHandler(enabled = prevStep != null) {
        goTo(prevStep)
    }

    actions {
        if (currentStep != SetupWizardStep.CHOOSE_LANGUAGE) {
            AksharAppLanguageToggle(
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }

    bottomBar {
        val primaryAction = when (currentStep) {
            SetupWizardStep.CHOOSE_LANGUAGE -> WizardPrimaryAction(
                label = stringRes(R.string.akshar__setup__continue_btn),
                onClick = {
                    scope.launch {
                        prefs.other.settingsLanguage.set(activeLanguage.tag)
                        prefs.internal.hasChosenAppLanguage.set(true)
                    }
                    goTo(nextStep)
                },
            )

            SetupWizardStep.ENABLE_IME -> if (isFlorisBoardEnabled) {
                WizardPrimaryAction(
                    label = stringRes(R.string.akshar__setup__continue_btn),
                    onClick = { goTo(nextStep) },
                )
            } else {
                WizardPrimaryAction(
                    label = stringRes(R.string.setup__enable_ime__open_settings_btn),
                    onClick = {
                        pendingEnableAutoAdvance = true
                        InputMethodUtils.showImeEnablerActivity(context)
                    },
                )
            }

            SetupWizardStep.SELECT_IME -> if (isFlorisBoardSelected) {
                WizardPrimaryAction(
                    label = stringRes(R.string.akshar__setup__continue_btn),
                    onClick = { goTo(nextStep) },
                )
            } else {
                WizardPrimaryAction(
                    label = stringRes(R.string.setup__select_ime__switch_keyboard_btn),
                    onClick = {
                        pendingSelectAutoAdvance = true
                        InputMethodUtils.showImePicker(context)
                    },
                )
            }

            SetupWizardStep.NOTIFICATIONS -> if (hasNotificationPermission != NotificationPermissionState.NOT_SET) {
                WizardPrimaryAction(
                    label = stringRes(R.string.akshar__setup__continue_btn),
                    onClick = { goTo(nextStep) },
                )
            } else {
                WizardPrimaryAction(
                    label = stringRes(R.string.setup__grant_notification_permission__btn),
                    onClick = {
                        pendingNotificationAutoAdvance = true
                        requestNotification.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    },
                )
            }

            SetupWizardStep.MICROPHONE -> when (SetupWizard.microphonePrimaryAction(microphoneStep.state)) {
                SetupWizard.MicrophoneStepAction.GRANT -> WizardPrimaryAction(
                    label = stringRes(R.string.akshar__setup__microphone__grant_btn),
                    onClick = {
                        pendingMicrophoneAutoAdvance = true
                        microphoneStep.grant()
                    },
                )
                else -> WizardPrimaryAction(
                    label = stringRes(R.string.akshar__setup__continue_btn),
                    onClick = { goTo(nextStep) },
                )
            }

            SetupWizardStep.CHOOSE_LAYOUTS -> WizardPrimaryAction(
                label = stringRes(R.string.akshar__setup__choose_layouts__continue_btn),
                onClick = {
                    hasConfirmedLayouts = true
                    goTo(nextStep)
                },
            )

            SetupWizardStep.CUSTOMIZE_APPEARANCE -> WizardPrimaryAction(
                label = stringRes(R.string.setup__finish_up__finish_btn),
                onClick = { finishToGuide() },
            )
        }

        SetupWizardBottomBar(
            showBack = prevStep != null,
            onBack = { goTo(prevStep) },
            primaryAction = primaryAction,
        )
    }

    content {
        val configuration = LocalConfiguration.current
        val scrollState = rememberScrollState()
        val reducedMotion = rememberReducedMotionEnabled()

        LaunchedEffect(currentStep) {
            scrollState.scrollTo(0)
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val availableWidth = if (constraints.hasBoundedWidth) {
                maxWidth
            } else {
                configuration.screenWidthDp.coerceAtLeast(1).dp
            }
            val availableHeight = if (constraints.hasBoundedHeight) {
                maxHeight
            } else {
                configuration.screenHeightDp.coerceAtLeast(1).dp
            }
            val showIllustration = shouldShowWelcomeIllustration(
                availableWidthDp = availableWidth.value,
                availableHeightDp = availableHeight.value,
            )

            Column(modifier = Modifier.fillMaxSize()) {
                SetupWizardProgressHeader(
                    stepNumber = stepNumber,
                    totalSteps = totalSteps,
                    reducedMotion = reducedMotion,
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .florisVerticalScroll(scrollState)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (currentStep) {
                        SetupWizardStep.CHOOSE_LANGUAGE -> ChooseLanguageStepContent(
                            activeLanguage = activeLanguage,
                            showIllustration = showIllustration,
                            context = context,
                            onSelectLanguage = { chosen ->
                                scope.launch {
                                    prefs.other.settingsLanguage.set(chosen.tag)
                                }
                            },
                        )

                        SetupWizardStep.ENABLE_IME -> ActionStepContent(
                            icon = Icons.Default.Settings,
                            title = stringRes(R.string.setup__enable_ime__title),
                            description = stringRes(R.string.setup__enable_ime__description),
                            completedBadgeText = if (isFlorisBoardEnabled) {
                                stringRes(R.string.akshar__setup__status_enabled)
                            } else {
                                null
                            },
                            secondaryActionLabel = if (isFlorisBoardEnabled) {
                                stringRes(R.string.setup__enable_ime__open_settings_btn)
                            } else {
                                null
                            },
                            onSecondaryAction = {
                                InputMethodUtils.showImeEnablerActivity(context)
                            },
                        )

                        SetupWizardStep.SELECT_IME -> ActionStepContent(
                            icon = Icons.Outlined.Keyboard,
                            title = stringRes(R.string.setup__select_ime__title),
                            description = stringRes(R.string.setup__select_ime__description),
                            completedBadgeText = if (isFlorisBoardSelected) {
                                stringRes(R.string.akshar__setup__status_selected)
                            } else {
                                null
                            },
                            secondaryActionLabel = if (isFlorisBoardSelected) {
                                stringRes(R.string.setup__select_ime__switch_keyboard_btn)
                            } else {
                                null
                            },
                            onSecondaryAction = {
                                InputMethodUtils.showImePicker(context)
                            },
                        )

                        SetupWizardStep.NOTIFICATIONS -> ActionStepContent(
                            icon = Icons.Default.Notifications,
                            title = stringRes(R.string.setup__grant_notification_permission__title),
                            description = stringRes(R.string.setup__grant_notification_permission__description),
                            completedBadgeText = if (hasNotificationPermission == NotificationPermissionState.GRANTED) {
                                stringRes(R.string.akshar__setup__status_allowed)
                            } else {
                                null
                            },
                            secondaryActionLabel = when (hasNotificationPermission) {
                                NotificationPermissionState.NOT_SET -> stringRes(R.string.akshar__setup__skip_btn)
                                NotificationPermissionState.DENIED -> stringRes(R.string.setup__grant_notification_permission__btn)
                                NotificationPermissionState.GRANTED -> null
                            },
                            onSecondaryAction = {
                                when (hasNotificationPermission) {
                                    NotificationPermissionState.NOT_SET -> {
                                        scope.launch {
                                            prefs.internal.notificationPermissionState.set(NotificationPermissionState.DENIED)
                                        }
                                        goTo(nextStep)
                                    }
                                    NotificationPermissionState.DENIED -> {
                                        pendingNotificationAutoAdvance = true
                                        requestNotification.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    NotificationPermissionState.GRANTED -> Unit
                                }
                            },
                        )

                        SetupWizardStep.MICROPHONE -> {
                            val secondaryAction = SetupWizard.microphoneSecondaryAction(
                                state = microphoneStep.state,
                                permanentlyDenied = microphoneStep.permanentlyDenied,
                            )
                            val microphoneGranted = microphoneStep.state == MicrophonePermissionState.GRANTED
                            ActionStepContent(
                                icon = Icons.Default.Mic,
                                title = stringRes(R.string.akshar__setup__microphone__title),
                                description = stringRes(R.string.akshar__setup__microphone__description),
                                completedBadgeText = if (microphoneGranted) {
                                    stringRes(R.string.akshar__setup__status_allowed)
                                } else {
                                    null
                                },
                                secondaryActionLabel = when (secondaryAction) {
                                    SetupWizard.MicrophoneStepAction.CONTINUE ->
                                        stringRes(R.string.akshar__setup__skip_btn)
                                    SetupWizard.MicrophoneStepAction.GRANT ->
                                        stringRes(R.string.akshar__setup__microphone__grant_btn)
                                    SetupWizard.MicrophoneStepAction.OPEN_APP_SETTINGS ->
                                        stringRes(R.string.akshar__setup__microphone__open_settings_btn)
                                    null -> null
                                },
                                // Skip is a real button here: declining is as easy to find as granting.
                                secondaryActionOutlined =
                                    secondaryAction == SetupWizard.MicrophoneStepAction.CONTINUE,
                                onSecondaryAction = {
                                    when (secondaryAction) {
                                        SetupWizard.MicrophoneStepAction.CONTINUE -> {
                                            microphoneStep.skip()
                                            goTo(nextStep)
                                        }
                                        SetupWizard.MicrophoneStepAction.GRANT -> microphoneStep.grant()
                                        SetupWizard.MicrophoneStepAction.OPEN_APP_SETTINGS ->
                                            microphoneStep.openAppSettings()
                                        null -> Unit
                                    }
                                },
                            )
                        }

                        SetupWizardStep.CHOOSE_LAYOUTS -> ChooseLayoutsStepContent()

                        SetupWizardStep.CUSTOMIZE_APPEARANCE -> CustomizeAppearanceStepContent(
                            context = context,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupWizardProgressHeader(
    stepNumber: Int,
    totalSteps: Int,
    reducedMotion: Boolean,
) {
    val targetFraction = (stepNumber.toFloat() / totalSteps.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 220),
        label = "setupWizardProgress",
    )
    val colorScheme = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringRes(
                R.string.akshar__setup__step_of,
                "current" to stepNumber,
                "total" to totalSteps,
            ),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.primary,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(colorScheme.surfaceContainerHighest),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colorScheme.primary),
            )
        }
    }
}

@Composable
private fun ChooseLanguageStepContent(
    activeLanguage: AksharAppLanguage,
    showIllustration: Boolean,
    context: Context,
    onSelectLanguage: (AksharAppLanguage) -> Unit,
) {
    AksharHero(
        subtitle = stringRes(R.string.akshar__welcome__tagline),
    )

    if (showIllustration) {
        ThemedIllustration {
            AksharKeyboardIllustration(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WELCOME_ILLUSTRATION_HEIGHT_DP.dp),
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringRes(R.string.akshar__setup__language__title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringRes(R.string.akshar__setup__language__description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (option in AksharAppLanguage.entries) {
            LanguageChoiceCard(
                language = option,
                isSelected = option == activeLanguage,
                onClick = { onSelectLanguage(option) },
            )
        }
    }

    SetupFooterLinks(context = context)
}

@Composable
private fun LanguageChoiceCard(
    language: AksharAppLanguage,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(16.dp)
    val containerColor = if (isSelected) {
        colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        colorScheme.surfaceContainerLow
    }
    val borderStroke = BorderStroke(
        width = if (isSelected) 2.dp else 1.dp,
        color = if (isSelected) colorScheme.primary else colorScheme.outlineVariant,
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { selected = isSelected },
        shape = cardShape,
        color = containerColor,
        border = borderStroke,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = if (isSelected) colorScheme.primary else colorScheme.surfaceContainerHighest,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = language.badgeLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = language.nativeTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = language.nativeSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }

            if (isSelected) {
                Surface(
                    modifier = Modifier.size(28.dp),
                    shape = CircleShape,
                    color = colorScheme.primary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionStepContent(
    icon: ImageVector,
    title: String,
    description: String,
    completedBadgeText: String?,
    secondaryActionLabel: String?,
    onSecondaryAction: () -> Unit,
    secondaryActionOutlined: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme

    Spacer(modifier = Modifier.height(8.dp))

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            modifier = Modifier.size(72.dp),
            shape = CircleShape,
            color = colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(34.dp),
                )
            }
        }

        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )

        if (completedBadgeText != null) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colorScheme.secondaryContainer,
                border = BorderStroke(1.dp, colorScheme.onSecondaryContainer.copy(alpha = 0.2f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = completedBadgeText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyLarge,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(18.dp),
            )
        }

        if (secondaryActionLabel != null) {
            if (secondaryActionOutlined) {
                OutlinedButton(onClick = onSecondaryAction) {
                    Text(text = secondaryActionLabel)
                }
            } else {
                TextButton(onClick = onSecondaryAction) {
                    Text(text = secondaryActionLabel)
                }
            }
        }
    }
}

@Composable
private fun ChooseLayoutsStepContent() {
    val colorScheme = MaterialTheme.colorScheme

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            color = colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            text = stringRes(R.string.akshar__setup__choose_layouts__title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colorScheme.onSurface,
        )
    }

    Text(
        text = stringRes(R.string.akshar__setup__choose_layouts__description),
        style = MaterialTheme.typography.bodyMedium,
        color = colorScheme.onSurfaceVariant,
    )

    AksharLayoutPresetChecklist(
        modifier = Modifier.fillMaxWidth(),
        compact = false,
        showEnabledToast = false,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomizeAppearanceStepContent(
    context: Context,
) {
    val prefs by FlorisPreferenceStore
    val themeManager by context.themeManager()
    val extensionManager by context.extensionManager()
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.colorScheme

    val themeMode by prefs.theme.mode.collectAsState()
    val rawDayThemeId by prefs.theme.dayThemeId.collectAsState()
    val rawNightThemeId by prefs.theme.nightThemeId.collectAsState()
    val dayThemeId = migrateLegacyThemeId(rawDayThemeId)
    val nightThemeId = migrateLegacyThemeId(rawNightThemeId)
    val accentColor by prefs.theme.accentColor.collectAsState()
    val windowConfigByType by prefs.keyboard.windowConfig.collectAsState()
    val numberRowEnabled by prefs.keyboard.numberRow.collectAsState()

    val indexedThemeExtensions by extensionManager.themes.collectAsState()
    val activeThemeInfo by themeManager.activeThemeInfo.collectAsState()
    val stylesheets = rememberThemePreviewStylesheets(indexedThemeExtensions)
    val assetResolvers = rememberThemePreviewAssetResolvers(indexedThemeExtensions, activeThemeInfo)

    val dayEnabled = themeMode != ThemeMode.ALWAYS_NIGHT
    val nightEnabled = themeMode != ThemeMode.ALWAYS_DAY
    val isSystemDark = isSystemInDarkTheme()
    var selectNightSlot by remember(themeMode, isSystemDark) {
        mutableStateOf(
            when (themeMode) {
                ThemeMode.ALWAYS_NIGHT -> true
                ThemeMode.ALWAYS_DAY -> false
                else -> isSystemDark
            }
        )
    }
    val activeThemeId = if (selectNightSlot) nightThemeId else dayThemeId

    val themeEntries = remember(indexedThemeExtensions, selectNightSlot) {
        indexedThemeExtensions.flatMap { ext ->
            ext.themes.map { config ->
                ThemePreviewEntry(
                    id = ExtensionComponentName(ext.meta.id, config.id),
                    extensionTitle = ext.meta.title,
                    config = config,
                )
            }
        }.sortedWith(
            compareBy<ThemePreviewEntry>(
                { themeDisplaySortTier(it.config.id) },
                { if (it.config.isNightTheme == selectNightSlot) 0 else 1 },
                { it.config.label.lowercase() },
            )
        )
    }

    val (portraitType, landscapeType) = remember(configuration.smallestScreenWidthDp) {
        AksharWindowConfigHelper.formFactorPairForDevice(configuration.smallestScreenWidthDp)
    }
    var previewLandscape by remember {
        mutableStateOf(configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }
    val activeType = if (previewLandscape) landscapeType else portraitType
    val activeConfig = windowConfigByType[activeType] ?: ImeWindowConfig.Default
    val heightRange = remember(activeType, activeConfig) {
        AksharWindowConfigHelper.heightPercentRange(activeType, activeConfig)
    }
    val currentHeightPct = AksharWindowConfigHelper.readHeightPercent(windowConfigByType, activeType)
    val currentWidthPct = AksharWindowConfigHelper.readWidthPercent(windowConfigByType, activeType)
    val currentLayoutMode = AksharWindowConfigHelper.readLayoutMode(windowConfigByType, activeType)

    fun applyHeightPercent(nextPct: Int) {
        scope.launch {
            val latest = prefs.keyboard.windowConfig.get()
            val updated = AksharWindowConfigHelper.withHeightPercent(latest, activeType, nextPct)
            prefs.keyboard.windowConfig.set(updated)
        }
    }

    // Step header
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            color = colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.ColorLens,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            text = stringRes(R.string.akshar__setup__appearance__title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colorScheme.onSurface,
        )
    }

    Text(
        text = stringRes(R.string.akshar__setup__appearance__description),
        style = MaterialTheme.typography.bodyMedium,
        color = colorScheme.onSurfaceVariant,
    )

    // 1. Keyboard Theme Selector
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringRes(R.string.akshar__setup__appearance__theme_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = !selectNightSlot,
                        enabled = dayEnabled,
                        onClick = { selectNightSlot = false },
                        label = { Text(text = stringRes(R.string.akshar__setup__appearance__day_tab)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.LightMode,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = selectNightSlot,
                        enabled = nightEnabled,
                        onClick = { selectNightSlot = true },
                        label = { Text(text = stringRes(R.string.akshar__setup__appearance__night_tab)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.DarkMode,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }

            if (themeEntries.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .florisHorizontalScroll(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (entry in themeEntries) {
                        ThemePreviewCard(
                            config = entry.config,
                            stylesheet = stylesheets[entry.id],
                            dynamicAccentColor = accentColor,
                            selected = activeThemeId == entry.id,
                            onClick = {
                                scope.launch {
                                    if (selectNightSlot) {
                                        prefs.theme.nightThemeId.set(entry.id)
                                    } else {
                                        prefs.theme.dayThemeId.set(entry.id)
                                    }
                                }
                            },
                            previewHeight = 82.dp,
                            assetResolver = assetResolvers[entry.id.extensionId],
                            modifier = Modifier.width(156.dp),
                        )
                    }
                }
            }
        }
    }

    // 2. Keyboard Height Selector
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringRes(R.string.akshar__setup__appearance__height_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                if (currentHeightPct != AksharWindowConfigHelper.DEFAULT_HEIGHT_PERCENT) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                val latest = prefs.keyboard.windowConfig.get()
                                val reset = AksharWindowConfigHelper.resetHeight(latest, portraitType, landscapeType)
                                prefs.keyboard.windowConfig.set(reset)
                            }
                        },
                    ) {
                        Text(text = stringRes(R.string.akshar__setup__appearance__reset_height))
                    }
                }
            }

            KeyboardHeightPreviewCard(
                heightPercent = currentHeightPct,
                widthPercent = currentWidthPct,
                layoutMode = currentLayoutMode,
                isLandscape = previewLandscape,
                rowCount = if (numberRowEnabled) 5 else 4,
                onSelectLandscape = { previewLandscape = it },
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (rawPreset in SetupWizard.ONBOARDING_HEIGHT_PRESET_PERCENTS) {
                    val clampedPreset = rawPreset.coerceIn(heightRange.first, heightRange.last)
                    val presetLabel = when (rawPreset) {
                        85 -> stringRes(R.string.akshar__setup__appearance__height_preset_compact)
                        100 -> stringRes(R.string.akshar__setup__appearance__height_preset_default)
                        115 -> stringRes(R.string.akshar__setup__appearance__height_preset_tall)
                        else -> stringRes(R.string.akshar__setup__appearance__height_preset_extra_tall)
                    }
                    FilterChip(
                        selected = currentHeightPct == clampedPreset,
                        onClick = { applyHeightPercent(clampedPreset) },
                        label = { Text(text = "$presetLabel ($clampedPreset%)") },
                    )
                }
            }

            PercentSliderSection(
                label = stringRes(
                    if (previewLandscape) {
                        R.string.screen_orientation__landscape
                    } else {
                        R.string.screen_orientation__portrait
                    }
                ),
                percent = currentHeightPct,
                range = heightRange,
                step = AksharWindowConfigHelper.HEIGHT_STEP_PERCENT,
                onPercentChange = { nextPct -> applyHeightPercent(nextPct) },
            )
        }
    }

    SetupFooterLinks(context = context)
}

@Composable
private fun SetupWizardBottomBar(
    showBack: Boolean,
    onBack: () -> Unit,
    primaryAction: WizardPrimaryAction,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                color = colorScheme.outlineVariant.copy(alpha = 0.6f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showBack) {
                    OutlinedButton(onClick = onBack) {
                        Text(
                            text = stringRes(R.string.akshar__tour__back),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = primaryAction.onClick,
                ) {
                    Text(
                        text = primaryAction.label,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupFooterLinks(context: Context) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val privacyPolicyUrl = stringRes(R.string.florisboard__privacy_policy_url)
        TextButton(onClick = { context.launchUrl(privacyPolicyUrl) }) {
            Text(text = stringRes(R.string.setup__footer__privacy_policy))
        }
        FlorisBulletSpacer()
        val repositoryUrl = stringRes(R.string.florisboard__repo_url)
        TextButton(onClick = { context.launchUrl(repositoryUrl) }) {
            Text(text = stringRes(R.string.setup__footer__repository))
        }
    }
}

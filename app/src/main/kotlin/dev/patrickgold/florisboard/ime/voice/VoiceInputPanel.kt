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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.keyboard.KeyboardManager
import dev.patrickgold.florisboard.ime.media.KeyboardLikeButton
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPlatform
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVoice
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVoiceController
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.launch
import org.florisboard.lib.compose.florisVerticalScroll
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggButton
import org.florisboard.lib.snygg.ui.SnyggChip
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText

private const val PRIVACY_DISCLOSURE =
    "Microphone is only used while you tap Speak. Audio is processed by your device's speech service - never recorded in the background."

private const val ON_DEVICE_DISCLOSURE =
    "आवाज यही फोनमै चिनिन्छ। अडियो कतै पठाइँदैन र सुरक्षित गरिँदैन। " +
        "Recognized on this device. Audio is never uploaded or saved."

@Composable
fun VoiceInputPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val subtypeManager by context.subtypeManager()

    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()

    val controller = remember(context) { VoiceInputController(context) }
    val voiceState by controller.state.collectAsState()

    // On-device Shrota recognition (Full Edition only). Nothing is loaded until the user taps Speak.
    val shrotaSupported = ShrotaPlatform.isSupported && !BuildConfig.IS_OFFLINE_EDITION
    val shrotaController = remember(context) { ShrotaVoiceController(context, ShrotaPlatform) }
    val shrotaState by shrotaController.state.collectAsState()
    val shrotaInstalled by ShrotaVoice.installed.collectAsState()
    val nepaliProvider by prefs.voice.nepaliProvider.collectAsState()
    val activeInfo by editorInstance.activeInfoFlow.collectAsState()
    val activeSubtype by subtypeManager.activeSubtypeFlow.collectAsState()
    val permissionFlowResult by VoicePermissionActivity.permissionGrantedFlow.collectAsState()

    var selectedLanguage by remember {
        val defaultLang = if (activeSubtype.primaryLocale.language.equals("en", ignoreCase = true)) {
            VoiceLanguage.ENGLISH
        } else {
            VoiceLanguage.NEPALI
        }
        mutableStateOf(defaultLang)
    }

    // Password, PIN, OTP, and payment fields never get voice input.
    val isPasswordField = remember(activeInfo) {
        ShrotaVoice.isBlockedField(activeInfo, keyboardManager.activeState.keyVariation)
    }
    val fieldKey = remember(activeInfo) { ShrotaVoice.fieldIdentity(activeInfo) }
    val useShrota = shrotaSupported &&
        selectedLanguage == VoiceLanguage.NEPALI &&
        nepaliProvider == VoiceProvider.SHROTA_OFFLINE

    fun cancelAll() {
        controller.cancel()
        shrotaController.cancel()
    }

    fun closePanel() {
        controller.destroy()
        shrotaController.destroy()
        keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
    }

    // Stop recording at once if focus moves to another field or into a sensitive field, so
    // nothing spoken for one field can ever be committed into a different one.
    LaunchedEffect(isPasswordField, fieldKey) {
        cancelAll()
    }

    LaunchedEffect(shrotaSupported) {
        if (shrotaSupported) ShrotaVoice.refreshInstalled(context)
    }

    // Always release the recognizer, the microphone, and the model when the panel closes.
    DisposableEffect(controller, shrotaController) {
        onDispose {
            controller.destroy()
            shrotaController.destroy()
        }
    }

    val hasMicPermission = checkMicPermission(context, permissionFlowResult)

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        VoiceHeaderRow(
            onBack = { closePanel() },
            keyboardManager = keyboardManager,
        )

        SnyggColumn(
            elementName = FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .florisVerticalScroll(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isPasswordField) {
                PasswordBlockedView(
                    onBackToKeyboard = { closePanel() },
                )
            } else if (BuildConfig.IS_OFFLINE_EDITION) {
                OfflineEditionVoiceView(
                    onSwitchToSystemVoice = {
                        FlorisImeService.switchToVoiceInputMethod()
                    },
                )
            } else {
                LanguageSwitcherRow(
                    selectedLanguage = selectedLanguage,
                    onSelectLanguage = { language ->
                        if (selectedLanguage != language) {
                            cancelAll()
                            selectedLanguage = language
                        }
                    },
                )

                if (shrotaSupported && selectedLanguage == VoiceLanguage.NEPALI) {
                    ProviderSwitcherRow(
                        selectedProvider = nepaliProvider,
                        onSelectProvider = { provider ->
                            if (nepaliProvider != provider) {
                                cancelAll()
                                scope.launch { prefs.voice.nepaliProvider.set(provider) }
                            }
                        },
                    )
                }

                if (!hasMicPermission) {
                    PermissionRequiredView(
                        onGrantPermission = {
                            runCatching {
                                val intent = Intent(context, VoicePermissionActivity::class.java).addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION,
                                )
                                context.startActivity(intent)
                            }
                        },
                        onSwitchToSystemVoice = {
                            FlorisImeService.switchToVoiceInputMethod()
                        },
                    )
                } else if (useShrota && shrotaInstalled != true) {
                    ShrotaModelMissingView(
                        onManageModel = { ShrotaVoice.openModelManager(context) },
                    )
                } else if (useShrota) {
                    ActiveVoiceCaptureView(
                        selectedLanguage = selectedLanguage,
                        voiceState = shrotaState,
                        onDevice = true,
                        onStartListening = {
                            val startField = ShrotaVoice.fieldIdentity(editorInstance.activeInfo)
                            shrotaController.startListening { text ->
                                // Runs on the main thread, only for the still-active session. The
                                // field is checked again here because a result can arrive before
                                // the panel has reacted to a focus change.
                                val current = editorInstance.activeInfo
                                val sameField = ShrotaVoice.fieldIdentity(current) == startField
                                val blocked = ShrotaVoice.isBlockedField(
                                    current,
                                    keyboardManager.activeState.keyVariation,
                                )
                                if (sameField && !blocked) {
                                    runCatching { editorInstance.commitText("$text ") }
                                } else {
                                    shrotaController.cancel()
                                }
                            }
                        },
                        onStopListening = { shrotaController.stopListening() },
                        onCancel = { shrotaController.cancel() },
                        onSwitchToSystemVoice = {
                            shrotaController.cancel()
                            FlorisImeService.switchToVoiceInputMethod()
                        },
                        onManageModel = { ShrotaVoice.openModelManager(context) },
                    )
                } else {
                    val recognitionAvailable = remember(context) {
                        controller.isRecognitionAvailable(context)
                    }
                    if (!recognitionAvailable) {
                        RecognitionUnavailableView(
                            onSwitchToSystemVoice = {
                                FlorisImeService.switchToVoiceInputMethod()
                            },
                        )
                    } else {
                        ActiveVoiceCaptureView(
                            selectedLanguage = selectedLanguage,
                            voiceState = voiceState,
                            onDevice = false,
                            onStartListening = {
                                controller.startListening(selectedLanguage) { text ->
                                    runCatching {
                                        editorInstance.commitText("$text ")
                                    }
                                }
                            },
                            onStopListening = { controller.stopListening() },
                            onCancel = { controller.cancel() },
                            onSwitchToSystemVoice = {
                                controller.cancel()
                                FlorisImeService.switchToVoiceInputMethod()
                            },
                            onManageModel = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceHeaderRow(
    onBack: () -> Unit,
    keyboardManager: KeyboardManager,
) {
    SnyggRow(
        elementName = FlorisImeUi.ClipboardHeader.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.smartbarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val sizeModifier = Modifier
            .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
            .aspectRatio(1f)
        SnyggIconButton(
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
            onClick = onBack,
            modifier = sizeModifier,
        ) {
            SnyggIcon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back to keyboard",
            )
        }
        SnyggText(
            elementName = FlorisImeUi.ClipboardHeaderText.elementName,
            modifier = Modifier.weight(1f),
            text = "Voice Typing / भ्वाइस टाइपिङ",
        )
        KeyboardLikeButton(
            modifier = sizeModifier,
            inputEventDispatcher = keyboardManager.inputEventDispatcher,
            keyData = TextKeyData.DELETE,
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
        ) {
            SnyggIcon(
                imageVector = Icons.AutoMirrored.Outlined.Backspace,
                contentDescription = "Backspace",
            )
        }
    }
}

@Composable
private fun LanguageSwitcherRow(
    selectedLanguage: VoiceLanguage,
    onSelectLanguage: (VoiceLanguage) -> Unit,
) {
    SnyggRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (language in VoiceLanguage.entries) {
            val isActive = selectedLanguage == language
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to if (isActive) "active" else "inactive"),
                onClick = { onSelectLanguage(language) },
                imageVector = Icons.Default.Language,
                text = language.label,
            )
        }
    }
}

@Composable
private fun ProviderSwitcherRow(
    selectedProvider: VoiceProvider,
    onSelectProvider: (VoiceProvider) -> Unit,
) {
    SnyggRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggChip(
            elementName = FlorisImeUi.ClipboardFilterChip.elementName,
            attributes = mapOf(
                "state" to if (selectedProvider == VoiceProvider.SHROTA_OFFLINE) "active" else "inactive",
            ),
            onClick = { onSelectProvider(VoiceProvider.SHROTA_OFFLINE) },
            imageVector = Icons.Default.PhoneAndroid,
            text = "अफलाइन / On-device",
        )
        SnyggChip(
            elementName = FlorisImeUi.ClipboardFilterChip.elementName,
            attributes = mapOf(
                "state" to if (selectedProvider == VoiceProvider.SYSTEM) "active" else "inactive",
            ),
            onClick = { onSelectProvider(VoiceProvider.SYSTEM) },
            imageVector = Icons.Default.KeyboardVoice,
            text = "System voice",
        )
    }
}

@Composable
private fun ShrotaModelMissingView(
    onManageModel: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SnyggColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnyggText(
                text = "अफलाइन नेपाली भ्वाइस टाइपिङका लागि आवाज मोडल चाहिन्छ। " +
                    "Offline Nepali voice typing needs the optional voice model (about 31 MB).",
            )
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onManageModel,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(text = "मोडल थप्नुहोस् / Get voice model")
            }
            SnyggText(
                elementName = FlorisImeUi.ClipboardItemDescription.elementName,
                text = ShrotaVoice.ATTRIBUTION,
            )
        }
    }
}

@Composable
private fun PasswordBlockedView(
    onBackToKeyboard: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SnyggColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnyggIcon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
            )
            SnyggText(
                text = "Voice typing is disabled in password fields for your privacy and security.",
            )
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onBackToKeyboard,
            ) {
                SnyggText(text = "Back to Keyboard")
            }
        }
    }
}

@Composable
private fun OfflineEditionVoiceView(
    onSwitchToSystemVoice: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SnyggColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnyggIcon(
                imageVector = Icons.Default.MicOff,
                contentDescription = null,
            )
            SnyggText(
                text = "Akshar Strict Offline Edition has zero network and zero microphone permissions. " +
                    "Use your device's system voice input method instead.",
            )
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onSwitchToSystemVoice,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.KeyboardVoice,
                    contentDescription = null,
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(text = "Switch to System Voice Keyboard")
            }
        }
    }
}

@Composable
private fun PermissionRequiredView(
    onGrantPermission: () -> Unit,
    onSwitchToSystemVoice: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SnyggColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnyggText(text = PRIVACY_DISCLOSURE)
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onGrantPermission,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = null,
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(text = "Grant Microphone Permission")
            }
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to "inactive"),
                onClick = onSwitchToSystemVoice,
                imageVector = Icons.Default.KeyboardVoice,
                text = "Switch to System Voice Keyboard",
            )
        }
    }
}

@Composable
private fun RecognitionUnavailableView(
    onSwitchToSystemVoice: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SnyggColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnyggIcon(
                imageVector = Icons.Default.MicOff,
                contentDescription = null,
            )
            SnyggText(
                text = "No Android SpeechRecognizer service was found on this device.",
            )
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onSwitchToSystemVoice,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.KeyboardVoice,
                    contentDescription = null,
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(text = "Switch to System Voice Keyboard")
            }
        }
    }
}

@Composable
private fun ActiveVoiceCaptureView(
    selectedLanguage: VoiceLanguage,
    voiceState: VoiceState,
    onDevice: Boolean,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCancel: () -> Unit,
    onSwitchToSystemVoice: () -> Unit,
    onManageModel: (() -> Unit)?,
) {
    val isListening = voiceState is VoiceState.Preparing ||
        voiceState is VoiceState.Listening ||
        voiceState is VoiceState.Partial ||
        voiceState is VoiceState.Finishing

    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SnyggColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (voiceState) {
                VoiceState.Idle -> {
                    SnyggText(
                        text = if (selectedLanguage == VoiceLanguage.NEPALI) {
                            "नेपालीमा बोल्न तलको बटन थिच्नुहोस् (Tap Speak to dictate)"
                        } else {
                            "Tap Speak below to dictate in English"
                        },
                    )
                }
                VoiceState.Preparing -> {
                    SnyggText(text = "मोडल तयार हुँदैछ... (Preparing voice model...)")
                }
                VoiceState.Finishing -> {
                    SnyggText(text = "प्रशोधन हुँदैछ... (Processing...)")
                }
                VoiceState.Listening -> {
                    SnyggText(
                        text = if (selectedLanguage == VoiceLanguage.NEPALI) {
                            "सुन्दै छु... बोल्नुहोस् (Listening in ne-NP...)"
                        } else {
                            "Listening in en-US... Speak now"
                        },
                    )
                }
                is VoiceState.Partial -> {
                    SnyggText(
                        text = if (onDevice) {
                            voiceState.text
                        } else {
                            "Listening (${selectedLanguage.localeTag}): ${voiceState.text}"
                        },
                    )
                }
                is VoiceState.Error -> {
                    SnyggText(text = voiceState.message)
                }
            }
        }
    }

    if (isListening) {
        SnyggRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onStopListening,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = "Stop listening",
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(text = "रोक्नुहोस् / Stop")
            }
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to "inactive"),
                onClick = onCancel,
                imageVector = Icons.Default.Close,
                text = "रद्द गर्नुहोस् / Cancel",
            )
        }
    } else {
        SnyggRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = onStartListening,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = "Tap to speak",
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(
                    text = if (selectedLanguage == VoiceLanguage.NEPALI) {
                        "Tap to Speak / बोल्नुहोस्"
                    } else {
                        "Tap to Speak"
                    },
                )
            }
            if (voiceState is VoiceState.Error && voiceState.isNetworkError) {
                SnyggChip(
                    elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                    attributes = mapOf("state" to "inactive"),
                    onClick = onSwitchToSystemVoice,
                    imageVector = Icons.Default.KeyboardVoice,
                    text = "System Voice",
                )
            }
        }
    }

    if (!isListening && onManageModel != null) {
        SnyggChip(
            elementName = FlorisImeUi.ClipboardFilterChip.elementName,
            attributes = mapOf("state" to "inactive"),
            onClick = onManageModel,
            imageVector = Icons.Default.Download,
            text = "आवाज मोडल / Voice model",
        )
    }

    SnyggText(
        elementName = FlorisImeUi.ClipboardItemDescription.elementName,
        text = if (onDevice) "$ON_DEVICE_DISCLOSURE ${ShrotaVoice.ATTRIBUTION}" else PRIVACY_DISCLOSURE,
    )
}

private fun checkMicPermission(
    context: Context,
    @Suppress("UNUSED_PARAMETER") permissionFlowTrigger: Boolean?,
): Boolean {
    if (BuildConfig.IS_OFFLINE_EDITION) return false
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED
}

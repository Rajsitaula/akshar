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
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.keyboard.KeyboardManager
import dev.patrickgold.florisboard.ime.media.KeyboardLikeButton
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.subtypeManager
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

@Composable
fun VoiceInputPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val subtypeManager by context.subtypeManager()

    val controller = remember(context) { VoiceInputController(context) }
    val voiceState by controller.state.collectAsState()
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

    val isPasswordField = remember(activeInfo) {
        when (activeInfo.inputAttributes.variation) {
            InputAttributes.Variation.PASSWORD,
            InputAttributes.Variation.VISIBLE_PASSWORD,
            InputAttributes.Variation.WEB_PASSWORD,
            -> true
            else -> false
        }
    }

    // Immediately stop any active recording if focus moves into a password or PIN field.
    LaunchedEffect(isPasswordField) {
        if (isPasswordField) {
            controller.cancel()
        }
    }

    // Always release the SpeechRecognizer when the voice panel leaves composition.
    DisposableEffect(controller) {
        onDispose {
            controller.destroy()
        }
    }

    val hasMicPermission = checkMicPermission(context, permissionFlowResult)

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        VoiceHeaderRow(
            onBack = {
                controller.destroy()
                keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
            },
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
                    onBackToKeyboard = {
                        controller.destroy()
                        keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
                    },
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
                            controller.cancel()
                            selectedLanguage = language
                        }
                    },
                )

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
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCancel: () -> Unit,
    onSwitchToSystemVoice: () -> Unit,
) {
    val isListening = voiceState is VoiceState.Listening || voiceState is VoiceState.Partial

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
                VoiceState.Listening -> {
                    SnyggText(
                        text = if (selectedLanguage == VoiceLanguage.NEPALI) {
                            "सुन्दैछ... अब बोल्नुहोस् (Listening in ne-NP...)"
                        } else {
                            "Listening in en-US... Speak now"
                        },
                    )
                }
                is VoiceState.Partial -> {
                    SnyggText(
                        text = "Listening (${selectedLanguage.localeTag}): ${voiceState.text}",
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
                SnyggText(text = "Stop / समाप्त")
            }
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to "inactive"),
                onClick = onCancel,
                imageVector = Icons.Default.Close,
                text = "Cancel",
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

    SnyggText(
        elementName = FlorisImeUi.ClipboardItemDescription.elementName,
        text = PRIVACY_DISCLOSURE,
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

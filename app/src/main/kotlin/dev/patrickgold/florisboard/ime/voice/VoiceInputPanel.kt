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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.editor.EditorInstance
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.keyboard.KeyboardManager
import dev.patrickgold.florisboard.ime.media.KeyboardLikeButton
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPlatform
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVoice
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextProcessing
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.florisboard.lib.compose.AksharLoadingIndicator
import org.florisboard.lib.compose.DisposableLifecycleEffect
import org.florisboard.lib.compose.florisVerticalScroll
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery

/** Every control of the panel is at least this tall and wide. */
private val MinTouchTarget = 48.dp

/** Chips carry a 4 dp theme margin outside their touch area, so they ask for this much. */
private val MinChipHeight = 52.dp

private val CompactWaveformHeight = 28.dp

/** How much text in front of the cursor the punctuation stage looks at when a dictation starts. */
private const val COMPOSER_CONTEXT_CHARS = 96

/**
 * The voice typing panel. It replaces the keyboard after a tap on the microphone key and starts
 * listening at once with the engine [VoiceEngineSelector] picks for the active keyboard language.
 * There is no language or engine step in front of listening.
 *
 * Lifecycle: the panel owns one [VoicePanelSession]. Capture ends at once, and the microphone and
 * Android's recognizer are released, when the panel leaves composition, the keyboard window is
 * hidden, input finishes, the focused field or app changes, the subtype changes, the field is
 * sensitive, or the screen turns off. Nothing restarts without a new tap.
 */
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

    // Outlives recomposition, not the panel: released by the registry in onDispose below.
    val session = remember(context) { VoiceSessionRegistry.createSession(context) }
    val waveformMode = rememberVoiceWaveformMode()

    val activeState by keyboardManager.activeState.collectAsState()
    val activeInfo by editorInstance.activeInfoFlow.collectAsState()
    val activeSubtype by subtypeManager.activeSubtypeFlow.collectAsState()
    val nepaliProvider by prefs.voice.nepaliProvider.collectAsState()
    val numberStyle by prefs.voice.numberStyle.collectAsState()
    val numberInternationalDigits by prefs.voice.numberInternationalDigits.collectAsState()
    val storedConsent by prefs.voice.systemVoiceConsent.collectAsState()
    val failedLanguages by VoiceSessionRegistry.systemOnDeviceFailedLanguages.collectAsState()
    val permissionOutcome by VoicePermissionActivity.outcomeFlow.collectAsState()
    val systemState by session.system.state.collectAsState()
    val onDeviceState by session.shrota.state.collectAsState()

    var chooserOpen by remember { mutableStateOf(false) }
    var permissionChecks by remember { mutableIntStateOf(0) }
    var englishDownloadState by remember { mutableStateOf(EnglishDownloadState.IDLE) }
    var returnedFromSpeechSettings by remember { mutableStateOf(false) }
    val environment = remember(context, permissionChecks) { readVoiceEnvironment(context) }

    // Password, PIN, OTP, and payment fields never get voice input.
    val keyVariation = activeState.keyVariation
    val blockedField = remember(activeInfo, keyVariation) { ShrotaVoice.isBlockedField(activeInfo, keyVariation) }
    val keyboardLanguage = activeSubtype.primaryLocale.language
    val request = VoiceRequest(
        keyboardLanguage = keyboardLanguage,
        nepaliProvider = nepaliProvider,
        systemConsentGiven = storedConsent || session.consentAcceptedNow,
        blockedField = blockedField,
        choice = session.choice,
        systemOnDeviceFailedLanguages = failedLanguages,
        privateSession = activeState.isIncognitoMode || activeInfo.imeOptions.flagNoPersonalizedLearning,
    )
    val decision = remember(environment, request) { VoiceEngineSelector.decide(environment, request) }
    val engineOptions = remember(environment, request) { VoiceEngineSelector.engineOptions(environment, request) }
    val microphoneGranted = remember(permissionOutcome, permissionChecks) {
        VoicePermissionActivity.isGranted(context)
    }
    val permission = VoicePermissionPolicy.status(microphoneGranted, permissionOutcome?.status)
    val screen = VoicePanelModel.screen(decision, permission)

    val headerHeight = FlorisImeSizing.smartbarHeight.coerceAtLeast(MinTouchTarget)
    val panelHeight = FlorisImeSizing.imeUiHeight()
    val layout = VoicePanelModel.layout((panelHeight - headerHeight).value)

    fun closePanel() {
        session.cancel()
        keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
    }

    fun startDictation(start: VoiceDecision.Start) {
        // The field is remembered now and compared again before every commit.
        if (!session.begin(ShrotaVoice.fieldIdentity(editorInstance.activeInfo))) return
        chooserOpen = false
        val commit: (String) -> Boolean = { text ->
            commitVoiceSegment(text, session, editorInstance, keyboardManager)
        }
        when (start.engine) {
            VoiceEngine.ON_DEVICE -> {
                session.system.cancel()
                // Nepali text goes through the grammar and punctuation stage, which only appends.
                session.shrota.startDictation(
                    VoiceDictationWriter(
                        textBeforeCursor = { observedTextBeforeCursor(editorInstance) },
                        // Dictated numbers are written the way the user chose; the engine is local and keeps nothing.
                        newComposer = { before ->
                            VoiceTextProcessing.newComposer(before, numberStyle.options(numberInternationalDigits))
                        },
                        commit = commit,
                    ),
                )
            }
            VoiceEngine.SYSTEM -> {
                session.shrota.cancel()
                // Without a mode the guaranteed on-device recognizer is the only safe assumption.
                val mode = start.systemMode ?: SystemRecognizerMode.ON_DEVICE
                // Android's recognizer returns finished text with its own punctuation.
                session.system.startListening(start.language, mode) { text ->
                    if (text.isNotBlank()) commit("$text ")
                }
            }
        }
    }

    fun choose(choice: VoiceChoice, saveForNepali: Boolean) {
        chooserOpen = false
        session.choice = choice
        if (saveForNepali && choice.language == VoiceLanguage.NEPALI) {
            val system = choice.engine == VoiceEngine.SYSTEM
            val provider = if (system) VoiceProvider.SYSTEM else VoiceProvider.SHROTA_OFFLINE
            scope.launch { prefs.voice.nepaliProvider.set(provider) }
        }
        session.startRequested = true
    }

    // Always release the recognizer, the microphone, and the model when the panel closes.
    DisposableEffect(session) {
        onDispose {
            val panelStillSelected = keyboardManager.activeState.imeUiMode == ImeUiMode.VOICE
            VoiceSessionRegistry.detach(session, panelStillSelected)
        }
    }

    // The keyboard window was hidden: stop at once. Coming back re-reads the permission and
    // on-device recognizer availability, which may have changed in system settings, but never
    // starts anything without a new tap.
    DisposableLifecycleEffect(
        onResume = {
            permissionChecks++
            if (returnedFromSpeechSettings) {
                returnedFromSpeechSettings = false
                englishDownloadState = EnglishDownloadState.IDLE
                VoiceSessionRegistry.clearSystemOnDeviceFailed(VoiceLanguage.ENGLISH)
            }
        },
        onPause = { session.cancel() },
    )

    // Focus moved to another field or app, or input finished: stop at once, so nothing spoken for
    // one field can ever be committed into a different one.
    LaunchedEffect(session) {
        editorInstance.activeInfoFlow
            .map { ShrotaVoice.fieldIdentity(it) }
            .distinctUntilChanged()
            .drop(1)
            .collect { session.cancel() }
    }

    // The keyboard language changed. The engine may change with it, so listening needs a new tap.
    LaunchedEffect(session) {
        subtypeManager.activeSubtypeFlow
            .map { it.id }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                session.cancel()
                session.choice = null
                chooserOpen = false
                englishDownloadState = EnglishDownloadState.IDLE
            }
    }

    LaunchedEffect(blockedField) {
        if (blockedField) session.cancel()
    }

    // Incognito was switched on while a recognizer that may use the network was listening.
    LaunchedEffect(decision) {
        if (decision is VoiceDecision.PrivateSessionOnDeviceOnly) session.cancel()
    }

    // The screen turned off: stop, and return to the keyboard so nothing looks active on unlock.
    DisposableEffect(context, session) {
        val appContext = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                closePanel()
            }
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        onDispose {
            if (registered) runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    // One tap: start as soon as the panel is able to. The request is only ever set by a tap.
    LaunchedEffect(session.startRequested, screen, systemState, onDeviceState) {
        if (screen is VoicePanelScreen.Capture &&
            VoicePanelModel.shouldStart(session.startRequested, screen, systemState, onDeviceState)
        ) {
            startDictation(screen.start)
        }
    }

    // Android's on-device recognizer has no model for the language. Remember that and decide
    // again: the consent notice comes next unless the user already accepted it earlier. Nothing
    // starts by itself, because the next engine may send audio to a speech service: the panel
    // shows which engine a tap on Speak will use, and waits for that tap.
    LaunchedEffect(systemState) {
        val error = systemState as? VoiceState.Error ?: return@LaunchedEffect
        when (error.reason) {
            VoiceErrorReason.ON_DEVICE_LANGUAGE_UNAVAILABLE -> {
                val language = (decision as? VoiceDecision.Start)?.language ?: return@LaunchedEffect
                VoiceSessionRegistry.markSystemOnDeviceFailed(language)
                session.system.clearError()
            }
            VoiceErrorReason.PERMISSION -> permissionChecks++
            else -> Unit
        }
    }

    // Stop was pressed: go back to the keyboard once the last words are committed.
    LaunchedEffect(session.closeWhenFinished, systemState, onDeviceState) {
        if (!session.closeWhenFinished) return@LaunchedEffect
        val failed = systemState is VoiceState.Error || onDeviceState is VoiceState.Error
        when {
            failed -> session.closeWhenFinished = false
            systemState == VoiceState.Idle && onDeviceState == VoiceState.Idle -> closePanel()
        }
    }

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(panelHeight),
    ) {
        VoiceHeaderRow(
            height = headerHeight,
            keyboardManager = keyboardManager,
            showEngineChooser = engineOptions.isNotEmpty(),
            onBack = { closePanel() },
            onToggleEngineChooser = {
                // The words said so far are committed before the engine can change.
                if (!chooserOpen) session.stop()
                chooserOpen = !chooserOpen
            },
        )

        SnyggColumn(
            elementName = FlorisImeUi.ClipboardSubheader.elementName,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (chooserOpen && engineOptions.isNotEmpty()) {
                VoiceEngineChooser(
                    options = engineOptions,
                    onSelect = { option ->
                        choose(
                            choice = option.choice,
                            saveForNepali = VoiceEngineSelector.languageFor(keyboardLanguage) == VoiceLanguage.NEPALI,
                        )
                    },
                )
            } else {
                // One tap from a notice to on-device Nepali dictation, for this opening only.
                val dictateNepali = VoiceNoticeAction(
                    label = VoicePanelStrings.DICTATE_NEPALI,
                    icon = Icons.Default.Mic,
                    onClick = {
                        choose(VoiceChoice(VoiceEngine.ON_DEVICE, VoiceLanguage.NEPALI), saveForNepali = false)
                    },
                )
                when (screen) {
                    VoicePanelScreen.NoVoiceInEdition -> VoiceNotice(
                        icon = Icons.Default.MicOff,
                        message = VoicePanelStrings.NO_VOICE_IN_EDITION,
                        layout = layout,
                        primary = VoiceNoticeAction(
                            label = VoicePanelStrings.SWITCH_VOICE_KEYBOARD,
                            icon = Icons.Default.KeyboardVoice,
                            onClick = { FlorisImeService.switchToVoiceInputMethod() },
                        ),
                    )

                    VoicePanelScreen.BlockedField -> VoiceNotice(
                        icon = Icons.Default.Lock,
                        message = VoicePanelStrings.BLOCKED_FIELD,
                        layout = layout,
                        primary = VoiceNoticeAction(
                            label = VoicePanelStrings.BACK,
                            icon = null,
                            onClick = { closePanel() },
                        ),
                    )

                    is VoicePanelScreen.PermissionNeeded -> VoiceNotice(
                        icon = Icons.Default.Mic,
                        message = VoicePanelModel.permissionMessage(screen),
                        layout = layout,
                        primary = if (screen.action == VoicePermissionAction.OPEN_APP_SETTINGS) {
                            VoiceNoticeAction(
                                label = VoicePanelStrings.OPEN_APP_SETTINGS,
                                icon = Icons.Default.Settings,
                                onClick = {
                                    // Coming back from the settings page never starts the microphone.
                                    session.startRequested = false
                                    runCatching {
                                        context.startActivity(VoicePermissionActivity.appSettingsIntent(context))
                                    }
                                },
                            )
                        } else {
                            VoiceNoticeAction(
                                label = VoicePanelStrings.ALLOW_MICROPHONE,
                                icon = Icons.Default.Mic,
                                onClick = {
                                    // A grant is not a tap on the microphone: whether this panel stays
                                    // or is reopened for the same field (see VoiceSessionRegistry),
                                    // it then shows Speak and waits.
                                    session.startRequested = false
                                    val field = ShrotaVoice.fieldIdentity(editorInstance.activeInfo)
                                    VoiceSessionRegistry.armResume(field)
                                    runCatching {
                                        context.startActivity(VoicePermissionActivity.requestIntent(context))
                                    }
                                },
                            )
                        },
                    )

                    is VoicePanelScreen.SystemConsent -> VoiceNotice(
                        icon = null,
                        message = VoicePanelStrings.SYSTEM_CONSENT,
                        layout = layout,
                        primary = VoiceNoticeAction(
                            label = VoicePanelStrings.CONTINUE,
                            icon = Icons.Default.Check,
                            onClick = {
                                session.consentAcceptedNow = true
                                scope.launch { prefs.voice.systemVoiceConsent.set(true) }
                                session.startRequested = true
                            },
                        ),
                        secondary = VoiceNoticeAction(
                            label = VoicePanelStrings.CANCEL,
                            icon = null,
                            onClick = { closePanel() },
                        ),
                    )

                    is VoicePanelScreen.EnglishNotInEdition -> VoiceNotice(
                        icon = Icons.Default.MicOff,
                        message = VoicePanelStrings.ENGLISH_NOT_IN_EDITION,
                        layout = layout,
                        primary = if (screen.canDictateNepali) dictateNepali else null,
                    )

                    is VoicePanelScreen.OnDeviceEnglishUnavailable -> {
                        val canTriggerDownload = screen.canDownloadModel &&
                            VoiceInputController.isModelDownloadSupported(context) &&
                            englishDownloadState == EnglishDownloadState.IDLE
                        val message = when (englishDownloadState) {
                            EnglishDownloadState.REQUESTED -> VoicePanelStrings.DOWNLOAD_ENGLISH_REQUESTED
                            EnglishDownloadState.FAILED -> VoicePanelStrings.DOWNLOAD_ENGLISH_FAILED
                            EnglishDownloadState.IDLE ->
                                VoicePanelModel.onDeviceEnglishUnavailableMessage(screen.canDownloadModel)
                        }
                        val openSettings = VoiceNoticeAction(
                            label = VoicePanelStrings.OPEN_SPEECH_SETTINGS,
                            icon = Icons.Default.Settings,
                            onClick = {
                                session.startRequested = false
                                returnedFromSpeechSettings = true
                                VoiceInputController.openSpeechSettings(context)
                            },
                        )
                        val retryEnglish = VoiceNoticeAction(
                            label = VoicePanelStrings.RETRY,
                            icon = Icons.Default.Mic,
                            onClick = {
                                englishDownloadState = EnglishDownloadState.IDLE
                                VoiceSessionRegistry.clearSystemOnDeviceFailed(VoiceLanguage.ENGLISH)
                                session.startRequested = true
                            },
                        )
                        val primaryAction = when {
                            englishDownloadState == EnglishDownloadState.REQUESTED -> retryEnglish
                            canTriggerDownload -> VoiceNoticeAction(
                                label = VoicePanelStrings.DOWNLOAD_OFFLINE_ENGLISH,
                                icon = Icons.Default.Download,
                                onClick = {
                                    session.startRequested = false
                                    session.system.requestOnDeviceModelDownload(VoiceLanguage.ENGLISH) { ok ->
                                        englishDownloadState = if (ok) {
                                            EnglishDownloadState.REQUESTED
                                        } else {
                                            EnglishDownloadState.FAILED
                                        }
                                    }
                                },
                            )
                            else -> openSettings
                        }
                        val secondaryAction = when {
                            screen.canDictateNepali -> dictateNepali
                            primaryAction !== openSettings -> openSettings
                            else -> null
                        }
                        VoiceNotice(
                            icon = Icons.Default.MicOff,
                            message = message,
                            layout = layout,
                            primary = primaryAction,
                            secondary = secondaryAction,
                        )
                    }

                    is VoicePanelScreen.OnDeviceUnsupported -> VoiceNotice(
                        icon = Icons.Default.MicOff,
                        message = VoicePanelStrings.ON_DEVICE_UNSUPPORTED,
                        layout = layout,
                        primary = if (screen.canUseSystem) {
                            VoiceNoticeAction(
                                label = VoicePanelStrings.USE_ANDROID_SPEECH,
                                icon = Icons.Default.KeyboardVoice,
                                onClick = {
                                    // An explicit pick. It still passes the consent rule before it starts.
                                    val androidNepali = VoiceChoice(VoiceEngine.SYSTEM, VoiceLanguage.NEPALI)
                                    choose(androidNepali, saveForNepali = true)
                                },
                            )
                        } else {
                            VoiceNoticeAction(
                                label = VoicePanelStrings.SWITCH_VOICE_KEYBOARD,
                                icon = Icons.Default.KeyboardVoice,
                                onClick = { FlorisImeService.switchToVoiceInputMethod() },
                            )
                        },
                    )

                    is VoicePanelScreen.SystemUnavailable -> VoiceNotice(
                        icon = Icons.Default.MicOff,
                        message = VoicePanelStrings.SYSTEM_UNAVAILABLE,
                        layout = layout,
                        primary = if (screen.canDictateNepali) dictateNepali else null,
                    )

                    is VoicePanelScreen.PrivateSessionOnDeviceOnly -> VoiceNotice(
                        icon = Icons.Default.MicOff,
                        message = VoicePanelStrings.PRIVATE_SESSION,
                        layout = layout,
                        primary = if (screen.canDictateNepali) dictateNepali else null,
                    )

                    is VoicePanelScreen.Capture -> {
                        val onDevice = screen.start.engine == VoiceEngine.ON_DEVICE
                        VoiceCaptureView(
                            start = screen.start,
                            voiceState = if (onDevice) onDeviceState else systemState,
                            level = if (onDevice) session.shrota.level else session.system.level,
                            layout = layout,
                            waveformMode = waveformMode,
                            onStop = {
                                session.closeWhenFinished = true
                                session.stop()
                            },
                            onSpeak = { session.startRequested = true },
                        )
                    }
                }
            }
        }
    }
}

/**
 * The only place the voice panel writes into the app. Both engines deliver their finished text
 * here, and nothing is written unless all of this holds:
 * - a dictation is still active in this panel (a stopped, cancelled or released session is not),
 * - the focused field is the one the dictation was started in,
 * - the field is not a password, PIN, OTP or payment field.
 *
 * Live previews never come here: they are drawn in the panel only.
 *
 * [text] is written exactly as given, separators included. Returns false when writing was refused.
 */
private fun commitVoiceSegment(
    text: String,
    session: VoicePanelSession,
    editorInstance: EditorInstance,
    keyboardManager: KeyboardManager,
): Boolean {
    val current = editorInstance.activeInfo
    val allowed = VoicePanelModel.canCommit(
        startFieldIdentity = session.startFieldIdentity,
        currentFieldIdentity = ShrotaVoice.fieldIdentity(current),
        blockedField = ShrotaVoice.isBlockedField(current, keyboardManager.activeState.keyVariation),
    )
    if (!allowed) {
        // A result can arrive before the panel has reacted to a focus change.
        session.cancel()
        return false
    }
    if (text.isEmpty()) return true
    // A write the editor refuses (no input connection) ends the dictation's output: appending
    // later segments after a gap would produce text the speaker never said in that order.
    val written = runCatching { editorInstance.commitText(text) }.getOrDefault(false)
    if (written) session.noteWritten(text)
    return written
}

/**
 * The text in front of the cursor as the keyboard currently knows it, including what it has just
 * committed, or null when the field does not expose its text (a raw editor, or one that reports
 * no cursor position). Null means "cannot be checked", which is not the same as an empty field.
 */
private fun observedTextBeforeCursor(editorInstance: EditorInstance): String? {
    if (editorInstance.activeInfo.isRawInputEditor) return null
    val content = editorInstance.activeContent
    if (content.selection.isNotValid) return null
    return content.textBeforeSelection.takeLast(COMPOSER_CONTEXT_CHARS)
}

private enum class EnglishDownloadState {
    IDLE,
    REQUESTED,
    FAILED,
}

private fun readVoiceEnvironment(context: Context): VoiceEnvironment {
    val hasSystemVoice = BuildConfig.HAS_SYSTEM_VOICE
    val hasOnDeviceEnglishVoice = BuildConfig.HAS_ONDEVICE_ENGLISH_VOICE
    return VoiceEnvironment(
        hasOnDeviceVoice = BuildConfig.HAS_ONDEVICE_VOICE,
        hasSystemVoice = hasSystemVoice,
        onDeviceSupported = BuildConfig.HAS_ONDEVICE_VOICE && ShrotaPlatform.isSupported,
        // Strict Offline has neither system voice nor on-device English, so it never queries.
        systemOnDeviceAvailable = (hasSystemVoice || hasOnDeviceEnglishVoice) &&
            VoiceInputController.isOnDeviceRecognitionAvailable(context),
        // Offline Complete never uses Android's default/cloud-capable recognizer.
        systemDefaultAvailable = hasSystemVoice && VoiceInputController.isRecognitionAvailable(context),
        hasOnDeviceEnglishVoice = hasOnDeviceEnglishVoice,
    )
}

@Composable
private fun VoiceHeaderRow(
    height: Dp,
    keyboardManager: KeyboardManager,
    showEngineChooser: Boolean,
    onBack: () -> Unit,
    onToggleEngineChooser: () -> Unit,
) {
    SnyggRow(
        elementName = FlorisImeUi.ClipboardHeader.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VoiceHeaderButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            description = VoicePanelStrings.BACK,
            onClick = onBack,
        )
        SnyggText(
            elementName = FlorisImeUi.ClipboardHeaderText.elementName,
            modifier = Modifier.weight(1f),
            text = VoicePanelStrings.TITLE,
        )
        if (showEngineChooser) {
            VoiceHeaderButton(
                icon = Icons.Default.Tune,
                description = VoicePanelStrings.CHOOSE_ENGINE,
                onClick = onToggleEngineChooser,
            )
        }
        KeyboardLikeButton(
            modifier = Modifier.size(MinTouchTarget),
            inputEventDispatcher = keyboardManager.inputEventDispatcher,
            keyData = TextKeyData.DELETE,
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
        ) {
            SnyggIcon(
                imageVector = Icons.AutoMirrored.Outlined.Backspace,
                contentDescription = VoicePanelStrings.BACKSPACE,
            )
        }
    }
}

/** A header icon whose touch area is the full 48 dp square, including the themed margin. */
@Composable
private fun VoiceHeaderButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
        modifier = Modifier
            .size(MinTouchTarget)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        SnyggIcon(
            imageVector = icon,
            contentDescription = description,
        )
    }
}

/** The compact two-entry chooser behind the small engine icon of the header. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceEngineChooser(
    options: List<VoiceEngineOption>,
    onSelect: (VoiceEngineOption) -> Unit,
) {
    SnyggColumn(
        modifier = Modifier
            .fillMaxSize()
            .florisVerticalScroll(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        SnyggText(
            elementName = FlorisImeUi.ClipboardHistoryLockedTitle.elementName,
            text = VoicePanelStrings.CHOOSE_ENGINE,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (option in options) {
                VoiceActionButton(
                    label = VoicePanelModel.engineLabel(option, options),
                    icon = if (option.engine == VoiceEngine.ON_DEVICE) {
                        Icons.Default.PhoneAndroid
                    } else {
                        Icons.Default.KeyboardVoice
                    },
                    style = if (option.selected) VoiceActionStyle.CHIP_ACTIVE else VoiceActionStyle.CHIP,
                    selected = option.selected,
                    onClick = { onSelect(option) },
                )
            }
        }
    }
}

private class VoiceNoticeAction(
    val label: String,
    val icon: ImageVector?,
    val onClick: () -> Unit,
)

/** One short explanation with at most two buttons. Scrolls instead of clipping when space is short. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceNotice(
    icon: ImageVector?,
    message: String,
    layout: VoicePanelLayout,
    primary: VoiceNoticeAction?,
    secondary: VoiceNoticeAction? = null,
) {
    SnyggColumn(
        modifier = Modifier
            .fillMaxSize()
            .florisVerticalScroll(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        if (icon != null && layout == VoicePanelLayout.REGULAR) {
            SnyggIcon(
                modifier = Modifier.size(24.dp),
                imageVector = icon,
            )
        }
        SnyggText(
            elementName = FlorisImeUi.ClipboardHistoryLockedMessage.elementName,
            modifier = Modifier
                .widthIn(max = 480.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            text = message,
        )
        if (primary != null || secondary != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (primary != null) {
                    VoiceActionButton(
                        label = primary.label,
                        icon = primary.icon,
                        style = VoiceActionStyle.PRIMARY,
                        onClick = primary.onClick,
                    )
                }
                if (secondary != null) {
                    VoiceActionButton(
                        label = secondary.label,
                        icon = secondary.icon,
                        style = VoiceActionStyle.CHIP,
                        onClick = secondary.onClick,
                    )
                }
            }
        }
    }
}

/** The listening interface: status, level, live preview, one main button, and the small print. */
@Composable
private fun VoiceCaptureView(
    start: VoiceDecision.Start,
    voiceState: VoiceState,
    level: StateFlow<Float>,
    layout: VoicePanelLayout,
    waveformMode: VoiceWaveformMode,
    onStop: () -> Unit,
    onSpeak: () -> Unit,
) {
    val phase = VoicePanelModel.phase(voiceState)
    val listening = phase == VoiceCapturePhase.LISTENING
    val loadingPhase = phase == VoiceCapturePhase.INITIALISING || phase == VoiceCapturePhase.PROCESSING
    val statusText = VoicePanelModel.statusLabel(phase, start.engine, start.language)
    val compact = layout == VoicePanelLayout.COMPACT
    val previewChars = if (compact) VoicePanelModel.PREVIEW_CHARS_COMPACT else VoicePanelModel.PREVIEW_CHARS_REGULAR
    val preview = (voiceState as? VoiceState.Partial)?.text?.let { VoicePanelModel.previewTail(it, previewChars) }
    val accent = voiceAccentColor()

    val status: @Composable () -> Unit = {
        if (voiceState is VoiceState.Error) {
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryLockedMessage.elementName,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                text = voiceState.message,
            )
        } else {
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryLockedTitle.elementName,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                text = statusText,
            )
        }
    }
    val previewText: @Composable () -> Unit = {
        if (!preview.isNullOrEmpty()) {
            // Not a live region: a screen reader would otherwise talk over the speaker.
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryLockedMessage.elementName,
                text = preview,
            )
        }
    }
    val mainButton: @Composable () -> Unit = {
        when (phase) {
            VoiceCapturePhase.IDLE -> VoiceActionButton(
                label = VoicePanelStrings.SPEAK,
                icon = Icons.Default.Mic,
                style = VoiceActionStyle.PRIMARY,
                onClick = onSpeak,
            )
            VoiceCapturePhase.ERROR -> VoiceActionButton(
                label = VoicePanelStrings.RETRY,
                icon = Icons.Default.Mic,
                style = VoiceActionStyle.PRIMARY,
                onClick = onSpeak,
            )
            else -> VoiceActionButton(
                label = VoicePanelStrings.STOP,
                icon = Icons.Default.Stop,
                style = VoiceActionStyle.PRIMARY,
                // While the last words are processed there is nothing left to stop.
                enabled = phase != VoiceCapturePhase.PROCESSING,
                onClick = onStop,
            )
        }
    }
    val smallPrint: @Composable () -> Unit = {
        SnyggText(
            elementName = FlorisImeUi.ClipboardItemDescription.elementName,
            text = VoicePanelModel.privacyLine(start),
        )
    }

    if (compact) {
        SnyggRow(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SnyggColumn(
                modifier = Modifier
                    .weight(1f)
                    .florisVerticalScroll(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                status()
                if (loadingPhase) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(CompactWaveformHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        AksharLoadingIndicator(
                            color = accent,
                            contentDescription = statusText,
                            modifier = Modifier.size(CompactWaveformHeight),
                        )
                    }
                } else {
                    VoiceLevelIndicator(
                        level = level,
                        active = listening,
                        mode = waveformMode,
                        color = accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(CompactWaveformHeight),
                    )
                }
                previewText()
                smallPrint()
            }
            mainButton()
        }
    } else {
        SnyggColumn(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            status()
            if (loadingPhase) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AksharLoadingIndicator(
                        color = accent,
                        contentDescription = statusText,
                        modifier = Modifier.size(44.dp),
                    )
                }
            } else {
                VoiceLevelIndicator(
                    level = level,
                    active = listening,
                    mode = waveformMode,
                    color = accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 24.dp),
                )
            }
            previewText()
            mainButton()
            smallPrint()
        }
    }
}

private enum class VoiceActionStyle {
    /** The one main action of a screen, in the theme's accent color. */
    PRIMARY,

    /** A secondary action. */
    CHIP,

    /** The selected entry of the engine chooser. */
    CHIP_ACTIVE,
}

/**
 * A labelled button built from the theme elements the clipboard panel uses, so it follows every
 * keyboard theme. Its touch area is at least 48 dp tall.
 */
@Composable
private fun VoiceActionButton(
    label: String,
    icon: ImageVector?,
    style: VoiceActionStyle,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean? = null,
) {
    val primary = style == VoiceActionStyle.PRIMARY
    SnyggBox(
        elementName = if (primary) {
            FlorisImeUi.ClipboardHistoryDisabledButton.elementName
        } else {
            FlorisImeUi.ClipboardFilterChip.elementName
        },
        attributes = when (style) {
            VoiceActionStyle.PRIMARY -> emptyMap()
            VoiceActionStyle.CHIP -> mapOf("state" to "inactive")
            VoiceActionStyle.CHIP_ACTIVE -> mapOf("state" to "active")
        },
        selector = if (enabled) null else SnyggSelector.DISABLED,
        modifier = Modifier.heightIn(min = if (primary) MinTouchTarget else MinChipHeight),
        clickAndSemanticsModifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                if (selected != null) this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                SnyggIcon(
                    modifier = Modifier.size(20.dp),
                    imageVector = icon,
                )
            }
            SnyggText(text = label)
        }
    }
}

/** The theme's accent color, taken from the main button, for the waveform. */
@Composable
private fun voiceAccentColor(): Color {
    val button = rememberSnyggThemeQuery(FlorisImeUi.ClipboardHistoryDisabledButton.elementName)
    val header = rememberSnyggThemeQuery(FlorisImeUi.ClipboardHeader.elementName)
    val accent = button.background()
    return when {
        accent.isSpecified && accent.alpha > 0f -> accent
        else -> header.foreground(default = Color.Gray)
    }
}

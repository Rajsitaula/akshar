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

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.voice.VoicePermissionActivity
import dev.patrickgold.florisboard.ime.voice.VoicePermissionPolicy
import dev.patrickgold.florisboard.ime.voice.VoicePermissionStatus
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.launch
import org.florisboard.lib.compose.DisposableLifecycleEffect

/**
 * What the microphone step of the setup wizard shows and can do. The step only asks for the
 * permission: it never opens the microphone, and a grant here never starts voice typing.
 */
internal class MicrophoneSetupStep(
    val state: MicrophonePermissionState,
    /** The system no longer shows its dialog, so only its settings page can grant. */
    val permanentlyDenied: Boolean,
    /** Shows the system permission dialog. */
    val grant: () -> Unit,
    /** Remembers that the user declined, so the wizard does not come back to this step by itself. */
    val skip: () -> Unit,
    val openAppSettings: () -> Unit,
)

@Composable
internal fun rememberMicrophoneSetupStep(): MicrophoneSetupStep {
    val context = LocalContext.current
    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()

    val stored by prefs.voice.setupMicrophoneState.collectAsState()
    var systemGranted by remember { mutableStateOf(VoicePermissionActivity.isGranted(context)) }
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var rationaleBefore by rememberSaveable { mutableStateOf(false) }
    var requestedAt by rememberSaveable { mutableStateOf(0L) }

    // The permission can be changed in the system settings while the wizard is in the background.
    DisposableLifecycleEffect(
        onResume = { systemGranted = VoicePermissionActivity.isGranted(context) },
        onPause = { },
    )

    val requestMicrophone =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            systemGranted = isGranted
            permanentlyDenied = !isGranted && VoicePermissionPolicy.classifyDenial(
                rationaleBefore = rationaleBefore,
                rationaleAfter = context.shouldShowMicrophoneRationale(),
                elapsedMs = SystemClock.elapsedRealtime() - requestedAt,
            ) == VoicePermissionStatus.PERMANENTLY_DENIED
            scope.launch {
                prefs.voice.setupMicrophoneState.set(
                    if (isGranted) MicrophonePermissionState.GRANTED else MicrophonePermissionState.DENIED,
                )
            }
        }

    return MicrophoneSetupStep(
        state = SetupWizard.microphoneStepState(systemGranted = systemGranted, stored = stored),
        permanentlyDenied = permanentlyDenied,
        grant = {
            rationaleBefore = context.shouldShowMicrophoneRationale()
            requestedAt = SystemClock.elapsedRealtime()
            requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        },
        skip = {
            scope.launch { prefs.voice.setupMicrophoneState.set(MicrophonePermissionState.DENIED) }
        },
        openAppSettings = {
            runCatching { context.startActivity(VoicePermissionActivity.appSettingsIntent(context)) }
        },
    )
}

private fun Context.shouldShowMicrophoneRationale(): Boolean =
    findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ?: false

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

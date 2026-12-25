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
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Transparent trampoline activity launched from [VoiceInputPanel] to request
 * [Manifest.permission.RECORD_AUDIO] in the Offline Complete and Full Editions. An input method
 * service cannot show the system permission dialog itself.
 *
 * Publishes the answer through [outcomeFlow], tells [VoiceSessionRegistry] about it, and finishes
 * at once. It never opens the microphone.
 */
class VoicePermissionActivity : ComponentActivity() {
    companion object {
        private const val STATE_RATIONALE_BEFORE = "voice_permission_rationale_before"
        private const val STATE_REQUESTED_AT = "voice_permission_requested_at"

        private val _outcomeFlow = MutableStateFlow<VoicePermissionOutcome?>(null)

        /** The answer to the latest request made from the voice panel. Null until one finished. */
        val outcomeFlow: StateFlow<VoicePermissionOutcome?> = _outcomeFlow.asStateFlow()

        private var nextRequestId = 1

        /** Refusals in a row for which the system gave no hint whether it will ask again. */
        private var unexplainedDenials = 0

        fun isGranted(context: Context): Boolean {
            if (!BuildConfig.HAS_ONDEVICE_VOICE && !BuildConfig.HAS_SYSTEM_VOICE) return false
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        }

        /** Intent that shows the system permission dialog. Start it from the IME with this as is. */
        fun requestIntent(context: Context): Intent =
            Intent(context, VoicePermissionActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )

        /** Intent for Akshar's page in the system settings, where a permanent refusal can be undone. */
        fun appSettingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private var rationaleBefore = false
    private var requestedAt = 0L

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        val status = if (isGranted) {
            VoicePermissionStatus.GRANTED
        } else {
            val rationaleAfter = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            val classified = VoicePermissionPolicy.classifyDenial(
                rationaleBefore = rationaleBefore,
                rationaleAfter = rationaleAfter,
                elapsedMs = SystemClock.elapsedRealtime() - requestedAt,
                earlierUnexplainedDenials = unexplainedDenials,
            )
            if (VoicePermissionPolicy.isUnexplainedDenial(rationaleBefore, rationaleAfter)) unexplainedDenials++
            classified
        }
        publish(status)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!BuildConfig.HAS_ONDEVICE_VOICE && !BuildConfig.HAS_SYSTEM_VOICE) {
            publish(VoicePermissionStatus.PERMANENTLY_DENIED)
            finish()
            return
        }

        if (isGranted(this)) {
            publish(VoicePermissionStatus.GRANTED)
            finish()
            return
        }

        if (savedInstanceState == null) {
            rationaleBefore = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            requestedAt = SystemClock.elapsedRealtime()
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            // Recreated while the system dialog is open (for example by a rotation).
            rationaleBefore = savedInstanceState.getBoolean(STATE_RATIONALE_BEFORE, false)
            requestedAt = savedInstanceState.getLong(STATE_REQUESTED_AT, SystemClock.elapsedRealtime())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_RATIONALE_BEFORE, rationaleBefore)
        outState.putLong(STATE_REQUESTED_AT, requestedAt)
    }

    private fun publish(status: VoicePermissionStatus) {
        val granted = status == VoicePermissionStatus.GRANTED
        if (granted) unexplainedDenials = 0
        _outcomeFlow.value = VoicePermissionOutcome(nextRequestId++, status)
        VoiceSessionRegistry.onPermissionResult(this, granted)
    }
}

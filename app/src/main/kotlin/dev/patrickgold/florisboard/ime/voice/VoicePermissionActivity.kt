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
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Transparent trampoline activity launched from [VoiceInputPanel] to request
 * [Manifest.permission.RECORD_AUDIO] in the Full Edition.
 *
 * Publishes the result via [permissionGrantedFlow] and immediately finishes.
 */
class VoicePermissionActivity : ComponentActivity() {
    companion object {
        val permissionGrantedFlow = MutableStateFlow<Boolean?>(null)
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        permissionGrantedFlow.value = isGranted
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!BuildConfig.HAS_ONDEVICE_VOICE && !BuildConfig.HAS_SYSTEM_VOICE) {
            permissionGrantedFlow.value = false
            finish()
            return
        }

        val alreadyGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        if (alreadyGranted) {
            permissionGrantedFlow.value = true
            finish()
            return
        }

        if (savedInstanceState == null) {
            permissionGrantedFlow.value = null
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

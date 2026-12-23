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


package dev.patrickgold.florisboard.ime.voice.shrota

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.FileNotFoundException

/**
 * Lets the user install, check, and delete the optional Shrota voice model (Full Edition only).
 *
 * Akshar has no INTERNET permission, so it cannot download anything. The user downloads the
 * upstream files with their browser and imports them here through the system file picker. Every
 * file is verified against a pinned SHA-256 before it is kept.
 */
class ShrotaModelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ModelScreen()
                }
            }
        }
    }

    @Composable
    private fun ModelScreen() {
        val store = remember { ShrotaVoice.store(this) }
        var installed by remember { mutableStateOf(store.isInstalled()) }
        var pending by remember { mutableStateOf(store.pendingRoles()) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }

        fun refresh() {
            installed = store.isInstalled()
            pending = store.pendingRoles()
            ShrotaVoice.refreshInstalled(this)
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            busy = true
            message = ""
            Thread({
                val report = store.importFrom(uris.map { uri -> { openDocument(uri) } })
                runOnUiThread {
                    busy = false
                    message = describe(report)
                    refresh()
                }
            }, "shrota-model-import").start()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "अफलाइन नेपाली भ्वाइस टाइपिङ", style = MaterialTheme.typography.headlineSmall)
            Text(text = "Offline Nepali voice typing (experimental)", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "तपाईंको आवाज यही फोनमै चिनिन्छ। अडियो कतै पठाइँदैन र सुरक्षित गरिँदैन।\n" +
                    "Your speech is recognized on this device. Audio is never uploaded and never saved.",
            )
            Text(
                text = if (installed) {
                    "स्थिति: मोडल इन्स्टल भएको छ। / Status: model installed (${ShrotaModelPack.DISPLAY_NAME})."
                } else if (pending.isNotEmpty()) {
                    "स्थिति: ${pending.size}/${ShrotaModelPack.ENTRIES.size} फाइल आयात भयो। / " +
                        "Status: ${pending.size} of ${ShrotaModelPack.ENTRIES.size} files imported."
                } else {
                    "स्थिति: मोडल इन्स्टल भएको छैन। / Status: model not installed."
                },
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "The model is optional and about ${ShrotaModelPack.totalBytes / 1_000_000} MB. " +
                    "Akshar has no internet permission, so it cannot download it for you:\n" +
                    "1. Open the download page in your browser and download these files: " +
                    ShrotaModelPack.ENTRIES.joinToString { it.fileName } + ".\n" +
                    "2. Tap Import and select the downloaded files.\n" +
                    "Akshar checks each file against a fixed SHA-256 and rejects anything else.",
            )
            Button(
                onClick = { openLink(ShrotaModelPack.DOWNLOAD_PAGE_URL) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = "डाउनलोड पेज खोल्नुहोस् / Open download page")
            }
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = "फाइल आयात गर्नुहोस् / Import files")
            }
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(text = "जाँच गर्दै... / Verifying...")
            }
            if (message.isNotEmpty()) {
                Text(text = message, color = MaterialTheme.colorScheme.primary)
            }
            if (installed || pending.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        store.delete()
                        message = "मोडल हटाइयो। / Model deleted."
                        refresh()
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "मोडल हटाउनुहोस् / Delete model")
                }
            }
            Text(text = ShrotaVoice.ATTRIBUTION, style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Model: ${ShrotaModelPack.DISPLAY_NAME} by ${ShrotaModelPack.AUTHOR}, used unmodified under " +
                    "the Shrota Model License 1.0. Pack ${ShrotaModelPack.PACK_ID} v${ShrotaModelPack.PACK_VERSION}, " +
                    "upstream commit ${ShrotaModelPack.UPSTREAM_COMMIT.take(12)}.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { openLink(ShrotaModelPack.UPSTREAM_URL) }) {
                Text(text = "Shrota ASR project")
            }
            TextButton(onClick = { openLink(ShrotaModelPack.LICENSE_URL) }) {
                Text(text = "Shrota Model License")
            }
            TextButton(onClick = { finish() }) {
                Text(text = "बन्द गर्नुहोस् / Close")
            }
        }
    }

    private fun openDocument(uri: Uri) =
        contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())

    private fun describe(report: ShrotaImportReport): String = when {
        report.installed -> "मोडल इन्स्टल भयो। / Model installed and verified."
        report.accepted.isEmpty() ->
            "कुनै पनि फाइल मिलेन। / None of the selected files match the expected model files."
        else -> "थप फाइल चाहिन्छ / Still missing: " +
            report.missing.joinToString { ShrotaModelPack.entry(it).fileName }
    }

    private fun openLink(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

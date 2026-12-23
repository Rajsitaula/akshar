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

package dev.patrickgold.florisboard.voicebench

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPlatform
import java.io.ByteArrayOutputStream

/**
 * Developer-only screen that runs the production voice-typing pipeline on a known sentence and
 * shows how well it did. It exists in debug builds only (`app/src/debug`), has its own launcher
 * entry, and nothing in the keyboard or its settings leads to it.
 *
 * - The microphone opens only after a tap on Record, and is released on Stop, on Cancel, when the
 *   screen is paused and when it is closed.
 * - Results live in memory and are gone when the screen is closed with Back.
 * - Files leave the phone only through the system file picker.
 */
class VoiceBenchActivity : ComponentActivity() {
    /** Keeps the session across a configuration change. Cleared when the screen is closed. */
    private object Holder {
        var host: VoiceBenchHost? = null
    }

    private enum class Export { RESULTS, RECORDINGS }

    private var host: VoiceBenchHost? = null
    private var pendingExport: Export? = null

    private val requestMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Recording still needs its own tap: the time from that tap to the first audio is measured.
        host?.message = if (granted) {
            "Microphone permission granted. Tap Record to start."
        } else {
            "Without the microphone permission only Replay can be used."
        }
    }

    private val pickExportFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val export = pendingExport
        pendingExport = null
        val bench = host
        if (tree != null && export != null && bench != null) {
            val saf = { VoiceBenchSafWriter(contentResolver, tree) }
            when (export) {
                Export.RESULTS -> bench.exportResults(saf)
                Export.RECORDINGS -> bench.exportRecordings(saf)
            }
        }
    }

    private val pickWav = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) host?.replayFile { readLimited(uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingExport = savedInstanceState?.getString(STATE_EXPORT)?.let { name ->
            Export.entries.firstOrNull { it.name == name }
        }
        // Back closes the screen for good, so that "closed" always means "forgotten".
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    finish()
                }
            },
        )
        if (!BuildConfig.HAS_ONDEVICE_VOICE || !ShrotaPlatform.isSupported) {
            setContent { VoiceBenchTheme { VoiceBenchUnavailableScreen(BuildConfig.FLAVOR) } }
            return
        }
        val bench = Holder.host ?: VoiceBenchHost(applicationContext).also { Holder.host = it }
        host = bench
        setContent {
            VoiceBenchTheme {
                VoiceBenchScreen(
                    host = bench,
                    onRecord = ::record,
                    onExportResults = { pickFolder(Export.RESULTS) },
                    onExportRecordings = { pickFolder(Export.RECORDINGS) },
                    onPickWav = { pickWav.launch(arrayOf("audio/*", "application/octet-stream")) },
                    onClose = ::finish,
                )
            }
        }
    }

    /** The tap on Record. The permission dialog, when needed, is shown from here and nowhere else. */
    private fun record() {
        val bench = host ?: return
        val reason = bench.cannotRecordReason()
        if (reason != null) {
            bench.message = reason
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) bench.startLive() else requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun pickFolder(export: Export) {
        pendingExport = export
        pickExportFolder.launch(null)
    }

    /** Reads a picked file into memory, refusing anything far larger than five minutes of speech. */
    private fun readLimited(uri: Uri): ByteArray {
        val stream = contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("it could not be opened")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                require(out.size() <= MAX_WAV_BYTES) { "it is longer than the five minutes one dictation can last" }
            }
            out.toByteArray()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_EXPORT, pendingExport?.name)
    }

    override fun onPause() {
        // Leaving the screen for any reason releases the microphone at once.
        host?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) {
            host?.close()
            Holder.host = null
        }
        host = null
        super.onDestroy()
    }

    private companion object {
        const val STATE_EXPORT = "voice_bench_pending_export"
        const val MAX_WAV_BYTES = 12 * 1024 * 1024
    }
}

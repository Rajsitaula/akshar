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

import android.content.Context
import android.content.Intent
import dev.patrickgold.florisboard.ime.editor.FlorisEditorInfo
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** A live 16 kHz mono 16-bit microphone stream. */
interface ShrotaAudioSource : AutoCloseable {
    /** Blocks until [buffer] is filled. Returns the samples read, or a value <= 0 once stopped. */
    fun read(buffer: ShortArray): Int

    /** Stops capture so a blocked [read] returns. Safe to call from any thread. */
    fun stop()
}

/**
 * Edition-specific pieces of on-device voice typing. The Full Edition supplies ONNX Runtime and
 * the microphone; the Strict Offline Edition supplies a stub so neither exists in that build.
 */
interface ShrotaRuntime {
    val isSupported: Boolean

    fun openModel(modelFile: File, threads: Int): ShrotaAcousticModel

    fun openMicrophone(context: Context): ShrotaAudioSource
}

/** Shared entry points for the optional on-device Shrota voice model. */
object ShrotaVoice {
    const val ATTRIBUTION = "Powered by Shrota ASR \u00B7 Nikit Hamal"

    /** Upstream MIT-licensed word-boundary rules bundled with the Full Edition only. */
    const val BOUNDARY_RULES_ASSET = "voice/shrota/boundary-rules.v1.json"

    private const val MODEL_ACTIVITY = "dev.patrickgold.florisboard.ime.voice.shrota.ShrotaModelActivity"
    private const val STORE_DIR = "voice"

    private val _installed = MutableStateFlow<Boolean?>(null)

    /** Whether the model pack is installed. Null until [refreshInstalled] first runs. */
    val installed: StateFlow<Boolean?> = _installed.asStateFlow()

    @Volatile
    private var sharedStore: ShrotaModelStore? = null

    /**
     * Model files live in no-backup storage: they are large, reproducible, and never backed up.
     * One instance is shared by the whole process so imports, deletes, and loads are serialized.
     */
    fun store(context: Context): ShrotaModelStore {
        sharedStore?.let { return it }
        synchronized(this) {
            sharedStore?.let { return it }
            val created = ShrotaModelStore(File(context.applicationContext.noBackupFilesDir, STORE_DIR))
            sharedStore = created
            return created
        }
    }

    /**
     * Identifies the focused text field for the lifetime of one dictation. It deliberately leaves
     * out the selection and caps mode, which change every time an app restarts input.
     */
    fun fieldIdentity(editorInfo: FlorisEditorInfo): String = listOf(
        editorInfo.packageName,
        editorInfo.base.fieldId,
        editorInfo.base.inputType,
        editorInfo.hintText,
        editorInfo.fieldName,
        editorInfo.label,
        editorInfo.privateImeOptions,
    ).joinToString("\u0000")

    fun refreshInstalled(context: Context) {
        _installed.value = store(context).isInstalled()
    }

    /** Opens the model management screen (Full Edition only). */
    fun openModelManager(context: Context) {
        runCatching {
            context.startActivity(
                Intent().setClassName(context, MODEL_ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Voice typing is refused in password, PIN, OTP, and payment fields. This reuses the same
     * detection as the personalization privacy gate so there is one definition of "sensitive".
     */
    fun isBlockedField(editorInfo: FlorisEditorInfo, keyVariation: KeyVariation): Boolean {
        return AksharInputPolicy.isPasswordField(keyVariation, editorInfo.inputAttributes.variation) ||
            PersonalizationPrivacyGate.hasSensitiveFieldHint(
                hintText = editorInfo.hintText,
                privateImeOptions = editorInfo.privateImeOptions,
                fieldName = editorInfo.fieldName,
                label = editorInfo.label,
            )
    }
}

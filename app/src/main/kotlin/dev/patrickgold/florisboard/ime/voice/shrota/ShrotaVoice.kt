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
import dev.patrickgold.florisboard.ime.editor.FlorisEditorInfo
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import dev.patrickgold.florisboard.ime.text.key.KeyVariation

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

    /** Opens the model bundled in the APK. */
    fun openModel(context: Context, threads: Int): ShrotaAcousticModel

    fun openMicrophone(context: Context): ShrotaAudioSource
}

/** Shared helpers for on-device Shrota voice typing. */
object ShrotaVoice {
    const val ATTRIBUTION = "Powered by Shrota ASR \u00B7 Nikit Hamal"

    /** Upstream MIT-licensed word-boundary rules bundled with the Full Edition only. */
    const val BOUNDARY_RULES_ASSET = "${ShrotaModelPack.ASSET_DIR}/boundary-rules.v1.json"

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

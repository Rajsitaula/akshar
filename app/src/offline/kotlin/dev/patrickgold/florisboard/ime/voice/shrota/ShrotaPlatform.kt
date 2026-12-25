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

/**
 * Strict Offline Edition: on-device voice typing does not exist in this build. There is no
 * microphone permission, no audio capture code and no voice model. The ONNX Runtime this edition
 * links runs the transliteration model only (`ime/nlp/nepali/neural`).
 */
object ShrotaPlatform : ShrotaRuntime {
    override val isSupported: Boolean = false

    override fun openModel(context: Context, threads: Int): ShrotaAcousticModel =
        throw UnsupportedOperationException("Voice typing is not part of the Strict Offline Edition")

    override fun openMicrophone(context: Context): ShrotaAudioSource =
        throw UnsupportedOperationException("Voice typing is not part of the Strict Offline Edition")
}

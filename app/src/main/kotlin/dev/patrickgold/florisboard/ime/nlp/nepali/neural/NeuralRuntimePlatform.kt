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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import ai.onnxruntime.OrtEnvironment
import org.akshar.linguistics.neural.Seq2SeqStepRuntime

/**
 * Neural transliteration runs through ONNX Runtime, which every edition links. The Offline Complete
 * and Full Editions share the one native library and the one environment with Shrota voice typing;
 * the Strict Offline Edition links it for transliteration only. It adds no permission: there is no
 * network and no microphone code here.
 *
 * The native library is packaged for ARM devices. On any other device, and wherever the system
 * cannot load it, [open] throws, the loader answers "no runtime" and the keyboard types with its
 * rule engine ([NeuralModelLoader]).
 */
object NeuralRuntimePlatform : NeuralRuntimeProvider {
    override val isSupported: Boolean = true

    override val runtimeName: String = "ONNX Runtime"

    override fun open(files: VerifiedModelFiles, threads: Int): Seq2SeqStepRuntime {
        // The native runtime is packaged for ARM devices only. Anywhere else, or if the library
        // cannot be loaded, report "unsupported" instead of blaming the model files.
        val environment = try {
            OrtEnvironment.getEnvironment()
        } catch (e: Throwable) {
            throw UnsupportedOperationException("ONNX Runtime is not available on this device", e)
        }
        return OrtSeq2SeqRuntime(
            env = environment,
            encoderModel = files.encoder,
            decoderModel = files.decoder,
            targetVocabularySize = files.vocabulary.target.size,
            dModel = files.settings.modelWidth,
            heads = files.settings.heads,
            threads = threads,
        )
    }
}

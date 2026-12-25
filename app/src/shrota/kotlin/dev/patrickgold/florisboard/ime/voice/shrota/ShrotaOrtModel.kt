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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.FloatBuffer

/**
 * Runs Shrota's offline Conformer-CTC model (`model.int8.onnx`, input `feats [1, T, 80]`, output
 * `logp [1, T / 4, 512]`) on the CPU through ONNX Runtime. Offline Complete and Full Editions only:
 * the Strict Offline Edition is built without this class (its ONNX Runtime runs transliteration only).
 */
class ShrotaOrtModel private constructor(
    threads: Int,
    open: (OrtEnvironment, OrtSession.SessionOptions) -> OrtSession,
) : ShrotaAcousticModel {
    private companion object {
        const val INPUT_NAME = "feats"
    }

    /** Loads the model from a file (desktop benchmark). */
    constructor(modelPath: String, threads: Int) : this(threads, { env, options ->
        env.createSession(modelPath, options)
    })

    /** Loads the model from a direct buffer, such as the memory-mapped APK asset. */
    constructor(model: ByteBuffer, threads: Int) : this(threads, { env, options ->
        env.createSession(model, options)
    })

    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions()
    private val session: OrtSession

    init {
        options.setIntraOpNumThreads(threads)
        options.setInterOpNumThreads(1)
        session = open(environment, options)
    }

    override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
        val shape = longArrayOf(1, frames.toLong(), ShrotaFeatures.NUM_MELS.toLong())
        val input = FloatBuffer.wrap(features, 0, frames * ShrotaFeatures.NUM_MELS)
        OnnxTensor.createTensor(environment, input, shape).use { tensor ->
            session.run(mapOf(INPUT_NAME to tensor)).use { result ->
                val output = result.get(0) as OnnxTensor
                val outputShape = output.info.shape
                val buffer = output.floatBuffer
                val data = FloatArray(buffer.remaining())
                buffer.get(data)
                return ShrotaLogProbs(data, outputShape[1].toInt(), outputShape[2].toInt())
            }
        }
    }

    override fun close() {
        session.close()
        options.close()
    }
}

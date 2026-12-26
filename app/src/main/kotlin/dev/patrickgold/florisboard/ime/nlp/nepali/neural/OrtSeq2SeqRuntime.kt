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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.akshar.linguistics.neural.DecoderOutput
import org.akshar.linguistics.neural.DecoderState
import org.akshar.linguistics.neural.EncodedSource
import org.akshar.linguistics.neural.Seq2SeqStepRuntime
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Runs a TransliterationLM encoder and decoder pair on the CPU through ONNX Runtime, the same
 * runtime and the same process-wide [OrtEnvironment] that Shrota voice typing uses.
 *
 * This class is tensor plumbing only. Tokenisation, beam search and scoring are in the shared core
 * (`NeuralSeq2SeqModel`), so the candidates are the same on every platform. It follows the desktop
 * reference of the transliteration parity study line for line, and both published decoder layouts
 * fit it:
 *
 * - cached (`v8_compact`, `v7_ultra_tiny`): the encoder returns cross-attention keys and values
 *   `ca_k_l` and `ca_v_l` per decoder layer, and the decoder takes and returns its self-attention
 *   cache `past_k_l`, `past_v_l` and `present_k_l`, `present_v_l`;
 * - whole prefix (`v6_pro`, `v5_tiny`): the encoder returns `mem` and the decoder reads the whole
 *   target prefix on every call.
 *
 * One instance is used from one thread at a time.
 *
 * @param dModel `d` of the model's `config.json`.
 * @param heads `cfg.h` of the model's `config.json`.
 * @param threads intra-op threads of both sessions. With `1` ONNX Runtime runs the graph on the
 *   calling thread and creates no thread pool for these sessions.
 */
class OrtSeq2SeqRuntime(
    private val env: OrtEnvironment,
    encoderModel: ByteArray,
    decoderModel: ByteArray,
    override val targetVocabularySize: Int,
    private val dModel: Int,
    private val heads: Int,
    threads: Int = 1,
) : Seq2SeqStepRuntime {
    private val options = OrtSession.SessionOptions()
    private val encoder: OrtSession
    private val decoder: OrtSession
    private val layers: Int
    override val incremental: Boolean
    private val headWidth: Int = dModel / heads

    // Precomputed layer tensor names & output sets (avoid per-step String/Set allocations).
    private val caKNames: Array<String>
    private val caVNames: Array<String>
    private val pastKNames: Array<String>
    private val pastVNames: Array<String>
    private val presentKNames: Array<String>
    private val presentVNames: Array<String>
    private val wantedLogpOnly: Set<String> = setOf("logp")
    private val wantedWithState: Set<String>

    // Single-threaded reusable native direct ByteBuffers for decoder KV cache inputs.
    private val pastKScratch: Array<ByteBuffer?>
    private val pastVScratch: Array<ByteBuffer?>

    init {
        var first: OrtSession? = null
        try {
            options.setIntraOpNumThreads(threads)
            options.setInterOpNumThreads(1)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            first = env.createSession(encoderModel, options)
            decoder = env.createSession(decoderModel, options)
            encoder = first
        } catch (e: Throwable) {
            first?.close()
            options.close()
            throw e
        }
        layers = encoder.outputNames.count { it.startsWith("ca_k_") }
        incremental = layers > 0
        caKNames = Array(layers) { "ca_k_$it" }
        caVNames = Array(layers) { "ca_v_$it" }
        pastKNames = Array(layers) { "past_k_$it" }
        pastVNames = Array(layers) { "past_v_$it" }
        presentKNames = Array(layers) { "present_k_$it" }
        presentVNames = Array(layers) { "present_v_$it" }
        wantedWithState = if (incremental) {
            LinkedHashSet<String>(1 + layers * 2).apply {
                add("logp")
                for (l in 0 until layers) {
                    add(presentKNames[l])
                    add(presentVNames[l])
                }
            }
        } else {
            wantedLogpOnly
        }
        pastKScratch = arrayOfNulls(layers)
        pastVScratch = arrayOfNulls(layers)
    }

    private class Encoded(
        val ids: LongArray,
        val memory: FloatArray?,
        val crossKeys: List<FloatArray>,
        val crossValues: List<FloatArray>,
    ) : EncodedSource {
        override val sourceLength: Int get() = ids.size
        var tiledRows = 0
        var tiled: Map<String, OnnxTensor> = emptyMap()

        fun dropTiled() {
            tiled.values.forEach { it.close() }
            tiled = emptyMap()
            tiledRows = 0
        }

        override fun close() = dropTiled()
    }

    /** Self-attention cache: per layer keys and values, `rows * heads * length * headWidth` floats. */
    private class State(
        val keys: List<FloatArray>,
        val values: List<FloatArray>,
        val length: Int,
    ) : DecoderState {
        override fun close() = Unit
    }

    override fun encode(sourceIds: LongArray): EncodedSource {
        val shape = longArrayOf(1, sourceIds.size.toLong())
        OnnxTensor.createTensor(env, LongBuffer.wrap(sourceIds), shape).use { src ->
            encoder.run(mapOf("src" to src)).use { out ->
                fun floats(name: String): FloatArray {
                    val buffer = (out.get(name).get() as OnnxTensor).floatBuffer
                    return FloatArray(buffer.remaining()).also { buffer.get(it) }
                }
                return if (incremental) {
                    Encoded(sourceIds, null, List(layers) { floats(caKNames[it]) }, List(layers) { floats(caVNames[it]) })
                } else {
                    Encoded(sourceIds, floats("mem"), emptyList(), emptyList())
                }
            }
        }
    }

    private fun floatTensor(data: FloatBuffer, vararg shape: Long): OnnxTensor =
        OnnxTensor.createTensor(env, data, shape)

    private fun direct(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * FLOAT_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun scratchFloatBuffer(pool: Array<ByteBuffer?>, layer: Int, floatCount: Int): FloatBuffer {
        val neededBytes = floatCount * FLOAT_BYTES
        var bb = pool[layer]
        if (bb == null || bb.capacity() < neededBytes) {
            bb = ByteBuffer.allocateDirect(maxOf(neededBytes, MIN_SCRATCH_BYTES)).order(ByteOrder.nativeOrder())
            pool[layer] = bb
        }
        bb.clear()
        bb.limit(neededBytes)
        return bb.asFloatBuffer()
    }

    private fun repeated(one: FloatArray, rows: Int): FloatBuffer {
        val buffer = direct(one.size * rows)
        repeat(rows) { buffer.put(one) }
        buffer.rewind()
        return buffer
    }

    /** The encoder outputs repeated for [rows] hypotheses. Built once per word and row count. */
    private fun tile(e: Encoded, rows: Int): Map<String, OnnxTensor> {
        if (e.tiledRows == rows) return e.tiled
        e.dropTiled()
        val sourceLength = e.ids.size.toLong()
        val feed = LinkedHashMap<String, OnnxTensor>(2 + layers * 2)
        try {
            val src = LongBuffer.allocate(rows * e.ids.size)
            repeat(rows) { src.put(e.ids) }
            src.rewind()
            feed["src"] = OnnxTensor.createTensor(env, src, longArrayOf(rows.toLong(), sourceLength))
            if (incremental) {
                val shape = longArrayOf(rows.toLong(), heads.toLong(), sourceLength, headWidth.toLong())
                for (l in 0 until layers) {
                    feed[caKNames[l]] = floatTensor(repeated(e.crossKeys[l], rows), *shape)
                    feed[caVNames[l]] = floatTensor(repeated(e.crossValues[l], rows), *shape)
                }
            } else {
                val memory = e.memory ?: error("encoder output mem is missing")
                feed["mem"] = floatTensor(repeated(memory, rows), rows.toLong(), sourceLength, dModel.toLong())
            }
        } catch (t: Throwable) {
            feed.values.forEach { it.close() }
            throw t
        }
        e.tiled = feed
        e.tiledRows = rows
        return feed
    }

    override fun decode(
        encoded: EncodedSource,
        rows: Int,
        length: Int,
        targetIds: LongArray,
        state: DecoderState?,
        parents: IntArray?,
        wantState: Boolean,
    ): DecoderOutput {
        val e = encoded as Encoded
        val tiled = tile(e, rows)
        val feed = LinkedHashMap<String, OnnxTensor>(tiled.size + 1 + layers * 2)
        feed.putAll(tiled)
        val own = ArrayList<OnnxTensor>(1 + layers * 2)
        fun add(name: String, tensor: OnnxTensor) {
            feed[name] = tensor
            own.add(tensor)
        }
        try {
            add(
                "tgt",
                OnnxTensor.createTensor(env, LongBuffer.wrap(targetIds), longArrayOf(rows.toLong(), length.toLong())),
            )
            val past = state as State?
            val pastLength = past?.length ?: 0
            if (incremental) {
                // The first call has no cache yet: the model takes tensors of length zero.
                val stride = heads * pastLength * headWidth
                val totalFloats = rows * stride
                val pastShape = longArrayOf(rows.toLong(), heads.toLong(), pastLength.toLong(), headWidth.toLong())
                fun pastTensor(pool: Array<ByteBuffer?>, layer: Int, data: FloatArray?): OnnxTensor {
                    val buffer = scratchFloatBuffer(pool, layer, totalFloats)
                    if (data != null && stride > 0) {
                        for (row in 0 until rows) buffer.put(data, (parents?.get(row) ?: row) * stride, stride)
                    }
                    buffer.rewind()
                    return OnnxTensor.createTensor(env, buffer, pastShape)
                }
                for (l in 0 until layers) {
                    add(pastKNames[l], pastTensor(pastKScratch, l, past?.keys?.get(l)))
                    add(pastVNames[l], pastTensor(pastVScratch, l, past?.values?.get(l)))
                }
            }
            val wanted = if (incremental && wantState) wantedWithState else wantedLogpOnly
            decoder.run(feed, wanted).use { out ->
                fun floats(name: String): FloatArray {
                    val buffer = (out.get(name).get() as OnnxTensor).floatBuffer
                    return FloatArray(buffer.remaining()).also { buffer.get(it) }
                }
                val next = if (incremental && wantState) {
                    State(
                        keys = List(layers) { floats(presentKNames[it]) },
                        values = List(layers) { floats(presentVNames[it]) },
                        length = pastLength + length,
                    )
                } else {
                    null
                }
                return DecoderOutput(floats("logp"), next)
            }
        } finally {
            own.forEach { it.close() }
        }
    }

    override fun close() {
        pastKScratch.fill(null)
        pastVScratch.fill(null)
        encoder.close()
        decoder.close()
        options.close()
    }

    private companion object {
        const val FLOAT_BYTES = 4
        const val MIN_SCRATCH_BYTES = 1024
    }
}

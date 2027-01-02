// translit-parity harness: Seq2SeqStepRuntime over the ONNX Runtime Java API (ai.onnxruntime, 1.22.0).
// The same Java API ships in onnxruntime-android, so this file is the reference for the Android runtime:
// it holds tensor plumbing only. Research code, not part of the app.
package org.akshar.research.parity

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import org.akshar.linguistics.neural.DecoderOutput
import org.akshar.linguistics.neural.DecoderState
import org.akshar.linguistics.neural.EncodedSource
import org.akshar.linguistics.neural.Seq2SeqStepRuntime

/**
 * @param dModel `d` of config.json; @param heads `cfg.h` of config.json (upstream falls back to d / 32).
 */
class OrtSeq2SeqRuntime(
    private val env: OrtEnvironment,
    encoderPath: String,
    decoderPath: String,
    override val targetVocabularySize: Int,
    private val dModel: Int,
    private val heads: Int,
    threads: Int = 1,
) : Seq2SeqStepRuntime {
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val encoder: OrtSession = env.createSession(encoderPath, options)
    private val decoder: OrtSession = env.createSession(decoderPath, options)
    private val layers: Int = encoder.outputNames.count { it.startsWith("ca_k_") }
    override val incremental: Boolean = layers > 0
    private val headWidth: Int = dModel / heads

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
    private class State(val keys: List<FloatArray>, val values: List<FloatArray>, val length: Int, val rows: Int) :
        DecoderState {
        override fun close() = Unit
    }

    override fun encode(sourceIds: LongArray): EncodedSource {
        OnnxTensor.createTensor(env, LongBuffer.wrap(sourceIds), longArrayOf(1, sourceIds.size.toLong())).use { src ->
            encoder.run(mapOf("src" to src)).use { out ->
                fun floats(name: String): FloatArray {
                    val t = out.get(name).get() as OnnxTensor
                    val b = t.floatBuffer
                    return FloatArray(b.remaining()).also { b.get(it) }
                }
                return if (incremental) {
                    Encoded(sourceIds, null, List(layers) { floats("ca_k_$it") }, List(layers) { floats("ca_v_$it") })
                } else {
                    Encoded(sourceIds, floats("mem"), emptyList(), emptyList())
                }
            }
        }
    }

    private fun floatTensor(data: FloatBuffer, vararg shape: Long): OnnxTensor = OnnxTensor.createTensor(env, data, shape)

    private fun direct(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun repeated(one: FloatArray, rows: Int): FloatBuffer {
        val b = direct(one.size * rows)
        repeat(rows) { b.put(one) }
        b.rewind()
        return b
    }

    private fun tile(e: Encoded, rows: Int): Map<String, OnnxTensor> {
        if (e.tiledRows == rows) return e.tiled
        e.dropTiled()
        val s = e.ids.size.toLong()
        val m = LinkedHashMap<String, OnnxTensor>()
        val src = LongBuffer.allocate(rows * e.ids.size)
        repeat(rows) { src.put(e.ids) }
        src.rewind()
        m["src"] = OnnxTensor.createTensor(env, src, longArrayOf(rows.toLong(), s))
        if (incremental) {
            for (l in 0 until layers) {
                val shape = longArrayOf(rows.toLong(), heads.toLong(), s, headWidth.toLong())
                m["ca_k_$l"] = floatTensor(repeated(e.crossKeys[l], rows), *shape)
                m["ca_v_$l"] = floatTensor(repeated(e.crossValues[l], rows), *shape)
            }
        } else {
            m["mem"] = floatTensor(repeated(e.memory!!, rows), rows.toLong(), s, dModel.toLong())
        }
        e.tiled = m
        e.tiledRows = rows
        return m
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
        val feed = LinkedHashMap<String, OnnxTensor>(tile(e, rows))
        val own = ArrayList<OnnxTensor>()
        fun add(name: String, t: OnnxTensor) {
            feed[name] = t
            own.add(t)
        }
        add("tgt", OnnxTensor.createTensor(env, LongBuffer.wrap(targetIds), longArrayOf(rows.toLong(), length.toLong())))
        val past = state as State?
        val pastLength = past?.length ?: 0
        if (incremental) {
            val stride = heads * pastLength * headWidth
            fun pastTensor(data: FloatArray?): OnnxTensor {
                val b = direct(rows * stride)
                if (data != null) {
                    for (j in 0 until rows) b.put(data, (parents?.get(j) ?: j) * stride, stride)
                }
                b.rewind()
                return floatTensor(b, rows.toLong(), heads.toLong(), pastLength.toLong(), headWidth.toLong())
            }
            for (l in 0 until layers) {
                add("past_k_$l", pastTensor(past?.keys?.get(l)))
                add("past_v_$l", pastTensor(past?.values?.get(l)))
            }
        }
        try {
            val wanted = LinkedHashSet<String>().apply {
                add("logp")
                if (incremental && wantState) for (l in 0 until layers) { add("present_k_$l"); add("present_v_$l") }
            }
            decoder.run(feed, wanted).use { out ->
                fun floats(name: String): FloatArray {
                    val b = (out.get(name).get() as OnnxTensor).floatBuffer
                    return FloatArray(b.remaining()).also { b.get(it) }
                }
                val next = if (incremental && wantState) {
                    State(List(layers) { floats("present_k_$it") }, List(layers) { floats("present_v_$it") },
                        pastLength + length, rows)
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
        encoder.close()
        decoder.close()
        options.close()
    }
}

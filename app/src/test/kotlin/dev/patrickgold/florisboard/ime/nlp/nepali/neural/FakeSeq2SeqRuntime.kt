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

import org.akshar.linguistics.neural.DecoderOutput
import org.akshar.linguistics.neural.DecoderState
import org.akshar.linguistics.neural.EncodedSource
import org.akshar.linguistics.neural.LoadedNeuralModel
import org.akshar.linguistics.neural.Seq2SeqStepRuntime
import org.akshar.linguistics.neural.Seq2SeqVocabulary
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ln

/**
 * A model without weights for the lifecycle tests. Every typed letter has one preferred symbol
 * (probability 0.80) and after the last letter the word ends (0.90), so the best spelling of a
 * word is known in advance. It imitates the whole-prefix decoder layout.
 *
 * The switches make it misbehave on purpose: [failDecode] throws like a broken runtime, and
 * [holdDecode] makes the next decoder call wait until the test lets it go.
 */
internal class FakeSeq2SeqRuntime : Seq2SeqStepRuntime {
    @Volatile
    var closed = false

    @Volatile
    var failDecode = false

    @Volatile
    var encodeCalls = 0

    /** When set, the next decoder call announces itself on [decodeEntered] and waits for [letDecodeGo]. */
    @Volatile
    var holdDecode = false
    val decodeEntered = CountDownLatch(1)
    val letDecodeGo = CountDownLatch(1)

    override val targetVocabularySize: Int get() = TARGET.size
    override val incremental: Boolean get() = false

    private class Encoded(val letters: IntArray) : EncodedSource {
        override val sourceLength: Int get() = letters.size + 1
        override fun close() = Unit
    }

    override fun encode(sourceIds: LongArray): EncodedSource {
        check(!closed) { "runtime used after close" }
        encodeCalls++
        return Encoded(IntArray(sourceIds.size - 1) { (sourceIds[it + 1] - FIRST_ID).toInt() })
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
        check(!closed) { "runtime used after close" }
        if (holdDecode) {
            holdDecode = false
            decodeEntered.countDown()
            letDecodeGo.await(10, TimeUnit.SECONDS)
        }
        if (failDecode) throw IllegalStateException("decoder failure made for the test")
        val letters = (encoded as Encoded).letters
        val width = TARGET.size
        val out = FloatArray(rows * length * width)
        for (row in 0 until rows) {
            for (position in 0 until length) {
                val at = (row * length + position) * width
                val best = if (position >= letters.size) EOS else FIRST_ID + letters[position] % SYMBOLS.size
                val rest = ln(0.10f / (width - 3))
                for (v in 0 until width) out[at + v] = rest
                out[at + best] = ln(if (best == EOS) 0.90f else 0.80f)
                out[at + PAD] = IMPOSSIBLE
                out[at + BOS] = IMPOSSIBLE
            }
        }
        return DecoderOutput(out, null)
    }

    override fun close() {
        closed = true
    }

    fun asLoaded(): LoadedNeuralModel = LoadedNeuralModel(
        runtime = this,
        vocabulary = VOCABULARY,
        maxSourceLength = 34,
        reverseTarget = false,
        memoryBytes = 1234L,
    )

    companion object {
        private const val PAD = 0
        private const val BOS = 1
        private const val EOS = 2
        private const val FIRST_ID = 3
        private const val IMPOSSIBLE = -50f
        private val SYMBOLS = listOf("क", "ख", "ग", "घ", "म", "न", "र", "ल", "ा", "ि", "ु", "े", "ो", "स", "त", "द")
        val SOURCE: List<String> = listOf("<pad>", "<ne>", "<hi>") + ('a'..'z').map { it.toString() }
        val TARGET: List<String> = listOf("<pad>", "<bos>", "<eos>") + SYMBOLS
        val VOCABULARY = Seq2SeqVocabulary(SOURCE, TARGET)

        /** The spelling this model prefers for [roman] (lowercase letters only). */
        fun bestSpelling(roman: String): String = roman.map { SYMBOLS[(it - 'a') % SYMBOLS.size] }.joinToString("")
    }
}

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

package org.akshar.linguistics.neural

/**
 * EXPERIMENTAL. The part of a character-level encoder and decoder transliteration model that depends on
 * the inference runtime: one encoder call and one decoder call. Everything that decides candidates
 * (tokenisation, beam search, teacher-forced scoring) is written once in [NeuralSeq2SeqModel] on top of
 * this contract, so every runtime gives the same candidates.
 *
 * An implementation wraps one loaded model: ONNX Runtime sessions on Android and the desktop JVM, or a
 * native engine. It holds no linguistic logic. It is used from one thread at a time.
 *
 * Two decoder layouts exist in the published TransliterationLM files and both fit this contract:
 * - whole prefix ([incremental] is `false`): every call receives all target tokens decoded so far and
 *   returns log-probabilities for every position;
 * - cached ([incremental] is `true`): a call may continue from the [DecoderState] of the previous call
 *   and then receives only the newest token of each row.
 */
interface Seq2SeqStepRuntime {
    /** Width of one log-probability row returned by [decode]. */
    val targetVocabularySize: Int

    /** `true` when [decode] can continue from a [DecoderState]. */
    val incremental: Boolean

    /**
     * Runs the encoder for one source sequence of token ids. The caller closes the result when the word
     * is finished.
     */
    fun encode(sourceIds: LongArray): EncodedSource

    /**
     * Runs the decoder for [rows] hypotheses of the same encoded source.
     *
     * @param targetIds [rows] times [length] token ids, row after row.
     * @param state the state returned by the previous call, or `null` to decode [targetIds] from the start.
     *   Only an [incremental] runtime is given a state.
     * @param parents with a [state]: for each row, the row of the previous call it continues. `null` keeps
     *   the rows as they were.
     * @param wantState `true` when the caller will continue from this call. A runtime that is not
     *   [incremental] returns no state.
     * @return log-probabilities, [rows] times [length] times [targetVocabularySize], and the new state.
     *   The previous [state] is consumed: the runtime closes it.
     */
    fun decode(
        encoded: EncodedSource,
        rows: Int,
        length: Int,
        targetIds: LongArray,
        state: DecoderState? = null,
        parents: IntArray? = null,
        wantState: Boolean = false,
    ): DecoderOutput

    /** Releases the model. The runtime is not used afterwards. */
    fun close()
}

/** Encoder output of one source sequence, owned by the caller of [Seq2SeqStepRuntime.encode]. */
interface EncodedSource {
    /** Number of source tokens that were encoded. */
    val sourceLength: Int

    fun close()
}

/** Decoder cache between two calls of an incremental runtime. */
interface DecoderState {
    fun close()
}

/** Result of one [Seq2SeqStepRuntime.decode] call. */
class DecoderOutput(
    val logProbabilities: FloatArray,
    val state: DecoderState?,
)

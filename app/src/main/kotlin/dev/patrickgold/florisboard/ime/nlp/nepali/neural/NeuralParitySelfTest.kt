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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.akshar.linguistics.neural.LoadedNeuralModel
import org.akshar.linguistics.neural.NeuralSeq2SeqModel
import kotlin.math.abs

/** One reference answer of the parity self-test: a bundled test word and what the model gave for it. */
class NeuralParityVector(
    val id: String,
    val roman: String,
    val sourceIds: List<Long>,
    /** Log-probabilities of the first decoder step, one per output symbol. */
    val firstStep: DoubleArray,
    val beamTexts: List<String>,
    val beamScores: DoubleArray,
    /** Teacher-forced scores of [beamTexts], scored together in one decoder call. */
    val teacherForced: DoubleArray,
)

/**
 * The reference answers a debug build with neural transliteration carries for the self-test
 * (`tools/translit-parity/make_selftest_vectors.py` writes the file).
 *
 * @param encoderSha256 the encoder file the reference was computed with; the self-test refuses
 *   vectors of another model.
 * @param reference the runtime and platform that computed the reference, for the report.
 */
class NeuralParityVectors(
    val profile: String,
    val encoderSha256: String,
    val decoderSha256: String,
    val reference: String,
    val beamWidth: Int,
    val vectors: List<NeuralParityVector>,
) {
    companion object {
        const val SCHEMA = "akshar-translit-parity-selftest-v1"

        /** Reads the bundled file. Throws when it is not a self-test file of this schema. */
        fun parse(json: String): NeuralParityVectors {
            val root = Json.parseToJsonElement(json).jsonObject
            require(root.getValue("schema").jsonPrimitive.content == SCHEMA) { "not a parity self-test file" }
            val model = root.getValue("model").jsonObject
            val reference = root.getValue("reference").jsonObject
            return NeuralParityVectors(
                profile = model.text("profile"),
                encoderSha256 = model.text("encoder_sha256"),
                decoderSha256 = model.text("decoder_sha256"),
                reference = reference.text("runtime") + ", " + reference.text("platform"),
                beamWidth = root.getValue("decoding").jsonObject.getValue("beam").jsonPrimitive.int,
                vectors = root.getValue("vectors").jsonArray.map { vector(it.jsonObject) },
            )
        }

        private fun vector(v: JsonObject): NeuralParityVector {
            val beam = v.getValue("beam").jsonArray.map { it.jsonArray }
            return NeuralParityVector(
                id = v.text("id"),
                roman = v.text("roman"),
                sourceIds = v.getValue("sourceIds").jsonArray.map { it.jsonPrimitive.long },
                firstStep = v.numbers("firstStepLogp"),
                beamTexts = beam.map { it[0].jsonPrimitive.content },
                beamScores = DoubleArray(beam.size) { beam[it][1].jsonPrimitive.double },
                teacherForced = v.numbers("teacherForced"),
            )
        }

        private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

        private fun JsonObject.numbers(name: String): DoubleArray =
            getValue(name).jsonArray.let { values -> DoubleArray(values.size) { values[it].jsonPrimitive.double } }
    }
}

enum class NeuralParityVerdict {
    /** Every candidate list is the reference's and every number agrees to the rounding of the file. */
    IDENTICAL,

    /** Not identical, and inside the limits accepted for another processor or runtime build. */
    WITHIN_LIMITS,

    /** Outside the limits: the candidates of this device are not those of the reference. */
    FAILED,

    /** The test did not run: no vectors in this build, no model, or vectors of another model. */
    NOT_RUN,
}

/**
 * What the self-test found. Counts and differences only; the only words involved are the bundled
 * test words, and of those only the ids are reported.
 *
 * @param maxScoreDifference largest difference of a beam score or teacher-forced score, over the
 *   words whose candidate list is the reference's.
 * @param differingIds ids of the vectors whose candidate list differs (the first few).
 */
data class NeuralParityResult(
    val verdict: NeuralParityVerdict,
    val detail: String = "",
    val reference: String = "",
    val cases: Int = 0,
    val sourceIdMismatches: Int = 0,
    val sameFirstCandidate: Int = 0,
    val sameCandidateList: Int = 0,
    val maxFirstStepDifference: Double = 0.0,
    val maxScoreDifference: Double = 0.0,
    val differingIds: List<String> = emptyList(),
    val millis: Double = 0.0,
) {
    companion object {
        fun notRun(detail: String) = NeuralParityResult(NeuralParityVerdict.NOT_RUN, detail)
    }
}

/**
 * The parity self-test of neural transliteration: runs the loaded model over bundled test words and
 * compares its answers with reference answers computed by the unmodified upstream implementation.
 * It answers one question on a device: does this processor, with this build of the runtime, give
 * the candidates the model was measured with?
 *
 * Compared per word: the token ids of the typed letters, the first decoder step, the beam
 * candidates and their scores, and the teacher-forced scores of those candidates. The quantised
 * model computes with integer kernels that differ between processors and runtime builds, so a
 * difference is not by itself an error; the limits below are those of the parity study.
 *
 * Plain JVM: the same code runs in the unit tests and in the desktop check
 * (`tools/translit-parity`).
 */
object NeuralParitySelfTest {
    /** Where a debug build with neural transliteration carries the reference answers. */
    const val ASSET_PATH = "ime/translit-selftest/parity.v1.json"

    /** The reference file rounds to six decimals; "identical" allows that and float noise. */
    const val IDENTICAL_TOLERANCE = 1e-5

    /** Accepted on another processor or runtime build: share of words with the same first candidate. */
    const val MIN_SAME_FIRST_CANDIDATE = 0.99

    /** Accepted on another processor or runtime build: share of words with the same candidate list. */
    const val MIN_SAME_CANDIDATE_LIST = 0.95

    /** Accepted on another processor or runtime build: largest difference of a log-probability. */
    const val MAX_SCORE_DIFFERENCE = 0.3

    private const val DIFFERING_IDS_KEPT = 8
    private const val NANOS_PER_MILLI = 1e6
    private const val BOS = 1L

    /**
     * Runs every vector through [loaded]. The caller owns the model and closes it.
     *
     * @param encoderSha256 SHA-256 of the encoder file [loaded] was opened from.
     * @param decoderSha256 SHA-256 of its decoder file.
     */
    fun run(
        vectors: NeuralParityVectors,
        loaded: LoadedNeuralModel,
        encoderSha256: String,
        decoderSha256: String,
        nanoTime: () -> Long = System::nanoTime,
    ): NeuralParityResult {
        if (vectors.encoderSha256 != encoderSha256 || vectors.decoderSha256 != decoderSha256) {
            return NeuralParityResult.notRun("the bundled vectors are for other model files (${vectors.profile})")
        }
        if (vectors.vectors.isEmpty()) return NeuralParityResult.notRun("the bundled vectors are empty")
        val started = nanoTime()
        val runtime = loaded.runtime
        val model = NeuralSeq2SeqModel(runtime, loaded.vocabulary, loaded.maxSourceLength, loaded.reverseTarget)
        var sourceIdMismatches = 0
        var sameFirst = 0
        var sameList = 0
        var firstStepMax = 0.0
        var scoreMax = 0.0
        val differing = ArrayList<String>()
        for (vector in vectors.vectors) {
            // Each word is scored as the reference scored it: nothing remembered from the word before.
            model.clearScores()
            val ids = model.sourceIds(vector.roman)
            if (ids.toList() != vector.sourceIds) {
                sourceIdMismatches++
                continue
            }
            val encoded = runtime.encode(ids)
            try {
                val got = runtime.decode(encoded, 1, 1, longArrayOf(BOS)).logProbabilities
                firstStepMax = maxOf(firstStepMax, largestDifference(vector.firstStep) { got[it].toDouble() })
            } finally {
                encoded.close()
            }
            val word = model.open(vector.roman)
            try {
                val beam = word.beam(vectors.beamWidth)
                val texts = beam.map { it.text }
                if (texts.firstOrNull() == vector.beamTexts.firstOrNull()) sameFirst++
                if (texts != vector.beamTexts) {
                    if (differing.size < DIFFERING_IDS_KEPT) differing.add(vector.id)
                    continue
                }
                sameList++
                scoreMax = maxOf(scoreMax, largestDifference(vector.beamScores) { beam[it].logProbability })
                val scored = word.score(vector.beamTexts)
                scoreMax = maxOf(scoreMax, largestDifference(vector.teacherForced) { scored[it] })
            } finally {
                word.close()
            }
        }
        val cases = vectors.vectors.size
        return NeuralParityResult(
            verdict = verdict(cases, sourceIdMismatches, sameFirst, sameList, firstStepMax, scoreMax),
            reference = vectors.reference,
            cases = cases,
            sourceIdMismatches = sourceIdMismatches,
            sameFirstCandidate = sameFirst,
            sameCandidateList = sameList,
            maxFirstStepDifference = firstStepMax,
            maxScoreDifference = scoreMax,
            differingIds = differing,
            millis = (nanoTime() - started) / NANOS_PER_MILLI,
        )
    }

    /** The verdict for the given counts. Token ids are integer logic: one mismatch fails the test. */
    fun verdict(
        cases: Int,
        sourceIdMismatches: Int,
        sameFirst: Int,
        sameList: Int,
        firstStepMax: Double,
        scoreMax: Double,
    ): NeuralParityVerdict {
        val largest = maxOf(firstStepMax, scoreMax)
        return when {
            cases == 0 -> NeuralParityVerdict.NOT_RUN
            sourceIdMismatches > 0 -> NeuralParityVerdict.FAILED
            sameList == cases && largest <= IDENTICAL_TOLERANCE -> NeuralParityVerdict.IDENTICAL
            sameFirst >= MIN_SAME_FIRST_CANDIDATE * cases &&
                sameList >= MIN_SAME_CANDIDATE_LIST * cases &&
                largest <= MAX_SCORE_DIFFERENCE -> NeuralParityVerdict.WITHIN_LIMITS
            else -> NeuralParityVerdict.FAILED
        }
    }

    /** The result as the lines of the device report. */
    fun format(result: NeuralParityResult): String = buildString {
        append("parity self-test: ")
        when (result.verdict) {
            NeuralParityVerdict.IDENTICAL -> append("identical to the reference")
            NeuralParityVerdict.WITHIN_LIMITS -> append("within the accepted limits, not identical")
            NeuralParityVerdict.FAILED -> append("FAILED")
            NeuralParityVerdict.NOT_RUN -> append("not run")
        }
        if (result.detail.isNotEmpty()) append(" (").append(result.detail).append(')')
        if (result.cases == 0) return@buildString
        append('\n')
        append("  reference: ").append(result.reference).append('\n')
        append("  words ").append(result.cases)
        append(", token ids differ ").append(result.sourceIdMismatches)
        append(", same first candidate ").append(result.sameFirstCandidate)
        append(", same candidate list ").append(result.sameCandidateList).append('\n')
        append("  largest difference: first decoder step ").append(scientific(result.maxFirstStepDifference))
        append(", candidate scores ").append(scientific(result.maxScoreDifference)).append('\n')
        append("  limits: first candidate ").append(percent(MIN_SAME_FIRST_CANDIDATE))
        append(", candidate list ").append(percent(MIN_SAME_CANDIDATE_LIST))
        append(", difference ").append(MAX_SCORE_DIFFERENCE)
        append("; identical: every list, no difference above ").append(scientific(IDENTICAL_TOLERANCE))
        append('\n')
        append("  took ").append(Math.round(result.millis)).append(" ms")
        if (result.differingIds.isNotEmpty()) {
            append("; lists differ at ").append(result.differingIds.joinToString(" "))
        }
    }

    private inline fun largestDifference(wanted: DoubleArray, got: (Int) -> Double): Double {
        var largest = 0.0
        for (i in wanted.indices) largest = maxOf(largest, abs(wanted[i] - got(i)))
        return largest
    }

    private fun percent(share: Double): String = Math.round(share * 100).toString() + " %"

    /** A small number as `1.2e-7`, without the platform's locale. */
    private fun scientific(value: Double): String {
        if (value == 0.0) return "0"
        var exponent = 0
        var mantissa = value
        while (mantissa < 1.0 && exponent > -30) {
            mantissa *= 10.0
            exponent--
        }
        while (mantissa >= 10.0) {
            mantissa /= 10.0
            exponent++
        }
        val tenths = Math.round(mantissa * 10.0)
        if (tenths == 100L) return "1.0e" + (exponent + 1)
        return (tenths / 10).toString() + "." + (tenths % 10) + "e" + exponent
    }
}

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

import dev.patrickgold.florisboard.ime.nlp.nepali.neural.TransliterationModelPack.Role
import org.akshar.linguistics.neural.NeuralSeq2SeqModel
import org.akshar.linguistics.neural.Seq2SeqVocabulary
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The parity self-test: its verdicts, with a model without weights standing in for the bundled one,
 * and the reference answers that are committed for the debug build with neural transliteration.
 */
class NeuralParitySelfTestTest {
    private val encoderSha = "e".repeat(64)
    private val decoderSha = "d".repeat(64)

    /** Forty distinct words of three letters, as many as the bundled file has. */
    private val words = List(40) { i ->
        "" + ('a' + i % 26) + ('a' + (i * 7 + 3) % 26) + ('a' + (i * 11 + 5) % 26)
    }

    /** What the stand-in model answers for [words]: the reference of these tests. */
    private fun reference(): List<NeuralParityVector> {
        val runtime = FakeSeq2SeqRuntime()
        val model = NeuralSeq2SeqModel(runtime, FakeSeq2SeqRuntime.VOCABULARY, 34)
        return words.mapIndexed { index, roman ->
            model.clearScores()
            val ids = model.sourceIds(roman)
            val encoded = runtime.encode(ids)
            val first = runtime.decode(encoded, 1, 1, longArrayOf(1)).logProbabilities
            val word = model.open(roman)
            val beam = word.beam(5)
            val texts = beam.map { it.text }
            NeuralParityVector(
                id = "t%02d".format(index + 1),
                roman = roman,
                sourceIds = ids.toList(),
                firstStep = DoubleArray(first.size) { first[it].toDouble() },
                beamTexts = texts,
                beamScores = DoubleArray(beam.size) { beam[it].logProbability },
                teacherForced = word.score(texts),
            )
        }
    }

    private fun NeuralParityVector.with(
        sourceIds: List<Long> = this.sourceIds,
        firstStep: DoubleArray = this.firstStep,
        beamTexts: List<String> = this.beamTexts,
        beamScores: DoubleArray = this.beamScores,
    ) = NeuralParityVector(id, roman, sourceIds, firstStep, beamTexts, beamScores, teacherForced)

    private fun DoubleArray.shifted(index: Int, by: Double): DoubleArray = copyOf().also { it[index] += by }

    private fun List<String>.swapped(a: Int, b: Int): List<String> =
        toMutableList().also { val kept = it[a]; it[a] = it[b]; it[b] = kept }

    /** The reference with the vectors at [indices] changed by [change]. */
    private fun referenceWith(
        vararg indices: Int,
        change: (NeuralParityVector) -> NeuralParityVector,
    ): List<NeuralParityVector> = reference().mapIndexed { i, v -> if (i in indices) change(v) else v }

    private fun vectors(
        list: List<NeuralParityVector>,
        encoder: String = encoderSha,
    ) = NeuralParityVectors("stand-in", encoder, decoderSha, "stand-in runtime, this machine", 5, list)

    private fun run(
        list: List<NeuralParityVector>,
        runtime: FakeSeq2SeqRuntime = FakeSeq2SeqRuntime(),
    ): NeuralParityResult = NeuralParitySelfTest.run(vectors(list), runtime.asLoaded(), encoderSha, decoderSha)

    @Test
    fun `the same model gives the reference and the verdict is identical`() {
        val runtime = FakeSeq2SeqRuntime()
        val result = run(reference(), runtime)
        assertEquals(NeuralParityVerdict.IDENTICAL, result.verdict)
        assertEquals(40, result.cases)
        assertEquals(40, result.sameFirstCandidate)
        assertEquals(40, result.sameCandidateList)
        assertEquals(0, result.sourceIdMismatches)
        assertEquals(0.0, result.maxFirstStepDifference)
        assertEquals(0.0, result.maxScoreDifference)
        assertEquals(emptyList(), result.differingIds)
        assertEquals("stand-in runtime, this machine", result.reference)
        assertFalse(runtime.closed, "the caller owns the model and closes it")
    }

    @Test
    fun `numbers that differ a little are within the limits and not identical`() {
        val result = run(referenceWith(3) { it.with(beamScores = it.beamScores.shifted(0, 0.01)) })
        assertEquals(NeuralParityVerdict.WITHIN_LIMITS, result.verdict)
        assertEquals(40, result.sameCandidateList)
        assertTrue(result.maxScoreDifference in 0.0099..0.0101, "${result.maxScoreDifference}")
    }

    @Test
    fun `a score beyond the limit fails`() {
        val result = run(referenceWith(3) { it.with(beamScores = it.beamScores.shifted(1, -0.5)) })
        assertEquals(NeuralParityVerdict.FAILED, result.verdict)
    }

    @Test
    fun `a first decoder step beyond the limit fails`() {
        val result = run(referenceWith(0) { it.with(firstStep = it.firstStep.shifted(5, 0.4)) })
        assertEquals(NeuralParityVerdict.FAILED, result.verdict)
        assertTrue(result.maxFirstStepDifference > 0.39)
        assertEquals(40, result.sameCandidateList)
    }

    @Test
    fun `one list of forty in another order is within the limits and is named`() {
        val result = run(referenceWith(7) { it.with(beamTexts = it.beamTexts.swapped(1, 2)) })
        assertEquals(NeuralParityVerdict.WITHIN_LIMITS, result.verdict)
        assertEquals(39, result.sameCandidateList)
        assertEquals(40, result.sameFirstCandidate)
        assertEquals(listOf("t08"), result.differingIds)
    }

    @Test
    fun `three lists of forty in another order fail`() {
        val result = run(referenceWith(0, 1, 2) { it.with(beamTexts = it.beamTexts.swapped(1, 2)) })
        assertEquals(NeuralParityVerdict.FAILED, result.verdict)
        assertEquals(37, result.sameCandidateList)
    }

    @Test
    fun `one other first candidate of forty fails`() {
        val result = run(referenceWith(0) { it.with(beamTexts = it.beamTexts.swapped(0, 1)) })
        assertEquals(NeuralParityVerdict.FAILED, result.verdict)
        assertEquals(39, result.sameFirstCandidate)
    }

    @Test
    fun `other token ids fail whatever else agrees`() {
        val result = run(referenceWith(0) { it.with(sourceIds = it.sourceIds + 4L) })
        assertEquals(NeuralParityVerdict.FAILED, result.verdict)
        assertEquals(1, result.sourceIdMismatches)
    }

    @Test
    fun `answers of other model files are not compared and the model is not run`() {
        val runtime = FakeSeq2SeqRuntime()
        val other = vectors(reference(), encoder = "0".repeat(64))
        val result = NeuralParitySelfTest.run(other, runtime.asLoaded(), encoderSha, decoderSha)
        assertEquals(NeuralParityVerdict.NOT_RUN, result.verdict)
        assertEquals(0, runtime.encodeCalls)
        assertEquals(NeuralParityVerdict.NOT_RUN, run(emptyList()).verdict)
    }

    @Test
    fun `the verdict follows the limits of the parity study`() {
        fun verdict(first: Int, list: Int, difference: Double, ids: Int = 0, cases: Int = 200) =
            NeuralParitySelfTest.verdict(cases, ids, first, list, difference, difference)
        assertEquals(NeuralParityVerdict.IDENTICAL, verdict(200, 200, 5e-7))
        assertEquals(NeuralParityVerdict.WITHIN_LIMITS, verdict(200, 200, 2e-5))
        assertEquals(NeuralParityVerdict.WITHIN_LIMITS, verdict(198, 190, 0.3))
        assertEquals(NeuralParityVerdict.FAILED, verdict(197, 190, 0.3))
        assertEquals(NeuralParityVerdict.FAILED, verdict(198, 189, 0.3))
        assertEquals(NeuralParityVerdict.FAILED, verdict(198, 190, 0.31))
        assertEquals(NeuralParityVerdict.FAILED, verdict(200, 200, 0.0, ids = 1))
        assertEquals(NeuralParityVerdict.NOT_RUN, verdict(0, 0, 0.0, cases = 0))
    }

    @Test
    fun `the report lines hold counts and ids and none of the test words`() {
        val reference = reference()
        val changed = referenceWith(7) { it.with(beamTexts = it.beamTexts.swapped(1, 2)) }
        val text = NeuralParitySelfTest.format(run(changed))
        assertTrue(text.startsWith("parity self-test: within the accepted limits, not identical\n"), text)
        assertTrue("words 40, token ids differ 0, same first candidate 40, same candidate list 39" in text, text)
        assertTrue("lists differ at t08" in text, text)
        assertTrue("reference: stand-in runtime, this machine" in text, text)
        for (vector in reference) {
            assertFalse(vector.beamTexts.first() in text, "a candidate is in the report: ${vector.id}")
        }
        assertEquals(
            "parity self-test: not run (this build carries no reference answers)",
            NeuralParitySelfTest.format(NeuralParityResult.notRun("this build carries no reference answers")),
        )
        val identical = NeuralParitySelfTest.format(run(reference))
        assertTrue(identical.startsWith("parity self-test: identical to the reference\n"), identical)
    }

    @Test
    fun `the device report ends with the self-test or says that it did not run`() {
        val facts = NeuralDeviceFacts(
            appPackage = "org.example", appVersion = "1", build = "test", device = "desk", android = "none",
            abis = "arm64-v8a", cores = 4, totalRamBytes = 1L shl 32, lowRamDevice = false,
            nativeHeapBytes = 1L shl 20, javaHeapUsedBytes = 1L shl 20, processPssBytes = 1L shl 20,
        )
        val config = NeuralControllerConfig()
        val without = NeuralDeviceReport.format(facts, null, config, "runtime")
        assertTrue(without.endsWith("\nparity self-test: not run in this process"), without)
        val with = NeuralDeviceReport.format(facts, null, config, "runtime", parity = run(reference()))
        assertTrue("\nparity self-test: identical to the reference\n" in with, with)
    }

    @Test
    fun `a file of another schema is refused`() {
        assertFailsWith<IllegalArgumentException> {
            NeuralParityVectors.parse("""{"schema":"something-else","model":{},"reference":{},"vectors":[]}""")
        }
    }

    @Test
    fun `the committed reference answers belong to the bundled model and fit its vocabulary`() {
        val root = repoRoot()
        val file = File(root, "app/src/neuralSelfTest/assets/${NeuralParitySelfTest.ASSET_PATH}")
        val vectors = NeuralParityVectors.parse(file.readText(Charsets.UTF_8))
        assertEquals(TransliterationModelPack.PROFILE, vectors.profile)
        assertEquals(TransliterationModelPack.entry(Role.ENCODER).sha256, vectors.encoderSha256)
        assertEquals(TransliterationModelPack.entry(Role.DECODER).sha256, vectors.decoderSha256)
        assertEquals(NeuralControllerConfig().beamWidth, vectors.beamWidth)
        assertEquals(40, vectors.vectors.size)
        assertEquals(40, vectors.vectors.map { it.roman }.toSet().size)
        assertTrue("1.22.0" in vectors.reference, vectors.reference)

        val model = File(root, "app/src/neuralModel/assets/${TransliterationModelPack.ASSET_DIR}")
        val vocabulary = Seq2SeqVocabulary.parse(File(model, "vocab.json").readText(Charsets.UTF_8))
        val settings = NeuralModelSettings.parse(File(model, "config.json").readText(Charsets.UTF_8))
        // Token ids are computed without the runtime: any runtime serves to build the tokeniser.
        val tokeniser = NeuralSeq2SeqModel(
            FakeSeq2SeqRuntime(), vocabulary, settings.maxSourceLength, settings.reverseTarget,
        )
        for (vector in vectors.vectors) {
            assertEquals(vector.sourceIds, tokeniser.sourceIds(vector.roman).toList(), vector.id)
            assertEquals(vocabulary.target.size, vector.firstStep.size, vector.id)
            assertEquals(vectors.beamWidth, vector.beamTexts.size, vector.id)
            assertEquals(vector.beamTexts.size, vector.beamScores.size, vector.id)
            assertEquals(vector.beamTexts.size, vector.teacherForced.size, vector.id)
            for (text in vector.beamTexts) {
                val known = text.all { it.toString() in vocabulary.target || it.isSurrogate() }
                assertTrue(known, "${vector.id}: $text")
            }
        }
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "docs/ASSET_PROVENANCE.json").isFile) dir = dir.parentFile
        return checkNotNull(dir) { "repository root not found" }
    }
}

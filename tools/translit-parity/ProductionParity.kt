// Parity and desktop timing check of the app's own neural transliteration path.
//
// It loads a model the way the keyboard does (NeuralModelFiles.lookUp with the pinned sizes and
// SHA-256 values, then NeuralRuntimePlatform.open, which builds the production OrtSeq2SeqRuntime) and
// decodes with the shared core (NeuralSeq2SeqModel). The answers are compared field by field with a
// reference file written by the unmodified upstream JavaScript class (transliteration parity study,
// harness/node/model_only.mjs): source ids, the first decoder step, beam candidates and their scores,
// and teacher-forced scores in the decoder batches the reference recorded.
//
// This is not part of the Gradle build: the Android ONNX Runtime artifact has no desktop native
// library, so the check is compiled by hand against the desktop ONNX Runtime jar of the same version.
// See README.md in this folder.
//
// usage: ProductionParity <model dir> <reference vectors.jsonl | inputs.txt> <out dir>
//                         [--threads N] [--unpinned] [--label TEXT]
//   --unpinned  read another profile's files without the pinned checksums (timing of profiles that are
//               not bundled); the production loader is skipped, the production runtime class is not.
//   A reference that is a plain text file (one romanized word per line) gives timings only.
//
// usage: ProductionParity <model dir> --selftest <parity.v1.json> [--threads N]
//   runs the self-test of the developer tools (NeuralParitySelfTest, the code the device runs) over
//   the reference answers a neural debug build carries, and prints the lines of the device report.
package org.akshar.tools.translitparity

import ai.onnxruntime.OrtEnvironment
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralModelFiles
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralModelLookup
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralModelSettings
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralParitySelfTest
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralParityVectors
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralParityVerdict
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralRuntimePlatform
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.OrtSeq2SeqRuntime
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.VerifiedModelFiles
import java.io.File
import kotlin.math.abs
import kotlin.system.exitProcess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.akshar.linguistics.neural.LoadedNeuralModel
import org.akshar.linguistics.neural.NeuralSeq2SeqModel
import org.akshar.linguistics.neural.Seq2SeqStepRuntime
import org.akshar.linguistics.neural.Seq2SeqVocabulary

private class Tally {
    var cases = 0
    var sameLists = 0
    var sameFirst = 0
    var maxDifference = 0.0
    var sumDifference = 0.0
    var scores = 0
    val differing = ArrayList<String>()

    fun add(id: String, wantTexts: List<String>, wantScores: List<Double>, texts: List<String>, got: List<Double>) {
        cases++
        if (wantTexts.firstOrNull() == texts.firstOrNull()) sameFirst++
        if (wantTexts != texts) {
            if (differing.size < 40) differing.add(id)
            return
        }
        sameLists++
        for (i in wantScores.indices) {
            val d = abs(wantScores[i] - got[i])
            if (d > maxDifference) maxDifference = d
            sumDifference += d
            scores++
        }
    }

    fun json(): JsonObject = buildJsonObject {
        put("cases", cases)
        put("identicalCandidateLists", sameLists)
        put("identicalFirstCandidate", sameFirst)
        put("scoresCompared", scores)
        put("maxAbsScoreDifference", maxDifference)
        put("meanAbsScoreDifference", if (scores > 0) sumDifference / scores else 0.0)
        put("firstDifferingIds", buildJsonArray { differing.forEach { add(it) } })
    }
}

private class Options(args: Array<String>) {
    val positional = ArrayList<String>()
    var threads = 1
    var unpinned = false
    var label = ""
    var selfTest: String? = null

    init {
        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--threads" -> threads = args[++i].toInt()
                "--unpinned" -> unpinned = true
                "--label" -> label = args[++i]
                "--selftest" -> selfTest = args[++i]
                else -> positional.add(args[i])
            }
            i++
        }
        require(positional.size == if (selfTest != null) 1 else 3) {
            "usage: <model dir> <reference> <out dir> [--threads N] [--unpinned] | <model dir> --selftest <file>"
        }
    }
}

/** The self-test of the developer tools, with the production loader and runtime, on this machine. */
private fun selfTest(dir: File, vectorsFile: File, threads: Int): Nothing {
    val files = pinnedFiles(dir)
    val runtime = NeuralRuntimePlatform.open(files, threads)
    val loaded = LoadedNeuralModel(
        runtime,
        files.vocabulary,
        files.settings.maxSourceLength,
        files.settings.reverseTarget,
    )
    val result = NeuralParitySelfTest.run(
        NeuralParityVectors.parse(vectorsFile.readText(Charsets.UTF_8)),
        loaded,
        encoderSha256 = NeuralModelFiles.sha256Hex(files.encoder),
        decoderSha256 = NeuralModelFiles.sha256Hex(files.decoder),
    )
    runtime.close()
    println("ONNX Runtime Java ${OrtEnvironment.getEnvironment().version}, threads $threads, desktop")
    println(NeuralParitySelfTest.format(result))
    exitProcess(if (result.verdict == NeuralParityVerdict.IDENTICAL) 0 else 1)
}

private fun pinnedFiles(dir: File): VerifiedModelFiles {
    val found = NeuralModelFiles.lookUp { entry -> File(dir, entry.fileName).takeIf { it.isFile }?.readBytes() }
    return when (found) {
        is NeuralModelLookup.Found -> found.files
        is NeuralModelLookup.Missing -> error("the production loader refused $dir: ${found.reason} (${found.detail})")
    }
}

private fun unpinnedFiles(dir: File): VerifiedModelFiles = VerifiedModelFiles(
    encoder = File(dir, "encoder.int8.onnx").readBytes(),
    decoder = File(dir, "decoder.int8.onnx").readBytes(),
    vocabulary = Seq2SeqVocabulary.parse(File(dir, "vocab.json").readText()),
    settings = NeuralModelSettings.parse(File(dir, "config.json").readText()),
)

private fun percentile(values: List<Double>, p: Double): Double =
    values.sorted().let { it[minOf(it.size - 1, (p * it.size).toInt())] }

private fun residentKb(): Long? =
    runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmHWM:") }.split(Regex("\\s+"))[1].toLong()
    }.getOrNull()

fun main(args: Array<String>) {
    val options = Options(args)
    options.selfTest?.let { selfTest(File(options.positional[0]), File(it), options.threads) }
    val dir = File(options.positional[0])
    val reference = File(options.positional[1])
    val out = File(options.positional[2]).apply { mkdirs() }

    val files = if (options.unpinned) unpinnedFiles(dir) else pinnedFiles(dir)
    val started = System.nanoTime()
    val runtime: Seq2SeqStepRuntime = if (options.unpinned) {
        OrtSeq2SeqRuntime(
            env = OrtEnvironment.getEnvironment(),
            encoderModel = files.encoder,
            decoderModel = files.decoder,
            targetVocabularySize = files.vocabulary.target.size,
            dModel = files.settings.modelWidth,
            heads = files.settings.heads,
            threads = options.threads,
        )
    } else {
        NeuralRuntimePlatform.open(files, options.threads)
    }
    val loadMs = (System.nanoTime() - started) / 1e6
    val model = NeuralSeq2SeqModel(
        runtime,
        files.vocabulary,
        files.settings.maxSourceLength,
        files.settings.reverseTarget,
    )

    val lines = reference.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
    val withReference = lines.first().trimStart().startsWith("{")
    val tallies = LinkedHashMap<String, Tally>()
    val times = LinkedHashMap<String, ArrayList<Double>>()
    fun <T> timed(name: String, block: () -> T): T {
        val s = System.nanoTime()
        val result = block()
        times.getOrPut(name) { ArrayList() }.add((System.nanoTime() - s) / 1e6)
        return result
    }
    var sourceIdMismatches = 0
    var firstStepMax = 0.0
    var firstStepCompared = 0
    val written = StringBuilder()

    // Warm-up: not timed and not compared.
    model.open("namaste").let { it.beam(BEAM_OF_THE_KEYBOARD); it.close() }

    for ((index, line) in lines.withIndex()) {
        val ref = if (withReference) Json.parseToJsonElement(line).jsonObject else null
        val id = ref?.getValue("id")?.jsonPrimitive?.content ?: "w%04d".format(index + 1)
        val roman = ref?.getValue("roman")?.jsonPrimitive?.content ?: line.trim()
        model.clearScores()
        val ids = model.sourceIds(roman)
        if (ref != null && ids.toList() != ref.getValue("sourceIds").jsonArray.map { it.jsonPrimitive.long }) {
            sourceIdMismatches++
        }
        ref?.get("firstStepLogp")?.jsonArray?.let { want ->
            val encoded = runtime.encode(ids)
            val got = runtime.decode(encoded, 1, 1, longArrayOf(1)).logProbabilities
            encoded.close()
            for (i in want.indices) {
                firstStepMax = maxOf(firstStepMax, abs(want[i].jsonPrimitive.double - got[i]))
                firstStepCompared++
            }
        }
        val word = timed("encode") { model.open(roman) }
        val beams = ref?.keys?.filter { it.startsWith("beam") } ?: listOf("beam$BEAM_OF_THE_KEYBOARD")
        val record = LinkedHashMap<String, List<Pair<String, Double>>>()
        for (key in beams) {
            val width = key.removePrefix("beam").toInt()
            val got = timed(key) { word.beam(width) }
            record[key] = got.map { it.text to it.logProbability }
            if (ref == null) continue
            val want = ref.getValue(key).jsonArray.map { it.jsonArray }
            tallies.getOrPut(key) { Tally() }.add(
                id,
                want.map { it[0].jsonPrimitive.content },
                want.map { it[1].jsonPrimitive.double },
                got.map { it.text },
                got.map { it.logProbability },
            )
            // The reference scored its own spellings; a spelling already scored for this word keeps its
            // remembered score, so the decoder batch here is the batch the reference recorded.
            (ref["score$width"] as JsonObject?)?.let { s ->
                val candidates = s.getValue("candidates").jsonArray.map { it.jsonPrimitive.content }
                tallies.getOrPut("score$width") { Tally() }.add(
                    id,
                    candidates,
                    s.getValue("scores").jsonArray.map { it.jsonPrimitive.double },
                    candidates,
                    word.score(candidates).toList(),
                )
            }
        }
        (ref?.get("scoreAlone") as JsonObject?)?.let { s ->
            model.clearScores()
            val candidates = s.getValue("candidates").jsonArray.map { it.jsonPrimitive.content }
            tallies.getOrPut("scoreAlone") { Tally() }.add(
                id,
                candidates,
                s.getValue("scores").jsonArray.map { it.jsonPrimitive.double },
                candidates,
                word.score(candidates).toList(),
            )
        }
        word.close()
        written.append(
            buildJsonObject {
                put("id", id)
                put("roman", roman)
                for ((key, hypotheses) in record) {
                    put(
                        key,
                        buildJsonArray {
                            for ((text, score) in hypotheses) {
                                add(buildJsonArray { add(text); add(Math.round(score * 1e6) / 1e6) })
                            }
                        },
                    )
                }
            }.toString(),
        ).append('\n')
    }
    File(out, "production.jsonl").writeText(written.toString())

    val heap = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    val summary = buildJsonObject {
        put("tool", "Akshar app runtime (OrtSeq2SeqRuntime) under the core NeuralSeq2SeqModel")
        put("runtime", "ONNX Runtime Java " + OrtEnvironment.getEnvironment().version)
        put("threads", options.threads)
        put("host", "Raspberry Pi 5, desktop")
        put("label", options.label)
        put("profile", dir.name)
        put("pinnedChecksumsVerified", !options.unpinned)
        put("layout", if (runtime.incremental) "cached (KV)" else "whole prefix")
        put("reference", reference.path)
        put("cases", lines.size)
        put("loadMs", loadMs)
        if (withReference) {
            put("sourceIdMismatches", sourceIdMismatches)
            put("firstStepValuesCompared", firstStepCompared)
            put("firstStepMaxAbsDifference", firstStepMax)
            put("comparison", buildJsonObject { for ((key, tally) in tallies) put(key, tally.json()) })
        }
        put(
            "latencyMs",
            buildJsonObject {
                for ((key, values) in times) {
                    put(
                        key,
                        buildJsonObject {
                            put("n", values.size)
                            put("mean", values.average())
                            put("p50", percentile(values, 0.5))
                            put("p90", percentile(values, 0.9))
                            put("p95", percentile(values, 0.95))
                            put("p99", percentile(values, 0.99))
                            put("max", values.max())
                        },
                    )
                }
            },
        )
        put("jvmHeapUsedBytes", heap)
        residentKb()?.let { put("processPeakResidentKb", it) }
    }
    File(out, "summary.json").writeText(
        Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), summary) + "\n",
    )
    println(summary)
    runtime.close()

    if (withReference) {
        val beam = tallies["beam$BEAM_OF_THE_KEYBOARD"]
        val failed = sourceIdMismatches > 0 || beam == null || beam.sameLists != beam.cases
        if (failed) {
            System.err.println("PARITY FAILED: source ids or beam-$BEAM_OF_THE_KEYBOARD candidate lists differ")
            exitProcess(1)
        }
    }
}

/** The beam width the keyboard asks for. */
private const val BEAM_OF_THE_KEYBOARD = 5

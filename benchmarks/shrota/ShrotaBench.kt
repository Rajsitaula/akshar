/*
 * Desktop benchmark and parity harness for Akshar's Shrota voice pipeline.
 *
 * It compiles the exact Kotlin sources the app ships (feature extraction, CTC decoding, boundary
 * rules, segmenting recognizer and the ONNX Runtime wrapper) and runs them on the JVM. Numbers
 * from this tool are desktop or single-board-computer numbers. They are never Android numbers.
 *
 * Usage: see benchmarks/shrota/README.md
 */

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaFeatures
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaModelPack
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaOrtModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaRecognizer
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaResult
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaTokenizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

private fun readWav(file: File): ShortArray {
    val bytes = file.readBytes()
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    require(String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "${file.name}: not a WAV file" }
    var pos = 12
    var channels = 0
    var rate = 0
    var bits = 0
    while (pos + 8 <= bytes.size) {
        val id = String(bytes, pos, 4)
        val size = buf.getInt(pos + 4)
        if (id == "fmt ") {
            channels = buf.getShort(pos + 10).toInt()
            rate = buf.getInt(pos + 12)
            bits = buf.getShort(pos + 22).toInt()
        } else if (id == "data") {
            require(channels == 1 && rate == 16000 && bits == 16) { "${file.name}: need 16 kHz mono 16-bit" }
            val n = min(size, bytes.size - pos - 8) / 2
            return ShortArray(n) { buf.getShort(pos + 8 + 2 * it) }
        }
        pos += 8 + size + (size and 1)
    }
    error("${file.name}: no data chunk")
}

private fun wordErrors(reference: String, hypothesis: String): Pair<Int, Int> {
    val r = reference.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val h = hypothesis.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    var d = IntArray(h.size + 1) { it }
    for (i in 1..r.size) {
        val next = IntArray(h.size + 1)
        next[0] = i
        for (j in 1..h.size) {
            next[j] = minOf(d[j] + 1, next[j - 1] + 1, d[j - 1] + if (r[i - 1] != h[j - 1]) 1 else 0)
        }
        d = next
    }
    return d[h.size] to r.size
}

private fun percentile(values: List<Double>, p: Double): Double {
    if (values.isEmpty()) return Double.NaN
    val sorted = values.sorted()
    return sorted[min(sorted.size - 1, (p * sorted.size).toInt())]
}

fun main(args: Array<String>) {
    if (args.size < 3) {
        System.err.println("usage: ShrotaBench <pack-dir> <boundary-rules.json> <samples-dir> [threads] [mel-ref.f32]")
        return
    }
    val packDir = File(args[0])
    val threads = args.getOrNull(3)?.toInt() ?: 2
    val tokenizer = ShrotaTokenizer.fromJson(File(packDir, "tokenizer.json").readText())
    val features = ShrotaModelPack.featuresFromCmvnJson(File(packDir, "cmvn.json").readText())
    val rules = ShrotaBoundaryRules.fromJson(File(args[1]).readText())
    val samplesDir = File(args[2])
    val samples = Json.parseToJsonElement(File(samplesDir, "samples.json").readText())
        .jsonObject.getValue("samples").jsonArray.map { it.jsonObject }

    val loadStart = System.nanoTime()
    val model = ShrotaOrtModel(File(packDir, "model.int8.onnx").path, threads)
    val loadMs = (System.nanoTime() - loadStart) / 1e6

    // Optional numeric parity check against a float32 mel dump from the Python reference.
    args.getOrNull(4)?.let { path ->
        val ref = ByteBuffer.wrap(File(path).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val name = File(path).name.removePrefix("mel_").removeSuffix(".f32")
        val pcm = readWav(samplesDir.listFiles()!!.first { it.name.contains(name) })
        val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
        val frames = ShrotaFeatures.frameCount(pcm.size)
        val mel = FloatArray(frames * ShrotaFeatures.NUM_MELS)
        features.compute(floats, floats.size, 0, frames, mel, 0)
        var maxDiff = 0f
        for (i in 0 until min(mel.size, ref.remaining())) maxDiff = maxOf(maxDiff, abs(mel[i] - ref.get(i)))
        println("mel parity $name: frames=$frames refFrames=${ref.remaining() / 80} maxAbsDiff=$maxDiff")
    }

    var rawErr = 0
    var ruleErr = 0
    var streamErr = 0
    var words = 0
    var audioSec = 0.0
    var featureMs = 0.0
    var inferMs = 0.0
    var streamComputeMs = 0.0
    val stepMs = ArrayList<Double>()
    val finalizeMs = ArrayList<Double>()

    for (pass in 0..1) { // pass 0 warms up the JIT and the runtime; only pass 1 is reported
        rawErr = 0; ruleErr = 0; streamErr = 0; words = 0; audioSec = 0.0
        featureMs = 0.0; inferMs = 0.0; streamComputeMs = 0.0; stepMs.clear(); finalizeMs.clear()
        for (sample in samples) {
            val file = File(samplesDir.parentFile, sample.getValue("file").jsonPrimitive.content)
            val reference = sample.getValue("ref").jsonPrimitive.content
            val pcm = readWav(file)
            audioSec += pcm.size / 16000.0

            // 1. Whole-clip offline decode.
            val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
            val frames = ShrotaFeatures.frameCount(pcm.size)
            val mel = FloatArray(frames * ShrotaFeatures.NUM_MELS)
            var t = System.nanoTime()
            features.compute(floats, floats.size, 0, frames, mel, 0)
            featureMs += (System.nanoTime() - t) / 1e6
            t = System.nanoTime()
            val logProbs = model.logProbs(mel, frames)
            inferMs += (System.nanoTime() - t) / 1e6
            val raw = tokenizer.greedyText(logProbs)
            val ruled = rules.apply(raw)
            rawErr += wordErrors(reference, raw).first
            ruleErr += wordErrors(reference, ruled).first
            words += wordErrors(reference, raw).second

            // 2. Live simulation: 100 ms chunks through the segmenting recognizer.
            val recognizer = ShrotaRecognizer(model, features, tokenizer, rules)
            val finals = ArrayList<String>()
            val chunk = ShortArray(1600)
            var offset = 0
            while (offset < pcm.size) {
                val n = min(chunk.size, pcm.size - offset)
                System.arraycopy(pcm, offset, chunk, 0, n)
                offset += n
                recognizer.accept(chunk, n)
                t = System.nanoTime()
                val result = recognizer.step()
                val ms = (System.nanoTime() - t) / 1e6
                streamComputeMs += ms
                when (result) {
                    is ShrotaResult.Final -> { finals.add(result.text); finalizeMs.add(ms) }
                    is ShrotaResult.Partial -> stepMs.add(ms)
                    ShrotaResult.None -> Unit
                }
            }
            t = System.nanoTime()
            finals.add(recognizer.finish().text)
            val ms = (System.nanoTime() - t) / 1e6
            streamComputeMs += ms
            finalizeMs.add(ms)
            val streamed = finals.filter { it.isNotEmpty() }.joinToString(" ")
            streamErr += wordErrors(reference, streamed).first
            if (pass == 1) {
                println("${file.name}\n  ref    : $reference\n  offline: $ruled\n  live   : $streamed")
            }
        }
    }
    model.close()
    val runtime = Runtime.getRuntime()
    println("---")
    println("os.arch=${System.getProperty("os.arch")} cores=${runtime.availableProcessors()} threads=$threads")
    println("clips=${samples.size} audio=${"%.1f".format(audioSec)}s words=$words")
    println("model load: ${"%.0f".format(loadMs)} ms (cold, first session)")
    println("WER offline greedy raw:            ${"%.1f".format(100.0 * rawErr / words)}%")
    println("WER offline greedy + boundary:     ${"%.1f".format(100.0 * ruleErr / words)}%")
    println("WER live segmented + boundary:     ${"%.1f".format(100.0 * streamErr / words)}%")
    println("offline RTF: features ${"%.4f".format(featureMs / 1000 / audioSec)}" +
        " inference ${"%.4f".format(inferMs / 1000 / audioSec)}")
    println("live RTF incl. previews: ${"%.4f".format(streamComputeMs / 1000 / audioSec)}")
    println("preview decode ms: p50=${"%.0f".format(percentile(stepMs, 0.5))}" +
        " p95=${"%.0f".format(percentile(stepMs, 0.95))} n=${stepMs.size}")
    println("finalize decode ms: p50=${"%.0f".format(percentile(finalizeMs, 0.5))}" +
        " p95=${"%.0f".format(percentile(finalizeMs, 0.95))} n=${finalizeMs.size}")
    println("JVM heap used: ${(runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)} MB (native ORT memory excluded)")
}

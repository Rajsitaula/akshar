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

/*
 * Support code for ShrotaBench.kt: audio files, datasets, scoring and JSON output.
 * Benchmark only. Nothing here is compiled into the app.
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordForms
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Random
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Optional text stage: what the keyboard does to the recognizer's segments before they reach the
 * editor. The harness itself stops at what the recognizer emits (stage `live`). With
 * `--text-stage <class>` it hands the live segments of every clip, with their real pauses and
 * forced-split flags, to an implementation of this interface (a class with a public no-argument
 * constructor on the class path) and writes the result to the stages `grammar` and `punct`.
 * [ShrotaBenchAksharTextStage] is the implementation that runs the app's own commit path.
 */
interface ShrotaBenchTextStage {
    /** Called once before the first clip. [options] come from `--text-options key=value,...`. */
    fun configure(lexicon: NepaliCoreLexicon?, options: Map<String, String>) = Unit

    /** The text one dictation commits for [segments], in order. */
    fun commit(segments: List<ShrotaSegment>): ShrotaBenchCommittedText

    /** A description of the configuration, recorded in the run information. */
    fun describe(): String = javaClass.name
}

/**
 * [words] is the committed text without the marks the text stage added (stage `grammar`); [text]
 * is exactly what was appended to the editor, marks and trailing separator included (stage
 * `punct`).
 */
class ShrotaBenchCommittedText(val words: String, val text: String)

class Clip(
    /** Unique per recording. */
    val id: String,
    /** The dataset's own sentence id when several recordings share a sentence, else null. */
    val sentenceId: String?,
    val file: File,
    /** Reference exactly as the dataset gives it (with punctuation when it has any). */
    val refRaw: String,
    /** The dataset's own normalized reference, or null. */
    val refNorm: String?,
) {
    /** The reference the harness scores against: the dataset's normalized column when it has one. */
    val scoringRef: String get() = refNorm ?: refRaw
}

class Dataset(val name: String, val split: String, val version: String, val clips: List<Clip>)

object Datasets {
    /**
     * `upstream:<samples dir>` for the nine clips of the upstream repository, or
     * `fleurs:<root>:<dev|test>` for a FLEURS `ne_np` split laid out as DATASETS.md describes, or
     * `numbers:<root>:<dev|test>` for a split of the spoken-number set in the same layout
     * (benchmarks/numbers/README.md), or `indicvoices:<root>:<split>` for a set cut from the Nepali
     * part of IndicVoices in the same layout (DATASETS.md, section 4).
     */
    fun load(spec: String): Dataset {
        val parts = spec.split(":")
        return when (parts[0]) {
            "upstream" -> upstream(File(parts[1]))
            "fleurs" -> fleurs(File(parts[1]), parts[2])
            "numbers" -> numbers(File(parts[1]), parts[2])
            "indicvoices" -> indicVoices(File(parts[1]), parts[2])
            else -> error("unknown dataset '$spec'")
        }
    }

    /** The same table layout as FLEURS, under its own name so that no output file calls it FLEURS. */
    private fun numbers(root: File, split: String): Dataset {
        val tabled = fleurs(root, split)
        return Dataset(
            "nepali-number-speech-${root.name}", split,
            "Bibek1129/nepali-number-speech-to-text@c4f54cae (Hugging Face)", tabled.clips,
        )
    }

    /**
     * The same table layout as FLEURS. The recognizer was trained on IndicVoices, so no result on
     * this set is independent evidence (DATASETS.md, section 4).
     */
    private fun indicVoices(root: File, split: String): Dataset {
        val tabled = fleurs(root, split)
        return Dataset(
            "indicvoices-nepali-${root.name}", split,
            "ai4bharat/IndicVoices@c96f9088 nepali (Hugging Face)", tabled.clips,
        )
    }

    private fun upstream(samplesDir: File): Dataset {
        val samples = Json.parseToJsonElement(File(samplesDir, "samples.json").readText())
            .jsonObject.getValue("samples").jsonArray.map { it.jsonObject }
        val clips = samples.map { sample ->
            val file = File(samplesDir.parentFile, sample.getValue("file").jsonPrimitive.content)
            val ref = sample.getValue("ref").jsonPrimitive.content
            Clip(file.nameWithoutExtension, null, file, ref, ref)
        }
        return Dataset("shrota-upstream-samples", "samples", "NikitHamal/asr@53151b0", clips)
    }

    private fun fleurs(root: File, split: String): Dataset {
        val clips = File(root, "$split.tsv").readLines().filter { it.isNotBlank() }.map { line ->
            val columns = line.split('\t')
            val file = File(root, "audio/$split/$split/${columns[1]}")
            Clip("${columns[0]}:${file.nameWithoutExtension}", columns[0], file, columns[2], columns[3])
        }.sortedBy { it.file.name }
        return Dataset("fleurs-ne_np", split, "google/fleurs ne_np (Hugging Face, data/ne_np)", clips)
    }
}

object Audio {
    const val RATE = 16_000
    const val BLOCK = 320

    /**
     * Reads a 16 kHz mono WAV file as 16-bit samples, the format the phone's `AudioRecord`
     * delivers. 32-bit float files (FLEURS) are rounded to 16 bits; nothing is resampled, and a
     * file at any other rate is rejected rather than converted.
     */
    fun readWav(file: File): ShortArray {
        val bytes = file.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "${file.name}: not a WAV file" }
        var pos = 12
        var format = 0
        var channels = 0
        var rate = 0
        var bits = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = buf.getInt(pos + 4)
            if (id == "fmt ") {
                format = buf.getShort(pos + 8).toInt()
                channels = buf.getShort(pos + 10).toInt()
                rate = buf.getInt(pos + 12)
                bits = buf.getShort(pos + 22).toInt()
            } else if (id == "data") {
                require(channels == 1 && rate == RATE) { "${file.name}: need 16 kHz mono, got $rate Hz x$channels" }
                val length = min(size, bytes.size - pos - 8)
                return when {
                    format == 1 && bits == 16 -> ShortArray(length / 2) { buf.getShort(pos + 8 + 2 * it) }
                    format == 3 && bits == 32 -> ShortArray(length / 4) {
                        (buf.getFloat(pos + 8 + 4 * it) * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                    }
                    else -> error("${file.name}: unsupported WAV encoding (format $format, $bits bit)")
                }
            }
            pos += 8 + size + (size and 1)
        }
        error("${file.name}: no data chunk")
    }

    fun blockRms(pcm: ShortArray): FloatArray = FloatArray(pcm.size / BLOCK) { b ->
        var sum = 0.0
        for (i in b * BLOCK until (b + 1) * BLOCK) {
            val s = pcm[i] / 32768.0
            sum += s * s
        }
        sqrt(sum / BLOCK).toFloat()
    }

    /** Loudness of the speech in a clip: the 75th percentile of the 20 ms blocks above -50 dBFS. */
    fun activeRms(pcm: ShortArray): Float {
        val active = blockRms(pcm).filter { it >= 0.00316f }.sorted()
        return if (active.isEmpty()) 0f else active[min(active.size - 1, (active.size * 0.75).toInt())]
    }

    /** First sample of the first 20 ms block that is clearly speech (a tenth of the clip's loudness). */
    fun speechOnset(pcm: ShortArray): Int {
        val rms = blockRms(pcm)
        val threshold = maxOf(0.004f, 0.1f * activeRms(pcm))
        val first = rms.indexOfFirst { it > threshold }
        return if (first < 0) 0 else first * BLOCK
    }

    fun gain(pcm: ShortArray, db: Double): ShortArray {
        if (db == 0.0) return pcm
        val factor = 10.0.pow(db / 20.0)
        return ShortArray(pcm.size) { (pcm[it] * factor).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /**
     * SYNTHETIC noise: adds white Gaussian noise at [snrDb] relative to the clip's speech
     * loudness ([activeRms]). This is a robustness probe, not a recording made in a noisy room.
     * With [varying] the noise level wanders within 6 dB above and below that level, changing
     * every half second. [tailSamples] of noise alone are appended after the clip.
     */
    fun addNoise(
        pcm: ShortArray,
        snrDb: Double,
        seed: Long,
        varying: Boolean = false,
        tailSamples: Int = 0,
    ): ShortArray {
        val noiseRms = activeRms(pcm) / 10.0.pow(snrDb / 20.0) * 32768.0
        val random = Random(seed)
        val total = pcm.size + tailSamples
        val step = RATE / 2
        val levels = if (!varying) null else {
            val wander = Random(seed xor 0x5DEECE66DL)
            DoubleArray(total / step + 2) { 10.0.pow((wander.nextDouble() * 12.0 - 6.0) / 20.0) }
        }
        return ShortArray(total) {
            val level = if (levels == null) 1.0 else {
                val at = it.toDouble() / step
                val k = at.toInt()
                levels[k] + (levels[k + 1] - levels[k]) * (at - k)
            }
            val speech = if (it < pcm.size) pcm[it].toInt() else 0
            (speech + random.nextGaussian() * noiseRms * level).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    fun concat(first: ShortArray, silenceSamples: Int, second: ShortArray): ShortArray {
        val out = ShortArray(first.size + silenceSamples + second.size)
        System.arraycopy(first, 0, out, 0, first.size)
        System.arraycopy(second, 0, out, first.size + silenceSamples, second.size)
        return out
    }
}

/**
 * The harness's own scoring, for the tables it prints. The shared scorer in `benchmarks/voice`
 * works from the hypothesis files, where nothing is normalized.
 *
 * Normalization, applied to reference and hypothesis alike: Unicode NFC, lower case for Latin
 * letters, every punctuation mark and symbol (including the danda) replaced by a space, runs of
 * white space collapsed. Zero-width joiners are kept, digits are kept as written.
 */
object Scoring {
    private val punctuation = Regex("[\\p{P}\\p{S}]")
    private val spaces = Regex("\\s+")

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
            .replace(punctuation, " ").replace(spaces, " ").trim()

    fun words(text: String): List<String> = text.split(' ').filter { it.isNotEmpty() }

    /** Edit operations aligning [ref] to [hyp]: '=' match, 'S' substitution, 'D' deletion, 'I' insertion. */
    fun <T> align(ref: List<T>, hyp: List<T>): CharArray {
        val n = ref.size
        val m = hyp.size
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j
        for (i in 1..n) for (j in 1..m) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (ref[i - 1] != hyp[j - 1]) 1 else 0)
        }
        val ops = StringBuilder()
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + (if (ref[i - 1] != hyp[j - 1]) 1 else 0)) {
                ops.append(if (ref[i - 1] == hyp[j - 1]) '=' else 'S')
                i--
                j--
            } else if (j > 0 && d[i][j] == d[i][j - 1] + 1) {
                ops.append('I')
                j--
            } else {
                ops.append('D')
                i--
            }
        }
        return ops.reverse().toString().toCharArray()
    }

    fun distance(ref: List<String>, hyp: List<String>): Int {
        var d = IntArray(hyp.size + 1) { it }
        for (i in 1..ref.size) {
            val next = IntArray(hyp.size + 1)
            next[0] = i
            for (j in 1..hyp.size) {
                next[j] = minOf(d[j] + 1, next[j - 1] + 1, d[j - 1] + if (ref[i - 1] != hyp[j - 1]) 1 else 0)
            }
            d = next
        }
        return d[hyp.size]
    }

    private fun characters(text: String): List<String> = text.replace(" ", "").map { it.toString() }

    fun charDistance(ref: String, hyp: String): Pair<Int, Int> {
        val r = characters(ref)
        return distance(r, characters(hyp)) to r.size
    }
}

/** Corpus-level scores of one system: total errors over total reference units, not a mean of clips. */
class Score(val label: String) {
    var clips = 0
    var words = 0
    var wordErrors = 0
    var substitutions = 0
    var deletions = 0
    var insertions = 0
    var chars = 0
    var charErrors = 0

    /** Reference words inside error regions whose letters are all right and only the spaces differ. */
    var boundaryOnlyWords = 0
    var firstWordOk = 0
    var lastWordOk = 0

    fun add(reference: String, hypothesis: String) {
        val ref = Scoring.words(Scoring.normalize(reference))
        val hyp = Scoring.words(Scoring.normalize(hypothesis))
        val ops = Scoring.align(ref, hyp)
        clips++
        words += ref.size
        var i = 0
        var j = 0
        var k = 0
        while (k < ops.size) {
            if (ops[k] == '=') {
                i++
                j++
                k++
                continue
            }
            val refRegion = StringBuilder()
            val hypRegion = StringBuilder()
            var refWords = 0
            while (k < ops.size && ops[k] != '=') {
                when (ops[k]) {
                    'S' -> { substitutions++; refRegion.append(ref[i++]); hypRegion.append(hyp[j++]); refWords++ }
                    'D' -> { deletions++; refRegion.append(ref[i++]); refWords++ }
                    'I' -> { insertions++; hypRegion.append(hyp[j++]) }
                }
                wordErrors++
                k++
            }
            if (refRegion.toString() == hypRegion.toString()) boundaryOnlyWords += refWords
        }
        val (ce, cn) = Scoring.charDistance(ref.joinToString(" "), hyp.joinToString(" "))
        charErrors += ce
        chars += cn
        if (ref.isNotEmpty() && hyp.firstOrNull() == ref.first()) firstWordOk++
        if (ref.isNotEmpty() && hyp.lastOrNull() == ref.last()) lastWordOk++
    }

    val wer: Double get() = 100.0 * wordErrors / maxOf(words, 1)
    val cer: Double get() = 100.0 * charErrors / maxOf(chars, 1)

    fun row(): String = "| %s | %.2f | %.2f | %d / %d / %d | %.2f | %.1f | %.1f |".format(
        label, wer, cer, substitutions, deletions, insertions,
        100.0 * boundaryOnlyWords / maxOf(words, 1), 100.0 * firstWordOk / maxOf(clips, 1),
        100.0 * lastWordOk / maxOf(clips, 1),
    )

    companion object {
        const val HEADER = "| System | WER % | CER % | sub / del / ins | boundary-only error words % |" +
            " first word % | last word % |\n| --- | --- | --- | --- | --- | --- | --- |"
    }
}

class Timings {
    private val values = ArrayList<Double>()

    fun add(ms: Double) {
        values.add(ms)
    }

    val count: Int get() = values.size
    val total: Double get() = values.sum()

    fun percentile(p: Double): Double {
        if (values.isEmpty()) return Double.NaN
        val sorted = values.sorted()
        return sorted[min(sorted.size - 1, (p * sorted.size).toInt())]
    }

    fun summary(): String =
        if (values.isEmpty()) "n=0" else "p50=%.0f p95=%.0f max=%.0f ms (n=%d)".format(
            percentile(0.5), percentile(0.95), values.max(), values.size,
        )
}

object Machine {
    /** Resident memory of this process in MB as the kernel reports it, or -1 where unavailable. */
    fun rssMb(peak: Boolean): Double {
        val key = if (peak) "VmHWM:" else "VmRSS:"
        val line = runCatching { File("/proc/self/status").readLines().firstOrNull { it.startsWith(key) } }.getOrNull()
        return line?.split(Regex("\\s+"))?.getOrNull(1)?.toDoubleOrNull()?.div(1024.0) ?: -1.0
    }

    fun cpuSeconds(): Double =
        ProcessHandle.current().info().totalCpuDuration().map { it.toNanos() / 1e9 }.orElse(-1.0)

    fun describe(): String {
        val model = runCatching {
            File("/proc/device-tree/model").readText().trim { it <= ' ' || it == '\u0000' }
        }.getOrNull() ?: runCatching {
            File("/proc/cpuinfo").readLines().first { it.startsWith("model name") }.substringAfter(":").trim()
        }.getOrDefault("unknown machine")
        return "$model, ${System.getProperty("os.name")} ${System.getProperty("os.arch")}, " +
            "${Runtime.getRuntime().availableProcessors()} cores, JVM ${System.getProperty("java.version")}" +
            " (desktop JVM, NOT an Android device)"
    }

    fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}

/** One line of the shared hypothesis format `akshar.voice.hyp/1` (VOICE-BENCH-CONTRACT.md). */
class HypothesisLine(
    private val dataset: Dataset,
    private val clip: Clip,
    private val audioSec: Double,
) {
    val stages = LinkedHashMap<String, String>()

    /** The segments behind stage `live`, written to `meta.live_segments` when the live path ran. */
    var liveSegments: List<ShrotaSegment>? = null
    var featuresMs = 0.0
    var decodeMs = 0.0
    var postMs = 0.0
    var liveTotalMs = 0.0

    fun toJson(): JsonObject = buildJsonObject {
        put("schema", "akshar.voice.hyp/1")
        put("dataset", dataset.name)
        put("split", dataset.split)
        put("id", clip.id)
        put("speaker", JsonNull)
        put("category", JsonNull)
        put("audio_sec", (audioSec * 1000).roundToInt() / 1000.0)
        put("ref_raw", clip.refRaw)
        put("ref_norm", clip.refNorm?.let { JsonPrimitive(it) } ?: JsonNull)
        putJsonObject("stages") { for ((stage, text) in stages) put(stage, text) }
        putJsonObject("timing") {
            put("features_ms", round1(featuresMs))
            put("decode_ms", round1(decodeMs))
            put("post_ms", round1(postMs))
            put("live_total_ms", round1(liveTotalMs))
        }
        putJsonObject("meta") {
            if (clip.sentenceId != null) put("sentence_id", clip.sentenceId)
            put("audio_file", clip.file.name)
            putJsonArray("tags") {}
            liveSegments?.let { segments -> put("live_segments", segmentsToJson(segments)) }
        }
    }

    private fun round1(value: Double): Double = (value * 10).roundToInt() / 10.0
}

object UpstreamHypotheses {
    /** Reads `{"id": ..., "text": ...}` lines written by `upstream/run_upstream.mjs`. */
    fun read(file: File): Map<String, String> = file.readLines().filter { it.isNotBlank() }.associate { line ->
        val item = Json.parseToJsonElement(line).jsonObject
        item.getValue("id").jsonPrimitive.content to item.getValue("text").jsonPrimitive.content
    }
}

fun jsonArrayOf(values: List<String>) = buildJsonArray { for (value in values) add(JsonPrimitive(value)) }

/** `meta.live_segments`: recognizer text, the pause before it and whether continuous speech was cut. */
fun segmentsToJson(segments: List<ShrotaSegment>): JsonArray = buildJsonArray {
    for (segment in segments) add(buildJsonObject {
        put("text", segment.text)
        put("silence_before_ms", segment.silenceBeforeMs)
        put("forced_split", segment.forcedSplit)
    })
}

fun segmentsFromJson(array: JsonArray): List<ShrotaSegment> = array.map { item ->
    val segment = item.jsonObject
    ShrotaSegment(
        segment.getValue("text").jsonPrimitive.content,
        segment.getValue("silence_before_ms").jsonPrimitive.content.toInt(),
        segment.getValue("forced_split").jsonPrimitive.content.toBoolean(),
    )
}

/**
 * `--replay-hyp`: runs only the text stage, on the live segments stored in an earlier hypothesis
 * file. No audio is read and no model is loaded, so rule families can be switched off one at a
 * time in seconds. Every other stage and field is copied unchanged; `grammar`, `punct` and
 * `timing.post_ms` are replaced.
 */
fun replayTextStage(input: File, output: File, stage: ShrotaBenchTextStage): Double {
    var postMs = 0.0
    output.absoluteFile.parentFile.mkdirs()
    output.bufferedWriter().use { out ->
        for (line in input.readLines()) {
            if (line.isBlank()) continue
            val item = Json.parseToJsonElement(line).jsonObject
            val stored = item.getValue("meta").jsonObject["live_segments"]
                ?: error("${input.name}: a line has no meta.live_segments; produce it with --text-stage or --live-only")
            val started = System.nanoTime()
            val committed = stage.commit(segmentsFromJson(stored.jsonArray))
            val ms = (System.nanoTime() - started) / 1e6
            postMs += ms
            val replayed = buildJsonObject {
                for ((key, value) in item) when (key) {
                    "stages" -> putJsonObject("stages") {
                        for ((name, text) in value.jsonObject) if (name != "grammar" && name != "punct") put(name, text)
                        put("grammar", committed.words)
                        put("punct", committed.text)
                    }
                    "timing" -> putJsonObject("timing") {
                        for ((name, number) in value.jsonObject) if (name != "post_ms") put(name, number)
                        put("post_ms", (ms * 10).roundToInt() / 10.0)
                    }
                    else -> put(key, value)
                }
            }
            out.write(replayed.toString())
            out.newLine()
        }
    }
    return postMs
}

/**
 * `--word-info`: one line per input word with two flags, as the keyboard's own engine sees it:
 * `known` (a headword or a regular inflection, [NepaliWordForms.isKnown], the test the text stage
 * uses before it touches a word) and `ranked` (the word or its headword belongs to the ranked
 * core vocabulary, [NepaliWordForms.isCoreWord]). Used to describe a text, not to score it.
 */
fun writeWordInfo(input: File, output: File, lexicon: NepaliCoreLexicon) {
    output.absoluteFile.parentFile.mkdirs()
    output.bufferedWriter().use { out ->
        out.write("word\tknown\tranked\n")
        for (word in input.readLines()) {
            if (word.isBlank()) continue
            val known = NepaliWordForms.isKnown(word, lexicon, null)
            val ranked = NepaliWordForms.isCoreWord(word, lexicon, null)
            out.write("$word\t${if (known) 1 else 0}\t${if (ranked) 1 else 0}\n")
        }
    }
}

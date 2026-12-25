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
 * Desktop benchmark and parity harness for Akshar's Shrota voice pipeline.
 *
 * It compiles the exact Kotlin sources the app ships (feature extraction, CTC decoding, the
 * lexicon decoder, boundary rules, the segmenting recognizer and the ONNX Runtime wrapper) and
 * runs them on the JVM. For comparison it also runs a frozen copy of the recognizer as it was on
 * main before the accuracy work (baseline/BaselineRecognizer.kt) on the same audio.
 *
 * Numbers from this tool are desktop or single-board-computer numbers. They are never Android
 * numbers. Usage: see benchmarks/shrota/README.md
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaCoreLexicon
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDecoderConfig
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaFeatures
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLexicon
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLexiconDecoder
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLogProbs
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaModelPack
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaOrtModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaRecognizer
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaRecognizerConfig
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaResult
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaTokenizer
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVocabularyBound
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.NepaliLanguageModel
import shrotabench.baseline.BaselineRecognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

private const val USAGE = """usage: ShrotaBench --pack <dir> --rules <boundary-rules.json> --dataset <spec> [options]

  --dataset upstream:<asr>/samples | fleurs:<root>:<dev|test> | numbers:<root>:<dev|test>
            | indicvoices:<root>:<split>
  --lexicon <akshar_ne_v1.akd>   enables the lexicon decoder (the app always has it)
  --threads N                    ONNX Runtime intra-op threads (app: 2)
  --limit N, --stride K          use every K-th clip, at most N clips
  --min-sec S                    only clips at least S seconds long
  --scenarios normal,immediate,pauses   live simulations to run (default: normal)
  --no-live                      offline decoding only
  --no-previews                  live path without preview decodes (accuracy only, faster)
  --gain-db D                    scale every clip by D decibels first
  --noise-snr D                  SYNTHETIC: add white noise at D dB below the speech level
  --main-mic-gap-ms N            audio main lost on a cold start (default: this run's load time)
  --max-seg-s S, --min-rms R     override recognizer settings (experiments only)
  --vad ON,OFF,STEADY            override the speech detector ratios (experiments only)
  --tune-vad                     speech detector grid on quiet and SYNTHETIC noisy audio; dev split only
  --cache <dir>                  reuse offline log-probabilities (timings are then not measured)
  --tune                         grid over decoder weights; allowed on a dev split only
  --live-only                    only the shipped live path: no whole-clip decoding, no baseline recognizer
  --text-stage <class>           run the keyboard's text stage on the live segments; fills the stages
                                 grammar and punct (shrotabench.ShrotaBenchAksharTextStage is the app's own)
  --text-options k=v,...         options for the text stage (ShrotaBenchAksharTextStage: off=<rule,...>)
  --replay-hyp <jsonl>           text stage only, on the live segments stored in an earlier --hyp-out file;
                                 needs --text-stage and --hyp-out, reads no audio and loads no model
  --upstream-hyp <jsonl>         output of upstream/run_upstream.mjs, copied into stage "upstream"
  --hyp-out <jsonl>              hypothesis file, improved pipeline (akshar.voice.hyp/1)
  --hyp-main-out <jsonl>         hypothesis file, pipeline as on main
  --run-info <json>              machine, model digests, timings and scores of this run
  --word-info <words.txt>        no audio: for every line, whether the keyboard's lexicon and morphology know the
                                 word and whether it is ranked vocabulary; written to --word-info-out <tsv>
  --mel-ref <mel.f32>            numeric parity check against a float32 mel dump
  --print N                      print the transcripts of the first N clips"""

private class Options(args: Array<String>) {
    private val values = HashMap<String, String>()
    private val flags = HashSet<String>()

    init {
        var i = 0
        while (i < args.size) {
            val key = args[i]
            require(key.startsWith("--")) { "unexpected argument '$key'" }
            if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                values[key] = args[i + 1]
                i += 2
            } else {
                flags.add(key)
                i++
            }
        }
    }

    fun has(flag: String) = flag in flags
    fun text(key: String): String? = values[key]
    fun int(key: String, default: Int): Int = values[key]?.toInt() ?: default
    fun double(key: String): Double? = values[key]?.toDouble()
}

/** The two recognizers behind one face, so both get exactly the same chunks. */
private interface LiveRecognizer {
    fun accept(samples: ShortArray, count: Int)
    fun step(allowPartial: Boolean): ShrotaResult
    fun finish(): ShrotaResult.Final
}

private class LiveRun(
    val segments: List<ShrotaSegment>,
    val totalMs: Double,
    val forcedSplits: Int,
) {
    val text: String get() = segments.joinToString(" ") { it.text }
}

private class Pipeline(
    val model: ShrotaOrtModel,
    val features: ShrotaFeatures,
    val tokenizer: ShrotaTokenizer,
    val rules: ShrotaBoundaryRules,
    val lexicon: ShrotaLexicon?,
    val recognizerConfig: ShrotaRecognizerConfig,
    val previews: Boolean,
    languageModel: NepaliLanguageModel? = null,
) {
    // As ShrotaDictationCore builds it: the lexicon-only decoder, or with a model the settings and the
    // look-ahead index the keyboard uses with one.
    val decoder = if (languageModel == null) {
        ShrotaLexiconDecoder(tokenizer, lexicon, ShrotaDecoderConfig())
    } else {
        ShrotaLexiconDecoder(
            tokenizer, lexicon, ShrotaDecoderConfig.LANGUAGE_MODEL, languageModel, null,
            ShrotaVocabularyBound.forDictation(languageModel),
        )
    }
    val previewMs = Timings()
    val finalizeMs = Timings()

    fun mainRecognizer(): LiveRecognizer {
        val recognizer = BaselineRecognizer(model, features, tokenizer, rules)
        return object : LiveRecognizer {
            override fun accept(samples: ShortArray, count: Int) = recognizer.accept(samples, count)
            override fun step(allowPartial: Boolean) = recognizer.step(allowPartial)
            override fun finish() = recognizer.finish()
        }
    }

    fun newRecognizer(): LiveRecognizer {
        val recognizer = ShrotaRecognizer(model, features, tokenizer, rules, recognizerConfig, decoder)
        return object : LiveRecognizer {
            override fun accept(samples: ShortArray, count: Int) = recognizer.accept(samples, count)
            override fun step(allowPartial: Boolean) = recognizer.step(allowPartial)
            override fun finish() = recognizer.finish()
        }
    }

    /**
     * Feeds [pcm] in microphone-sized chunks, as the keyboard's worker thread does. The first
     * [backlogSamples] arrive without previews: that is audio that queued up while the model was
     * loading. [record] says whether this run's decode times count toward the latency tables.
     */
    fun simulate(
        recognizer: LiveRecognizer,
        pcm: ShortArray,
        chunk: Int,
        backlogSamples: Int,
        record: Boolean,
    ): LiveRun {
        val segments = ArrayList<ShrotaSegment>()
        var forced = 0
        var totalMs = 0.0
        fun take(result: ShrotaResult.Final) {
            if (result.text.isEmpty()) return
            if (result.forcedSplit) forced++
            segments.add(ShrotaSegment(result.text, result.silenceBeforeMs, result.forcedSplit))
        }
        val buffer = ShortArray(chunk)
        var offset = 0
        while (offset < pcm.size) {
            val n = min(chunk, pcm.size - offset)
            System.arraycopy(pcm, offset, buffer, 0, n)
            offset += n
            recognizer.accept(buffer, n)
            val started = System.nanoTime()
            val result = recognizer.step(allowPartial = previews && offset > backlogSamples)
            val ms = (System.nanoTime() - started) / 1e6
            totalMs += ms
            when (result) {
                is ShrotaResult.Final -> {
                    take(result)
                    if (record) finalizeMs.add(ms)
                }
                is ShrotaResult.Partial -> if (record) previewMs.add(ms)
                ShrotaResult.None -> Unit
            }
        }
        val started = System.nanoTime()
        take(recognizer.finish())
        val ms = (System.nanoTime() - started) / 1e6
        totalMs += ms
        if (record) finalizeMs.add(ms)
        return LiveRun(segments, totalMs, forced)
    }
}

private fun readCache(file: File, vocab: Int): ShrotaLogProbs? {
    if (!file.isFile) return null
    val floats = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    val data = FloatArray(floats.remaining())
    floats.get(data)
    return ShrotaLogProbs(data, data.size / vocab, vocab)
}

private fun writeCache(file: File, logProbs: ShrotaLogProbs) {
    val bytes = ByteBuffer.allocate(logProbs.frames * logProbs.vocab * 4).order(ByteOrder.LITTLE_ENDIAN)
    bytes.asFloatBuffer().put(logProbs.data, 0, logProbs.frames * logProbs.vocab)
    file.parentFile.mkdirs()
    file.writeBytes(bytes.array())
}

private fun ms(since: Long): Double = (System.nanoTime() - since) / 1e6

fun main(args: Array<String>) {
    val options = Options(args)
    val packPath = options.text("--pack")
    val rulesPath = options.text("--rules")
    val datasetSpec = options.text("--dataset")
    val lexiconFile = options.text("--lexicon")?.let { File(it) }
    val coreLexicon: NepaliCoreLexicon? = lexiconFile?.let {
        AksharDictionaryLoader.loadNepaliBinaryLexicon(
            bytes = it.readBytes(), base = NepaliCoreLexicon.default(), verifyChecksum = true,
        )
    }
    val textOptions = (options.text("--text-options") ?: "").split(",").filter { it.contains("=") }
        .associate { it.substringBefore("=") to it.substringAfter("=") }
    val textStage = options.text("--text-stage")?.let {
        (Class.forName(it).getDeclaredConstructor().newInstance() as ShrotaBenchTextStage)
            .also { stage -> stage.configure(coreLexicon, textOptions) }
    }
    options.text("--replay-hyp")?.let { replayed ->
        val out = options.text("--hyp-out")
        require(textStage != null && out != null) { "--replay-hyp needs --text-stage and --hyp-out" }
        val postMs = replayTextStage(File(replayed), File(out), textStage)
        println("replayed the text stage (${textStage.describe()}) on the live segments of $replayed")
        println("text stage time: ${"%.0f".format(postMs)} ms in total on ${Machine.describe()}")
        return
    }
    options.text("--word-info")?.let { path ->
        val out = options.text("--word-info-out")
        require(coreLexicon != null && out != null) { "--word-info needs --lexicon and --word-info-out" }
        writeWordInfo(File(path), File(out), coreLexicon)
        return
    }
    if (packPath == null || rulesPath == null || datasetSpec == null) {
        System.err.println(USAGE)
        return
    }
    val packDir = File(packPath)
    val threads = options.int("--threads", 2)
    val dataset = Datasets.load(datasetSpec)
    val stride = options.int("--stride", 1)
    val minSec = options.double("--min-sec") ?: 0.0
    var clips = dataset.clips.filterIndexed { index, _ -> index % stride == 0 }
    if (minSec > 0) clips = clips.filter { Audio.readWav(it.file).size >= minSec * Audio.RATE }
    clips = clips.take(options.int("--limit", Int.MAX_VALUE))

    val tokenizer = ShrotaTokenizer.fromJson(File(packDir, "tokenizer.json").readText())
    val cmvnJson = File(packDir, "cmvn.json").readText()
    val rules = ShrotaBoundaryRules.fromJson(File(rulesPath).readText())
    val lexicon: ShrotaLexicon? = coreLexicon?.let { loaded -> ShrotaCoreLexicon { loaded } }
    val upstream = options.text("--upstream-hyp")?.let { UpstreamHypotheses.read(File(it)) }

    val rssBeforeLoad = Machine.rssMb(peak = false)
    val loadStart = System.nanoTime()
    val model = ShrotaOrtModel(File(packDir, "model.int8.onnx").path, threads)
    val loadMs = ms(loadStart)
    val rssAfterLoad = Machine.rssMb(peak = false)

    val defaults = ShrotaRecognizerConfig()
    val recognizerConfig = defaults.copy(
        maxSegmentSamples = options.double("--max-seg-s")?.let { (it * Audio.RATE).toInt() }
            ?: defaults.maxSegmentSamples,
        minSpeechRms = options.double("--min-rms")?.toFloat() ?: defaults.minSpeechRms,
    ).let { base ->
        // --vad on,off,steady overrides the speech detector ratios (experiments only).
        val vad = options.text("--vad")?.split(",")?.map { it.toFloat() } ?: return@let base
        base.copy(speechOnRatio = vad[0], speechOffRatio = vad[1], steadyNoiseRatio = vad[2])
    }
    // --lm <a.aklm[+b.aklm]>: the keyboard's language model files, mixed as the app mixes packs.
    val languageModel: NepaliLanguageModel? = options.text("--lm")?.let { spec ->
        val models = spec.removePrefix("akshar:").split('+').map { AklmFiles.map(File(it)) }
        val mixed = if (models.size == 1) models[0] else AksharMixtureLanguageModel.of(models, null)
        require(mixed.vocabularySize >= ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS) {
            "--lm: the keyboard does not use a model of ${mixed.vocabularySize} words"
        }
        mixed
    }
    val pipeline = Pipeline(
        model, ShrotaModelPack.featuresFromCmvnJson(cmvnJson), tokenizer, rules, lexicon, recognizerConfig,
        previews = !options.has("--no-previews"), languageModel = languageModel,
    )

    options.text("--mel-ref")?.let { path -> melParity(File(path), dataset, pipeline.features) }

    val gainDb = options.double("--gain-db") ?: 0.0
    val noiseSnr = options.double("--noise-snr")
    fun prepare(clip: Clip): ShortArray {
        var pcm = Audio.gain(Audio.readWav(clip.file), gainDb)
        if (noiseSnr != null) pcm = Audio.addNoise(pcm, noiseSnr, seed = clip.id.hashCode().toLong())
        return pcm
    }

    val cacheDir = options.text("--cache")?.let { File(it, "${dataset.name}-${dataset.split}") }
    require(cacheDir == null || (gainDb == 0.0 && noiseSnr == null)) { "--cache holds unmodified audio only" }
    var cacheHits = 0
    fun offlineLogProbs(clip: Clip, pcm: ShortArray, line: HypothesisLine?): ShrotaLogProbs {
        val cacheFile = cacheDir?.let { File(it, "${clip.file.nameWithoutExtension}.lp") }
        cacheFile?.let { readCache(it, tokenizer.size) }?.let {
            cacheHits++
            return it
        }
        val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
        val frames = ShrotaFeatures.frameCount(pcm.size)
        val mel = FloatArray(frames * ShrotaFeatures.NUM_MELS)
        var started = System.nanoTime()
        pipeline.features.compute(floats, floats.size, 0, frames, mel, 0)
        line?.featuresMs = ms(started)
        started = System.nanoTime()
        val logProbs = model.logProbs(mel, frames)
        line?.decodeMs = ms(started)
        cacheFile?.let { writeCache(it, logProbs) }
        return logProbs
    }

    if (options.has("--tune")) {
        require(dataset.split == "dev") { "decoder weights may only be tuned on a dev split, not '${dataset.split}'" }
        tune(clips, tokenizer, rules, lexicon) { clip -> offlineLogProbs(clip, prepare(clip), null) }
        model.close()
        return
    }

    if (options.has("--tune-vad")) {
        require(dataset.split == "dev") {
            "the speech detector may only be tuned on a dev split, not '${dataset.split}'"
        }
        tuneVad(clips, model, pipeline, options.text("--vad-set") ?: "all")
        model.close()
        return
    }

    val scenarios = (options.text("--scenarios") ?: "normal").split(",").toSet()
    val runLive = !options.has("--no-live")
    // --live-only: the shipped live path alone, for the text stage. Nothing else is decoded.
    val liveOnly = options.has("--live-only")
    require(!liveOnly || (runLive && scenarios == setOf("normal"))) { "--live-only runs the normal live scenario" }
    require(textStage == null || (runLive && "normal" in scenarios)) {
        "--text-stage works on the live segments: do not combine it with --no-live"
    }
    val micGapSamples = (options.double("--main-mic-gap-ms") ?: loadMs).toInt() * 16
    val mainChunk = 1600 // main's controller read 100 ms chunks
    val newChunk = ShrotaRecognizer.CAPTURE_CHUNK

    // Warm up the JIT and the runtime on a few clips; none of this is reported.
    for (clip in clips.take(3)) {
        val pcm = prepare(clip)
        if (!liveOnly) pipeline.decoder.decode(offlineLogProbs(clip, pcm, null))
        if (runLive) {
            if (!liveOnly) pipeline.simulate(pipeline.mainRecognizer(), pcm, mainChunk, 0, record = false)
            pipeline.simulate(pipeline.newRecognizer(), pcm, newChunk, 0, record = false)
        }
    }
    cacheHits = 0

    val raw = Score("raw model, greedy CTC (offline, whole clip)")
    val boundary = Score("main offline: greedy + boundary rules")
    val improved = Score("new offline: lexicon decoder + boundary rules")
    val upstreamScore = Score("upstream JavaScript reference (its default: greedy + its boundary rules)")
    val liveMain = Score("main live: 12 s segments, greedy (100 ms chunks)")
    val liveNew = Score("new live: word-boundary splits, lexicon decoder (50 ms chunks)")
    val grammarScore = Score("new live + text stage, words only (stage grammar)")
    val punctScore = Score("new live + text stage as committed (stage punct; marks are removed for this table)")
    val immediateCold = Score("main live, speech starts at the tap, cold: microphone opens after the model loaded")
    val immediateWarm = Score("main live, speech starts at the tap, model already loaded")
    val immediateNew = Score("new live, speech starts at the tap: microphone opens at once, audio waits for the model")
    val pausesMain = Score("main live, two clips with a 1.5 s pause")
    val pausesNew = Score("new live, two clips with a 1.5 s pause")
    var pausePairs = 0
    var pausesFound = 0
    var forcedMainApprox = 0
    var forcedNew = 0
    var liveSegmentsMain = 0
    var liveSegmentsNew = 0
    var postMsTotal = 0.0
    var audioSec = 0.0
    var featureMsTotal = 0.0
    var inferMsTotal = 0.0
    var decoderMsTotal = 0.0
    var liveMainMs = 0.0
    var liveNewMs = 0.0
    val lines = ArrayList<HypothesisLine>()
    val mainLines = ArrayList<HypothesisLine>()
    val printCount = options.int("--print", 0)
    val cpuStart = Machine.cpuSeconds()
    val wallStart = System.nanoTime()

    for ((index, clip) in clips.withIndex()) {
        val pcm = prepare(clip)
        val seconds = pcm.size / Audio.RATE.toDouble()
        audioSec += seconds
        val reference = clip.scoringRef
        val line = HypothesisLine(dataset, clip, seconds)
        val mainLine = HypothesisLine(dataset, clip, seconds)

        var rawText = ""
        var decoderText = ""
        if (!liveOnly) {
            val logProbs = offlineLogProbs(clip, pcm, line)
            featureMsTotal += line.featuresMs
            inferMsTotal += line.decodeMs
            rawText = tokenizer.greedyText(logProbs)
            val boundaryText = rules.apply(rawText)
            val started = System.nanoTime()
            decoderText = rules.apply(pipeline.decoder.decode(logProbs))
            val decoderMs = ms(started)
            decoderMsTotal += decoderMs
            line.decodeMs += decoderMs
            mainLine.featuresMs = line.featuresMs
            mainLine.decodeMs = line.decodeMs - decoderMs
            raw.add(reference, rawText)
            boundary.add(reference, boundaryText)
            line.stages["raw"] = rawText
            line.stages["boundary"] = boundaryText
            mainLine.stages["raw"] = rawText
            mainLine.stages["boundary"] = boundaryText
            if (lexicon != null) {
                improved.add(reference, decoderText)
                line.stages["decoder"] = decoderText
            }
            upstream?.get(clip.id)?.let {
                upstreamScore.add(reference, it)
                line.stages["upstream"] = it
                mainLine.stages["upstream"] = it
            }
        }

        var mainText = ""
        var newText = ""
        if (runLive && "normal" in scenarios) {
            if (!liveOnly) {
                val main = pipeline.simulate(pipeline.mainRecognizer(), pcm, mainChunk, 0, record = false)
                mainText = main.text
                liveMain.add(reference, mainText)
                liveMainMs += main.totalMs
                liveSegmentsMain += main.segments.size
                if (pcm.size > 12 * Audio.RATE) forcedMainApprox++
                mainLine.stages["live"] = mainText
                mainLine.liveTotalMs = main.totalMs
            }
            val new = pipeline.simulate(pipeline.newRecognizer(), pcm, newChunk, 0, record = true)
            newText = new.text
            liveNew.add(reference, newText)
            liveNewMs += new.totalMs
            liveSegmentsNew += new.segments.size
            forcedNew += new.forcedSplits
            line.liveTotalMs = new.totalMs
            // Stage live is what the recognizer emits. The text stage never changes it.
            line.stages["live"] = newText
            line.liveSegments = new.segments
            if (textStage != null) {
                val postStarted = System.nanoTime()
                val committed = textStage.commit(new.segments)
                line.postMs = ms(postStarted)
                postMsTotal += line.postMs
                line.stages["grammar"] = committed.words
                line.stages["punct"] = committed.text
                grammarScore.add(reference, committed.words)
                punctScore.add(reference, committed.text)
            }
        }
        if (runLive && "immediate" in scenarios) {
            // The user speaks the moment the button is pressed: no silence before the first word.
            val fromOnset = pcm.copyOfRange(Audio.speechOnset(pcm), pcm.size)
            val late = fromOnset.copyOfRange(min(micGapSamples, fromOnset.size), fromOnset.size)
            immediateCold.add(reference, pipeline.simulate(pipeline.mainRecognizer(), late, mainChunk, 0, false).text)
            val warm = pipeline.simulate(pipeline.mainRecognizer(), fromOnset, mainChunk, 0, false)
            immediateWarm.add(reference, warm.text)
            immediateNew.add(
                reference, pipeline.simulate(pipeline.newRecognizer(), fromOnset, newChunk, micGapSamples, false).text,
            )
        }
        if (runLive && "pauses" in scenarios && index % 2 == 1) {
            val previous = clips[index - 1]
            val joined = Audio.concat(prepare(previous), (1.5 * Audio.RATE).toInt(), pcm)
            val joinedRef = previous.scoringRef + " " + reference
            val new = pipeline.simulate(pipeline.newRecognizer(), joined, newChunk, 0, false)
            pausesMain.add(joinedRef, pipeline.simulate(pipeline.mainRecognizer(), joined, mainChunk, 0, false).text)
            pausesNew.add(joinedRef, new.text)
            pausePairs++
            if (new.segments.any { !it.forcedSplit && it.silenceBeforeMs >= 1500 }) pausesFound++
        }
        lines.add(line)
        mainLines.add(mainLine)
        if (index < printCount) {
            println("${clip.id}\n  ref    : $reference\n  raw    : $rawText\n  decoder: $decoderText")
            if (runLive && "normal" in scenarios) println("  live(main): $mainText\n  live(new) : $newText")
        }
        if ((index + 1) % 50 == 0) System.err.println("  ${index + 1}/${clips.size} clips")
    }
    val wallSec = (System.nanoTime() - wallStart) / 1e9
    val cpuSec = Machine.cpuSeconds() - cpuStart
    model.close()
    val rssAfterClose = Machine.rssMb(peak = false)
    val peakRss = Machine.rssMb(peak = true)

    val timed = cacheHits == 0
    val offlineRtf = (featureMsTotal + inferMsTotal + decoderMsTotal) / 1000 / audioSec
    val scores = ArrayList<Score>()
    upstream?.let { scores.add(upstreamScore) }
    if (!liveOnly) {
        scores.add(raw)
        scores.add(boundary)
        if (lexicon != null) scores.add(improved)
    }
    if (runLive && "normal" in scenarios) scores += if (liveOnly) listOf(liveNew) else listOf(liveMain, liveNew)
    if (textStage != null) scores += listOf(grammarScore, punctScore)
    if (runLive && "immediate" in scenarios) scores += listOf(immediateCold, immediateWarm, immediateNew)
    if (runLive && "pauses" in scenarios) scores += listOf(pausesMain, pausesNew)

    println("---")
    println("machine: ${Machine.describe()}")
    println("dataset: ${dataset.name} ${dataset.split} (${dataset.version}), clips=${clips.size}," +
        " audio=${"%.1f".format(audioSec)} s, reference words=${scores.first().words}")
    val noiseLabel = noiseSnr?.let { "SYNTHETIC white noise, SNR $it dB" } ?: "none"
    println("threads=$threads gain=$gainDb dB noise=$noiseLabel" +
        " lexicon=${lexiconFile?.name ?: "none"} text-stage=${textStage?.describe() ?: "none"}")
    println("scoring: corpus level (total errors / total reference words), reference = the dataset's normalized" +
        " column, both sides NFC, punctuation and symbols removed (benchmarks/shrota/README.md)")
    println()
    println(Score.HEADER)
    for (score in scores) println(score.row())
    println()
    println("cold model load: ${"%.0f".format(loadMs)} ms;" +
        " resident memory before load ${"%.0f".format(rssBeforeLoad)} MB," +
        " after load ${"%.0f".format(rssAfterLoad)} MB, after close ${"%.0f".format(rssAfterClose)} MB," +
        " peak ${"%.0f".format(peakRss)} MB (whole JVM, not comparable to Android)")
    if (liveOnly) {
        println("offline timings: NOT_MEASURED (--live-only)")
    } else if (timed) {
        println("offline real-time factor: features ${"%.4f".format(featureMsTotal / 1000 / audioSec)}," +
            " inference ${"%.4f".format(inferMsTotal / 1000 / audioSec)}," +
            " lexicon decoder ${"%.5f".format(decoderMsTotal / 1000 / audioSec)}, total ${"%.4f".format(offlineRtf)}")
    } else {
        println("offline timings: NOT_MEASURED (log-probabilities came from --cache)")
    }
    if (runLive && "normal" in scenarios) {
        val mainRtf = if (liveOnly) "not run" else "%.4f".format(liveMainMs / 1000 / audioSec)
        println("live real-time factor incl. previews: main $mainRtf," +
            " new ${"%.4f".format(liveNewMs / 1000 / audioSec)}")
        println("new live preview decode: ${pipeline.previewMs.summary()}")
        println("new live finalize decode: ${pipeline.finalizeMs.summary()}")
        println("segments: main $liveSegmentsMain, new $liveSegmentsNew; forced splits: new $forcedNew," +
            " clips longer than main's 12 s segment: $forcedMainApprox")
        if (textStage != null) {
            println("text stage: ${"%.0f".format(postMsTotal)} ms in total," +
                " ${"%.2f".format(postMsTotal / maxOf(liveSegmentsNew, 1))} ms per segment")
        }
    }
    if (runLive && "immediate" in scenarios) {
        println("immediate-speech simulation: main on a cold start loses the first ${micGapSamples / 16} ms" +
            " (the model load time; the time AudioRecord itself needs to start is NOT_MEASURED and not included)")
    }
    if (pausePairs > 0) {
        println("pause simulation: $pausesFound of $pausePairs pauses reported as silenceBeforeMs >= 1500")
    }
    println("process CPU ${"%.0f".format(cpuSec)} s over ${"%.0f".format(wallSec)} s wall for the measured clips")

    options.text("--hyp-out")?.let { path -> writeLines(File(path), lines) }
    options.text("--hyp-main-out")?.let { path -> writeLines(File(path), mainLines) }
    options.text("--run-info")?.let { path ->
        val info = buildJsonObject {
            put("machine", Machine.describe())
            put("threads", threads)
            put("model_sha256", Machine.sha256(File(packDir, "model.int8.onnx")))
            put("tokenizer_sha256", Machine.sha256(File(packDir, "tokenizer.json")))
            put("cmvn_sha256", Machine.sha256(File(packDir, "cmvn.json")))
            put("boundary_rules_sha256", Machine.sha256(File(rulesPath)))
            lexiconFile?.let { put("lexicon_sha256", Machine.sha256(it)) }
            options.text("--lm")?.let { spec ->
                put("language_model", spec.removePrefix("akshar:").split('+').joinToString("+") { File(it).name })
            }
            put("git_commit", System.getenv("SHROTA_BENCH_GIT_COMMIT") ?: "unknown")
            put("dataset", dataset.name)
            put("split", dataset.split)
            put("dataset_version", dataset.version)
            put("clips", clips.size)
            put("audio_sec", audioSec)
            put("cold_load_ms", loadMs)
            put("peak_rss_mb", peakRss)
            put("rss_before_load_mb", rssBeforeLoad)
            put("rss_after_load_mb", rssAfterLoad)
            put("rss_after_close_mb", rssAfterClose)
            put("cpu_seconds", cpuSec)
            put("wall_seconds", wallSec)
            if (timed && !liveOnly) put("rtf", offlineRtf)
            if (timed && !liveOnly) put("rtf_features", featureMsTotal / 1000 / audioSec)
            if (timed && !liveOnly) put("rtf_inference", inferMsTotal / 1000 / audioSec)
            if (runLive && "normal" in scenarios) {
                if (!liveOnly) put("rtf_live_main", liveMainMs / 1000 / audioSec)
                put("rtf_live", liveNewMs / 1000 / audioSec)
                // Without previews there is nothing to report, and NaN is not valid JSON.
                if (pipeline.previews) {
                    put("preview_ms_p50", pipeline.previewMs.percentile(0.5))
                    put("preview_ms_p95", pipeline.previewMs.percentile(0.95))
                }
                put("finalize_ms_p50", pipeline.finalizeMs.percentile(0.5))
                put("finalize_ms_p95", pipeline.finalizeMs.percentile(0.95))
            }
            if (runLive && "normal" in scenarios) {
                put("live_segments", liveSegmentsNew)
                put("live_forced_splits", forcedNew)
            }
            if (textStage != null) {
                put("text_stage", textStage.describe())
                put("post_ms_total", postMsTotal)
            }
            put("gain_db", gainDb)
            noiseSnr?.let { put("synthetic_noise_snr_db", it) }
            put("command", System.getenv("SHROTA_BENCH_COMMAND") ?: args.joinToString(" "))
            put("note", "Desktop JVM run. Not an Android measurement.")
            putJsonObject("scores") {
                for (score in scores) putJsonObject(score.label) {
                    put("wer", score.wer)
                    put("cer", score.cer)
                    put("words", score.words)
                    put("word_errors", score.wordErrors)
                    put("boundary_only_error_words", score.boundaryOnlyWords)
                    put("first_word_ok", score.firstWordOk)
                    put("last_word_ok", score.lastWordOk)
                    put("clips", score.clips)
                }
            }
        }
        File(path).absoluteFile.parentFile.mkdirs()
        File(path).writeText(info.toString() + "\n")
    }
}

private fun writeLines(file: File, lines: List<HypothesisLine>) {
    file.absoluteFile.parentFile.mkdirs()
    file.bufferedWriter().use { out ->
        for (line in lines) {
            out.write(line.toJson().toString())
            out.newLine()
        }
    }
}

/** Decoder weight grid on cached offline log-probabilities. Dev split only (checked by the caller). */
private fun tune(
    clips: List<Clip>,
    tokenizer: ShrotaTokenizer,
    rules: ShrotaBoundaryRules,
    lexicon: ShrotaLexicon?,
    logProbs: (Clip) -> ShrotaLogProbs,
) {
    val all = clips.map { it to logProbs(it) }
    fun run(label: String, decode: (ShrotaLogProbs) -> String) {
        val score = Score(label)
        for ((clip, lp) in all) score.add(clip.scoringRef, decode(lp))
        println(score.row())
    }
    println(Score.HEADER)
    run("greedy") { tokenizer.greedyText(it) }
    run("greedy + boundary rules") { rules.apply(tokenizer.greedyText(it)) }
    run("beam, no lexicon, no penalty") {
        rules.apply(ShrotaLexiconDecoder(tokenizer, null, ShrotaDecoderConfig(illFormedPenalty = 0f)).decode(it))
    }
    for (penalty in listOf(1f, 2f, 4f)) run("beam, no lexicon, ill-formed penalty $penalty") {
        rules.apply(ShrotaLexiconDecoder(tokenizer, null, ShrotaDecoderConfig(illFormedPenalty = penalty)).decode(it))
    }
    if (lexicon == null) return
    for (bonus in listOf(0.05f, 0.1f, 0.15f, 0.2f, 0.25f, 0.3f, 0.45f)) for (penalty in listOf(0f, 2f)) {
        val decoder = ShrotaLexiconDecoder(
            tokenizer, lexicon, ShrotaDecoderConfig(knownWordBonus = bonus, illFormedPenalty = penalty),
        )
        run("lexicon bonus $bonus per character, ill-formed penalty $penalty") { rules.apply(decoder.decode(it)) }
    }
    for (beam in listOf(2, 4, 16)) {
        val decoder = ShrotaLexiconDecoder(tokenizer, lexicon, ShrotaDecoderConfig(beamWidth = beam))
        run("shipped weights, beam width $beam") { rules.apply(decoder.decode(it)) }
    }
}

/**
 * Speech detector grid. Every clip is played clean, quieter, and with SYNTHETIC noise, followed by
 * two seconds without speech, through the live recognizer with each candidate setting. Reported per
 * setting and condition: word error rate, and how often the end of speech was found before the
 * audio ran out ("end found"). The whole-clip row is the same audio decoded without any speech
 * detector, which is the best a detector can reach. Dev split only (checked by the caller).
 */
private fun tuneVad(clips: List<Clip>, model: ShrotaOrtModel, pipeline: Pipeline, which: String) {
    class Condition(val name: String, val gainDb: Double, val snrDb: Double?, val varying: Boolean)
    val conditions = listOf(
        Condition("clean", 0.0, null, false),
        Condition("quiet -20 dB", -20.0, null, false),
        Condition("quiet -30 dB", -30.0, null, false),
        Condition("noise 20 dB", 0.0, 20.0, false),
        Condition("noise 10 dB", 0.0, 10.0, false),
        Condition("noise 5 dB", 0.0, 5.0, false),
        Condition("varying noise 10 dB", 0.0, 10.0, true),
    )
    val base = pipeline.recognizerConfig
    fun config(on: Float, off: Float, steady: Float, minRms: Float) = "on $on off $off steady $steady min $minRms" to
        base.copy(speechOnRatio = on, speechOffRatio = off, steadyNoiseRatio = steady, minSpeechRms = minRms)
    val configs = when (which) {
        "shipped" -> listOf("shipped" to base)
        else -> listOf(
            config(3f, 3f, 2.5f, 0.002f),
            config(2f, 1.4f, 1.5f, 0.002f),
            config(2f, 1.4f, 1.5f, 0.001f),
            config(2f, 1.4f, 1.5f, 0.0005f),
            config(1.6f, 1.3f, 1.5f, 0.0005f),
            config(2.5f, 1.5f, 1.5f, 0.0005f),
            config(2f, 1.4f, 2f, 0.0005f),
        )
    }
    val tail = 2 * Audio.RATE
    val chunk = ShrotaRecognizer.CAPTURE_CHUNK
    val whole = conditions.map { Score(it.name) }
    val scores = configs.map { conditions.map { c -> Score(c.name) } }
    val endFound = configs.map { IntArray(conditions.size) }
    val segments = configs.map { IntArray(conditions.size) }
    val buffer = ShortArray(chunk)
    for ((index, clip) in clips.withIndex()) {
        val original = Audio.readWav(clip.file)
        for ((c, condition) in conditions.withIndex()) {
            val quiet = Audio.gain(original, condition.gainDb)
            val pcm = if (condition.snrDb == null) quiet.copyOf(quiet.size + tail) else {
                Audio.addNoise(quiet, condition.snrDb, clip.id.hashCode().toLong(), condition.varying, tail)
            }
            val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
            val frames = ShrotaFeatures.frameCount(pcm.size)
            val mel = FloatArray(frames * ShrotaFeatures.NUM_MELS)
            pipeline.features.compute(floats, floats.size, 0, frames, mel, 0)
            whole[c].add(clip.scoringRef, pipeline.rules.apply(pipeline.decoder.decode(model.logProbs(mel, frames))))
            for ((k, entry) in configs.withIndex()) {
                val recognizer = ShrotaRecognizer(
                    model, pipeline.features, pipeline.tokenizer, pipeline.rules, entry.second, pipeline.decoder,
                )
                val texts = ArrayList<String>()
                var offset = 0
                while (offset < pcm.size) {
                    val n = min(chunk, pcm.size - offset)
                    System.arraycopy(pcm, offset, buffer, 0, n)
                    offset += n
                    recognizer.accept(buffer, n)
                    val result = recognizer.step(allowPartial = false)
                    if (result is ShrotaResult.Final && result.text.isNotEmpty()) texts.add(result.text)
                }
                val last = recognizer.finish().text
                if (last.isEmpty()) endFound[k][c]++ else texts.add(last)
                segments[k][c] += texts.size
                scores[k][c].add(clip.scoringRef, texts.joinToString(" "))
            }
        }
        if ((index + 1) % 20 == 0) System.err.println("  ${index + 1}/${clips.size} clips")
    }
    println("speech detector grid, ${clips.size} clips; noise is SYNTHETIC white noise")
    println("each cell: WER % / end of speech found % / segments")
    println("| Setting | " + conditions.joinToString(" | ") { it.name } + " |")
    println("| --- |" + " --- |".repeat(conditions.size))
    println("| whole clip, no detector | " + whole.joinToString(" | ") { "%.2f".format(it.wer) } + " |")
    for ((k, entry) in configs.withIndex()) {
        val cells = conditions.indices.joinToString(" | ") { c ->
            "%.2f / %.0f / %d".format(scores[k][c].wer, 100.0 * endFound[k][c] / clips.size, segments[k][c])
        }
        println("| ${entry.first} | $cells |")
    }
}

/** Numeric parity of the Kotlin features against a float32 mel dump from a reference pipeline. */
private fun melParity(reference: File, dataset: Dataset, features: ShrotaFeatures) {
    val ref = ByteBuffer.wrap(reference.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    val name = reference.name.removePrefix("mel_").removeSuffix(".f32")
    val clip = dataset.clips.first { it.file.name.contains(name) }
    val pcm = Audio.readWav(clip.file)
    val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
    val frames = ShrotaFeatures.frameCount(pcm.size)
    val mel = FloatArray(frames * ShrotaFeatures.NUM_MELS)
    features.compute(floats, floats.size, 0, frames, mel, 0)
    var maxDiff = 0f
    for (i in 0 until min(mel.size, ref.remaining())) maxDiff = maxOf(maxDiff, abs(mel[i] - ref.get(i)))
    println("mel parity $name: frames=$frames refFrames=${ref.remaining() / 80} maxAbsDiff=$maxDiff")
}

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
 * Decoder lab: decoder experiments on stored acoustic output.
 *
 * `capture` runs the shipped live recognizer once and stores every final decode request it makes
 * (ShrotaBenchAsrStore.kt). Every other command replays the shipped decoder, in any configuration,
 * on that store, so an experiment over a whole split takes seconds. Only `capture` may touch a
 * held-out split; everything that decodes or scores refuses it.
 *
 * Numbers from this tool are desktop or single-board-computer numbers. They are never Android
 * numbers. Usage: see benchmarks/shrota/README.md
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaCoreLexicon
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDecodeRequest
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDecoderConfig
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaFeatures
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaHypothesis
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLexicon
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLexiconDecoder
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaModelPack
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaOrtModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPartialWord
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPrefixBound
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaRecognizer
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaRecognizerConfig
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaResult
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegmentDecoder
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaTokenizer
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVocabularyBound
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.numbers.NepaliNumberEngine
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.NepaliLanguageModel
import java.io.File
import kotlin.math.ln
import kotlin.math.min

private const val LAB_USAGE = """usage: ShrotaDecoderLab <command> --pack <dir> --rules <json> --lexicon <akd> [options]

  capture --dataset <spec> --store <dir> [--threads N] [--max-seg-s S] [--limit N]
          Runs the shipped live recognizer (no previews) and stores what it hands to the decoder.
          The only command allowed on a held-out split; it prints counts, never text or scores.
  verify  --store <dir> [--config <spec>]
          Replays the decoder on the store and compares with the stored live text. Give the settings the
          store was made with when the shipped ones have changed since (`share=0,morph=lenient`).
  oracle  --store <dir> --dataset <spec> [--beams 8,16,32,64] [--config <spec>]
          Oracle error rate of the N best hypotheses, and how many reference words they contain.
  eval    --store <dir> --dataset <spec> --config <name>:<spec> [--config ...] [--lm <model>]
          [--half A|B] [--examples N] [--hyp-dir <dir>]
          Scores every configuration; the first one is the baseline for harmful and helpful changes.
  grid    --store <dir> --dataset <spec> --base <spec> --vary <key>=<v1>:<v2>... [--vary ...] [--lm <model>]
          Word error rate of every combination on half A, half B and the whole split.
  time    --store <dir> --config <name>:<spec> [--config ...] [--lm <model>] [--passes N]
          Decode time per second of audio and per segment.
  names   --store <dir> --dataset <spec> --base <spec> [--lm <model>] [--boosts 0.1:0.2:0.4]
          User word boost: reference words unknown to lexicon and model are put on a user list.
  live    --dataset <spec> --config <name>:<spec> [--lm <model>] [--threads N] [--stride K]
          The whole live pipeline with the acoustic model, previews on: real-time factor and latency.
  models  --store <dir> --dataset <spec> --sets <file> [--model-root <dir>] [--alphas a:b] [--betas a:b]
          [--with <spec>] [--passes N]
          One row per named model set of the file (`name | licence class | model`, where model is `none`
          or what --lm takes, paths relative to --model-root): the shipped settings with that model, and
          the fusion weights chosen on one half of the split and read on the other.
  deletions --store <dir> --dataset <spec> --config <before> --config <after> [--lm <model>] [--top N]
          Which reference words the second configuration drops that the first one wrote, sorted by
          length, place, frequency and neighbours, and which words it inserts.
  nbest   --store <dir> --config <spec> [--config <spec> ...] --out <dir> [--top N] [--lm <model>]
          The N best alternatives of every segment with their scores and how the number engine reads
          them, one file per configuration, for studying a decision rule.
  batch   --script <file> [options shared by every line]
          One command per line of the file (`# comment` lines are skipped), all in one process, so the
          store, the lexicon and the language model are loaded once.

  --other-lexicon <file>      a second lexicon (.akd or dictionary TSV) to compare with; `lex=other` uses it
  --class-lexicon 1|other     eval: which lexicon sorts reference words into known and unknown
  --lm standin:<counts dir>   the benchmark stand-in n-gram model (ShrotaBenchStandInLm.kt)
  --lm akshar:<file.aklm>[+<file.aklm>...][@w1,w2...]   the keyboard's model files, mapped as the app maps
                              them; several are mixed at run time with the weights stored in the files, or
                              with the weights after `@`
  A decoder <spec> is a comma separated list of key=value, all optional:
    beam tokens floor bonus penalty merge(0|1) alpha beta partial(word|none|ahead) lmfloor
    ralpha rbeta eos infl user ctx pbeam plm(0|1)                decoder settings (ShrotaDecoderConfig)
    lex(0|1|other) morph(strict|lenient) share(1|0) lm(0|1) order(1|2|3) bound(0|1) greedy(0|1) carry(0|1)
                                                        what the decoder is given"""

private class LabOptions(args: List<String>, defaults: LabOptions? = null) {
    private val values = HashMap<String, ArrayList<String>>()

    init {
        defaults?.values?.forEach { (key, list) -> values[key] = ArrayList(list) }
        val given = HashSet<String>()
        var i = 0
        while (i < args.size) {
            val key = args[i]
            require(key.startsWith("--")) { "unexpected argument '$key'" }
            // An option given on this line replaces the shared one; repeating it on the line adds to it.
            if (given.add(key)) values[key] = ArrayList()
            if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                values.getValue(key).add(args[i + 1])
                i += 2
            } else {
                i++
            }
        }
    }

    fun has(key: String) = key in values
    fun text(key: String): String? = values[key]?.lastOrNull()
    fun all(key: String): List<String> = values[key] ?: emptyList()
    fun int(key: String, default: Int): Int = text(key)?.toInt() ?: default
    fun need(key: String): String = text(key) ?: error("missing $key\n$LAB_USAGE")
}

/** One decoder configuration of an experiment: `name:key=value,key=value`. */
private class LabConfig(val name: String, val spec: String) {
    private val map: Map<String, String> = spec.split(',').filter { it.contains('=') }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

    private fun float(key: String): Float? = map[key]?.toFloat()
    private fun flag(key: String, default: Boolean): Boolean = map[key]?.let { it == "1" || it == "true" } ?: default

    val greedy = flag("greedy", false)
    /** `1` the lexicon of `--lexicon`, `0` none, `other` the one of `--other-lexicon`. */
    val lexiconKind: String = (map["lex"] ?: "1").also {
        require(it in setOf("0", "1", "other")) { "lex=$it (0, 1 or other)" }
    }

    /** `morph=lenient` is the older check for unlisted words, which also accepts joined and misspelt forms. */
    val strictMorphology: Boolean = (map["morph"] ?: "strict").let {
        require(it == "strict" || it == "lenient") { "morph=$it (strict or lenient)" }
        it == "strict"
    }

    /** `share=0` gives every favoured word the full bonus, as before the lexicon's tiers reached the decoder. */
    val flatShare = !flag("share", true)
    val useBound = flag("bound", false)

    /** `carry=0` hides the text of the previous segment from the decoder, to measure what context gives. */
    val carryContext = flag("carry", true)
    val order: Int? = map["order"]?.toInt()
    val decoder: ShrotaDecoderConfig = ShrotaDecoderConfig().let { base ->
        base.copy(
            beamWidth = map["beam"]?.toInt() ?: base.beamWidth,
            maxTokensPerFrame = map["tokens"]?.toInt() ?: base.maxTokensPerFrame,
            tokenFloor = float("floor") ?: base.tokenFloor,
            knownWordBonus = float("bonus") ?: base.knownWordBonus,
            illFormedPenalty = float("penalty") ?: base.illFormedPenalty,
            mergeSameText = flag("merge", base.mergeSameText),
            lmWeight = float("alpha") ?: base.lmWeight,
            wordInsertion = float("beta") ?: base.wordInsertion,
            partialWord = when (map["partial"]) {
                null -> base.partialWord
                "word" -> ShrotaPartialWord.AS_WORD
                "none" -> ShrotaPartialWord.NONE
                "ahead" -> ShrotaPartialWord.LOOK_AHEAD
                else -> error("partial=${map["partial"]}")
            },
            lmFloor = float("lmfloor") ?: base.lmFloor,
            rescoreLmWeight = float("ralpha"),
            rescoreWordInsertion = float("rbeta") ?: base.rescoreWordInsertion,
            endOfSentenceWeight = float("eos") ?: base.endOfSentenceWeight,
            inflectionLogProb = float("infl"),
            userWordBonus = float("user") ?: base.userWordBonus,
            numberWordBonus = float("num") ?: base.numberWordBonus,
            mixedDigitPenalty = float("mix") ?: base.mixedDigitPenalty,
            numberRivalMargin = float("rival") ?: base.numberRivalMargin,
            contextMaxSilenceMs = map["ctx"]?.toInt() ?: base.contextMaxSilenceMs,
            previewBeamWidth = map["pbeam"]?.toInt() ?: base.previewBeamWidth,
            previewLanguageModel = flag("plm", base.previewLanguageModel),
        )
    }
    val useLm = flag("lm", decoder.lmWeight != 0f || decoder.rescoreLmWeight != null)

    init {
        val known = setOf(
            "beam", "tokens", "floor", "bonus", "penalty", "merge", "alpha", "beta", "partial", "lmfloor",
            "ralpha", "rbeta", "eos", "infl", "user", "ctx", "pbeam", "plm", "lex", "lm", "order", "bound", "greedy",
            "carry", "share", "morph", "num", "mix", "rival",
        )
        for (key in map.keys) require(key in known) { "unknown decoder setting '$key'" }
    }

    companion object {
        /** `name:key=value,...`, or only the settings, which then are the name too. */
        fun parse(text: String): LabConfig =
            if (text.contains(':')) {
                LabConfig(text.substringBefore(':'), text.substringAfter(':'))
            } else {
                LabConfig(text, text)
            }
    }
}

/** Everything a replay needs that does not depend on the configuration under test. */
private class Lab(options: LabOptions) {
    val packDir = File(options.need("--pack"))
    val tokenizer = ShrotaTokenizer.fromJson(File(packDir, "tokenizer.json").readText())
    val rulesFile = File(options.need("--rules"))
    val rules = ShrotaBoundaryRules.fromJson(rulesFile.readText())
    val lexiconFile = File(options.need("--lexicon"))
    val coreLexicon: NepaliCoreLexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
        bytes = lexiconFile.readBytes(), base = NepaliCoreLexicon.default(), verifyChecksum = true,
    )
    val lexicon: ShrotaLexicon = ShrotaCoreLexicon { coreLexicon }

    /** A second lexicon to compare with (`lex=other`): a binary `.akd` file or a dictionary TSV. */
    private val otherLexicon: NepaliCoreLexicon? = options.text("--other-lexicon")?.let { path ->
        val file = File(path)
        if (file.name.endsWith(".tsv")) {
            AksharDictionaryLoader.loadNepaliLexicon(file.readText(), base = NepaliCoreLexicon.default())
        } else {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(
                bytes = file.readBytes(), base = NepaliCoreLexicon.default(), verifyChecksum = true,
            )
        }
    }
    private val lexicons = HashMap<String, ShrotaLexicon>()

    /**
     * The decoder's view of a lexicon: `0` none, `1` the shipped one, `other`; strict or lenient morphology;
     * with [flat] every favoured word has the full bonus share.
     */
    fun lexiconOf(kind: String, strict: Boolean = true, flat: Boolean = false): ShrotaLexicon? {
        if (kind == "0") return null
        return lexicons.getOrPut("$kind/$strict/$flat") {
            val core = if (kind == "other") {
                otherLexicon ?: error("lex=other needs --other-lexicon <akd or tsv>")
            } else {
                coreLexicon
            }
            val shipped = ShrotaCoreLexicon(strictMorphology = strict) { core }
            if (!flat) {
                shipped
            } else {
                object : ShrotaLexicon {
                    override fun contains(word: String) = shipped.contains(word)
                    override fun stemOf(word: String) = shipped.stemOf(word)
                }
            }
        }
    }

    /** The lexicon that sorts reference words into known and unknown: listed or a lenient inflection. */
    fun classLexicon(kind: String): ShrotaLexicon = lexiconOf(kind, strict = false) ?: error("lexicon 1 or other")

    var lmLoadMs = 0.0
    var lmHeapMb = 0.0

    /** Build time and heap of the look-ahead index, 0 until a configuration with `bound=1` ran. */
    var boundBuildMs = 0.0
    var boundHeapMb = 0.0
    var lmBytes = 0L
    var lmName = "none"
    var languageModel: NepaliLanguageModel? = null
        private set
    private val lowerOrders = HashMap<Int, NepaliLanguageModel>()
    private var lmSpec: String? = null
    private var bound: ShrotaPrefixBound? = null

    init {
        useModel(options.text("--lm"))
    }

    /** Makes [spec] (what `--lm` takes, or null or `none`) the language model of every later decoder. */
    fun useModel(spec: String?) {
        lowerOrders.clear()
        bound = null
        boundBuildMs = 0.0
        boundHeapMb = 0.0
        languageModel = null
        lmSpec = spec?.takeIf { it != "none" }
        lmName = "none"
        lmLoadMs = 0.0
        lmHeapMb = 0.0
        lmBytes = 0L
        lmSpec?.let { languageModel = loadModel(it, 3) }
    }

    private fun usedHeapMb(): Double {
        repeat(3) { System.gc() }
        val runtime = Runtime.getRuntime()
        return (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0
    }

    private fun filesOf(spec: String): List<File> =
        spec.substringAfter(':').substringBefore('@').split('+').map { File(it) }

    private fun loadModel(spec: String, order: Int): NepaliLanguageModel {
        val kind = spec.substringBefore(':')
        val before = usedHeapMb()
        val started = System.nanoTime()
        val model: NepaliLanguageModel = when (kind) {
            "standin" -> StandInLanguageModel.load(File(spec.substringAfter(':')), order)
            "akshar" -> aksharModel(spec).also { require(order >= it.order) { "order= needs the stand-in model" } }
            else -> error("unknown language model '$spec'")
        }
        if (order == 3) {
            lmLoadMs = (System.nanoTime() - started) / 1e6
            lmHeapMb = usedHeapMb() - before
            val files = filesOf(spec)
            lmBytes = if (kind == "akshar") files.sumOf { it.length() } else 0L
            val weights = (model as? AksharMixtureLanguageModel)?.let { mixture ->
                " weights " + files.indices.joinToString(" / ") { "%.3f".format(mixture.weight(it)) } + ","
            } ?: ""
            lmName = "$kind:${files.joinToString("+") { it.name }} ($weights order ${model.order}," +
                " ${model.vocabularySize} words)"
        }
        return model
    }

    /**
     * The keyboard's own model files: one, or several joined with `+`, which are mixed at run time
     * the way the app mixes licence-separated packs. The files are mapped, not read into the heap.
     */
    private fun aksharModel(spec: String): NepaliLanguageModel {
        val weights = spec.substringAfter('@', "").takeIf { it.isNotEmpty() }
            ?.split(',')?.map { it.toFloat() }?.toFloatArray()
        val models = filesOf(spec).map { AklmFiles.map(it) }
        return if (models.size == 1) models[0] else AksharMixtureLanguageModel.of(models, weights)
    }

    private fun modelFor(config: LabConfig): NepaliLanguageModel? {
        if (!config.useLm) return null
        val full = languageModel ?: error("configuration '${config.name}' needs --lm")
        val order = config.order ?: return full
        if (order >= full.order) return full
        return lowerOrders.getOrPut(order) { loadModel(lmSpec!!, order) }
    }

    private fun boundFor(config: LabConfig): ShrotaPrefixBound? {
        if (!config.useBound) return null
        val full = languageModel ?: error("bound=1 needs --lm")
        bound?.let { return it }
        val before = usedHeapMb()
        val started = System.nanoTime()
        // The keyboard's models get the index the app would build; the stand-in keeps its own.
        val built: ShrotaPrefixBound = if (full is StandInLanguageModel) {
            VocabularyPrefixBound.of(full) { id -> full.unigramLogProb(id) }
        } else {
            ShrotaVocabularyBound.of(full)
        }
        boundBuildMs = (System.nanoTime() - started) / 1e6
        boundHeapMb = usedHeapMb() - before
        bound = built
        return built
    }

    /** The decoder for [config], or null for greedy decoding. */
    fun decoder(config: LabConfig, userWords: ShrotaLexicon? = null): ShrotaSegmentDecoder =
        if (config.greedy) {
            ShrotaSegmentDecoder { request -> tokenizer.greedyText(request.logProbs, 0, request.frames) }
        } else if (config.carryContext) {
            lexiconDecoder(config, userWords)
        } else {
            val inner = lexiconDecoder(config, userWords)
            ShrotaSegmentDecoder { r ->
                inner.decode(
                    ShrotaDecodeRequest(
                        r.logProbs, r.frames, r.isFinal, r.continuation, r.silenceBeforeMs, "", r.endsWithPause,
                    ),
                )
            }
        }

    fun lexiconDecoder(config: LabConfig, userWords: ShrotaLexicon? = null) = ShrotaLexiconDecoder(
        tokenizer, lexiconOf(config.lexiconKind, config.strictMorphology, config.flatShare), config.decoder,
        modelFor(config),
        userWords,
        boundFor(config),
    )

    private val stores = HashMap<String, List<StoredClip>>()
    private val referenceSets = HashMap<String, Map<String, Clip>>()

    fun store(options: LabOptions): List<StoredClip> {
        val dir = File(options.need("--store"))
        val limit = options.int("--limit", Int.MAX_VALUE)
        return stores.getOrPut("${dir.path}#$limit") {
            val meta = AsrStore.meta(dir)
            require(meta.getValue("split").jsonPrimitive.content == "dev") {
                "the store holds the held-out split '${meta.getValue("split").jsonPrimitive.content}':" +
                    " it is for the final measurement and may not be decoded or scored here"
            }
            AsrStore.read(dir, tokenizer.size, limit)
        }
    }

    /** Scoring references of the stored recordings, by audio file name. Development split only. */
    fun references(options: LabOptions): Map<String, Clip> = referenceSets.getOrPut(options.need("--dataset")) {
        val dataset = Datasets.load(options.need("--dataset"))
        require(dataset.split == "dev") { "only a dev split may be scored, not '${dataset.split}'" }
        dataset.clips.associateBy { it.file.name }
    }
}

/** The text one configuration writes for every recording of a store. */
private fun replayAll(
    clips: List<StoredClip>,
    decoder: ShrotaSegmentDecoder,
    rules: ShrotaBoundaryRules,
): List<List<ShrotaSegment>> = clips.map { AsrStore.replay(it, decoder, rules) }

private fun joined(segments: List<ShrotaSegment>): String = segments.joinToString(" ") { it.text }

/** For every reference word: the hypothesis word it was aligned with (itself when right), or null. */
private fun alignedWords(ref: List<String>, hyp: List<String>): Array<String?> {
    val out = arrayOfNulls<String>(ref.size)
    var i = 0
    var j = 0
    for (op in Scoring.align(ref, hyp)) when (op) {
        '=', 'S' -> out[i++] = hyp[j++]
        'D' -> i++
        'I' -> j++
    }
    return out
}

private fun wordsOf(text: String): List<String> = Scoring.words(Scoring.normalize(text))

/** Which half of the development split a recording is in. Sentences, not recordings, are split. */
private class Halves(references: Collection<Clip>) {
    private val sentences = references.map { it.sentenceId ?: it.id }.distinct().sorted()
    private val half = sentences.withIndex().associate { (index, id) -> id to if (index % 2 == 0) "A" else "B" }
    fun of(clip: Clip): String = half.getValue(clip.sentenceId ?: clip.id)
}

private const val CLASS_KNOWN = 0
private const val CLASS_UNKNOWN = 1
private const val CLASS_UNWRITABLE = 2

/** Reference word classes: known to the keyboard's lexicon, not known, or not writable by the model. */
private fun classOf(word: String, lexicon: ShrotaLexicon, tokenizerAlphabet: Set<Char>): Int = when {
    word.any { it !in tokenizerAlphabet } -> CLASS_UNWRITABLE
    lexicon.contains(word) -> CLASS_KNOWN
    else -> CLASS_UNKNOWN
}

private fun alphabetOf(tokenizer: ShrotaTokenizer): Set<Char> {
    val out = HashSet<Char>()
    for (id in 2 until tokenizer.size) for (c in tokenizer.bareText(id)) out.add(c)
    return out
}

private class ClassCounts {
    val total = IntArray(3)
    val right = IntArray(3)
    fun cell(kind: Int): String =
        "%.1f (%d/%d)".format(100.0 * right[kind] / maxOf(total[kind], 1), right[kind], total[kind])
}

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println(LAB_USAGE)
        return
    }
    val options = LabOptions(args.drop(1))
    val lab = Lab(options)
    if (args[0] != "batch") return run(lab, args[0], options)
    for (line in File(options.need("--script")).readLines()) {
        val words = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || words[0].startsWith("#")) {
            if (words.isNotEmpty()) println(line.trim().removePrefix("#").trim().let { "\n## $it\n" })
            continue
        }
        println("\n\$ ${line.trim()}")
        val started = System.nanoTime()
        runCatching { run(lab, words[0], LabOptions(words.drop(1), options)) }
            .onFailure { println("FAILED: ${it::class.simpleName}: ${it.message}") }
        println("(${"%.1f".format((System.nanoTime() - started) / 1e9)} s)")
        System.out.flush()
    }
}

private fun run(lab: Lab, command: String, options: LabOptions) {
    when (command) {
        "capture" -> capture(lab, options)
        "verify" -> verify(lab, options)
        "oracle" -> oracle(lab, options)
        "eval" -> eval(lab, options)
        "grid" -> grid(lab, options)
        "time" -> time(lab, options)
        "names" -> names(lab, options)
        "live" -> live(lab, options)
        "models" -> models(lab, options)
        "deletions" -> deletions(lab, options)
        "nbest" -> nbest(lab, options)
        else -> System.err.println(LAB_USAGE)
    }
}

private fun capture(lab: Lab, options: LabOptions) {
    val dataset = Datasets.load(options.need("--dataset"))
    val heldOut = dataset.split != "dev"
    val dir = File(options.need("--store"))
    val threads = options.int("--threads", 2)
    val clips = dataset.clips.take(options.int("--limit", Int.MAX_VALUE))
    val defaults = ShrotaRecognizerConfig()
    val recognizerConfig = defaults.copy(
        maxSegmentSamples = options.text("--max-seg-s")?.let { (it.toDouble() * Audio.RATE).toInt() }
            ?: defaults.maxSegmentSamples,
    )
    val model = ShrotaOrtModel(File(lab.packDir, "model.int8.onnx").path, threads)
    val features = ShrotaModelPack.featuresFromCmvnJson(File(lab.packDir, "cmvn.json").readText())
    val shipped = ShrotaLexiconDecoder(lab.tokenizer, lab.lexicon, ShrotaDecoderConfig())
    val writer = AsrStoreWriter(dir, lab.tokenizer.size, storeText = !heldOut)
    val chunk = ShrotaRecognizer.CAPTURE_CHUNK
    val buffer = ShortArray(chunk)
    var audioSec = 0.0
    var forced = 0
    val started = System.nanoTime()
    for ((index, clip) in clips.withIndex()) {
        val pcm = Audio.readWav(clip.file)
        val capturing = CapturingDecoder(shipped)
        val recognizer = ShrotaRecognizer(model, features, lab.tokenizer, lab.rules, recognizerConfig, capturing)
        val texts = ArrayList<String>()
        fun take(result: ShrotaResult.Final) {
            if (result.text.isEmpty()) return
            if (result.forcedSplit) forced++
            texts.add(result.text)
        }
        var offset = 0
        while (offset < pcm.size) {
            val n = min(chunk, pcm.size - offset)
            System.arraycopy(pcm, offset, buffer, 0, n)
            offset += n
            recognizer.accept(buffer, n)
            val result = recognizer.step(allowPartial = false)
            if (result is ShrotaResult.Final) take(result)
        }
        take(recognizer.finish())
        val seconds = pcm.size / Audio.RATE.toDouble()
        audioSec += seconds
        writer.add(clip, seconds, texts.joinToString(" "), capturing.captured)
        if ((index + 1) % 50 == 0) System.err.println("  ${index + 1}/${clips.size} clips")
    }
    model.close()
    val wallSec = (System.nanoTime() - started) / 1e9
    writer.finish(
        buildJsonObject {
            put("schema", AsrStore.SCHEMA)
            put("dataset", dataset.name)
            put("split", dataset.split)
            put("dataset_version", dataset.version)
            put("held_out", heldOut)
            put("vocab", lab.tokenizer.size)
            put("clips", writer.clips)
            put("segments", writer.segments)
            put("frames", writer.totalFrames)
            put("audio_sec", audioSec)
            put("forced_splits", forced)
            put("threads", threads)
            put("chunk_samples", chunk)
            put("max_segment_samples", recognizerConfig.maxSegmentSamples)
            put("recognizer", recognizerConfig.toString())
            put("decoder", ShrotaDecoderConfig().toString())
            put("model_sha256", Machine.sha256(File(lab.packDir, "model.int8.onnx")))
            put("tokenizer_sha256", Machine.sha256(File(lab.packDir, "tokenizer.json")))
            put("cmvn_sha256", Machine.sha256(File(lab.packDir, "cmvn.json")))
            put("boundary_rules_sha256", Machine.sha256(lab.rulesFile))
            put("lexicon_sha256", Machine.sha256(lab.lexiconFile))
            put("git_commit", System.getenv("SHROTA_BENCH_GIT_COMMIT") ?: "unknown")
            put("machine", Machine.describe())
            put(
                "note",
                "Every final decode request of the shipped live recognizer, previews off. Live text is stored" +
                    " only for a dev split; a held-out split stores its SHA-256 alone.",
            )
        },
    )
    writer.close()
    println("stored ${writer.clips} recordings, ${writer.segments} segments, ${writer.totalFrames} frames," +
        " $forced forced splits, ${"%.1f".format(audioSec)} s of audio in ${"%.0f".format(wallSec)} s" +
        " on ${Machine.describe()}")
    if (heldOut) println("held-out split: nothing was scored and no text was printed or stored")
}

private fun verify(lab: Lab, options: LabOptions) {
    val dir = File(options.need("--store"))
    // Hash comparison only, so this check is also safe on a held-out store.
    val clips = AsrStore.read(dir, lab.tokenizer.size)
    // The stored text was written with the lexicon whose SHA-256 is in meta.json and the decoder
    // settings of that day: `--config` names them when they are not the shipped ones any more.
    val decoder = lab.lexiconDecoder(LabConfig.parse(options.text("--config") ?: "shipped:beam=8"))
    var same = 0
    var segments = 0
    val started = System.nanoTime()
    for (clip in clips) {
        val replayed = AsrStore.replay(clip, decoder, lab.rules)
        segments += clip.segments.size
        if (AsrStore.sha256(joined(replayed)) == clip.liveSha256) same++
    }
    val ms = (System.nanoTime() - started) / 1e6
    println("replay of the shipped decoder: $same of ${clips.size} recordings give exactly the stored live text" +
        " ($segments segments, ${"%.0f".format(ms)} ms)")
    check(same == clips.size) { "replay does not reproduce the stored live stage" }
}

/**
 * The N best alternatives of every segment with their scores, one file per configuration
 * (`<out>/<name>.nbest.jsonl`), for studying a decision rule outside the decoder. Each alternative
 * also says how the number engine reads it. A held-out store is refused by [Lab.store].
 */
private fun nbest(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    // --limit is the number of recordings (Lab.store); the length of each list is --top.
    val limit = options.int("--top", 8)
    val dir = File(options.need("--out"))
    dir.mkdirs()
    for (config in options.all("--config").map { LabConfig.parse(it) }) {
        val decoder = lab.lexiconDecoder(config)
        File(dir, "${config.name}.nbest.jsonl").bufferedWriter().use { out ->
            for (clip in clips) {
                var previous = ""
                val line = buildJsonObject {
                    put("id", clip.id)
                    put("audio_file", clip.audioFile)
                    put("decoder", config.spec)
                    putJsonArray("segments") {
                        for (segment in clip.segments) {
                            val context = decoder.contextOf(
                                ShrotaDecodeRequest(
                                    segment.logProbs, segment.frames, true, segment.continuation,
                                    segment.silenceBeforeMs, previous, segment.endsWithPause,
                                ),
                            )
                            val list = decoder
                                .decodeNBest(segment.logProbs, 0, segment.frames, limit, context, segment.endsWithPause)
                            add(
                                buildJsonArray {
                                    for (hypothesis in list) add(
                                        buildJsonObject {
                                            val text = lab.rules.apply(hypothesis.text)
                                            put("text", text)
                                            put("acoustic", hypothesis.acoustic)
                                            put("lexical", hypothesis.lexical)
                                            put("lm", hypothesis.lmLogProb)
                                            put("score", hypothesis.score)
                                            NepaliNumberEngine.valueOf(text)?.let { put("value", it) }
                                            // Counted on the decoder's own words: the bonus is per character.
                                            val numbers = hypothesis.text.split(' ')
                                                .filter { NepaliNumberEngine.isNumberWord(it) }
                                            put("number_words", numbers.size)
                                            put("number_chars", numbers.sumOf { it.length })
                                            val breaks = hypothesis.text.split(' ')
                                                .sumOf { NepaliNumberEngine.digitLetterBreaks(it) }
                                            put("digit_breaks", breaks)
                                        },
                                    )
                                },
                            )
                            previous = list.firstOrNull()?.let { lab.rules.apply(it.text) }?.takeIf { it.isNotEmpty() }
                                ?: previous
                        }
                    }
                }
                out.write(line.toString())
                out.newLine()
            }
        }
        println("nbest: ${config.name} (${config.spec}), ${clips.size} recordings, at most $limit alternatives each")
    }
}

private fun oracle(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val references = lab.references(options)
    val beams = (options.text("--beams") ?: "8,16,32,64").split(',').map { it.toInt() }
    val sizes = listOf(1, 4, 8, 16, 32, 64)
    val base = LabConfig("oracle", options.text("--config") ?: "")
    println("oracle over the N best hypotheses of every segment; settings of the search: '${base.spec}'" +
        " (empty means the shipped decoder)")
    println("| beam | N | oracle WER % | reference words found in some hypothesis % | distinct texts per segment |")
    println("| --- | --- | --- | --- | --- |")
    for (beam in beams) {
        val config = LabConfig("b$beam", (if (base.spec.isEmpty()) "" else base.spec + ",") + "beam=$beam")
        val decoder = lab.lexiconDecoder(config)
        // N-best of every segment once, at the widest list.
        val lists: List<List<List<String>>> = clips.map { clip ->
            var previous = ""
            clip.segments.map { segment ->
                val context = decoder.contextOf(
                    ShrotaDecodeRequest(
                        segment.logProbs, segment.frames, true, segment.continuation, segment.silenceBeforeMs, previous,
                        segment.endsWithPause,
                    ),
                )
                val nbest = decoder
                    .decodeNBest(segment.logProbs, 0, segment.frames, beam, context, segment.endsWithPause)
                    .map { lab.rules.apply(it.text) }
                previous = nbest.firstOrNull { it.isNotEmpty() } ?: previous
                nbest
            }
        }
        var distinct = 0L
        var segments = 0
        for (clip in lists) for (list in clip) {
            distinct += list.size
            segments++
        }
        for (n in sizes.filter { it <= beam }) {
            var errors = 0
            var words = 0
            var found = 0
            for ((index, clip) in clips.withIndex()) {
                val ref = wordsOf(references.getValue(clip.audioFile).scoringRef)
                val options = lists[index].map { it.take(n).ifEmpty { listOf("") } }
                // Start from the best of every segment, then improve one segment at a time.
                val chosen = IntArray(options.size)
                fun text() = wordsOf(options.indices.joinToString(" ") { options[it][chosen[it]] })
                var bestDistance = Scoring.distance(ref, text())
                val hit = BooleanArray(ref.size)
                fun mark() = alignedWords(ref, text()).forEachIndexed { i, word -> if (word == ref[i]) hit[i] = true }
                mark()
                var improved = true
                var rounds = 0
                while (improved && rounds++ < 3) {
                    improved = false
                    for (s in options.indices) {
                        val keep = chosen[s]
                        var bestChoice = keep
                        for (k in options[s].indices) {
                            chosen[s] = k
                            if (rounds == 1) mark()
                            val distance = Scoring.distance(ref, text())
                            if (distance < bestDistance) {
                                bestDistance = distance
                                bestChoice = k
                                improved = true
                            }
                        }
                        chosen[s] = bestChoice
                    }
                }
                errors += bestDistance
                words += ref.size
                found += hit.count { it }
            }
            println("| $beam | $n | %.2f | %.2f | %.1f |".format(
                100.0 * errors / words, 100.0 * found / words, distinct.toDouble() / segments))
        }
    }
}

/** Scores of one configuration against the references, with word classes and a comparison. */
private class Evaluation(
    val config: LabConfig,
    val texts: List<String>,
    val decodeMs: Double,
)

private fun evaluate(
    lab: Lab,
    config: LabConfig,
    clips: List<StoredClip>,
    userWords: ShrotaLexicon? = null,
): Evaluation {
    val decoder = lab.decoder(config, userWords)
    val started = System.nanoTime()
    val texts = replayAll(clips, decoder, lab.rules).map { joined(it) }
    return Evaluation(config, texts, (System.nanoTime() - started) / 1e6)
}

private fun scoreOf(
    label: String,
    clips: List<StoredClip>,
    references: Map<String, Clip>,
    texts: List<String>,
    keep: (Clip) -> Boolean,
): Score {
    val score = Score(label)
    for ((index, clip) in clips.withIndex()) {
        val reference = references.getValue(clip.audioFile)
        if (keep(reference)) score.add(reference.scoringRef, texts[index])
    }
    return score
}

private fun eval(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val references = lab.references(options)
    val halves = Halves(references.values)
    val half = options.text("--half")
    val keep: (Clip) -> Boolean = { half == null || halves.of(it) == half }
    val configs = options.all("--config").map { LabConfig.parse(it) }
    require(configs.isNotEmpty()) { "eval needs at least one --config" }
    val alphabet = alphabetOf(lab.tokenizer)
    val model = lab.languageModel
    val examples = options.int("--examples", 0)
    // Which lexicon sorts reference words into known and unknown: the shipped one, or the open list.
    val classKind = options.text("--class-lexicon") ?: "1"
    val classLexicon = lab.classLexicon(classKind)
    val results = configs.map { evaluate(lab, it, clips) }
    val base = results.first()

    println("machine: ${Machine.describe()}")
    println("store: ${options.need("--store")}, recordings ${clips.count { keep(references.getValue(it.audioFile)) }}" +
        (half?.let { " (half $it of the dev split)" } ?: "") + "; language model: ${lab.lmName}")
    println()
    println(Score.HEADER)
    for (result in results) {
        println(scoreOf("${result.config.name}: ${result.config.spec}", clips, references, result.texts, keep).row())
    }
    println()
    println("Reference words by class: right % (right/total). 'known' and 'unknown' refer to" +
        (if (classKind == "other") " the lexicon of --other-lexicon" else " the keyboard's lexicon") +
        " and morphology; 'not writable' holds a character the acoustic model cannot emit." +
        (if (model != null) " 'outside the language model' are writable words the model does not list." else ""))
    println("| Configuration | known | unknown | not writable | outside the language model |" +
        " right before, wrong now | wrong before, right now | decode ms |")
    println("| --- | --- | --- | --- | --- | --- | --- | --- |")
    val harmful = ArrayList<String>()
    val helpful = ArrayList<String>()
    for (result in results) {
        val classes = ClassCounts()
        var outsideTotal = 0
        var outsideRight = 0
        var worse = 0
        var better = 0
        val last = result === results.last() && result !== base
        for ((index, clip) in clips.withIndex()) {
            val reference = references.getValue(clip.audioFile)
            if (!keep(reference)) continue
            val ref = wordsOf(reference.scoringRef)
            val now = alignedWords(ref, wordsOf(result.texts[index]))
            val before = alignedWords(ref, wordsOf(base.texts[index]))
            for (i in ref.indices) {
                val kind = classOf(ref[i], classLexicon, alphabet)
                val right = now[i] == ref[i]
                classes.total[kind]++
                if (right) classes.right[kind]++
                if (model != null && kind != CLASS_UNWRITABLE && model.wordId(ref[i]) == NepaliLanguageModel.UNKNOWN) {
                    outsideTotal++
                    if (right) outsideRight++
                }
                val wasRight = before[i] == ref[i]
                if (wasRight && !right) {
                    worse++
                    if (last) harmful.add("${ref[i]} -> ${now[i] ?: "(nothing)"}   [${clip.id}]")
                }
                if (!wasRight && right) {
                    better++
                    if (last) helpful.add("${before[i] ?: "(nothing)"} -> ${ref[i]}   [${clip.id}]")
                }
            }
        }
        val outside = if (model == null) "n/a" else {
            "%.1f (%d/%d)".format(100.0 * outsideRight / maxOf(outsideTotal, 1), outsideRight, outsideTotal)
        }
        println("| ${result.config.name} | ${classes.cell(CLASS_KNOWN)} | ${classes.cell(CLASS_UNKNOWN)} |" +
            " ${classes.cell(CLASS_UNWRITABLE)} | $outside | $worse | $better | ${"%.0f".format(result.decodeMs)} |")
    }
    if (examples > 0 && results.size > 1) {
        val name = results.last().config.name
        println()
        println("Right with '${base.config.name}', wrong with '$name' (${harmful.size}; first $examples):")
        harmful.take(examples).forEach { println("  $it") }
        println("Wrong with '${base.config.name}', right with '$name' (${helpful.size}; first $examples):")
        helpful.take(examples).forEach { println("  $it") }
    }
    options.text("--hyp-dir")?.let { dir ->
        for (result in results) {
            writeHypotheses(File(dir, "${result.config.name}.jsonl"), lab, clips, references, result.config)
        }
    }
}

/** A hypothesis file (`akshar.voice.hyp/1`, stage `live` only) for the shared scorer. */
private fun writeHypotheses(
    file: File,
    lab: Lab,
    clips: List<StoredClip>,
    references: Map<String, Clip>,
    config: LabConfig,
) {
    val decoder = lab.decoder(config)
    file.absoluteFile.parentFile.mkdirs()
    file.bufferedWriter().use { out ->
        for (clip in clips) {
            val reference = references.getValue(clip.audioFile)
            val segments = AsrStore.replay(clip, decoder, lab.rules)
            val line = buildJsonObject {
                put("schema", "akshar.voice.hyp/1")
                put("dataset", "fleurs-ne_np")
                put("split", "dev")
                put("id", clip.id)
                put("speaker", JsonNull)
                put("category", JsonNull)
                put("audio_sec", clip.audioSec)
                put("ref_raw", reference.refRaw)
                put("ref_norm", reference.refNorm?.let { JsonPrimitive(it) } ?: JsonNull)
                putJsonObject("stages") { put("live", joined(segments)) }
                putJsonObject("meta") {
                    clip.sentenceId?.let { put("sentence_id", it) }
                    put("audio_file", clip.audioFile)
                    putJsonArray("tags") {}
                    put("live_segments", segmentsToJson(segments))
                    put("decoder", config.spec)
                }
            }
            out.write(line.toString())
            out.newLine()
        }
    }
}

private fun grid(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val references = lab.references(options)
    val halves = Halves(references.values)
    val base = options.need("--base")
    val axes = options.all("--vary").map { it.substringBefore('=') to it.substringAfter('=').split(':') }
    require(axes.isNotEmpty()) { "grid needs --vary" }
    var combos = listOf(emptyList<Pair<String, String>>())
    for ((key, values) in axes) combos = combos.flatMap { combo -> values.map { combo + (key to it) } }
    println("machine: ${Machine.describe()}; language model: ${lab.lmName}")
    println("base: $base")
    println("| " + axes.joinToString(" | ") { it.first } + " | WER % half A | WER % half B | WER % all | CER % all |" +
        " sub / del / ins | decode ms |")
    println("| " + axes.joinToString(" | ") { "---" } + " | --- | --- | --- | --- | --- | --- |")
    for (combo in combos) {
        val spec = (listOf(base) + combo.map { "${it.first}=${it.second}" }).filter { it.isNotEmpty() }
            .joinToString(",")
        val result = evaluate(lab, LabConfig("grid", spec), clips)
        val a = scoreOf("A", clips, references, result.texts) { halves.of(it) == "A" }
        val b = scoreOf("B", clips, references, result.texts) { halves.of(it) == "B" }
        val all = scoreOf("all", clips, references, result.texts) { true }
        val cells = combo.joinToString(" | ") { it.second }
        println("| $cells | %.2f | %.2f | %.2f | %.2f | %d / %d / %d | %.0f |".format(
            a.wer, b.wer, all.wer, all.cer, all.substitutions, all.deletions, all.insertions, result.decodeMs))
    }
}

private fun time(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val passes = options.int("--passes", 5)
    val audioSec = clips.sumOf { it.audioSec }
    val segments = clips.sumOf { it.segments.size }
    println("machine: ${Machine.describe()}")
    println("decode time on stored acoustic output, single thread, $passes timed passes after one warm-up pass;" +
        " ${clips.size} recordings, $segments segments, ${"%.0f".format(audioSec)} s of audio")
    println("language model: ${lab.lmName}, load ${"%.0f".format(lab.lmLoadMs)} ms," +
        " heap ${"%.0f".format(lab.lmHeapMb)} MB (desktop JVM figures)")
    println("| Configuration | ms per second of audio | real-time factor | per segment: mean / p50 / p95 / max ms |")
    println("| --- | --- | --- | --- |")
    for (config in options.all("--config").map { LabConfig.parse(it) }) {
        val perSegment = timeDecoder(lab, config, clips, passes)
        val perSecond = perSegment.total / passes / audioSec
        println("| ${config.name}: ${config.spec} | %.4f | %.6f | %.2f / %.2f / %.2f / %.2f |".format(
            perSecond, perSecond / 1000, perSegment.total / perSegment.count, perSegment.percentile(0.5),
            perSegment.percentile(0.95), perSegment.percentile(1.0)))
    }
    val peakMb = "%.0f".format(Machine.rssMb(peak = true))
    println("peak resident memory of this JVM: $peakMb MB (includes the store in memory)")
}

/**
 * User word boost on real audio. The "user list" is made of reference words that neither the
 * lexicon nor the language model knows (mostly names), so this is a simulation of a user who has
 * added the names they dictate; the list never leaves this command. Half of the eligible words go
 * on the list (targets) and half stay off it (controls), and the list also holds as many words
 * that are never spoken (distractors) so that a boost cannot look free.
 */
private fun names(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val references = lab.references(options)
    val alphabet = alphabetOf(lab.tokenizer)
    val model = lab.languageModel
    val base = options.need("--base")
    val boosts = (options.text("--boosts") ?: "0.1:0.2:0.4:0.8").split(':')
    val eligible = sortedSetOf<String>()
    for (clip in clips) for (word in wordsOf(references.getValue(clip.audioFile).scoringRef)) {
        val unknownToModel = model == null || model.wordId(word) == NepaliLanguageModel.UNKNOWN
        val unknownToLexicon = classOf(word, lab.classLexicon("1"), alphabet) == CLASS_UNKNOWN
        if (word.length >= 4 && unknownToLexicon && unknownToModel) eligible.add(word)
    }
    val ordered = eligible.toList()
    val targets = ordered.filterIndexed { index, _ -> index % 2 == 0 }.toSet()
    val controls = ordered.filterIndexed { index, _ -> index % 2 == 1 }.toSet()
    // Distractors: the control words written backwards syllable-free, i.e. strings nobody says.
    val distractors = controls.map { it.reversed() }.filter { ShrotaLexiconDecoder.illFormedCount(it) == 0 }.toSet()
    val userList = targets + distractors
    val userWords = ShrotaLexicon { it in userList }
    println("machine: ${Machine.describe()}; language model: ${lab.lmName}")
    println("eligible reference words (4+ letters, unknown to lexicon and model): ${ordered.size};" +
        " on the user list: ${targets.size} targets and ${distractors.size} never-spoken distractors;" +
        " ${controls.size} controls stay off the list")
    println("| Configuration | WER % | target words right | control words right | all other words right |" +
        " right before, wrong now | wrong before, right now | distractors written |")
    println("| --- | --- | --- | --- | --- | --- | --- | --- |")
    val specs = ArrayList<Pair<String, String>>()
    specs.add("shipped decoder, no list" to "")
    specs.add("base, no list" to base)
    for (boost in boosts) specs.add("base + user list, bonus $boost per character" to "$base,user=$boost")
    var baseTexts: List<String>? = null
    for ((label, spec) in specs) {
        val result = evaluate(lab, LabConfig(label, spec), clips, userWords)
        if (label == "base, no list") baseTexts = result.texts
        val score = scoreOf(label, clips, references, result.texts) { true }
        val right = IntArray(3)
        val total = IntArray(3)
        var worse = 0
        var better = 0
        var written = 0
        for ((index, clip) in clips.withIndex()) {
            val ref = wordsOf(references.getValue(clip.audioFile).scoringRef)
            val hyp = wordsOf(result.texts[index])
            written += hyp.count { it in distractors }
            val now = alignedWords(ref, hyp)
            val before = baseTexts?.let { alignedWords(ref, wordsOf(it[index])) }
            for (i in ref.indices) {
                val kind = if (ref[i] in targets) 0 else if (ref[i] in controls) 1 else 2
                total[kind]++
                val ok = now[i] == ref[i]
                if (ok) right[kind]++
                if (before != null && kind == 2) {
                    if (before[i] == ref[i] && !ok) worse++
                    if (before[i] != ref[i] && ok) better++
                }
            }
        }
        fun cell(kind: Int) =
            "%.1f%% (%d/%d)".format(100.0 * right[kind] / maxOf(total[kind], 1), right[kind], total[kind])
        val wer = "%.2f".format(score.wer)
        println("| $label | $wer | ${cell(0)} | ${cell(1)} | ${cell(2)} | $worse | $better | $written |")
    }
}

/** The whole live pipeline, acoustic model included, with previews: what a configuration costs. */
private fun live(lab: Lab, options: LabOptions) {
    val dataset = Datasets.load(options.need("--dataset"))
    require(dataset.split == "dev") { "only a dev split may be decoded here, not '${dataset.split}'" }
    val stride = options.int("--stride", 1)
    val clips = dataset.clips.filterIndexed { index, _ -> index % stride == 0 }
        .take(options.int("--limit", Int.MAX_VALUE))
    val threads = options.int("--threads", 2)
    val model = ShrotaOrtModel(File(lab.packDir, "model.int8.onnx").path, threads)
    val features = ShrotaModelPack.featuresFromCmvnJson(File(lab.packDir, "cmvn.json").readText())
    val chunk = ShrotaRecognizer.CAPTURE_CHUNK
    val buffer = ShortArray(chunk)
    println("machine: ${Machine.describe()}; threads $threads; ${clips.size} recordings;" +
        " language model: ${lab.lmName}, load ${"%.0f".format(lab.lmLoadMs)} ms," +
        " heap ${"%.0f".format(lab.lmHeapMb)} MB")
    println("| Configuration | WER % | live real-time factor with previews | decoder share of it |" +
        " preview p50 / p95 / max ms | finalize p50 / p95 / max ms | peak resident MB |")
    println("| --- | --- | --- | --- | --- | --- | --- |")
    for (config in options.all("--config").map { LabConfig.parse(it) }) {
        val inner = lab.decoder(config)
        var decoderNanos = 0L
        val timed = ShrotaSegmentDecoder { request ->
            val started = System.nanoTime()
            val text = inner.decode(request)
            decoderNanos += System.nanoTime() - started
            text
        }
        val score = Score(config.name)
        val preview = Timings()
        val finalize = Timings()
        var totalMs = 0.0
        var audioSec = 0.0
        for (pass in 0..1) {
            // Pass 0 warms up the runtime on a few recordings and is not reported.
            val set = if (pass == 0) clips.take(3) else clips
            if (pass == 1) decoderNanos = 0L
            for (clip in set) {
                val pcm = Audio.readWav(clip.file)
                val recognizer = ShrotaRecognizer(
                    model, features, lab.tokenizer, lab.rules, ShrotaRecognizerConfig(), timed,
                )
                val texts = ArrayList<String>()
                var offset = 0
                while (offset < pcm.size) {
                    val n = min(chunk, pcm.size - offset)
                    System.arraycopy(pcm, offset, buffer, 0, n)
                    offset += n
                    recognizer.accept(buffer, n)
                    val started = System.nanoTime()
                    val result = recognizer.step(allowPartial = true)
                    val ms = (System.nanoTime() - started) / 1e6
                    if (pass == 1) totalMs += ms
                    when (result) {
                        is ShrotaResult.Final -> {
                            if (result.text.isNotEmpty()) texts.add(result.text)
                            if (pass == 1) finalize.add(ms)
                        }
                        is ShrotaResult.Partial -> if (pass == 1) preview.add(ms)
                        ShrotaResult.None -> Unit
                    }
                }
                val started = System.nanoTime()
                val last = recognizer.finish()
                val ms = (System.nanoTime() - started) / 1e6
                if (last.text.isNotEmpty()) texts.add(last.text)
                if (pass == 1) {
                    totalMs += ms
                    finalize.add(ms)
                    audioSec += pcm.size / Audio.RATE.toDouble()
                    score.add(clip.scoringRef, texts.joinToString(" "))
                }
            }
        }
        val row = "| ${config.name}: ${config.spec} | %.2f | %.4f | %.2f%% | %.0f / %.0f / %.0f |" +
            " %.0f / %.0f / %.0f | %.0f |"
        println(row.format(
            score.wer, totalMs / 1000 / audioSec, 100.0 * decoderNanos / 1e6 / totalMs,
            preview.percentile(0.5), preview.percentile(0.95), preview.percentile(1.0),
            finalize.percentile(0.5), finalize.percentile(0.95), finalize.percentile(1.0), Machine.rssMb(peak = true)))
    }
    model.close()
}

/** Decode times of every segment over [passes] timed passes, after one pass that is not timed. */
private fun timeDecoder(lab: Lab, config: LabConfig, clips: List<StoredClip>, passes: Int): Timings {
    val decoder = lab.decoder(config)
    replayAll(clips, decoder, lab.rules)
    val perSegment = Timings()
    repeat(passes) {
        for (clip in clips) {
            var previous = ""
            for (segment in clip.segments) {
                val started = System.nanoTime()
                val raw = decoder.decode(
                    ShrotaDecodeRequest(
                        segment.logProbs, segment.frames, true, segment.continuation, segment.silenceBeforeMs,
                        previous, segment.endsWithPause,
                    ),
                )
                perSegment.add((System.nanoTime() - started) / 1e6)
                if (raw.isNotEmpty()) previous = raw
            }
        }
    }
    return perSegment
}

/** One line of a model set file: `name | licence class | model`. */
private class ModelSet(val name: String, val licence: String, val spec: String)

private fun modelSets(file: File, root: File): List<ModelSet> =
    file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        val cells = line.split('|').map { it.trim() }
        require(cells.size == 3) { "model set line needs `name | licence class | model`: $line" }
        val spec = cells[2]
        if (spec == "none" || !spec.contains(':')) {
            ModelSet(cells[0], cells[1], spec)
        } else {
            // Relative file names are looked up under --model-root, so one list serves any machine.
            val kind = spec.substringBefore(':')
            val weights = spec.substringAfter('@', "").let { if (it.isEmpty()) "" else "@$it" }
            val files = spec.substringAfter(':').substringBefore('@').split('+').joinToString("+") { name ->
                if (File(name).isAbsolute) name else File(root, name).path
            }
            ModelSet(cells[0], cells[1], "$kind:$files$weights")
        }
    }

/** Word counts of one result against the references and against a result to compare with. */
private class WordStats {
    val classes = ClassCounts()
    var outsideTotal = 0
    var outsideRight = 0
    var worse = 0
    var better = 0
}

private fun wordStats(
    lab: Lab,
    clips: List<StoredClip>,
    references: Map<String, Clip>,
    texts: List<String>,
    baseTexts: List<String>,
    model: NepaliLanguageModel?,
): WordStats {
    val stats = WordStats()
    val alphabet = alphabetOf(lab.tokenizer)
    val classLexicon = lab.classLexicon("1")
    for ((index, clip) in clips.withIndex()) {
        val ref = wordsOf(references.getValue(clip.audioFile).scoringRef)
        val now = alignedWords(ref, wordsOf(texts[index]))
        val before = alignedWords(ref, wordsOf(baseTexts[index]))
        for (i in ref.indices) {
            val kind = classOf(ref[i], classLexicon, alphabet)
            val right = now[i] == ref[i]
            stats.classes.total[kind]++
            if (right) stats.classes.right[kind]++
            if (model != null && kind != CLASS_UNWRITABLE && model.wordId(ref[i]) == NepaliLanguageModel.UNKNOWN) {
                stats.outsideTotal++
                if (right) stats.outsideRight++
            }
            val wasRight = before[i] == ref[i]
            if (wasRight && !right) stats.worse++
            if (!wasRight && right) stats.better++
        }
    }
    return stats
}

/**
 * The same measurement for every model set of a list: the settings under test with that model, and
 * the fusion weight and word bonus chosen on one half of the split and read on the other.
 */
private fun models(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val references = lab.references(options)
    val halves = Halves(references.values)
    val setsFile = File(options.need("--sets"))
    val root = options.text("--model-root")?.let { File(it) } ?: setsFile.absoluteFile.parentFile
    val sets = modelSets(setsFile, root)
    val alphas = (options.text("--alphas") ?: "0.1:0.15:0.2:0.25:0.3").split(':')
    val betas = (options.text("--betas") ?: "0.25:0.5:0.75:1").split(':')
    val passes = options.int("--passes", 2)
    val extra = options.text("--with")?.let { ",$it" } ?: ""
    val shipped = ShrotaDecoderConfig.LANGUAGE_MODEL
    // The settings the keyboard uses with a model; --with can change any of them (partial=word,bound=0).
    val ahead = if (shipped.partialWord == ShrotaPartialWord.LOOK_AHEAD) ",partial=ahead,bound=1" else ""
    val shippedSpec = "alpha=${shipped.lmWeight},beta=${shipped.wordInsertion}$ahead$extra"
    val audioSec = clips.sumOf { it.audioSec }

    fun wer(texts: List<String>, half: String?): Score =
        scoreOf(half ?: "all", clips, references, texts) { half == null || halves.of(it) == half }

    lab.useModel(null)
    val plain = evaluate(lab, LabConfig("no model", "beam=8"), clips)
    val summary = ArrayList<String>()
    val tuning = ArrayList<String>()
    for (set in sets) {
        val none = set.spec == "none"
        val loaded = runCatching { lab.useModel(if (none) null else set.spec) }
        if (loaded.isFailure) {
            summary.add("| ${set.name} | ${set.licence} | NOT_MEASURED: ${loaded.exceptionOrNull()?.message} |")
            continue
        }
        val model = lab.languageModel
        val config = LabConfig(set.name, if (none) "beam=8" else shippedSpec)
        val result = evaluate(lab, config, clips)
        val all = wer(result.texts, null)
        val stats = wordStats(lab, clips, references, result.texts, plain.texts, model)
        val timings = timeDecoder(lab, config, clips, passes)
        // Words the model does not list: right without any model, then with this one.
        val outside = if (model == null) {
            "n/a"
        } else {
            val before = wordStats(lab, clips, references, plain.texts, plain.texts, model).outsideRight
            "$before -> ${stats.outsideRight} / ${stats.outsideTotal}"
        }
        val size = if (none) "" else "%,d".format(lab.lmBytes)
        val words = model?.let { "%,d".format(it.vocabularySize) } ?: ""
        val load = if (none) "" else "%.0f".format(lab.lmLoadMs)
        val heap = if (none) "" else "%.1f".format(lab.lmHeapMb)
        val index = if (lab.boundBuildMs > 0.0) "%.0f / %.1f".format(lab.boundBuildMs, lab.boundHeapMb) else "not used"
        summary.add(
            ("| ${set.name} | ${set.licence} | $size | $words | %.2f / %.2f / %.2f | %.2f | %d / %d / %d |" +
                " %d / %d | $outside | %d / %d | %.3f | $load | $heap | $index |").format(
                wer(result.texts, "A").wer, wer(result.texts, "B").wer, all.wer, all.cer,
                all.substitutions, all.deletions, all.insertions,
                stats.classes.right[CLASS_UNKNOWN], stats.classes.total[CLASS_UNKNOWN], stats.worse, stats.better,
                timings.total / passes / audioSec,
            ),
        )
        if (none) continue
        // The grid: every weight and bonus, scored on each half.
        class Cell(val alpha: String, val beta: String, val a: Double, val b: Double, val all: Double)
        val cells = ArrayList<Cell>()
        for (alpha in alphas) for (beta in betas) {
            val texts = evaluate(lab, LabConfig("grid", "alpha=$alpha,beta=$beta$ahead$extra"), clips).texts
            cells.add(Cell(alpha, beta, wer(texts, "A").wer, wer(texts, "B").wer, wer(texts, null).wer))
        }
        // Ties go to the first setting in grid order, which is the lowest weight.
        val bestA = cells.minByOrNull { it.a }!!
        val bestB = cells.minByOrNull { it.b }!!
        val bestAll = cells.minByOrNull { it.all }!!
        tuning.add(
            ("| ${set.name} | ${bestA.alpha}, ${bestA.beta} | %.2f | %.2f |" +
                " ${bestB.alpha}, ${bestB.beta} | %.2f | %.2f |" +
                " ${bestAll.alpha}, ${bestAll.beta} | %.2f | %.2f to %.2f |").format(
                bestA.a, bestA.b, bestB.b, bestB.a, bestAll.all, cells.minOf { it.all }, cells.maxOf { it.all },
            ),
        )
    }
    lab.useModel(options.text("--lm"))

    println("machine: ${Machine.describe()}")
    println("store: ${options.need("--store")}, recordings ${clips.size}; settings with a model: $shippedSpec;" +
        " decode time: single thread, $passes timed passes; load time and heap: desktop JVM, files mapped")
    println("without a model: half A %.2f, half B %.2f".format(wer(plain.texts, "A").wer, wer(plain.texts, "B").wer))
    println()
    println("| Model set | Licence class | Bytes | Words | WER % A / B / all | CER % | sub / del / ins |" +
        " unknown to lexicon: right / total | outside the model: right / total |" +
        " against no model: worse / better | decode ms per s of audio | load ms | heap MB |" +
        " look-ahead index: build ms / heap MB |")
    println("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
    summary.forEach { println(it) }
    println()
    println("Fusion weight and word bonus chosen on one half and read on the other" +
        " (weights ${alphas.joinToString(", ")}; bonuses ${betas.joinToString(", ")}):")
    println("| Model set | best on A | WER % A | read on B | best on B | WER % B | read on A |" +
        " best on all | WER % all | all settings, WER % all |")
    println("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
    tuning.forEach { println(it) }
}

/** Counts of dropped reference words by what they are and where they stand. */
private class DropCounts {
    val rows = LinkedHashMap<String, Int>()
    val words = HashMap<String, Int>()
    fun add(key: String) {
        rows[key] = (rows[key] ?: 0) + 1
    }
}

/**
 * Which reference words a configuration drops. A dropped word is one the alignment marks as deleted;
 * it counts as glued when its letters are at the edge of the neighbouring written word.
 */
private fun deletions(lab: Lab, options: LabOptions) {
    val clips = lab.store(options)
    val references = lab.references(options)
    val configs = options.all("--config").map { LabConfig.parse(it) }
    require(configs.size == 2) { "deletions needs two --config: before and after" }
    val top = options.int("--top", 20)
    val model = lab.languageModel
    val before = evaluate(lab, configs[0], clips)
    val after = evaluate(lab, configs[1], clips)
    val frequent = ln(0.001).toFloat()
    val keys = listOf(
        "all", "glued to the written neighbour", "exactly the two words written as one", "really missing",
        "missing: 1 or 2 letters", "missing: 3 or 4 letters", "missing: 5 letters or more",
        "missing: first word", "missing: last word", "missing: inside",
        "missing: frequent word (unigram probability 0.001 or more)", "missing: other word the model knows",
        "missing: word outside the model", "missing: has a letter the acoustic model cannot write",
        "missing: reference word before it is outside the model",
        "missing: reference word after it is outside the model",
        "missing: next to a reference word that is written wrongly", "missing: next to another missing word",
    )
    val alphabet = alphabetOf(lab.tokenizer)
    // What became of the words the two results disagree on: right or wrong where they are written.
    var newWasRight = 0
    var newWasWrong = 0
    var goneIsRight = 0
    var goneIsWrong = 0
    val written = IntArray(2)
    val rightWords = IntArray(2)
    val groups = listOf(
        "before", "after", "new (written before, dropped after)", "gone (dropped before, written after)",
    )
    val counts = groups.map { DropCounts() }
    val inserted = Array(2) { IntArray(3) }
    var recordingsWithThree = 0

    fun glue(ref: List<String>, hyp: Array<String?>, i: Int): Int {
        val word = ref[i]
        val previous = if (i > 0) hyp[i - 1] else null
        val next = if (i + 1 < ref.size) hyp[i + 1] else null
        if (previous != null && previous == ref[i - 1] + word) return 2
        if (next != null && next == word + ref[i + 1]) return 2
        if (previous != null && previous != ref[i - 1] && previous.length > word.length && previous.endsWith(word)) {
            return 1
        }
        if (next != null && next != ref[i + 1] && next.length > word.length && next.startsWith(word)) return 1
        return 0
    }

    fun classify(into: DropCounts, ref: List<String>, hyp: Array<String?>, i: Int) {
        val word = ref[i]
        into.add("all")
        val glued = glue(ref, hyp, i)
        if (glued > 0) {
            into.add("glued to the written neighbour")
            if (glued == 2) into.add("exactly the two words written as one")
            return
        }
        into.add("really missing")
        into.words[word] = (into.words[word] ?: 0) + 1
        into.add(
            when {
                word.length <= 2 -> "missing: 1 or 2 letters"
                word.length <= 4 -> "missing: 3 or 4 letters"
                else -> "missing: 5 letters or more"
            },
        )
        into.add(
            when (i) {
                0 -> "missing: first word"
                ref.size - 1 -> "missing: last word"
                else -> "missing: inside"
            },
        )
        fun outside(w: String) = model != null && model.wordId(w) == NepaliLanguageModel.UNKNOWN
        if (model != null) {
            val id = model.wordId(word)
            into.add(
                when {
                    id == NepaliLanguageModel.UNKNOWN -> "missing: word outside the model"
                    model.logProb(0L, id) >= frequent -> "missing: frequent word (unigram probability 0.001 or more)"
                    else -> "missing: other word the model knows"
                },
            )
            if (i > 0 && outside(ref[i - 1])) into.add("missing: reference word before it is outside the model")
            if (i + 1 < ref.size && outside(ref[i + 1])) {
                into.add("missing: reference word after it is outside the model")
            }
        }
        if (word.any { it !in alphabet }) into.add("missing: has a letter the acoustic model cannot write")
        // The alignment puts a dropped word before the wrong ones of the same stretch, so both sides count.
        val wrongBefore = i > 0 && hyp[i - 1] != null && hyp[i - 1] != ref[i - 1]
        val wrongAfter = i + 1 < ref.size && hyp[i + 1] != null && hyp[i + 1] != ref[i + 1]
        if (wrongBefore || wrongAfter) into.add("missing: next to a reference word that is written wrongly")
        if ((i > 0 && hyp[i - 1] == null) || (i + 1 < ref.size && hyp[i + 1] == null)) {
            into.add("missing: next to another missing word")
        }
    }

    for ((index, clip) in clips.withIndex()) {
        val ref = wordsOf(references.getValue(clip.audioFile).scoringRef)
        val hyps = listOf(wordsOf(before.texts[index]), wordsOf(after.texts[index]))
        val aligned = hyps.map { alignedWords(ref, it) }
        var fresh = 0
        for (i in ref.indices) {
            val was = aligned[0][i] == null
            val now = aligned[1][i] == null
            if (was) classify(counts[0], ref, aligned[0], i)
            if (now) classify(counts[1], ref, aligned[1], i)
            if (now && !was) {
                classify(counts[2], ref, aligned[1], i)
                fresh++
                if (aligned[0][i] == ref[i]) newWasRight++ else newWasWrong++
            }
            if (was && !now) {
                classify(counts[3], ref, aligned[0], i)
                if (aligned[1][i] == ref[i]) goneIsRight++ else goneIsWrong++
            }
            for (which in 0..1) if (aligned[which][i] == ref[i]) rightWords[which]++
        }
        if (fresh >= 3) recordingsWithThree++
        for (which in 0..1) written[which] += hyps[which].size
        for ((which, hyp) in hyps.withIndex()) {
            var j = 0
            for (op in Scoring.align(ref, hyp)) when (op) {
                '=', 'S' -> j++
                'I' -> {
                    val length = hyp[j++].length
                    inserted[which][if (length <= 2) 0 else if (length <= 4) 1 else 2]++
                }
                else -> Unit
            }
        }
    }

    println("machine: ${Machine.describe()}; language model: ${lab.lmName}")
    println("before: ${configs[0].spec}; after: ${configs[1].spec}")
    println(Score.HEADER)
    println(scoreOf("before", clips, references, before.texts) { true }.row())
    println(scoreOf("after", clips, references, after.texts) { true }.row())
    println()
    println("Reference words the alignment marks as deleted:")
    println("| | " + groups.joinToString(" | ") + " |")
    println("| --- | --- | --- | --- | --- |")
    for (key in keys) println("| $key | " + counts.joinToString(" | ") { (it.rows[key] ?: 0).toString() } + " |")
    println()
    println("words written: before ${written[0]}, after ${written[1]}; of them right: before ${rightWords[0]}," +
        " after ${rightWords[1]}; wrong or extra: before ${written[0] - rightWords[0]}," +
        " after ${written[1] - rightWords[1]}")
    println("new deletions: $newWasRight were written right before, $newWasWrong were written as another word;" +
        " gone deletions: $goneIsRight are right now, $goneIsWrong are written as another word")
    println("recordings with three or more new deletions: $recordingsWithThree of ${clips.size}")
    println("inserted words by length (1 or 2 / 3 or 4 / 5 or more letters): before " +
        inserted[0].joinToString(" / ") + ", after " + inserted[1].joinToString(" / "))
    for (which in listOf(2, 3)) {
        val words = counts[which].words.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(top)
        println("really missing, ${groups[which]}, most frequent first: " +
            words.joinToString(", ") { "${it.key} ${it.value}" })
    }
}

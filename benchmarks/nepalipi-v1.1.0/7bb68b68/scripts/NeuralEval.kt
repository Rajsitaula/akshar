// translit-parity harness: runs Akshar's integrated engine as the keyboard would call it and writes prediction
// files for eval/translit-independent/score.py (and a TSV for the Nepalipi regression check).
//   engine=primary  NeuralPrimaryCoordinator (stage 1 rule row, stage 2 neural-primary ranking)   [the candidate]
//   engine=hybrid   HybridTransliterationCoordinator with ConfidenceGatePolicy.BALANCED           [in the app today]
//   engine=rule     RomanizedNepaliTransliterator alone                                           [no model]
// Lexicon, English list and aliases are the files of the source tree; no upstream lexicon is read.
// Every word gets the row of five as on the keyboard, then the deeper candidates of a second call (30).
// Sentences are typed token by token with the engine's own first candidate as the word before the cursor
// (the logic of AksharBenchmarkCli.transliterateSentence). With lm=<file> the word model of the app is given to
// the coordinator, as the keyboard does; the context rule is the default one.
// Research code, not part of the app.
// usage: NeuralEvalKt <akd> <en tsv> <alias tsv or -> <profile dir> <normal|nepali> <words|sentences>
//                     <inputs.tsv: id TAB text> <out.jsonl> <meta.json> [engine=primary] [key=value ...]
//   keys: lm seen refine soft softlp alpha deficit rulecap lam mu oov form pen beam depth gate (see NeuralRankingConfig)
package org.akshar.research.parity

import ai.onnxruntime.OrtEnvironment
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.ConfidenceGatePolicy
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.HybridTransliterationCoordinator
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NeuralPrimaryCoordinator
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.TransliterationMode
import org.akshar.linguistics.context.PreviousWordKinds
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.neural.LoadedNeuralModel
import org.akshar.linguistics.neural.NeuralRankingConfig
import org.akshar.linguistics.neural.Seq2SeqVocabulary
import org.akshar.linguistics.neural.StepRuntimeNeuralEngine

private fun jq(s: String): String = buildString {
    append('"')
    for (c in s) when (c) { '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\t' -> append("\\t"); else -> append(c) }
    append('"')
}
private fun jl(l: List<String>) = l.joinToString(",", "[", "]") { jq(it) }

private class Timing { val stage1 = ArrayList<Double>(); val stage2 = ArrayList<Double>(); val total = ArrayList<Double>() }
private fun stats(v: List<Double>): String {
    if (v.isEmpty()) return "null"
    val s = v.sorted(); fun p(q: Double) = s[minOf(s.size - 1, (q * s.size).toInt())]
    return "{\"n\":${s.size},\"mean\":%.3f,\"p50\":%.3f,\"p90\":%.3f,\"p95\":%.3f,\"p99\":%.3f,\"max\":%.3f}"
        .format(s.average(), p(0.50), p(0.90), p(0.95), p(0.99), s.last())
}
private fun procStatus(key: String): Long =
    File("/proc/self/status").readLines().firstOrNull { it.startsWith(key) }?.filter { it.isDigit() }?.toLongOrNull() ?: -1

fun main(args: Array<String>) {
    val opts = args.drop(9).associate { it.substringBefore('=') to it.substringAfter('=') }
    val engineName = opts["engine"] ?: "primary"
    var lexicon: NepaliCoreLexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(File(args[0]).readBytes(), NepaliCoreLexicon.default())
    if (args[2] != "-") lexicon = AksharDictionaryLoader.attachAliases(lexicon, File(args[2]).readText(), File(opts.getValue("roman")).readText())
    val en = EnglishWordEngine.fromTsv(File(args[1]).readText(), namesText = File(opts.getValue("names")).readText())
    val mode = if (args[4] == "nepali") TransliterationMode.NEPALI_ONLY else TransliterationMode.BILINGUAL_MIXED
    val enhancement = TransliterationEnhancementConfig.ARCHITECTURE_A.copy(mode = mode)
    val rssBefore = procStatus("VmRSS")

    val dir = File(args[3])
    val json = Json.parseToJsonElement(File(dir, "config.json").readText()).jsonObject
    val vocabulary = Seq2SeqVocabulary.parse(File(dir, "vocab.json").readText())
    val d = json.getValue("d").jsonPrimitive.int
    val heads = json["cfg"]?.jsonObject?.get("h")?.jsonPrimitive?.int ?: (d / 32)
    var loadMs = 0.0
    fun engine() = StepRuntimeNeuralEngine {
        val t = System.nanoTime()
        val m = LoadedNeuralModel(
            OrtSeq2SeqRuntime(OrtEnvironment.getEnvironment(), File(dir, "encoder.int8.onnx").path,
                File(dir, "decoder.int8.onnx").path, vocabulary.target.size, d, heads, 1),
            vocabulary, json.getValue("max_src").jsonPrimitive.int, json["rev"]?.jsonPrimitive?.content == "true")
        loadMs = (System.nanoTime() - t) / 1e6
        m
    }
    var config = NeuralRankingConfig.DEFAULT
    for ((k, v) in opts) config = when (k) {
        "soft" -> config.copy(softProperNouns = v.toBoolean())
        "refine" -> config.copy(refineEnglishRows = v.toBoolean())
        "softlp" -> config.copy(softProperNounLogProbability = v.toDouble())
        "alpha" -> config.copy(ruleMarginWeight = v.toDouble())
        "deficit" -> config.copy(modelDeficitCap = v.toDouble())
        "rulecap" -> config.copy(ruleMarginCap = v.toDouble())
        "lam" -> config.copy(frequencyWeight = v.toDouble())
        "mu" -> config.copy(listedBonus = v.toDouble())
        "oov" -> config.copy(confidentUnlistedBonus = v.toDouble())
        "form" -> config.copy(formBonus = v.toDouble())
        "pen" -> config.copy(penalizedCost = v.toDouble())
        "beam" -> config.copy(beamWidth = v.toInt())
        "depth" -> config.copy(ruleDepth = v.toInt())
        "seen" -> config.copy(spellingEvidenceWeight = v.toDouble())
        "gate" -> config.copy(gateSlope = v.toDouble())
        else -> config
    }

    val rule = RomanizedNepaliTransliterator(lexicon = lexicon, englishEngine = en, enhancementConfig = enhancement)
    val primary = if (engineName == "primary") NeuralPrimaryCoordinator(lexicon, en, enhancement, config, engine()) else null
    val hybrid = if (engineName == "hybrid") {
        HybridTransliterationCoordinator(lexicon, en, enhancement, ConfidenceGatePolicy.BALANCED, engine())
    } else {
        null
    }
    // The word model of the app's open-sa pack, as the keyboard hands it to the coordinator.
    val lm = opts["lm"]?.let { NepaliTypingLanguageModel(AksharNgramLanguageModel.load(File(it).readBytes())) }
    val timing = Timing()
    var asked = 0
    var words = 0

    /** One typed word: the row of [limit] candidates, as the keyboard would show it after the model answered. */
    fun type(roman: String, prev: String?, prevPrev: String?, limit: Int, timed: Boolean): List<TransliterationCandidate> {
        val t0 = System.nanoTime()
        val row: List<TransliterationCandidate>
        var t1 = t0
        when {
            primary != null -> {
                primary.clearCache()
                val s1 = primary.stage1Immediate(roman, prev, limit, previousPreviousNepaliWord = prevPrev, languageModel = lm)
                t1 = System.nanoTime()
                val s2 = primary.stage2Refine(roman, s1, prev, limit, previousPreviousNepaliWord = prevPrev, languageModel = lm)
                if (timed && s2.neuralExecuted) asked++
                row = s2.candidates
            }
            hybrid != null -> {
                hybrid.clearCache()
                val s1 = hybrid.stage1Immediate(roman, prev, limit, previousPreviousNepaliWord = prevPrev)
                t1 = System.nanoTime()
                val s2 = hybrid.stage2Refine(roman, s1, prev, limit)
                if (timed && s2.neuralExecuted) asked++
                row = s2.candidates
            }
            else -> {
                row = rule.transliterate(roman, prev, limit, previousPreviousNepaliWord = prevPrev)
                t1 = System.nanoTime()
            }
        }
        if (timed) {
            val t2 = System.nanoTime()
            words++
            timing.stage1.add((t1 - t0) / 1e6); timing.stage2.add((t2 - t1) / 1e6); timing.total.add((t2 - t0) / 1e6)
        }
        return row
    }
    fun ranked(roman: String, prev: String?, prevPrev: String?): List<String> {
        val row = type(roman, prev, prevPrev, 5, timed = true).map { it.text }
        val deep = type(roman, prev, prevPrev, 30, timed = false).map { it.text }
        val out = LinkedHashSet<String>(row)
        out.addAll(deep)
        return out.toList()
    }

    repeat(20) { type("kathmandu", null, null, 5, false); type("hunchha", "राम्रो", null, 5, false) }
    val rssLoaded = procStatus("VmRSS")
    val leading = Regex("^[^A-Za-z0-9@#]+")
    val trailing = Regex("[^A-Za-z0-9]+$")
    val started = System.nanoTime()
    File(args[7]).bufferedWriter().use { w ->
        for (line in File(args[6]).readLines()) {
            if (line.isBlank()) continue
            val id = line.substringBefore('\t'); val text = line.substringAfter('\t')
            if (args[5] == "words") {
                w.write("{\"id\":" + jq(id) + ",\"predictions\":" + jl(ranked(text, null, null)) + "}\n")
                continue
            }
            var prev: String? = null
            var prevPrev: String? = null
            val tops = ArrayList<String>()
            val lists = ArrayList<String>()
            for (raw in text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
                val lead = leading.find(raw)?.value.orEmpty()
                val rest = raw.removePrefix(lead)
                val trail = trailing.find(rest)?.value.orEmpty()
                val core = rest.removeSuffix(trail)
                if (core.isEmpty()) { tops.add(raw); lists.add(jl(listOf(raw))); prev = null; prevPrev = null; continue }
                val cands = ranked(core, prev, prevPrev)
                val top = cands.firstOrNull() ?: core
                tops.add(lead + top + trail)
                lists.add(jl(if (cands.isEmpty()) listOf(raw) else cands.map { lead + it + trail }))
                when {
                    DevanagariUnicodeComposer.containsDevanagari(top) -> { prevPrev = prev; prev = top }
                    PreviousWordKinds.isNumber(top) -> { prevPrev = null; prev = top }
                    top.isNotEmpty() && top.all { it in 'a'..'z' || it in 'A'..'Z' } -> { prevPrev = null; prev = top }
                    else -> { prevPrev = null; prev = null }
                }
            }
            w.write("{\"id\":" + jq(id) + ",\"prediction\":" + jq(tops.joinToString(" ")) +
                ",\"token_predictions\":" + lists.joinToString(",", "[", "]") + "}\n")
        }
    }
    val wallMs = (System.nanoTime() - started) / 1e6
    System.gc()
    val rt = Runtime.getRuntime()
    File(args[8]).writeText(
        "{\"engine\":" + jq(engineName) + ",\"profile\":" + jq(dir.name) + ",\"mode\":" + jq(args[4]) + ",\"kind\":" + jq(args[5]) +
            ",\"inputs\":" + jq(args[6]) + ",\"options\":" + jq(opts.toString()) + ",\"config\":" + jq(config.toString()) +
            ",\"words_typed\":$words,\"model_asked\":$asked,\"model_load_ms\":%.1f".format(loadMs) +
            ",\"latency_ms\":{\"stage1_rule_row\":" + stats(timing.stage1) + ",\"stage2_model_and_ranking\":" + stats(timing.stage2) +
            ",\"total\":" + stats(timing.total) + "},\"wall_ms\":%.0f".format(wallMs) +
            ",\"rss_kb\":{\"before_model\":$rssBefore,\"after_warmup\":$rssLoaded,\"end\":${procStatus("VmRSS")},\"peak\":${procStatus("VmHWM")}}" +
            ",\"jvm_heap_used_kb\":${(rt.totalMemory() - rt.freeMemory()) / 1024}" +
            ",\"note\":\"Raspberry Pi 5, desktop JVM (ONNX Runtime 1.22.0 Java, 1 thread); the result memory is cleared before every word\"}\n")
    System.err.println("done $engineName ${dir.name} ${args[4]} ${args[5]} words=$words asked=$asked")
}

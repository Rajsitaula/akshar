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

package org.akshar.linguistics.benchmark

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.ModelNextWordRule
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliLmText
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.lm.TypingLanguageModelConfig
import org.akshar.linguistics.morph.NepaliMorphology
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Measurements of the typing side of the word language model
 * (`AksharBenchmarkCli lm-typing --mode grid|next|timing`). It reads development material only:
 * a path that names the held-out suite is refused.
 *
 * - `grid`: Romanized sentences of the given suites and a round trip over running text (every
 *   word is typed in the keyboard's own romanization with single vowels, with the words before
 *   it as context), for every context weight and cap asked for. Prints, per operating point,
 *   which words gained and which lost their first place against the run without a model. The
 *   round-trip spellings are made by a rule and are not human typing.
 * - `next`: next-word prediction with the shipped tables alone and with each fill rule.
 * - `timing`: time per key and per prediction with and without the model, the heap the model
 *   adds, how long loading takes and what the first key after loading costs.
 * - `probe`: for one key after given previous words, what the model says of each candidate.
 */
internal object LanguageModelTypingCli {
    const val COMMAND = "lm-typing"
    private const val HELD_OUT = "v3_heldout"

    /** The model of `--lm a.aklm[,b.aklm]`: one file as it is, several as a mixture. Null without the option. */
    fun modelOf(opts: Map<String, String>): NepaliLanguageModel? {
        val spec = opts["lm"]?.takeIf { it.isNotBlank() && it != "none" } ?: return null
        val models = spec.split(',').filter { it.isNotBlank() }.map { path ->
            val file = File(path)
            require(file.isFile) { "Language model file not found: $path" }
            AklmFiles.map(file)
        }
        return if (models.size == 1) models[0] else AksharMixtureLanguageModel.of(models)
    }

    fun configOf(opts: Map<String, String>): TypingLanguageModelConfig {
        val base = TypingLanguageModelConfig.DEFAULT
        return base.copy(
            fillNextWords = opts["lm-next-rule"] != "off",
            nextWordRule = if (opts["lm-next-rule"] == "any") ModelNextWordRule.ANY_MODEL_WORD else base.nextWordRule,
            nextWordNeedsSeenContext = opts["lm-next-context"]?.let { it != "any" } ?: base.nextWordNeedsSeenContext,
            romanContextWeight = opts["lm-roman-weight"]?.toDouble() ?: base.romanContextWeight,
            romanContextCap = opts["lm-roman-cap"]?.toDouble() ?: base.romanContextCap,
        )
    }

    fun typingModelOf(opts: Map<String, String>): NepaliTypingLanguageModel? =
        modelOf(opts)?.let { NepaliTypingLanguageModel(it, configOf(opts)) }

    fun run(opts: Map<String, String>) {
        for ((key, value) in opts) require(HELD_OUT !in value) { "--$key names the held-out suite" }
        val lexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            bytes = File(opts.getValue("ne-akd")).readBytes(),
            base = NepaliCoreLexicon.default(),
        )
        val english = opts["en-dict"]?.let { EnglishWordEngine.fromTsv(File(it).readText(StandardCharsets.UTF_8)) }
            ?: EnglishWordEngine.builtIn()
        val transliterator = RomanizedNepaliTransliterator(lexicon = lexicon, englishEngine = english)
        val predictor = NepaliWordPredictor(lexicon = lexicon)
        val out = StringBuilder()
        when (opts["mode"]) {
            "grid" -> grid(opts, transliterator, out)
            "next" -> nextWords(opts, predictor, lexicon, out)
            "timing" -> timing(opts, transliterator, predictor, out)
            "probe" -> probe(opts, transliterator, out)
            else -> error("--mode grid|next|timing|probe")
        }
        print(out)
        opts["out"]?.let { File(it).apply { parentFile?.mkdirs() }.writeText(out.toString(), StandardCharsets.UTF_8) }
    }

    private fun list(opts: Map<String, String>, key: String): List<String> =
        opts[key]?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    private fun sentencesOf(dir: String): List<JsonObject> {
        val file = File(dir, "romanized_sentences.jsonl")
        return if (file.isFile) AksharBenchmarkCli.readJsonl(file) else emptyList()
    }

    private fun isWord(token: String): Boolean = NepaliLmText.isModelWord(token)

    /** Lines of running text as lists of tokens, at most [maxWords] words in all. */
    private fun linesOf(path: String, maxWords: Int): List<List<String>> {
        val lines = ArrayList<List<String>>()
        var words = 0
        for (line in File(path).readLines(StandardCharsets.UTF_8)) {
            val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            lines.add(tokens)
            words += tokens.size
            if (words >= maxWords) break
        }
        return lines
    }

    // ---------------------------------------------------------------------------------------------
    // grid

    private class Point(val weight: Double, val cap: Double, val typing: NepaliTypingLanguageModel?) {
        val label: String get() = if (typing == null) "none" else "w=$weight cap=$cap"
    }

    private fun grid(opts: Map<String, String>, transliterator: RomanizedNepaliTransliterator, out: StringBuilder) {
        val model = requireNotNull(modelOf(opts)) { "--lm is needed" }
        val base = configOf(opts)
        val points = ArrayList<Point>()
        points.add(Point(0.0, 0.0, null))
        for (cap in list(opts, "caps").ifEmpty { listOf("4") }) {
            for (weight in list(opts, "weights")) {
                val config = base.copy(romanContextWeight = weight.toDouble(), romanContextCap = cap.toDouble())
                points.add(Point(weight.toDouble(), cap.toDouble(), NepaliTypingLanguageModel(model, config)))
            }
        }
        out.append("# lm=").append(opts["lm"]).append('\n')

        for (dir in list(opts, "suite-dirs")) {
            val records = sentencesOf(dir)
            // Per record: the first sentence candidate, and whether it is the expected sentence.
            var reference: List<String> = emptyList()
            for (point in points) {
                val tops = records.map { rec ->
                    AksharBenchmarkCli.transliterateSentence(
                        transliterator = transliterator,
                        sentence = rec["input"]!!.jsonPrimitive.content,
                        languageModel = point.typing,
                    ).first()
                }
                if (point.typing == null) reference = tops
                var right = 0
                val gained = ArrayList<String>()
                val lost = ArrayList<String>()
                val other = ArrayList<String>()
                for (i in records.indices) {
                    val rec = records[i]
                    val accepted = HashSet<String>()
                    accepted.add(rec["expected"]!!.jsonPrimitive.content)
                    rec["acceptable_alternatives"]?.jsonArray?.forEach { accepted.add(it.jsonPrimitive.content) }
                    val now = tops[i] in accepted
                    val before = reference[i] in accepted
                    if (now) right++
                    val id = rec["id"]!!.jsonPrimitive.content
                    if (tops[i] != reference[i]) {
                        val change = "$id [${reference[i]}] -> [${tops[i]}]"
                        when {
                            now && !before -> gained.add(change)
                            !now && before -> lost.add(change)
                            else -> other.add(change)
                        }
                    }
                }
                out.append("sentences\t$dir\t${point.label}\tright=$right/${records.size}")
                    .append("\tgained=${gained.size}\tlost=${lost.size}\tother=${other.size}\n")
                for (line in gained) out.append("  + ").append(line).append('\n')
                for (line in lost) out.append("  - ").append(line).append('\n')
                for (line in other) out.append("  ~ ").append(line).append('\n')
            }
        }

        val maxWords = opts["max-words"]?.toInt() ?: 8000
        val short = opts["style"] != "long"
        for (path in list(opts, "texts")) {
            val lines = linesOf(path, maxWords)
            var reference = HashMap<Long, String>()
            for (point in points) {
                val tops = HashMap<Long, String>()
                var total = 0
                var right = 0
                var gained = 0
                var lost = 0
                val examples = ArrayList<String>()
                for ((lineIndex, tokens) in lines.withIndex()) {
                    var prev: String? = null
                    var prevPrev: String? = null
                    for ((index, token) in tokens.withIndex()) {
                        if (!isWord(token)) {
                            prevPrev = null
                            prev = null
                            continue
                        }
                        val own = NepaliPhonetics.romanize(token)
                        val typed = if (short) NepaliPhonetics.singleVowelRoman(own) else own
                        if (typed.isNotEmpty() && typed.all { it in 'a'..'z' }) {
                            val top = transliterator.transliterate(
                                romanizedWord = typed,
                                previousNepaliWord = prev,
                                maxCandidates = 5,
                                previousPreviousNepaliWord = prevPrev,
                                languageModel = point.typing,
                            ).firstOrNull()?.text.orEmpty()
                            val key = lineIndex.toLong() * 100_000 + index
                            tops[key] = top
                            val wanted = NepaliWordForms.lookupKey(token)
                            val now = NepaliWordForms.lookupKey(top) == wanted
                            total++
                            if (now) right++
                            val before = reference[key]
                            if (before != null && before != top) {
                                val was = NepaliWordForms.lookupKey(before) == wanted
                                if (now && !was) gained++
                                if (!now && was) lost++
                                if (now != was && examples.size < 40) {
                                    val sign = if (now) "+" else "-"
                                    val context = "${prevPrev.orEmpty()} ${prev.orEmpty()}"
                                    examples.add("  $sign $context | $typed: $before -> $top (wanted $token)")
                                }
                            }
                        }
                        // The words the user accepted before this one are the reference words.
                        prevPrev = prev
                        prev = token
                    }
                }
                if (point.typing == null) reference = tops
                out.append("roundtrip\t${File(path).name}\t${point.label}\tright=$right/$total")
                    .append("\tgained=$gained\tlost=$lost\n")
                if (opts["examples"] == "true") for (line in examples) out.append(line).append('\n')
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // next

    private class Probe(val id: String, val previousPrevious: String?, val previous: String, val accepted: Set<String>)

    private fun probesOf(dir: String): Map<String, List<Probe>> {
        val sets = LinkedHashMap<String, List<Probe>>()
        val aligned = ArrayList<Probe>()
        for (rec in sentencesOf(dir)) {
            val id = rec["id"]!!.jsonPrimitive.content
            val words = rec["word_alignments"]?.jsonArray.orEmpty().mapNotNull { element ->
                val expected = element.jsonObject["expected"]!!.jsonPrimitive.content
                if (DevanagariUnicodeComposer.containsDevanagari(expected)) expected else null
            }
            for (i in 0 until words.size - 1) {
                aligned.add(Probe("$id#$i", if (i >= 1) words[i - 1] else null, words[i], setOf(words[i + 1])))
            }
        }
        if (aligned.isNotEmpty()) sets["$dir sentences"] = aligned
        val contextual = File(dir, "contextual_prediction.jsonl")
        if (contextual.isFile) {
            sets["$dir contextual"] = AksharBenchmarkCli.readJsonl(contextual).map { rec ->
                val accepted = LinkedHashSet<String>()
                accepted.add(rec["expected"]!!.jsonPrimitive.content)
                rec["acceptable_alternatives"]?.jsonArray?.forEach { accepted.add(it.jsonPrimitive.content) }
                Probe(
                    rec["id"]!!.jsonPrimitive.content,
                    rec["previous_previous"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                    rec["previous"]!!.jsonPrimitive.content,
                    accepted,
                )
            }
        }
        return sets
    }

    private fun textProbes(path: String, maxWords: Int): List<Probe> {
        val probes = ArrayList<Probe>()
        for ((lineIndex, tokens) in linesOf(path, maxWords).withIndex()) {
            for (i in 1 until tokens.size) {
                if (!isWord(tokens[i]) || !isWord(tokens[i - 1])) continue
                val before = if (i >= 2 && isWord(tokens[i - 2])) tokens[i - 2] else null
                probes.add(Probe("$lineIndex#$i", before, tokens[i - 1], setOf(tokens[i])))
            }
        }
        return probes
    }

    private fun nextWords(
        opts: Map<String, String>,
        predictor: NepaliWordPredictor,
        lexicon: NepaliCoreLexicon,
        out: StringBuilder,
    ) {
        val model = requireNotNull(modelOf(opts)) { "--lm is needed" }
        val base = configOf(opts)
        val rules = LinkedHashMap<String, NepaliTypingLanguageModel?>()
        rules["shipped tables only"] = null
        for (rule in ModelNextWordRule.entries) {
            for (seen in listOf(true, false)) {
                val name = "fill ${rule.name.lowercase()}, " + if (seen) "seen context only" else "any context"
                val config = base.copy(nextWordRule = rule, nextWordNeedsSeenContext = seen)
                rules[name] = NepaliTypingLanguageModel(model, config)
            }
        }
        val sets = LinkedHashMap<String, List<Probe>>()
        for (dir in list(opts, "suite-dirs")) sets.putAll(probesOf(dir))
        val maxWords = opts["max-words"]?.toInt() ?: 8000
        for (path in list(opts, "texts")) sets[File(path).name] = textProbes(path, maxWords)
        val slots = opts["slots"]?.toInt() ?: 3
        val listChanges = opts["changes"] == "true"
        out.append("# lm=").append(opts["lm"]).append(" slots=").append(slots).append('\n')
        for ((name, probes) in sets) {
            var reference: List<List<String>> = emptyList()
            for ((ruleName, typing) in rules) {
                var first = 0
                var within = 0
                var answered = 0
                var full = 0
                var unlisted = 0
                var offered = 0
                val changes = ArrayList<String>()
                val all = probes.map { probe ->
                    predictor.predictNextWords(
                        previousNepaliWord = probe.previous,
                        maxCandidates = slots,
                        previousPreviousNepaliWord = probe.previousPrevious,
                        languageModel = typing,
                    ).map { it.text }
                }
                if (typing == null) reference = all
                for (i in probes.indices) {
                    val probe = probes[i]
                    val now = all[i]
                    if (now.isNotEmpty()) answered++
                    if (now.size >= slots) full++
                    if (now.firstOrNull() in probe.accepted) first++
                    val hit = now.any { it in probe.accepted }
                    if (hit) within++
                    for (word in now.drop(reference[i].size)) {
                        offered++
                        if (!NepaliMorphology.isRecognised(word, lexicon)) unlisted++
                    }
                    if (listChanges && now != reference[i]) {
                        val was = reference[i].any { it in probe.accepted }
                        val sign = if (hit && !was) "+" else if (!hit && was) "-" else "~"
                        val context = listOfNotNull(probe.previousPrevious, probe.previous).joinToString(" ")
                        changes.add(
                            "  $sign ${probe.id} [$context] wants ${probe.accepted.joinToString("/")}: " +
                                "${reference[i]} -> $now",
                        )
                    }
                }
                val n = probes.size
                out.append("next\t$name\t$ruleName\tn=$n\tfirst=$first\twithin=$within\tanswered=$answered")
                    .append("\tfull=$full\tfilled_words=$offered\tfilled_not_in_lexicon=$unlisted\n")
                for (line in changes) out.append(line).append('\n')
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // timing

    private fun timing(
        opts: Map<String, String>,
        transliterator: RomanizedNepaliTransliterator,
        predictor: NepaliWordPredictor,
        out: StringBuilder,
    ) {
        val sentences = list(opts, "suite-dirs").flatMap { sentencesOf(it) }.map { it["input"]!!.jsonPrimitive.content }
        val passes = opts["passes"]?.toInt() ?: 3

        // One pass types every sentence key by key, as the keyboard asks for candidates after each
        // key, and asks for next words after each word.
        fun pass(typing: NepaliTypingLanguageModel?, keys: ArrayList<Double>?, predictions: ArrayList<Double>?) {
            for (sentence in sentences) {
                var prev: String? = null
                var prevPrev: String? = null
                for (word in sentence.trim().split(Regex("\\s+"))) {
                    var top = word
                    for (end in 1..word.length) {
                        val t0 = System.nanoTime()
                        val candidates = transliterator.transliterate(
                            romanizedWord = word.substring(0, end),
                            previousNepaliWord = prev,
                            maxCandidates = 5,
                            previousPreviousNepaliWord = prevPrev,
                            languageModel = typing,
                        )
                        keys?.add((System.nanoTime() - t0) / 1_000_000.0)
                        if (end == word.length) top = candidates.firstOrNull()?.text ?: word
                    }
                    prevPrev = prev
                    prev = top
                    val t1 = System.nanoTime()
                    predictor.predictNextWords(top, 5, previousPreviousNepaliWord = prevPrev, languageModel = typing)
                    predictions?.add((System.nanoTime() - t1) / 1_000_000.0)
                }
            }
        }

        fun report(label: String, keys: List<Double>, predictions: List<Double>) {
            out.append("timing\t$label\tkeys=${keys.size}")
                .append("\tkey_p50_ms=${fmt(AksharBenchmarkCli.percentile(keys, 50.0))}")
                .append("\tkey_p95_ms=${fmt(AksharBenchmarkCli.percentile(keys, 95.0))}")
                .append("\tpredictions=${predictions.size}")
                .append("\tprediction_p50_ms=${fmt(AksharBenchmarkCli.percentile(predictions, 50.0))}")
                .append("\tprediction_p95_ms=${fmt(AksharBenchmarkCli.percentile(predictions, 95.0))}\n")
        }

        repeat(3) { pass(null, null, null) }
        val heapBefore = AksharBenchmarkCli.measureUsedHeapMb()
        val t0 = System.nanoTime()
        val model = requireNotNull(modelOf(opts)) { "--lm is needed" }
        val loadMs = (System.nanoTime() - t0) / 1_000_000.0
        val typing = NepaliTypingLanguageModel(model, configOf(opts))
        val heapLoaded = AksharBenchmarkCli.measureUsedHeapMb()

        // The first key and the first prediction after the model arrives: its pages are read now.
        val t1 = System.nanoTime()
        transliterator.transliterate("jana", previousNepaliWord = "पोखरा", maxCandidates = 5, languageModel = typing)
        val firstKeyMs = (System.nanoTime() - t1) / 1_000_000.0
        val t2 = System.nanoTime()
        predictor.predictNextWords("पोखरा", 5, languageModel = typing)
        val firstPredictionMs = (System.nanoTime() - t2) / 1_000_000.0

        repeat(3) { pass(typing, null, null) }
        // Measured passes alternate, so that neither side has the warmer compiler.
        val keysBefore = ArrayList<Double>()
        val predictionsBefore = ArrayList<Double>()
        val keysAfter = ArrayList<Double>()
        val predictionsAfter = ArrayList<Double>()
        repeat(passes) {
            pass(null, keysBefore, predictionsBefore)
            pass(typing, keysAfter, predictionsAfter)
        }
        report("no model", keysBefore, predictionsBefore)
        report("with model", keysAfter, predictionsAfter)
        val heapUsed = AksharBenchmarkCli.measureUsedHeapMb()
        val bytes = list(opts, "lm").sumOf { File(it).length() }
        out.append("model\tlm=${opts["lm"]}\tfile_bytes=$bytes\twords=${model.vocabularySize}")
            .append("\tload_ms=${fmt(loadMs)}\tfirst_key_ms=${fmt(firstKeyMs)}")
            .append("\tfirst_prediction_ms=${fmt(firstPredictionMs)}")
            .append("\theap_added_after_load_mb=${fmt(heapLoaded - heapBefore)}")
            .append("\theap_added_after_use_mb=${fmt(heapUsed - heapBefore)}\n")
    }

    // ---------------------------------------------------------------------------------------------
    // probe

    private fun probe(
        opts: Map<String, String>,
        transliterator: RomanizedNepaliTransliterator,
        out: StringBuilder,
    ) {
        val typing = requireNotNull(typingModelOf(opts)) { "--lm is needed" }
        val previous = opts["prev"]
        val previousPrevious = opts["prev2"]
        val key = opts.getValue("key")
        val state = typing.stateAfter(previousPrevious, previous)
        out.append("# key=$key after [${previousPrevious.orEmpty()} ${previous.orEmpty()}] lm=${opts["lm"]}")
            .append(" seen_context=${state != NepaliTypingLanguageModel.NO_HISTORY}\n")
        val without = transliterator.transliterate(key, previous, 5, previousPreviousNepaliWord = previousPrevious)
        val with = transliterator.transliterate(
            key,
            previous,
            5,
            previousPreviousNepaliWord = previousPrevious,
            languageModel = typing,
        )
        out.append("without model: ${without.joinToString(" ") { it.text + ":" + fmt(it.confidence) }}\n")
        out.append("with model:    ${with.joinToString(" ") { it.text + ":" + fmt(it.confidence) }}\n")
        for (candidate in without) {
            val id = typing.model.wordId(candidate.text)
            val known = id != NepaliLanguageModel.UNKNOWN
            val after = if (known) fmt(typing.model.logProb(state, id).toDouble()) else "-"
            val none = NepaliTypingLanguageModel.NO_HISTORY
            val alone = if (known) fmt(typing.model.logProb(none, id).toDouble()) else "-"
            out.append("  ${candidate.text}\tknown=$known\tln_p_after=$after\tln_p_alone=$alone")
                .append("\tevidence=${fmt(typing.contextEvidence(state, candidate.text))}\n")
        }
    }

    private fun fmt(value: Double): String = String.format(java.util.Locale.ROOT, "%.4f", value)
}

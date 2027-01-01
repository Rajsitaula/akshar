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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliGrammarPostProcessor
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.NepaliVerbForms
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.context.PreviousWordKinds
import org.akshar.linguistics.context.RomanContextRule
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import kotlin.math.roundToLong

/**
 * Reproducible JVM benchmark CLI executing the shared `:core:nepali-linguistics` engine directly
 * against `benchmarks/datasets/` and emitting JSONL predictions + hardware/runtime metadata for
 * `benchmarks/tools/evaluate.py`.
 *
 * The `word-coverage` subcommand does not run a benchmark: it says, for every word of a list,
 * whether the keyboard knows it and why (see [describeWord]). `tools/dict-pipeline/coverage_report.py`
 * calls it.
 *
 * Language model (optional): `--lm a.aklm[,b.aklm]` maps the files and gives the model to next-word
 * prediction and to the Romanized candidates, as the keyboard does when a pack is installed;
 * `--lm-next-rule`, `--lm-roman-weight` and `--lm-roman-cap` set an operating point other than the
 * shipped one, and `--next-word-out` writes one line per next-word probe so two runs can be
 * compared record by record. Without `--lm` every output is what it was before the option
 * existed. The `lm-typing` subcommand is [LanguageModelTypingCli].
 *
 * Correction aliases (optional): `--ne-aliases akshar_ne_aliases_v1.tsv` attaches the alias table
 * to the Nepali lexicon, as the keyboard does when the asset is present. Without the option no
 * alias is known, so a run measures the lexicon alone.
 */
object AksharBenchmarkCli {

    private val json = Json { ignoreUnknownKeys = true }
    private val leadingPunct = Regex("^[^A-Za-z0-9@#]+")
    private val trailingPunct = Regex("[^A-Za-z0-9]+$")

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.firstOrNull() == WORD_COVERAGE_COMMAND) {
            runWordCoverage(parseArgs(args.copyOfRange(1, args.size)))
            return
        }
        if (args.firstOrNull() == LanguageModelTypingCli.COMMAND) {
            LanguageModelTypingCli.run(parseArgs(args.copyOfRange(1, args.size)))
            return
        }
        if (args.firstOrNull() == TypingContextCli.COMMAND) {
            TypingContextCli.run(parseArgs(args.copyOfRange(1, args.size)))
            return
        }
        if (args.firstOrNull() == RomanSpellingCli.COMMAND) {
            RomanSpellingCli.run(parseArgs(args.copyOfRange(1, args.size)))
            return
        }
        if (args.firstOrNull() == SpellingStudyCli.COMMAND) {
            SpellingStudyCli.run(parseArgs(args.copyOfRange(1, args.size)))
            return
        }
        val opts = parseArgs(args)
        val datasetsDir = File(opts["suite-dir"] ?: opts["datasets-dir"] ?: "benchmarks/datasets")
        val predictionsOut = File(opts["predictions-out"] ?: "build/benchmark/predictions.jsonl")
        val deviceInfoOut = File(opts["device-info-out"] ?: "build/benchmark/device-info.json")
        val neAkdFile = opts["ne-akd"]?.let { File(it) }?.takeIf { it.isFile }
        val neDictFile = opts["ne-dict"]?.let { File(it) }?.takeIf { it.isFile }
        val enDictFile = opts["en-dict"]?.let { File(it) }?.takeIf { it.isFile }
        val engineVersion = opts["engine-version"] ?: "0.2.0-alpha.1"
        val gitSha = opts["git-sha"] ?: "unknown"
        val deviceLabel = opts["device-model"] ?: "JVM (${System.getProperty("os.arch")})"
        val enhancedRules = opts["enhanced-rules"]?.equals("true", ignoreCase = true) == true
        val applyGrammar = opts["apply-grammar"]?.equals("true", ignoreCase = true) == true
        val enhancementConfig = if (enhancedRules) {
            TransliterationEnhancementConfig.ARCHITECTURE_A
        } else {
            TransliterationEnhancementConfig.DISABLED
        }

        require(datasetsDir.isDirectory) {
            "Benchmark datasets directory not found: ${datasetsDir.absolutePath}"
        }

        // Measure cold-start dictionary loading + lazy phonetic index initialization + heap delta.
        val heapBeforeMb = measureUsedHeapMb()
        val coldStartNs = System.nanoTime()

        var dictBytes = 0L
        var dictSha256 = ""
        val dictionaryFormat: String
        val loadedLexicon = when {
            neAkdFile != null -> {
                dictionaryFormat = "akd1"
                val akdBytes = neAkdFile.readBytes()
                dictBytes += akdBytes.size.toLong()
                dictSha256 = sha256(akdBytes)
                val loaded = AksharDictionaryLoader.loadNepaliBinaryLexicon(
                    bytes = akdBytes,
                    base = NepaliCoreLexicon.default(),
                )
                // An operating point other than the shipped one, for the trade-off runs.
                val weak = opts["weak-form-max-weight"]?.toIntOrNull()
                val tailRoots = opts["tail-roots"]?.toBooleanStrictOrNull()
                val tailCost = opts["tail-neighbour-cost"]?.toDoubleOrNull()
                val tailConjunct = opts["tail-missing-conjunct"]?.toBooleanStrictOrNull()
                val before = loaded.eligibility
                val config = before.copy(
                    weakFormMaxWeight = weak ?: before.weakFormMaxWeight,
                    recognitionTailRoots = tailRoots ?: before.recognitionTailRoots,
                    recognitionOnlyNeighbourMaxEditCost = tailCost ?: before.recognitionOnlyNeighbourMaxEditCost,
                    recognitionOnlyMissingConjunctMember = tailConjunct ?: before.recognitionOnlyMissingConjunctMember,
                )
                if (config == loaded.eligibility) loaded else loaded.withEligibility(config)
            }
            neDictFile != null -> {
                dictionaryFormat = "tsv"
                dictBytes += neDictFile.length()
                dictSha256 = sha256(neDictFile.readBytes())
                AksharDictionaryLoader.loadNepaliLexicon(
                    content = neDictFile.readText(StandardCharsets.UTF_8),
                    base = NepaliCoreLexicon.default(),
                )
            }
            else -> {
                dictionaryFormat = "tsv"
                NepaliCoreLexicon.default()
            }
        }
        // The correction alias table, as the keyboard attaches it when the asset is present.
        val aliasFile = opts["ne-aliases"]?.let { File(it) }?.takeIf { it.isFile }
        val lexicon = if (aliasFile == null) {
            loadedLexicon
        } else {
            dictBytes += aliasFile.length()
            AksharDictionaryLoader.attachAliases(loadedLexicon, aliasFile.readText(StandardCharsets.UTF_8))
        }

        val englishEngine = if (enDictFile != null) {
            dictBytes += enDictFile.length()
            EnglishWordEngine.fromTsv(enDictFile.readText(StandardCharsets.UTF_8))
        } else {
            EnglishWordEngine.builtIn()
        }

        val transliterator = RomanizedNepaliTransliterator(
            lexicon = lexicon,
            englishEngine = englishEngine,
            enhancementConfig = enhancementConfig,
        )
        val autocorrect = NepaliAutocorrectEngine(lexicon = lexicon)
        val predictor = NepaliWordPredictor(lexicon = lexicon)
        // Null without --lm: every call below then takes the path it took before the option existed.
        val typingModel = LanguageModelTypingCli.typingModelOf(opts)
        val contextRule = TypingContextCli.ruleOf(opts)
        val nextWordLines = if (opts["next-word-out"] != null) ArrayList<String>(256) else null

        // Trigger lazy Romanized index build and autocorrect length buckets inside cold-start window.
        transliterator.transliterate("namaste", maxCandidates = 5)
        autocorrect.suggest("नमसते", maxCandidates = 5, conservativeAutocorrectOptIn = true)

        val coldStartMs = (System.nanoTime() - coldStartNs) / 1_000_000.0
        val heapAfterMb = measureUsedHeapMb()
        val heapUsedMb = maxOf(heapAfterMb, heapAfterMb - heapBeforeMb)

        // Warm-up passes so JIT compilation does not distort steady-state per-token latency.
        repeat(50) { i ->
            transliterator.transliterate("kathmandu", maxCandidates = 5)
            transliterator.transliterate("hunchha", previousNepaliWord = "राम्रो", maxCandidates = 5)
            autocorrect.suggest("नमसते", maxCandidates = 5, conservativeAutocorrectOptIn = true)
            lexicon.wordsWithPrefix(BENCHMARK_PREFIXES[i % BENCHMARK_PREFIXES.size], 16)
            predictor.predictCompletions(BENCHMARK_PREFIXES[i % BENCHMARK_PREFIXES.size], previousNepaliWord = "मेरो", maxCandidates = 5)
            predictor.predictNextWords(BENCHMARK_NEXT_WORD_CONTEXTS[i % BENCHMARK_NEXT_WORD_CONTEXTS.size], maxCandidates = 5)
        }

        val predictionLines = ArrayList<String>(256)

        // 1. romanized_words.jsonl
        val rwFile = File(datasetsDir, "romanized_words.jsonl")
        if (rwFile.isFile) {
            for (rec in readJsonl(rwFile)) {
                val id = rec.str("id")
                val input = rec.str("input")
                val t0 = System.nanoTime()
                val candidates = transliterator.transliterate(input, maxCandidates = 5, languageModel = typingModel)
                val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
                val autoCommit = candidates.firstOrNull { it.isAutoCommit }?.text
                predictionLines.add(
                    formatPredictionLine(
                        id = id,
                        candidates = candidates.map { it.text },
                        autoCommit = autoCommit,
                        latencyMs = latencyMs,
                    )
                )
            }
        }

        // 2. romanized_sentences.jsonl (+ contextual next-word accuracy probe on aligned Devanagari pairs)
        var nextWordTotal = 0
        var nextWordTop1 = 0
        var nextWordTop3 = 0

        val rsFile = File(datasetsDir, "romanized_sentences.jsonl")
        if (rsFile.isFile) {
            for (rec in readJsonl(rsFile)) {
                val id = rec.str("id")
                val input = rec.str("input")
                val t0 = System.nanoTime()
                val sentenceCandidates = transliterateSentence(
                    transliterator = transliterator,
                    sentence = input,
                    lexicon = if (applyGrammar) lexicon else null,
                    languageModel = typingModel,
                    contextRule = contextRule,
                )
                val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
                predictionLines.add(
                    formatPredictionLine(
                        id = id,
                        candidates = sentenceCandidates,
                        autoCommit = sentenceCandidates.firstOrNull(),
                        latencyMs = latencyMs,
                    )
                )

                // Contextual next-word prediction probe over consecutive Devanagari reference words.
                val alignments = rec["word_alignments"]?.jsonArray
                if (alignments != null) {
                    val devWords = alignments.mapNotNull { elem ->
                        val obj = elem.jsonObject
                        val expected = obj.str("expected")
                        if (DevanagariUnicodeComposer.containsDevanagari(expected)) expected else null
                    }
                    for (i in 0 until devWords.size - 1) {
                        val prevPrev = if (i >= 1) devWords[i - 1] else null
                        val prev = devWords[i]
                        val target = devWords[i + 1]
                        val preds = predictor.predictNextWords(
                            previousNepaliWord = prev,
                            maxCandidates = 3,
                            previousPreviousNepaliWord = prevPrev,
                            languageModel = typingModel,
                        ).map { it.text }
                        nextWordLines?.add(
                            listOf("$id#$i", prevPrev.orEmpty(), prev, target, preds.joinToString(" "))
                                .joinToString("\t"),
                        )
                        nextWordTotal++
                        if (preds.firstOrNull() == target) nextWordTop1++
                        if (target in preds.take(3)) nextWordTop3++
                    }
                }
            }
        }

        // 3. spelling_correction.jsonl
        val autocorrectLatenciesMs = ArrayList<Double>(128)
        val scFile = File(datasetsDir, "spelling_correction.jsonl")
        if (scFile.isFile) {
            for (rec in readJsonl(scFile)) {
                val id = rec.str("id")
                val input = rec.str("input")
                val t0 = System.nanoTime()
                val suggestions = autocorrect.suggest(
                    typed = input,
                    maxCandidates = 5,
                    conservativeAutocorrectOptIn = true,
                )
                val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
                autocorrectLatenciesMs.add(latencyMs)
                val autoCommit = suggestions.firstOrNull { it.isAutoCommit }?.text
                predictionLines.add(
                    formatPredictionLine(
                        id = id,
                        candidates = suggestions.map { it.text },
                        autoCommit = autoCommit,
                        latencyMs = latencyMs,
                    )
                )
            }
        }
        if (autocorrectLatenciesMs.size < 20) {
            for (sample in BENCHMARK_AUTOCORRECT_PROBES) {
                val t0 = System.nanoTime()
                autocorrect.suggest(typed = sample, maxCandidates = 5, conservativeAutocorrectOptIn = true)
                autocorrectLatenciesMs.add((System.nanoTime() - t0) / 1_000_000.0)
            }
        }

        // 3b. Dedicated latency micro-benchmarks over 100 real Nepali prefixes & suggestions.
        val prefixLatenciesMs = ArrayList<Double>(BENCHMARK_PREFIXES.size)
        for (prefix in BENCHMARK_PREFIXES) {
            val t0 = System.nanoTime()
            lexicon.wordsWithPrefix(prefix, 16)
            prefixLatenciesMs.add((System.nanoTime() - t0) / 1_000_000.0)
        }

        val suggestionLatenciesMs = ArrayList<Double>(BENCHMARK_PREFIXES.size + BENCHMARK_NEXT_WORD_CONTEXTS.size)
        for (i in BENCHMARK_PREFIXES.indices) {
            val prefix = BENCHMARK_PREFIXES[i]
            val prev = if (i % 2 == 0) BENCHMARK_NEXT_WORD_CONTEXTS[i % BENCHMARK_NEXT_WORD_CONTEXTS.size] else null
            val t0 = System.nanoTime()
            predictor.predictCompletions(prefix, previousNepaliWord = prev, maxCandidates = 5)
            suggestionLatenciesMs.add((System.nanoTime() - t0) / 1_000_000.0)
        }
        for (prev in BENCHMARK_NEXT_WORD_CONTEXTS) {
            val t0 = System.nanoTime()
            predictor.predictNextWords(prev, maxCandidates = 5, languageModel = typingModel)
            suggestionLatenciesMs.add((System.nanoTime() - t0) / 1_000_000.0)
        }

        // 4. unicode_composition.jsonl
        val ucFile = File(datasetsDir, "unicode_composition.jsonl")
        if (ucFile.isFile) {
            for (rec in readJsonl(ucFile)) {
                val id = rec.str("id")
                val operation = rec.str("operation")
                val sequence = rec["input_sequence"]?.jsonArray
                    ?.map { it.jsonPrimitive.content }
                    .orEmpty()
                val t0 = System.nanoTime()
                val actual = executeUnicodeCase(operation, sequence)
                val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
                predictionLines.add(
                    formatPredictionLine(
                        id = id,
                        candidates = listOf(actual),
                        autoCommit = actual,
                        latencyMs = latencyMs,
                    )
                )
            }
        }

        // 5. contextual_prediction.jsonl (dedicated next-word prediction suite when present)
        val cpFile = File(datasetsDir, "contextual_prediction.jsonl")
        if (cpFile.isFile) {
            for (rec in readJsonl(cpFile)) {
                val id = rec.str("id")
                val prev = rec.str("previous")
                val prevPrev = rec["previous_previous"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                val t0 = System.nanoTime()
                val preds = predictor.predictNextWords(
                    previousNepaliWord = prev,
                    maxCandidates = 5,
                    previousPreviousNepaliWord = prevPrev,
                    languageModel = typingModel,
                )
                val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
                predictionLines.add(
                    formatPredictionLine(
                        id = id,
                        candidates = preds.map { it.text },
                        autoCommit = null,
                        latencyMs = latencyMs,
                    )
                )
            }
        }

        predictionsOut.parentFile?.mkdirs()
        predictionsOut.writeText(predictionLines.joinToString("\n") + "\n", StandardCharsets.UTF_8)
        if (nextWordLines != null) {
            File(opts.getValue("next-word-out"))
                .writeText(nextWordLines.joinToString("\n") + "\n", StandardCharsets.UTF_8)
        }

        val deviceInfo = buildJsonObject {
            put("engine_name", "Akshar Engine (KMP JVM)")
            put("engine_version", engineVersion)
            put("git_commit_sha", gitSha)
            if (dictSha256.isNotEmpty()) put("dictionary_sha256", dictSha256)
            put("network_mode", "offline")
            put("input_mode", "programmatic_jvm_cli")
            put("device_model", deviceLabel)
            put(
                "os_version",
                "${System.getProperty("os.name")} ${System.getProperty("os.version")} / Java ${System.getProperty("java.version")}",
            )
            put("keyboard_package", "org.akshar.linguistics")
            put("personalization_state", "clean_no_user_overlay")
            put("measured_at_utc", Instant.now().toString())
            put(
                "hardware_metrics",
                buildJsonObject {
                    put("dictionary_format", dictionaryFormat)
                    put("dictionary_word_count", lexicon.size)
                    put("dictionary_size_bytes", dictBytes)
                    put("prefix_lookup_p50_ms", round4(percentile(prefixLatenciesMs, 50.0)))
                    put("prefix_lookup_p95_ms", round4(percentile(prefixLatenciesMs, 95.0)))
                    put("suggestion_p50_ms", round4(percentile(suggestionLatenciesMs, 50.0)))
                    put("suggestion_p95_ms", round4(percentile(suggestionLatenciesMs, 95.0)))
                    put("autocorrect_p50_ms", round4(percentile(autocorrectLatenciesMs, 50.0)))
                    put("autocorrect_p95_ms", round4(percentile(autocorrectLatenciesMs, 95.0)))
                    put("cold_start_p50_ms", round2(coldStartMs))
                    put("memory_rss_mb", round2(heapUsedMb))
                    if (nextWordTotal > 0) {
                        put("contextual_next_word_top1", round6(nextWordTop1.toDouble() / nextWordTotal))
                        put("contextual_next_word_top3", round6(nextWordTop3.toDouble() / nextWordTotal))
                    }
                },
            )
        }
        deviceInfoOut.parentFile?.mkdirs()
        deviceInfoOut.writeText(deviceInfo.toString() + "\n", StandardCharsets.UTF_8)

        println(
            "AksharBenchmarkCli: evaluated ${predictionLines.size} items " +
                "(format=$dictionaryFormat, lexicon=${lexicon.size} ne words, dict_bytes=$dictBytes, " +
                "cold_start=${round2(coldStartMs)} ms, heap=${round2(heapUsedMb)} MB, " +
                "prefix_p95=${round4(percentile(prefixLatenciesMs, 95.0))} ms, " +
                "suggest_p95=${round4(percentile(suggestionLatenciesMs, 95.0))} ms, " +
                "autocorrect_p95=${round4(percentile(autocorrectLatenciesMs, 95.0))} ms) -> ${predictionsOut.path}",
        )
    }

    internal fun transliterateSentence(
        transliterator: RomanizedNepaliTransliterator,
        sentence: String,
        lexicon: NepaliCoreLexicon? = null,
        languageModel: NepaliTypingLanguageModel? = null,
        contextRule: RomanContextRule? = null,
    ): List<String> {
        val rawTokens = sentence.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (rawTokens.isEmpty()) return listOf("")

        val committedTokens = ArrayList<String>(rawTokens.size)
        val perTokenAlts = ArrayList<List<String>>(rawTokens.size)
        val rawCores = ArrayList<String>(rawTokens.size)
        var prevPrevNepali: String? = null
        var prevNepali: String? = null

        for (rawToken in rawTokens) {
            val lead = leadingPunct.find(rawToken)?.value.orEmpty()
            val withoutLead = rawToken.removePrefix(lead)
            val trail = trailingPunct.find(withoutLead)?.value.orEmpty()
            val core = withoutLead.removeSuffix(trail)
            rawCores.add(core)

            if (core.isEmpty()) {
                committedTokens.add(rawToken)
                perTokenAlts.add(listOf(rawToken))
                prevPrevNepali = null
                prevNepali = null
                continue
            }

            val cands = transliterator.transliterate(
                romanizedWord = core,
                previousNepaliWord = prevNepali,
                maxCandidates = 5,
                previousPreviousNepaliWord = prevPrevNepali,
                languageModel = languageModel,
                contextRule = contextRule,
            )
            val wrapped = if (cands.isEmpty()) {
                listOf(rawToken)
            } else {
                cands.map { lead + it.text + trail }
            }
            val topText = cands.firstOrNull()?.text ?: core
            committedTokens.add(wrapped.first())
            perTokenAlts.add(wrapped)
            if (DevanagariUnicodeComposer.containsDevanagari(topText)) {
                prevPrevNepali = prevNepali
                prevNepali = topText
            } else if (PreviousWordKinds.isNumber(topText)) {
                // A number stays the previous word, as the keyboard passes the token before the
                // cursor whatever it is: the follower term needs it.
                prevPrevNepali = null
                prevNepali = topText
            } else if (topText.isNotEmpty() && topText.all { it in 'a'..'z' || it in 'A'..'Z' }) {
                prevPrevNepali = null
                prevNepali = topText
            } else {
                prevPrevNepali = null
                prevNepali = null
            }
        }

        val results = LinkedHashSet<String>()
        if (lexicon != null) {
            val spans = ArrayList<NepaliGrammarPostProcessor.TokenSpan>(rawTokens.size * 2)
            for (i in committedTokens.indices) {
                if (i > 0) spans.add(NepaliGrammarPostProcessor.TokenSpan(" ", " ", isWord = false))
                val isWord = rawCores[i].isNotEmpty() && DevanagariUnicodeComposer.containsDevanagari(committedTokens[i])
                spans.add(NepaliGrammarPostProcessor.TokenSpan(rawCores[i], committedTokens[i], isWord = isWord))
            }
            results.add(NepaliGrammarPostProcessor.postProcess(spans, lexicon, joinPostpositions = false))
        }
        results.add(committedTokens.joinToString(" "))
        // Generate top-3/top-5 alternative sentences by substituting the highest-impact alternative tokens.
        for (idx in rawTokens.indices.reversed()) {
            val alts = perTokenAlts[idx]
            for (altIdx in 1 until alts.size) {
                if (results.size >= 5) break
                val copy = committedTokens.toMutableList()
                copy[idx] = alts[altIdx]
                results.add(copy.joinToString(" "))
            }
            if (results.size >= 5) break
        }
        return results.toList()
    }

    private fun executeUnicodeCase(operation: String, sequence: List<String>): String {
        if (sequence.isEmpty()) return ""
        return when (operation) {
            "backspace_delete" -> {
                var buf = sequence[0]
                for (step in sequence.drop(1)) {
                    if (step == "<BACKSPACE>") {
                        val del = DevanagariDeletionEngine.charsToDeleteBeforeCursor(buf) ?: 1
                        if (del > 0 && buf.isNotEmpty()) {
                            buf = buf.dropLast(minOf(del, buf.length))
                        }
                    } else {
                        val action = DevanagariUnicodeComposer.compose(buf, step, preetiIkarReorder = false)
                        buf = buf.dropLast(minOf(action.deleteCharsBeforeCursor, buf.length)) + action.insertText
                    }
                }
                buf
            }

            "preeti_ikar_reorder" -> {
                var buf = ""
                for (step in sequence) {
                    val action = DevanagariUnicodeComposer.compose(buf, step, preetiIkarReorder = true)
                    buf = buf.dropLast(minOf(action.deleteCharsBeforeCursor, buf.length)) + action.insertText
                }
                buf
            }

            else -> {
                var buf = ""
                for (step in sequence) {
                    val action = DevanagariUnicodeComposer.compose(buf, step, preetiIkarReorder = false)
                    buf = buf.dropLast(minOf(action.deleteCharsBeforeCursor, buf.length)) + action.insertText
                }
                buf
            }
        }
    }

    private fun formatPredictionLine(
        id: String,
        candidates: List<String>,
        autoCommit: String?,
        latencyMs: Double,
    ): String {
        val obj = buildJsonObject {
            put("id", id)
            put(
                "candidates",
                buildJsonArray {
                    for (c in candidates) add(JsonPrimitive(c))
                },
            )
            if (autoCommit != null) put("auto_commit", autoCommit)
            put("latency_ms", round6(latencyMs))
        }
        return obj.toString()
    }

    internal fun readJsonl(file: File): List<JsonObject> =
        file.readLines(StandardCharsets.UTF_8)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { json.parseToJsonElement(it).jsonObject }

    internal fun JsonObject.str(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    internal fun measureUsedHeapMb(): Double {
        System.gc()
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()).toDouble() / (1024.0 * 1024.0)
    }

    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun round4(v: Double): Double = (v * 10_000.0).roundToLong() / 10_000.0
    private fun round6(v: Double): Double = (v * 1_000_000.0).roundToLong() / 1_000_000.0

    internal fun percentile(samples: List<Double>, p: Double): Double {
        if (samples.isEmpty()) return 0.0
        val sorted = samples.sorted()
        val idx = (((p / 100.0) * (sorted.size - 1)).toInt()).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    /** 100 real Nepali Devanagari prefixes spanning common roots, conjuncts, vowels, and inflections. */
    private val BENCHMARK_PREFIXES: List<String> = listOf(
        "अ", "अक", "अक्", "अन", "अनु", "अन्", "अप", "अभ", "अर", "अव",
        "आ", "आज", "आउ", "आफ", "आमा", "इ", "इति", "उ", "उत", "उप",
        "एक", "एव", "ओ", "औ", "क", "कम", "कर", "कल", "कह", "का",
        "काठ", "काम", "कि", "कित", "कु", "कृ", "के", "को", "ख", "खा",
        "खेल", "ग", "गर", "गर्", "गा", "गी", "गु", "घ", "घर", "च",
        "चा", "चि", "छ", "ज", "जन", "जम", "जा", "जि", "जी", "ट",
        "ठ", "ड", "त", "तपा", "ति", "थ", "द", "दि", "दु", "दे",
        "ध", "धन", "न", "नम", "नमस", "नय", "ना", "ने", "नेपा", "प",
        "पन", "पर", "पा", "पो", "प्र", "ब", "बा", "बि", "भ", "भा",
        "म", "मन", "मा", "मे", "र", "रा", "वि", "विद्या", "सं", "ह",
    )

    private val BENCHMARK_NEXT_WORD_CONTEXTS: List<String> = listOf(
        "मेरो", "हाम्रो", "तपाईंको", "नेपालको", "म", "तपाईं", "हामी", "आज",
        "घर", "काम", "राम्रो", "धेरै", "के", "थाहा", "पिउने", "नयाँ",
        "अँगालो", "मन", "समय", "जीवन",
    )

    private val BENCHMARK_AUTOCORRECT_PROBES: List<String> = listOf(
        "नमसते", "बिद्यार्थी", "शहर", "पानि", "धन्यबाद", "काठमाडौ",
        "ग्यान", "छेत्र", "महत्व", "उदेश्य", "बिध्यार्थी", "बिग्यान",
        "दुध", "बिकार", "देशै", "नेपाला", "सन्स्कृति", "स्वतन्त्रत",
        "प्रसासन", "सम्बिधान",
    )

    private const val WORD_COVERAGE_COMMAND = "word-coverage"

    /** Same limit as `ShrotaCoreLexicon`: the voice decoder accepts no shorter inflected form. */
    private const val MIN_INFLECTED_LENGTH = 3

    private const val DEFAULT_NE_AKD = "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd"

    /** Column names of the `word-coverage` output, in order. */
    const val WORD_COVERAGE_HEADER: String =
        "word\tknown\thow\tflags\tfrequency\ttier\troot\tsuffix\ttyping_known\tranked"

    /**
     * What the keyboard knows about one word.
     *
     * [known] is the voice decoder's test (`ShrotaCoreLexicon.contains` in the app, mirrored here
     * because the core module cannot depend on app sources): a lexicon entry that is not flagged
     * as possibly offensive, or else a form of at least three characters that
     * [NepaliMorphologyEngine] accepts. [how] is `lexicon`, `morphology`, `offensive` (listed, but
     * the decoder treats it as unknown) or `unknown`.
     *
     * [typingKnown] and [ranked] are the two tests the text stage and the conservative corrector
     * use ([NepaliWordForms.isKnown] and [NepaliWordForms.isCoreWord]), the same calls as the
     * voice harness option `--word-info`. They accept more inflections than [known] does.
     */
    class WordCoverage(
        val word: String,
        val known: Boolean,
        val how: String,
        val flags: List<String>,
        val frequency: Int,
        val tier: String,
        val root: String,
        val suffix: String,
        val typingKnown: Boolean,
        val ranked: Boolean,
    ) {
        fun toTsv(): String = listOf(
            word,
            if (known) "1" else "0",
            how,
            flags.joinToString(","),
            frequency.toString(),
            tier,
            root,
            suffix,
            if (typingKnown) "1" else "0",
            if (ranked) "1" else "0",
        ).joinToString("\t")
    }

    /**
     * Describes one token against [lexicon]; see [WordCoverage]. The token is judged in the
     * canonical Devanagari form the composer writes; [WordCoverage.word] keeps it as given.
     */
    fun describeWord(word: String, lexicon: NepaliCoreLexicon): WordCoverage {
        // The word is looked up as written, as ShrotaCoreLexicon does: no reordering of marks here.
        val entry = lexicon.entry(word)
        val inflected = entry == null && word.length >= MIN_INFLECTED_LENGTH &&
            NepaliMorphologyEngine.isValidInflectedDevanagari(word, lexicon)
        val info = NepaliWordForms.describe(word, lexicon, null)

        var root = ""
        var suffix = ""
        if (inflected) {
            val split = NepaliMorphologyEngine.decomposeDevanagari(word, lexicon)
            if (split != null) {
                root = split.first
                suffix = split.second
            } else {
                root = NepaliVerbForms.analyze(word, lexicon)?.infinitive.orEmpty()
                suffix = endingAfter(word, root)
            }
        } else if (entry == null && info.isKnown) {
            root = info.lemma.orEmpty()
            suffix = endingAfter(word, root)
        }

        val flags = ArrayList<String>(4)
        if (entry != null) {
            if (entry.isPossiblyOffensive) flags.add("offensive")
            if (entry.isSecondaryVariant) flags.add("variant")
            if (entry.isExtendedVocabulary) flags.add("extended")
            if (entry.isCompound) flags.add("compound")
        }
        val tier = when {
            entry == null -> ""
            entry.isExtendedVocabulary -> "unranked"
            entry.frequency >= 700 -> "high"
            entry.frequency >= 500 -> "mid"
            else -> "low"
        }
        val how = when {
            entry != null && entry.isPossiblyOffensive -> "offensive"
            entry != null -> "lexicon"
            inflected -> "morphology"
            else -> "unknown"
        }
        return WordCoverage(
            word = word,
            known = how == "lexicon" || how == "morphology",
            how = how,
            flags = flags,
            frequency = entry?.frequency ?: 0,
            tier = tier,
            root = root,
            suffix = suffix,
            typingKnown = info.isKnown,
            ranked = NepaliWordForms.isCoreWord(word, lexicon, null),
        )
    }

    /** What [word] adds to [root] once their common beginning is removed (`गर्` + `्छु`). */
    private fun endingAfter(word: String, root: String): String {
        if (root.isEmpty()) return ""
        val stem = if (root.endsWith("नु") && !word.startsWith(root)) root.removeSuffix("नु") else root
        return word.substring(word.commonPrefixWith(stem).length)
    }

    /**
     * `word-coverage [--ne-akd <akd>] [--words <file>|-] [--out <tsv>|-]`: one word per input line,
     * one [WordCoverage] line per word. The lexicon is loaded as the app loads it: the compact
     * binary dictionary, checksum verified, on top of the built-in starter lexicon.
     */
    private fun runWordCoverage(opts: Map<String, String>) {
        val akd = File(opts["ne-akd"] ?: DEFAULT_NE_AKD)
        require(akd.isFile) { "Dictionary not found: ${akd.absolutePath}" }
        val lexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            bytes = akd.readBytes(),
            base = NepaliCoreLexicon.default(),
            verifyChecksum = true,
        )
        val wordsPath = opts["words"] ?: "-"
        val outPath = opts["out"] ?: "-"
        val input = if (wordsPath == "-") {
            System.`in`.bufferedReader(StandardCharsets.UTF_8)
        } else {
            File(wordsPath).bufferedReader(StandardCharsets.UTF_8)
        }
        val out = if (outPath == "-") {
            System.out.bufferedWriter(StandardCharsets.UTF_8)
        } else {
            File(outPath).also { it.absoluteFile.parentFile?.mkdirs() }.bufferedWriter(StandardCharsets.UTF_8)
        }
        var words = 0
        input.use { reader ->
            out.use { writer ->
                writer.write(WORD_COVERAGE_HEADER + "\n")
                for (line in reader.lineSequence()) {
                    val word = line.trim()
                    if (word.isEmpty()) continue
                    writer.write(describeWord(word, lexicon).toTsv() + "\n")
                    words++
                }
            }
        }
        System.err.println("word-coverage: $words words, ${lexicon.size} dictionary words (${akd.name})")
    }

    internal fun parseArgs(args: Array<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a.startsWith("--")) {
                val key = a.removePrefix("--")
                val eq = key.indexOf('=')
                if (eq >= 0) {
                    out[key.substring(0, eq)] = key.substring(eq + 1)
                } else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                    out[key] = args[i + 1]
                    i++
                } else {
                    out[key] = "true"
                }
            }
            i++
        }
        return out
    }
}

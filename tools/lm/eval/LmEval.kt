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

import java.io.File
import kotlin.math.exp
import kotlin.math.ln
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.NepaliLanguageModel

/**
 * Measures model files with the runtime reader (not the Python reference reader), on the JVM.
 * Driven by `tools/lm/lmeval.py`. Several `command FILE` pairs may follow the model; every pair
 * prints one line of JSON.
 *
 * MODEL is one file, or several separated by commas: they are mixed at run time
 * ([AksharMixtureLanguageModel]) with the weights stored in the files, or with the weights given
 * after `=` (`a.aklm,b.aklm=0.3,0.7`).
 *
 *     LmEval MODEL text FILE        perplexity, unknown-word rate and next-word accuracy on
 *                                   prepared text (one sentence a line, tokens by spaces)
 *     LmEval MODEL pairs FILE       next-word accuracy on `context TAB expected TAB a|b|c` rows; a
 *                                   context that starts with `<s>` starts at the sentence start
 *     LmEval MODEL spell FILE       spelling score of each line (one model only)
 *     LmEval MODEL phrases FILE     score of `group TAB label TAB tokens` rows (no sentence start)
 *     LmEval MODEL speed FILE       load time, memory and lookups a second
 *     LmEval MODEL fit FILE         mixture weights that maximise the likelihood of FILE (EM)
 *
 * `ShippedEval AKD (text|pairs) FILE ...` measures the next-word predictor that ships today
 * ([NepaliWordPredictor] with the binary lexicon AKD, or the built-in data when AKD is `-`).
 */
object LmEval {
    private class Loaded(val model: NepaliLanguageModel, val single: AksharNgramLanguageModel?, val bytes: Long)

    /** `-Daklm.map=true` reads models through a memory mapping instead of an array. */
    internal val mapped: Boolean = System.getProperty("aklm.map") == "true"

    internal fun open(path: String): AksharNgramLanguageModel =
        if (mapped) AklmFiles.map(File(path)) else AksharNgramLanguageModel.load(File(path).readBytes())

    private fun load(spec: String): Loaded {
        val paths = spec.substringBefore('=').split(',')
        val weights = if ('=' in spec) spec.substringAfter('=').split(',').map { it.toFloat() }.toFloatArray() else null
        val models = paths.map { open(it) }
        val total = paths.sumOf { File(it).length() }
        return if (models.size == 1 && weights == null) {
            Loaded(models[0], models[0], total)
        } else {
            Loaded(AksharMixtureLanguageModel.of(models, weights), null, total)
        }
    }

    internal fun sentences(path: String): List<List<String>> =
        File(path).readLines(Charsets.UTF_8).filter { it.isNotBlank() }.map { it.trim().split(' ') }

    internal fun isClassToken(token: String): Boolean = token.startsWith("<")

    private fun text(model: NepaliLanguageModel, path: String): String {
        var events = 0L
        var words = 0L
        var unknown = 0L
        var closed = 0.0
        var open = 0.0
        var known = 0.0
        var knownEvents = 0L
        var targets = 0L
        val hits = LongArray(3)
        var sentenceCount = 0L
        for (tokens in sentences(path)) {
            sentenceCount++
            var state = model.startState
            for (token in tokens) {
                val id = model.wordId(token)
                val score = model.logProb(state, id).toDouble()
                closed += score
                if (id == NepaliLanguageModel.UNKNOWN) {
                    unknown++
                    open += if (isClassToken(token)) score else model.unknownWordLogProb(state, token).toDouble()
                } else {
                    open += score
                    known += score
                    knownEvents++
                }
                if (!isClassToken(token)) {
                    targets++
                    if (id != NepaliLanguageModel.UNKNOWN) {
                        val top = model.predict(state, 5)
                        for (rank in top.indices) {
                            if (top[rank].wordId == id) {
                                if (rank < 1) hits[0]++
                                if (rank < 3) hits[1]++
                                hits[2]++
                                break
                            }
                        }
                    }
                }
                words++
                events++
                state = model.nextState(state, id)
            }
            val end = model.logProbEnd(state).toDouble()
            closed += end
            open += end
            known += end
            knownEvents++
            events++
        }
        return "{\"sentences\": $sentenceCount, \"words\": $words, \"oov_rate\": ${ratio(unknown, words)}, " +
            "\"ppl\": ${exp(-closed / events)}, \"ppl_open\": ${exp(-open / events)}, " +
            "\"ppl_known\": ${exp(-known / knownEvents)}, \"targets\": $targets, " +
            "\"top1\": ${ratio(hits[0], targets)}, \"top3\": ${ratio(hits[1], targets)}, " +
            "\"top5\": ${ratio(hits[2], targets)}}"
    }

    /** Mixture weights by expectation maximisation on the words and sentence ends of a text. */
    private fun fit(model: NepaliLanguageModel, path: String): String {
        val mixture = model as? AksharMixtureLanguageModel ?: return "{\"weights\": [1.0]}"
        val count = mixture.modelCount
        val scores = ArrayList<FloatArray>()
        for (tokens in sentences(path)) {
            var state = mixture.startState
            for (token in tokens) {
                val id = mixture.wordId(token)
                val row = FloatArray(count)
                if (id == NepaliLanguageModel.UNKNOWN && !isClassToken(token)) {
                    mixture.modelUnknownWordLogProbs(state, token, row)
                } else {
                    mixture.modelLogProbs(state, id, row)
                }
                scores.add(row)
                state = mixture.nextState(state, id)
            }
            val row = FloatArray(count)
            mixture.modelLogProbs(state, AksharNgramLanguageModel.END, row)
            scores.add(row)
        }
        val weights = DoubleArray(count) { 1.0 / count }
        var logLikelihood = 0.0
        repeat(60) {
            val sums = DoubleArray(count)
            logLikelihood = 0.0
            for (row in scores) {
                var best = row[0]
                for (m in 1 until count) if (row[m] > best) best = row[m]
                var total = 0.0
                for (m in 0 until count) total += weights[m] * exp((row[m] - best).toDouble())
                for (m in 0 until count) sums[m] += weights[m] * exp((row[m] - best).toDouble()) / total
                logLikelihood += ln(total) + best
            }
            for (m in 0 until count) weights[m] = maxOf(sums[m] / scores.size, 1e-6)
        }
        return "{\"weights\": [${weights.joinToString(", ")}], \"events\": ${scores.size}, " +
            "\"ppl_open\": ${exp(-logLikelihood / scores.size)}}"
    }

    internal fun ratio(a: Long, b: Long): Double = if (b == 0L) 0.0 else a.toDouble() / b

    private fun pairs(model: NepaliLanguageModel, path: String): String {
        var rows = 0L
        val strict = LongArray(3)
        val lenient = LongArray(3)
        var expectedUnknown = 0L
        for (line in File(path).readLines(Charsets.UTF_8)) {
            val parts = line.split('\t')
            if (parts.size < 2) continue
            rows++
            var state = 0L
            for (token in parts[0].split(' ')) {
                if (token.isEmpty()) continue
                state = if (token == "<s>") model.startState else model.nextState(state, model.wordId(token))
            }
            val expected = model.wordId(parts[1])
            if (expected == NepaliLanguageModel.UNKNOWN) expectedUnknown++
            val accepted = HashSet<Int>()
            if (expected != NepaliLanguageModel.UNKNOWN) accepted.add(expected)
            if (parts.size > 2 && parts[2].isNotEmpty()) {
                for (word in parts[2].split('|')) {
                    val id = model.wordId(word)
                    if (id != NepaliLanguageModel.UNKNOWN) accepted.add(id)
                }
            }
            val top = model.predict(state, 5)
            var strictRank = -1
            var lenientRank = -1
            for (rank in top.indices) {
                if (strictRank < 0 && top[rank].wordId == expected) strictRank = rank
                if (lenientRank < 0 && top[rank].wordId in accepted) lenientRank = rank
            }
            for ((k, limit) in intArrayOf(1, 3, 5).withIndex()) {
                if (strictRank in 0 until limit) strict[k]++
                if (lenientRank in 0 until limit) lenient[k]++
            }
        }
        return "{\"rows\": $rows, \"expected_unknown\": $expectedUnknown, " +
            "\"top1\": ${ratio(strict[0], rows)}, \"top3\": ${ratio(strict[1], rows)}, " +
            "\"top5\": ${ratio(strict[2], rows)}, " +
            "\"top1_any\": ${ratio(lenient[0], rows)}, \"top3_any\": ${ratio(lenient[1], rows)}, " +
            "\"top5_any\": ${ratio(lenient[2], rows)}}"
    }

    private fun spell(model: AksharNgramLanguageModel, path: String): String {
        val out = StringBuilder("{\"scores\": [")
        var first = true
        for (word in File(path).readLines(Charsets.UTF_8)) {
            if (word.isEmpty()) continue
            val score = model.spellingLogProb(word).toDouble()
            if (!first) out.append(", ")
            first = false
            out.append(score / (word.length + 1))
        }
        return out.append("]}").toString()
    }

    private fun phrases(model: NepaliLanguageModel, path: String): String {
        val out = StringBuilder("{\"rows\": [")
        var first = true
        for (line in File(path).readLines(Charsets.UTF_8)) {
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val tokens = parts[2].split(' ')
            var state = 0L // a phrase is a fragment: it is scored without a sentence start
            var total = 0.0
            var unknown = 0
            for (token in tokens) {
                val id = model.wordId(token)
                if (id == NepaliLanguageModel.UNKNOWN) {
                    unknown++
                    total += model.unknownWordLogProb(state, token)
                } else {
                    total += model.logProb(state, id)
                }
                state = model.nextState(state, id)
            }
            if (!first) out.append(", ")
            first = false
            out.append("[\"${parts[0]}\", \"${parts[1]}\", $total, $unknown, ${tokens.size}]")
        }
        return out.append("]}").toString()
    }

    private fun usedHeap(): Long {
        val runtime = Runtime.getRuntime()
        repeat(4) {
            System.gc()
            Thread.sleep(60)
        }
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private fun speed(spec: String, textPath: String): String {
        val before = usedHeap()
        val loaded = load(spec)
        val model = loaded.model
        val after = usedHeap()
        val paths = spec.substringBefore('=').split(',')
        val files = if (mapped) emptyList() else paths.map { File(it).readBytes() }
        val loads = ArrayList<Double>()
        repeat(7) {
            val start = System.nanoTime()
            val parts = if (mapped) paths.map { open(it) } else files.map { AksharNgramLanguageModel.load(it) }
            if (parts.size > 1) AksharMixtureLanguageModel.of(parts) else parts[0]
            loads.add((System.nanoTime() - start) / 1e6)
        }
        loads.sort()
        val text = sentences(textPath).take(20000)
        val ids = text.map { tokens -> IntArray(tokens.size) { model.wordId(tokens[it]) } }
        val budget = 2_000_000_000L
        // word id lookups
        var count = 0L
        var sink = 0L
        var start = System.nanoTime()
        while (System.nanoTime() - start < budget) {
            for (tokens in text) for (token in tokens) sink += model.wordId(token)
            count += text.sumOf { it.size }
        }
        val wordIds = count * 1e9 / (System.nanoTime() - start)
        // probability lookups with state updates (two warm-up passes first)
        var total = 0.0
        repeat(2) {
            for (sentence in ids) {
                var state = model.startState
                for (id in sentence) {
                    total += model.logProb(state, id)
                    state = model.nextState(state, id)
                }
            }
        }
        count = 0L
        start = System.nanoTime()
        while (System.nanoTime() - start < budget) {
            for (sentence in ids) {
                var state = model.startState
                for (id in sentence) {
                    total += model.logProb(state, id)
                    state = model.nextState(state, id)
                }
                count += sentence.size
            }
        }
        val lookups = count * 1e9 / (System.nanoTime() - start)
        // predictions
        count = 0L
        start = System.nanoTime()
        outer@ while (true) {
            for (sentence in ids) {
                var state = model.startState
                for (id in sentence) {
                    sink += model.predict(state, 5).size
                    state = model.nextState(state, id)
                    count++
                }
                if (System.nanoTime() - start >= budget) break@outer
            }
        }
        val predictions = count * 1e9 / (System.nanoTime() - start)
        return "{\"file_bytes\": ${loaded.bytes}, \"heap_delta_bytes\": ${after - before}, " +
            "\"load_ms_median\": ${loads[loads.size / 2]}, \"load_ms_min\": ${loads[0]}, " +
            "\"word_ids_per_s\": ${wordIds.toLong()}, \"lookups_per_s\": ${lookups.toLong()}, " +
            "\"predictions_per_s\": ${predictions.toLong()}, \"mapped\": $mapped, " +
            "\"check\": ${(total + sink).isFinite()}}"
    }

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 3 || args.size % 2 == 0) {
            System.err.println("usage: LmEval MODEL[,MODEL...][=w,w...] (text|pairs|spell|phrases|speed|fit) FILE ...")
            return
        }
        val loaded = load(args[0])
        var i = 1
        while (i + 1 < args.size) {
            val result = when (args[i]) {
                "text" -> text(loaded.model, args[i + 1])
                "pairs" -> pairs(loaded.model, args[i + 1])
                "spell" -> spell(loaded.single ?: error("spell needs one model"), args[i + 1])
                "phrases" -> phrases(loaded.model, args[i + 1])
                "speed" -> speed(args[0], args[i + 1])
                "fit" -> fit(loaded.model, args[i + 1])
                else -> error("unknown command ${args[i]}")
            }
            println(result)
            i += 2
        }
    }
}

/** Resident memory of this JVM before and after loading the models of `a.aklm[,b.aklm]`. */
object LmRss {
    private fun residentKb(): Long =
        File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }.filter { it.isDigit() }.toLong()

    @JvmStatic
    fun main(args: Array<String>) {
        val before = residentKb()
        val start = System.nanoTime()
        val parts = args[0].substringBefore('=').split(',').map { LmEval.open(it) }
        val model: NepaliLanguageModel = if (parts.size > 1) AksharMixtureLanguageModel.of(parts) else parts[0]
        val coldMs = (System.nanoTime() - start) / 1e6
        val predicted = model.predict(model.startState, 5).size
        repeat(4) {
            System.gc()
            Thread.sleep(60)
        }
        println(
            "{\"rss_kb_before_load\": $before, \"rss_kb_after_load\": ${residentKb()}, " +
                "\"first_load_ms\": $coldMs, \"mapped\": ${LmEval.mapped}, " +
                "\"vocabulary\": ${model.vocabularySize}, \"predicted\": $predicted}",
        )
    }
}

/** The next-word predictor that ships today, measured on the same inputs as [LmEval]. */
object ShippedEval {
    private fun hitsLine(rows: Long, strict: LongArray, lenient: LongArray?, noAnswer: Long): String {
        val any = if (lenient == null) "" else ", \"top1_any\": ${LmEval.ratio(lenient[0], rows)}, " +
            "\"top3_any\": ${LmEval.ratio(lenient[1], rows)}, \"top5_any\": ${LmEval.ratio(lenient[2], rows)}"
        return "{\"targets\": $rows, \"no_answer\": ${LmEval.ratio(noAnswer, rows)}, " +
            "\"top1\": ${LmEval.ratio(strict[0], rows)}, \"top3\": ${LmEval.ratio(strict[1], rows)}, " +
            "\"top5\": ${LmEval.ratio(strict[2], rows)}$any}"
    }

    private fun rank(candidates: List<String>, accepted: Collection<String>): Int {
        for (i in candidates.indices) if (candidates[i] in accepted) return i
        return -1
    }

    private fun count(rank: Int, into: LongArray) {
        if (rank in 0 until 1) into[0]++
        if (rank in 0 until 3) into[1]++
        if (rank in 0 until 5) into[2]++
    }

    private fun text(predictor: NepaliWordPredictor, path: String): String {
        var targets = 0L
        var noAnswer = 0L
        val hits = LongArray(3)
        for (tokens in LmEval.sentences(path)) {
            for (i in tokens.indices) {
                val token = tokens[i]
                if (LmEval.isClassToken(token)) continue
                targets++
                val previous = if (i > 0) tokens[i - 1] else null
                if (previous == null || LmEval.isClassToken(previous)) {
                    noAnswer++
                    continue
                }
                val earlier = if (i > 1 && !LmEval.isClassToken(tokens[i - 2])) tokens[i - 2] else null
                val candidates = predictor
                    .predictNextWords(previous, 5, previousPreviousNepaliWord = earlier)
                    .map { it.text }
                if (candidates.isEmpty()) noAnswer++
                count(rank(candidates, listOf(token)), hits)
            }
        }
        return hitsLine(targets, hits, null, noAnswer)
    }

    private fun pairs(predictor: NepaliWordPredictor, path: String): String {
        var rows = 0L
        var noAnswer = 0L
        val strict = LongArray(3)
        val lenient = LongArray(3)
        for (line in File(path).readLines(Charsets.UTF_8)) {
            val parts = line.split('\t')
            if (parts.size < 2) continue
            rows++
            val context = parts[0].split(' ').filter { it.isNotEmpty() && it != "<s>" }
            if (context.isEmpty()) {
                noAnswer++
                continue
            }
            val earlier = if (context.size > 1) context[context.size - 2] else null
            val candidates = predictor
                .predictNextWords(context.last(), 5, previousPreviousNepaliWord = earlier)
                .map { it.text }
            if (candidates.isEmpty()) noAnswer++
            val accepted = ArrayList<String>()
            accepted.add(parts[1])
            count(rank(candidates, accepted), strict)
            if (parts.size > 2 && parts[2].isNotEmpty()) accepted.addAll(parts[2].split('|'))
            count(rank(candidates, accepted), lenient)
        }
        return hitsLine(rows, strict, lenient, noAnswer)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 3 || args.size % 2 == 0) {
            System.err.println("usage: ShippedEval AKD|- (text|pairs) FILE ...")
            return
        }
        val lexicon = if (args[0] == "-") {
            NepaliCoreLexicon.default()
        } else {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(
                bytes = File(args[0]).readBytes(),
                base = NepaliCoreLexicon.default(),
            )
        }
        val predictor = NepaliWordPredictor(lexicon = lexicon)
        var i = 1
        while (i + 1 < args.size) {
            println(if (args[i] == "pairs") pairs(predictor, args[i + 1]) else text(predictor, args[i + 1]))
            i += 2
        }
    }
}

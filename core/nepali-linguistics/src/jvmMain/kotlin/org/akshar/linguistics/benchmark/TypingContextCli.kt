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
import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.context.ContextClassTableBuilder
import org.akshar.linguistics.context.PreviousWordKind
import org.akshar.linguistics.context.PreviousWordKinds
import org.akshar.linguistics.context.RomanContextClassTable
import org.akshar.linguistics.context.RomanContextConfig
import org.akshar.linguistics.context.RomanContextRule
import org.akshar.linguistics.lm.NepaliLmText
import org.akshar.linguistics.lm.Sha256
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.numbers.NepaliNumberEngine
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * The build tool and the measurements of typing context that needs no language model
 * (`AksharBenchmarkCli typing-context --mode build|grid|probe|kinds|pairs|number-context`). It
 * reads development material only: a path that names the held-out suite is refused.
 *
 * - `number-context`: for the dictionary build (`tools/dict-pipeline/number_context.py`). Reads
 *   one prepared corpus (`--train`, one sentence a line) and writes, for every token that stands
 *   directly after a number or a quantifier ([PreviousWordKinds.isNumber]) at least once, how
 *   often it does and whether the number engine lists it as a follower
 *   ([NepaliNumberEngine.isFollower]). It needs no lexicon, so the table does not depend on the
 *   dictionary it helps to build.
 * - `build`: counts the kind of the previous word over prepared running text of the chosen packs
 *   of `tools/lm/sources.json` and writes a [RomanContextClassTable], a readable report and a
 *   manifest with the sources, their licences and the counts. A source that is not of class
 *   production or pack is refused.
 * - `grid`: Romanized sentences of the given suites and a round trip over running text (every
 *   word typed in the keyboard's own romanization with single vowels, the words before it as
 *   context), for every operating point of the rule. Prints what gained and what lost its first
 *   place against the run without the rule, also per kind of previous word. The round-trip
 *   spellings are made by a rule and are not human typing.
 * - `probe`: one key after a given previous word, with the preference of every candidate.
 * - `kinds`: how the words of a text fall into the kinds, with examples.
 * - `pairs`: which next-word positions are decided by the hand-written pair list and which by
 *   the counted pair table, how often each is right, and what other orderings would give.
 */
internal object TypingContextCli {
    const val COMMAND = "typing-context"
    private const val HELD_OUT = "v3_heldout"
    private val json = Json { ignoreUnknownKeys = true }

    fun tableOf(opts: Map<String, String>): RomanContextClassTable? {
        val path = opts["context-table"]?.takeIf { it.isNotBlank() && it != "none" } ?: return null
        return RomanContextClassTable.load(File(path).readBytes())
    }

    private fun kindsOf(spec: String?): Set<PreviousWordKind> {
        if (spec.isNullOrBlank() || spec == "all") return RomanContextConfig.ALL_KINDS
        return spec.split('+').map { PreviousWordKind.valueOf(it.trim().uppercase()) }.toSet()
    }

    /**
     * The rule of `--context-table`, `--context-weight`, `--context-cap`, `--context-kinds` and
     * `--context-follower-boost`, or `null` (the shipped rule) when neither a weight nor a boost
     * is given. `--context-follower-boost 0` without a weight is the rule switched off.
     */
    fun ruleOf(opts: Map<String, String>): RomanContextRule? {
        if (opts["context-weight"] == null && opts["context-follower-boost"] == null) return null
        val weight = opts["context-weight"]?.toDouble() ?: 0.0
        val boost = opts["context-follower-boost"]?.toDouble() ?: RomanContextConfig.DEFAULT_NUMBER_FOLLOWER_BOOST
        val table = tableOf(opts)
        require(weight <= 0.0 || table != null) { "--context-weight needs --context-table" }
        val config = RomanContextConfig(
            weight = weight,
            cap = opts["context-cap"]?.toDouble() ?: RomanContextConfig.DEFAULT_CAP,
            kinds = kindsOf(opts["context-kinds"]),
            numberFollowerBoost = boost,
        )
        return RomanContextRule(table, config)
    }

    fun run(opts: Map<String, String>) {
        for ((key, value) in opts) require(HELD_OUT !in value) { "--$key names the held-out suite" }
        if (opts["mode"] == "number-context") {
            numberContext(opts)
            return
        }
        val lexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            bytes = File(opts.getValue("ne-akd")).readBytes(),
            base = NepaliCoreLexicon.default(),
        )
        val out = StringBuilder()
        when (opts["mode"]) {
            "build" -> build(opts, lexicon, out)
            "grid" -> grid(opts, lexicon, out)
            "probe" -> probe(opts, lexicon, out)
            "followers" -> followers(opts, lexicon, out)
            "kinds" -> kinds(opts, lexicon, out)
            "pairs" -> pairs(opts, lexicon, out)
            else -> error("--mode build|grid|probe|kinds|pairs|number-context")
        }
        print(out)
        opts["out-text"]?.let { write(it, out.toString()) }
    }

    private fun write(path: String, text: String) {
        File(path).apply { parentFile?.mkdirs() }.writeText(text, StandardCharsets.UTF_8)
    }

    private fun list(opts: Map<String, String>, key: String, separator: Char = ','): List<String> =
        opts[key]?.split(separator)?.filter { it.isNotBlank() }.orEmpty()

    private fun transliteratorOf(opts: Map<String, String>, lexicon: NepaliCoreLexicon): RomanizedNepaliTransliterator {
        val english = opts["en-dict"]?.let { EnglishWordEngine.fromTsv(File(it).readText(StandardCharsets.UTF_8)) }
            ?: EnglishWordEngine.builtIn()
        return RomanizedNepaliTransliterator(lexicon = lexicon, englishEngine = english)
    }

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
    // number-context

    /**
     * `--train <train.txt> --out <raw table>`. Rows are `token<TAB>after a number<TAB>follower`,
     * sorted by token, tokens as they are written in the text (the build normalises and merges
     * them). The header names the SHA-256 of the text, so a table can be tied to the corpus whose
     * word counts the build reads.
     */
    private fun numberContext(opts: Map<String, String>) {
        val train = File(opts.getValue("train"))
        val after = HashMap<String, Int>()
        val isNumber = HashMap<String, Boolean>()
        val digest = MessageDigest.getInstance("SHA-256")
        var tokens = 0L
        var bound = 0L
        train.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
            for (line in lines) {
                digest.update(line.toByteArray(StandardCharsets.UTF_8))
                digest.update('\n'.code.toByte())
                var previous: String? = null
                for (token in line.split(' ', '\t')) {
                    if (token.isEmpty()) continue
                    tokens++
                    val before = previous
                    previous = token
                    if (before == null || token.startsWith("<")) continue
                    if (isNumber.getOrPut(before) { PreviousWordKinds.isNumber(before) }) {
                        after[token] = (after[token] ?: 0) + 1
                        bound++
                    }
                }
            }
        }
        val out = StringBuilder()
        out.append("# akshar-number-context-raw-v1\n")
        out.append("# train_sha256=").append(digest.digest().joinToString("") { "%02x".format(it) }).append('\n')
        out.append("# tokens=").append(tokens).append('\n')
        out.append("# after_number=").append(bound).append('\n')
        out.append("# token\tafter_number\tfollower\n")
        for (token in after.keys.sorted()) {
            val key = NepaliWordForms.lookupKey(DevanagariUnicodeComposer.normalizeDevanagari(token))
            val follower = if (NepaliNumberEngine.isFollower(key)) 1 else 0
            out.append(token).append('\t').append(after.getValue(token)).append('\t').append(follower).append('\n')
        }
        write(opts.getValue("out"), out.toString())
        println("number-context\t${train.path}\ttokens=$tokens\tafter_number=$bound\ttypes=${after.size}")
    }

    // ---------------------------------------------------------------------------------------------
    // build

    private fun build(opts: Map<String, String>, lexicon: NepaliCoreLexicon, out: StringBuilder) {
        val dataDir = File(opts.getValue("data-dir"))
        val registry = json.parseToJsonElement(
            File(opts["sources-json"] ?: "tools/lm/sources.json").readText(StandardCharsets.UTF_8),
        ).jsonObject
        val packs = list(opts, "packs").toSet()
        require(packs.isNotEmpty()) { "--packs base[,open-sa]" }
        val sources = registry["sources"]!!.jsonArray.map { it.jsonObject }.filter { it.text("pack") in packs }
        require(sources.isNotEmpty()) { "no source of packs $packs" }
        for (source in sources) {
            val cls = source.text("class")
            require(cls == "production" || cls == "pack") { "source ${source.text("id")} is of class $cls: refused" }
        }
        val options = ContextClassTableBuilder.Options(
            minCount = opts["min-count"]?.toInt() ?: 20,
            minPreference = opts["min-preference"]?.toDouble() ?: 0.5,
            smoothing = opts["smoothing"]?.toDouble() ?: 10.0,
            needsCompetitor = opts["competitor"] != "false",
            numberAgainstRest = opts["number-against-rest"] == "true",
        )
        val builder = ContextClassTableBuilder(lexicon)
        val perSource = ArrayList<JsonObject>()
        for (source in sources) {
            val id = source.text("id")
            val file = File(dataDir, "corpus/$id/train.txt")
            require(file.isFile) { "prepared text not found: $file" }
            val tokensBefore = builder.tokens
            val sentencesBefore = builder.sentences
            file.bufferedReader(StandardCharsets.UTF_8).useLines { lines -> lines.forEach(builder::addLine) }
            perSource.add(
                buildJsonObject {
                    put("id", id)
                    put("pack", source.text("pack"))
                    put("class", source.text("class"))
                    put("licence_spdx", source.text("licence_spdx"))
                    put("attribution", source.text("attribution"))
                    put("slice", "corpus/$id/train.txt")
                    put("sentences", builder.sentences - sentencesBefore)
                    put("tokens", builder.tokens - tokensBefore)
                },
            )
            out.append("source\t$id\t${source.text("pack")}\t${source.text("licence_spdx")}")
                .append("\tsentences=${builder.sentences - sentencesBefore}")
                .append("\ttokens=${builder.tokens - tokensBefore}\n")
        }
        val result = builder.build(options)
        val table = RomanContextClassTable.load(result.bytes)
        val names = PreviousWordKind.entries.map { it.name } + "START"
        val all = result.totals.sum()
        out.append("counted_words\t$all")
        for (i in names.indices) out.append("\t${names[i]}=${result.totals[i]}")
        out.append('\n')
        out.append("word_types\t${result.wordsSeen}\twith_min_count\t${result.wordsWithEnoughCount}")
            .append("\trows\t${table.size}\tbytes\t${result.bytes.size}")
            .append("\tcollisions\t${result.droppedForCollision.size}\n")
        opts["out"]?.let { File(it).apply { parentFile?.mkdirs() }.writeBytes(result.bytes) }
        opts["report"]?.let { path ->
            val text = StringBuilder("# word\tkey\tcount\t${names.joinToString("\t")}")
            text.append("\tpreferences ${names.take(4)}\n")
            for (row in result.rows.sortedWith(compareBy({ it.key }, { it.word }))) {
                text.append(row.word).append('\t').append(row.key).append('\t').append(row.counts.sum())
                for (count in row.counts) text.append('\t').append(count)
                for (value in row.preferences) text.append('\t').append("%.2f".format(value))
                text.append('\n')
            }
            write(path, text.toString())
        }
        opts["manifest"]?.let { path ->
            val manifest = buildJsonObject {
                put("format", "AKCC")
                put("version", RomanContextClassTable.VERSION)
                put("component", "roman-context-classes")
                put("rows", table.size)
                put("size_bytes", result.bytes.size)
                put("sha256", Sha256.hex(result.bytes))
                put("kinds", buildJsonArray { PreviousWordKind.entries.forEach { add(JsonPrimitive(it.name)) } })
                put("min_count", options.minCount)
                put("min_preference", options.minPreference)
                put("smoothing", options.smoothing)
                put("needs_competitor", options.needsCompetitor)
                put("number_against_rest", options.numberAgainstRest)
                put("counted_words", all)
                put("sentences", builder.sentences)
                put("tokens", builder.tokens)
                put("sources", buildJsonArray { perSource.forEach { add(it) } })
            }
            write(path, manifest.toString() + "\n")
        }
    }

    private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    // ---------------------------------------------------------------------------------------------
    // grid

    private class Point(val label: String, val rule: RomanContextRule?)

    /** `--points "label=weight:cap:kinds:boost;..."`; kinds is `all` or names joined by `+`. */
    private fun pointsOf(opts: Map<String, String>): List<Point> {
        val table = tableOf(opts)
        val points = ArrayList<Point>()
        // "none" is the engine without the rule, not the shipped rule, so that a point with the
        // shipped follower boost can be compared with it.
        points.add(Point("none", RomanContextRule(null, RomanContextConfig(numberFollowerBoost = 0.0))))
        for (spec in list(opts, "points", ';')) {
            val label = spec.substringBefore('=')
            val parts = spec.substringAfter('=').split(':')
            val weight = parts[0].toDouble()
            val config = RomanContextConfig(
                weight = weight,
                cap = parts.getOrNull(1)?.toDouble() ?: RomanContextConfig.DEFAULT_CAP,
                kinds = kindsOf(parts.getOrNull(2)),
                numberFollowerBoost = parts.getOrNull(3)?.toDouble() ?: 0.0,
            )
            require(weight <= 0.0 || table != null) { "point $label needs --context-table" }
            points.add(Point(label, RomanContextRule(table, config)))
        }
        return points
    }

    private fun grid(opts: Map<String, String>, lexicon: NepaliCoreLexicon, out: StringBuilder) {
        val transliterator = transliteratorOf(opts, lexicon)
        val points = pointsOf(opts)
        out.append("# table=").append(opts["context-table"] ?: "none").append('\n')
        for (dir in list(opts, "suite-dirs")) {
            val file = File(dir, "romanized_sentences.jsonl")
            val records = if (file.isFile) AksharBenchmarkCli.readJsonl(file) else emptyList()
            var reference: List<String> = emptyList()
            for (point in points) {
                val tops = records.map { rec ->
                    AksharBenchmarkCli.transliterateSentence(
                        transliterator = transliterator,
                        sentence = rec["input"]!!.jsonPrimitive.content,
                        contextRule = point.rule,
                    ).first()
                }
                if (point.rule == null) reference = tops
                var right = 0
                val changes = ArrayList<String>()
                var gained = 0
                var lost = 0
                for (i in records.indices) {
                    val rec = records[i]
                    val accepted = HashSet<String>()
                    accepted.add(rec["expected"]!!.jsonPrimitive.content)
                    rec["acceptable_alternatives"]?.jsonArray?.forEach { accepted.add(it.jsonPrimitive.content) }
                    val now = tops[i] in accepted
                    val before = reference[i] in accepted
                    if (now) right++
                    if (tops[i] != reference[i]) {
                        val sign = if (now && !before) "+" else if (!now && before) "-" else "~"
                        if (sign == "+") gained++
                        if (sign == "-") lost++
                        changes.add("  $sign ${rec["id"]!!.jsonPrimitive.content} [${reference[i]}] -> [${tops[i]}]")
                    }
                }
                out.append("sentences\t$dir\t${point.label}\tright=$right/${records.size}")
                    .append("\tgained=$gained\tlost=$lost\tother=${changes.size - gained - lost}\n")
                for (line in changes) out.append(line).append('\n')
            }
        }

        val maxWords = opts["max-words"]?.toInt() ?: 8000
        val maxExamples = opts["examples"]?.toIntOrNull() ?: 0
        val kindCount = PreviousWordKind.entries.size
        for (path in list(opts, "texts")) {
            val lines = linesOf(path, maxWords)
            var reference = HashMap<Long, String>()
            for (point in points) {
                val tops = HashMap<Long, String>()
                var total = 0
                var right = 0
                val gained = IntArray(kindCount)
                val lost = IntArray(kindCount)
                val asked = IntArray(kindCount)
                val examples = ArrayList<String>()
                for ((lineIndex, tokens) in lines.withIndex()) {
                    var prev: String? = null
                    var prevPrev: String? = null
                    for ((index, token) in tokens.withIndex()) {
                        if (!NepaliLmText.isModelWord(token)) {
                            // A number keeps its place as context, as a typed number does in the app.
                            prevPrev = null
                            prev = if (token == PreviousWordKinds.NUMBER_TOKEN) TYPED_NUMBER else null
                            continue
                        }
                        val typed = NepaliPhonetics.singleVowelRoman(NepaliPhonetics.romanize(token))
                        if (typed.isNotEmpty() && typed.all { it in 'a'..'z' }) {
                            val top = transliterator.transliterate(
                                romanizedWord = typed,
                                previousNepaliWord = prev,
                                maxCandidates = 5,
                                previousPreviousNepaliWord = prevPrev,
                                contextRule = point.rule,
                            ).firstOrNull()?.text.orEmpty()
                            val key = lineIndex.toLong() * 100_000 + index
                            tops[key] = top
                            val wanted = NepaliWordForms.lookupKey(token)
                            val now = NepaliWordForms.lookupKey(top) == wanted
                            total++
                            if (now) right++
                            val kind = prev?.let { PreviousWordKinds.of(it, lexicon).ordinal }
                            if (kind != null) asked[kind]++
                            val before = reference[key]
                            if (before != null && before != top && kind != null) {
                                val was = NepaliWordForms.lookupKey(before) == wanted
                                if (now && !was) gained[kind]++
                                if (!now && was) lost[kind]++
                                if (now != was && examples.size < maxExamples) {
                                    val sign = if (now) "+" else "-"
                                    val name = PreviousWordKind.entries[kind].name
                                    val context = prev.orEmpty()
                                    examples.add("  $sign $name $context | $typed: $before -> $top (wanted $token)")
                                }
                            }
                        }
                        prevPrev = prev
                        prev = token
                    }
                }
                if (point.rule == null) reference = tops
                out.append("roundtrip\t${File(path).name}\t${point.label}\tright=$right/$total")
                    .append("\tgained=${gained.sum()}\tlost=${lost.sum()}\tby_kind=")
                for (kind in PreviousWordKind.entries) {
                    val k = kind.ordinal
                    out.append("${kind.name}:+${gained[k]}-${lost[k]}/${asked[k]} ")
                }
                out.append('\n')
                for (line in examples) out.append(line).append('\n')
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // probe and kinds

    /**
     * The whole class of number followers through the Romanized path: each follower is typed by
     * its romanization (and by the same key with long vowels written short), alone and after
     * each previous word of `--prevs`. A row says which word came first and at which place the
     * follower stood; the last lines count the followers that came first.
     */
    private fun followers(opts: Map<String, String>, lexicon: NepaliCoreLexicon, out: StringBuilder) {
        val transliterator = transliteratorOf(opts, lexicon)
        val rule = ruleOf(opts)
        val previousWords = listOf("") + (list(opts, "prevs").ifEmpty { listOf("5", "५", "तीन", "दुई", "धेरै") })
        val first = IntArray(previousWords.size)
        var rows = 0
        out.append("# word\tkey\tin_lexicon")
        for (p in previousWords) out.append("\tafter[").append(p).append("]")
        out.append('\n')
        for (word in NepaliNumberEngine.followerWords()) {
            val roman = NepaliPhonetics.romanize(word)
            val short = roman.replace("aa", "a").replace("ee", "i").replace("oo", "u")
            for (key in linkedSetOf(roman, short)) {
                if (key.isBlank()) continue
                rows++
                out.append(word).append('\t').append(key).append('\t').append(lexicon.contains(word))
                for ((i, previous) in previousWords.withIndex()) {
                    val found = transliterator.transliterate(key, previous.ifEmpty { null }, 8, contextRule = rule)
                        .map { it.text }.filter { DevanagariUnicodeComposer.containsDevanagari(it) }
                    val place = found.indexOf(word) + 1
                    if (place == 1) first[i]++
                    out.append('\t').append(found.firstOrNull() ?: "-").append('/').append(place)
                }
                out.append('\n')
            }
        }
        for ((i, previous) in previousWords.withIndex()) {
            out.append("# follower first after [").append(previous).append("]: ").append(first[i])
                .append(" of ").append(rows).append('\n')
        }
    }

    private fun probe(opts: Map<String, String>, lexicon: NepaliCoreLexicon, out: StringBuilder) {
        val transliterator = transliteratorOf(opts, lexicon)
        val rule = ruleOf(opts) ?: RomanContextRule.DEFAULT
        val off = RomanContextRule(null, RomanContextConfig(numberFollowerBoost = 0.0))
        val key = opts.getValue("key")
        val previous = opts["prev"]
        val kind = previous?.let { PreviousWordKinds.of(it, lexicon) }
        out.append("# key=$key after [${previous.orEmpty()}] kind=${kind?.name ?: "none"}\n")
        val without = transliterator.transliterate(key, previous, 5, contextRule = off)
        val with = transliterator.transliterate(key, previous, 5, contextRule = rule)
        fun shown(list: List<org.akshar.linguistics.TransliterationCandidate>): String =
            list.joinToString(" ") { "${it.text}:${"%.4f".format(it.confidence)}" }
        out.append("without rule: ").append(shown(without)).append('\n')
        out.append("with rule:    ").append(shown(with)).append('\n')
        for (candidate in without) {
            val word = candidate.text
            if (!DevanagariUnicodeComposer.containsDevanagari(word)) continue
            out.append("  $word\tin_table=${rule.table?.contains(word) == true}")
            for (k in PreviousWordKind.entries) {
                out.append("\t${k.name}=${"%.2f".format(rule.table?.preference(word, k) ?: 0.0)}")
            }
            if (previous != null) out.append("\tshift=${"%.3f".format(rule.shiftOf(word, previous, lexicon))}")
            out.append('\n')
        }
    }

    private fun kinds(opts: Map<String, String>, lexicon: NepaliCoreLexicon, out: StringBuilder) {
        val maxWords = opts["max-words"]?.toInt() ?: 8000
        for (path in list(opts, "texts")) {
            val counts = IntArray(PreviousWordKind.entries.size)
            val examples = Array(PreviousWordKind.entries.size) { LinkedHashMap<String, Int>() }
            for (tokens in linesOf(path, maxWords)) {
                for (token in tokens) {
                    if (!NepaliLmText.isModelWord(token) && token != PreviousWordKinds.NUMBER_TOKEN) continue
                    val kind = PreviousWordKinds.of(token, lexicon).ordinal
                    counts[kind]++
                    examples[kind][token] = (examples[kind][token] ?: 0) + 1
                }
            }
            val all = counts.sum().coerceAtLeast(1)
            for (kind in PreviousWordKind.entries) {
                val top = examples[kind.ordinal].entries.sortedByDescending { it.value }.take(25)
                out.append("kinds\t${File(path).name}\t${kind.name}\t${counts[kind.ordinal]}")
                    .append("\t${"%.1f".format(100.0 * counts[kind.ordinal] / all)}%")
                    .append("\t").append(top.joinToString(" ") { "${it.key}:${it.value}" }).append('\n')
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // pairs

    private class Probe(val id: String, val previousPrevious: String?, val previous: String, val accepted: Set<String>)

    private fun pairProbes(opts: Map<String, String>): Map<String, List<Probe>> {
        val sets = LinkedHashMap<String, List<Probe>>()
        for (dir in list(opts, "suite-dirs")) {
            val aligned = ArrayList<Probe>()
            val sentences = File(dir, "romanized_sentences.jsonl")
            for (rec in if (sentences.isFile) AksharBenchmarkCli.readJsonl(sentences) else emptyList()) {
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
        }
        val maxWords = opts["max-words"]?.toInt() ?: 8000
        for (path in list(opts, "texts")) {
            val probes = ArrayList<Probe>()
            for ((lineIndex, tokens) in linesOf(path, maxWords).withIndex()) {
                for (i in 1 until tokens.size) {
                    if (!NepaliLmText.isModelWord(tokens[i]) || !NepaliLmText.isModelWord(tokens[i - 1])) continue
                    val before = if (i >= 2 && NepaliLmText.isModelWord(tokens[i - 2])) tokens[i - 2] else null
                    probes.add(Probe("$lineIndex#$i", before, tokens[i - 1], setOf(tokens[i])))
                }
            }
            sets[File(path).name] = probes
        }
        return sets
    }

    /**
     * Next-word positions by the source of their candidates. "Hand" is the pair and triple list
     * written in the source (`LexiconBigrams`, `LexiconTrigrams`), "counted" the pair table of the
     * dictionary file, whose weights are scaled corpus counts. The orderings compared:
     * `shipped` (hand weight plus scaled counted weight), `counted_first`, `hand_first`, and
     * `hand_xF` (the hand weight times F plus the scaled counted weight).
     */
    private fun pairs(opts: Map<String, String>, lexicon: NepaliCoreLexicon, out: StringBuilder) {
        val slots = opts["slots"]?.toInt() ?: 3
        val factors = list(opts, "hand-factors").map { it.toDouble() }.ifEmpty { listOf(0.75, 0.5, 0.35, 0.25) }
        val orderings = LinkedHashMap<String, (Int?, Int?) -> Double>()
        orderings["shipped"] = { hand, counted -> (hand ?: 0) + (counted ?: 0).toDouble() }
        orderings["counted_first"] = { hand, counted ->
            if (counted != null) 1000.0 + counted + (hand ?: 0) / 1000.0 else (hand ?: 0).toDouble()
        }
        orderings["hand_first"] = { hand, counted ->
            if (hand != null) 1000.0 + hand + (counted ?: 0) / 1000.0 else (counted ?: 0).toDouble()
        }
        for (factor in factors) {
            orderings["hand_x$factor"] = { hand, counted -> (hand ?: 0) * factor + (counted ?: 0) }
        }
        out.append("# hand pairs=${lexicon.bigramCount} slots=$slots\n")
        val listChanges = opts["changes"] == "true"
        for ((name, probes) in pairProbes(opts)) {
            var answered = 0
            var handOnlyPositions = 0
            var countedOnlyPositions = 0
            var bothPositions = 0
            // Positions by the source of the shipped first word: [hand, counted, both] x [n, right].
            val firstBy = Array(3) { IntArray(2) }
            var disagree = 0
            var disagreeHandRight = 0
            var disagreeCountedRight = 0
            val first = IntArray(orderings.size)
            val within = IntArray(orderings.size)
            val changes = ArrayList<String>()
            for (probe in probes) {
                val previous = DevanagariUnicodeComposer.normalizeDevanagari(probe.previous.trim())
                val prevPrev = probe.previousPrevious?.let { DevanagariUnicodeComposer.normalizeDevanagari(it.trim()) }
                val hand = lexicon.nextWordWeights(prevPrev, previous).filterKeys { mayOffer(it, lexicon) }
                val counted = lexicon.mweNextWords(previous, 64)
                    .associate { it.first to NepaliWordPredictor.scaledPhraseWeight(it.second) }
                    .filterKeys { mayOffer(it, lexicon) }
                if (hand.isEmpty() && counted.isEmpty()) continue
                answered++
                when {
                    counted.isEmpty() -> handOnlyPositions++
                    hand.isEmpty() -> countedOnlyPositions++
                    else -> bothPositions++
                }
                val words = hand.keys + counted.keys
                var shippedList: List<String> = emptyList()
                for ((index, ordering) in orderings.values.withIndex()) {
                    val ranked = words.sortedWith(
                        compareByDescending<String> { ordering(hand[it], counted[it]) }
                            .thenByDescending { lexicon.frequencyOf(it) }
                            .thenBy { it },
                    ).take(slots)
                    if (index == 0) shippedList = ranked
                    if (ranked.first() in probe.accepted) first[index]++
                    if (ranked.any { it in probe.accepted }) within[index]++
                    if (listChanges && index > 0 && ranked != shippedList) {
                        val was = shippedList.first() in probe.accepted
                        val now = ranked.first() in probe.accepted
                        if (was != now) {
                            val context = listOfNotNull(probe.previousPrevious, probe.previous).joinToString(" ")
                            val sign = if (now) "+" else "-"
                            val label = orderings.keys.elementAt(index)
                            val wants = probe.accepted.joinToString("/")
                            changes.add("  $sign $label ${probe.id} [$context] wants $wants: $shippedList -> $ranked")
                        }
                    }
                }
                val top = shippedList.first()
                val source = if (top in hand && top in counted) 2 else if (top in hand) 0 else 1
                firstBy[source][0]++
                if (top in probe.accepted) firstBy[source][1]++
                if (hand.isNotEmpty() && counted.isNotEmpty()) {
                    val handTop = hand.entries.sortedWith(
                        compareByDescending<Map.Entry<String, Int>> { it.value }
                            .thenByDescending { lexicon.frequencyOf(it.key) }.thenBy { it.key },
                    ).first().key
                    val countedTop = counted.entries.sortedWith(
                        compareByDescending<Map.Entry<String, Int>> { it.value }
                            .thenByDescending { lexicon.frequencyOf(it.key) }.thenBy { it.key },
                    ).first().key
                    if (handTop != countedTop) {
                        disagree++
                        if (handTop in probe.accepted) disagreeHandRight++
                        if (countedTop in probe.accepted) disagreeCountedRight++
                    }
                }
            }
            out.append("pairs\t$name\tn=${probes.size}\tanswered=$answered\thand_only=$handOnlyPositions")
                .append("\tcounted_only=$countedOnlyPositions\tboth=$bothPositions\n")
            out.append("  shipped first word from hand: ${firstBy[0][0]} right ${firstBy[0][1]}; from counted: ")
                .append("${firstBy[1][0]} right ${firstBy[1][1]}; in both: ${firstBy[2][0]} right ${firstBy[2][1]}\n")
            out.append("  both have candidates and disagree: $disagree; hand first right $disagreeHandRight; ")
                .append("counted first right $disagreeCountedRight\n")
            for ((index, label) in orderings.keys.withIndex()) {
                out.append("  ordering $label\tfirst=${first[index]}\twithin$slots=${within[index]}\n")
            }
            for (line in changes) out.append(line).append('\n')
        }
    }

    /** The predictor's filter: a word the lexicon knows must be allowed for next-word prediction. */
    private fun mayOffer(word: String, lexicon: NepaliCoreLexicon): Boolean {
        val use = NepaliMorphology.recognise(word, lexicon, null)
            .eligibility(LexiconFeature.NEXT_WORD_PREDICTION, false)?.use
        return use == null || use >= CandidateUse.PENALIZED
    }

    /** What a number in prepared text (`<num>`) is replaced by as the previous word: a typed digit. */
    private const val TYPED_NUMBER = "\u096B"
}

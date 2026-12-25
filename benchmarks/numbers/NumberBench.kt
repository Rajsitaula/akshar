/*
 * Scores recognised text against spoken numbers: exact numerical accuracy, word and character error rate,
 * and what kind of error each wrong clip is. Benchmark only. Nothing here is compiled into the app.
 *
 * usage: NumberBench --table <split.tsv> --hyp <file.jsonl> [--stage live,punct] [--label text]
 *                    [--by take|variant|length] [--examples N] [--json <out.json>]
 *        NumberBench --words <from> <to>      the reference words of each value, one per line
 * The table is the split list written by tools/make_splits.py; the hypothesis file is `akshar.voice.hyp/1`
 * as written by benchmarks/shrota/run.sh --hyp-out. See benchmarks/numbers/README.md.
 */

package numberbench

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.NepaliDigits
import org.akshar.linguistics.numbers.NepaliNumberEngine
import org.akshar.linguistics.numbers.NumberExpression
import java.io.File
import java.text.Normalizer
import kotlin.math.min

/** One clip of the split table. */
class NumberClip(
    val stem: String,
    val split: String,
    val kind: String,
    val take: String,
    val variant: String,
    val values: List<Long>,
    val words: String,
)

enum class Outcome { CORRECT, EMPTY, SPLIT_OR_MERGED, WRONG_NUMBER, NON_NUMBER }

object NumberReading {
    private val punctuation = Regex("[\\p{P}\\p{S}]")
    private val spaces = Regex("\\s+")

    /** The scoring normalization of benchmarks/shrota: NFC, lower case, punctuation and symbols to spaces. */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
            .replace(punctuation, " ").replace(spaces, " ").trim()

    fun tokens(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

    /** `true` when some reading of [tokens] as consecutive numbers gives exactly [values]. */
    fun matches(tokens: List<String>, values: List<Long>): Boolean = match(tokens, 0, values, 0)

    private fun match(tokens: List<String>, i: Int, values: List<Long>, j: Int): Boolean {
        if (i == tokens.size) return j == values.size
        if (j == values.size) return false
        val token = tokens[i]
        // A run of single digits written as one string (a phone-number style sequence).
        if (token.length >= DIGIT_RUN && token.all { NepaliDigits.isDigit(it) }) {
            var k = j
            var whole = true
            for (c in token) {
                if (k < values.size && values[k] == NepaliDigits.digitValue(c).toLong()) k++ else whole = false
            }
            if (whole && match(tokens, i + 1, values, k)) return true
        }
        for (length in 1..min(MAX_SPAN, tokens.size - i)) {
            val value = NepaliNumberEngine.valueOf(tokens.subList(i, i + length).joinToString(" ")) ?: continue
            if (value == values[j] && match(tokens, i + length, values, j + 1)) return true
        }
        return false
    }

    /** The same question with every space taken out first: right letters, wrong word boundaries. */
    fun matchesJoined(tokens: List<String>, values: List<Long>): Boolean =
        matchJoined(tokens.joinToString(""), 0, values, 0)

    private fun matchJoined(text: String, at: Int, values: List<Long>, j: Int): Boolean {
        if (at == text.length) return j == values.size
        if (j == values.size) return false
        for (end in at + 1..min(text.length, at + MAX_WORD)) {
            val piece = text.substring(at, end)
            var value = NepaliNumberEngine.valueOf(piece)
            if (value == null) {
                // Two words written as one: `एकसय`.
                for (cut in 1 until piece.length) {
                    value = NepaliNumberEngine.valueOf(piece.substring(0, cut) + " " + piece.substring(cut))
                    if (value != null) break
                }
            }
            if (value == values[j] && matchJoined(text, end, values, j + 1)) return true
        }
        return false
    }

    /** `true` when the right numbers stand somewhere inside [tokens], with other words around them. */
    fun contains(tokens: List<String>, values: List<Long>): Boolean {
        for (from in tokens.indices) for (to in from + 1..tokens.size) {
            if (matches(tokens.subList(from, to), values)) return true
        }
        return false
    }

    fun outcome(text: String, values: List<Long>): Outcome {
        val tokens = tokens(text)
        return when {
            tokens.isEmpty() -> Outcome.EMPTY
            matches(tokens, values) -> Outcome.CORRECT
            matchesJoined(tokens, values) -> Outcome.SPLIT_OR_MERGED
            tokens.all { NepaliNumberEngine.valueOf(it) != null } -> Outcome.WRONG_NUMBER
            else -> Outcome.NON_NUMBER
        }
    }

    /** [tokens] with every number word in its canonical spelling, so that `बिस` and `बीस` compare equal. */
    fun foldSpelling(tokens: List<String>): List<String> = tokens.map { token ->
        if (token.any { NepaliDigits.isDigit(it) }) return@map token
        val value = NepaliNumberEngine.valueOf(token) ?: return@map token
        NepaliNumberEngine.words(NumberExpression.Plain(value))
    }

    fun <T> distance(ref: List<T>, hyp: List<T>): Int {
        var row = IntArray(hyp.size + 1) { it }
        for (i in 1..ref.size) {
            val next = IntArray(hyp.size + 1)
            next[0] = i
            for (j in 1..hyp.size) {
                next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (ref[i - 1] != hyp[j - 1]) 1 else 0)
            }
            row = next
        }
        return row[hyp.size]
    }

    private const val MAX_SPAN = 3
    private const val MAX_WORD = 14
    private const val DIGIT_RUN = 6
}

/** Counts for one group of clips and one stage. */
class Tally {
    var clips = 0
    val outcomes = IntArray(Outcome.entries.size)
    var rightWithExtraWords = 0
    var digitExact = 0
    var refWords = 0
    var wordErrors = 0
    var foldedWordErrors = 0
    var refChars = 0
    var charErrors = 0

    fun add(clip: NumberClip, text: String) {
        clips++
        val tokens = NumberReading.tokens(text)
        val outcome = NumberReading.outcome(text, clip.values)
        outcomes[outcome.ordinal]++
        if (outcome == Outcome.NON_NUMBER && NumberReading.contains(tokens, clip.values)) rightWithExtraWords++
        val digits = clip.values.joinToString(" ") { NepaliDigits.format(it, DigitSystem.DEVANAGARI) }
        if (NumberReading.normalize(text) == digits) digitExact++
        val ref = NumberReading.tokens(clip.words)
        refWords += ref.size
        wordErrors += NumberReading.distance(ref, tokens)
        foldedWordErrors += NumberReading.distance(NumberReading.foldSpelling(ref), NumberReading.foldSpelling(tokens))
        val refText = ref.joinToString(" ").toList()
        refChars += refText.size
        charErrors += NumberReading.distance(refText, tokens.joinToString(" ").toList())
    }

    fun accuracy(): Double = if (clips == 0) 0.0 else 100.0 * outcomes[Outcome.CORRECT.ordinal] / clips
    fun wer(): Double = if (refWords == 0) 0.0 else 100.0 * wordErrors / refWords
    fun foldedWer(): Double = if (refWords == 0) 0.0 else 100.0 * foldedWordErrors / refWords
    fun cer(): Double = if (refChars == 0) 0.0 else 100.0 * charErrors / refChars

    fun row(label: String): String = String.format(
        "%-22s %6d %7.2f%% %7.2f%% %7.2f%% %7.2f%% %6d %6d %6d %6d %6d %6d",
        label, clips, accuracy(), wer(), foldedWer(), cer(),
        outcomes[Outcome.WRONG_NUMBER.ordinal], outcomes[Outcome.SPLIT_OR_MERGED.ordinal],
        outcomes[Outcome.NON_NUMBER.ordinal], rightWithExtraWords, outcomes[Outcome.EMPTY.ordinal], digitExact,
    )

    fun json(): JsonObject = buildJsonObject {
        put("clips", clips)
        put("exact_numerical_accuracy_pct", accuracy())
        put("wer_pct", wer())
        put("wer_spelling_folded_pct", foldedWer())
        put("cer_pct", cer())
        for (outcome in Outcome.entries) put(outcome.name.lowercase(), outcomes[outcome.ordinal])
        put("non_number_with_right_number_inside", rightWithExtraWords)
        put("digit_string_exact", digitExact)
    }

    companion object {
        val HEADER: String = String.format(
            "%-22s %6s %8s %8s %8s %8s %6s %6s %6s %6s %6s %6s",
            "group", "clips", "num-acc", "WER", "WER-fold", "CER", "wrong", "split", "nonnum", "(+num)", "empty",
            "digit=",
        )
    }
}

private fun magnitude(clip: NumberClip): String = when {
    clip.values.size > 1 -> "sequence"
    clip.values[0] < 10 -> "0-9"
    clip.values[0] < 100 -> "10-99"
    clip.values[0] < 1000 -> "100-999"
    else -> "1000+"
}

fun main(args: Array<String>) {
    if (args.size == 3 && args[0] == "--words") {
        // The reference spelling of each value, from the engine: one `value<TAB>words` line per number.
        for (value in args[1].toLong()..args[2].toLong()) {
            println("$value\t" + NepaliNumberEngine.words(NumberExpression.Plain(value)))
        }
        return
    }
    if (args.size in 2..3 && args[0] == "--read") {
        // How the engine reads each spelling of a list (one per line), and with a lexicon file as third
        // argument whether the keyboard lists it and how often: `word<TAB>value<TAB>number word<TAB>listed`.
        val lexicon = args.getOrNull(2)?.let {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(
                bytes = File(it).readBytes(), base = NepaliCoreLexicon.default(), verifyChecksum = true,
            )
        }
        for (word in File(args[1]).readLines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val listed = when {
                lexicon == null -> ""
                word in lexicon -> "listed, frequency ${lexicon.frequencyOf(word)}"
                else -> "not listed"
            }
            val value = NepaliNumberEngine.valueOf(word)?.toString() ?: "-"
            println("$word\t$value\t${NepaliNumberEngine.isNumberWord(word)}\t$listed")
        }
        return
    }
    val options = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        require(args[i].startsWith("--") && i + 1 < args.size) { "unexpected argument '${args[i]}'" }
        options[args[i]] = args[i + 1]
        i += 2
    }
    val table = File(options["--table"] ?: error("--table <split.tsv> is required"))
    val hyp = File(options["--hyp"] ?: error("--hyp <file.jsonl> is required"))
    val stages = (options["--stage"] ?: "raw,live,punct").split(',')
    val by = options["--by"]
    val examples = (options["--examples"] ?: "0").toInt()

    val clips = HashMap<String, NumberClip>()
    for (line in table.readLines()) {
        if (line.isBlank() || line.startsWith("clip\t")) continue
        val c = line.split('\t')
        clips[c[0]] = NumberClip(c[0], c[1], c[2], c[4], c[5], c[6].split(' ').map { it.toLong() }, c[7])
    }
    val heldOut = clips.values.any { it.split != "dev" }
    require(examples == 0 || !heldOut) { "--examples prints recognised text: allowed on a dev split only" }
    // One line per clip and stage: what was expected, what was written and how it was read.
    val perClip = options["--clips-out"]?.let { File(it) }
    require(perClip == null || !heldOut) { "--clips-out writes recognised text: allowed on a dev split only" }
    val clipLines = ArrayList<String>()

    val overall = stages.associateWith { Tally() }
    val groups = stages.associateWith { sortedMapOf<String, Tally>() }
    val segments = sortedMapOf<Int, Int>()
    var forcedSplits = 0
    var rawOnly = 0
    var seen = 0
    val shown = ArrayList<String>()
    hyp.forEachLine { line ->
        if (line.isBlank()) return@forEachLine
        val item = Json.parseToJsonElement(line).jsonObject
        val stem = item.getValue("id").jsonPrimitive.content.substringAfterLast(':')
        val clip = clips[stem] ?: return@forEachLine
        seen++
        val texts = item.getValue("stages").jsonObject
        for (stage in stages) {
            val text = texts[stage]?.jsonPrimitive?.content ?: continue
            overall.getValue(stage).add(clip, text)
            if (perClip != null) {
                val read = NumberReading.tokens(text)
                    .joinToString(" ") { NepaliNumberEngine.valueOf(it)?.toString() ?: "?" }
                clipLines.add(
                    listOf(
                        clip.stem, stage, clip.values.joinToString(" "), NumberReading.outcome(text, clip.values).name,
                        read, text.trim(),
                    ).joinToString("\t"),
                )
            }
            val keys = ArrayList<String>()
            keys.add("magnitude " + magnitude(clip))
            when (by) {
                "take" -> keys.add("take " + clip.take.padStart(2, '0'))
                "variant" -> keys.add("variant " + clip.variant.padStart(2, '0'))
                "length" -> keys.add("length " + clip.values.size.toString().padStart(2, '0'))
            }
            for (key in keys) groups.getValue(stage).getOrPut(key) { Tally() }.add(clip, text)
            if (shown.size < examples && stage == stages.last() &&
                NumberReading.outcome(text, clip.values) != Outcome.CORRECT
            ) {
                val all = stages.joinToString("\t") { "$it=${texts[it]?.jsonPrimitive?.content}" }
                shown.add("${clip.stem}\tref=${clip.words}\t$all")
            }
        }
        val live = item["meta"]?.jsonObject?.get("live_segments")?.jsonArray
        if (live != null) {
            segments.merge(live.size, 1, Int::plus)
            forcedSplits += live.count { it.jsonObject["forced_split"]?.jsonPrimitive?.content == "true" }
            val raw = texts["raw"]?.jsonPrimitive?.content
            if (live.isEmpty() && raw != null && NumberReading.tokens(raw).isNotEmpty()) rawOnly++
        }
    }

    println("table: ${table.name} (${clips.size} clips), hypotheses: ${hyp.name}, scored: $seen" +
        (options["--label"]?.let { ", $it" } ?: ""))
    println("machine: " + System.getProperty("os.arch") + " " + System.getProperty("os.name") + ", JVM " +
        System.getProperty("java.version") + " (desktop JVM, not Android)")
    for (stage in stages) {
        println()
        println("stage $stage")
        println(Tally.HEADER)
        println(overall.getValue(stage).row("all"))
        for ((key, tally) in groups.getValue(stage)) println(tally.row(key))
    }
    if (segments.isNotEmpty()) {
        println()
        val counts = segments.entries.joinToString(", ") { "${it.key}: ${it.value}" }
        println("segments per clip (live recognizer): $counts; forced splits: $forcedSplits")
        println("clips with no segment although the whole-clip raw decode has text: $rawOnly")
    }
    for (line in shown) println(line)
    perClip?.let { file ->
        file.absoluteFile.parentFile.mkdirs()
        file.writeText("clip\tstage\tvalues\toutcome\tread\ttext\n" + clipLines.joinToString("") { it + "\n" })
    }

    options["--json"]?.let { out ->
        val json = buildJsonObject {
            put("table", table.name)
            put("hypotheses", hyp.name)
            put("scored", seen)
            put("runtime", "desktop JVM " + System.getProperty("java.version") + ", " + System.getProperty("os.arch"))
            put("android", "NOT_MEASURED")
            putJsonObject("stages") {
                for (stage in stages) putJsonObject(stage) {
                    put("all", overall.getValue(stage).json())
                    for ((key, tally) in groups.getValue(stage)) put(key, tally.json())
                }
            }
            putJsonObject("segments_per_clip") { for ((count, clipCount) in segments) put(count.toString(), clipCount) }
            put("forced_splits", forcedSplits)
            put("no_segment_but_raw_text", rawOnly)
        }
        File(out).writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), json) + "\n")
    }
}

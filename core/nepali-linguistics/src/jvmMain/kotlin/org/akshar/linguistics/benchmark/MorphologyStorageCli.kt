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

import org.akshar.linguistics.AksharBinaryLexicon
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.DictionaryRow
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.MorphWeights
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.RecognitionCache
import org.akshar.linguistics.morph.Spelling
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.random.Random

/**
 * Compares storing inflected forms with storing roots and recognising the forms by rule.
 *
 * ```
 * MorphologyStorageCli split --lexicon list.akd --out dir [--base default]
 * MorphologyStorageCli check --lexicon roots.akd --words inflected.txt --out lost.txt [--base default]
 * MorphologyStorageCli measure --name roots --lexicon roots.akd --rules true \
 *     --inflected dir/inflected.txt --non-words non_words.txt --text test=words.tsv [--text news=words.tsv]
 * ```
 *
 * `split` writes `full.tsv` (the whole list), `roots.tsv` (the list without the regular forms of its
 * other words), `roots_kept.tsv` (the same plus the few forms the rules need to see listed before
 * they believe a root, such as one case form of a noun that is also a verb form), `inflected.txt`
 * and `plan.tsv`: for every regular form its stored weight, its root, its rule and the weight the
 * engine derives for it when it is not stored.
 * `measure` prints one table row per question for one lexicon. It is run once per lexicon, in a JVM
 * of its own, so that the memory of one does not count for the other.
 */
object MorphologyStorageCli {

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = args.drop(1).chunked(2).groupBy({ it[0].removePrefix("--") }, { it[1] })
        tailRoots = opts["tail-roots"]?.get(0)?.toBooleanStrictOrNull()
        tailNeighbourCost = opts["tail-neighbour-cost"]?.get(0)?.toDoubleOrNull()
        tailMissingConjunct = opts["tail-missing-conjunct"]?.get(0)?.toBooleanStrictOrNull()
        when (args[0]) {
            "split" -> split(
                File(opts.getValue("lexicon")[0]),
                File(opts.getValue("out")[0]).apply { mkdirs() },
                opts["base"]?.get(0) == "default",
            )
            "check" -> check(opts)
            "measure" -> measure(opts)
            "cache" -> cache(opts)
            "roman" -> roman(opts)
            "labels" -> labels(opts)
            "load" -> loadCost(opts)
            "tail" -> tailCheck(opts)
            else -> error("unknown command ${args[0]}")
        }
    }

    private fun rows(entries: Collection<NepaliCoreLexicon.Entry>) =
        "# akshar-dict-v1\n" + entries.joinToString("") { "${it.word}\t${it.frequency}\t${it.flags}\n" }

    /** The lexicon of [file]; with [starter] behind the built-in starter list, as the keyboard loads it. */
    private fun load(file: File, starter: Boolean): NepaliCoreLexicon {
        val lexicon = if (starter && file.name.endsWith(".akd")) {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(file.readBytes())
        } else {
            MorphologyAnalyseCli.loadLexicon(file)
        }
        val before = lexicon.eligibility
        val config = before.copy(
            recognitionTailRoots = tailRoots ?: before.recognitionTailRoots,
            recognitionOnlyNeighbourMaxEditCost = tailNeighbourCost ?: before.recognitionOnlyNeighbourMaxEditCost,
            recognitionOnlyMissingConjunctMember = tailMissingConjunct ?: before.recognitionOnlyMissingConjunctMember,
        )
        return if (config == before) lexicon else lexicon.withEligibility(config)
    }

    /** `--tail-roots true|false`: an operating point other than the shipped one, for the sweep. */
    private var tailRoots: Boolean? = null

    /** `--tail-neighbour-cost 1.5`: [LexiconEligibilityConfig.recognitionOnlyNeighbourMaxEditCost]. */
    private var tailNeighbourCost: Double? = null

    /** `--tail-missing-conjunct true`: [LexiconEligibilityConfig.recognitionOnlyMissingConjunctMember]. */
    private var tailMissingConjunct: Boolean? = null

    /** Prints and writes the words of a list that [NepaliMorphology.isRecognised] refuses. */
    /**
     * Romanized lookup of words that may not be stored: each word of the list is typed in its own
     * romanization and the place of the word among the five candidates is written down (0 when it
     * is not offered). Run on the full dictionary and on a smaller one to compare word by word.
     */
    private fun roman(opts: Map<String, List<String>>) {
        val lexicon = load(File(opts.getValue("lexicon")[0]), opts["base"]?.get(0) == "default")
        val limit = opts["sample"]?.get(0)?.toInt() ?: Int.MAX_VALUE
        val words = File(opts.getValue("words")[0]).readLines().filter { it.isNotEmpty() }
            .shuffled(Random(SEED)).take(limit)
        val transliterator = RomanizedNepaliTransliterator(lexicon = lexicon)
        // "short" types every long vowel once, as most people do; the default doubles them.
        val short = opts["style"]?.get(0) == "short"
        val places = IntArray(ROMAN_CANDIDATES + 1)
        File(opts.getValue("out")[0]).bufferedWriter().use { out ->
            out.write("word\troman\tplace\tfirst\n")
            for (word in words) {
                val own = NepaliPhonetics.romanize(word)
                val typed = if (short) NepaliPhonetics.singleVowelRoman(own) else own
                val candidates = transliterator.transliterate(typed, maxCandidates = ROMAN_CANDIDATES)
                val place = candidates.indexOfFirst { it.text == word } + 1
                places[place]++
                out.write("$word\t$typed\t$place\t${candidates.firstOrNull()?.text.orEmpty()}\n")
            }
        }
        val name = opts["name"]?.get(0) ?: "roman"
        println("$name\twords\t${words.size}\tplace_1\t${places[1]}\tplace_2_3\t${places[2] + places[3]}" +
            "\tplace_4_5\t${places[4] + places[5]}\tnot_offered\t${places[0]}")
    }

    /**
     * Labelled words against one lexicon. Input rows are `word<TAB>label`. For each word: whether
     * autocorrection takes it for a word (`accepted`), its tier, the place of the word among the
     * five candidates when it is typed in its own romanization with single vowels (`offered` is a
     * place from 1 to 3), whether autocorrection would replace it on its own (`corrected`), and the
     * word the suggestion row shows before the typed word when nothing is opted in (`shown_first`,
     * empty when the typed word comes first). One summary row per label; `accepted_other_first`
     * counts accepted words that see another word first, `in_tail_other_first` the tail words.
     */
    private fun labels(opts: Map<String, List<String>>) {
        val loaded = load(File(opts.getValue("lexicon")[0]), opts["base"]?.get(0) == "default")
        val lexicon = AksharDictionaryLoader.attachAliases(loaded, opts["aliases"]?.get(0)?.let { File(it).readText() })
        val name = opts["name"]?.get(0) ?: "labels"
        val transliterator = RomanizedNepaliTransliterator(lexicon = lexicon)
        val autocorrect = NepaliAutocorrectEngine(lexicon = lexicon)
        val rows = File(opts.getValue("words")[0]).readLines().filter { it.isNotEmpty() }.map { it.split('\t') }
        val totals = sortedMapOf<String, IntArray>()
        File(opts.getValue("out")[0]).bufferedWriter().use { out ->
            out.write("word\tlabel\taccepted\ttier\tlisted\tin_tail\tplace\tfirst\tcorrected_to\tshown_first\n")
            for (row in rows) {
                val word = row[0]
                val label = row.getOrElse(1) { "-" }
                val recognition = NepaliMorphology.recognise(word, lexicon, null, weakRoots = true)
                val accepted = autocorrect.isValidWord(word)
                val typed = NepaliPhonetics.singleVowelRoman(NepaliPhonetics.romanize(word))
                val candidates = transliterator.transliterate(typed, maxCandidates = ROMAN_CANDIDATES)
                val place = candidates.indexOfFirst { it.text == word } + 1
                val commit = autocorrect.suggest(typed = word, maxCandidates = 5, conservativeAutocorrectOptIn = true)
                    .firstOrNull { it.isAutoCommit }?.text?.takeIf { it != word }.orEmpty()
                val inTail = lexicon.binaryIndex?.inRecognitionTail(word) == true
                // What the suggestion row shows before the typed word, with nothing opted in.
                val shownFirst = autocorrect.suggest(typed = word, maxCandidates = 5).firstOrNull()
                    ?.takeIf { !it.isVerbatim && it.text != word }?.text.orEmpty()
                val t = totals.getOrPut(label) { IntArray(8) }
                t[0]++
                if (accepted) t[1]++
                if (place == 1) t[2]++
                if (place in 1..3) t[3]++
                if (commit.isNotEmpty()) t[4]++
                if (inTail) t[5]++
                if (accepted && shownFirst.isNotEmpty()) t[6]++
                if (inTail && shownFirst.isNotEmpty()) t[7]++
                out.write(
                    "$word\t$label\t${if (accepted) 1 else 0}\t${recognition.tier?.name ?: "-"}\t" +
                        "${if (recognition.isListed) 1 else 0}\t${if (inTail) 1 else 0}\t$place\t" +
                        "${candidates.firstOrNull()?.text.orEmpty()}\t$commit\t$shownFirst\n",
                )
            }
        }
        for ((label, t) in totals) {
            println(
                "$name\tlabel\t$label\twords\t${t[0]}\taccepted\t${t[1]}\toffered_first\t${t[2]}" +
                    "\toffered_top3\t${t[3]}\tcorrected_away\t${t[4]}\tin_tail\t${t[5]}" +
                    "\taccepted_other_first\t${t[6]}\tin_tail_other_first\t${t[7]}",
            )
        }
    }

    /**
     * The recognition tail is exact: every word of `--words` (the list the tail was compiled from,
     * plain or gzip) is found, and no string that is not in that list is. The strings that must not
     * be found are made from the words themselves (a letter less at either end, a letter or a
     * halanta more, the letters in reverse), which are the nearest things to a member. A lookup
     * normalizes what it is given, so a made string whose normal form is a member is that member
     * written another way and is no test; every string found wrongly is printed to the error stream.
     */
    private fun tailCheck(opts: Map<String, List<String>>) {
        val name = opts["name"]?.get(0) ?: "tail"
        val binary = AksharBinaryLexicon.fromBytes(File(opts.getValue("lexicon")[0]).readBytes())
        val file = File(opts.getValue("words")[0])
        val stream = if (file.name.endsWith(".gz")) GZIPInputStream(file.inputStream()) else file.inputStream()
        val words = stream.bufferedReader().useLines { lines -> lines.filter { it.isNotEmpty() }.toList() }
        val members = words.toHashSet()
        words.mapTo(members) { DevanagariUnicodeComposer.normalizeDevanagari(it) }
        val missing = words.count { !binary.inRecognitionTail(it) }
        var probes = 0
        var falsePositives = 0
        fun probe(text: String) {
            if (text.isEmpty() || text in members) return
            if (DevanagariUnicodeComposer.normalizeDevanagari(text) in members) return
            probes++
            if (binary.inRecognitionTail(text)) {
                falsePositives++
                System.err.println("$name\tfalse_positive\t$text")
            }
        }
        for (word in words) {
            probe(word.dropLast(1))
            probe(word.drop(1))
            probe(word + "क")
            probe(word + "\u094D")
            probe(word.reversed())
        }
        println(
            "$name\ttail_words\t${binary.recognitionTailCount}\tlisted\t${members.size}\tmissing\t$missing" +
                "\tprobes\t$probes\tfalse_positives\t$falsePositives",
        )
    }

    /** Reading and parsing one lexicon file: the best and the median of several runs, and the heap it holds. */
    private fun loadCost(opts: Map<String, List<String>>) {
        val file = File(opts.getValue("lexicon")[0])
        val name = opts["name"]?.get(0) ?: "load"
        val starter = opts["base"]?.get(0) == "default"
        val times = ArrayList<Double>()
        var kept: NepaliCoreLexicon? = null
        val before = usedHeap()
        repeat(LOAD_RUNS) {
            val t0 = System.nanoTime()
            val lexicon = load(file, starter)
            lexicon.entry("गर्नुहुन्छ")
            times.add((System.nanoTime() - t0) / 1e6)
            if (kept == null) kept = lexicon
        }
        val heap = usedHeap() - before
        val sorted = times.sorted()
        println(
            "$name\tfile_bytes\t${file.length()}\tentries\t${kept!!.size}" +
                "\ttail\t${kept!!.binaryIndex?.recognitionTailCount ?: 0}" +
                "\tfirst_load_ms\t${"%.1f".format(times[0])}" +
                "\tmedian_load_ms\t${"%.1f".format(sorted[sorted.size / 2])}" +
                "\theap_after_bytes\t$heap",
        )
    }

    private fun check(opts: Map<String, List<String>>) {
        val lexicon = load(File(opts.getValue("lexicon")[0]), opts["base"]?.get(0) == "default")
        val words = File(opts.getValue("words")[0]).readLines().filter { it.isNotEmpty() }
        // `--up-to ALTERNATIVE`: also count what the corrector leaves alone by rule (joined words,
        // accepted alternatives), which is the question when the list is one of recognition words.
        val upTo = opts["up-to"]?.get(0)?.let { Spelling.valueOf(it) } ?: Spelling.VARIANT
        val lost = words.filter { !NepaliMorphology.isRecognised(it, lexicon, upTo = upTo) }
        File(opts.getValue("out")[0]).writeText(lost.joinToString("") { it + "\n" })
        println("checked ${words.size} not recognised ${lost.size}")
    }

    /**
     * With [starter] the question is asked as the keyboard asks it: the file stands behind the
     * built-in starter list, only entries of the file can leave, and a starter word stays a root.
     */
    private fun split(file: File, out: File, starter: Boolean = false) {
        val lexicon = load(file, starter)
        val binary = lexicon.binaryIndex
        val all = if (starter && binary != null) {
            List(binary.wordCount) { lexicon.entry(binary.entryAt(it).word)!! }
        } else {
            lexicon.topEntries(lexicon.size)
        }
        val base = if (starter) NepaliCoreLexicon.default() else null
        fun lexiconOf(entries: List<NepaliCoreLexicon.Entry>): NepaliCoreLexicon = if (base == null) {
            NepaliCoreLexicon.fromText(entries.joinToString("\n") { "${it.word} ${it.frequency} ${it.flags}" })
        } else {
            val rows = entries.map { DictionaryRow(it.word, it.frequency, it.flags) }
            AksharDictionaryLoader.mergeIntoNepaliLexicon(base, rows)
        }
        val (inflected, roots) = all.partition { e ->
            val a = NepaliMorphology.analyze(e.word, lexicon, upTo = Spelling.STANDARD)
            a != null && a.root != e.word && !a.isDerived
        }
        val rootOf = inflected.associate { it.word to NepaliMorphology.analyze(it.word, lexicon)!!.root }
        fun lost(small: NepaliCoreLexicon, among: List<NepaliCoreLexicon.Entry>) =
            among.filter { !NepaliMorphology.isRecognised(it.word, small) }
        val lost = lost(lexiconOf(roots), inflected)
        println("roots ${roots.size} inflected ${inflected.size} not recognised with roots only ${lost.size}")
        val byWord = inflected.associateBy { it.word }
        var kept = roots
        var still = lost
        var round = 0
        // One form per root at a time, the one in ा or else the most frequent; after a few rounds a
        // form that is still not reached is kept itself.
        while (still.isNotEmpty()) {
            round++
            val have = kept.mapTo(HashSet()) { it.word }
            val add = if (round > EVIDENCE_ROUNDS) {
                still
            } else {
                still.groupBy { rootOf.getValue(it.word) }.map { (root, forms) ->
                    val oblique = if (root.endsWith('ो')) byWord[root.dropLast(1) + "ा"] else null
                    oblique?.takeIf { it.word !in have } ?: forms.first()
                }
            }
            kept = kept + add
            val added = add.mapTo(HashSet()) { it.word }
            still = lost(lexiconOf(kept), still.filter { it.word !in added })
            println("round $round kept ${kept.size - roots.size} still ${still.size}")
        }
        // One row per regular form: what is stored for it and what the engine derives without it.
        File(out, "plan.tsv").bufferedWriter().use { w ->
            w.write("form\tweight\tflags\troot\troot_weight\troot_flags\trule\tderived_weight\tneeds_listing\n")
            val needed = kept.drop(roots.size).mapTo(HashSet()) { it.word }
            for (e in inflected) {
                val a = NepaliMorphology.analyze(e.word, lexicon, upTo = Spelling.STANDARD)!!
                val root = lexicon.entry(a.root)
                val derived = MorphWeights.derive(root?.frequency ?: 0, a)
                w.write("${e.word}\t${e.frequency}\t${e.flags}\t${a.root}\t${root?.frequency ?: 0}\t")
                w.write("${root?.flags ?: -1}\t${a.label}\t$derived\t${if (e.word in needed) 1 else 0}\n")
            }
        }
        File(out, "full.tsv").writeText(rows(all))
        File(out, "roots.tsv").writeText(rows(roots))
        File(out, "roots_kept.tsv").writeText(rows(kept))
        File(out, "inflected.txt").writeText(inflected.joinToString("") { it.word + "\n" })
        File(out, "lost.txt").writeText(lost.joinToString("") { it.word + "\n" })
        println("listed ${all.size} roots ${roots.size} inflected ${inflected.size}")
        println("not recognised with roots only ${lost.size}, forms kept to reach all ${kept.size - roots.size}")
    }

    private fun measure(opts: Map<String, List<String>>) {
        val name = opts.getValue("name")[0]
        val rules = opts["rules"]?.get(0) == "true"
        val before = usedHeap()
        val lexicon = load(File(opts.getValue("lexicon")[0]), opts["base"]?.get(0) == "default")
        val loaded = usedHeap()
        val overlay: UserLexiconOverlay? = null
        val accepts: (String) -> Boolean =
            if (rules) { w -> NepaliMorphology.isRecognised(w, lexicon, overlay) } else { w -> w in lexicon }
        accepts("गर्नुहुन्छ")
        accepts("घरहरूलाई")
        val warm = usedHeap()
        fun row(what: String, value: String) = println("$name\t$what\t$value")
        row("entries", lexicon.size.toString())
        row("heap_lexicon_bytes", (loaded - before).toString())
        row("heap_rules_bytes", (warm - loaded).toString())

        val inflected = File(opts.getValue("inflected")[0]).readLines()
        row("inflected_entries", "${inflected.count(accepts)}\t${inflected.size}")
        val nonWords = File(opts.getValue("non-words")[0]).readLines()
        row("non_words", "${nonWords.count(accepts)}\t${nonWords.size}")
        for (text in opts.getValue("text")) {
            val words = File(text.substringAfter('=')).readLines().map { it.split('\t') }
                .filter { it[0].length > 1 }.map { it[0] to it[1].toInt() }
            val hit = words.filter { accepts(it.first) }
            val label = text.substringBefore('=')
            row("types.$label", "${hit.size}\t${words.size}")
            row("tokens.$label", "${hit.sumOf { it.second }}\t${words.sumOf { it.second }}")
        }
        // The cost in running text, and for the prefixes a beam search asks about.
        val counts = File(opts.getValue("text")[0].substringAfter('=')).readLines().map { it.split('\t') }
        val random = Random(SEED)
        val running = counts.flatMap { w -> List(w[1].toInt()) { w[0] } }.shuffled(random).take(PROBES)
        val prefixes = counts.map { it[0] }.shuffled(random).take(PROBES / 8)
            .flatMap { w -> (3..w.length).map { w.substring(0, it) } }
        row("micros_per_token", time(running, accepts))
        row("micros_per_prefix", time(prefixes, accepts))
        check(lexicon.size > 0)
    }

    /**
     * The shared recognition cache at several sizes: how often an answer is found again, what a
     * call costs and what the remembered answers hold on the heap. Two streams: running text (words
     * drawn by their frequency) and typing (every prefix of each word in turn).
     */
    private fun cache(opts: Map<String, List<String>>) {
        val lexicon = load(File(opts.getValue("lexicon")[0]), opts["base"]?.get(0) == "default")
        val counts = File(opts.getValue("text")[0]).readLines().map { it.split('\t') }.filter { it[0].length > 1 }
        val random = Random(SEED)
        val running = counts.flatMap { w -> List(w[1].toInt()) { w[0] } }.shuffled(random).take(CACHE_PROBES)
        val typing = running.take(CACHE_PROBES / 6).flatMap { w -> (2..w.length).map { w.substring(0, it) } }
        val streams = listOf("running_text" to running, "typing_prefixes" to typing)
        for ((_, stream) in streams) for (w in stream) NepaliMorphology.recognise(w, lexicon, weakRoots = true)
        println("stream\tslots\tcalls\tdistinct\thit_rate\tmicros_per_call\tretained_heap_bytes")
        for ((label, stream) in streams) for (slots in listOf(1, 256, 1024, 4096, 16384, 65536)) {
            lexicon.recognitionCache = RecognitionCache(slots)
            var hits = 0
            for (w in stream) {
                if (lexicon.recognitionCache.get(NepaliWordForms.lookupKey(w)) != null) hits++
                NepaliMorphology.recognise(w, lexicon, weakRoots = true)
            }
            var best = Long.MAX_VALUE
            var retained = 0L
            repeat(3) {
                lexicon.recognitionCache = RecognitionCache(slots)
                val before = usedHeap()
                val start = System.nanoTime()
                for (w in stream) NepaliMorphology.recognise(w, lexicon, weakRoots = true)
                best = minOf(best, System.nanoTime() - start)
                retained = usedHeap() - before
            }
            val micros = "%.2f".format(best / 1000.0 / stream.size)
            val rate = "%.4f".format(hits.toDouble() / stream.size)
            println("$label\t$slots\t${stream.size}\t${stream.toHashSet().size}\t$rate\t$micros\t$retained")
        }
    }

    private fun time(probes: List<String>, accepts: (String) -> Boolean): String {
        var best = Long.MAX_VALUE
        var hits = 0
        repeat(ROUNDS) {
            val start = System.nanoTime()
            for (p in probes) if (accepts(p)) hits++
            best = minOf(best, System.nanoTime() - start)
        }
        return "%.2f\t%d\t%d".format(best / 1000.0 / probes.size, probes.size, hits / ROUNDS)
    }

    private fun usedHeap(): Long {
        repeat(4) {
            System.gc()
            Thread.sleep(80)
        }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }

    private const val EVIDENCE_ROUNDS = 3
    private const val PROBES = 20_000
    private const val CACHE_PROBES = 60_000
    private const val ROMAN_CANDIDATES = 5
    private const val LOAD_RUNS = 7
    private const val ROUNDS = 12
    private const val SEED = 20261224
}

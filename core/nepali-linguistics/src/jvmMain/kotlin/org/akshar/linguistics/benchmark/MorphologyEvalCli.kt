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

import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.DevanagariTextNormalizer
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.RootClass
import org.akshar.linguistics.morph.Spelling
import java.io.File
import kotlin.random.Random

/**
 * Measures Nepali morphological recognition against a corpus word list (`word<TAB>count`).
 *
 * Reports recall over words the lexicon does not list, the false-accept rate on words damaged by
 * one random edit, and the cost per call, for each recogniser named with `--recognisers`. The word
 * list is split in two by a hash of the word: rules are written while looking at `dev` only, and
 * `held` shows whether they carry over. See `docs/linguistics/MORPHOLOGY.md`.
 */
object MorphologyEvalCli {

    private class CorpusWord(val word: String, val count: Int)

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = args.toList().chunked(2).associate { it[0].removePrefix("--") to it.getOrElse(1) { "" } }
        val file = File(opts.getValue("lexicon"))
        val lexicon = if (file.name.endsWith(".tsv")) {
            AksharDictionaryLoader.loadNepaliLexicon(file.readText())
        } else {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(file.readBytes())
        }
        val all = readCorpus(File(opts.getValue("corpus")))
        val out = File(opts.getValue("out")).apply { mkdirs() }
        val names = (opts["recognisers"] ?: "engine,wordforms").split(',')
        val recognisers = names.associateWith { recogniser(it, lexicon) }
        val modes = (opts["modes"] ?: "recall,nonwords,speed").split(',')
        println("corpus types=${all.size} tokens=${all.sumOf { it.count.toLong() }} lexicon=${lexicon.size}")
        if ("recall" in modes) recall(all, lexicon, recognisers, out)
        if ("nonwords" in modes) nonWords(all, lexicon, recognisers, out)
        if ("speed" in modes) speed(all, lexicon, recognisers)
        if ("generate" in modes) generate(all, lexicon, out)
        if ("redundant" in modes) redundant(lexicon, out)
        if ("guess" in modes) guess(lexicon, out)
        if ("explain" in modes) explain(File(opts.getValue("words")), lexicon)
        if ("tradeoff" in modes) tradeoff(all, lexicon, out)
    }

    /**
     * One row per word that is not listed (corpus words, then the non-words of the `nonwords` mode):
     * how the engine reads it and the weight it derives. The curve of false accepts against recall
     * for every weight threshold is computed from this file.
     */
    private fun tradeoff(all: List<CorpusWord>, lexicon: NepaliCoreLexicon, out: File) {
        val nonWords = File(out, "non_words.txt").readLines().filter { it.isNotEmpty() }
        File(out, "tradeoff.tsv").bufferedWriter().use { w ->
            w.write("set\tword\tcount\treading\tweight\trule\n")
            fun row(set: String, word: String, count: Int) {
                val r = NepaliMorphology.recognise(word, lexicon, weakRoots = true)
                val a = r.analysis ?: r.weakAnalysis
                val reading = when {
                    r.isListed -> "listed"
                    r.analysis != null -> if (r.analysis.spelling <= Spelling.VARIANT) "form" else "joined"
                    a != null -> "weak_root"
                    else -> "none"
                }
                w.write("$set\t$word\t$count\t$reading\t${r.weight}\t${a?.label ?: ""}\n")
            }
            for (c in all) if (c.word !in lexicon) row(if (isDev(c.word)) "dev" else "held", c.word, c.count)
            for (n in nonWords) row("nonword", n, 0)
        }
    }

    private fun recogniser(name: String, lexicon: NepaliCoreLexicon): (String) -> Boolean = when (name) {
        "engine" -> { w -> NepaliMorphologyEngine.isValidInflectedDevanagari(w, lexicon) }
        "wordforms" -> { w -> NepaliWordForms.isKnown(w, lexicon) }
        "morph" -> { w -> NepaliMorphology.isRecognised(w, lexicon) }
        "morph_all" -> { w -> NepaliMorphology.isRecognised(w, lexicon, upTo = Spelling.MISSPELT) }
        else -> error("unknown recogniser $name")
    }

    /** Keeps tokens that are well-formed Devanagari words of at least two letters. */
    private fun readCorpus(file: File): List<CorpusWord> = file.useLines { lines ->
        lines.mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val word = line.substring(0, tab)
            val ok = NepaliWordForms.isDevanagariWord(word) && NepaliWordForms.baseLetters(word) >= 2 &&
                DevanagariTextNormalizer.normalizeWord(word) == word
            if (ok) CorpusWord(word, line.substring(tab + 1).trim().toInt()) else null
        }.toList()
    }

    private fun isDev(word: String): Boolean = (word.hashCode() * 0x61C88647 ushr 16) and 1 == 0

    private fun recall(
        all: List<CorpusWord>,
        lexicon: NepaliCoreLexicon,
        recognisers: Map<String, (String) -> Boolean>,
        out: File,
    ) {
        val missing = all.filter { it.word !in lexicon }
        println("not in lexicon: types=${missing.size} tokens=${missing.sumOf { it.count.toLong() }}")
        println("recogniser\tsplit\tmin_count\ttypes\ttype_recall\ttokens\ttoken_recall")
        for ((name, accepts) in recognisers) {
            val accepted = missing.filter { accepts(it.word) }.toHashSet()
            for (split in listOf("dev", "held")) for (min in listOf(1, 3, 10)) {
                val pool = missing.filter { it.count >= min && isDev(it.word) == (split == "dev") }
                val hit = pool.filter { it in accepted }
                val tokens = pool.sumOf { it.count.toLong() }
                val hitTokens = hit.sumOf { it.count.toLong() }
                println(
                    "$name\t$split\t$min\t${pool.size}\t${pct(hit.size, pool.size)}\t$tokens\t" +
                        pct(hitTokens, tokens),
                )
            }
            val analysed = missing.filter { it in accepted }
            File(out, "accepted.$name.tsv").writeText(
                analysed.joinToString("") { w ->
                    val split = if (isDev(w.word)) "dev" else "held"
                    "${w.word}\t${w.count}\t$split\t${NepaliMorphology.analyze(w.word, lexicon)}\n"
                },
            )
            write(File(out, "rejected.$name.dev.tsv"), missing.filter { it !in accepted && isDev(it.word) })
        }
    }

    private fun write(file: File, words: List<CorpusWord>) =
        file.writeText(words.joinToString("") { "${it.word}\t${it.count}\n" })

    // ---- Non-words -------------------------------------------------------------------------------

    private const val MATRAS = "ािीुूेैोौ"
    private val CONFUSABLE = listOf(
        "सशष", "बव", "नण", "तथटठ", "दधडढ", "कख", "गघ", "चछ", "जझ", "पफ", "बभ", "रल",
    )

    private enum class Edit { VOWEL_SIGN, HALANTA, CONSONANT, ENDING_VOWEL, NASAL }

    private fun damage(word: String, edit: Edit, random: Random): String? {
        fun pick(test: (Int) -> Boolean): Int? = word.indices.filter(test).randomOrNull(random)
        return when (edit) {
            Edit.VOWEL_SIGN -> pick { word[it] in MATRAS }?.let { replaceVowel(word, it, random) }
            Edit.ENDING_VOWEL -> word.indices.lastOrNull { word[it] in MATRAS }
                ?.takeIf { it >= word.length - 3 && it >= 3 }?.let { replaceVowel(word, it, random) }
            Edit.HALANTA -> pick { i ->
                word[i] == DevanagariScript.VIRAMA && word.getOrNull(i + 1) != DevanagariScript.ZWJ ||
                    DevanagariScript.isConsonant(word[i]) && i + 1 < word.length &&
                    DevanagariScript.isConsonant(word[i + 1])
            }?.let { i ->
                if (word[i] == DevanagariScript.VIRAMA) word.removeRange(i, i + 1)
                else word.substring(0, i + 1) + DevanagariScript.VIRAMA + word.substring(i + 1)
            }
            Edit.CONSONANT -> pick { i -> CONFUSABLE.any { word[i] in it } }?.let { i ->
                val other = CONFUSABLE.filter { word[i] in it }.joinToString("").filter { it != word[i] }
                word.replaceRange(i, i + 1, other.random(random).toString())
            }
            Edit.NASAL -> pick { word[it] == 'ँ' || word[it] == 'ं' || word[it] in MATRAS }?.let { i ->
                if (word[i] in MATRAS) {
                    if (word.getOrNull(i + 1).let { it == 'ँ' || it == 'ं' }) null
                    else word.substring(0, i + 1) + 'ँ' + word.substring(i + 1)
                } else {
                    word.removeRange(i, i + 1)
                }
            }
        }
    }

    private fun replaceVowel(word: String, at: Int, random: Random): String =
        word.replaceRange(at, at + 1, MATRAS.filter { it != word[at] }.random(random).toString())

    private fun nonWords(
        all: List<CorpusWord>,
        lexicon: NepaliCoreLexicon,
        recognisers: Map<String, (String) -> Boolean>,
        out: File,
    ) {
        val attested = all.mapTo(HashSet(all.size * 2)) { it.word }
        val bases = all.filter { it.count >= MIN_BASE_COUNT && it.word.length >= 4 }.map { it.word }
        val random = Random(SEED)
        println("edit\tnon_words\t" + recognisers.keys.joinToString("\t") { "${it}_false_accept" })
        val totals = LinkedHashMap<String, Int>()
        var totalWords = 0
        val dump = StringBuilder("edit\tbase\tnon_word\taccepted_by\n")
        val list = StringBuilder()
        for (edit in Edit.entries) {
            val made = LinkedHashMap<String, String>()
            var tries = 0
            while (made.size < NON_WORDS_PER_EDIT && tries++ < NON_WORDS_PER_EDIT * 40) {
                val base = bases.random(random)
                val w = damage(base, edit, random) ?: continue
                val formed = DevanagariTextNormalizer.normalizeWord(w) == w
                if (w == base || !formed || w in lexicon || w in attested) continue
                made[w] = base
            }
            val hits = recognisers.mapValues { (_, accepts) -> made.keys.filterTo(HashSet()) { accepts(it) } }
            for ((name, set) in hits) totals[name] = (totals[name] ?: 0) + set.size
            totalWords += made.size
            for (w in made.keys) list.append(w).append('\n')
            println("$edit\t${made.size}\t" + hits.values.joinToString("\t") { pct(it.size, made.size) })
            for ((w, base) in made) {
                val by = hits.filterValues { w in it }.keys
                if (by.isEmpty()) continue
                val why = NepaliMorphology.analyze(w, lexicon)
                dump.append("$edit\t$base\t$w\t${by.joinToString(",")}\t$why\n")
            }
        }
        println("ALL\t$totalWords\t" + totals.values.joinToString("\t") { pct(it, totalWords) })
        File(out, "false_accepts.tsv").writeText(dump.toString())
        File(out, "non_words.txt").writeText(list.toString())
    }

    // ---- Speed -----------------------------------------------------------------------------------

    /** Every word and every prefix of it, which is what the beam search asks about. */
    private fun speed(
        all: List<CorpusWord>,
        lexicon: NepaliCoreLexicon,
        recognisers: Map<String, (String) -> Boolean>,
    ) {
        val random = Random(SEED)
        val probes = all.shuffled(random).take(SPEED_WORDS)
            .flatMap { w -> (3..w.word.length).map { w.word.substring(0, it) } }
            .filter { it !in lexicon }
        println("recogniser\tprobes\tmicros_per_call (words and word prefixes not in the lexicon)")
        for ((name, accepts) in recognisers) {
            var sink = 0
            var best = Long.MAX_VALUE
            repeat(SPEED_ROUNDS) {
                val start = System.nanoTime()
                for (p in probes) if (accepts(p)) sink++
                best = minOf(best, System.nanoTime() - start)
            }
            println("$name\t${probes.size}\t${"%.2f".format(best / 1000.0 / probes.size)}\t(accepted $sink)")
        }
    }

    // ---- Generation ------------------------------------------------------------------------------

    /**
     * Generates every form of a sample of ranked roots per class and counts how many the corpus or
     * the lexicon attests. Roots are drawn from those the corpus has at least [MIN_ROOT_COUNT] times
     * (a verb: in its everyday forms together), so that a missing form says something about the form and not
     * about the root.
     */
    private fun generate(all: List<CorpusWord>, lexicon: NepaliCoreLexicon, out: File) {
        val corpus = all.associate { it.word to it.count }
        val byClass = LinkedHashMap<RootClass, MutableList<String>>()
        for (entry in lexicon.topEntries(lexicon.size)) {
            if (entry.isExtendedVocabulary) continue
            val word = entry.word
            val cls = NepaliMorphology.classOf(word, lexicon) ?: continue
            // Listed inflected forms are not roots.
            val own = NepaliMorphology.analyze(word, lexicon)
            if (own != null && own.root != word) continue
            // A verb is rarely written as its infinitive: count its everyday forms instead.
            val isVerb = cls.name.startsWith("VERB")
            val seen = if (!isVerb) corpus[word] ?: 0 else {
                NepaliMorphology.generate(word, lexicon, maxRarity = 0).sumOf { corpus[it.surface] ?: 0 }
            }
            if (seen >= MIN_ROOT_COUNT) byClass.getOrPut(cls) { ArrayList() } += word
        }
        val random = Random(SEED)
        val unattested = StringBuilder("class\troot\tform\trarity\tchain\n")
        val bySuffix = LinkedHashMap<String, IntArray>()
        println("class\trarity\troots\tforms\tin_corpus\tin_corpus_or_lexicon\tread_back")
        for ((cls, roots) in byClass) {
            val sample = roots.shuffled(random).take(ROOTS_PER_CLASS)
            val n = Array(3) { IntArray(4) }
            for (root in sample) for (form in NepaliMorphology.generate(root, lexicon, maxRarity = 2)) {
                val inCorpus = form.surface in corpus
                val either = inCorpus || form.surface in lexicon
                val back = NepaliMorphology.analyze(form.surface, lexicon)
                val row = n[form.rarity]
                row[0]++
                if (inCorpus) row[1]++
                if (either) row[2]++
                if (back != null && back.spelling == Spelling.STANDARD) row[3]++
                val chain = form.morphs.joinToString("+") { it.surface }
                val s = bySuffix.getOrPut("$cls\t${form.rarity}\t$chain") { IntArray(2) }
                s[0]++
                if (inCorpus) s[1]++
                if (!either) unattested.append("$cls\t$root\t${form.surface}\t${form.rarity}\t$chain\n")
            }
            for (r in 0..2) {
                val row = n[r]
                println(
                    "$cls\t$r\t${sample.size}\t${row[0]}\t${pct(row[1], row[0])}\t${pct(row[2], row[0])}\t" +
                        pct(row[3], row[0]),
                )
            }
        }
        File(out, "generated.unattested.tsv").writeText(unattested.toString())
        File(out, "generated.by_suffix.tsv").writeText(
            "class\trarity\tsuffix\tforms\tattested\n" + bySuffix.entries.joinToString("") { (k, v) ->
                "$k\t${v[0]}\t${v[1]}\n"
            },
        )
    }

    // ---- Lexicon entries the rules make unnecessary ----------------------------------------------

    /** Lists entries that are standard forms of another ranked entry, with the rule that makes them. */
    private fun redundant(lexicon: NepaliCoreLexicon, out: File) {
        val rules = LinkedHashMap<String, IntArray>()
        val list = StringBuilder("word\troot\trule\tranked\tconfidence\n")
        var total = 0
        for (word in lexicon.topEntries(lexicon.size).map { it.word }) {
            val a = NepaliMorphology.analyze(word, lexicon, upTo = Spelling.STANDARD) ?: continue
            if (a.root == word) continue
            val rule = a.morphs.joinToString("+") { it.tag.name }
            val ranked = lexicon.entry(word)?.isExtendedVocabulary == false
            val n = rules.getOrPut(rule) { IntArray(2) }
            n[if (ranked) 0 else 1]++
            total++
            list.append("$word\t${a.root}\t$rule\t$ranked\t${a.confidence}\n")
        }
        println("redundant entries: $total of ${lexicon.size}")
        println("rule\tranked\textended")
        for ((rule, n) in rules.entries.sortedByDescending { it.value.sum() }) println("$rule\t${n[0]}\t${n[1]}")
        File(out, "redundant_entries.tsv").writeText(list.toString())
    }

    // ---- Roots that are not listed ---------------------------------------------------------------

    /**
     * Takes half of the roots out of the lexicon with all their forms and asks
     * [NepaliMorphology.guessRoot] about them. Right is the root they were listed under; for a word
     * that is no form of another, any answer is wrong. The suffixes to trust were chosen on fold A.
     */
    private fun guess(lexicon: NepaliCoreLexicon, out: File) {
        val rootOf = lexicon.topEntries(lexicon.size).associate { e ->
            val a = NepaliMorphology.analyze(e.word, lexicon, upTo = Spelling.VARIANT)
            e to if (a == null || a.isDerived) e.word else a.root
        }
        println("fold\ttelling_only\twords\tinflected\tguessed\tright\tprecision\trecall")
        val file = StringBuilder("fold\tkind\tchain\tguessed\tright\texamples_of_wrong\n")
        for (fold in listOf("A", "B")) {
            val hidden = rootOf.filter { isDev(it.value) == (fold == "A") }
            val rest = NepaliCoreLexicon.fromText(
                rootOf.keys.filter { it !in hidden }.joinToString("\n") { "${it.word} ${it.frequency}" },
            )
            val words = hidden.entries.map { it.key.word to it.value }
                .filter { NepaliMorphology.analyze(it.first, rest) == null }
            val inflected = words.count { it.first != it.second }
            for (all in listOf(true, false)) {
                val chains = java.util.TreeMap<String, Pair<IntArray, ArrayList<String>>>()
                var guessed = 0
                var right = 0
                for ((word, root) in words) {
                    val a = NepaliMorphology.guessRoot(word, rest, all) ?: continue
                    val kind = if (a.rootClass.name.startsWith("VERB")) "VERB" else "NOUN"
                    val last = if (kind == "VERB") a.morphs.takeLast(1) else a.morphs
                    val row = chains.getOrPut(kind + "\t" + last.joinToString("+") { it.surface }) {
                        IntArray(2) to ArrayList()
                    }
                    guessed++
                    row.first[0]++
                    if (a.root == root) {
                        right++
                        row.first[1]++
                    } else if (row.second.size < 6) {
                        row.second += "$word>${a.root}"
                    }
                }
                println(
                    "$fold\t${!all}\t${words.size}\t$inflected\t$guessed\t$right\t${pct(right, guessed)}\t" +
                        pct(right, inflected),
                )
                if (all) for ((k, v) in chains) {
                    file.append("$fold\t$k\t${v.first[0]}\t${v.first[1]}\t${v.second.joinToString(" ")}\n")
                }
            }
        }
        File(out, "guess.tsv").writeText(file.toString())
    }

    /** Prints the reading of each word of a file, for tests by hand. */
    private fun explain(file: File, lexicon: NepaliCoreLexicon) {
        for (w in file.readText().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val listed = when (lexicon.entry(w)?.isExtendedVocabulary) {
                null -> "-"
                true -> "extended"
                false -> "ranked"
            }
            println("$w\t$listed\t${NepaliMorphology.analyze(w, lexicon)}")
        }
    }

    private fun pct(part: Number, whole: Number): String =
        if (whole.toLong() == 0L) "n/a" else "%.2f%%".format(100.0 * part.toDouble() / whole.toDouble())

    private const val SEED = 20261224
    private const val MIN_BASE_COUNT = 20
    private const val NON_WORDS_PER_EDIT = 4000
    private const val MIN_ROOT_COUNT = 50
    private const val ROOTS_PER_CLASS = 200
    private const val SPEED_WORDS = 4000
    private const val SPEED_ROUNDS = 5
}

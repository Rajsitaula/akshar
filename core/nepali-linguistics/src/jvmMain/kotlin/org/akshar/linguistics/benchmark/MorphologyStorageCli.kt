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

import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.Spelling
import java.io.File
import kotlin.random.Random

/**
 * Compares storing inflected forms with storing roots and recognising the forms by rule.
 *
 * ```
 * MorphologyStorageCli split --lexicon list.akd --out dir
 * MorphologyStorageCli measure --name roots --lexicon roots.akd --rules true \
 *     --inflected dir/inflected.txt --non-words non_words.txt --text test=words.tsv [--text news=words.tsv]
 * ```
 *
 * `split` writes `full.tsv` (the whole list), `roots.tsv` (the list without the regular forms of its
 * other words), `roots_kept.tsv` (the same plus the few forms the rules need to see listed before
 * they believe a root, such as one case form of a noun that is also a verb form) and `inflected.txt`.
 * `measure` prints one table row per question for one lexicon. It is run once per lexicon, in a JVM
 * of its own, so that the memory of one does not count for the other.
 */
object MorphologyStorageCli {

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = args.drop(1).chunked(2).groupBy({ it[0].removePrefix("--") }, { it[1] })
        when (args[0]) {
            "split" -> split(File(opts.getValue("lexicon")[0]), File(opts.getValue("out")[0]).apply { mkdirs() })
            "measure" -> measure(opts)
            else -> error("unknown command ${args[0]}")
        }
    }

    private fun rows(entries: Collection<NepaliCoreLexicon.Entry>) =
        "# akshar-dict-v1\n" + entries.joinToString("") { "${it.word}\t${it.frequency}\t${it.flags}\n" }

    private fun split(file: File, out: File) {
        val lexicon = MorphologyAnalyseCli.loadLexicon(file)
        val all = lexicon.topEntries(lexicon.size)
        val (inflected, roots) = all.partition { e ->
            val a = NepaliMorphology.analyze(e.word, lexicon, upTo = Spelling.STANDARD)
            a != null && a.root != e.word && !a.isDerived
        }
        val rootOf = inflected.associate { it.word to NepaliMorphology.analyze(it.word, lexicon)!!.root }
        fun lost(small: NepaliCoreLexicon) = inflected.filter { !NepaliMorphology.isRecognised(it.word, small) }
        val lost = lost(lexiconOf(roots))
        var kept = roots
        var still = lost
        // One form per root at a time, the one in ा or else the most frequent, until all are reached.
        while (still.isNotEmpty()) {
            val have = kept.mapTo(HashSet()) { it.word }
            kept = kept + still.groupBy { rootOf.getValue(it.word) }.map { (root, forms) ->
                val oblique = root.dropLast(1) + "ा"
                inflected.firstOrNull { root.endsWith('ो') && it.word == oblique && it.word !in have } ?: forms.first()
            }
            still = lost(lexiconOf(kept))
        }
        File(out, "full.tsv").writeText(rows(all))
        File(out, "roots.tsv").writeText(rows(roots))
        File(out, "roots_kept.tsv").writeText(rows(kept))
        File(out, "inflected.txt").writeText(inflected.joinToString("") { it.word + "\n" })
        File(out, "lost.txt").writeText(lost.joinToString("") { it.word + "\n" })
        println("listed ${all.size} roots ${roots.size} inflected ${inflected.size}")
        println("not recognised with roots only ${lost.size}, forms kept to reach all ${kept.size - roots.size}")
    }

    private fun lexiconOf(entries: List<NepaliCoreLexicon.Entry>) =
        NepaliCoreLexicon.fromText(entries.joinToString("\n") { "${it.word} ${it.frequency} ${it.flags}" })

    private fun measure(opts: Map<String, List<String>>) {
        val name = opts.getValue("name")[0]
        val rules = opts["rules"]?.get(0) == "true"
        val before = usedHeap()
        val lexicon = MorphologyAnalyseCli.loadLexicon(File(opts.getValue("lexicon")[0]))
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

    private const val PROBES = 20_000
    private const val ROUNDS = 12
    private const val SEED = 20261224
}

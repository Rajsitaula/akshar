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
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.morph.FormCell
import org.akshar.linguistics.morph.NepaliFormGenerator
import org.akshar.linguistics.morph.NepaliFormGenerator.LemmaClass
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.RootClass
import org.akshar.linguistics.morph.Spelling
import org.akshar.linguistics.morph.UnsureRule
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/**
 * Writes every form [NepaliFormGenerator] can make from a list of lemmas, streaming.
 *
 * ```
 * MorphologyBulkCli --stems stems.tsv --out forms.tsv.gz [--corpus words.tsv] [--lexicon list.tsv]
 *                   [--max-rarity 2] [--variants true] [--refused refused.tsv] [--review review.tsv]
 *                   [--check 200]
 * ```
 *
 * `--stems` has one `lemma<TAB>class` per line. The class is one of `verb`, `verb_keeps_vowel`,
 * `noun`, `name`, `adjective`, `pronoun`, `numeral`, `indeclinable` (also `adverb`, `postposition`,
 * `conjunction`, `interjection`, `particle`) or `auto`. A line without a class is `auto`: the class
 * is then inferred from `--lexicon` (a dictionary `.tsv` or `.akd`) and `--corpus`, and a listed
 * inflected form is skipped.
 *
 * `--corpus` is a word list `word<TAB>count` of real text. It allows causatives, compounds and
 * derived words, which are made only when they occur there, and adds the attestation to the summary.
 *
 * `--review` names the file for rules the grammar alone cannot decide ([UnsureRule]). Their forms are
 * then written to `--out` only for lemmas that the corpus shows using the rule. The file has one line
 * per lemma and rule held back: `rule<TAB>lemma<TAB>number of forms<TAB>first form`.
 *
 * Output: `form<TAB>lemma<TAB>label`, where the label is the paradigm cell or suffix
 * chain (`VERB.PRESENT.FIRST_SINGULAR:्छु`, `NOUN.PLURAL+CASE:हरू+को`). A form is written once per
 * lemma, under its most frequent cell. `--check N` reads the forms of about N lemmas per class back
 * through the analyser and checks their script.
 */
object MorphologyBulkCli {

    private class Tally {
        var forms = 0L
        var commonForms = 0L
        var commonAttested = 0L
        var attested = 0L
        var checked = 0L
        var malformed = 0L
        var unread = 0L
    }

    private class Stem(val word: String, val kind: LemmaClass)

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = args.toList().chunked(2).associate { it[0].removePrefix("--") to it.getOrElse(1) { "" } }
        val corpus = opts["corpus"]?.let { readCorpus(File(it)) }
        val lexicon = opts["lexicon"]?.let { loadLexicon(File(it)) }
        val stems = File(opts.getValue("stems"))
        val verbs = verbsOf(stems, lexicon)
        val held = Held()
        val options = NepaliFormGenerator.Options(
            maxRarity = opts["max-rarity"]?.toInt() ?: 2,
            variants = opts["variants"] == "true",
            attested = corpus?.let { c -> { w: String -> w in c } },
            withheld = if ("review" in opts) held else null,
        )
        val run = Run(options, corpus, held, opts["check"]?.toInt() ?: 0)
        val start = System.nanoTime()
        val out = writer(opts.getValue("out"))
        val refused = writer(opts["refused"])
        val review = writer(opts["review"])
        for (rule in UnsureRule.entries) review.append("# ${rule.name}: ${rule.question}\n")
        forEachStem(stems) { word, name ->
            val kind = if (name == "auto") infer(word, lexicon, corpus) else classNamed(name)
            val reason = when {
                kind == null -> if (name == "auto") "LISTED_FORM" else "UNKNOWN_CLASS"
                isNegated(word, kind, verbs) -> "NEGATED"
                else -> run.write(Stem(word, kind), out, review)
            }
            if (reason != null) {
                run.refusals[reason] = (run.refusals[reason] ?: 0) + 1
                refused.append(word).append('\t').append(name).append('\t').append(reason).append('\n')
            }
        }
        for (file in listOf(out, refused, review)) file.close()
        val seconds = (System.nanoTime() - start) / 1e9
        run.check()
        run.report(seconds)
    }

    /** The forms held back for the current lemma: how many per rule, and the first of each. */
    private class Held : NepaliFormGenerator.Sink {
        val count = IntArray(UnsureRule.entries.size)
        val first = arrayOfNulls<String>(UnsureRule.entries.size)

        override fun form(surface: String, cell: FormCell) {
            val rule = cell.unsure!!.ordinal
            if (count[rule]++ == 0) first[rule] = surface
        }

        fun clear() {
            count.fill(0)
        }
    }

    private class Run(
        private val options: NepaliFormGenerator.Options,
        private val corpus: Map<String, Int>?,
        private val held: Held,
        private val checkPerClass: Int,
    ) {
        val refusals = java.util.TreeMap<String, Int>()
        private val tallies = java.util.TreeMap<String, Tally>()
        private val heldLemmas = IntArray(UnsureRule.entries.size)
        private val heldForms = LongArray(UnsureRule.entries.size)
        private val lemmas = java.util.TreeMap<String, Int>()
        private val best = LinkedHashMap<String, FormCell>()
        private val samples = HashMap<LemmaClass, ArrayList<Stem>>()
        private val random = kotlin.random.Random(SEED)

        /** Collects the forms of [stem] in [best], each under its most frequent cell. */
        private fun make(stem: Stem): String? {
            best.clear()
            held.clear()
            val refusal = NepaliFormGenerator.forms(stem.word, stem.kind, options) { surface, cell ->
                val old = best[surface]
                if (old == null || cell.rarity < old.rarity) best[surface] = cell
            }
            return refusal?.name
        }

        fun write(stem: Stem, out: BufferedWriter, review: BufferedWriter): String? {
            make(stem)?.let { return it }
            val seen = (lemmas[stem.kind.name] ?: 0) + 1
            lemmas[stem.kind.name] = seen
            sample(stem, seen)
            for (rule in UnsureRule.entries) {
                val n = held.count[rule.ordinal]
                if (n == 0) continue
                heldLemmas[rule.ordinal]++
                heldForms[rule.ordinal] += n.toLong()
                review.append("${rule.name}\t${stem.word}\t$n\t${held.first[rule.ordinal]}\n")
            }
            val common = corpus != null && isCommon(stem)
            for ((surface, cell) in best) {
                out.append(surface).append('\t').append(stem.word).append('\t').append(cell.label).append('\n')
                val t = tallies.getOrPut(cell.category) { Tally() }
                t.forms++
                if (corpus == null) continue
                val attested = surface in corpus
                if (attested) t.attested++
                if (common) {
                    t.commonForms++
                    if (attested) t.commonAttested++
                }
            }
            return null
        }

        /** Seen often enough that a missing form says something about the form, not the lemma. */
        private fun isCommon(stem: Stem): Boolean {
            if (!stem.kind.name.startsWith("VERB")) return (corpus!![stem.word] ?: 0) >= COMMON
            return best.entries.sumOf { (w, c) -> if (c.rarity == 0) corpus!![w] ?: 0 else 0 } >= COMMON
        }

        /** Reservoir sampling, so that the list need not be kept or counted first. */
        private fun sample(stem: Stem, seen: Int) {
            if (checkPerClass == 0) return
            val list = samples.getOrPut(stem.kind) { ArrayList() }
            if (list.size < checkPerClass) list += stem else {
                val at = random.nextInt(seen)
                if (at < checkPerClass) list[at] = stem
            }
        }

        fun check() {
            for ((_, stems) in samples) {
                // An adjective in ो is known by its form in ा, which every list of any size has.
                val text = stems.joinToString("\n") {
                    "${it.word} 600" + if (it.kind == LemmaClass.ADJECTIVE) "\n${it.word.dropLast(1)}ा 600" else ""
                }
                val lexicon = NepaliCoreLexicon.fromText(text)
                for (stem in stems) {
                    make(stem)
                    for ((surface, cell) in best) {
                        val t = tallies.getValue(cell.category)
                        t.checked++
                        if (!NepaliFormGenerator.isWellFormed(surface)) t.malformed++
                        val listed = surface in lexicon || cell.category == "PRONOUN.OWN_STEM"
                        if (!listed && NepaliMorphology.analyze(surface, lexicon, upTo = cell.spelling) == null) {
                            t.unread++
                            if (t.unread <= SHOWN) System.err.println("unread\t$surface\t${stem.word}\t${cell.label}")
                        }
                    }
                }
            }
        }

        fun report(seconds: Double) {
            val total = tallies.values.sumOf { it.forms }
            println("lemmas\t" + lemmas.entries.joinToString(" ") { "${it.key}=${it.value}" })
            println("refused\t" + refusals.entries.joinToString(" ") { "${it.key}=${it.value}" })
            println("forms\t$total\tseconds\t${"%.1f".format(seconds)}\tper_second\t${(total / seconds).toLong()}")
            for (rule in UnsureRule.entries) {
                println("held\t${rule.name}\tlemmas=${heldLemmas[rule.ordinal]}\tforms=${heldForms[rule.ordinal]}")
            }
            println("category\tforms\tattested\tcommon_lemma_forms\tcommon_attested\tchecked\tmalformed\tunread")
            for ((category, t) in tallies) {
                println(
                    "$category\t${t.forms}\t${t.attested}\t${t.commonForms}\t${t.commonAttested}\t" +
                        "${t.checked}\t${t.malformed}\t${t.unread}",
                )
            }
        }
    }

    // ---- Input -----------------------------------------------------------------------------------

    private fun forEachStem(file: File, action: (String, String) -> Unit) = file.useLines { lines ->
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val fields = line.split('\t')
            val name = fields.getOrNull(1)?.trim()?.lowercase().orEmpty()
            // A dictionary list has a frequency in the second column.
            val kind = if (name.isEmpty() || name[0].isDigit()) "auto" else name
            action(NepaliWordForms.lookupKey(fields[0].trim()), kind)
        }
    }

    private fun classNamed(name: String): LemmaClass? = when (name) {
        "adj" -> LemmaClass.ADJECTIVE
        "name", "proper", "propn" -> LemmaClass.PROPER_NOUN
        "adverb", "adv", "postposition", "conjunction", "interjection", "particle" -> LemmaClass.INDECLINABLE
        else -> LemmaClass.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    /** The infinitives of the list, to tell the negated `नगर्नु` from verbs in `न`; a few thousand words. */
    private fun verbsOf(file: File, lexicon: NepaliCoreLexicon?): Set<String> {
        val verbs = HashSet<String>()
        forEachStem(file) { word, name ->
            if (!word.endsWith("नु")) return@forEachStem
            if (name.startsWith("verb") || lexicon != null && NepaliMorphology.classOf(word, lexicon).isVerb()) {
                verbs += word
            }
        }
        return verbs
    }

    private fun RootClass?.isVerb(): Boolean = this != null && name.startsWith("VERB")

    private fun isNegated(word: String, kind: LemmaClass, verbs: Set<String>): Boolean =
        kind.name.startsWith("VERB") && word.length > 4 && word[0] == 'न' && word.substring(1) in verbs

    /**
     * The class of a word of unknown class, or `null` for a listed inflected form. A word counts as a
     * noun only when at least two of its own case or plural forms are in the lexicon or the corpus:
     * the list also has adverbs, particles and finite verbs, and those have none.
     */
    private fun infer(word: String, lexicon: NepaliCoreLexicon?, corpus: Map<String, Int>?): LemmaClass? {
        requireNotNull(lexicon) { "a word without a class needs --lexicon" }
        fun known(form: String) = form in lexicon || corpus != null && form in corpus
        val cls = NepaliMorphology.classOf(word, lexicon) ?: return LemmaClass.INDECLINABLE
        if (cls == RootClass.PRONOUN) return LemmaClass.PRONOUN
        if (cls == RootClass.VERB_CLUSTER) return LemmaClass.VERB_KEEPS_VOWEL
        if (cls.isVerb()) return LemmaClass.VERB
        val own = NepaliMorphology.analyze(word, lexicon, upTo = Spelling.MISSPELT, weakRoots = true)
        if (own != null && own.root != word && !own.isDerived) return null
        if (NepaliWordForms.baseLetters(word) < 2) return LemmaClass.INDECLINABLE
        if (cls == RootClass.NOMINAL_O && known(word.dropLast(1) + "ी")) return LemmaClass.ADJECTIVE
        val hosts = NOUN_PROBES.count { known(word + it) }
        return if (hosts >= 2) LemmaClass.NOUN else LemmaClass.INDECLINABLE
    }

    private fun loadLexicon(file: File): NepaliCoreLexicon {
        val empty = NepaliCoreLexicon.fromText("")
        return if (file.name.endsWith(".tsv")) {
            AksharDictionaryLoader.loadNepaliLexicon(file.readText(), empty)
        } else {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(file.readBytes(), empty)
        }
    }

    private fun readCorpus(file: File): Map<String, Int> {
        val words = HashMap<String, Int>(1 shl 19)
        file.forEachLine { line ->
            val tab = line.indexOf('\t')
            if (tab > 0) words[line.substring(0, tab)] = line.substring(tab + 1).substringBefore('\t').trim().toInt()
        }
        return words
    }

    private fun writer(path: String?): BufferedWriter {
        if (path == null) return OutputStream.nullOutputStream().bufferedWriter()
        val file = FileOutputStream(path)
        val out = if (path.endsWith(".gz")) GZIPOutputStream(file, BUFFER) else file
        return out.bufferedWriter().buffered(BUFFER)
    }

    private val NOUN_PROBES = listOf("हरू", "को", "मा", "ले", "लाई", "बाट")
    private const val COMMON = 50
    private const val SHOWN = 3
    private const val SEED = 20261224
    private const val BUFFER = 1 shl 16
}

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
import org.akshar.linguistics.morph.MorphAnalysis
import org.akshar.linguistics.morph.NepaliFormGenerator
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.Spelling
import java.io.BufferedReader
import java.io.File
import java.io.PrintStream

/**
 * Analyses a word list for the vocabulary pipeline: one word per line on standard input, one line
 * `word<TAB>stem<TAB>rule-id<TAB>status` per input line, in the same order, on standard output.
 *
 * ```
 * MorphologyAnalyseCli --roots list.tsv < words.txt > analysed.tsv
 * ```
 *
 * `--roots` is the list of known words, a dictionary `.tsv` or `.akd`. The answer for a word depends
 * only on that word, the list and the rules, so the same input always gives the same output.
 * The columns and the statuses are described in `docs/linguistics/MORPHOLOGY.md`, section 6.
 */
object MorphologyAnalyseCli {

    enum class Status(val text: String) {
        ROOT_KNOWN("root-known"),
        FORM_OF_KNOWN_ROOT("form-of-known-root"),
        FORM_OF_UNKNOWN_ROOT("form-of-unknown-root"),
        UNANALYSED("unanalysed"),
    }

    class Row(val stem: String, val rule: String, val status: Status)

    /** The rule-id of a listed word that is no regular form of another. */
    private const val LISTED = "LISTED"
    private const val NONE = "-"
    private val NOTHING = Row(NONE, NONE, Status.UNANALYSED)

    @JvmStatic
    fun main(args: Array<String>) {
        val opts = args.toList().chunked(2).associate { it[0].removePrefix("--") to it.getOrElse(1) { "" } }
        val lexicon = loadLexicon(File(opts.getValue("roots")))
        val input = System.`in`.bufferedReader()
        PrintStream(System.out, false, "UTF-8").use { run(input, it, lexicon) }
    }

    /** Streams [input] to [output]; nothing is kept between lines. */
    fun run(input: BufferedReader, output: PrintStream, lexicon: NepaliCoreLexicon) {
        val line = StringBuilder()
        input.forEachLine { word ->
            val row = analyse(word, lexicon)
            line.setLength(0)
            line.append(word).append('\t').append(row.stem).append('\t').append(row.rule).append('\t')
                .append(row.status.text).append('\n')
            output.append(line)
        }
    }

    fun analyse(text: String, lexicon: NepaliCoreLexicon): Row {
        val word = NepaliWordForms.lookupKey(text.trim())
        if (!NepaliFormGenerator.isWellFormed(word)) return NOTHING
        val listed = word in lexicon
        val a = NepaliMorphology.analyze(word, lexicon)
        if (a != null && a.root == word && a.spelling <= Spelling.VARIANT) {
            // A marker, or an infinitive read as the form of itself.
            return Row(word, if (listed) LISTED else rule(a), Status.ROOT_KNOWN)
        }
        val accepted = a != null && a.spelling <= Spelling.VARIANT
        // A derived word (राष्ट्रवाद) has a meaning of its own: when it is listed, it is a root.
        if (a != null && accepted && !(a.isDerived && listed)) return Row(a.root, rule(a), Status.FORM_OF_KNOWN_ROOT)
        if (listed && (a == null || accepted)) return Row(word, LISTED, Status.ROOT_KNOWN)
        // A known mistake (गर्यो), a joined word (गर्दैछ) or an accepted alternative (घरहरु) is not
        // vocabulary to store, listed or not; the rule says which of the three it is.
        if (a != null) return Row(a.root, rule(a), Status.UNANALYSED)
        val guess = NepaliMorphology.guessRoot(word, lexicon) ?: return NOTHING
        return Row(guess.root, rule(guess), Status.FORM_OF_UNKNOWN_ROOT)
    }

    private fun rule(a: MorphAnalysis): String =
        if (a.spelling == Spelling.STANDARD) a.label else "${a.label}@${a.spelling}"

    /**
     * Some entries of a `.tsv` have an invisible joiner that no lookup uses (`रत्‍न` for `रत्न`); they are
     * loaded without it. A `.akd` is read as it is.
     */
    internal fun loadLexicon(file: File): NepaliCoreLexicon {
        val empty = NepaliCoreLexicon.fromText("")
        return if (file.name.endsWith(".tsv")) {
            val text = file.useLines { lines -> lines.joinToString("\n") { NepaliWordForms.lookupKey(it) } }
            AksharDictionaryLoader.loadNepaliLexicon(text, empty)
        } else {
            AksharDictionaryLoader.loadNepaliBinaryLexicon(file.readBytes(), empty)
        }
    }
}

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

import java.io.File
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig

/**
 * `roman-rank --dict <ime/dict folder> --pairs <in.tsv> --out <out.tsv> [--roman <file>]`: where the
 * rule engine puts the word of each `roman<TAB>word` pair. Writes the pair, the place (0: not among
 * the first eight) and the word that came first. `tools/dict-pipeline/roman_spellings.py` reads it.
 */
internal object RomanSpellingCli {
    const val COMMAND = "roman-rank"
    private const val ROW_SIZE = 9

    fun run(opts: Map<String, String>) {
        val dict = File(opts.getValue("dict"))
        val lexicon = AksharDictionaryLoader.attachAliases(
            AksharDictionaryLoader.loadNepaliBinaryLexicon(dict.resolve("ne_NP/akshar_ne_v1.akd").readBytes()),
            dict.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(),
            opts["roman"]?.let { File(it).readText() },
        )
        val english = EnglishWordEngine.fromTsv(dict.resolve("en_US/akshar_en_v1.tsv").readText())
        val engine = RomanizedNepaliTransliterator(lexicon, english, TransliterationEnhancementConfig.ARCHITECTURE_A)
        File(opts.getValue("out")).bufferedWriter().use { out ->
            File(opts.getValue("pairs")).forEachLine { line ->
                val (roman, word) = line.split('\t')
                val row = engine.transliterate(roman, maxCandidates = ROW_SIZE).filter { !it.isVerbatim }
                val place = row.indexOfFirst { it.text == word } + 1
                out.write("$roman\t$word\t$place\t${row.firstOrNull()?.text.orEmpty()}\n")
            }
        }
    }
}

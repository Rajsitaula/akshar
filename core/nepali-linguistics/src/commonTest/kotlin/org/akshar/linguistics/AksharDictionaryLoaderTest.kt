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

package org.akshar.linguistics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class AksharDictionaryLoaderTest {

    private val loader = AksharDictionaryLoader

    @Test
    fun parsesThreeColumnTsvWithHeaders() {
        val tsv = "\uFEFF# akshar_ne_v1.tsv\r\n# source: MPP ne_NP Hunspell\r\nनेपाल\t900\t0\r\n\r\nनमस्ते\t850\t0\nगालीशब्द\t10\t1\n"
        val rows = loader.parseTsv(tsv)
        assertEquals(
            listOf(DictionaryRow("नेपाल", 900, 0), DictionaryRow("नमस्ते", 850, 0), DictionaryRow("गालीशब्द", 10, 1)),
            rows,
        )
        assertTrue(rows[2].isPossiblyOffensive)
        assertFalse(rows[0].isPossiblyOffensive)
        assertEquals(1, DictionaryRow.FLAG_POSSIBLY_OFFENSIVE)
        assertEquals(DictionaryRow.FLAG_POSSIBLY_OFFENSIVE, AksharDictionaryLoader.FLAG_POSSIBLY_OFFENSIVE)
    }

    @Test
    fun parsesOneAndTwoColumnUserWordLists() {
        val oneCol = loader.parseTsv("# my words\nसितौला\nअक्षर\n")
        assertEquals(listOf(DictionaryRow("सितौला", AksharDictionaryLoader.DEFAULT_FREQUENCY), DictionaryRow("अक्षर", 100)), oneCol)

        val twoCol = loader.parseTsv("सितौला\t300\nअक्षर 250\nword\tfreq\n")
        assertEquals(listOf(DictionaryRow("सितौला", 300), DictionaryRow("अक्षर", 250)), twoCol)

        val title = loader.parseTsv("word\tfrequency\tflags\nhello\t500\t0\n")
        assertEquals(listOf(DictionaryRow("hello", 500)), title)
    }

    @Test
    fun aksharDictV1FilesAreScaledFrom255() {
        val tsv = "# akshar-dict-v1 locale=ne-NP license=per-source record=PROVENANCE.json\n" +
            "को\t255\t0\nतपाई\t172\t2\nदुर्लभ\t108\t0\n"
        val rows = loader.parseTsv(tsv)
        assertEquals(listOf(1000, 675, 424), rows.map { it.frequency })
        assertTrue(rows[1].isSecondaryVariant)
        assertFalse(rows[1].isPossiblyOffensive)
        assertEquals(2, DictionaryRow.FLAG_SECONDARY_VARIANT)
        // Explicit scale override, and lists without a frequency column keep the default.
        assertEquals(500, loader.parseTsv("क\t50\n", sourceScaleMax = 100).single().frequency)
        assertEquals(AksharDictionaryLoader.DEFAULT_FREQUENCY, loader.parseTsv("# akshar-dict-v1\nक\n").single().frequency)
        // Secondary variants are valid words: never auto-corrected away.
        val lex = loader.loadNepaliLexicon(tsv)
        val ac = NepaliAutocorrectEngine(lex)
        assertTrue(ac.isValidWord("तपाई"))
        assertTrue(ac.suggest("तपाई", conservativeAutocorrectOptIn = true).none { it.isAutoCommit })
    }

    @Test
    fun collapsesDuplicatesAndNormalizes() {
        val rows = loader.parseTsv("नेपाल\t300\t0\nनेपाल\t700\t1\n  कमल  \t20\n")
        assertEquals(listOf(DictionaryRow("नेपाल", 700, 1), DictionaryRow("कमल", 20)), rows)
        // Precomposed nukta letters are decomposed to the canonical form.
        val nukta = loader.parseTsv("\u095C\t10")
        assertEquals("\u0921\u093C", nukta.single().word)
    }

    @Test
    fun rawCorpusCountsAreRescaledKeepingOrder() {
        val rows = loader.parseTsv("क\t1000000\nख\t5000\nग\t1\n")
        val f = rows.associate { it.word to it.frequency }
        assertEquals(1000, f.getValue("क"))
        assertTrue(f.getValue("ख") in 2..999)
        assertTrue(f.getValue("ग") in 1..f.getValue("ख"))
    }

    @Test
    fun mergeAddsWordsKeepsBaseDataAndFlags() {
        val base = NepaliCoreLexicon.default()
        val rows = loader.parseTsv("# owner list\nनमस्ते\t5\t0\nसितौला\t300\t0\nगालीशब्द\t10\t1\nhello\t900\t0\n")
        val merged = loader.mergeIntoNepaliLexicon(base, rows)
        assertEquals(base.size + 2, merged.size) // Latin row ignored, नमस्ते already known
        assertEquals(base.frequencyOf("नमस्ते"), merged.frequencyOf("नमस्ते")) // higher frequency kept
        assertEquals(base.entry("नमस्ते")?.aliases, merged.entry("नमस्ते")?.aliases)
        assertEquals(base.bigramCount, merged.bigramCount)
        assertEquals(300, merged.frequencyOf("सितौला"))
        assertTrue(merged.isPossiblyOffensive("गालीशब्द"))
        assertFalse("hello" in merged)

        val overridden = loader.mergeIntoNepaliLexicon(base, rows, overrideFrequencies = true)
        assertEquals(5, overridden.frequencyOf("नमस्ते"))
        assertEquals(base.entry("नमस्ते")?.aliases, overridden.entry("नमस्ते")?.aliases)

        val viaContent = loader.loadNepaliLexicon("सितौला\t300\n")
        assertTrue("सितौला" in viaContent)
    }

    @Test
    fun mergedLexiconWorksWithRomanizedAndPredictor() {
        val merged = loader.loadNepaliLexicon("सितौला\t900\n")
        val tr = RomanizedNepaliTransliterator(merged)
        assertEquals("सितौला", tr.transliterate("sitaula").first().text)
        val predictor = NepaliWordPredictor(merged)
        assertEquals("सितौला", predictor.predictCompletions("सितौ").first().text)
    }

    @Test
    fun offensiveEntriesAreFilteredUnlessAllowed() {
        val merged = loader.loadNepaliLexicon("गालीशब्द\t900\t1\nगालीगलौज\t100\t0\n")
        val predictor = NepaliWordPredictor(merged)
        val filtered = predictor.predictCompletions("गाली", maxCandidates = 8).map { it.text }
        assertFalse("गालीशब्द" in filtered)
        assertTrue("गालीगलौज" in filtered)
        val allowed = predictor.predictCompletions("गाली", maxCandidates = 8, allowPossiblyOffensive = true).map { it.text }
        assertEquals("गालीशब्द", allowed.first())
    }

    @Test
    fun parsesBigramsAndWritesTsv() {
        val bigrams = loader.parseBigramsTsv("# bigrams\nमेरो\tनाम\t90\nतिम्रो घर\n")
        assertEquals(listOf(NepaliCoreLexicon.Bigram("मेरो", "नाम", 90), NepaliCoreLexicon.Bigram("तिम्रो", "घर", 50)), bigrams)
        val rows = listOf(DictionaryRow("नेपाल", 900), DictionaryRow("गालीशब्द", 10, 1))
        assertEquals(rows, loader.parseTsv(loader.toTsv(rows)))
    }

    @Test
    fun prefixLookupMatchesBruteForceOnStarterLexicon() {
        val lex = NepaliCoreLexicon.default()
        for (prefix in listOf("क", "न", "नम", "वि", "हु", "प्र", "का", "ज")) {
            val expected = lex.entries.filter { it.word.startsWith(prefix) }
            assertEquals(expected, lex.wordsWithPrefix(prefix), prefix)
            assertEquals(expected.take(5), lex.wordsWithPrefix(prefix, 5), prefix)
        }
        assertTrue(lex.wordsWithPrefix("zzz").isEmpty())
    }

    @Test
    fun scalesTo50000WordsWithFastAccuratePrefixQueries() {
        val consonants = "कखगघचछजझटठडढणतथदधनपफबभमयरलवशषसह"
        val signs = listOf("", "ा", "ि", "ी", "ु", "ू", "े", "ै", "ो", "ौ", "ं")
        val syllables = ArrayList<String>()
        for (c in consonants) for (s in signs) syllables.add("$c$s")
        val rows = ArrayList<DictionaryRow>(50_000)
        var seed = 12345L
        outer@ for (a in syllables) for (b in syllables) {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            rows.add(DictionaryRow(a + b, 1 + ((seed ushr 33) % 1000).toInt()))
            if (rows.size == 50_000) break@outer
        }
        val merged = loader.mergeIntoNepaliLexicon(NepaliCoreLexicon.default(), rows)
        assertTrue(merged.size >= 50_000, "size ${merged.size}")

        val prefixes = listOf("क", "का", "कि", "न", "नम", "प", "पु", "ह", "हु", "स", "सु", "मा", "ल")
        for (p in prefixes) {
            val expected = merged.entries.filter { it.word.startsWith(p) }.take(10)
            assertEquals(expected, merged.wordsWithPrefix(p, 10), "prefix $p")
        }

        // Warm up, then time many queries: each one must stay well under a millisecond.
        repeat(200) { merged.wordsWithPrefix(prefixes[it % prefixes.size], 8) }
        val queries = 2_000
        val mark = TimeSource.Monotonic.markNow()
        var found = 0
        repeat(queries) { found += merged.wordsWithPrefix(prefixes[it % prefixes.size], 8).size }
        val perQueryMicros = mark.elapsedNow().inWholeMicroseconds.toDouble() / queries
        assertTrue(found > 0)
        assertTrue(perQueryMicros < 1000.0, "prefix query took $perQueryMicros µs on average")

        val predictor = NepaliWordPredictor(merged)
        assertNotNull(predictor.predictCompletions("कखा").firstOrNull())
    }
}

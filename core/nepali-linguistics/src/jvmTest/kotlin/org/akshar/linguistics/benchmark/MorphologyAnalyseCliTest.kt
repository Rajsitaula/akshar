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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MorphologyAnalyseCliTest {

    private val lexicon = NepaliCoreLexicon.fromText(
        listOf("घर", "घरमा", "गर्नु", "राष्ट्र", "राष्ट्रवाद", "घरहरु", "भूमिका").joinToString("\n") { "$it 600" },
    )

    private fun analyse(input: String): String {
        val out = ByteArrayOutputStream()
        PrintStream(out, false, "UTF-8").use { MorphologyAnalyseCli.run(input.reader().buffered(), it, lexicon) }
        return out.toString("UTF-8")
    }

    @Test
    fun oneRowPerWordWithStemRuleAndStatus() {
        val expected = listOf(
            "घर\tघर\tLISTED\troot-known",
            "भूमिका\tभूमिका\tLISTED\troot-known",
            "राष्ट्रवाद\tराष्ट्रवाद\tLISTED\troot-known",
            // Listed, but a regular form all the same.
            "घरमा\tघर\tNOUN.CASE:मा\tform-of-known-root",
            "घरहरूको\tघर\tNOUN.PLURAL+CASE:हरू+को\tform-of-known-root",
            "गर्छु\tगर्नु\tVERB.PRESENT.FIRST_SINGULAR:्छु\tform-of-known-root",
            "टिकटकहरूले\tटिकटक\tNOUN.PLURAL+CASE:हरू+ले\tform-of-unknown-root",
            "टिकटक\t-\t-\tunanalysed",
            // A known mistake keeps its reading but is no vocabulary, even when a list has it.
            "घरहरु\tघर\tNOUN.PLURAL:हरु@ALTERNATIVE\tunanalysed",
            "hello\t-\t-\tunanalysed",
            "\t-\t-\tunanalysed",
        )
        val input = expected.joinToString("\n") { it.substringBefore('\t') } + "\n"
        assertEquals(expected, analyse(input).trimEnd('\n').split('\n'))
        assertEquals(analyse(input), analyse(input))
    }

    private fun temporary(name: String, text: String): File =
        File.createTempFile(name, ".tsv").apply { deleteOnExit(); writeText(text) }

    @Test
    fun anInvisibleJoinerInTheListDoesNotHideTheWord() {
        val list = temporary("list", "# akshar-dict-v1 locale=ne-NP\nरत्\u200Dन\t200\t0\n")
        val lexicon = MorphologyAnalyseCli.loadLexicon(list)
        for (word in listOf("रत्न", "रत्\u200Dन")) {
            assertEquals("root-known", MorphologyAnalyseCli.analyse(word, lexicon).status.text, word)
        }
        assertEquals("रत्न", MorphologyAnalyseCli.analyse("रत्नको", lexicon).stem)
    }

    @Test
    fun aGuessedRootKeepsItsLastSyllable() {
        assertEquals("फौजी", MorphologyAnalyseCli.analyse("फौजीलाई", lexicon).stem)
    }

    @Test
    fun theBulkCommandInflectsOnlyWhatCanBeInflected() {
        val words = listOf("घर", "घरको", "घरमा", "सम्म", "सम्मको", "सम्ममा", "ओइलिनु")
        val list = temporary("list", "# akshar-dict-v1 locale=ne-NP\n" + words.joinToString("") { "$it\t200\t0\n" })
        val out = temporary("forms", "")
        val saved = System.out
        System.setOut(PrintStream(ByteArrayOutputStream()))
        try {
            MorphologyBulkCli.main(arrayOf("--stems", list.path, "--lexicon", list.path, "--out", out.path))
        } finally {
            System.setOut(saved)
        }
        val forms = out.readLines().map { it.split('\t') }
        assertTrue(forms.any { it == listOf("घरहरूको", "घर", "NOUN.PLURAL+CASE:हरू+को") })
        assertTrue(forms.any { it[0] == "ओइलिन्छ" })
        assertFalse(forms.any { it[0] == "ओइलेला" })
        assertEquals(listOf("सम्म"), forms.filter { it[1] == "सम्म" }.map { it[0] })
    }
}

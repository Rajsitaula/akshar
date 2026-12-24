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
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals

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
            "घरहरु\tघर\tNOUN.PLURAL:हरु@MISSPELT\tunanalysed",
            "hello\t-\t-\tunanalysed",
            "\t-\t-\tunanalysed",
        )
        val input = expected.joinToString("\n") { it.substringBefore('\t') } + "\n"
        assertEquals(expected, analyse(input).trimEnd('\n').split('\n'))
        assertEquals(analyse(input), analyse(input))
    }
}

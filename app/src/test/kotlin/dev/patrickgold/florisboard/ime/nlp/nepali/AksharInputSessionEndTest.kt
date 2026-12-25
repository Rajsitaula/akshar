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

package dev.patrickgold.florisboard.ime.nlp.nepali

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The lexicon keeps a table in memory of the analyses of words it was asked about, among them the
 * candidate words of what was typed. It has to be empty after every input session, also when the
 * neural setting is off and the rule-based engine typed alone, which is the path tested here: no
 * neural coordinator exists in this test.
 */
class AksharInputSessionEndTest {

    @Test
    fun theTableOfWordAnalysesIsEmptyAfterASessionEndWithTheRuleBasedEngineAlone() {
        val store = AksharLinguisticsStore
        store.endInputSession()
        assertEquals(0, store.nepaliLexicon.recognitionCacheSize(), "empty before the session")

        for (typed in listOf("gharma", "panima", "ramro", "kathmandu")) {
            assertTrue(store.romanizedTransliterator.transliterate(typed).isNotEmpty(), typed)
        }
        assertTrue(store.nepaliLexicon.recognitionCacheSize() > 0, "the rule-based engine fills the table")

        store.endInputSession()
        assertEquals(0, store.nepaliLexicon.recognitionCacheSize(), "empty after the session end")
    }

    @Test
    fun theSessionEndOfTheKeyboardEmptiesTheTableFirstAndUnderNoCondition() {
        val source = File(repoRoot(), "app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/NlpManager.kt")
            .readText(Charsets.UTF_8)
        val start = source.indexOf("    fun onInputSessionEnded() {\n")
        assertTrue(start >= 0, "NlpManager.onInputSessionEnded() exists")
        val body = source.substring(start).substringAfter("{\n").substringBefore("\n    }\n")
        val statements = body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") }
        // The first statement, at the top level of the function: before the neural setting, the
        // model's state or anything else could decide whether it runs.
        assertEquals("AksharLinguisticsStore.endInputSession()", statements.first())
        assertTrue(body.lines().any { it == "        AksharLinguisticsStore.endInputSession()" })
        // Once more when a suggestion job of the ended session has finished.
        val again = "lastSuggestionJob?.invokeOnCompletion { AksharLinguisticsStore.endInputSession() }"
        assertTrue(statements.any { it == again }, "the table is emptied again after the last suggestion job")
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "docs/ASSET_PROVENANCE.json").isFile) return dir
            dir = dir.parentFile
        }
        error("repository root not found from ${File("").absolutePath}")
    }
}

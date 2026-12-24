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

package org.akshar.linguistics.lm

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The Kotlin reader against the Python build pipeline. `tools/lm/fixture/` holds two tiny models
 * (one per table layout) that the pipeline wrote from sentences made for this test, and
 * `tiny.expected.tsv` with what the pipeline's own reference reader computes from those files:
 * word ids, the probability of every word of held-out sentences, unknown-word scores, the best
 * next words, and the tokens of sample texts. The reader and the tokeniser here must agree.
 */
class AklmFixtureParityTest {

    private val fixtureDir: File by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "tools/lm/fixture")
            if (candidate.isDirectory) return@lazy candidate
            dir = dir.parentFile
        }
        fail("Could not locate tools/lm/fixture from ${System.getProperty("user.dir")}")
    }

    private val models: Map<String, AksharNgramLanguageModel> by lazy {
        listOf("tiny-columns", "tiny-bits").associateWith { name ->
            AksharNgramLanguageModel.load(File(fixtureDir, "$name.aklm").readBytes())
        }
    }

    private val rows: List<List<String>> by lazy {
        File(fixtureDir, "tiny.expected.tsv").readLines(Charsets.UTF_8)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.split('\t') }
    }

    private fun rowsOf(kind: String): List<List<String>> {
        val found = rows.filter { it[0] == kind }
        assertTrue(found.size > 5, "too few $kind rows in the fixture")
        return found
    }

    private fun stateOf(model: AksharNgramLanguageModel, prefix: String): Long {
        var state = model.startState
        if (prefix != "-") {
            for (token in prefix.split(' ')) state = model.nextState(state, model.wordId(token))
        }
        return state
    }

    @Test
    fun fixtureModelsLoadWithTheExpectedShape() {
        assertEquals(AksharNgramLanguageModel.LAYOUT_COLUMNS, models.getValue("tiny-columns").layout)
        assertEquals(AksharNgramLanguageModel.LAYOUT_BITS, models.getValue("tiny-bits").layout)
        for (model in models.values) {
            assertEquals(3, model.order)
            assertEquals(3, model.characterOrder)
            assertEquals(45, model.vocabularySize)
            assertTrue(model.metadataJson().contains("\"format\": \"AKLM/1\""))
        }
    }

    @Test
    fun wordIdsAgree() {
        for (row in rowsOf("W")) {
            assertEquals(row[3].toInt(), models.getValue(row[1]).wordId(row[2]), "word id of '${row[2]}' in ${row[1]}")
        }
    }

    @Test
    fun probabilitiesAgreeWithTheReferenceReaderAndTheUnquantisedModel() {
        for (row in rowsOf("P")) {
            val model = models.getValue(row[1])
            val state = stateOf(model, row[2])
            val got = if (row[3] == "</s>") model.logProbEnd(state) else model.logProb(state, model.wordId(row[3]))
            assertTrue(
                abs(got - row[4].toDouble()) < 2e-5,
                "${row[1]} P(${row[3]} | ${row[2]}) = $got, the reference reader says ${row[4]}",
            )
            assertTrue(abs(got - row[5].toDouble()) < 0.01, "${row[1]} is far from the unquantised ${row[5]}: $got")
        }
    }

    @Test
    fun sequenceScoreIsTheSumOfTheWordScores() {
        val model = models.getValue("tiny-bits")
        val bySentence = rowsOf("P").filter { it[1] == "tiny-bits" && it[3] == "</s>" && it[2] != "-" }.take(20)
        for (row in bySentence) {
            val tokens = row[2].split(' ')
            var state = model.startState
            var total = 0.0
            for (token in tokens) {
                val id = model.wordId(token)
                total += if (id == NepaliLanguageModel.UNKNOWN) {
                    model.unknownWordLogProb(state, token)
                } else {
                    model.logProb(state, id)
                }
                state = model.nextState(state, id)
            }
            assertTrue(abs(model.sequenceLogProb(tokens) - total) < 1e-3, "sentence ${row[2]}")
            assertEquals(state, NepaliLmText.stateAfter(model, tokens))
        }
    }

    @Test
    fun unknownWordScoresAgree() {
        for (row in rowsOf("U")) {
            val model = models.getValue(row[1])
            val got = model.unknownWordLogProb(stateOf(model, row[2]), row[3])
            assertTrue(abs(got - row[4].toDouble()) < 1e-4, "${row[1]} unknown '${row[3]}' after ${row[2]}: $got")
        }
    }

    @Test
    fun predictionsAgreeInOrderAndScore() {
        for (row in rowsOf("T")) {
            val model = models.getValue(row[1])
            val want = row[3].split(' ').map { item -> item.substringBefore(':').toInt() to item.substringAfter(':') }
            val got = model.predict(stateOf(model, row[2]), want.size)
            assertEquals(want.map { it.first }, got.map { it.wordId }, "${row[1]} predictions after ${row[2]}")
            for (i in want.indices) {
                assertTrue(abs(got[i].logProb - want[i].second.toDouble()) < 2e-5)
                assertEquals(model.wordOf(got[i].wordId), got[i].word)
            }
        }
    }

    @Test
    fun tokeniserAgreesWithThePipeline() {
        for (row in rowsOf("K")) {
            val text = row[1].replace("\\t", "\t").replace("\\n", "\n")
            val got = NepaliLmText.sentences(text).joinToString(" / ") { it.joinToString(" ") }
            assertEquals(row[2], got, "tokens of '${row[1]}'")
        }
    }
}

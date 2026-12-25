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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.neural.NeuralHypothesis
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The opt-in diagnostics: when they may record, how much they keep, and how they are erased. */
class TransliterationDiagnosticsTest {
    private val directory: File = Files.createTempDirectory("akshar-diagnostics-test").toFile()

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun line(index: Int) = buildJsonObject {
        put("n", index)
        put("pad", "x".repeat(80))
    }

    private fun exported(log: TransliterationDiagnosticLog): List<String> {
        val out = ByteArrayOutputStream()
        log.exportTo(out)
        return out.toString(Charsets.UTF_8).lines().filter { it.isNotEmpty() }
    }

    @Test
    fun `nothing is recorded while the switch is off`() {
        assertFalse(TransliterationDiagnostics.mayRecord(enabled = false, isPrivateSession = false, typed = "namaste"))
    }

    @Test
    fun `nothing is recorded in a private session, whatever the switch says`() {
        // Password, incognito, no-learning, OTP and payment fields all arrive here as "private".
        assertFalse(TransliterationDiagnostics.mayRecord(enabled = true, isPrivateSession = true, typed = "namaste"))
    }

    @Test
    fun `a token that looks like a secret is not recorded in an ordinary field either`() {
        for (typed in listOf("482913", "9841234567", "name@example.com", "hunter2pass", "https://a.example/x", "")) {
            assertFalse(
                TransliterationDiagnostics.mayRecord(enabled = true, isPrivateSession = false, typed = typed),
                typed,
            )
        }
    }

    @Test
    fun `an ordinary word in an ordinary field is recorded when the switch is on`() {
        for (typed in listOf("namaste", "kathmandu", "ma", "ho")) {
            assertTrue(
                TransliterationDiagnostics.mayRecord(enabled = true, isPrivateSession = false, typed = typed),
                typed,
            )
        }
    }

    @Test
    fun `the log never grows past twice its file limit and keeps the newest records`() {
        val limit = 2_000L
        val log = TransliterationDiagnosticLog(directory, maxFileBytes = limit)
        repeat(500) { log.append(line(it)) }
        assertTrue(log.sizeBytes() <= 2 * limit, "size ${log.sizeBytes()}")
        val numbers = exported(log).map {
            Json.parseToJsonElement(it).jsonObject.getValue("n").jsonPrimitive.content.toInt()
        }
        assertEquals(499, numbers.last())
        assertEquals(numbers.sorted(), numbers, "oldest first")
        assertEquals((numbers.first()..499).toList(), numbers, "no gap in what is kept")
        assertTrue(numbers.size < 500)
        assertEquals(
            setOf(TransliterationDiagnosticLog.CURRENT_NAME, TransliterationDiagnosticLog.PREVIOUS_NAME),
            directory.list().orEmpty().toSet(),
        )
    }

    @Test
    fun `a record larger than the limit is dropped`() {
        val log = TransliterationDiagnosticLog(directory, maxFileBytes = 50L)
        log.append(line(1))
        assertEquals(0L, log.sizeBytes())
    }

    @Test
    fun `clear deletes every record`() {
        val log = TransliterationDiagnosticLog(directory, maxFileBytes = 1_000L)
        repeat(40) { log.append(line(it)) }
        assertTrue(log.sizeBytes() > 0)
        log.clear()
        assertEquals(0L, log.sizeBytes())
        assertTrue(exported(log).isEmpty())
        assertTrue(directory.list().orEmpty().isEmpty())
    }

    @Test
    fun `a word record holds the rule row, the model's spellings, the shown row and the timings`() {
        val rules = listOf(
            TransliterationCandidate("नमस्ते", 0.91, isAutoCommit = true),
            TransliterationCandidate("namaste", 0.05, isAutoCommit = false, isVerbatim = true),
        )
        val beam = listOf(NeuralHypothesis("नमस्ते", -0.1234567), NeuralHypothesis("नमस्ति", -2.5))
        val row = listOf(rules[0], TransliterationCandidate("नमस्ति", 0.4, isAutoCommit = false), rules[1])
        val record = TransliterationDiagnostics.wordRecord(
            typed = "namaste", query = "namaste", rules = rules, beam = beam, row = row,
            outcome = "ranked", waitMillis = 1.23456, inferenceMillis = 17.5, servedFromCache = false,
            ranker = NeuralPrimaryRows.RANKER,
        )
        val parsed = Json.parseToJsonElement(record.toString()).jsonObject
        assertEquals("word", parsed.getValue("e").jsonPrimitive.content)
        assertEquals(TransliterationModelPack.PACK_ID, parsed.getValue("model").jsonPrimitive.content)
        assertEquals("namaste", parsed.getValue("typed").jsonPrimitive.content)
        assertEquals("neural-primary", parsed.getValue("ranker").jsonPrimitive.content)
        assertEquals("1.235", parsed.getValue("waitMs").jsonPrimitive.content)
        assertEquals("17.5", parsed.getValue("inferMs").jsonPrimitive.content)
        assertFalse(parsed.getValue("topChanged").jsonPrimitive.boolean)
        assertEquals(2, parsed.getValue("rules").jsonArray.size)
        assertEquals(3, parsed.getValue("row").jsonArray.size)
        val firstBeam = parsed.getValue("beam").jsonArray[0].jsonObject
        assertEquals("नमस्ते", firstBeam.getValue("w").jsonPrimitive.content)
        assertEquals("-0.123", firstBeam.getValue("lp").jsonPrimitive.content)
        assertFalse(record.toString().contains('\n'), "one record is one line")
    }
}

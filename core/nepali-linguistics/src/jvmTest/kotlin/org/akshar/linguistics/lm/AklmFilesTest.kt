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
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/** A model read from a mapped file answers exactly like the same file read into an array. */
class AklmFilesTest {

    private val fixtureDir: File by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "tools/lm/fixture")
            if (candidate.isDirectory) return@lazy candidate
            dir = dir.parentFile
        }
        fail("Could not locate tools/lm/fixture from ${System.getProperty("user.dir")}")
    }

    private fun assertSameAnswers(expected: AksharNgramLanguageModel, actual: AksharNgramLanguageModel) {
        assertEquals(expected.order, actual.order)
        assertEquals(expected.vocabularySize, actual.vocabularySize)
        assertEquals(expected.sizeBytes, actual.sizeBytes)
        assertEquals(expected.metadataJson(), actual.metadataJson())
        assertEquals(expected.startState, actual.startState)
        val states = ArrayList<Long>()
        states.add(expected.startState)
        var checked = 0
        for (id in 0 until expected.vocabularySize) {
            val word = expected.wordOf(id)
            assertEquals(word, actual.wordOf(id))
            if (word != null && id >= AksharNgramLanguageModel.SPECIAL_COUNT) assertEquals(id, actual.wordId(word))
            if (id % 7 == 0) states.add(expected.nextState(expected.startState, id))
        }
        for (state in states) {
            for (id in 0 until expected.vocabularySize) {
                assertEquals(expected.logProb(state, id), actual.logProb(state, id))
                assertEquals(expected.nextState(state, id), actual.nextState(state, id))
                checked++
            }
            assertEquals(expected.logProbEnd(state), actual.logProbEnd(state))
            assertEquals(expected.predict(state, 8), actual.predict(state, 8))
        }
        assertTrue(checked > 100, "too few lookups compared")
        assertEquals(
            expected.unknownWordLogProb(expected.startState, "कखगघ"),
            actual.unknownWordLogProb(actual.startState, "कखगघ"),
        )
    }

    @Test
    fun mappedFileAnswersLikeTheArray() {
        for (name in listOf("tiny-columns", "tiny-bits")) {
            val file = File(fixtureDir, "$name.aklm")
            val fromArray = AksharNgramLanguageModel.load(file.readBytes())
            assertSameAnswers(fromArray, AklmFiles.map(file))
            assertSameAnswers(fromArray, AklmFiles.map(file, verifyChecksum = false))
        }
    }

    @Test
    fun modelInsideALargerFileIsMappedByOffsetAndLength() {
        val model = File(fixtureDir, "tiny-columns.aklm").readBytes()
        val container = File.createTempFile("aklm", ".bin")
        try {
            container.writeBytes(ByteArray(4099) { 0x5A } + model + ByteArray(77) { 0x33 })
            val mapped = java.io.RandomAccessFile(container, "r").use {
                AklmFiles.map(it.channel, 4099L, model.size.toLong())
            }
            assertSameAnswers(AksharNgramLanguageModel.load(model), mapped)
        } finally {
            container.delete()
        }
    }

    @Test
    fun bufferStartsAtItsPosition() {
        val model = File(fixtureDir, "tiny-bits.aklm").readBytes()
        val buffer = ByteBuffer.allocate(model.size + 9)
        buffer.position(9)
        buffer.put(model)
        buffer.position(9)
        val bytes = AklmBuffer(buffer)
        assertEquals(model.size, bytes.size)
        assertEquals(model[0], bytes[0])
        assertSameAnswers(AksharNgramLanguageModel.load(model), AksharNgramLanguageModel.load(bytes))
    }

    @Test
    fun damagedMappedFileIsRefusedUnlessTheChecksumIsSkipped() {
        val model = File(fixtureDir, "tiny-columns.aklm").readBytes()
        model[model.size - 3] = (model[model.size - 3].toInt() xor 0x10).toByte()
        val damaged = File.createTempFile("aklm", ".bin")
        try {
            damaged.writeBytes(model)
            assertFailsWith<AksharLmFormatException> { AklmFiles.map(damaged) }
            assertEquals(null, AksharNgramLanguageModel.loadOrNull(AklmBuffer(ByteBuffer.wrap(model))))
            damaged.writeBytes(model.copyOf(model.size - 5))
            assertFailsWith<AksharLmFormatException> { AklmFiles.map(damaged, verifyChecksum = false) }
        } finally {
            damaged.delete()
        }
    }
}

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

package dev.patrickgold.florisboard.voicebench

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceBenchAudioStoreTest {
    private val root: File = Files.createTempDirectory("voicebench-store").toFile()
    private val dir = File(root, "voice-bench")
    private val store = VoiceBenchAudioStore(dir)

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun line(prompt: String, speaker: String?, condition: String?, take: Int) = buildJsonObject {
        put("prompt_id", prompt)
        put("speaker_id", speaker)
        put("condition", condition)
        put("take", take)
    }

    private fun wav(seed: Int) = VoiceBenchWav.encode(ShortArray(160) { (it * seed).toShort() })

    @Test
    fun `nothing exists until a take is saved`() {
        assertFalse(dir.exists())
        assertTrue(store.list().isEmpty())
        assertEquals(0, store.deleteAll())
        assertEquals(1, store.nextTake("p1", "spk-0001", "c0"))
        assertFalse(dir.exists(), "looking must not create the folder")
    }

    @Test
    fun `a saved take can be listed and read back byte for byte`() {
        store.save("p1_spk-0001_c0_mid_t1.wav", wav(3), line("p1", "spk-0001", "c0", 1))
        store.save("p0_spk-0001_c0_mid_t1.wav", wav(5), line("p0", "spk-0001", "c0", 1))
        val list = store.list()
        assertEquals(listOf("p0_spk-0001_c0_mid_t1.wav", "p1_spk-0001_c0_mid_t1.wav"), list.map { it.fileName })
        assertEquals(wav(5).size.toLong(), list[0].bytes)
        assertEquals(line("p0", "spk-0001", "c0", 1), list[0].line)
        assertContentEquals(wav(3), store.readWav("p1_spk-0001_c0_mid_t1.wav"))
        // One WAV and one recording line per take, and nothing else.
        assertEquals(
            listOf(
                "p0_spk-0001_c0_mid_t1.wav", "p0_spk-0001_c0_mid_t1.wav.json",
                "p1_spk-0001_c0_mid_t1.wav", "p1_spk-0001_c0_mid_t1.wav.json",
            ),
            dir.list()!!.sorted(),
        )
    }

    @Test
    fun `a take is never overwritten and takes are numbered per prompt speaker and condition`() {
        store.save("a_t1.wav", wav(1), line("p1", "spk-0001", "c0", 1))
        assertFailsWith<IllegalStateException> { store.save("a_t1.wav", wav(2), line("p1", "spk-0001", "c0", 1)) }
        assertContentEquals(wav(1), store.readWav("a_t1.wav"))
        store.save("a_t2.wav", wav(2), line("p1", "spk-0001", "c0", 2))
        store.save("b_t1.wav", wav(2), line("p1", null, null, 1))
        assertEquals(3, store.nextTake("p1", "spk-0001", "c0"))
        assertEquals(1, store.nextTake("p1", "spk-0001", "c1"))
        assertEquals(1, store.nextTake("p1", "spk-0002", "c0"))
        assertEquals(1, store.nextTake("p2", "spk-0001", "c0"))
        assertEquals(2, store.nextTake("p1", null, null))
        assertEquals(2, store.nextTake("p1", "", null), "an empty speaker code is no speaker")
    }

    @Test
    fun `names that could leave the folder are refused`() {
        for (name in listOf("../x.wav", "a/b.wav", "a\\b.wav", ".hidden.wav", "notes.txt")) {
            assertFailsWith<IllegalArgumentException>(name) { store.save(name, wav(1), line("p", null, null, 1)) }
        }
        assertFailsWith<IllegalArgumentException> { store.readWav("../x.wav") }
        assertFalse(dir.exists())
    }

    @Test
    fun `delete all removes every file including leftovers of an interrupted save`() {
        store.save("a_t1.wav", wav(1), line("p1", null, null, 1))
        store.save("a_t2.wav", wav(2), line("p1", null, null, 2))
        File(dir, "a_t3.wav.part").writeBytes(ByteArray(10))
        File(dir, "orphan.wav").writeBytes(wav(1))
        assertEquals(2, store.list().size, "a WAV without its recording line is not a take")
        assertEquals(3, store.deleteAll())
        assertTrue(dir.list()!!.isEmpty())
        assertTrue(store.list().isEmpty())
    }
}

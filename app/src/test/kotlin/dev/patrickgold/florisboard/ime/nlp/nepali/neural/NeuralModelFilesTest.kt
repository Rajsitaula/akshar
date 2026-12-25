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

import dev.patrickgold.florisboard.ime.nlp.nepali.neural.TransliterationModelPack.Entry
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.TransliterationModelPack.Role
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The model is used only when every file is the pinned one. The first tests use a tiny stand-in
 * pack; the last ones read the files that are committed for the neural build.
 */
class NeuralModelFilesTest {
    private val vocabulary = """{"src":["<pad>","<ne>","<hi>","a","b"],"tgt":["<pad>","<bos>","<eos>","क","ख"]}"""
    private val config = """{"d":64,"max_src":34,"rev":false,"cfg":{"h":2,"enc":1,"dec":1},"keep":["ok"]}"""

    private val content: Map<Role, ByteArray> = mapOf(
        Role.ENCODER to ByteArray(40) { (it * 3).toByte() },
        Role.DECODER to ByteArray(24) { (it * 5 + 1).toByte() },
        Role.VOCABULARY to vocabulary.toByteArray(Charsets.UTF_8),
        Role.CONFIG to config.toByteArray(Charsets.UTF_8),
        Role.LICENCE to "MIT License\n\nCopyright (c) 2026 Somebody\n".toByteArray(Charsets.UTF_8),
    )

    private fun entries(from: Map<Role, ByteArray> = content): List<Entry> = from.map { (role, bytes) ->
        Entry(role, role.name.lowercase(), NeuralModelFiles.sha256Hex(bytes), bytes.size.toLong())
    }

    private fun lookUp(files: Map<Role, ByteArray?>, pinned: List<Entry> = entries()): NeuralModelLookup =
        NeuralModelFiles.lookUp(pinned) { files[it.role] }

    private fun reason(lookup: NeuralModelLookup): NeuralUnavailable =
        assertIs<NeuralModelLookup.Missing>(lookup).reason

    @Test
    fun `the pinned files are found and their settings are read`() {
        val found = assertIs<NeuralModelLookup.Found>(lookUp(content)).files
        assertEquals(64L, found.weightBytes)
        assertEquals(NeuralModelSettings(maxSourceLength = 34, reverseTarget = false, modelWidth = 64, heads = 2),
            found.settings)
        assertEquals(listOf("<pad>", "<bos>", "<eos>", "क", "ख"), found.vocabulary.target)
        assertTrue(found.encoder.contentEquals(content.getValue(Role.ENCODER)))
    }

    @Test
    fun `a build without any model file is not bundled, which is not an error`() {
        assertEquals(NeuralUnavailable.NOT_BUNDLED, reason(lookUp(emptyMap())))
    }

    @Test
    fun `a missing file makes the pack incomplete, the licence text included`() {
        for (role in Role.entries) {
            assertEquals(NeuralUnavailable.INCOMPLETE, reason(lookUp(content - role)), "$role")
        }
    }

    @Test
    fun `one changed byte in any file is refused`() {
        for (role in Role.entries) {
            val changed = content.getValue(role).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
            assertEquals(NeuralUnavailable.CHECKSUM_MISMATCH, reason(lookUp(content + (role to changed))), "$role")
        }
    }

    @Test
    fun `a file of another size is refused`() {
        val longer = content.getValue(Role.DECODER) + 0
        assertEquals(NeuralUnavailable.CHECKSUM_MISMATCH, reason(lookUp(content + (Role.DECODER to longer))))
    }

    @Test
    fun `pinned files that cannot be read as settings are a load failure`() {
        val broken = content + (Role.CONFIG to """{"d":64}""".toByteArray(Charsets.UTF_8))
        assertEquals(NeuralUnavailable.LOAD_FAILED, reason(lookUp(broken, entries(broken))))
        val notJson = content + (Role.VOCABULARY to "not json".toByteArray(Charsets.UTF_8))
        assertEquals(NeuralUnavailable.LOAD_FAILED, reason(lookUp(notJson, entries(notJson))))
    }

    @Test
    fun `the number of heads falls back to the width when the file does not give it`() {
        assertEquals(8, NeuralModelSettings.parse("""{"d":256,"max_src":34}""").heads)
        assertFalse(NeuralModelSettings.parse("""{"d":256,"max_src":34}""").reverseTarget)
        assertTrue(NeuralModelSettings.parse("""{"d":96,"max_src":34,"rev":true,"cfg":{"h":4}}""").reverseTarget)
        assertFailsWith<IllegalArgumentException> {
            NeuralModelSettings.parse("""{"d":100,"max_src":34,"cfg":{"h":3}}""")
        }
    }

    @Test
    fun `the pack names five files in one folder, with digests of the right shape`() {
        val entries = TransliterationModelPack.ENTRIES
        assertEquals(Role.entries.toSet(), entries.map { it.role }.toSet())
        assertEquals(entries.size, entries.map { it.fileName }.toSet().size)
        for (entry in entries) {
            assertTrue(Regex("[0-9a-f]{64}").matches(entry.sha256), entry.fileName)
            assertTrue(entry.sizeBytes > 0, entry.fileName)
            assertEquals("${TransliterationModelPack.ASSET_DIR}/${entry.fileName}", entry.assetPath)
        }
        assertTrue(Regex("[0-9a-f]{40}").matches(TransliterationModelPack.MODEL_REVISION))
    }

    @Test
    fun `the committed model files are the pinned ones and can be read`() {
        val assets = File(repoRoot(), "app/src/neuralModel/assets")
        val lookup = NeuralModelFiles.lookUp { entry ->
            File(assets, entry.assetPath).takeIf { it.isFile }?.readBytes()
        }
        val files = assertIs<NeuralModelLookup.Found>(lookup, "committed files: $lookup").files
        assertEquals(34, files.settings.maxSourceLength)
        assertFalse(files.settings.reverseTarget)
        assertEquals(256, files.settings.modelWidth)
        assertEquals(8, files.settings.heads)
        // Lowercase Latin letters and two language tags in, Devanagari out.
        assertEquals(29, files.vocabulary.source.size)
        assertTrue(files.vocabulary.lowercaseOnly)
        assertTrue(('a'..'z').all { files.vocabulary.sourceId(it.toString()) != null })
        assertTrue(files.vocabulary.targetId("क") != null)
    }

    @Test
    fun `nothing but the recorded files lies in the model folder`() {
        val folder = File(repoRoot(), "app/src/neuralModel/assets/${TransliterationModelPack.ASSET_DIR}")
        val present = folder.listFiles().orEmpty().map { it.name }.toSet()
        assertEquals(TransliterationModelPack.ENTRIES.map { it.fileName }.toSet(), present)
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "docs/ASSET_PROVENANCE.json").isFile) dir = dir.parentFile
        return checkNotNull(dir) { "the repository root was not found above ${System.getProperty("user.dir")}" }
    }
}

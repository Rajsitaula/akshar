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


package dev.patrickgold.florisboard.ime.voice.shrota

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShrotaModelStoreTest {
    private val root: File = Files.createTempDirectory("shrota-store-test").toFile()

    private val modelBytes = ByteArray(5000) { (it * 31).toByte() }
    private val tokenizerBytes = "{\"pieces\":[\"<blank>\",\"<unk>\"]}".toByteArray()
    private val cmvnBytes = "{\"mean\":[],\"std\":[]}".toByteArray()

    private val entries = listOf(
        entry(ShrotaModelPack.Role.MODEL, "model.int8.onnx", modelBytes),
        entry(ShrotaModelPack.Role.TOKENIZER, "tokenizer.json", tokenizerBytes),
        entry(ShrotaModelPack.Role.CMVN, "cmvn.json", cmvnBytes),
    )
    private val store = ShrotaModelStore(root, entries)

    private fun entry(role: ShrotaModelPack.Role, name: String, bytes: ByteArray) =
        ShrotaModelPack.Entry(role, name, sha256(bytes), bytes.size.toLong())

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun source(bytes: ByteArray): () -> InputStream = { ByteArrayInputStream(bytes) }

    private fun zipOf(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun `nothing is installed at first`() {
        assertFalse(store.isInstalled())
        assertFalse(store.verifyInstalled())
        assertTrue(store.pendingRoles().isEmpty())
    }

    @Test
    fun `importing all three raw files installs and verifies the pack`() {
        val report = store.importFrom(listOf(source(cmvnBytes), source(modelBytes), source(tokenizerBytes)))
        assertTrue(report.installed)
        assertTrue(report.missing.isEmpty())
        assertEquals(0, report.rejectedSources)
        assertTrue(store.isInstalled())
        assertTrue(store.verifyInstalled())
        assertTrue(store.fileFor(ShrotaModelPack.Role.MODEL).readBytes().contentEquals(modelBytes))
        assertTrue(store.pendingRoles().isEmpty())
    }

    @Test
    fun `files are identified by content so a tampered file is rejected`() {
        val tampered = modelBytes.copyOf().also { it[100] = (it[100] + 1).toByte() }
        val report = store.importFrom(listOf(source(tampered), source(tokenizerBytes), source(cmvnBytes)))
        assertFalse(report.installed)
        assertEquals(1, report.rejectedSources)
        assertEquals(setOf(ShrotaModelPack.Role.MODEL), report.missing)
        assertFalse(store.isInstalled())
        assertFalse(store.fileFor(ShrotaModelPack.Role.MODEL).exists())
    }

    @Test
    fun `a pack can be completed over several imports`() {
        val first = store.importFrom(listOf(source(tokenizerBytes)))
        assertFalse(first.installed)
        assertEquals(setOf(ShrotaModelPack.Role.TOKENIZER), store.pendingRoles())
        assertFalse(store.isInstalled())
        val second = store.importFrom(listOf(source(modelBytes), source(cmvnBytes)))
        assertTrue(second.installed)
        assertTrue(store.verifyInstalled())
    }

    @Test
    fun `a zip archive is accepted and unrelated or renamed entries do not matter`() {
        val archive = zipOf(
            "../../evil.sh" to "echo no".toByteArray(),
            "anything/renamed.bin" to modelBytes,
            "tokenizer.json" to tokenizerBytes,
            "cmvn.json" to cmvnBytes,
        )
        val report = store.importFrom(listOf(source(archive)))
        assertTrue(report.installed)
        assertTrue(store.verifyInstalled())
        // Only the pinned file names exist. Nothing was written from archive paths.
        val names = File(root, ShrotaModelPack.PACK_ID).list()!!.sorted()
        assertEquals(listOf("cmvn.json", "model.int8.onnx", "tokenizer.json"), names)
        assertFalse(File(root.parentFile, "evil.sh").exists())
    }

    @Test
    fun `corruption after install is detected by full verification`() {
        store.importFrom(listOf(source(modelBytes), source(tokenizerBytes), source(cmvnBytes)))
        val model = store.fileFor(ShrotaModelPack.Role.MODEL)
        val bytes = model.readBytes()
        bytes[0] = (bytes[0] + 1).toByte()
        model.writeBytes(bytes)
        assertTrue(store.isInstalled())
        assertFalse(store.verifyInstalled())
    }

    @Test
    fun `a failed import leaves an existing installation untouched`() {
        store.importFrom(listOf(source(modelBytes), source(tokenizerBytes), source(cmvnBytes)))
        val report = store.importFrom(listOf(source("garbage".toByteArray()), { throw java.io.IOException("gone") }))
        assertEquals(2, report.rejectedSources)
        assertTrue(store.verifyInstalled())
    }

    @Test
    fun `delete removes the pack and any partial import`() {
        store.importFrom(listOf(source(tokenizerBytes)))
        store.delete()
        assertTrue(store.pendingRoles().isEmpty())
        store.importFrom(listOf(source(modelBytes), source(tokenizerBytes), source(cmvnBytes)))
        store.delete()
        assertFalse(store.isInstalled())
        assertTrue(root.listFiles().isNullOrEmpty())
    }

    @Test
    fun `the pinned production manifest is well formed`() {
        assertEquals(ShrotaModelPack.Role.entries.toSet(), ShrotaModelPack.ENTRIES.map { it.role }.toSet())
        for (pinned in ShrotaModelPack.ENTRIES) {
            assertTrue(Regex("[0-9a-f]{64}").matches(pinned.sha256), pinned.fileName)
            assertTrue(pinned.sizeBytes in 1..ShrotaModelPack.MAX_FILE_BYTES)
        }
    }
}

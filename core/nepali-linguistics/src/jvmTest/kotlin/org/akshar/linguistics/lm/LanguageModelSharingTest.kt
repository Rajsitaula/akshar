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
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The shared pack loader and holder: one load for every caller, the platform digest and the
 * plain Kotlin one agree, and a pack is refused without its licence text. The loader's other
 * refusals are covered where the app runs it (`ShrotaLanguageModelPacksTest`).
 */
class LanguageModelSharingTest {
    private val root: File = Files.createTempDirectory("akshar-lm-sharing").toFile()

    private val fixtureDir: File by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "tools/lm/fixture")
            if (candidate.isDirectory) return@lazy candidate
            dir = dir.parentFile
        }
        fail("Could not locate tools/lm/fixture from ${System.getProperty("user.dir")}")
    }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private inner class DirectoryFiles : LanguageModelPackFiles {
        val opened = AtomicInteger()
        override fun list(dir: String): List<String> = File(root, dir).list()?.toList().orEmpty()
        override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()
        override fun openModel(path: String): AksharNgramLanguageModel {
            opened.incrementAndGet()
            return AklmFiles.map(File(root, path))
        }
    }

    private fun platformSha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun writePack(id: String, licence: String = "Licence text of pack $id", pinned: String = licence) {
        val dir = File(root, "${LanguageModelPacks.ASSET_DIR}/$id")
        dir.mkdirs()
        File(dir, "LICENSE").writeText(licence)
        val model = File(fixtureDir, "tiny-columns.aklm").readBytes()
        File(dir, "$id.aklm").writeBytes(model)
        File(dir, LanguageModelPacks.MANIFEST).writeText(
            """
            {"id": "$id", "component": "language-model", "licence_spdx": "CC-BY-SA-4.0",
             "licence_file": "LICENSE", "licence_file_sha256": "${platformSha256(pinned.toByteArray())}",
             "attribution": "Test pack $id.", "files": [{"file": "$id.aklm", "size_bytes": ${model.size}}]}
            """.trimIndent(),
        )
    }

    @Test
    fun thePlainDigestAgreesWithThePlatformDigestAtEveryPaddingLength() {
        val random = Random(20261225)
        for (length in (0..200) + listOf(1023, 1024, 1025, 20_000)) {
            val bytes = random.nextBytes(length)
            assertEquals(platformSha256(bytes), Sha256.hex(bytes), "length $length")
        }
    }

    @Test
    fun aPackLoadsAndAPackWithAnotherLicenceTextDoesNot() {
        writePack("open-sa")
        val loaded = assertNotNull(LanguageModelPacks.load(DirectoryFiles()))
        assertEquals(listOf("open-sa"), loaded.packs.map { it.id })
        assertTrue(loaded.model.vocabularySize > 1)

        root.deleteRecursively()
        writePack("open-sa", licence = "Another text", pinned = "Licence text of pack open-sa")
        assertNull(LanguageModelPacks.load(DirectoryFiles()))
    }

    @Test
    fun noPackFolderMeansNoModelAndNoError() {
        assertNull(LanguageModelPacks.load(DirectoryFiles()))
    }

    @Test
    fun everyCallerOfOneHolderGetsTheSameModelAndTheFilesAreOpenedOnce() {
        writePack("open-sa")
        val files = DirectoryFiles()
        val holder = LanguageModelHolder()
        assertFalse(holder.isAttempted)
        assertNull(holder.current)

        // Typing and voice ask at the same moment, from their own threads.
        val callers = 8
        val start = CountDownLatch(1)
        val seen = arrayOfNulls<NepaliLanguageModel>(callers)
        val threads = List(callers) { index ->
            Thread {
                start.await()
                holder.ensureLoaded { LanguageModelPacks.load(files) }
                seen[index] = holder.current
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join() }

        val model = assertNotNull(holder.current)
        assertTrue(holder.isAttempted)
        assertEquals(1, files.opened.get(), "the model file is opened once for all callers")
        for (other in seen) assertSame(model, other)
        assertEquals(listOf("open-sa"), holder.packs.map { it.id })
    }

    @Test
    fun aFailedLoadIsNoModelAndIsNotRepeatedUntilRelease() {
        val holder = LanguageModelHolder()
        var calls = 0
        holder.ensureLoaded {
            calls++
            throw IllegalStateException("test")
        }
        holder.ensureLoaded {
            calls++
            null
        }
        assertEquals(1, calls)
        assertNull(holder.current)
        assertTrue(holder.isAttempted)

        holder.release()
        assertFalse(holder.isAttempted)
        writePack("open-sa")
        holder.ensureLoaded { LanguageModelPacks.load(DirectoryFiles()) }
        assertNotNull(holder.current)
    }
}

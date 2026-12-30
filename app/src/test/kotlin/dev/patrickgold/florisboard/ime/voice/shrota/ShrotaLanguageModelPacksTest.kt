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

import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.LanguageModelHolder
import org.akshar.linguistics.lm.LanguageModelPackFiles
import org.akshar.linguistics.lm.LanguageModelPacks
import org.akshar.linguistics.lm.LoadedLanguageModel
import org.akshar.linguistics.lm.NepaliLanguageModel
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The pack loader on a directory, with the tiny models of `tools/lm/fixture/` (built from invented
 * sentences by the language model pipeline). No real model file is needed or committed.
 */
class ShrotaLanguageModelPacksTest {
    private val fixtureDir: File by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "tools/lm/fixture")
            if (File(candidate, "tiny-columns.aklm").isFile) return@lazy candidate
            dir = dir.parentFile
        }
        fail("Could not locate tools/lm/fixture from ${System.getProperty("user.dir")}")
    }

    private val root: File = Files.createTempDirectory("shrota-lm-packs").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    /** A directory as the pack store. Models are mapped, as the app maps them from its assets. */
    private inner class DirectoryFiles : LanguageModelPackFiles {
        var opened = 0
        override fun list(dir: String): List<String> = File(root, dir).list()?.toList().orEmpty()
        override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()
        override fun openModel(path: String): AksharNgramLanguageModel {
            opened++
            return AklmFiles.map(File(root, path))
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fixture(name: String): ByteArray = File(fixtureDir, name).readBytes()

    /** Writes a pack folder; every argument can break one part of it. */
    private fun writePack(
        id: String,
        model: ByteArray = fixture("tiny-columns.aklm"),
        licence: ByteArray? = "Licence text of pack $id".toByteArray(),
        licenceSha: String? = licence?.let { sha256(it) },
        component: String = LanguageModelPacks.COMPONENT,
        fileName: String = "$id.aklm",
        sizeBytes: Int = model.size,
        manifest: String? = null,
    ): File {
        val dir = File(root, "${LanguageModelPacks.ASSET_DIR}/$id")
        dir.mkdirs()
        if (licence != null) File(dir, "LICENSE").writeBytes(licence)
        File(dir, fileName.substringAfterLast('/')).writeBytes(model)
        val pin = licenceSha?.let { "\"licence_file_sha256\": \"$it\"," } ?: ""
        File(dir, LanguageModelPacks.MANIFEST).writeText(
            manifest ?: """
            {"id": "$id", "component": "$component", "class": "pack", "licence_spdx": "CC-BY-SA-4.0",
             "licence_file": "LICENSE", $pin "attribution": "Test pack $id.",
             "files": [{"file": "$fileName", "size_bytes": $sizeBytes, "mixture_weight": 0.5}]}
            """.trimIndent(),
        )
        return dir
    }

    private fun load(): LoadedLanguageModel? = LanguageModelPacks.load(DirectoryFiles())

    @Test
    fun `without a pack folder there is no model and nothing is thrown`() {
        assertNull(load())
        File(root, LanguageModelPacks.ASSET_DIR).mkdirs()
        assertNull(load())
    }

    @Test
    fun `a complete pack gives the model of its file`() {
        writePack("open-sa")
        val loaded = assertNotNull(load())
        val direct = AksharNgramLanguageModel.load(fixture("tiny-columns.aklm"))
        assertTrue(loaded.model is AksharNgramLanguageModel)
        assertEquals(direct.vocabularySize, loaded.model.vocabularySize)
        assertEquals(direct.order, loaded.model.order)
        // Same answers as the file read directly, for every word of the fixture's first sentences.
        var known = 0
        for (line in File(fixtureDir, "sentences.txt").readLines().take(20)) {
            for (word in line.split(' ')) {
                val id = direct.wordId(word)
                assertEquals(id, loaded.model.wordId(word), word)
                if (id == NepaliLanguageModel.UNKNOWN) continue
                known++
                assertEquals(direct.logProb(direct.startState, id), loaded.model.logProb(loaded.model.startState, id))
            }
        }
        assertTrue(known > 20, "the fixture sentences should be in the fixture model")
        val pack = loaded.packs.single()
        assertEquals("open-sa", pack.id)
        assertEquals("CC-BY-SA-4.0", pack.licence)
        assertEquals("open-sa.aklm", pack.file)
        assertEquals(direct.vocabularySize, pack.words)
    }

    @Test
    fun `a pack without its licence text or with another licence text is not used`() {
        writePack("open-sa", licence = null, licenceSha = null)
        assertNull(load())
        writePack("open-sa", licence = ByteArray(0), licenceSha = null)
        assertNull(load())
        writePack("open-sa", licence = "Some other text".toByteArray(), licenceSha = sha256("Licence".toByteArray()))
        assertNull(load())
        writePack("open-sa")
        assertNotNull(load())
    }

    @Test
    fun `a damaged model, a wrong manifest or a foreign component is left out`() {
        val damaged = fixture("tiny-columns.aklm").also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        writePack("a-damaged", model = damaged)
        writePack("b-not-json", manifest = "{ not json")
        writePack("c-wrong-size", sizeBytes = 17)
        writePack("d-other-component", component = "dictionary")
        writePack("e-path", fileName = "../e-path/e-path.aklm")
        writePack("f-truncated", model = fixture("tiny-columns.aklm").copyOf(100))
        writePack("g-empty", model = ByteArray(0))
        assertNull(load())
        // One good pack among the bad ones is still used, alone.
        writePack("h-good")
        val loaded = assertNotNull(load())
        assertEquals(listOf("h-good"), loaded.packs.map { it.id })
        assertTrue(loaded.model is AksharNgramLanguageModel)
    }

    @Test
    fun `a file that throws anything at all means no model`() {
        writePack("open-sa")
        val failing = object : LanguageModelPackFiles {
            override fun list(dir: String): List<String> = listOf("open-sa")
            override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()
            override fun openModel(path: String): AksharNgramLanguageModel = throw OutOfMemoryError("test")
        }
        assertNull(LanguageModelPacks.load(failing))
        val broken = object : LanguageModelPackFiles {
            override fun list(dir: String): List<String> = throw IllegalStateException("test")
            override fun read(path: String): ByteArray? = null
            override fun openModel(path: String): AksharNgramLanguageModel = error("test")
        }
        assertNull(LanguageModelPacks.load(broken))
    }

    @Test
    fun `two packs are mixed with the weights stored in their files`() {
        writePack("base", model = fixture("tiny-bits.aklm"))
        writePack("open-sa", model = fixture("tiny-columns.aklm"))
        val loaded = assertNotNull(load())
        assertEquals(listOf("base", "open-sa"), loaded.packs.map { it.id })
        val mixture = loaded.model
        assertTrue(mixture is AksharMixtureLanguageModel)
        val one = AksharNgramLanguageModel.load(fixture("tiny-columns.aklm"))
        // Both files hold the same model in two layouts, so the mixture answers like either one.
        val word = File(fixtureDir, "sentences.txt").readLines().first().split(' ').first()
        val expected = one.logProb(one.startState, one.wordId(word))
        assertEquals(expected, mixture.logProb(mixture.startState, mixture.wordId(word)), 0.02f)
    }

    @Test
    fun `the tiny fixture model is below the size the dictation core accepts`() {
        writePack("open-sa")
        val loaded = assertNotNull(load())
        assertTrue(loaded.model.vocabularySize < ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS)
    }

    @Test
    fun `the holder loads once, remembers a failure and starts afresh after release`() {
        writePack("open-sa")
        val holder = LanguageModelHolder()
        assertNull(holder.current)
        var calls = 0
        holder.ensureLoaded {
            calls++
            throw IllegalStateException("test")
        }
        assertNull(holder.current)
        holder.ensureLoaded {
            calls++
            load()
        }
        assertEquals(1, calls, "a failed load is not tried again before release")
        assertNull(holder.current)
        assertTrue(holder.packs.isEmpty())

        holder.release()
        holder.ensureLoaded {
            calls++
            load()
        }
        val model = assertNotNull(holder.current)
        assertEquals(listOf("open-sa"), holder.packs.map { it.id })
        holder.ensureLoaded {
            calls++
            null
        }
        assertEquals(2, calls)
        assertSame(model, holder.current)
        holder.release()
        assertNull(holder.current)
    }

    @Test
    fun `the bundled open-sa pack in app assets passes its hash loads and has its licence`() {
        val repoRoot = fixtureDir.parentFile.parentFile.parentFile
        val assetsDir = File(repoRoot, "app/src/main/assets")
        val files = object : LanguageModelPackFiles {
            override fun list(dir: String): List<String> = File(assetsDir, dir).list()?.toList().orEmpty()
            override fun read(path: String): ByteArray? = File(assetsDir, path).takeIf { it.isFile }?.readBytes()
            override fun openModel(path: String): AksharNgramLanguageModel = AklmFiles.map(File(assetsDir, path))
        }
        val loaded = assertNotNull(LanguageModelPacks.load(files))
        assertEquals(1, loaded.packs.size)
        val pack = loaded.packs.single()
        assertEquals("open-sa", pack.id)
        assertEquals("CC-BY-SA-4.0", pack.licence)
        assertEquals("ne-open-sa-3g-p1e-6g.aklm", pack.file)
        assertTrue(pack.words >= ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS)
        val packDir = File(assetsDir, "${LanguageModelPacks.ASSET_DIR}/${pack.id}")
        val licenceFile = File(packDir, "LICENSE")
        assertTrue(licenceFile.isFile && licenceFile.length() > 0L)
        val modelFile = File(packDir, pack.file)
        val manifestText = File(packDir, LanguageModelPacks.MANIFEST).readText(Charsets.UTF_8)
        assertTrue(manifestText.contains(sha256(modelFile.readBytes())), "Model SHA-256 missing from PACK.json")
        assertTrue(manifestText.contains(sha256(licenceFile.readBytes())), "Licence SHA-256 missing from PACK.json")
        assertTrue(loaded.model.wordId("नेपाल") != NepaliLanguageModel.UNKNOWN)
    }
}

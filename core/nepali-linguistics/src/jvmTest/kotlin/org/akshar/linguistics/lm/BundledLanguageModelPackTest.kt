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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies the actual bundled `open-sa` language model pack under `app/src/main/assets/ime/lm/ne_NP/`:
 * discovered by [LanguageModelPacks], passes SHA-256 against `PACK.json` and
 * `docs/ASSET_PROVENANCE.json`, loads as an [AksharNgramLanguageModel], answers Nepali queries,
 * carries its CC BY-SA 4.0 licence file, and leaves default Romanized ranking unchanged.
 */
class BundledLanguageModelPackTest {
    private val repoRoot: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
    }

    private val assetsDir: File by lazy { File(repoRoot, "app/src/main/assets") }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class AssetsDirFiles(private val root: File) : LanguageModelPackFiles {
        override fun list(dir: String): List<String> = File(root, dir).list()?.toList().orEmpty()
        override fun read(path: String): ByteArray? = File(root, path).takeIf { it.isFile }?.readBytes()
        override fun openModel(path: String): AksharNgramLanguageModel = AklmFiles.map(File(root, path))
    }

    @Test
    fun bundledOpenSaPackIsFoundPassesHashLoadsAndHasLicenceFile() {
        val loaded = assertNotNull(
            LanguageModelPacks.load(AssetsDirFiles(assetsDir)),
            "Expected bundled language model pack under ${LanguageModelPacks.ASSET_DIR}",
        )
        assertEquals(1, loaded.packs.size)
        val pack = loaded.packs.single()
        assertEquals("open-sa", pack.id)
        assertEquals("CC-BY-SA-4.0", pack.licence)
        assertEquals("ne-open-sa-3g-p1e-6g.aklm", pack.file)
        assertTrue(pack.attribution.contains("OpenSLR 54"))
        assertTrue(pack.attribution.contains("Nepali Wikipedia"))
        assertTrue(pack.attribution.contains("Nepali Wikibooks"))

        val model = assertIs<AksharNgramLanguageModel>(loaded.model)
        assertEquals(3, model.order)
        assertTrue(model.vocabularySize >= 50_000, "vocab ${model.vocabularySize} below minimum threshold")
        assertEquals(pack.words, model.vocabularySize)

        val packDir = File(assetsDir, "${LanguageModelPacks.ASSET_DIR}/${pack.id}")
        val manifestFile = File(packDir, LanguageModelPacks.MANIFEST)
        assertTrue(manifestFile.isFile, "Missing PACK.json")
        val manifest = Json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8)).jsonObject
        val licenceName = assertNotNull(manifest["licence_file"]?.jsonPrimitive?.content)
        val licenceFile = File(packDir, licenceName)
        assertTrue(licenceFile.isFile, "Missing licence file $licenceName")
        val licenceBytes = licenceFile.readBytes()
        assertTrue(licenceBytes.isNotEmpty())
        assertTrue(licenceBytes.decodeToString().contains("Attribution-ShareAlike 4.0 International"))
        assertEquals(
            manifest["licence_file_sha256"]?.jsonPrimitive?.content,
            sha256(licenceBytes),
            "Bundled LICENSE SHA-256 mismatch against PACK.json",
        )

        val modelFile = File(packDir, pack.file)
        assertTrue(modelFile.isFile, "Missing bundled model file ${pack.file}")
        val modelBytes = modelFile.readBytes()
        val manifestModelEntry = manifest["files"]!!.jsonArray.single().jsonObject
        assertEquals(
            manifestModelEntry["sha256"]?.jsonPrimitive?.content,
            sha256(modelBytes),
            "Bundled AKLM SHA-256 mismatch against PACK.json",
        )
        assertEquals(modelBytes.size, model.sizeBytes)

        // Cross-check SHA-256 against docs/ASSET_PROVENANCE.json.
        val provenance = Json.parseToJsonElement(
            File(repoRoot, "docs/ASSET_PROVENANCE.json").readText(Charsets.UTF_8),
        ).jsonObject
        val lmGroup = provenance["bundled_asset_groups"]!!.jsonArray
            .map { it.jsonObject }
            .single { it["id"]?.jsonPrimitive?.content == "akshar-nepali-lm-open-sa" }
        val pinnedByName = lmGroup["model_record"]!!.jsonObject["files"]!!.jsonArray
            .map { it.jsonObject }
            .associate {
                it["name"]!!.jsonPrimitive.content to it["sha256"]!!.jsonPrimitive.content
            }
        assertEquals(pinnedByName[pack.file], sha256(modelBytes))
        assertEquals(pinnedByName[licenceName], sha256(licenceBytes))
        assertEquals(pinnedByName[LanguageModelPacks.MANIFEST], sha256(manifestFile.readBytes()))

        // Sanity-check Nepali lookups and predictions.
        for (word in listOf("नेपाल", "घर", "छ", "र")) {
            val id = model.wordId(word)
            assertTrue(id != NepaliLanguageModel.UNKNOWN, "Expected common word '$word' in vocab")
            val lp = model.logProb(model.startState, id)
            assertTrue(lp.isFinite() && lp < 0.0, "Unexpected logProb $lp for '$word'")
        }
        val state = model.nextState(model.startState, model.wordId("नेपाल"))
        val top = model.predict(state, 5)
        assertTrue(top.isNotEmpty(), "Expected next-word predictions after नेपाल")
    }

    @Test
    fun defaultTypingLanguageModelLeavesRomanizedCandidatesIdenticalToNoModel() {
        val loaded = assertNotNull(LanguageModelPacks.load(AssetsDirFiles(assetsDir)))
        val typingModel = NepaliTypingLanguageModel(loaded.model)
        val transliterator = RomanizedNepaliTransliterator(
            lexicon = NepaliCoreLexicon.default(),
            englishEngine = EnglishWordEngine.builtIn(),
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val probes = listOf(
            Triple("nepal", null, null),
            Triple("ghar", "मेरो", null),
            Triple("janu", "घर", "मेरो"),
            Triple("kasto", "तपाईँ", null),
            Triple("ramro", "यो", "आज"),
        )
        for ((input, prev, prevPrev) in probes) {
            val withoutLm = transliterator.transliterate(
                romanizedWord = input,
                previousNepaliWord = prev,
                maxCandidates = 8,
                previousPreviousNepaliWord = prevPrev,
                languageModel = null,
            )
            val withLm = transliterator.transliterate(
                romanizedWord = input,
                previousNepaliWord = prev,
                maxCandidates = 8,
                previousPreviousNepaliWord = prevPrev,
                languageModel = typingModel,
            )
            assertEquals(withoutLm, withLm, "Romanized candidates changed for '$input' after '$prev'")
        }
    }
}

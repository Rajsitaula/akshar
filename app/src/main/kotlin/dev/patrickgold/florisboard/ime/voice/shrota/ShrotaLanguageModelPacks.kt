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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.NepaliLanguageModel
import java.security.MessageDigest

/**
 * Read access to the place language model packs are installed in. On Android this is the APK's
 * own assets; tests use a directory.
 */
interface ShrotaPackFiles {
    /** Names of the entries directly under [dir], or an empty list when there is no such folder. */
    fun list(dir: String): List<String>

    /** The bytes of a small file (a manifest, a licence text), or null when it does not exist. */
    fun read(path: String): ByteArray?

    /**
     * Opens a model file in place, without copying it into the heap where the platform allows.
     * Throws when the file is missing, stored compressed, or not an undamaged AKLM file.
     */
    fun openModel(path: String): AksharNgramLanguageModel
}

/** One installed pack, as its `PACK.json` describes it. For the licences screen and for tests. */
class ShrotaLanguageModelPack(
    val id: String,
    val licence: String,
    val attribution: String,
    val file: String,
    val words: Int,
)

/** The language model built from the installed packs, and the packs it was built from. */
class ShrotaLoadedLanguageModel(
    val model: NepaliLanguageModel,
    val packs: List<ShrotaLanguageModelPack>,
)

/**
 * Finds licence-separated language model packs and builds one model from them.
 *
 * A pack is a folder `ime/lm/ne_NP/<pack>/` with three things: `PACK.json` (its identity, licence
 * and files), the licence text it names, and one AKLM model file. Each pack holds data of one
 * licence position only (`docs/linguistics/LANGUAGE_MODEL.md`); the packs are combined here, when
 * the keyboard runs, with the mixture weights stored in the files.
 *
 * Nothing is downloaded and nothing is written. A pack that is incomplete, damaged, or whose
 * manifest does not describe its file is left out; when no pack is left the answer is null and
 * dictation runs without a language model. No call here throws.
 */
object ShrotaLanguageModelPacks {
    const val ASSET_DIR: String = "ime/lm/ne_NP"
    const val MANIFEST: String = "PACK.json"
    const val COMPONENT: String = "language-model"
    private const val MODEL_SUFFIX = ".aklm"

    private val json = Json { ignoreUnknownKeys = true }

    /** The model of all usable packs under [dir], or null when there is none. */
    fun load(files: ShrotaPackFiles, dir: String = ASSET_DIR): ShrotaLoadedLanguageModel? = try {
        val packs = ArrayList<ShrotaLanguageModelPack>()
        val models = ArrayList<AksharNgramLanguageModel>()
        for (name in files.list(dir).sorted()) {
            val opened = try {
                openPack(files, "$dir/$name")
            } catch (_: Throwable) {
                null
            } ?: continue
            packs.add(opened.first)
            models.add(opened.second)
        }
        when (models.size) {
            0 -> null
            1 -> ShrotaLoadedLanguageModel(models[0], packs)
            else -> mixtureOf(models, packs)
        }
    } catch (_: Throwable) {
        null
    }

    /** All packs mixed; when they cannot be mixed, the one that knows the most words on its own. */
    private fun mixtureOf(
        models: List<AksharNgramLanguageModel>,
        packs: List<ShrotaLanguageModelPack>,
    ): ShrotaLoadedLanguageModel = try {
        ShrotaLoadedLanguageModel(AksharMixtureLanguageModel.of(models), packs)
    } catch (_: Throwable) {
        val largest = models.indices.maxByOrNull { models[it].vocabularySize }!!
        ShrotaLoadedLanguageModel(models[largest], listOf(packs[largest]))
    }

    private fun isPlainName(name: String): Boolean =
        name.isNotEmpty() && '/' !in name && '\\' !in name && name != "." && name != ".."

    private fun openPack(
        files: ShrotaPackFiles,
        packDir: String,
    ): Pair<ShrotaLanguageModelPack, AksharNgramLanguageModel>? {
        val manifestBytes = files.read("$packDir/$MANIFEST") ?: return null
        val manifest = json.parseToJsonElement(manifestBytes.decodeToString()).jsonObject
        fun text(key: String): String? = manifest[key]?.jsonPrimitive?.contentOrNull
        if (text("component") != COMPONENT) return null
        val id = text("id")?.takeIf { it.isNotBlank() } ?: return null
        val licence = text("licence_spdx")?.takeIf { it.isNotBlank() } ?: return null

        // A pack without its licence text is not used.
        val licenceFile = text("licence_file")?.takeIf { isPlainName(it) } ?: return null
        val licenceBytes = files.read("$packDir/$licenceFile")?.takeIf { it.isNotEmpty() } ?: return null
        val pinned = text("licence_file_sha256")
        if (pinned != null && !pinned.equals(sha256(licenceBytes), ignoreCase = true)) return null

        for (entry in manifest["files"]?.jsonArray.orEmpty()) {
            val described = entry as? JsonObject ?: continue
            val file = described["file"]?.jsonPrimitive?.contentOrNull ?: continue
            if (!isPlainName(file) || !file.endsWith(MODEL_SUFFIX)) continue
            val model = try {
                files.openModel("$packDir/$file")
            } catch (_: Throwable) {
                continue
            }
            // The manifest has to describe this very file.
            val size = described["size_bytes"]?.jsonPrimitive?.intOrNull
            val words = described["vocab_size"]?.jsonPrimitive?.intOrNull
            if (size != null && size != model.sizeBytes) continue
            if (words != null && words != model.vocabularySize) continue
            val pack = ShrotaLanguageModelPack(id, licence, text("attribution").orEmpty(), file, model.vocabularySize)
            return pack to model
        }
        return null
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/**
 * Keeps the language model of a process: loaded at most once, handed out without waiting.
 *
 * [ensureLoaded] runs on the worker thread that loads the voice engine. [current] is what the
 * engine's supplier returns; it never blocks and never loads. A load that fails is remembered, so
 * a keyboard without a pack does not look for one again before every dictation; [release] forgets
 * both the model and the failure.
 */
class ShrotaLanguageModelHolder {
    @Volatile
    private var loaded: ShrotaLoadedLanguageModel? = null

    @Volatile
    private var attempted = false

    /** The model, or null when none is installed, none could be loaded, or none was looked for yet. */
    val current: NepaliLanguageModel? get() = loaded?.model

    /** The packs the current model was built from. */
    val packs: List<ShrotaLanguageModelPack> get() = loaded?.packs.orEmpty()

    /** Runs [load] unless an earlier call already did. Never throws. */
    @Synchronized
    fun ensureLoaded(load: () -> ShrotaLoadedLanguageModel?) {
        if (attempted) return
        attempted = true
        loaded = try {
            load()
        } catch (_: Throwable) {
            null
        }
    }

    /** Drops the model (a running dictation keeps its own reference) so the next load starts afresh. */
    @Synchronized
    fun release() {
        loaded = null
        attempted = false
    }
}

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
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.neural.Seq2SeqStepRuntime
import org.akshar.linguistics.neural.Seq2SeqVocabulary
import java.security.MessageDigest

/**
 * What the runtime needs to know about a model besides its weights, read from the model's own
 * `config.json`. Only these four values are read; the ranking settings and word lists that upstream
 * keeps in the same file are not used by Akshar.
 *
 * @property maxSourceLength `max_src`: longest input the model reads, the language tag included.
 * @property reverseTarget `rev`: the model writes the word backwards.
 * @property modelWidth `d`: width of the model.
 * @property heads `cfg.h`: attention heads. Upstream falls back to `d / 32` when it is absent.
 */
data class NeuralModelSettings(
    val maxSourceLength: Int,
    val reverseTarget: Boolean,
    val modelWidth: Int,
    val heads: Int,
) {
    companion object {
        private const val DEFAULT_HEAD_WIDTH = 32

        fun parse(json: String): NeuralModelSettings {
            val root = Json.parseToJsonElement(json).jsonObject
            val width = root.getValue("d").jsonPrimitive.int
            val heads = root["cfg"]?.jsonObject?.get("h")?.jsonPrimitive?.int ?: (width / DEFAULT_HEAD_WIDTH)
            val settings = NeuralModelSettings(
                maxSourceLength = root.getValue("max_src").jsonPrimitive.int,
                reverseTarget = root["rev"]?.jsonPrimitive?.boolean ?: false,
                modelWidth = width,
                heads = heads,
            )
            require(settings.maxSourceLength > 1 && width > 0 && heads > 0 && width % heads == 0) {
                "implausible model settings: $settings"
            }
            return settings
        }
    }
}

/** The files of one model after every byte was compared with its pinned digest. */
class VerifiedModelFiles(
    val encoder: ByteArray,
    val decoder: ByteArray,
    val vocabulary: Seq2SeqVocabulary,
    val settings: NeuralModelSettings,
) {
    /** Bytes of the two weight files: the least a loaded model holds in memory. */
    val weightBytes: Long get() = encoder.size.toLong() + decoder.size.toLong()
}

/** Why a model is not available, for the status screen and the diagnostics. */
enum class NeuralUnavailable {
    /** The package has no inference runtime this device can load (an x86 device, a stripped package). */
    NO_RUNTIME,

    /** The package holds none of the model files: it is not a build of Akshar as CI checks it. */
    NOT_BUNDLED,

    /** Some files of the model are there and others are missing. */
    INCOMPLETE,

    /** A file differs in size or SHA-256 from the pinned upstream file. It is not loaded. */
    CHECKSUM_MISMATCH,

    /** A file is the pinned one but cannot be read as a model, or the runtime refused it. */
    LOAD_FAILED,

    /** The ranking code around the model failed repeatedly. The rule engine goes on alone. */
    RANKER_FAILED,

    /**
     * The keyboard process ended while the model was starting, more than once in a row
     * ([NeuralLoadGuard]). The model is not loaded again until the app is updated or the user
     * switches the setting off and on.
     */
    UNSTABLE,
}

/** Outcome of looking for the model files: the verified files, or the reason there are none. */
sealed class NeuralModelLookup {
    class Found(val files: VerifiedModelFiles) : NeuralModelLookup()

    data class Missing(val reason: NeuralUnavailable, val detail: String) : NeuralModelLookup()
}

/**
 * Finds the bundled model and proves that it is the pinned one before anything loads it.
 *
 * Every file of [TransliterationModelPack] must be present with the recorded size and SHA-256,
 * upstream's licence text included: the model is never used without its notice next to it. The
 * bytes that were hashed are the bytes handed to the runtime, so nothing can change in between.
 */
object NeuralModelFiles {
    /**
     * @param read returns the whole file of an entry, or `null` when it does not exist.
     */
    fun lookUp(
        entries: List<TransliterationModelPack.Entry> = TransliterationModelPack.ENTRIES,
        read: (TransliterationModelPack.Entry) -> ByteArray?,
    ): NeuralModelLookup {
        val bytes = HashMap<TransliterationModelPack.Role, ByteArray>()
        val missing = ArrayList<String>()
        for (entry in entries) {
            val data = read(entry)
            if (data == null) missing.add(entry.fileName) else bytes[entry.role] = data
        }
        if (bytes.isEmpty()) {
            return NeuralModelLookup.Missing(NeuralUnavailable.NOT_BUNDLED, "no model file in this build")
        }
        if (missing.isNotEmpty()) {
            return NeuralModelLookup.Missing(NeuralUnavailable.INCOMPLETE, "missing: " + missing.joinToString())
        }
        for (entry in entries) {
            val data = bytes.getValue(entry.role)
            if (data.size.toLong() != entry.sizeBytes || sha256Hex(data) != entry.sha256) {
                return NeuralModelLookup.Missing(
                    NeuralUnavailable.CHECKSUM_MISMATCH,
                    "${entry.fileName} is not the pinned upstream file",
                )
            }
        }
        return try {
            NeuralModelLookup.Found(
                VerifiedModelFiles(
                    encoder = bytes.getValue(TransliterationModelPack.Role.ENCODER),
                    decoder = bytes.getValue(TransliterationModelPack.Role.DECODER),
                    vocabulary = Seq2SeqVocabulary.parse(
                        bytes.getValue(TransliterationModelPack.Role.VOCABULARY).toString(Charsets.UTF_8),
                    ),
                    settings = NeuralModelSettings.parse(
                        bytes.getValue(TransliterationModelPack.Role.CONFIG).toString(Charsets.UTF_8),
                    ),
                ),
            )
        } catch (e: Exception) {
            NeuralModelLookup.Missing(NeuralUnavailable.LOAD_FAILED, "unreadable settings: ${e.javaClass.simpleName}")
        }
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0f])
        }
        return out.toString()
    }

    private const val HEX = "0123456789abcdef"
}

/**
 * The inference runtime of the build: the object `NeuralRuntimePlatform` (ONNX Runtime, in every
 * edition). The interface keeps everything else free of the runtime's classes, so that the
 * lifecycle and every failure of a runtime are tested on the JVM with a stand-in.
 */
interface NeuralRuntimeProvider {
    /** `false` when the build has no runtime for transliteration at all. */
    val isSupported: Boolean

    /** Short name for the status screen and the diagnostics, for example "ONNX Runtime". */
    val runtimeName: String

    /**
     * Opens the verified model. Called on the worker thread of the controller, never on the main
     * thread. Throws when the runtime cannot be loaded on this device or refuses the model.
     *
     * @param threads threads one inference call may use.
     */
    fun open(files: VerifiedModelFiles, threads: Int): Seq2SeqStepRuntime
}

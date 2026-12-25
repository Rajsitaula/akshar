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
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The Shrota Tiny v9 voice model bundled in the Offline Complete and Full Edition APKs.
 *
 * The files are the unmodified upstream release by Nikit Hamal, licensed under CC BY 4.0 and
 * shipped with upstream's licence notice next to them under `assets/voice/shrota/`. They are a
 * separate work from this Apache-2.0 code. The digests below are the upstream ones. The record of
 * the model is in `docs/ASSET_PROVENANCE.json`: `tools/provenance/voice_model.py --check` fails
 * when a constant here differs from it, and `tools/sbom/validate_compliance.py` fails the build
 * if a voice APK ships different bytes.
 */
object ShrotaModelPack {
    const val PACK_ID = "shrota-tiny-v9"
    const val DISPLAY_NAME = "Shrota Tiny v9"
    const val AUTHOR = "Nikit Hamal"
    const val UPSTREAM_URL = "https://github.com/NikitHamal/asr"
    const val UPSTREAM_COMMIT = "53151b0284a223083e7c70c63807cb37c5250645"
    const val LICENSE_NAME = "CC BY 4.0"
    const val LICENSE_URL = "https://github.com/NikitHamal/asr/blob/main/LICENSE-MODELS.md"

    /** Asset directory of the voice editions that holds the model, its licence notice and the rules. */
    const val ASSET_DIR = "voice/shrota"

    enum class Role { MODEL, TOKENIZER, CMVN }

    data class Entry(val role: Role, val fileName: String, val sha256: String, val sizeBytes: Long) {
        val assetPath: String get() = "$ASSET_DIR/$fileName"
    }

    val ENTRIES: List<Entry> = listOf(
        Entry(
            role = Role.MODEL,
            fileName = "model.int8.onnx",
            sha256 = "5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201",
            sizeBytes = 31_131_292L,
        ),
        Entry(
            role = Role.TOKENIZER,
            fileName = "tokenizer.json",
            sha256 = "7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de",
            sizeBytes = 7_774L,
        ),
        Entry(
            role = Role.CMVN,
            fileName = "cmvn.json",
            sha256 = "3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c",
            sizeBytes = 3_235L,
        ),
    )

    fun entry(role: Role): Entry = ENTRIES.first { it.role == role }

    /** Parses upstream `cmvn.json` (`{"mean": [...], "std": [...]}`) into a feature front end. */
    fun featuresFromCmvnJson(json: String): ShrotaFeatures {
        val root = Json.parseToJsonElement(json).jsonObject
        val mean = root.getValue("mean").jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
        val std = root.getValue("std").jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
        return ShrotaFeatures(mean, std)
    }
}

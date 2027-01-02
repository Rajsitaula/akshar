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

/**
 * The TransliterationLM `v11` model files that a build with neural transliteration bundles
 * under `assets/ime/translit/tlm-v11/`.
 *
 * The files are the unmodified upstream release by Nikit Hamal, licensed under the MIT License and
 * shipped with upstream's licence text next to them. They are a separate work from this Apache-2.0
 * code. The record of the model is in `docs/ASSET_PROVENANCE.json`:
 * `tools/provenance/translit_model.py --check` fails when a constant here differs from it, and the
 * packaging guard fails the build when a package ships different bytes. The app itself checks every
 * file against the digests below before it loads the model.
 */
object TransliterationModelPack {
    const val PACK_ID = "transliteration-lm-v11"
    const val DISPLAY_NAME = "TransliterationLM v11"
    const val PROFILE = "standard"
    const val AUTHOR = "Nikit Hamal"
    const val MODEL_REPOSITORY = "https://huggingface.co/NikitHamal/transliteration-lm"
    const val MODEL_REVISION = "1bf1b137b6524d692fb4fc68e189fd3aa93b995a"
    const val CODE_REPOSITORY = "https://github.com/NikitHamal/transliteration"
    const val LICENSE_NAME = "MIT"

    /** Asset directory that holds the model, its vocabulary, its settings and upstream's licence text. */
    const val ASSET_DIR = "ime/translit/tlm-v11"

    enum class Role { ENCODER, DECODER, VOCABULARY, CONFIG, LICENCE }

    data class Entry(val role: Role, val fileName: String, val sha256: String, val sizeBytes: Long) {
        val assetPath: String get() = "$ASSET_DIR/$fileName"
    }

    val ENTRIES: List<Entry> = listOf(
        Entry(
            role = Role.ENCODER,
            fileName = "encoder.int8.onnx",
            sha256 = "1c620efc0ce517beb4a82530cfa665a48be46aedef2882dff0db29f00eb0a949",
            sizeBytes = 3_910_940L,
        ),
        Entry(
            role = Role.DECODER,
            fileName = "decoder.int8.onnx",
            sha256 = "d7043462e11ba6b6d0c681b81b929536871c21c973aade741b17e7df95ac876e",
            sizeBytes = 2_684_506L,
        ),
        Entry(
            role = Role.VOCABULARY,
            fileName = "vocab.json",
            sha256 = "3807453c8ae5968fdb6af2825db1759692d81767e352419ae7679d2c6636af24",
            sizeBytes = 732L,
        ),
        Entry(
            role = Role.CONFIG,
            fileName = "config.json",
            sha256 = "85c2ef4d3f7339add83fa31689631af25634f59713e19a346ebd4d8850051532",
            sizeBytes = 5_738L,
        ),
        Entry(
            role = Role.LICENCE,
            fileName = "LICENSE",
            sha256 = "428ea913b32bb7f1f3b9a3b75cd3125004b2831475bfe2883b4df13cb399ab1f",
            sizeBytes = 1_068L,
        ),
    )

    fun entry(role: Role): Entry = ENTRIES.first { it.role == role }
}

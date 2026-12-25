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
 * The TransliterationLM `v8_compact` model files that a build with neural transliteration bundles
 * under `assets/ime/translit/tlm-v8-compact/`.
 *
 * The files are the unmodified upstream release by Nikit Hamal, licensed under the MIT License and
 * shipped with upstream's licence text next to them. They are a separate work from this Apache-2.0
 * code. The record of the model is in `docs/ASSET_PROVENANCE.json`:
 * `tools/provenance/translit_model.py --check` fails when a constant here differs from it, and the
 * packaging guard fails the build when a package ships different bytes. The app itself checks every
 * file against the digests below before it loads the model.
 */
object TransliterationModelPack {
    const val PACK_ID = "transliteration-lm-v8-compact"
    const val DISPLAY_NAME = "TransliterationLM v8_compact"
    const val PROFILE = "v8_compact"
    const val AUTHOR = "Nikit Hamal"
    const val MODEL_REPOSITORY = "https://huggingface.co/NikitHamal/transliteration-lm"
    const val MODEL_REVISION = "ac9a8b83b795b9c981a8db4250cb46d893c03b25"
    const val CODE_REPOSITORY = "https://github.com/NikitHamal/transliteration"
    const val LICENSE_NAME = "MIT"

    /** Asset directory that holds the model, its vocabulary, its settings and upstream's licence text. */
    const val ASSET_DIR = "ime/translit/tlm-v8-compact"

    enum class Role { ENCODER, DECODER, VOCABULARY, CONFIG, LICENCE }

    data class Entry(val role: Role, val fileName: String, val sha256: String, val sizeBytes: Long) {
        val assetPath: String get() = "$ASSET_DIR/$fileName"
    }

    val ENTRIES: List<Entry> = listOf(
        Entry(
            role = Role.ENCODER,
            fileName = "encoder.int8.onnx",
            sha256 = "d790134761480575315fff371177ab568631d05d0d86bf9c5f13cf75451a0798",
            sizeBytes = 3_910_940L,
        ),
        Entry(
            role = Role.DECODER,
            fileName = "decoder.int8.onnx",
            sha256 = "ad3e11ca7295abc54aa0eb6ca14a39d5de8d12890aaa04f46adc76d5933fb511",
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
            sha256 = "05c1e4741f884e626af608b180684862f5b9bcf0b223a70837b79f3d8d304d4c",
            sizeBytes = 5_795L,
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

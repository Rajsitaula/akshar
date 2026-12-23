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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Deterministic, character-preserving Nepali word-boundary post-processor ported from upstream
 * Shrota ASR (`js/boundary.js`, MIT). It only moves spaces: merged auxiliaries are split, and
 * standalone postpositions and high-confidence compounds are re-attached. No letter is changed.
 */
class ShrotaBoundaryRules(
    private val postpositionsAttach: Set<String>,
    private val noAttachPrev: Set<String>,
    private val auxBareChhaStems: Set<String>,
    private val keepMergedAux: Set<String>,
    private val keepSplitPost: Set<String>,
    private val mergePairs: Set<String>,
) {
    companion object {
        private const val PARNE = "\u092A\u0930\u094D\u0928\u0947"
        private const val CHHA = "\u091B"
        private const val PARNE_CHHA = PARNE + CHHA
        private const val NU_PARNE = "\u0928\u0941" + PARNE
        private val WHITESPACE = Regex("\\s+")
        private val DEVANAGARI_WORD = Regex("^[\u0900-\u0963\u0971-\u097F]+$")

        /** Rules that leave every transcript unchanged. */
        val NONE = ShrotaBoundaryRules(emptySet(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet())

        /** Parses upstream `data/boundary-rules.v1.json`. */
        fun fromJson(json: String): ShrotaBoundaryRules {
            val root = Json.parseToJsonElement(json).jsonObject
            return ShrotaBoundaryRules(
                postpositionsAttach = root.stringSet("postpositions_attach"),
                noAttachPrev = root.stringSet("no_attach_prev"),
                auxBareChhaStems = root.stringSet("aux_bare_chha_stems"),
                keepMergedAux = root.stringSet("keep_merged_aux"),
                keepSplitPost = root.stringSet("keep_split_postposition_pairs"),
                mergePairs = root.stringSet("merge_pairs"),
            )
        }

        private fun JsonObject.stringSet(key: String): Set<String> {
            val array = this[key]?.jsonArray ?: return emptySet()
            return array.mapTo(HashSet(array.size * 2)) { it.jsonPrimitive.content }
        }
    }

    fun apply(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val words = trimmed.split(WHITESPACE)

        // Pass 1: split mistakenly merged auxiliary sequences.
        val expanded = ArrayList<String>(words.size + 4)
        for (w in words) {
            val keep = w in keepMergedAux
            if (w.endsWith(PARNE_CHHA) && w.length > PARNE_CHHA.length + 1 && !keep) {
                expanded.add(w.substring(0, w.length - PARNE_CHHA.length))
                expanded.add(PARNE)
                expanded.add(CHHA)
            } else if (w.endsWith(NU_PARNE) && w.length > PARNE.length + 1 && !keep) {
                expanded.add(w.substring(0, w.length - PARNE.length))
                expanded.add(PARNE)
            } else if (w.endsWith(CHHA) && w.length > 2 && !keep && w.dropLast(1) in auxBareChhaStems) {
                expanded.add(w.dropLast(1))
                expanded.add(CHHA)
            } else {
                expanded.add(w)
            }
        }

        // Pass 2: merge high-confidence compounds and attach standalone postpositions.
        val out = ArrayList<String>(expanded.size)
        for (w in expanded) {
            if (out.isNotEmpty()) {
                val prev = out[out.size - 1]
                val pair = "$prev $w"
                val merge = pair in mergePairs || (
                    w in postpositionsAttach &&
                        prev.length >= 2 &&
                        DEVANAGARI_WORD.matches(prev) &&
                        prev !in noAttachPrev &&
                        pair !in keepSplitPost
                    )
                if (merge) {
                    out[out.size - 1] = prev + w
                    continue
                }
            }
            out.add(w)
        }
        return out.joinToString(" ")
    }
}

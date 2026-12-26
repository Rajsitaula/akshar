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

package dev.patrickgold.florisboard.ime.text.composing

import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.akshar.linguistics.DevanagariUnicodeComposer as CoreDevanagariComposer

/**
 * Devanagari-aware Unicode composer delegating all pure linguistic logic to the
 * shared Kotlin Multiplatform `:core:nepali-linguistics` module.
 *
 * Handles NFC canonicalization, optional Preeti visual-order pre-base `ि` (hraswa-ikar)
 * reordering, conjunct/reph/rakar composition, and accidental duplicate virama guarding.
 */
@Serializable
@SerialName("devanagari-unicode")
object DevanagariUnicodeComposer : Composer {
    override val id = "devanagari-unicode"
    override val label = "Devanagari Unicode"
    override val toRead = 12

    /**
     * Preeti visual-order `ि` (hraswa-ikar) reordering is exclusively intended for traditional
     * Bakaman / Preeti layouts. Logical-order layouts such as Nepali Unicode Phonetic and Direct
     * Nepali Alphabet must never apply Preeti visual reordering even if the user enabled the
     * Preeti helper for Bakaman.
     */
    fun supportsPreetiIkarReorder(charactersLayoutId: String): Boolean {
        return charactersLayoutId == "nepali_bakaman" || charactersLayoutId == "nepali_bakaman_preeti"
    }

    /**
     * Full Preeti Half-Shift contextual composition (pre-base `ि`, post-base `{` reph, `0f`/`if`/`If`
     * stem completion, composite vowels, and `m` hook transforms) is active exclusively on
     * `nepali_bakaman_preeti`. Traditional Bakaman (`nepali_bakaman`) preserves logical Unicode entry.
     */
    fun usesPreetiFullMode(charactersLayoutId: String): Boolean {
        return charactersLayoutId == "nepali_bakaman_preeti"
    }

    override fun getActions(precedingText: String, toInsert: String): Pair<Int, String> {
        val preetiReorder = runCatching {
            val prefs by FlorisPreferenceStore
            prefs.localization.preetiIkarReorder.get()
        }.getOrDefault(false)
        val action = CoreDevanagariComposer.compose(
            precedingText = precedingText,
            toInsert = toInsert,
            preetiIkarReorder = preetiReorder,
            preetiFullMode = false,
        )
        return action.deleteCharsBeforeCursor to action.insertText
    }

    fun getActionsForLayout(
        precedingText: String,
        toInsert: String,
        charactersLayoutId: String,
    ): Pair<Int, String> {
        val fullPreeti = usesPreetiFullMode(charactersLayoutId)
        val preetiReorder = fullPreeti || (supportsPreetiIkarReorder(charactersLayoutId) && runCatching {
            val prefs by FlorisPreferenceStore
            prefs.localization.preetiIkarReorder.get()
        }.getOrDefault(false))
        val action = CoreDevanagariComposer.compose(
            precedingText = precedingText,
            toInsert = toInsert,
            preetiIkarReorder = preetiReorder,
            preetiFullMode = fullPreeti,
        )
        return action.deleteCharsBeforeCursor to action.insertText
    }
}

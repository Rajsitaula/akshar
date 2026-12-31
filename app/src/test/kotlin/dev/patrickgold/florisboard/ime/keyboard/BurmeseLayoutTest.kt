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

package dev.patrickgold.florisboard.ime.keyboard

import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.text.gestures.AksharSwipeTypingPolicy
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.lib.FlorisLocale
import dev.patrickgold.florisboard.lib.io.loadJsonAsset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BurmeseLayoutTest {
    private fun asset(path: String): String =
        listOf(File("src/main/assets/ime/keyboard/$path"), File("app/src/main/assets/ime/keyboard/$path"))
            .first { it.isFile }
            .readText()

    private fun layout(path: String): LayoutArrangement =
        loadJsonAsset<LayoutArrangement>(asset("org.florisboard.layouts/layouts/$path")).getOrThrow()

    private fun withPopups(key: TextKeyData): List<TextKeyData> =
        listOf(key) + listOfNotNull(key.popup?.main as? TextKeyData) +
            key.popup?.relevant.orEmpty().filterIsInstance<TextKeyData>()

    private val letterKeys: List<TextKeyData> = layout("characters/burmese.json").flatten().flatMap {
        val selector = it as CaseSelector
        listOf(selector.lower as TextKeyData, selector.upper as TextKeyData)
    }.flatMap(::withPopups)

    private val digitKeys: List<TextKeyData> =
        layout("numericRow/burmese.json").flatten().map { it as TextKeyData }

    @Test
    fun `rows fit a phone`() {
        assertEquals(listOf(11, 11, 8), layout("characters/burmese.json").map { it.size })
        assertEquals(listOf(10), layout("numericRow/burmese.json").map { it.size })
    }

    @Test
    fun `every Burmese letter and mark and punctuation sign can be typed exactly once`() {
        // U+1022, U+1028 and U+1033 to U+1035 belong to Shan and Mon, not Burmese.
        val burmese = (0x1000..0x1021) + (0x1023..0x1027) + (0x1029..0x1032) + (0x1036..0x103F) +
            (0x104A..0x104F) + 0x1052
        assertEquals(burmese.sorted(), letterKeys.map { it.code }.sorted())
    }

    @Test
    fun `digits run from one to zero with the ASCII digit on long press`() {
        assertEquals((0x1041..0x1049) + 0x1040, digitKeys.map { it.code })
        assertEquals("1234567890".map { it.code }, digitKeys.map { (it.popup?.main as TextKeyData).code })
    }

    @Test
    fun `a key commits the character it shows and never the dotted circle`() {
        for (key in letterKeys + digitKeys) {
            val character = String(Character.toChars(key.code))
            assertEquals(character, key.asString(isForDisplay = false))
            assertEquals(character, key.label.removePrefix("\u25CC"))
        }
    }

    @Test
    fun `the preset names a layout and digits and currency that are registered`() {
        fun json(path: String) = Json.parseToJsonElement(asset(path)).jsonObject
        val preset = json("org.florisboard.localization/extension.json").getValue("subtypePresets").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("languageTag").jsonPrimitive.content == "my-MM" }
        val preferred = preset.getValue("preferred").jsonObject
        val layouts = json("org.florisboard.layouts/extension.json").getValue("layouts").jsonObject
        for (type in listOf("characters", "numericRow")) {
            val id = preferred.getValue(type).jsonPrimitive.content.substringAfter(':')
            assertEquals(1, layouts.getValue(type).jsonArray.count {
                it.jsonObject.getValue("id").jsonPrimitive.content == id
            })
        }
        val currency = preset.getValue("currencySet").jsonPrimitive.content.substringAfter(':')
        assertTrue(json("org.florisboard.currencysets/extension.json").getValue("currencySets").jsonArray.any {
            it.jsonObject.getValue("id").jsonPrimitive.content == currency
        })
    }

    @Test
    fun `Burmese is typing only`() {
        assertFalse(AksharInputPolicy.hasWordSuggestions("my"))
        assertTrue(AksharInputPolicy.hasWordSuggestions("en"))
        assertTrue(AksharInputPolicy.hasWordSuggestions("ne"))
        assertTrue("burmese" in AksharSwipeTypingPolicy.SUPPRESSED_LAYOUT_IDS)
        assertFalse(FlorisLocale.from("my", "MM").supportsCapitalization)
    }
}

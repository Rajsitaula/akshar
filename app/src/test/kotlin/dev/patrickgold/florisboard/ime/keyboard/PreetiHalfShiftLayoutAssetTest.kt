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

import dev.patrickgold.florisboard.ime.core.AksharDefaultSubtypes
import dev.patrickgold.florisboard.ime.text.composing.DevanagariUnicodeComposer as AndroidDevanagariComposer
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.lib.io.loadJsonAsset
import org.akshar.linguistics.PreetiHalfShiftKeyMapper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Verifies the shipped Android JSON assets, popup mapping, subtype wiring, and composer mode flag
 * for `nepali_bakaman_preeti` (Preeti Half-Shift) vs `nepali_bakaman` (Traditional Bakaman).
 */
class PreetiHalfShiftLayoutAssetTest {

    private fun resolveAssetFile(relativePath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relativePath"),
            File("app/src/main/assets/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate asset file $relativePath from ${File(".").absolutePath}")
    }

    private fun loadArrangement(subdir: String, id: String): LayoutArrangement {
        val json = resolveAssetFile(
            "ime/keyboard/org.florisboard.layouts/layouts/$subdir/$id.json"
        ).readText(Charsets.UTF_8)
        return loadJsonAsset<LayoutArrangement>(json).getOrThrow()
    }

    private fun extractFaces(arrangement: LayoutArrangement): List<List<Pair<String, String>>> {
        return arrangement.map { row ->
            row.map { key ->
                when (key) {
                    is CaseSelector -> {
                        val lower = (key.lower as TextKeyData).label
                        val upper = (key.upper as TextKeyData).label
                        lower to upper
                    }
                    is TextKeyData -> key.label to key.label
                    else -> key.toString() to key.toString()
                }
            }
        }
    }

    @Test
    fun preetiHalfShiftDiffersFromBakamanOnBothUnshiftedAndShiftedLayers() {
        val bakaman = extractFaces(loadArrangement("characters", "nepali_bakaman"))
        val preeti = extractFaces(loadArrangement("characters", "nepali_bakaman_preeti"))

        assertEquals(bakaman.size, preeti.size)
        val bakamanUnshifted = bakaman.flatten().map { it.first }
        val preetiUnshifted = preeti.flatten().map { it.first }
        val bakamanShifted = bakaman.flatten().map { it.second }
        val preetiShifted = preeti.flatten().map { it.second }

        assertNotEquals(bakamanUnshifted, preetiUnshifted, "Unshifted faces must differ between Bakaman and Preeti Half-Shift")
        assertNotEquals(bakamanShifted, preetiShifted, "Shifted faces must differ between Bakaman and Preeti Half-Shift")

        val unshiftedDiffCount = bakamanUnshifted.zip(preetiUnshifted).count { (a, b) -> a != b }
        val shiftedDiffCount = bakamanShifted.zip(preetiShifted).count { (a, b) -> a != b }
        assertTrue(unshiftedDiffCount >= 5, "Expected distinct Preeti unshifted keys (द्द, द्ध, ण्, ष्, ...), got $unshiftedDiffCount")
        assertTrue(shiftedDiffCount >= 25, "Expected comprehensive Preeti shifted half-consonants & numerals, got $shiftedDiffCount")
    }

    @Test
    fun preetiHalfShiftVirtualLayoutContainsRequiredHalfConsonantsAndConjuncts() {
        val preeti = extractFaces(loadArrangement("characters", "nepali_bakaman_preeti"))
        val unshiftedLabels = preeti.flatten().map { it.first }.toSet()
        val shiftedLabels = preeti.flatten().map { it.second }.toSet()

        // All 19 direct Shift half-consonants visibly on shifted layer
        val requiredShiftHalfConsonants = listOf(
            "क्", "ख्", "ग्", "च्", "ज्", "ञ्", "त्", "थ्", "ध्",
            "न्", "प्", "ब्", "भ्", "म्", "ल्", "व्", "श्", "स्", "ह्",
        )
        for (hc in requiredShiftHalfConsonants) {
            assertTrue(hc in shiftedLabels, "Missing shifted half-consonant '$hc' in nepali_bakaman_preeti.json")
        }

        // Special half-consonants and conjuncts
        assertTrue("ण्" in unshiftedLabels, "Expected ण् on unshifted Row 0")
        assertTrue("ष्" in unshiftedLabels, "Expected ष् on unshifted Row 1")
        assertTrue("द्द" in unshiftedLabels, "Expected द्द on unshifted Row 0")
        assertTrue("द्ध" in unshiftedLabels, "Expected द्ध on unshifted Row 0")
        assertTrue("क्ष्" in shiftedLabels, "Expected क्ष् on shifted Row 1")
        assertTrue("त्त" in shiftedLabels, "Expected त्त on shifted Row 1")
        assertTrue("द्य" in shiftedLabels, "Expected द्य on shifted Row 3")
        assertTrue("र्" in shiftedLabels, "Expected post-base reph र् on shifted layer")
        assertTrue("्र" in shiftedLabels, "Expected paden ्र on shifted layer")

        // Shifted numerals १..० on Row 0 (positions 1..10)
        assertEquals(
            listOf("ञ्", "१", "२", "३", "४", "५", "६", "७", "८", "९", "०"),
            preeti[0].map { it.second },
        )

        // charactersMod bottom row shifts । to श्र and , to ?
        val modJson = resolveAssetFile(
            "ime/keyboard/org.florisboard.layouts/layouts/charactersMod/nepali_bakaman_preeti.json"
        ).readText(Charsets.UTF_8)
        assertTrue(modJson.contains("\"श्र\""), "Expected Shift+period -> श्र in charactersMod/nepali_bakaman_preeti.json")
        assertTrue(modJson.contains("\"?\""), "Expected Shift+comma -> ? in charactersMod/nepali_bakaman_preeti.json")
        assertFalse(modJson.contains(PreetiHalfShiftKeyMapper.HOOK_STRING))
    }

    @Test
    fun preetiPopupMappingIncludesAllSection6AltCodeConjunctsAndIsWiredToSubtype() {
        assertEquals(
            "ne-preeti",
            AksharDefaultSubtypes.PREETI_HALF_SHIFT.popupMapping.componentId,
        )
        assertEquals(
            "nepali_bakaman_preeti",
            AksharDefaultSubtypes.PREETI_HALF_SHIFT.layoutMap.characters.componentId,
        )
        assertEquals(
            "ne-bakaman",
            AksharDefaultSubtypes.TRADITIONAL_BAKAMAN.popupMapping.componentId,
        )

        val popupRaw = resolveAssetFile(
            "ime/keyboard/org.florisboard.localization/popupMappings/ne-preeti.json"
        ).readText(Charsets.UTF_8)

        val requiredPopupOutputs = listOf(
            "घ्", "फ्", "य्", "द्द", "द्ध", "द्व", "द्र", "क्र",
            "ट्ट", "ठ्ठ", "ड्ड", "ढ्ढ", "ह्य", "ह्र", "ङ", "ङ्क", "ङ्ग",
        )
        for (conjunct in requiredPopupOutputs) {
            assertTrue(
                popupRaw.contains("\"$conjunct\""),
                "Missing Section 6 conjunct '$conjunct' in ne-preeti.json popup mapping",
            )
        }
        assertFalse(popupRaw.contains("\u25CC"), "Popup mapping must never emit U+25CC")
        assertFalse(popupRaw.contains(PreetiHalfShiftKeyMapper.HOOK_STRING))
    }

    @Test
    fun composerEnablesPreetiFullModeOnlyForPreetiHalfShift() {
        assertTrue(AndroidDevanagariComposer.usesPreetiFullMode("nepali_bakaman_preeti"))
        assertFalse(AndroidDevanagariComposer.usesPreetiFullMode("nepali_bakaman"))
        assertFalse(AndroidDevanagariComposer.usesPreetiFullMode("nepali_romanized"))
        assertFalse(AndroidDevanagariComposer.usesPreetiFullMode("nepali_unicode_phonetic"))
        assertFalse(AndroidDevanagariComposer.usesPreetiFullMode("nepali_alphabet"))
        assertFalse(AndroidDevanagariComposer.usesPreetiFullMode("qwerty"))
    }
}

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

package dev.patrickgold.florisboard.ime.media

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Guards the Stickers relocation (Calendar / Utilities panel -> Emoji / Media panel) and the
 * bilingual strings used by the Emoji / Stickers tabs and the Smartbar Selection Actions bar.
 */
class MediaPanelResourcesTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull {
            File(it, "src/main/res/values/strings.xml").isFile &&
                File(it, "src/main/kotlin/dev/patrickgold/florisboard/ime/media/MediaInputLayout.kt").isFile
        } ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun parseStringResources(file: File): Map<String, String> {
        assertTrue(file.isFile, "Missing strings.xml at ${file.path}")
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val result = LinkedHashMap<String, String>(nodes.length)
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            val name = element.getAttribute("name").orEmpty()
            if (name.isNotBlank()) {
                result[name] = element.textContent.orEmpty()
            }
        }
        return result
    }

    private val requiredNames = listOf(
        "akshar__media__tab_emoji",
        "akshar__media__tab_stickers",
        "akshar__selection__a11y_bar",
        "akshar__selection__sticker",
        "akshar__selection__style",
        "akshar__smart_phrase__title",
        "akshar__selection__convert",
        "akshar__selection__back",
        "akshar__selection__dismiss",
        "akshar__selection__tap_to_replace",
        "akshar__selection__replace_a11y",
        "akshar__selection__send_sticker_a11y",
        "akshar__selection__style_unavailable",
        "akshar__selection__convert_preeti_to_unicode",
        "akshar__selection__convert_unicode_to_preeti",
        "akshar__selection__selection_changed",
        "akshar__stickers__privacy_blocked",
        "akshar__stickers__unsupported_app",
        "akshar__stickers__send_failed",
    )

    @Test
    fun `media tab and selection action strings exist in English and Nepali without em dashes`() {
        val appDir = resolveAppDir()
        val en = parseStringResources(File(appDir, "src/main/res/values/strings.xml"))
        val ne = parseStringResources(File(appDir, "src/main/res/values-ne/strings.xml"))
        for (name in requiredNames) {
            val enValue = assertNotNull(en[name], "Missing default string '$name'")
            val neValue = assertNotNull(ne[name], "Missing Nepali string '$name'")
            assertTrue(enValue.isNotBlank(), "Blank default string '$name'")
            assertTrue(neValue.isNotBlank(), "Blank Nepali string '$name'")
            assertFalse(enValue.contains('\u2014'), "Default string '$name' must not contain an em dash")
            assertFalse(neValue.contains('\u2014'), "Nepali string '$name' must not contain an em dash")
        }
        assertTrue(en.getValue("akshar__selection__replace_a11y").contains("{text}"))
        assertTrue(ne.getValue("akshar__selection__replace_a11y").contains("{text}"))
        assertTrue(en.getValue("akshar__selection__send_sticker_a11y").contains("{style}"))
        assertTrue(ne.getValue("akshar__selection__send_sticker_a11y").contains("{style}"))
    }

    @Test
    fun `stickers tab no longer lives in the Calendar utilities panel`() {
        val appDir = resolveAppDir()
        val en = parseStringResources(File(appDir, "src/main/res/values/strings.xml"))
        val ne = parseStringResources(File(appDir, "src/main/res/values-ne/strings.xml"))
        assertFalse("akshar__utilities__tab_stickers" in en, "Unused Utilities Stickers tab string must be removed")
        assertFalse("akshar__utilities__tab_stickers" in ne, "Unused Utilities Stickers tab string must be removed")
        assertFalse("akshar__selection__translate" in en, "Unused Selection Translate string must be removed")
        assertFalse("akshar__selection__translate" in ne, "Unused Selection Translate string must be removed")
        assertFalse("akshar__selection__translate_not_found" in en, "Unused Selection Translate hint must be removed")
        assertFalse("akshar__selection__translate_not_found" in ne, "Unused Selection Translate hint must be removed")

        val utilitiesSource = File(
            appDir,
            "src/main/kotlin/dev/patrickgold/florisboard/ime/utilities/NepaliUtilitiesPanel.kt",
        ).readText(Charsets.UTF_8)
        assertFalse(utilitiesSource.contains("NepaliUtilityTab.STICKERS"))
        assertFalse(utilitiesSource.contains("NepaliStickersSection("))
        for (tab in listOf("DATE(", "SNIPPETS(", "NUMERALS(", "PREETI(", "STYLISH(", "TRANSLATE(")) {
            assertTrue(utilitiesSource.contains(tab), "Utilities panel must keep the $tab tab")
        }

        val mediaSource = File(
            appDir,
            "src/main/kotlin/dev/patrickgold/florisboard/ime/media/MediaInputLayout.kt",
        ).readText(Charsets.UTF_8)
        assertTrue(mediaSource.contains("NepaliStickersPanel("), "Emoji / Media panel must host the Stickers tab")
    }
}

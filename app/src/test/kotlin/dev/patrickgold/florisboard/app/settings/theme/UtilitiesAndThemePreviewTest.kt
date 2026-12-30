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

package dev.patrickgold.florisboard.app.settings.theme

import dev.patrickgold.florisboard.app.ext.formatExtensionComponentDisplayName
import dev.patrickgold.florisboard.app.ext.formatExtensionDisplayId
import dev.patrickgold.florisboard.ime.theme.AKSHAR_CORE_THEMES_EXT_ID
import dev.patrickgold.florisboard.ime.theme.AKSHAR_MATERIAL_YOU_THEMES_EXT_ID
import dev.patrickgold.florisboard.ime.theme.migrateLegacyThemeId
import dev.patrickgold.florisboard.ime.utilities.formatDayOffsetBadge
import dev.patrickgold.florisboard.ime.utilities.snippetCategoryLabels
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.NepaliSnippets
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UtilitiesAndThemePreviewTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull { File(it, "src/main/assets/ime/theme").isDirectory }
            ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    @Test
    fun `formatDayOffsetBadge returns clear bilingual labels for today yesterday tomorrow and multi-day offsets`() {
        assertEquals("आज · Today", formatDayOffsetBadge(0))
        assertEquals("हिजो · Yesterday", formatDayOffsetBadge(-1))
        assertEquals("भोलि · Tomorrow", formatDayOffsetBadge(1))
        assertEquals("+३ दिन · +3d", formatDayOffsetBadge(3))
        assertEquals("-२ दिन · -2d", formatDayOffsetBadge(-2))
    }

    @Test
    fun `every NepaliSnippets category has non-blank Nepali and English labels and logical formal letter ordering`() {
        for (cat in NepaliSnippets.Category.entries) {
            val (neLabel, enLabel) = snippetCategoryLabels(cat)
            assertTrue(neLabel.isNotBlank(), "Missing Nepali label for $cat")
            assertTrue(enLabel.isNotBlank(), "Missing English label for $cat")
        }
        val formalTexts = NepaliSnippets.byCategory(NepaliSnippets.Category.FORMAL_LETTER).map { it.text }
        assertTrue(formalTexts.indexOf("मिति:") < formalTexts.indexOf("विषय:"))
        assertTrue(formalTexts.indexOf("विषय:") < formalTexts.indexOf("महोदय,"))
        assertTrue(formalTexts.indexOf("महोदय,") < formalTexts.indexOf("भवदीय"))
        assertTrue(formalTexts.indexOf("भवदीय") < formalTexts.indexOf("दस्तखत:"))
    }

    @Test
    fun `migrateLegacyThemeId upgrades saved Floris theme identifiers to Akshar identifiers cleanly`() {
        assertEquals(
            ExtensionComponentName(AKSHAR_CORE_THEMES_EXT_ID, "akshar_parchment_day"),
            migrateLegacyThemeId(ExtensionComponentName("org.florisboard.themes", "akshar_parchment_day")),
        )
        assertEquals(
            ExtensionComponentName(AKSHAR_CORE_THEMES_EXT_ID, "akshar_day"),
            migrateLegacyThemeId(ExtensionComponentName("org.florisboard.themes", "floris_day")),
        )
        assertEquals(
            ExtensionComponentName(AKSHAR_CORE_THEMES_EXT_ID, "akshar_pure_night_borderless"),
            migrateLegacyThemeId(ExtensionComponentName("org.florisboard.themes", "floris_pure_night_borderless")),
        )
        assertEquals(
            ExtensionComponentName(AKSHAR_MATERIAL_YOU_THEMES_EXT_ID, "akshar_night_my"),
            migrateLegacyThemeId(ExtensionComponentName("org.florisboard.themes.my", "floris_night_my")),
        )
        val thirdParty = ExtensionComponentName("com.example.themes", "ocean_blue")
        assertEquals(thirdParty, migrateLegacyThemeId(thirdParty))
    }

    @Test
    fun `formatExtensionDisplayId hides legacy core prefix in UI without breaking third-party IDs`() {
        assertEquals("org.projectakshar.layouts", formatExtensionDisplayId("org.florisboard.layouts"))
        assertEquals("org.projectakshar.themes", formatExtensionDisplayId("org.projectakshar.themes"))
        assertEquals("com.example.custom", formatExtensionDisplayId("com.example.custom"))
        assertEquals(
            "org.projectakshar.themes:akshar_day",
            formatExtensionComponentDisplayName("org.florisboard.themes", "akshar_day"),
        )
    }

    @Test
    fun `all bundled themes and localized app names carry Akshar branding with zero Floris leaks`() {
        val appDir = resolveAppDir()
        val themeDirs = listOf(
            File(appDir, "src/main/assets/ime/theme/org.projectakshar.themes"),
            File(appDir, "src/main/assets/ime/theme/org.projectakshar.themes.my"),
        )
        for (dir in themeDirs) {
            assertTrue(dir.isDirectory, "Missing Akshar theme directory: ${dir.path}")
            val manifest = Json.parseToJsonElement(File(dir, "extension.json").readText()).jsonObject
            val meta = manifest["meta"]!!.jsonObject
            val extId = meta["id"]!!.jsonPrimitive.content
            val title = meta["title"]!!.jsonPrimitive.content
            assertFalse(extId.contains("floris", ignoreCase = true), "Theme ext id still references Floris: $extId")
            assertFalse(title.contains("floris", ignoreCase = true), "Theme ext title still references Floris: $title")
            assertTrue(title.contains("Akshar"), "Theme ext title must include Akshar: $title")

            val themes = manifest["themes"]!!.jsonArray
            assertTrue(themes.isNotEmpty())
            for (el in themes) {
                val obj = el.jsonObject
                val id = obj["id"]!!.jsonPrimitive.content
                val label = obj["label"]!!.jsonPrimitive.content
                assertFalse(id.contains("floris", ignoreCase = true), "Theme id still references Floris: $id")
                assertFalse(label.contains("floris", ignoreCase = true), "Theme label still references Floris: $label")
                assertTrue(label.startsWith("Akshar"), "Built-in theme label must start with Akshar: $label")
                val sheet = File(dir, "stylesheets/$id.json")
                assertTrue(sheet.isFile, "Missing stylesheet for theme $id at ${sheet.path}")
            }
        }

        // Verify no localized strings.xml declares app_name as FlorisBoard.
        val resDir = File(appDir, "src/main/res")
        for (valuesDir in resDir.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty()) {
            val stringsFile = File(valuesDir, "strings.xml")
            if (!stringsFile.isFile) continue
            val content = stringsFile.readText()
            assertFalse(
                content.contains("<string name=\"app_name\">FlorisBoard</string>", ignoreCase = true),
                "Localized ${valuesDir.name}/strings.xml still brands app_name as FlorisBoard",
            )
        }
    }

    @Test
    fun `resolveFlexUriToAndroidAsset maps bundled flex URIs and rejects invalid or traversal paths`() {
        val resolved = resolveFlexUriToAndroidAsset(
            uri = "flex:/images/everest.png",
            assetBasePath = "ime/theme/org.projectakshar.themes",
        )
        assertTrue(resolved.isSuccess)
        assertEquals(
            "file:///android_asset/ime/theme/org.projectakshar.themes/images/everest.png",
            resolved.getOrThrow(),
        )

        val trimmedBase = resolveFlexUriToAndroidAsset(
            uri = "flex:/images/jhanda.png",
            assetBasePath = "/ime/theme/org.projectakshar.themes/",
        )
        assertEquals(
            "file:///android_asset/ime/theme/org.projectakshar.themes/images/jhanda.png",
            trimmedBase.getOrThrow(),
        )

        val invalidUris = listOf(
            "flex:/images/../../etc/passwd",
            "flex:/../secret.png",
            "flex:/images/%2e%2e/secret.png",
            "flex:/images//everest.png",
            "flex:/images/./everest.png",
            "flex:/images/sub/../everest.png",
            "flex:/images/everest.png?x=1",
            "flex:/",
            "https://example.com/everest.png",
            "flex://host/images/everest.png",
            "flex:/images\\everest.png",
        )
        for (badUri in invalidUris) {
            assertTrue(
                resolveFlexUriToAndroidAsset(badUri, "ime/theme/org.projectakshar.themes").isFailure,
                "Expected failure for URI: $badUri",
            )
        }
        assertTrue(resolveFlexUriToAndroidAsset("flex:/images/everest.png", "").isFailure)
    }

    @Test
    fun `resolveFlexUriInDirectory resolves existing contained files and rejects escapes`() {
        val tempRoot = Files.createTempDirectory("akshar-theme-asset-test-").toFile()
        try {
            val baseDir = File(tempRoot, "theme").apply { mkdirs() }
            val imageFile = File(baseDir, "images/everest.png").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3))
            }
            val outsideFile = File(tempRoot, "outside.png").apply {
                writeBytes(byteArrayOf(4, 5, 6))
            }

            val resolved = resolveFlexUriInDirectory("flex:/images/everest.png", baseDir)
            assertTrue(resolved.isSuccess)
            assertEquals(imageFile.canonicalPath, resolved.getOrThrow())

            assertTrue(resolveFlexUriInDirectory("flex:/images/missing.png", baseDir).isFailure)
            assertTrue(resolveFlexUriInDirectory("flex:/images", baseDir).isFailure)
            assertTrue(resolveFlexUriInDirectory("flex:/../${outsideFile.name}", baseDir).isFailure)
            assertTrue(resolveFlexUriInDirectory("flex:/", baseDir).isFailure)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}

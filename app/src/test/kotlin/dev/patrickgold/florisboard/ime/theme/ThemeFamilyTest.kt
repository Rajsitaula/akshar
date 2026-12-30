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

package dev.patrickgold.florisboard.ime.theme

import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeFamilyTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull {
            File(it, "src/main/assets/ime/theme/org.projectakshar.themes/extension.json").isFile
        } ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun parseStringResources(file: File): Map<String, String> {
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

    @Test
    fun `buildThemeFamilies pairs mutual day and night halves in day order and hides unpaired bundled themes`() {
        val bundledCore = ThemeExtensionDescriptor(
            extensionId = AKSHAR_CORE_THEMES_EXT_ID,
            isBundled = true,
            isDeletable = false,
            themes = listOf(
                ThemeComponentDescriptor(
                    id = "akshar_parchment_day",
                    label = "Akshar Parchment (Day)",
                    isNightTheme = false,
                    counterpart = "akshar_himalayan_night",
                    name = "Akshar",
                    nameNe = "अक्षर",
                ),
                ThemeComponentDescriptor(
                    id = "akshar_himalayan_night",
                    label = "Akshar Himalayan (Night)",
                    isNightTheme = true,
                    counterpart = "akshar_parchment_day",
                    name = "Akshar",
                    nameNe = "अक्षर",
                ),
                ThemeComponentDescriptor(
                    id = "akshar_everest_night",
                    label = "Akshar Everest (Night)",
                    isNightTheme = true,
                    counterpart = "akshar_everest_day",
                    name = "Everest",
                    nameNe = "सगरमाथा",
                ),
                ThemeComponentDescriptor(
                    id = "akshar_day_borderless",
                    label = "Akshar Day (Borderless)",
                    isNightTheme = false,
                ),
                ThemeComponentDescriptor(
                    id = "akshar_everest_day",
                    label = "Akshar Everest (Day)",
                    isNightTheme = false,
                    counterpart = "akshar_everest_night",
                    name = "Everest",
                    nameNe = "सगरमाथा",
                ),
                ThemeComponentDescriptor(
                    id = "akshar_pure_night",
                    label = "Akshar Pure Night",
                    isNightTheme = true,
                ),
            ),
        )
        val bundledMy = ThemeExtensionDescriptor(
            extensionId = AKSHAR_MATERIAL_YOU_THEMES_EXT_ID,
            isBundled = true,
            isDeletable = false,
            themes = listOf(
                ThemeComponentDescriptor(id = "akshar_day_my", label = "Akshar Day MY", isNightTheme = false),
                ThemeComponentDescriptor(id = "akshar_night_my", label = "Akshar Night MY", isNightTheme = true),
            ),
        )
        val userPhoto = ThemeExtensionDescriptor(
            extensionId = "local.themes.photo.p1234",
            isBundled = false,
            isDeletable = true,
            themes = listOf(
                ThemeComponentDescriptor(
                    id = "photo_day",
                    label = "Pokhara (Day)",
                    isNightTheme = false,
                    counterpart = "photo_night",
                    name = "Pokhara",
                ),
                ThemeComponentDescriptor(
                    id = "photo_night",
                    label = "Pokhara (Night)",
                    isNightTheme = true,
                    counterpart = "photo_day",
                    name = "Pokhara",
                ),
            ),
        )
        val userSingle = ThemeExtensionDescriptor(
            extensionId = "com.example.custom",
            isBundled = false,
            isDeletable = true,
            themes = listOf(
                ThemeComponentDescriptor(
                    id = "ocean",
                    label = "Ocean Blue",
                    isNightTheme = true,
                ),
            ),
        )

        // Pass user and MY extensions first to confirm bundled core still orders first.
        val families = buildThemeFamilies(listOf(userPhoto, bundledMy, userSingle, bundledCore))

        assertEquals(
            listOf(
                "$AKSHAR_CORE_THEMES_EXT_ID:akshar_parchment_day",
                "$AKSHAR_CORE_THEMES_EXT_ID:akshar_everest_day",
                "local.themes.photo.p1234:photo_day",
                "com.example.custom:ocean",
            ),
            families.map { it.id },
        )

        val akshar = families[0]
        assertEquals("Akshar", akshar.displayName(isNepali = false))
        assertEquals("अक्षर", akshar.displayName(isNepali = true))
        assertEquals(extCoreTheme("akshar_parchment_day"), akshar.dayId)
        assertEquals(extCoreTheme("akshar_himalayan_night"), akshar.nightId)
        assertEquals(akshar.dayId, akshar.activeComponentId(useNight = false))
        assertEquals(akshar.nightId, akshar.activeComponentId(useNight = true))
        assertTrue(akshar.isBundled)
        assertFalse(akshar.isDeletable)

        val ocean = families[3]
        assertEquals("Ocean Blue", ocean.displayName(isNepali = false))
        assertEquals("Ocean Blue", ocean.displayName(isNepali = true))
        assertEquals(ExtensionComponentName("com.example.custom", "ocean"), ocean.dayId)
        assertEquals(ExtensionComponentName("com.example.custom", "ocean"), ocean.nightId)
        assertFalse(ocean.isBundled)
        assertTrue(ocean.isDeletable)
    }

    @Test
    fun `buildThemeFamilies handles missing non-mutual self and same-mode counterparts and blank names`() {
        val malformedBundled = ThemeExtensionDescriptor(
            extensionId = AKSHAR_CORE_THEMES_EXT_ID,
            isBundled = true,
            isDeletable = false,
            themes = listOf(
                // Missing counterpart
                ThemeComponentDescriptor(
                    "missing_day",
                    "Missing",
                    isNightTheme = false,
                    counterpart = "does_not_exist",
                ),
                // Non-mutual counterpart
                ThemeComponentDescriptor(
                    "oneway_day",
                    "One Way Day",
                    isNightTheme = false,
                    counterpart = "oneway_night",
                ),
                ThemeComponentDescriptor("oneway_night", "One Way Night", isNightTheme = true, counterpart = null),
                // Self counterpart
                ThemeComponentDescriptor("self_day", "Self", isNightTheme = false, counterpart = "self_day"),
                // Two halves of the same mode (both day)
                ThemeComponentDescriptor("same_day_a", "Same A", isNightTheme = false, counterpart = "same_day_b"),
                ThemeComponentDescriptor("same_day_b", "Same B", isNightTheme = false, counterpart = "same_day_a"),
                // Two halves of the same mode (both night)
                ThemeComponentDescriptor("same_night_a", "Night A", isNightTheme = true, counterpart = "same_night_b"),
                ThemeComponentDescriptor("same_night_b", "Night B", isNightTheme = true, counterpart = "same_night_a"),
                // Valid pair with blank name and blank nameNe
                ThemeComponentDescriptor(
                    id = "fallback_day",
                    label = "Fallback Label",
                    isNightTheme = false,
                    counterpart = "fallback_night",
                    name = "   ",
                    nameNe = "  ",
                ),
                ThemeComponentDescriptor(
                    id = "fallback_night",
                    label = "Fallback Night",
                    isNightTheme = true,
                    counterpart = "fallback_day",
                    name = "",
                    nameNe = null,
                ),
            ),
        )

        val bundledFamilies = buildThemeFamilies(listOf(malformedBundled))
        assertEquals(1, bundledFamilies.size)
        assertEquals("Fallback Label", bundledFamilies.single().name)
        assertNull(bundledFamilies.single().nameNe)
        assertEquals("Fallback Label", bundledFamilies.single().displayName(isNepali = true))

        // Same broken counterparts inside a user extension must still show as single-component tiles.
        val userExt = malformedBundled.copy(
            extensionId = "com.user.imported",
            isBundled = false,
            isDeletable = true,
        )
        val userFamilies = buildThemeFamilies(listOf(userExt))
        assertEquals(9, userFamilies.size)
        val sameDayA = userFamilies.first { it.dayId.componentId == "same_day_a" }
        assertEquals(sameDayA.dayId, sameDayA.nightId)
    }

    @Test
    fun `findSelectedThemeFamily handles exact legacy single mixed and hidden selections`() {
        val families = listOf(
            ThemeFamily(
                id = "$AKSHAR_CORE_THEMES_EXT_ID:akshar_day",
                extensionId = AKSHAR_CORE_THEMES_EXT_ID,
                name = "Classic",
                nameNe = "क्लासिक",
                dayId = extCoreTheme("akshar_day"),
                nightId = extCoreTheme("akshar_night"),
                isBundled = true,
                isDeletable = false,
            ),
            ThemeFamily(
                id = "$AKSHAR_CORE_THEMES_EXT_ID:akshar_everest_day",
                extensionId = AKSHAR_CORE_THEMES_EXT_ID,
                name = "Everest",
                nameNe = "सगरमाथा",
                dayId = extCoreTheme("akshar_everest_day"),
                nightId = extCoreTheme("akshar_everest_night"),
                isBundled = true,
                isDeletable = false,
            ),
            ThemeFamily(
                id = "com.user:solo",
                extensionId = "com.user",
                name = "Solo",
                nameNe = null,
                dayId = ExtensionComponentName("com.user", "solo"),
                nightId = ExtensionComponentName("com.user", "solo"),
                isBundled = false,
                isDeletable = true,
            ),
        )

        // Exact match
        assertEquals(
            families[1],
            findSelectedThemeFamily(
                families,
                dayThemeId = extCoreTheme("akshar_everest_day"),
                nightThemeId = extCoreTheme("akshar_everest_night"),
            ),
        )
        // Legacy IDs migrated via migrateLegacyThemeId
        assertEquals(
            families[0],
            findSelectedThemeFamily(
                families,
                dayThemeId = ExtensionComponentName("org.florisboard.themes", "floris_day"),
                nightThemeId = ExtensionComponentName("org.florisboard.themes", "floris_night"),
            ),
        )
        // Single user theme
        assertEquals(
            families[2],
            findSelectedThemeFamily(
                families,
                dayThemeId = ExtensionComponentName("com.user", "solo"),
                nightThemeId = ExtensionComponentName("com.user", "solo"),
            ),
        )
        // Mixed pair -> none marked
        assertNull(
            findSelectedThemeFamily(
                families,
                dayThemeId = extCoreTheme("akshar_everest_day"),
                nightThemeId = extCoreTheme("akshar_night"),
            ),
        )
        // Hidden theme -> none marked
        assertNull(
            findSelectedThemeFamily(
                families,
                dayThemeId = extCoreTheme("akshar_day_borderless"),
                nightThemeId = extCoreTheme("akshar_night_borderless"),
            ),
        )
    }

    @Test
    fun `shouldFallbackToDefaultAfterDelete triggers when either active pref is deleted`() {
        val photoDay = ExtensionComponentName("local.themes.photo.p1", "photo_day")
        val photoNight = ExtensionComponentName("local.themes.photo.p1", "photo_night")
        val defaultDay = extCoreTheme("akshar_parchment_day")
        val defaultNight = extCoreTheme("akshar_himalayan_night")

        assertTrue(shouldFallbackToDefaultAfterDelete(photoDay, photoNight, setOf(photoDay, photoNight)))
        assertTrue(shouldFallbackToDefaultAfterDelete(photoDay, defaultNight, setOf(photoDay, photoNight)))
        assertTrue(shouldFallbackToDefaultAfterDelete(defaultDay, photoNight, setOf(photoDay, photoNight)))
        assertFalse(shouldFallbackToDefaultAfterDelete(defaultDay, defaultNight, setOf(photoDay, photoNight)))
        assertFalse(shouldFallbackToDefaultAfterDelete(photoDay, photoNight, emptySet()))
    }

    @Test
    fun `ThemeExtensionComponentImpl edit and build preserve counterpart name and nameNe`() {
        val original = ThemeExtensionComponentImpl(
            id = "akshar_everest_day",
            label = "Akshar Everest (Day)",
            authors = listOf("Akshar Contributors"),
            isNightTheme = false,
            stylesheetPath = "stylesheets/akshar_everest_day.json",
            counterpart = "akshar_everest_night",
            name = "Everest",
            nameNe = "सगरमाथा",
        )
        val roundTripped = original.edit().build()
        assertEquals(original, roundTripped)

        // Blank optional fields normalize to null on build.
        val editor = original.edit().apply {
            counterpart = "   "
            name = ""
            nameNe = " "
        }
        val cleared = editor.build()
        assertNull(cleared.counterpart)
        assertNull(cleared.name)
        assertNull(cleared.nameNe)

        // JSON deserialization handles both legacy components (omitting new fields) and paired components.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        val legacy = json.decodeFromString(
            ThemeExtensionComponentImpl.serializer(),
            """{"id":"old_day","label":"Old Day","authors":["Author"],"isNight":false}""",
        )
        assertNull(legacy.counterpart)
        assertNull(legacy.name)
        assertNull(legacy.nameNe)

        val paired = json.decodeFromString(
            ThemeExtensionComponentImpl.serializer(),
            """
            {
              "id": "akshar_everest_day",
              "label": "Akshar Everest (Day)",
              "authors": ["Akshar Contributors"],
              "isNight": false,
              "counterpart": "akshar_everest_night",
              "name": "Everest",
              "nameNe": "सगरमाथा"
            }
            """.trimIndent(),
        )
        assertEquals("akshar_everest_night", paired.counterpart)
        assertEquals("Everest", paired.name)
        assertEquals("सगरमाथा", paired.nameNe)

        val encoded = json.encodeToString(ThemeExtensionComponentImpl.serializer(), paired)
        assertTrue(encoded.contains("\"counterpart\":\"akshar_everest_night\""))
        assertTrue(encoded.contains("\"name\":\"Everest\""))
        assertTrue(encoded.contains("\"nameNe\":\"सगरमाथा\""))
    }

    @Test
    fun `bundled org projectakshar themes manifest counterpart pairs are mutual when present`() {
        val appDir = resolveAppDir()
        val manifestFile = File(appDir, "src/main/assets/ime/theme/org.projectakshar.themes/extension.json")
        assertTrue(manifestFile.isFile, "Missing bundled extension.json at ${manifestFile.path}")

        val root = Json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8)).jsonObject
        val themesArray = root["themes"]!!.jsonArray
        assertTrue(themesArray.isNotEmpty())

        val components = themesArray.map { el ->
            val obj = el.jsonObject
            ThemeComponentDescriptor(
                id = obj["id"]!!.jsonPrimitive.content,
                label = obj["label"]!!.jsonPrimitive.content,
                isNightTheme = obj["isNight"]?.jsonPrimitive?.boolean ?: true,
                counterpart = obj["counterpart"]?.jsonPrimitive?.content,
                name = obj["name"]?.jsonPrimitive?.content,
                nameNe = obj["nameNe"]?.jsonPrimitive?.content,
            )
        }

        val withCounterpart = components.filter { !it.counterpart.isNullOrBlank() }
        if (withCounterpart.isEmpty()) {
            // Manifest has not been populated with counterpart fields yet; skip pair verification.
            return
        }

        val byId = components.associateBy { it.id }
        for (comp in withCounterpart) {
            val counterId = comp.counterpart!!.trim()
            val other = assertNotNull(byId[counterId], "Theme '${comp.id}' references missing counterpart '$counterId'")
            assertEquals(
                comp.id,
                other.counterpart?.trim(),
                "Counterpart link between '${comp.id}' and '$counterId' must be mutual",
            )
            assertTrue(
                comp.isNightTheme != other.isNightTheme,
                "Counterpart pair '${comp.id}' / '$counterId' must have opposite day/night modes",
            )
        }

        val families = buildThemeFamilies(
            listOf(
                ThemeExtensionDescriptor(
                    extensionId = AKSHAR_CORE_THEMES_EXT_ID,
                    isBundled = true,
                    isDeletable = false,
                    themes = components,
                )
            )
        )
        assertEquals(withCounterpart.size / 2, families.size)
    }

    @Test
    fun `new theme strings exist in English and Nepali resources without em dashes`() {
        val appDir = resolveAppDir()
        val enStrings = parseStringResources(File(appDir, "src/main/res/values/strings.xml"))
        val neStrings = parseStringResources(File(appDir, "src/main/res/values-ne/strings.xml"))

        assertEquals("Themes", enStrings["settings__theme__title"])
        assertEquals("Your photo", enStrings["akshar__theme__your_photo"])
        assertEquals("Dim", enStrings["akshar__theme__dim"])
        assertEquals("Day and night", enStrings["akshar__theme__day_night_title"])

        val requiredNames = listOf(
            "settings__theme__title",
            "akshar__theme__your_photo",
            "akshar__theme__dim",
            "akshar__theme__day_night_title",
            "akshar__theme__photo_name_label",
            "akshar__theme__photo_default_name",
            "akshar__theme__photo_hint",
            "akshar__theme__photo_error_unreadable",
            "akshar__theme__photo_error_too_large",
            "akshar__theme__photo_error_save_failed",
            "akshar__theme__rename",
            "akshar__theme__options_cd",
            "akshar__theme__rename_failed",
            "akshar__theme__delete_failed",
            "akshar__tour__themes__title",
            "akshar__tour__themes__body",
            "akshar__home__theme__summary",
        )
        for (name in requiredNames) {
            val en = assertNotNull(enStrings[name], "Missing default string '$name'")
            val ne = assertNotNull(neStrings[name], "Missing Nepali string '$name'")
            assertTrue(en.isNotBlank(), "Blank default string '$name'")
            assertTrue(ne.isNotBlank(), "Blank Nepali string '$name'")
            assertFalse(en.contains('\u2014'), "Default string '$name' must not contain an em dash")
            assertFalse(ne.contains('\u2014'), "Nepali string '$name' must not contain an em dash")
        }
    }
}

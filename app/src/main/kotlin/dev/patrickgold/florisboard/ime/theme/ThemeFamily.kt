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

/**
 * Single theme tile shown in the Themes grid, pairing a day component and a night component.
 *
 * For single-component user themes without a mutual counterpart, [dayId] and [nightId] both
 * reference the same component.
 */
data class ThemeFamily(
    val id: String,
    val extensionId: String,
    val name: String,
    val nameNe: String?,
    val dayId: ExtensionComponentName,
    val nightId: ExtensionComponentName,
    val isBundled: Boolean = false,
    val isDeletable: Boolean = false,
) {
    /**
     * Returns the Nepali tile name when [isNepali] is true and [nameNe] is non-blank,
     * falling back to [name].
     */
    fun displayName(isNepali: Boolean): String {
        return if (isNepali && !nameNe.isNullOrBlank()) nameNe else name
    }

    /**
     * Returns whichever half of this family should be previewed for [useNight].
     */
    fun activeComponentId(useNight: Boolean): ExtensionComponentName {
        return if (useNight) nightId else dayId
    }
}

/**
 * Pure descriptor for a theme component used by [buildThemeFamilies].
 */
data class ThemeComponentDescriptor(
    val id: String,
    val label: String,
    val isNightTheme: Boolean,
    val counterpart: String? = null,
    val name: String? = null,
    val nameNe: String? = null,
)

/**
 * Pure descriptor for a theme extension used by [buildThemeFamilies].
 */
data class ThemeExtensionDescriptor(
    val extensionId: String,
    val isBundled: Boolean,
    val isDeletable: Boolean,
    val themes: List<ThemeComponentDescriptor>,
)

/**
 * Returns true if [extensionId] belongs to Akshar's built-in theme packages.
 */
fun isBundledThemeExtensionId(extensionId: String): Boolean {
    return extensionId == AKSHAR_CORE_THEMES_EXT_ID ||
        extensionId == AKSHAR_MATERIAL_YOU_THEMES_EXT_ID
}

/**
 * Converts indexed [ThemeExtension]s into the ordered list of [ThemeFamily] tiles.
 */
fun buildThemeFamiliesFromExtensions(extensions: List<ThemeExtension>): List<ThemeFamily> {
    val descriptors = extensions.map { ext ->
        val sourceRef = ext.sourceRef
        val isBundled = when {
            sourceRef != null -> sourceRef.isAssets
            else -> isBundledThemeExtensionId(ext.meta.id)
        }
        val isDeletable = sourceRef?.isInternal == true
        ThemeExtensionDescriptor(
            extensionId = ext.meta.id,
            isBundled = isBundled,
            isDeletable = isDeletable,
            themes = ext.themes.map { component ->
                ThemeComponentDescriptor(
                    id = component.id,
                    label = component.label,
                    isNightTheme = component.isNightTheme,
                    counterpart = component.counterpart,
                    name = component.name,
                    nameNe = component.nameNe,
                )
            },
        )
    }
    return buildThemeFamilies(descriptors)
}

/**
 * Turns [extensions] into ordered [ThemeFamily] tiles:
 * - Bundled extensions come first (with [AKSHAR_CORE_THEMES_EXT_ID] first), then user extensions.
 * - Within an extension, mutually paired day/night components emit one tile at the day component's
 *   manifest position.
 * - A counterpart pair is valid only when both halves exist in the same extension, have opposite
 *   day/night modes, are distinct IDs, and point to each other.
 * - Unpaired components (including missing/non-mutual/same-mode counterparts) are hidden when
 *   bundled, and shown as single-component tiles (both day and night set to that component) for
 *   user extensions.
 * - Blank or missing `name` falls back to `label` (and then `id`).
 */
fun buildThemeFamilies(extensions: List<ThemeExtensionDescriptor>): List<ThemeFamily> {
    val bundled = extensions.filter { it.isBundled }.sortedBy { ext ->
        if (ext.extensionId == AKSHAR_CORE_THEMES_EXT_ID) 0 else 1
    }
    val user = extensions.filter { !it.isBundled }

    val result = mutableListOf<ThemeFamily>()
    val emittedFamilyIds = hashSetOf<String>()

    for (ext in bundled + user) {
        val byId = LinkedHashMap<String, ThemeComponentDescriptor>(ext.themes.size)
        for (component in ext.themes) {
            if (component.id.isNotBlank()) {
                byId.putIfAbsent(component.id, component)
            }
        }

        // Precompute valid mutual day <-> night pairs in this extension.
        val validNightForDay = HashMap<String, ThemeComponentDescriptor>()
        val pairedNightIds = HashSet<String>()
        for (component in byId.values) {
            if (component.isNightTheme) continue
            val counterpartId = component.counterpart?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (counterpartId == component.id) continue
            val night = byId[counterpartId] ?: continue
            if (!night.isNightTheme) continue
            if (night.counterpart?.trim() != component.id) continue
            if (pairedNightIds.add(night.id)) {
                validNightForDay[component.id] = night
            }
        }

        val seenComponentIds = HashSet<String>()
        for (component in ext.themes) {
            if (component.id.isBlank() || !seenComponentIds.add(component.id)) continue
            if (component.id in pairedNightIds) continue

            val pairedNight = validNightForDay[component.id]
            if (pairedNight != null) {
                val familyId = "${ext.extensionId}:${component.id}"
                if (emittedFamilyIds.add(familyId)) {
                    result.add(
                        ThemeFamily(
                            id = familyId,
                            extensionId = ext.extensionId,
                            name = firstNonBlank(
                                component.name,
                                pairedNight.name,
                                component.label,
                                pairedNight.label,
                                component.id,
                            ),
                            nameNe = firstNonBlankOrNull(component.nameNe, pairedNight.nameNe),
                            dayId = ExtensionComponentName(ext.extensionId, component.id),
                            nightId = ExtensionComponentName(ext.extensionId, pairedNight.id),
                            isBundled = ext.isBundled,
                            isDeletable = ext.isDeletable,
                        )
                    )
                }
            } else if (!ext.isBundled) {
                val familyId = "${ext.extensionId}:${component.id}"
                if (emittedFamilyIds.add(familyId)) {
                    val compName = ExtensionComponentName(ext.extensionId, component.id)
                    result.add(
                        ThemeFamily(
                            id = familyId,
                            extensionId = ext.extensionId,
                            name = firstNonBlank(component.name, component.label, component.id),
                            nameNe = firstNonBlankOrNull(component.nameNe),
                            dayId = compName,
                            nightId = compName,
                            isBundled = false,
                            isDeletable = ext.isDeletable,
                        )
                    )
                }
            }
        }
    }

    return result
}

/**
 * Returns the [ThemeFamily] selected by [dayThemeId] and [nightThemeId] after normalizing legacy
 * identifiers via [migrateLegacyThemeId], or `null` when the preferences form a mixed pair or
 * refer to a hidden/missing theme.
 */
fun findSelectedThemeFamily(
    families: List<ThemeFamily>,
    dayThemeId: ExtensionComponentName,
    nightThemeId: ExtensionComponentName,
): ThemeFamily? {
    val resolvedDay = migrateLegacyThemeId(dayThemeId)
    val resolvedNight = migrateLegacyThemeId(nightThemeId)
    return families.firstOrNull { family ->
        family.dayId == resolvedDay && family.nightId == resolvedNight
    }
}

/**
 * Returns true when deleting components in [deletedIds] affects either active theme preference,
 * meaning the app should fall back to the default day/night pair.
 */
fun shouldFallbackToDefaultAfterDelete(
    dayThemeId: ExtensionComponentName,
    nightThemeId: ExtensionComponentName,
    deletedIds: Set<ExtensionComponentName>,
): Boolean {
    if (deletedIds.isEmpty()) return false
    val resolvedDay = migrateLegacyThemeId(dayThemeId)
    val resolvedNight = migrateLegacyThemeId(nightThemeId)
    return resolvedDay in deletedIds || resolvedNight in deletedIds
}

private fun firstNonBlank(vararg values: String?): String {
    for (value in values) {
        val trimmed = value?.trim()
        if (!trimmed.isNullOrEmpty()) return trimmed
    }
    return ""
}

private fun firstNonBlankOrNull(vararg values: String?): String? {
    for (value in values) {
        val trimmed = value?.trim()
        if (!trimmed.isNullOrEmpty()) return trimmed
    }
    return null
}

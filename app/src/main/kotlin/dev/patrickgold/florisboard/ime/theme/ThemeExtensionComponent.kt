/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

import dev.patrickgold.florisboard.lib.ext.ExtensionComponent
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.snygg.SnyggStylesheetEditor

const val AKSHAR_CORE_THEMES_EXT_ID = "org.projectakshar.themes"
const val AKSHAR_MATERIAL_YOU_THEMES_EXT_ID = "org.projectakshar.themes.my"

@Suppress("NOTHING_TO_INLINE")
inline fun extCoreTheme(id: String) = ExtensionComponentName(
    extensionId = AKSHAR_CORE_THEMES_EXT_ID,
    componentId = id,
)

/**
 * Maps legacy built-in theme identifiers (`org.florisboard.themes*` / `floris_*`) from earlier
 * alpha builds or backups to their current Akshar identifiers so upgrades preserve user selections.
 */
fun migrateLegacyThemeId(id: ExtensionComponentName): ExtensionComponentName {
    val newExtensionId = when (id.extensionId) {
        "org.florisboard.themes" -> AKSHAR_CORE_THEMES_EXT_ID
        "org.florisboard.themes.my" -> AKSHAR_MATERIAL_YOU_THEMES_EXT_ID
        else -> return id
    }
    val newComponentId = if (id.componentId.startsWith("floris_")) {
        "akshar_" + id.componentId.removePrefix("floris_")
    } else {
        id.componentId
    }
    return ExtensionComponentName(newExtensionId, newComponentId)
}

@Suppress("NOTHING_TO_INLINE")
inline fun extPreviewTheme(id: String) = ExtensionComponentName(
    extensionId = "local.themes.preview",
    componentId = id,
)

interface ThemeExtensionComponent : ExtensionComponent {
    companion object {
        fun defaultStylesheetPath(id: String): String {
            return "stylesheets/$id.json"
        }
    }

    override val id: String
    override val label: String
    override val authors: List<String>
    val isNightTheme: Boolean
    val materialYouFlags: MaterialYouFlags
    val stylesheetPath: String?
    val counterpart: String? get() = null
    val name: String? get() = null
    val nameNe: String? get() = null

    fun stylesheetPath(): String = stylesheetPath.takeUnless { it.isNullOrBlank() } ?: defaultStylesheetPath(id)
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ThemeExtensionComponentImpl(
    override val id: String,
    override val label: String,
    override val authors: List<String>,
    @SerialName("isNight")
    override val isNightTheme: Boolean = true,
    @EncodeDefault
    override val materialYouFlags: MaterialYouFlags = MaterialYouFlags(),
    @SerialName("stylesheet")
    override val stylesheetPath: String? = null,
    @SerialName("counterpart")
    override val counterpart: String? = null,
    @SerialName("name")
    override val name: String? = null,
    @SerialName("nameNe")
    override val nameNe: String? = null,
) : ThemeExtensionComponent {

    fun edit() = ThemeExtensionComponentEditor(
        id = id,
        label = label,
        authors = authors,
        isNightTheme = isNightTheme,
        materialYouFlags = materialYouFlags,
        stylesheetPath = stylesheetPath ?: "",
        counterpart = counterpart,
        name = name,
        nameNe = nameNe,
    )
}

class ThemeExtensionComponentEditor(
    override var id: String = "",
    override var label: String = "",
    override var authors: List<String> = emptyList(),
    override var isNightTheme: Boolean = true,
    override var materialYouFlags: MaterialYouFlags = MaterialYouFlags(),
    override var stylesheetPath: String = "",
    override var counterpart: String? = null,
    override var name: String? = null,
    override var nameNe: String? = null,
) : ThemeExtensionComponent {

    var stylesheetPathOnLoad: String? = null
    var stylesheetEditor: SnyggStylesheetEditor? = null

    fun build(): ThemeExtensionComponentImpl {
        val component = ThemeExtensionComponentImpl(
            id = id.trim(),
            label = label.trim(),
            authors = authors.filterNot { it.isBlank() },
            isNightTheme = isNightTheme,
            materialYouFlags = materialYouFlags,
            stylesheetPath = stylesheetPath.takeUnless { it.isBlank() },
            counterpart = counterpart?.trim()?.takeUnless { it.isBlank() },
            name = name?.trim()?.takeUnless { it.isBlank() },
            nameNe = nameNe?.trim()?.takeUnless { it.isBlank() },
        )
        check(id.isNotBlank()) { "Theme component ID cannot be blank" }
        check(label.isNotBlank()) { "Theme component label cannot be blank" }
        check(authors.isNotEmpty()) { "Theme component authors must contain at least one non-blank author field" }
        return component
    }
}

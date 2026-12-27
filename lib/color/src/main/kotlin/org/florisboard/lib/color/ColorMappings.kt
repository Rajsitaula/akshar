/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

package org.florisboard.lib.color

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.materialkolor.Contrast
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.scheme.DynamicScheme
import org.florisboard.lib.android.AndroidVersion

/** Akshar official brand seed colors (Rhododendron Crimson, Himalayan Indigo, Marigold Gold). */
val AKSHAR_CRIMSON = Color(0xFFC8102E)
val AKSHAR_INDIGO = Color(0xFF1B2A4A)
val AKSHAR_GOLD = Color(0xFFE0A458)
val AKSHAR_PARCHMENT = Color(0xFFFAF6F0)
val AKSHAR_NIGHT = Color(0xFF121B2E)

/** Legacy FlorisBoard green kept only for source compatibility with older callers. */
@Deprecated("Use AKSHAR_CRIMSON for Akshar brand defaults", ReplaceWith("AKSHAR_CRIMSON"))
val DEFAULT_GREEN = Color(0xFF4CAF50)

object ColorMappings {

    val colors = listOf(
        AKSHAR_CRIMSON, // Akshar Rhododendron Crimson (brand primary)
        AKSHAR_INDIGO, // Akshar Himalayan Deep Indigo
        AKSHAR_GOLD, // Akshar Marigold Gold
        Color(0xFF1F5FA8), // Everest Blue
        Color(0xFF9C2A1F), // Dhaka Topi Vermilion
        Color(0xFF006D5B), // Terai Emerald Teal
        Color(0xFF673AB7), // Deep Purple
        Color(0xFF3F51B5), // Indigo
        Color(0xFF2196F3), // Blue
        Color(0xFF009688), // Teal
        Color(0xFF4CAF50), // Green
        Color(0xFF8BC34A), // Light Green
        Color(0xFFE91E63), // Pink
        Color(0xFF9C27B0), // Purple
        Color(0xFFFFC107), // Amber
        Color(0xFFFF9800), // Orange
        Color(0xFF795548), // Warm Brown
        Color(0xFF607D8B), // Slate Blue Grey
        Color(0xFF9E9E9E), // Neutral Grey
    ).toTypedArray()
}

@Composable
@RequiresApi(Build.VERSION_CODES.S)
fun getSystemAccent(): Color {
    val context = LocalContext.current
    val resources = LocalResources.current

    return Color(resources.getColor(android.R.color.system_accent1_500, context.theme))
}

@Composable
fun systemAccentOrDefault(default: Color): Color {
    return when {
        default.isUnspecified && AndroidVersion.ATLEAST_API31_S -> {
            getSystemAccent()
        }
        default.isUnspecified -> {
            AKSHAR_CRIMSON
        }
        else -> {
            default
        }
    }
}

/**
 * Generates an Akshar Material 3 Expressive [ColorScheme] using [ColorSpec.SpecVersion.SPEC_2025]
 * and [PaletteStyle.Expressive]. When [useAksharBrandHarmony] is enabled (used when Akshar's
 * brand seed is active rather than a user-picked accent), anchors the secondary, tertiary, and
 * neutral surfaces to Akshar's Parchment / Himalayan Night brand harmony while preserving full
 * Material 3 Expressive tonal hierarchy and WCAG AA+ contrast.
 */
fun expressiveDynamicColorScheme(
    primary: Color,
    isDark: Boolean,
    isAmoled: Boolean = false,
    useAksharBrandHarmony: Boolean = (primary == AKSHAR_CRIMSON),
    secondary: Color? = if (useAksharBrandHarmony) AKSHAR_INDIGO else null,
    tertiary: Color? = if (useAksharBrandHarmony) AKSHAR_GOLD else null,
    neutral: Color? = if (useAksharBrandHarmony) (if (isDark) AKSHAR_NIGHT else AKSHAR_PARCHMENT) else null,
    neutralVariant: Color? = if (useAksharBrandHarmony) AKSHAR_INDIGO else null,
    error: Color? = null,
    style: PaletteStyle = PaletteStyle.Expressive,
    contrastLevel: Double = Contrast.Default.value,
    specVersion: ColorSpec.SpecVersion = ColorSpec.SpecVersion.SPEC_2025,
    platform: DynamicScheme.Platform = DynamicScheme.Platform.Default,
    modifyColorScheme: ((ColorScheme) -> ColorScheme)? = null,
): ColorScheme =
    dynamicColorScheme(
        seedColor = primary,
        isDark = isDark,
        isAmoled = isAmoled,
        primary = primary,
        secondary = secondary,
        tertiary = tertiary,
        neutral = neutral,
        neutralVariant = neutralVariant,
        error = error,
        style = style,
        contrastLevel = contrastLevel,
        specVersion = specVersion,
        platform = platform,
        modifyColorScheme = modifyColorScheme,
    )

/**
 * Legacy Neutral dynamic color scheme helper kept for custom themes that explicitly request
 * [PaletteStyle.Neutral]. New Akshar surfaces should use [expressiveDynamicColorScheme].
 */
fun neutralDynamicColorScheme(
    primary: Color,
    isDark: Boolean,
    isAmoled: Boolean = false,
    secondary: Color? = null,
    tertiary: Color? = null,
    neutral: Color? = null,
    neutralVariant: Color? = null,
    error: Color? = null,
    style: PaletteStyle = PaletteStyle.Neutral,
    contrastLevel: Double = Contrast.Default.value,
    specVersion: ColorSpec.SpecVersion = ColorSpec.SpecVersion.Default,
    platform: DynamicScheme.Platform = DynamicScheme.Platform.Default,
    modifyColorScheme: ((ColorScheme) -> ColorScheme)? = null,
): ColorScheme =
    dynamicColorScheme(
        seedColor = primary,
        isDark = isDark,
        isAmoled = isAmoled,
        primary = primary,
        secondary = secondary,
        tertiary = tertiary,
        neutral = neutral,
        neutralVariant = neutralVariant,
        error = error,
        style = style,
        contrastLevel = contrastLevel,
        specVersion = specVersion,
        platform = platform,
        modifyColorScheme = modifyColorScheme,
    )

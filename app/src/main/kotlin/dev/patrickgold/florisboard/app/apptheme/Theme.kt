/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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

package dev.patrickgold.florisboard.app.apptheme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.patrickgold.florisboard.app.AppTheme
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.jetpref.datastore.model.collectAsState
import org.florisboard.lib.color.AKSHAR_CRIMSON
import org.florisboard.lib.color.expressiveDynamicColorScheme
import org.florisboard.lib.color.systemAccentOrDefault
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.rememberAksharMotionScheme
import org.florisboard.lib.compose.rememberReducedMotionEnabled

/**
 * Pure Material 3 Expressive color scheme resolver used by [FlorisAppTheme] and visual tests.
 * Uses [com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2025] and
 * [com.materialkolor.PaletteStyle.Expressive] anchored to Akshar's brand harmony when the default
 * Akshar Crimson seed is active, or dynamically derived from wallpaper/custom user accent color.
 */
fun resolveAksharAppColorScheme(
    theme: AppTheme,
    seedColor: Color = AKSHAR_CRIMSON,
    systemDark: Boolean = false,
    useBrandHarmony: Boolean = (seedColor == AKSHAR_CRIMSON),
): ColorScheme {
    val isDark = when (theme) {
        AppTheme.AUTO, AppTheme.AUTO_AMOLED -> systemDark
        AppTheme.DARK, AppTheme.AMOLED_DARK -> true
        AppTheme.LIGHT -> false
    }
    val isAmoled = theme == AppTheme.AMOLED_DARK || (theme == AppTheme.AUTO_AMOLED && systemDark)
    return expressiveDynamicColorScheme(
        primary = seedColor,
        isDark = isDark,
        isAmoled = isAmoled,
        useAksharBrandHarmony = useBrandHarmony,
    )
}

@Composable
fun getColorScheme(
    theme: AppTheme,
): ColorScheme {
    val prefs by FlorisPreferenceStore
    val accentColor by prefs.other.accentColor.collectAsState()

    val seedColor = systemAccentOrDefault(accentColor)
    val useBrandHarmony = accentColor.isUnspecified && seedColor == AKSHAR_CRIMSON
    val systemDark = isSystemInDarkTheme()

    return remember(theme, seedColor, systemDark, useBrandHarmony) {
        resolveAksharAppColorScheme(
            theme = theme,
            seedColor = seedColor,
            systemDark = systemDark,
            useBrandHarmony = useBrandHarmony,
        )
    }
}

fun ColorScheme.amoled(): ColorScheme {
    return this.copy(background = Color.Black, surface = Color.Black)
}

@Composable
fun FlorisAppTheme(
    theme: AppTheme,
    content: @Composable () -> Unit,
) {
    val colors = getColorScheme(theme = theme)
    val reducedMotion = rememberReducedMotionEnabled()
    val motionScheme = rememberAksharMotionScheme(reducedMotion)

    val darkTheme =
        theme == AppTheme.DARK
            || theme == AppTheme.AMOLED_DARK
            || (theme == AppTheme.AUTO && isSystemInDarkTheme())
            || (theme == AppTheme.AUTO_AMOLED && isSystemInDarkTheme())

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = motionScheme,
            shapes = Shapes,
            typography = Typography,
            content = content,
        )
    }
}

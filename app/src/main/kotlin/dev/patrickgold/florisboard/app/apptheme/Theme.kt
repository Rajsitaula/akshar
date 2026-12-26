/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.patrickgold.florisboard.app.AppTheme
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.jetpref.datastore.model.collectAsState
import org.florisboard.lib.color.neutralDynamicColorScheme
import org.florisboard.lib.color.systemAccentOrDefault
import org.florisboard.lib.compose.AksharReducedMotionScheme
import org.florisboard.lib.compose.rememberReducedMotionEnabled


@Composable
fun getColorScheme(
    theme: AppTheme,
): ColorScheme {
    val prefs by FlorisPreferenceStore
    val accentColor by prefs.other.accentColor.collectAsState()

    val seedColor = systemAccentOrDefault(accentColor)
    val systemDark = isSystemInDarkTheme()

    return remember(theme, seedColor, systemDark) {
        when (theme) {
            AppTheme.AUTO, AppTheme.AUTO_AMOLED -> {
                neutralDynamicColorScheme(
                    primary = seedColor,
                    isDark = systemDark,
                    isAmoled = theme == AppTheme.AUTO_AMOLED,
                )
            }

            AppTheme.DARK, AppTheme.LIGHT -> {
                neutralDynamicColorScheme(primary = seedColor, isDark = theme == AppTheme.DARK)
            }

            AppTheme.AMOLED_DARK -> {
                neutralDynamicColorScheme(primary = seedColor, isDark = true, isAmoled = true)
            }
        }
    }
}

fun ColorScheme.amoled(): ColorScheme {
    return this.copy(background = Color.Black, surface = Color.Black)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlorisAppTheme(
    theme: AppTheme,
    content: @Composable () -> Unit,
) {
    val colors = getColorScheme(theme = theme)
    val reducedMotion = rememberReducedMotionEnabled()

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

    if (reducedMotion) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = AksharReducedMotionScheme,
            shapes = Shapes,
            typography = Typography,
            content = content,
        )
    } else {
        MaterialExpressiveTheme(
            colorScheme = colors,
            shapes = Shapes,
            typography = Typography,
            content = content,
        )
    }
}

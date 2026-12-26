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

package dev.patrickgold.florisboard.ime.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.apptheme.Shapes
import dev.patrickgold.florisboard.app.apptheme.Typography
import dev.patrickgold.florisboard.ime.window.LocalWindowController
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.themeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import org.florisboard.lib.color.neutralDynamicColorScheme
import org.florisboard.lib.color.systemAccentOrDefault
import org.florisboard.lib.compose.AksharReducedMotionScheme
import org.florisboard.lib.compose.rememberReducedMotionEnabled
import org.florisboard.lib.snygg.ui.ProvideSnyggTheme
import org.florisboard.lib.snygg.ui.rememberSnyggTheme

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlorisImeTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val windowController = LocalWindowController.current

    val keyboardManager by context.keyboardManager()
    val themeManager by context.themeManager()

    val prefs by FlorisPreferenceStore
    val accentColor by prefs.theme.accentColor.collectAsState()

    val activeThemeInfo by themeManager.activeThemeInfo.collectAsState()
    val isNightTheme = activeThemeInfo.config.isNightTheme
    val resolvedSeed = systemAccentOrDefault(accentColor)
    val imeColorScheme = remember(resolvedSeed, isNightTheme) {
        neutralDynamicColorScheme(primary = resolvedSeed, isDark = isNightTheme)
    }
    val reducedMotion = rememberReducedMotionEnabled()

    val assetResolver = remember(activeThemeInfo) {
        FlorisAssetResolver(context, activeThemeInfo)
    }
    val snyggTheme = rememberSnyggTheme(activeThemeInfo.stylesheet, assetResolver)
    val windowSpec by windowController.activeWindowSpec.collectAsState()
    val fontScale by remember { derivedStateOf { windowSpec.fontScale } }

    val state by keyboardManager.activeState.collectAsState()
    val keyboardMode = state.keyboardMode
    val inputShiftState = state.inputShiftState
    val attributes = remember(keyboardMode, inputShiftState) {
        mapOf(
            FlorisImeUi.Attr.Mode to keyboardMode.toString(),
            FlorisImeUi.Attr.ShiftState to inputShiftState.toString(),
        )
    }

    val imeContent: @Composable () -> Unit = {
        CompositionLocalProvider(
            LocalTextStyle provides TextStyle.Default,
        ) {
            ProvideSnyggTheme(
                snyggTheme = snyggTheme,
                dynamicAccentColor = accentColor,
                fontSizeMultiplier = fontScale,
                assetResolver = assetResolver,
                rootAttributes = attributes,
                content = content,
                materialYouFlags = activeThemeInfo.config.materialYouFlags,
            )
        }
    }

    if (reducedMotion) {
        MaterialExpressiveTheme(
            colorScheme = imeColorScheme,
            motionScheme = AksharReducedMotionScheme,
            shapes = Shapes,
            typography = Typography,
            content = imeContent,
        )
    } else {
        MaterialExpressiveTheme(
            colorScheme = imeColorScheme,
            shapes = Shapes,
            typography = Typography,
            content = imeContent,
        )
    }
}

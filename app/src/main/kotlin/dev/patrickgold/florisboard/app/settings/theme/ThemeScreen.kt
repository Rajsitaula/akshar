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

package dev.patrickgold.florisboard.app.settings.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Brightness2
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.enumDisplayEntriesOf
import dev.patrickgold.florisboard.app.ext.AddonManagementReferenceBox
import dev.patrickgold.florisboard.app.ext.ExtensionListScreenType
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.ime.theme.FlorisImeThemeBaseStyle
import dev.patrickgold.florisboard.ime.theme.ThemeExtensionComponent
import dev.patrickgold.florisboard.ime.theme.ThemeManager
import dev.patrickgold.florisboard.ime.theme.ThemeMode
import dev.patrickgold.florisboard.ime.theme.migrateLegacyThemeId
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.themeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.ColorPickerPreference
import dev.patrickgold.jetpref.datastore.ui.ListPreference
import dev.patrickgold.jetpref.datastore.ui.LocalTimePickerPreference
import dev.patrickgold.jetpref.datastore.ui.isMaterialYou
import kotlinx.coroutines.launch
import org.florisboard.lib.color.ColorMappings
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.compose.AksharButtonGroupOption
import org.florisboard.lib.compose.AksharConnectedButtonGroup
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.value.SnyggAssetResolver

@Composable
fun ThemeScreen() = FlorisScreen {
    title = stringRes(R.string.settings__theme__title)
    previewFieldVisible = true

    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val navController = LocalNavController.current
    val themeManager by context.themeManager()
    val extensionManager by context.extensionManager()
    val scope = rememberCoroutineScope()

    @Composable
    fun ThemeManager.getThemeLabel(id: ExtensionComponentName): String {
        val configs by indexedThemeConfigs.collectAsState()
        val resolvedId = migrateLegacyThemeId(id)
        configs.first[resolvedId]?.let { return it.label }
        return resolvedId.toString()
    }

    content {
        val themeMode by prefs.theme.mode.collectAsState()
        val rawDayThemeId by prefs.theme.dayThemeId.collectAsState()
        val rawNightThemeId by prefs.theme.nightThemeId.collectAsState()
        val dayThemeId = migrateLegacyThemeId(rawDayThemeId)
        val nightThemeId = migrateLegacyThemeId(rawNightThemeId)
        val accentColor by prefs.theme.accentColor.collectAsState()

        val indexedThemeExtensions by extensionManager.themes.collectAsState()
        val indexedConfigs by themeManager.indexedThemeConfigs.collectAsState()
        val activeThemeInfo by themeManager.activeThemeInfo.collectAsState()
        val stylesheets = rememberThemePreviewStylesheets(indexedThemeExtensions)
        val assetResolvers = rememberThemePreviewAssetResolvers(indexedThemeExtensions, activeThemeInfo)

        val dayEnabled = themeMode != ThemeMode.ALWAYS_NIGHT
        val nightEnabled = themeMode != ThemeMode.ALWAYS_DAY
        var quickPickTarget by remember(themeMode) {
            mutableStateOf(
                if (themeMode == ThemeMode.ALWAYS_NIGHT) {
                    ThemeManagerScreenAction.SELECT_NIGHT
                } else {
                    ThemeManagerScreenAction.SELECT_DAY
                }
            )
        }
        val activeQuickThemeId = when (quickPickTarget) {
            ThemeManagerScreenAction.SELECT_DAY -> dayThemeId
            ThemeManagerScreenAction.SELECT_NIGHT -> nightThemeId
        }

        val quickEntries = remember(indexedThemeExtensions, quickPickTarget) {
            val preferNight = quickPickTarget == ThemeManagerScreenAction.SELECT_NIGHT
            val allEntries = indexedThemeExtensions.flatMap { ext ->
                ext.themes.map { config ->
                    ThemePreviewEntry(
                        id = ExtensionComponentName(ext.meta.id, config.id),
                        extensionTitle = ext.meta.title,
                        config = config,
                    )
                }
            }
            allEntries.sortedWith(
                compareBy<ThemePreviewEntry>(
                    { themeDisplaySortTier(it.config.id) },
                    { if (it.config.isNightTheme == preferNight) 0 else 1 },
                    { it.config.label.lowercase() },
                )
            )
        }

        // Visual Day & Night active theme summary cards
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ActiveThemeSlotCard(
                    slotTitle = stringRes(R.string.pref__theme__day),
                    slotIcon = Icons.Default.LightMode,
                    themeLabel = themeManager.getThemeLabel(dayThemeId),
                    config = indexedConfigs.first[dayThemeId],
                    stylesheet = stylesheets[dayThemeId],
                    assetResolver = assetResolvers[dayThemeId.extensionId],
                    dynamicAccentColor = accentColor,
                    enabled = dayEnabled,
                    onClick = {
                        navController.navigate(Routes.Settings.ThemeManager(ThemeManagerScreenAction.SELECT_DAY))
                    },
                    modifier = Modifier.weight(1f),
                )
                ActiveThemeSlotCard(
                    slotTitle = stringRes(R.string.pref__theme__night),
                    slotIcon = Icons.Default.DarkMode,
                    themeLabel = themeManager.getThemeLabel(nightThemeId),
                    config = indexedConfigs.first[nightThemeId],
                    stylesheet = stylesheets[nightThemeId],
                    assetResolver = assetResolvers[nightThemeId.extensionId],
                    dynamicAccentColor = accentColor,
                    enabled = nightEnabled,
                    onClick = {
                        navController.navigate(Routes.Settings.ThemeManager(ThemeManagerScreenAction.SELECT_NIGHT))
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // Live visual theme gallery strip directly inside Theme Settings
            if (quickEntries.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AksharConnectedButtonGroup(
                            options = listOf(
                                AksharButtonGroupOption(
                                    value = ThemeManagerScreenAction.SELECT_DAY,
                                    label = "Day",
                                    icon = Icons.Default.LightMode,
                                    enabled = dayEnabled,
                                ),
                                AksharButtonGroupOption(
                                    value = ThemeManagerScreenAction.SELECT_NIGHT,
                                    label = "Night",
                                    icon = Icons.Default.DarkMode,
                                    enabled = nightEnabled,
                                ),
                            ),
                            selectedValue = quickPickTarget,
                            onSelect = { quickPickTarget = it },
                        )
                        TextButton(
                            onClick = {
                                navController.navigate(Routes.Settings.ThemeManager(quickPickTarget))
                            },
                        ) {
                            Text(
                                text = "All themes",
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .florisHorizontalScroll(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for (entry in quickEntries) {
                            ThemePreviewCard(
                                config = entry.config,
                                stylesheet = stylesheets[entry.id],
                                dynamicAccentColor = accentColor,
                                selected = activeQuickThemeId == entry.id,
                                onClick = {
                                    scope.launch {
                                        when (quickPickTarget) {
                                            ThemeManagerScreenAction.SELECT_DAY ->
                                                prefs.theme.dayThemeId.set(entry.id)
                                            ThemeManagerScreenAction.SELECT_NIGHT ->
                                                prefs.theme.nightThemeId.set(entry.id)
                                        }
                                    }
                                },
                                previewHeight = 86.dp,
                                assetResolver = assetResolvers[entry.id.extensionId],
                                modifier = Modifier.width(164.dp),
                            )
                        }
                    }
                }
            }
        }

        ListPreference(
            prefs.theme.mode,
            icon = Icons.Default.BrightnessAuto,
            title = stringRes(R.string.pref__theme__mode__label),
            entries = enumDisplayEntriesOf(ThemeMode::class),
        )
        LocalTimePickerPreference(
            pref = prefs.theme.sunriseTime,
            title = stringRes(R.string.pref__theme__sunrise_time__label),
            icon = Icons.Default.WbTwilight,
            enabledIf = { prefs.theme.mode isEqualTo ThemeMode.FOLLOW_TIME },
        )
        LocalTimePickerPreference(
            pref = prefs.theme.sunsetTime,
            title = stringRes(R.string.pref__theme__sunset_time__label),
            icon = Icons.Default.Brightness2,
            enabledIf = { prefs.theme.mode isEqualTo ThemeMode.FOLLOW_TIME },
        )
        ColorPickerPreference(
            pref = prefs.theme.accentColor,
            title = stringRes(R.string.pref__theme__theme_accent_color__label),
            defaultValueLabel = stringRes(R.string.action__default),
            icon = Icons.Default.ColorLens,
            defaultColors = ColorMappings.colors,
            showAlphaSlider = false,
            enableAdvancedLayout = true,
            colorOverride = {
                if (it.isMaterialYou(context)) {
                    Color.Unspecified
                } else {
                    it
                }
            },
        )

        AddonManagementReferenceBox(type = ExtensionListScreenType.EXT_THEME)
    }
}

@Composable
private fun ActiveThemeSlotCard(
    slotTitle: String,
    slotIcon: ImageVector,
    themeLabel: String,
    config: ThemeExtensionComponent?,
    stylesheet: SnyggStylesheet?,
    assetResolver: SnyggAssetResolver?,
    dynamicAccentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerLow,
        modifier = modifier.alpha(if (enabled) 1f else 0.5f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = slotIcon,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = slotTitle,
                        color = colorScheme.onSurface,
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }

            KeyboardThemeMiniPreview(
                stylesheet = stylesheet ?: FlorisImeThemeBaseStyle,
                materialYouFlags = config?.materialYouFlags ?: MaterialYouFlags(),
                dynamicAccentColor = dynamicAccentColor,
                isNightTheme = config?.isNightTheme ?: false,
                assetResolver = assetResolver,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp),
            )

            Text(
                text = themeLabel,
                color = colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

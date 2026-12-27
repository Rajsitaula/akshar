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

package dev.patrickgold.florisboard.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.setup.AksharHero
import dev.patrickgold.florisboard.app.setup.AksharKeyboardIllustration
import dev.patrickgold.florisboard.app.setup.ThemedIllustration
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.util.InputMethodUtils
import dev.patrickgold.jetpref.datastore.ui.Preference
import org.florisboard.lib.compose.AksharSplitActionButton
import org.florisboard.lib.compose.AksharSplitMenuItem
import org.florisboard.lib.compose.AksharTonalSectionCard
import org.florisboard.lib.compose.stringRes

private const val HOME_PREVIEW_ILLUSTRATION_HEIGHT_DP = 140

@Composable
fun HomeScreen() = FlorisScreen {
    title = stringRes(R.string.settings__home__title)
    navigationIconVisible = false
    previewFieldVisible = true

    val navController = LocalNavController.current
    val context = LocalContext.current

    actions {
        AksharAppLanguageToggle(
            modifier = Modifier.padding(end = 8.dp),
        )
    }

    content {
        val isFlorisBoardEnabled by InputMethodUtils.observeIsFlorisboardEnabled(foregroundOnly = true)
        val isFlorisBoardSelected by InputMethodUtils.observeIsFlorisboardSelected(foregroundOnly = true)
        val imeStatus = resolveHomeImeStatus(
            isEnabled = isFlorisBoardEnabled,
            isSelected = isFlorisBoardSelected,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AksharHero(
                subtitle = stringRes(R.string.akshar__welcome__tagline),
                trailing = {
                    HomeImeStatusChip(
                        status = imeStatus,
                        onFixNotEnabled = { InputMethodUtils.showImeEnablerActivity(context) },
                        onFixNotSelected = { InputMethodUtils.showImePicker(context) },
                    )
                },
            )

            HomePreviewTourCard(
                onTakeTour = {
                    navController.navigate(Routes.Settings.QuickGuide(fromSetup = false))
                },
                onOpenThemes = {
                    navController.navigate(Routes.Settings.Theme)
                },
                onOpenLayouts = {
                    navController.navigate(Routes.Settings.Localization)
                },
                onOpenCalendar = {
                    navController.navigate(Routes.Tools.Calendar)
                },
            )

            for (section in HomeSections.ALL) {
                HomeSectionBlock(
                    section = section,
                    onEntryClick = { entry -> navController.navigate(entry.route) },
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun HomeImeStatusChip(
    status: HomeImeStatus,
    onFixNotEnabled: () -> Unit,
    onFixNotSelected: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    when (status) {
        HomeImeStatus.READY -> {
            Surface(
                shape = CircleShape,
                color = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringRes(R.string.akshar__home__status_ready),
                        style = MaterialTheme.typography.labelMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        HomeImeStatus.NOT_ENABLED -> {
            HomeImeActionStatusBanner(
                icon = Icons.Default.ErrorOutline,
                text = stringRes(R.string.settings__home__ime_not_enabled),
                containerColor = colorScheme.errorContainer,
                contentColor = colorScheme.onErrorContainer,
                onClick = onFixNotEnabled,
            )
        }

        HomeImeStatus.NOT_SELECTED -> {
            HomeImeActionStatusBanner(
                icon = Icons.Outlined.Warning,
                text = stringRes(R.string.settings__home__ime_not_selected),
                containerColor = colorScheme.tertiaryContainer,
                contentColor = colorScheme.onTertiaryContainer,
                onClick = onFixNotSelected,
            )
        }
    }
}

@Composable
private fun HomeImeActionStatusBanner(
    icon: ImageVector,
    text: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmallEmphasized,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun HomePreviewTourCard(
    onTakeTour: () -> Unit,
    onOpenThemes: () -> Unit,
    onOpenLayouts: () -> Unit,
    onOpenCalendar: () -> Unit,
) {
    AksharTonalSectionCard(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ThemedIllustration {
                AksharKeyboardIllustration(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HOME_PREVIEW_ILLUSTRATION_HEIGHT_DP.dp),
                )
            }
            AksharSplitActionButton(
                primaryLabel = stringRes(R.string.akshar__home__take_tour),
                onPrimaryClick = onTakeTour,
                primaryIcon = Icons.AutoMirrored.Filled.HelpOutline,
                tonal = true,
                menuItems = listOf(
                    AksharSplitMenuItem(
                        label = stringRes(R.string.settings__theme__title),
                        icon = Icons.Outlined.Palette,
                        onClick = onOpenThemes,
                    ),
                    AksharSplitMenuItem(
                        label = stringRes(R.string.settings__localization__title),
                        icon = Icons.Default.Language,
                        onClick = onOpenLayouts,
                    ),
                    AksharSplitMenuItem(
                        label = stringRes(R.string.akshar__calendar__title),
                        icon = Icons.Default.CalendarMonth,
                        onClick = onOpenCalendar,
                    ),
                ),
            )
        }
    }
}

@Composable
private fun HomeSectionBlock(
    section: HomeSection,
    onEntryClick: (HomeEntry) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val cardColor = colorScheme.surfaceContainerLow
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringRes(section.titleRes),
            style = MaterialTheme.typography.titleSmallEmphasized,
            color = colorScheme.primary,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .semantics { heading() },
        )
        AksharTonalSectionCard(
            containerColor = cardColor,
        ) {
            MaterialTheme(
                colorScheme = colorScheme.copy(surface = cardColor),
                shapes = MaterialTheme.shapes,
                typography = MaterialTheme.typography,
            ) {
                section.entries.forEachIndexed { index, entry ->
                    Preference(
                        icon = entry.icon,
                        title = stringRes(entry.titleRes),
                        summary = stringRes(entry.summaryRes),
                        onClick = { onEntryClick(entry) },
                    )
                    if (index < section.entries.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                }
            }
        }
    }
}

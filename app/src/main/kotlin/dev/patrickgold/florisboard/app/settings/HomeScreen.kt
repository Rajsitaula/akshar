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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import org.florisboard.lib.compose.stringRes

private const val HOME_CARD_CORNER_RADIUS_DP = 22
private const val HOME_PREVIEW_ILLUSTRATION_HEIGHT_DP = 140

private val WARNING_CONTAINER_LIGHT = Color(0xFFFFF0C2)
private val ON_WARNING_CONTAINER_LIGHT = Color(0xFF4A2E00)
private val WARNING_BORDER_LIGHT = Color(0xFFD68910)

private val WARNING_CONTAINER_DARK = Color(0xFF4A3100)
private val ON_WARNING_CONTAINER_DARK = Color(0xFFFFE09A)
private val WARNING_BORDER_DARK = Color(0xFFE0A33A)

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
                shape = RoundedCornerShape(999.dp),
                color = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer,
                border = BorderStroke(1.dp, colorScheme.onSecondaryContainer.copy(alpha = 0.2f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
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
                borderColor = colorScheme.error.copy(alpha = 0.6f),
                onClick = onFixNotEnabled,
            )
        }

        HomeImeStatus.NOT_SELECTED -> {
            val isDarkSurface = colorScheme.surface.luminance() < 0.5f
            HomeImeActionStatusBanner(
                icon = Icons.Outlined.Warning,
                text = stringRes(R.string.settings__home__ime_not_selected),
                containerColor = if (isDarkSurface) WARNING_CONTAINER_DARK else WARNING_CONTAINER_LIGHT,
                contentColor = if (isDarkSurface) ON_WARNING_CONTAINER_DARK else ON_WARNING_CONTAINER_LIGHT,
                borderColor = if (isDarkSurface) WARNING_BORDER_DARK else WARNING_BORDER_LIGHT,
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
    borderColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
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
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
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
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(HOME_CARD_CORNER_RADIUS_DP.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemedIllustration {
                AksharKeyboardIllustration(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HOME_PREVIEW_ILLUSTRATION_HEIGHT_DP.dp),
                )
            }
            FilledTonalButton(
                onClick = onTakeTour,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                Text(
                    text = stringRes(R.string.akshar__home__take_tour),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.primary,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .semantics { heading() },
        )
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(HOME_CARD_CORNER_RADIUS_DP.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = cardColor,
            ),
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
                            color = colorScheme.outlineVariant.copy(alpha = 0.55f),
                        )
                    }
                }
            }
        }
    }
}

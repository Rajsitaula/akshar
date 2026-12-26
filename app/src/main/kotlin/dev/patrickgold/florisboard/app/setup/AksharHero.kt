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

package dev.patrickgold.florisboard.app.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import org.florisboard.lib.compose.FlorisCanvasIcon
import org.florisboard.lib.compose.stringRes

internal const val AKSHAR_HERO_TITLE = "अक्षर Akshar"

private const val HERO_CORNER_RADIUS_DP = 22
private const val HERO_APP_ICON_SIZE_DP = 56
private const val HERO_ICON_GAP_DP = 14

/**
 * Branded hero card shared between the Welcome setup screen and Settings Home.
 *
 * Renders a `primaryContainer` to `surface` linear-gradient card with the 56dp Akshar app icon,
 * the bilingual title "अक्षर Akshar", [subtitle], and an optional [trailing] slot (for example,
 * an IME status chip on Settings Home). When [trailing] is provided, it aligns to the trailing
 * edge on roomy widths and wraps neatly below the identity row on narrow phones or wide chips.
 */
@Composable
fun AksharHero(
    modifier: Modifier = Modifier,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val cardShape = RoundedCornerShape(HERO_CORNER_RADIUS_DP.dp)
    val backgroundBrush = Brush.linearGradient(
        colors = listOf(
            colorScheme.primaryContainer,
            colorScheme.surface,
        ),
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape,
        color = colorScheme.surface,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(backgroundBrush)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            if (trailing == null) {
                HeroIdentityRow(
                    subtitle = subtitle,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val minLeadWidth = (HERO_APP_ICON_SIZE_DP + HERO_ICON_GAP_DP + 146f * fontScale).dp
                AdaptiveHeroRow(
                    modifier = Modifier.fillMaxWidth(),
                    minLeadWidth = minLeadWidth,
                    lead = {
                        HeroIdentityRow(
                            subtitle = subtitle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    trailing = trailing,
                )
            }
        }
    }
}

@Composable
private fun HeroIdentityRow(
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlorisCanvasIcon(
            modifier = Modifier.requiredSize(HERO_APP_ICON_SIZE_DP.dp),
            iconId = R.mipmap.floris_app_icon,
            contentDescription = stringRes(R.string.about__app_icon_content_description),
        )
        Spacer(modifier = Modifier.width(HERO_ICON_GAP_DP.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = AKSHAR_HERO_TITLE,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AdaptiveHeroRow(
    modifier: Modifier = Modifier,
    minLeadWidth: Dp = 216.dp,
    horizontalSpacing: Dp = 12.dp,
    verticalSpacing: Dp = 10.dp,
    lead: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            Box { lead() }
            Box { trailing() }
        },
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        val hGap = horizontalSpacing.roundToPx()
        val vGap = verticalSpacing.roundToPx()
        val minLeadPx = minLeadWidth.roundToPx().coerceAtLeast(0)

        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val trailingPlaceable = measurables[1].measure(looseConstraints)

        if (trailingPlaceable.width == 0 && trailingPlaceable.height == 0) {
            val leadConstraints = if (constraints.hasBoundedWidth) {
                looseConstraints.copy(minWidth = maxWidth, maxWidth = maxWidth)
            } else {
                looseConstraints
            }
            val leadPlaceable = measurables[0].measure(leadConstraints)
            val width = leadPlaceable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            val height = leadPlaceable.height.coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) {
                leadPlaceable.placeRelative(x = 0, y = 0)
            }
        } else {
            val remainingForLead = if (constraints.hasBoundedWidth) {
                maxWidth - trailingPlaceable.width - hGap
            } else {
                Int.MAX_VALUE
            }
            val placeSideBySide = !constraints.hasBoundedWidth || remainingForLead >= minLeadPx

            if (placeSideBySide) {
                val leadConstraints = if (constraints.hasBoundedWidth) {
                    looseConstraints.copy(
                        minWidth = remainingForLead,
                        maxWidth = remainingForLead,
                    )
                } else {
                    looseConstraints
                }
                val leadPlaceable = measurables[0].measure(leadConstraints)
                val width = if (constraints.hasBoundedWidth) {
                    maxWidth
                } else {
                    (leadPlaceable.width + hGap + trailingPlaceable.width)
                        .coerceIn(constraints.minWidth, constraints.maxWidth)
                }
                val height = maxOf(leadPlaceable.height, trailingPlaceable.height)
                    .coerceIn(constraints.minHeight, constraints.maxHeight)
                layout(width, height) {
                    leadPlaceable.placeRelative(
                        x = 0,
                        y = (height - leadPlaceable.height) / 2,
                    )
                    trailingPlaceable.placeRelative(
                        x = width - trailingPlaceable.width,
                        y = (height - trailingPlaceable.height) / 2,
                    )
                }
            } else {
                val leadConstraints = looseConstraints.copy(
                    minWidth = maxWidth,
                    maxWidth = maxWidth,
                )
                val leadPlaceable = measurables[0].measure(leadConstraints)
                val height = (leadPlaceable.height + vGap + trailingPlaceable.height)
                    .coerceIn(constraints.minHeight, constraints.maxHeight)
                layout(maxWidth, height) {
                    leadPlaceable.placeRelative(x = 0, y = 0)
                    trailingPlaceable.placeRelative(x = 0, y = leadPlaceable.height + vGap)
                }
            }
        }
    }
}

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

package org.florisboard.lib.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonGroupScope
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.FloatingToolbarColors
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Item descriptor for [AksharConnectedButtonGroup].
 */
data class AksharButtonGroupOption<T>(
    val value: T,
    val label: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
)

/**
 * Genuine Material 3 Expressive connected segmented button group built with [ToggleButton] /
 * [FilledTonalToggleButton] and [ButtonGroupDefaults.connectedLeadingButtonShapes],
 * [ButtonGroupDefaults.connectedMiddleButtonShapes], and
 * [ButtonGroupDefaults.connectedTrailingButtonShapes]. Checked items smoothly morph into pill
 * shapes using the active [MaterialTheme.motionScheme].
 */
@Composable
fun <T> AksharConnectedButtonGroup(
    options: List<AksharButtonGroupOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tonal: Boolean = true,
    equalWidth: Boolean = false,
) {
    if (options.isEmpty()) return

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val checked = option.value == selectedValue
            val shapes = when {
                options.size == 1 -> ButtonGroupDefaults.connectedLeadingButtonShapes(
                    shape = CircleShape,
                    pressedShape = MaterialTheme.shapes.small,
                    checkedShape = CircleShape,
                )
                index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                index == options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            val itemModifier = if (equalWidth) Modifier.weight(1f) else Modifier
            val iconSlot: (@Composable () -> Unit)? = option.icon?.let { vec ->
                {
                    Icon(
                        imageVector = vec,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            val labelContent: @Composable RowScope.() -> Unit = {
                Text(
                    text = option.label,
                    style = if (checked) {
                        MaterialTheme.typography.labelLargeEmphasized
                    } else {
                        MaterialTheme.typography.labelLarge
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (tonal) {
                FilledTonalToggleButton(
                    checked = checked,
                    onCheckedChange = { if (it) onSelect(option.value) },
                    modifier = itemModifier,
                    enabled = option.enabled,
                    icon = iconSlot,
                    shapes = shapes,
                    content = labelContent,
                )
            } else {
                ToggleButton(
                    checked = checked,
                    onCheckedChange = { if (it) onSelect(option.value) },
                    modifier = itemModifier,
                    enabled = option.enabled,
                    icon = iconSlot,
                    shapes = shapes,
                    content = labelContent,
                )
            }
        }
    }
}

/**
 * Genuine Material 3 Expressive adaptive [ButtonGroup] with interactive neighbor compression and
 * automatic overflow menu via [ButtonGroupDefaults.OverflowIndicator].
 */
@Composable
fun AksharActionButtonGroup(
    modifier: Modifier = Modifier,
    content: ButtonGroupScope.() -> Unit,
) {
    ButtonGroup(
        overflowIndicator = { menuState ->
            ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
        },
        modifier = modifier,
        content = content,
    )
}

/**
 * Menu entry for [AksharSplitActionButton].
 */
data class AksharSplitMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Genuine Material 3 Expressive [SplitButtonLayout] combining a primary action button with a
 * morphing chevron dropdown button for secondary actions.
 */
@Composable
fun AksharSplitActionButton(
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    menuItems: List<AksharSplitMenuItem>,
    modifier: Modifier = Modifier,
    primaryIcon: ImageVector? = null,
    tonal: Boolean = false,
    enabled: Boolean = true,
    dropdownContentDescription: String = "More options",
) {
    var expanded by remember { mutableStateOf(false) }
    val reducedMotion = LocalReducedMotion.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = AksharMotionSpecs.fastSpatial(reducedMotion),
        label = "splitButtonChevronRotation",
    )

    Box(modifier = modifier) {
        SplitButtonLayout(
            leadingButton = {
                val leadContent: @Composable RowScope.() -> Unit = {
                    if (primaryIcon != null) {
                        Icon(
                            imageVector = primaryIcon,
                            contentDescription = null,
                            modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tonal) {
                    SplitButtonDefaults.TonalLeadingButton(
                        onClick = onPrimaryClick,
                        enabled = enabled,
                        content = leadContent,
                    )
                } else {
                    SplitButtonDefaults.LeadingButton(
                        onClick = onPrimaryClick,
                        enabled = enabled,
                        content = leadContent,
                    )
                }
            },
            trailingButton = {
                val trailContent: @Composable RowScope.() -> Unit = {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = dropdownContentDescription,
                        modifier = Modifier
                            .size(SplitButtonDefaults.TrailingIconSize)
                            .rotate(chevronRotation),
                    )
                }
                if (tonal) {
                    SplitButtonDefaults.TonalTrailingButton(
                        checked = expanded,
                        onCheckedChange = { expanded = it },
                        enabled = enabled && menuItems.isNotEmpty(),
                        content = trailContent,
                    )
                } else {
                    SplitButtonDefaults.TrailingButton(
                        checked = expanded,
                        onCheckedChange = { expanded = it },
                        enabled = enabled && menuItems.isNotEmpty(),
                        content = trailContent,
                    )
                }
            },
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
        ) {
            for (item in menuItems) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    leadingIcon = item.icon?.let { icon ->
                        {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    enabled = item.enabled,
                    onClick = {
                        expanded = false
                        item.onClick()
                    },
                )
            }
        }
    }
}

/**
 * Genuine Material 3 Expressive [HorizontalFloatingToolbar] wrapper offering standard or vibrant
 * tonal styling for floating contextual actions across Akshar screens.
 */
@Composable
fun AksharFloatingToolbar(
    expanded: Boolean = true,
    modifier: Modifier = Modifier,
    vibrant: Boolean = false,
    colors: FloatingToolbarColors = if (vibrant) {
        FloatingToolbarDefaults.vibrantFloatingToolbarColors()
    } else {
        FloatingToolbarDefaults.standardFloatingToolbarColors()
    },
    content: @Composable RowScope.() -> Unit,
) {
    HorizontalFloatingToolbar(
        expanded = expanded,
        modifier = modifier,
        colors = colors,
        content = content,
    )
}

/**
 * Genuine Material 3 Expressive polygon-morphing [LoadingIndicator] with reduced-motion fallback.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AksharLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    contentDescription: String? = null,
) {
    val reducedMotion = LocalReducedMotion.current
    val semanticMod = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    if (reducedMotion) {
        LoadingIndicator(
            progress = { 0.35f },
            modifier = semanticMod,
            color = color,
        )
    } else {
        LoadingIndicator(
            modifier = semanticMod,
            color = color,
        )
    }
}

/**
 * Genuine Material 3 Expressive [ContainedLoadingIndicator] with tonal circular container and
 * reduced-motion fallback.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AksharContainedLoadingIndicator(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    indicatorColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    contentDescription: String? = null,
) {
    val reducedMotion = LocalReducedMotion.current
    val semanticMod = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    if (reducedMotion) {
        ContainedLoadingIndicator(
            progress = { 0.35f },
            modifier = semanticMod,
            containerColor = containerColor,
            indicatorColor = indicatorColor,
        )
    } else {
        ContainedLoadingIndicator(
            modifier = semanticMod,
            containerColor = containerColor,
            indicatorColor = indicatorColor,
        )
    }
}

/**
 * Expressive selectable container whose corner radius and tonal fill morph smoothly on selection
 * using [MaterialTheme.motionScheme] (snapping cleanly when reduced motion is enabled).
 */
@Composable
fun AksharExpressiveSelectableCard(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    unselectedRadius: Dp = 18.dp,
    selectedRadius: Dp = 26.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val cs = MaterialTheme.colorScheme

    val cornerRadius by animateDpAsState(
        targetValue = if (selected) selectedRadius else unselectedRadius,
        animationSpec = AksharMotionSpecs.fastSpatial(reducedMotion),
        label = "aksharCardCornerMorph",
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "aksharCardContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurface,
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "aksharCardContentColor",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) cs.primary else Color.Transparent,
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "aksharCardBorderColor",
    )

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        contentColor = contentColor,
        border = if (selected) BorderStroke(1.5.dp, borderColor) else null,
        modifier = modifier.semantics {
            this.selected = selected
            this.role = Role.RadioButton
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content,
        )
    }
}

/**
 * Clean tonal container section card replacing noisy 1dp borders with Material 3 Expressive
 * tonal surface hierarchy (`surfaceContainerLow` / `surfaceContainer`).
 */
@Composable
fun AksharTonalSectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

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

package dev.patrickgold.florisboard.app.settings.localization

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.ime.core.AksharDefaultSubtypes
import dev.patrickgold.florisboard.ime.core.AksharSubtypeDisplay
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.subtypeManager
import org.florisboard.lib.android.showShortToastSync
import org.florisboard.lib.compose.AksharButtonGroupOption
import org.florisboard.lib.compose.AksharConnectedButtonGroup
import org.florisboard.lib.compose.AksharMotionSpecs
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.stringRes

internal data class AksharLayoutCardSpec(
    val preset: Subtype,
    val titleRes: Int,
    val descriptionRes: Int,
    val previewKeys: List<String>,
    val shiftPreviewKeys: List<String>? = null,
    val fullNormalRows: List<List<String>>? = null,
    val fullShiftRows: List<List<String>>? = null,
    val badgeRes: Int? = null,
)

private val UNICODE_PHONETIC_NORMAL_ROWS: List<List<String>> = listOf(
    listOf("ट", "◌ौ", "◌े", "र", "त", "य", "◌ु", "◌ि", "◌ो", "प", "इ"),
    listOf("◌ा", "स", "द", "उ", "ग", "ह", "ज", "क", "ल", "ए", "ॐ"),
    listOf("⇧", "ष", "ड", "च", "व", "ब", "न", "म", "◌्", "⌫"),
)

private val UNICODE_PHONETIC_SHIFT_ROWS: List<List<String>> = listOf(
    listOf("ठ", "औ", "◌ै", "◌ृ", "थ", "ञ", "◌ू", "◌ी", "ओ", "फ", "ई"),
    listOf("आ", "श", "ध", "ऊ", "घ", "अ", "झ", "ख", "॥", "ऐ", "◌ः"),
    listOf("⇧", "ऋ", "ढ", "छ", "◌ँ", "भ", "ण", "◌ं", "ङ", "⌫"),
)

internal val AKSHAR_LAYOUT_CARD_SPECS: List<AksharLayoutCardSpec> = listOf(
    AksharLayoutCardSpec(
        preset = AksharDefaultSubtypes.TRADITIONAL_BAKAMAN,
        titleRes = R.string.akshar__localization__layout_bakaman__title,
        descriptionRes = R.string.akshar__localization__layout_bakaman__desc,
        previewKeys = listOf("ब", "क", "म", "ा", "न"),
    ),
    AksharLayoutCardSpec(
        preset = AksharDefaultSubtypes.ROMANIZED_NEPALI,
        titleRes = R.string.akshar__localization__layout_romanized__title,
        descriptionRes = R.string.akshar__localization__layout_romanized__desc,
        previewKeys = listOf("hamro", "→", "हाम्रो"),
    ),
    AksharLayoutCardSpec(
        preset = AksharDefaultSubtypes.UNICODE_PHONETIC,
        titleRes = R.string.akshar__localization__layout_unicode_phonetic__title,
        descriptionRes = R.string.akshar__localization__layout_unicode_phonetic__desc,
        previewKeys = listOf("ट", "◌ौ", "◌े", "र", "त", "य"),
        shiftPreviewKeys = listOf("ठ", "औ", "◌ै", "◌ृ", "थ", "ञ"),
        fullNormalRows = UNICODE_PHONETIC_NORMAL_ROWS,
        fullShiftRows = UNICODE_PHONETIC_SHIFT_ROWS,
        badgeRes = R.string.akshar__localization__community_requested_badge,
    ),
    AksharLayoutCardSpec(
        preset = AksharDefaultSubtypes.DIRECT_NEPALI_ALPHABET,
        titleRes = R.string.akshar__localization__layout_alphabet__title,
        descriptionRes = R.string.akshar__localization__layout_alphabet__desc,
        previewKeys = listOf("अ", "आ", "इ", "ई", "उ"),
    ),
    AksharLayoutCardSpec(
        preset = AksharDefaultSubtypes.PREETI_HALF_SHIFT,
        titleRes = R.string.akshar__localization__layout_preeti__title,
        descriptionRes = R.string.akshar__localization__layout_preeti__desc,
        previewKeys = listOf("क्", "ख्", "ग्", "ब", "क"),
    ),
    AksharLayoutCardSpec(
        preset = AksharDefaultSubtypes.ENGLISH_QWERTY,
        titleRes = R.string.akshar__localization__layout_english__title,
        descriptionRes = R.string.akshar__localization__layout_english__desc,
        previewKeys = listOf("Q", "W", "E", "R", "T", "Y"),
    ),
)

/**
 * Interactive multi-select checklist of all 6 built-in Akshar keyboard layouts (Bakaman,
 * Romanized, Unicode Phonetic, Alphabet, Preeti Half-Shift, and English US). Shared between
 * onboarding ([dev.patrickgold.florisboard.app.setup.SetupScreen]) and Settings
 * ([LocalizationScreen]) so users can choose exact layouts during setup and adjust them anytime
 * without losing existing choices on upgrade.
 */
@Composable
fun AksharLayoutPresetChecklist(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showEnabledToast: Boolean = true,
) {
    val context = LocalContext.current
    val subtypeManager by context.subtypeManager()
    val subtypes by subtypeManager.subtypesFlow.collectAsState()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        for (spec in AKSHAR_LAYOUT_CARD_SPECS) {
            val isEnabled = subtypeManager.isPresetEnabled(spec.preset, subtypes)
            val layoutTitle = stringRes(spec.titleRes)
            AksharLayoutPreviewCard(
                spec = spec,
                isEnabled = isEnabled,
                compact = compact,
                onToggle = { desired ->
                    val ok = subtypeManager.setPresetEnabled(spec.preset, desired)
                    if (!ok) {
                        context.showShortToastSync(R.string.akshar__localization__cannot_disable_last_layout)
                    } else if (desired && showEnabledToast) {
                        context.showShortToastSync(
                            R.string.akshar__localization__layout_enabled_toast,
                            "layout" to layoutTitle,
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun AksharLayoutPreviewCard(
    spec: AksharLayoutCardSpec,
    isEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    compact: Boolean = false,
) {
    var showShift by remember { mutableStateOf(false) }
    var expandedFullPreview by remember { mutableStateOf(false) }

    val colorScheme = MaterialTheme.colorScheme
    val reducedMotion = LocalReducedMotion.current
    val cornerRadius by animateDpAsState(
        targetValue = if (isEnabled) {
            if (compact) 18.dp else 22.dp
        } else {
            if (compact) 14.dp else 16.dp
        },
        animationSpec = AksharMotionSpecs.fastSpatial(reducedMotion),
        label = "layoutPreviewCardCorner",
    )
    val containerColor by animateColorAsState(
        targetValue = if (isEnabled) {
            colorScheme.primaryContainer.copy(alpha = 0.24f)
        } else {
            colorScheme.surfaceContainerLow
        },
        animationSpec = AksharMotionSpecs.fastEffects(reducedMotion),
        label = "layoutPreviewCardColor",
    )
    val cardShape = RoundedCornerShape(cornerRadius)
    val flagBadge = remember(spec.preset) { AksharSubtypeDisplay.flagBadge(spec.preset) }
    val activeMiniKeys = if (showShift && spec.shiftPreviewKeys != null) {
        spec.shiftPreviewKeys
    } else {
        spec.previewKeys
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = containerColor,
        border = if (isEnabled) BorderStroke(1.5.dp, colorScheme.primary.copy(alpha = 0.55f)) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 10.dp else 14.dp,
                    vertical = if (compact) 10.dp else 12.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onToggle(!isEnabled) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = if (compact) 8.dp else 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = flagBadge,
                            style = if (compact) {
                                MaterialTheme.typography.titleSmall
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                        )
                        Text(
                            text = stringRes(spec.titleRes),
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            color = colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (spec.badgeRes != null) {
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = stringRes(spec.badgeRes),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmallEmphasized,
                                color = colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Text(
                        text = stringRes(spec.descriptionRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = isEnabled,
                    onCheckedChange = onToggle,
                )
            }

            // Keycap preview strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (keyLabel in activeMiniKeys) {
                    KeycapPreviewChip(label = keyLabel, compact = compact)
                }
            }

            if (spec.shiftPreviewKeys != null || (spec.fullNormalRows != null && spec.fullShiftRows != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (spec.shiftPreviewKeys != null) {
                        val normalLabel = stringRes(R.string.akshar__localization__preview_normal)
                        val shiftLabel = stringRes(R.string.akshar__localization__preview_shift)
                        AksharConnectedButtonGroup(
                            options = listOf(
                                AksharButtonGroupOption(value = false, label = normalLabel),
                                AksharButtonGroupOption(value = true, label = shiftLabel),
                            ),
                            selectedValue = showShift,
                            onSelect = { showShift = it },
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (spec.fullNormalRows != null && spec.fullShiftRows != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { expandedFullPreview = !expandedFullPreview }
                                .padding(vertical = 4.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringRes(
                                    if (expandedFullPreview) {
                                        R.string.akshar__localization__preview_hide_full
                                    } else {
                                        R.string.akshar__localization__preview_show_full
                                    }
                                ),
                                style = MaterialTheme.typography.labelMediumEmphasized,
                                color = colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                modifier = Modifier.size(18.dp),
                                imageVector = if (expandedFullPreview) {
                                    Icons.Default.KeyboardArrowUp
                                } else {
                                    Icons.Default.KeyboardArrowDown
                                },
                                contentDescription = null,
                                tint = colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (spec.fullNormalRows != null && spec.fullShiftRows != null) {
                AnimatedVisibility(visible = expandedFullPreview) {
                    val rows = if (showShift) spec.fullShiftRows else spec.fullNormalRows
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (row in rows) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                for (keyCap in row) {
                                    val isActionKey = keyCap == "⇧" || keyCap == "⌫"
                                    Box(
                                        modifier = Modifier
                                            .weight(if (isActionKey) 1.35f else 1f)
                                            .height(28.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(
                                                if (isActionKey && keyCap == "⇧" && showShift) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else if (isActionKey) {
                                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                                } else {
                                                    MaterialTheme.colorScheme.surface
                                                }
                                            )
                                            .clickable(enabled = keyCap == "⇧") {
                                                showShift = !showShift
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = keyCap,
                                            fontSize = 11.sp,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            color = if (isActionKey && keyCap == "⇧" && showShift) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeycapPreviewChip(label: String, compact: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 7.dp,
                vertical = if (compact) 2.dp else 3.dp,
            ),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

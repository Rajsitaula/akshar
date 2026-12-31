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
package dev.patrickgold.florisboard.ime.smartphrase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.ime.utilities.UtilitiesPalette
import dev.patrickgold.florisboard.ime.utilities.rememberUtilitiesPalette
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.stringRes

/**
 * Inline Material 3 Expressive long-press menu drawn directly inside the candidate row (avoiding
 * fragile Popup windows inside an IME). Offers tonal Edit Smart Phrase and Delete Smart Phrase
 * pills plus a pinned close button.
 */
@Composable
internal fun SmartPhraseActionMenuRow(
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberUtilitiesPalette()
    val errorColor = MaterialTheme.colorScheme.error
    val menuA11y = stringRes(R.string.akshar__smart_phrase__row_a11y_menu)
    val editFull = stringRes(R.string.akshar__smart_phrase__row_edit)
    val editShort = stringRes(R.string.akshar__smart_phrase__row_edit_short)
    val deleteFull = stringRes(R.string.akshar__smart_phrase__row_delete)
    val deleteShort = stringRes(R.string.akshar__smart_phrase__row_delete_short)
    val closeLabel = stringRes(R.string.akshar__smart_phrase__row_close)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = menuA11y },
    ) {
        val useFullLabels = SmartPhraseSuggestions.shouldUseFullMenuLabels(maxWidth.value.toInt())
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .florisHorizontalScroll(showScrollbar = false)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmartPhraseTonalPill(
                    label = if (useFullLabels) editFull else editShort,
                    a11yDescription = editFull,
                    icon = Icons.Default.Edit,
                    containerColor = lerp(palette.surface, palette.accent, 0.12f),
                    contentColor = palette.onSurface,
                    iconTint = palette.accent,
                    onClick = onEdit,
                )
                SmartPhraseTonalPill(
                    label = if (useFullLabels) deleteFull else deleteShort,
                    a11yDescription = deleteFull,
                    icon = Icons.Default.Delete,
                    containerColor = lerp(palette.surface, errorColor, 0.14f),
                    contentColor = palette.onSurface,
                    iconTint = errorColor,
                    onClick = onDelete,
                )
            }
            SmartPhraseRowCloseButton(
                contentDescription = closeLabel,
                palette = palette,
                onClick = onClose,
            )
        }
    }
}

/**
 * Inline Undo bar shown inside the candidate row for ~6 seconds (or until the next key press)
 * right after deleting a Smart Phrase from the suggestion row.
 */
@Composable
internal fun SmartPhraseUndoRow(
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberUtilitiesPalette()
    val deletedLabel = stringRes(R.string.akshar__smart_phrase__row_deleted)
    val undoLabel = stringRes(R.string.akshar__smart_phrase__row_undo)
    val closeLabel = stringRes(R.string.akshar__smart_phrase__row_close)

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = deletedLabel,
            color = palette.onSurface,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp),
        )
        SmartPhraseTonalPill(
            label = undoLabel,
            a11yDescription = undoLabel,
            icon = Icons.AutoMirrored.Filled.Undo,
            containerColor = palette.accent,
            contentColor = palette.onAccent,
            iconTint = palette.onAccent,
            onClick = onUndo,
        )
        SmartPhraseRowCloseButton(
            contentDescription = closeLabel,
            palette = palette,
            onClick = onDismiss,
        )
    }
}

@Composable
private fun SmartPhraseTonalPill(
    label: String,
    a11yDescription: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    iconTint: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = a11yDescription
            role = Role.Button
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                color = contentColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SmartPhraseRowCloseButton(
    contentDescription: String,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    val description = contentDescription
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = palette.subtleAccentSurface,
            contentColor = palette.onSurface,
            modifier = Modifier
                .size(36.dp)
                .semantics {
                    this.contentDescription = description
                    role = Role.Button
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = palette.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

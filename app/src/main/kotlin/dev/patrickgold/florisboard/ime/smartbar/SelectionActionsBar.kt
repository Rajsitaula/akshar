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

package dev.patrickgold.florisboard.ime.smartbar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.utilities.AksharTranslationRegistry
import dev.patrickgold.florisboard.ime.utilities.NepaliStickerPacks
import dev.patrickgold.florisboard.ime.utilities.NepaliStickerSender
import dev.patrickgold.florisboard.ime.utilities.NepaliStickerStyle
import dev.patrickgold.florisboard.ime.utilities.StylishTextStyle
import dev.patrickgold.florisboard.ime.utilities.TranslationDirection
import dev.patrickgold.florisboard.ime.utilities.UtilitiesPalette
import dev.patrickgold.florisboard.ime.utilities.rememberUtilitiesPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.android.showShortToast
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.stringRes

/**
 * Sleek contextual Smartbar bar shown while non-empty text is selected in a normal (non-password,
 * non-sensitive, non-Incognito) editor. Offers one-tap Sticker / Style / Translate / Convert
 * actions on the selection. Every action is computed 100% offline and off the main thread, and
 * the editor text is only rewritten after an explicit tap on a preview.
 *
 * Eligibility and privacy gating are decided by [SelectionActionsPolicy] before this composable
 * is ever shown; [isPrivacyBlocked] is passed again as a defence-in-depth guard for every action.
 */
@Composable
fun SelectionActionsBar(
    selectedText: String,
    isPrivacyBlocked: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val editorInstance by context.editorInstance()
    val inputFeedbackController = LocalInputFeedbackController.current
    val scope = rememberCoroutineScope()
    val palette = rememberUtilitiesPalette()

    var activeAction by remember { mutableStateOf<SelectionAction?>(null) }
    var convertDirection by remember(selectedText) {
        mutableStateOf(SelectionTransforms.detectConvertDirection(selectedText))
    }
    var translateDirection by remember { mutableStateOf(TranslationDirection.AUTO) }

    // Collapse back to the action menu whenever the selection changes.
    LaunchedEffect(selectedText) {
        activeAction = null
    }

    val selectionChangedMsg = stringRes(R.string.akshar__selection__selection_changed)
    val replaceSelection: (String) -> Unit = { replacement ->
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        if (!isPrivacyBlocked && SelectionTransforms.isMeaningfulReplacement(selectedText, replacement)) {
            val replaced = editorInstance.replaceSelectedText(selectedText, replacement)
            if (!replaced) {
                scope.launch { runCatching { context.showShortToast(selectionChangedMsg) } }
            }
        }
    }

    val barA11y = stringRes(R.string.akshar__selection__a11y_bar)
    Row(
        modifier = modifier
            .fillMaxHeight()
            .semantics { contentDescription = barA11y },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (activeAction != null) {
            SelectionBarIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringRes(R.string.akshar__selection__back),
                palette = palette,
                onClick = {
                    inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                    activeAction = null
                },
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .florisHorizontalScroll(showScrollbar = false)
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (activeAction) {
                null -> {
                    for (action in SelectionAction.ordered) {
                        SelectionChip(
                            label = selectionActionLabel(action),
                            icon = selectionActionIcon(action),
                            palette = palette,
                            onClick = {
                                inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                                activeAction = action
                            },
                        )
                    }
                }

                SelectionAction.STICKER -> {
                    val stickerText = remember(selectedText) { SelectionTransforms.stickerText(selectedText) }
                    val previewText = SelectionTransforms.previewLabel(stickerText, maxChars = 14)
                    for (style in NepaliStickerStyle.entries) {
                        val a11y = stringRes(
                            R.string.akshar__selection__send_sticker_a11y,
                            "style" to style.labelEn,
                        )
                        StickerStyleChip(
                            text = previewText,
                            style = style,
                            contentDescription = a11y,
                            onClick = {
                                inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                                scope.launch {
                                    NepaliStickerSender.sendWithFeedback(
                                        context = context,
                                        editorInstance = editorInstance,
                                        stickerId = NepaliStickerPacks.CUSTOM_STICKER_ID,
                                        text = stickerText,
                                        subtitle = "",
                                        style = style,
                                        isPrivacyBlocked = isPrivacyBlocked,
                                    )
                                }
                            },
                        )
                    }
                }

                SelectionAction.STYLE -> {
                    val options by produceState(
                        emptyList<Pair<StylishTextStyle, String>>(),
                        selectedText,
                    ) {
                        value = withContext(Dispatchers.Default) { SelectionTransforms.styleOptions(selectedText) }
                    }
                    if (options.isEmpty()) {
                        SelectionHint(text = stringRes(R.string.akshar__selection__style_unavailable), palette = palette)
                    } else {
                        for ((style, converted) in options) {
                            ReplacementChip(
                                caption = style.displayName,
                                value = converted,
                                palette = palette,
                                onClick = { replaceSelection(converted) },
                            )
                        }
                    }
                }

                SelectionAction.TRANSLATE -> {
                    val directionLabel = when (translateDirection) {
                        TranslationDirection.AUTO -> stringRes(R.string.akshar__translate__direction_auto)
                        TranslationDirection.NEPALI_TO_ENGLISH -> stringRes(R.string.akshar__translate__direction_ne_en)
                        TranslationDirection.ENGLISH_TO_NEPALI -> stringRes(R.string.akshar__translate__direction_en_ne)
                    }
                    SelectionChip(
                        label = directionLabel,
                        icon = Icons.Default.SwapHoriz,
                        palette = palette,
                        onClick = {
                            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                            translateDirection = SelectionTransforms.nextTranslationDirection(translateDirection)
                        },
                    )
                    val replacement by produceState<String?>(
                        null,
                        selectedText,
                        translateDirection,
                        isPrivacyBlocked,
                    ) {
                        value = null
                        value = withContext(Dispatchers.Default) {
                            val result = SelectionTransforms.translate(
                                engine = AksharTranslationRegistry.defaultEngine,
                                text = selectedText,
                                direction = translateDirection,
                                isSensitiveField = isPrivacyBlocked,
                                isIncognitoSession = isPrivacyBlocked,
                            )
                            SelectionTransforms.translationReplacement(result)
                        }
                    }
                    val translated = replacement
                    if (translated == null) {
                        SelectionHint(text = stringRes(R.string.akshar__selection__translate_not_found), palette = palette)
                    } else {
                        ReplacementChip(
                            caption = stringRes(R.string.akshar__selection__tap_to_replace),
                            value = translated,
                            palette = palette,
                            onClick = { replaceSelection(translated) },
                        )
                    }
                }

                SelectionAction.CONVERT -> {
                    val directionLabel = when (convertDirection) {
                        PreetiConvertDirection.PREETI_TO_UNICODE -> stringRes(R.string.akshar__selection__convert_preeti_to_unicode)
                        PreetiConvertDirection.UNICODE_TO_PREETI -> stringRes(R.string.akshar__selection__convert_unicode_to_preeti)
                    }
                    SelectionChip(
                        label = directionLabel,
                        icon = Icons.Default.SwapHoriz,
                        palette = palette,
                        onClick = {
                            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                            convertDirection = convertDirection.toggled()
                        },
                    )
                    val converted by produceState(
                        "",
                        selectedText,
                        convertDirection,
                    ) {
                        value = ""
                        value = withContext(Dispatchers.Default) {
                            runCatching { SelectionTransforms.convert(selectedText, convertDirection) }.getOrDefault("")
                        }
                    }
                    if (SelectionTransforms.isMeaningfulReplacement(selectedText, converted)) {
                        ReplacementChip(
                            caption = stringRes(R.string.akshar__selection__tap_to_replace),
                            value = converted,
                            palette = palette,
                            onClick = { replaceSelection(converted) },
                        )
                    }
                }
            }
        }
        SelectionBarIconButton(
            icon = Icons.Default.Close,
            contentDescription = stringRes(R.string.akshar__selection__dismiss),
            palette = palette,
            onClick = {
                inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                activeAction = null
                onDismiss()
            },
        )
    }
}

@Composable
private fun selectionActionLabel(action: SelectionAction): String {
    return when (action) {
        SelectionAction.STICKER -> stringRes(R.string.akshar__selection__sticker)
        SelectionAction.STYLE -> stringRes(R.string.akshar__selection__style)
        SelectionAction.TRANSLATE -> stringRes(R.string.akshar__selection__translate)
        SelectionAction.CONVERT -> stringRes(R.string.akshar__selection__convert)
    }
}

private fun selectionActionIcon(action: SelectionAction): ImageVector {
    return when (action) {
        SelectionAction.STICKER -> Icons.Default.Image
        SelectionAction.STYLE -> Icons.Default.TextFields
        SelectionAction.TRANSLATE -> Icons.Default.Translate
        SelectionAction.CONVERT -> Icons.AutoMirrored.Filled.CompareArrows
    }
}

@Composable
private fun SelectionChip(
    label: String,
    icon: ImageVector,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = lerp(palette.surface, palette.accent, 0.08f),
        contentColor = palette.onSurface,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = label
            role = Role.Button
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                color = palette.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ReplacementChip(
    caption: String,
    value: String,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    val a11y = stringRes(R.string.akshar__selection__replace_a11y, "text" to value)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = palette.accent,
        contentColor = palette.onAccent,
        modifier = Modifier
            .widthIn(max = 260.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = a11y
                role = Role.Button
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = caption,
                color = palette.onAccent.copy(alpha = 0.82f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = SelectionTransforms.previewLabel(value),
                color = palette.onAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StickerStyleChip(
    text: String,
    style: NepaliStickerStyle,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val description = contentDescription
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(style.bgTopArgb),
        border = BorderStroke(1.5.dp, Color(style.borderArgb)),
        modifier = Modifier.semantics(mergeDescendants = true) {
            this.contentDescription = description
            role = Role.Button
        },
    ) {
        Text(
            text = text,
            color = Color(style.textArgb),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SelectionHint(text: String, palette: UtilitiesPalette) {
    Text(
        text = text,
        color = palette.muted,
        fontSize = 12.sp,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SelectionBarIconButton(
    icon: ImageVector,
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
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

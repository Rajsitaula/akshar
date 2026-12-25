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

package dev.patrickgold.florisboard.ime.utilities

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.editor.EditorInstance
import dev.patrickgold.florisboard.ime.smartbar.SelectionActionsPolicy
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.android.showShortToast
import org.florisboard.lib.compose.florisVerticalScroll
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggButton
import org.florisboard.lib.snygg.ui.SnyggText

/**
 * Outcome of one offline sticker send attempt.
 */
enum class StickerSendOutcome {
    SENT,
    PRIVACY_BLOCKED,
    UNSUPPORTED_APP,
    RENDER_FAILED;

    /** User-facing feedback string for this outcome, or `null` when no toast is needed. */
    val feedbackRes: Int?
        get() = when (this) {
            SENT -> null
            PRIVACY_BLOCKED -> R.string.akshar__stickers__privacy_blocked
            UNSUPPORTED_APP -> R.string.akshar__stickers__unsupported_app
            RENDER_FAILED -> R.string.akshar__stickers__send_failed
        }
}

private enum class StickerPanelMode {
    CHARACTERS,
    MOMO_COUPLE,
    ART_TEXT,
}

/** Narrowest character or Momo Couple tile: four per row on a typical phone, three on small ones. */
private val CharacterTileMinWidth = 84.dp

/** Narrowest artistic text tile: four per row even on small phones. */
private val ArtTextTileMinWidth = 76.dp

/**
 * Shared, 100% offline sticker send pipeline used by the Emoji / Media panel Stickers tab and the
 * Smartbar Selection Actions bar.
 *
 * 1. Refuses immediately in password / PIN / sensitive / Incognito editors.
 * 2. Asks the host editor which sticker formats it takes ([EditorInstance.stickerDeliveryPlan]) and
 *    tries them best first, rendering each one only when it is needed:
 *    - In WhatsApp chat boxes, a **real WhatsApp sticker** (`image/webp.wasticker`): a looping
 *      animated WebP when [preferAnimated] is `true`, and a still WebP otherwise or when the
 *      animated one cannot be made.
 *    - A looping transparent **Animated GIF (`image/gif`)** when [preferAnimated] is `true` and the
 *      host app supports animated GIFs (`image/gif`, the image wildcard or the any-type wildcard).
 *    - A crisp transparent **Static PNG (`image/png`)** in static-only apps, which is also the
 *      fallback when an app rejects the GIF at commit time.
 * 3. Renders strictly off the main thread (`Dispatchers.Default`).
 */
object NepaliStickerSender {
    suspend fun send(
        context: Context,
        editorInstance: EditorInstance,
        stickerId: String,
        text: String,
        subtitle: String,
        style: NepaliStickerStyle,
        isPrivacyBlocked: Boolean,
        preferAnimated: Boolean = true,
    ): StickerSendOutcome {
        if (isPrivacyBlocked) return StickerSendOutcome.PRIVACY_BLOCKED
        val plan = editorInstance.stickerDeliveryPlan(preferAnimated = preferAnimated)
        return deliver(editorInstance, plan, description = text) { format ->
            NepaliStickerRenderer.renderForDelivery(
                context = context,
                stickerId = stickerId,
                rawText = text,
                subtitle = subtitle,
                style = style,
                format = format,
            )
        }
    }

    /**
     * Sends one of the 116 artistic Devanagari text-only stickers: a real sticker in WhatsApp, an
     * animated GIF in other apps that take one and a static transparent PNG in static-only apps.
     */
    suspend fun sendArtText(
        context: Context,
        editorInstance: EditorInstance,
        sticker: NepaliArtTextSticker,
        isPrivacyBlocked: Boolean,
        preferAnimated: Boolean = true,
    ): StickerSendOutcome {
        if (isPrivacyBlocked) return StickerSendOutcome.PRIVACY_BLOCKED
        val plan = editorInstance.stickerDeliveryPlan(preferAnimated = preferAnimated)
        return deliver(editorInstance, plan, description = sticker.text) { format ->
            NepaliStickerRenderer.renderArtTextForDelivery(context = context, sticker = sticker, format = format)
        }
    }

    /**
     * Sends a picture another part of the keyboard draws (a blend of Emoji Studio) through the same
     * steps as every sticker: [render] is asked for each format the host app takes, best first and
     * off the main thread, until the app accepts one. Still formats only.
     */
    suspend fun sendRendered(
        editorInstance: EditorInstance,
        description: String,
        isPrivacyBlocked: Boolean,
        render: (StickerDeliveryFormat) -> Uri?,
    ): StickerSendOutcome {
        if (isPrivacyBlocked) return StickerSendOutcome.PRIVACY_BLOCKED
        val plan = editorInstance.stickerDeliveryPlan(preferAnimated = false)
        return deliver(editorInstance, plan, description, render)
    }

    /** Sends a sticker and shows a short toast for any outcome other than [StickerSendOutcome.SENT]. */
    suspend fun sendWithFeedback(
        context: Context,
        editorInstance: EditorInstance,
        stickerId: String,
        text: String,
        subtitle: String,
        style: NepaliStickerStyle,
        isPrivacyBlocked: Boolean,
        preferAnimated: Boolean = true,
    ): StickerSendOutcome {
        val outcome = send(
            context = context,
            editorInstance = editorInstance,
            stickerId = stickerId,
            text = text,
            subtitle = subtitle,
            style = style,
            isPrivacyBlocked = isPrivacyBlocked,
            preferAnimated = preferAnimated,
        )
        val res = outcome.feedbackRes
        if (res != null) {
            runCatching { context.showShortToast(context.getString(res)) }
        }
        return outcome
    }

    /** Sends an artistic text-only sticker with toast feedback on failure/unsupported app. */
    suspend fun sendArtTextWithFeedback(
        context: Context,
        editorInstance: EditorInstance,
        sticker: NepaliArtTextSticker,
        isPrivacyBlocked: Boolean,
        preferAnimated: Boolean = true,
    ): StickerSendOutcome {
        val outcome = sendArtText(
            context = context,
            editorInstance = editorInstance,
            sticker = sticker,
            isPrivacyBlocked = isPrivacyBlocked,
            preferAnimated = preferAnimated,
        )
        val res = outcome.feedbackRes
        if (res != null) {
            runCatching { context.showShortToast(context.getString(res)) }
        }
        return outcome
    }

    /**
     * Renders the formats of [plan] in order and commits each one until the host app accepts it.
     * Returns [StickerSendOutcome.UNSUPPORTED_APP] when the app takes none of them (or [plan] is
     * empty) and [StickerSendOutcome.RENDER_FAILED] when none of them could be rendered.
     */
    private suspend fun deliver(
        editorInstance: EditorInstance,
        plan: List<StickerDeliveryFormat>,
        description: String,
        render: (StickerDeliveryFormat) -> Uri?,
    ): StickerSendOutcome {
        if (plan.isEmpty()) return StickerSendOutcome.UNSUPPORTED_APP
        var renderedAny = false
        for (format in plan) {
            val uri = withContext(Dispatchers.Default) {
                runCatching { render(format) }.getOrNull()
            } ?: continue
            renderedAny = true
            if (commitOnMain(editorInstance, uri, format.mimeType, description)) return StickerSendOutcome.SENT
        }
        return if (renderedAny) StickerSendOutcome.UNSUPPORTED_APP else StickerSendOutcome.RENDER_FAILED
    }

    private suspend fun commitOnMain(
        editorInstance: EditorInstance,
        uri: Uri,
        mimeType: String,
        description: String,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        runCatching {
            editorInstance.commitStickerContent(
                uri = uri,
                mimeType = mimeType,
                description = description,
            )
        }.getOrDefault(false)
    }
}

/**
 * Stickers tab of the Emoji / Media panel:
 * - **Characters:** 24 Viber-style illustrated Nepali character stickers (animated GIF in supported
 *   apps, transparent static die-cut PNG in static-only apps).
 * - **Artistic Text:** 116 sculpted Devanagari calligraphy / brush / poster text-only stickers
 *   (animated GIF or static PNG).
 * - **Custom Text-to-Sticker:** quick offline comic speech-bubble sticker from selected/composing/clipboard text.
 *
 * In WhatsApp every sticker goes out as a real WhatsApp sticker instead (see [NepaliStickerSender]).
 * Tiles sit in grids whose columns stretch to the panel width and use the keyboard theme's colours.
 */
@Composable
fun NepaliStickersPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val clipboardManager by context.clipboardManager()
    val scope = rememberCoroutineScope()

    val primaryClip by clipboardManager.primaryClipFlow.collectAsState()
    val activeContent by editorInstance.activeContentFlow.collectAsState()
    val activeInfo by editorInstance.activeInfoFlow.collectAsState()
    val activeState by keyboardManager.activeState.collectAsState()

    val isPasswordField = remember(activeInfo, activeState.keyVariation) {
        activeState.keyVariation == KeyVariation.PASSWORD ||
            SelectionActionsPolicy.isPasswordVariation(activeInfo.inputAttributes.variation)
    }
    val isPrivacyBlocked = isPasswordField || activeState.isIncognitoMode ||
        activeInfo.imeOptions.flagNoPersonalizedLearning

    val hostSupportsAnimated = remember(activeInfo) {
        editorInstance.supportedStickerDeliveryFormat(preferAnimated = true)?.isAnimated == true
    }
    var preferAnimated by remember { mutableStateOf(true) }
    val effectiveAnimated = preferAnimated && hostSupportsAnimated

    // Safe custom sticker text: selected text, composing text, or a non-sensitive clipboard text.
    val safeSourceText = remember(
        activeContent.selectedText,
        activeContent.composingText,
        primaryClip,
        isPrivacyBlocked,
    ) {
        if (isPrivacyBlocked) {
            ""
        } else {
            when {
                activeContent.selectedText.isNotBlank() -> activeContent.selectedText
                activeContent.composingText.isNotBlank() -> activeContent.composingText
                primaryClip != null && !primaryClip!!.isSensitive -> primaryClip!!.text?.toString().orEmpty()
                else -> ""
            }
        }
    }

    val palette = rememberUtilitiesPalette()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .florisVerticalScroll()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NepaliStickersSection(
            sourceText = safeSourceText,
            isPrivacyBlocked = isPrivacyBlocked,
            preferAnimated = preferAnimated,
            effectiveAnimated = effectiveAnimated,
            hostSupportsAnimated = hostSupportsAnimated,
            onToggleAnimated = { preferAnimated = !preferAnimated },
            palette = palette,
            onSendSticker = { id, text, subtitle, style ->
                scope.launch {
                    NepaliStickerSender.sendWithFeedback(
                        context = context,
                        editorInstance = editorInstance,
                        stickerId = id,
                        text = text,
                        subtitle = subtitle,
                        style = style,
                        isPrivacyBlocked = isPrivacyBlocked,
                        preferAnimated = preferAnimated,
                    )
                }
            },
            onSendArtTextSticker = { artSticker ->
                scope.launch {
                    NepaliStickerSender.sendArtTextWithFeedback(
                        context = context,
                        editorInstance = editorInstance,
                        sticker = artSticker,
                        isPrivacyBlocked = isPrivacyBlocked,
                        preferAnimated = preferAnimated,
                    )
                }
            },
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NepaliStickersSection(
    sourceText: String,
    isPrivacyBlocked: Boolean,
    preferAnimated: Boolean,
    effectiveAnimated: Boolean,
    hostSupportsAnimated: Boolean,
    onToggleAnimated: () -> Unit,
    palette: UtilitiesPalette,
    onSendSticker: (id: String, text: String, subtitle: String, style: NepaliStickerStyle) -> Unit,
    onSendArtTextSticker: (NepaliArtTextSticker) -> Unit,
) {
    var mode by remember { mutableStateOf(StickerPanelMode.CHARACTERS) }
    var selectedCharCategory by remember { mutableStateOf(NepaliStickerCategory.FUNNY) }
    var selectedArtCategory by remember { mutableStateOf(ArtisticTextCategory.HYPE) }
    var selectedStyle by remember { mutableStateOf(NepaliStickerStyle.CRIMSON_FESTIVE) }

    val charStickers = remember(selectedCharCategory) {
        NepaliStickerPacks.stickersForCategory(selectedCharCategory)
    }
    val artStickers = remember(selectedArtCategory) {
        NepaliArtTextStickers.forCategory(selectedArtCategory)
    }
    val normalizedCustom = remember(sourceText) { NepaliStickerPacks.normalizeStickerText(sourceText) }
    val previewText = if (!isPrivacyBlocked && normalizedCustom.isNotEmpty()) {
        normalizedCustom
    } else {
        NepaliStickerPacks.DEFAULT_CUSTOM_SAMPLE
    }

    // Top row: scrollable pack mode tabs (Characters | Momo Couple | Art Text) + Animated/Static delivery pill
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModePill(
                label = stringRes(R.string.akshar__stickers__mode_characters),
                selected = mode == StickerPanelMode.CHARACTERS,
                palette = palette,
                onClick = { mode = StickerPanelMode.CHARACTERS },
            )
            ModePill(
                label = stringRes(R.string.akshar__stickers__mode_momo_couple),
                selected = mode == StickerPanelMode.MOMO_COUPLE,
                palette = palette,
                onClick = { mode = StickerPanelMode.MOMO_COUPLE },
            )
            ModePill(
                label = stringRes(R.string.akshar__stickers__mode_art_text),
                selected = mode == StickerPanelMode.ART_TEXT,
                palette = palette,
                onClick = { mode = StickerPanelMode.ART_TEXT },
            )
        }
        Surface(
            onClick = onToggleAnimated,
            shape = CircleShape,
            color = if (effectiveAnimated) palette.accent else palette.surface,
            contentColor = if (effectiveAnimated) palette.onAccent else palette.muted,
            border = BorderStroke(
                width = 1.dp,
                color = if (effectiveAnimated) palette.accent else palette.cardBorder,
            ),
        ) {
            Text(
                text = when {
                    !hostSupportsAnimated -> stringRes(R.string.akshar__stickers__delivery_static_auto)
                    preferAnimated -> stringRes(R.string.akshar__stickers__delivery_animated)
                    else -> stringRes(R.string.akshar__stickers__delivery_static)
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }

    when (mode) {
        StickerPanelMode.CHARACTERS -> {
            // Character categories (Funny first!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (cat in NepaliStickerCategory.entries) {
                    val isSelected = selectedCharCategory == cat
                    Surface(
                        onClick = { selectedCharCategory = cat },
                        shape = CircleShape,
                        color = if (isSelected) palette.accent else palette.surface,
                        contentColor = if (isSelected) palette.onAccent else palette.onSurface,
                        border = if (isSelected) null else BorderStroke(1.dp, palette.cardBorder),
                    ) {
                        Text(
                            text = "${cat.labelNe} / ${cat.labelEn}",
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            Text(
                text = "${stringRes(R.string.akshar__stickers__characters_title)} • " +
                    stringRes(R.string.akshar__stickers__tap_to_send),
                color = palette.muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 2.dp),
            )

            StickerGrid(
                items = charStickers,
                minCellWidth = CharacterTileMinWidth,
                equalRowHeights = true,
            ) { item, cellModifier ->
                NepaliStickerTile(
                    sticker = item,
                    palette = palette,
                    showAnimatedBadge = effectiveAnimated,
                    onClick = { onSendSticker(item.id, item.text, item.subtitle, item.defaultStyle) },
                    modifier = cellModifier,
                )
            }
        }

        StickerPanelMode.MOMO_COUPLE -> {
            Text(
                text = "${stringRes(R.string.akshar__stickers__momo_couple_title)} • " +
                    stringRes(R.string.akshar__stickers__tap_to_send),
                color = palette.muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 2.dp),
            )

            StickerGrid(
                items = NepaliStickerPacks.momoCoupleStickers,
                minCellWidth = CharacterTileMinWidth,
                equalRowHeights = true,
            ) { item, cellModifier ->
                NepaliStickerTile(
                    sticker = item,
                    palette = palette,
                    showAnimatedBadge = effectiveAnimated,
                    onClick = { onSendSticker(item.id, item.text, item.subtitle, item.defaultStyle) },
                    modifier = cellModifier,
                )
            }
        }

        StickerPanelMode.ART_TEXT -> {
            // Artistic text-only categories
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (cat in ArtisticTextCategory.entries) {
                    val isSelected = selectedArtCategory == cat
                    Surface(
                        onClick = { selectedArtCategory = cat },
                        shape = CircleShape,
                        color = if (isSelected) palette.accent else palette.surface,
                        contentColor = if (isSelected) palette.onAccent else palette.onSurface,
                        border = if (isSelected) null else BorderStroke(1.dp, palette.cardBorder),
                    ) {
                        Text(
                            text = "${cat.labelNe} / ${cat.labelEn}",
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            Text(
                text = "${stringRes(R.string.akshar__stickers__art_text_title)} • " +
                    stringRes(R.string.akshar__stickers__tap_to_send),
                color = palette.muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 2.dp),
            )

            StickerGrid(
                items = artStickers,
                minCellWidth = ArtTextTileMinWidth,
            ) { artSticker, cellModifier ->
                NepaliArtTextStickerTile(
                    sticker = artSticker,
                    palette = palette,
                    showAnimatedBadge = effectiveAnimated,
                    onClick = { onSendArtTextSticker(artSticker) },
                    modifier = cellModifier,
                )
            }
        }
    }

    // Quick custom offline text-to-sticker creator below the sticker grid
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringRes(R.string.akshar__stickers__custom_title),
                color = palette.muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (isPrivacyBlocked) {
                Text(
                    text = stringRes(R.string.akshar__stickers__privacy_blocked),
                    color = palette.muted,
                    fontSize = 11.sp,
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(selectedStyle.bgTopArgb),
                    border = BorderStroke(2.dp, Color(selectedStyle.borderArgb)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = previewText,
                        color = Color(selectedStyle.textArgb),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                if (normalizedCustom.isEmpty()) {
                    Text(
                        text = stringRes(R.string.akshar__stickers__custom_hint),
                        color = palette.muted,
                        fontSize = 11.sp,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (style in NepaliStickerStyle.entries) {
                        val isSelected = selectedStyle == style
                        Surface(
                            onClick = { selectedStyle = style },
                            shape = CircleShape,
                            color = Color(style.bgTopArgb),
                            border = BorderStroke(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) palette.accent else Color(style.borderArgb),
                            ),
                        ) {
                            Text(
                                text = style.labelEn,
                                color = Color(style.textArgb),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                SnyggButton(
                    elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                    onClick = {
                        onSendSticker(NepaliStickerPacks.CUSTOM_STICKER_ID, previewText, "", selectedStyle)
                    },
                ) {
                    SnyggText(text = stringRes(R.string.akshar__stickers__send_custom))
                }
            }
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) palette.accent else palette.subtleAccentSurface,
        contentColor = if (selected) palette.onAccent else palette.onSurface,
        border = if (selected) null else BorderStroke(1.dp, palette.cardBorder),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

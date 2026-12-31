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

import android.app.KeyguardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.UserManagerCompat
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.keyboard.InPanelSearchKeypad
import dev.patrickgold.florisboard.ime.nlp.nepali.AksharLinguisticsStore
import dev.patrickgold.florisboard.ime.smartbar.VerticalEnterTransition
import dev.patrickgold.florisboard.ime.smartbar.VerticalExitTransition
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.ime.utilities.UtilitiesPalette
import dev.patrickgold.florisboard.ime.utilities.rememberUtilitiesPalette
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.smartPhraseStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText

private const val UNDO_BANNER_DURATION_MS = 6_000L
private const val NOTICE_BANNER_DURATION_MS = 5_000L

/**
 * In-keyboard Smart Phrase panel styled like [dev.patrickgold.florisboard.ime.clipboard.ClipboardInputLayout]
 * with Material 3 Expressive tonal cards, offline search (including Roman-to-Nepali transliteration
 * off the main thread), tap-to-insert, edit, X-to-delete with Undo, and a clean empty state.
 */
@Composable
fun SmartPhrasePanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val store by context.smartPhraseStore()
    val inputFeedbackController = LocalInputFeedbackController.current
    val palette = rememberUtilitiesPalette()
    val reducedMotion = LocalReducedMotion.current

    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    val deviceLocked = !UserManagerCompat.isUserUnlocked(context) ||
        (keyguard != null && (keyguard.isDeviceLocked || keyguard.isKeyguardLocked))

    val index by store.index.collectAsState()
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var undoCandidate by remember { mutableStateOf<SmartPhrase?>(null) }
    var restoreRefusedError by remember { mutableStateOf<SmartPhraseError?>(null) }

    LaunchedEffect(deviceLocked) {
        if (!deviceLocked) {
            store.load()
        }
    }

    LaunchedEffect(undoCandidate) {
        if (undoCandidate != null) {
            delay(UNDO_BANNER_DURATION_MS)
            undoCandidate = null
        }
    }

    LaunchedEffect(restoreRefusedError) {
        if (restoreRefusedError != null) {
            delay(NOTICE_BANNER_DURATION_MS)
            restoreRefusedError = null
        }
    }

    LaunchedEffect(index.phrases.isEmpty()) {
        if (index.phrases.isEmpty() && isSearchOpen) {
            isSearchOpen = false
            searchQuery = ""
        }
    }

    val displayedPhrases by produceState(
        initialValue = index.phrases,
        index,
        isSearchOpen,
        searchQuery,
    ) {
        if (!isSearchOpen || searchQuery.isBlank()) {
            value = index.phrases
        } else {
            val currentIndex = index
            val currentQuery = searchQuery
            value = withContext(Dispatchers.Default) {
                try {
                    AksharLinguisticsStore.ensureLoaded(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Fall back to the built-in lexicon already loaded in AksharLinguisticsStore.
                }
                val transliterator = AksharLinguisticsStore.romanizedTransliterator
                SmartPhrasePanelModel.search(
                    index = currentIndex,
                    query = currentQuery,
                    transliterate = { q -> SmartPhrasePanelModel.transliterateQuery(q, transliterator) },
                )
            }
        }
    }

    val onInsertPhrase: (SmartPhrase) -> Unit = { phrase ->
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        editorInstance.insertSmartPhrase(phrase.text)
        keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
    }

    val onEditPhrase: (SmartPhrase) -> Unit = { phrase ->
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        SmartPhraseEditor.open(context, SmartPhraseEditRequest.Edit(phrase.id))
    }

    val onDeletePhrase: (SmartPhrase) -> Unit = { phrase ->
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        scope.launch {
            val deleted = store.delete(phrase.id)
            if (deleted != null) {
                restoreRefusedError = null
                undoCandidate = deleted
            }
        }
    }

    val onUndoDelete: () -> Unit = {
        val target = undoCandidate
        if (target != null) {
            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
            undoCandidate = null
            scope.launch {
                val restored = store.restore(target)
                if (restored is SmartPhraseResult.Refused) {
                    restoreRefusedError = restored.error
                }
            }
        }
    }

    val onAddPhrase: () -> Unit = {
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        SmartPhraseEditor.open(context, SmartPhraseEditRequest.New())
    }

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        if (isSearchOpen && !deviceLocked) {
            SmartPhraseSearchHeader(
                query = searchQuery,
                palette = palette,
                onClear = { searchQuery = "" },
                onClose = {
                    isSearchOpen = false
                    searchQuery = ""
                },
            )
        } else {
            SmartPhraseHeaderRow(
                deviceLocked = deviceLocked,
                canSearch = !deviceLocked && index.phrases.isNotEmpty(),
                onBack = { keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT },
                onSearch = { isSearchOpen = true },
                onAdd = onAddPhrase,
            )
        }

        SnyggColumn(
            elementName = FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            if (deviceLocked) {
                SmartPhraseLockedView(palette = palette)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    val hasBottomBanner = undoCandidate != null || restoreRefusedError != null
                    when {
                        index.phrases.isEmpty() -> {
                            SmartPhraseEmptyView(
                                palette = palette,
                                hasBottomBanner = hasBottomBanner,
                                onAdd = onAddPhrase,
                            )
                        }
                        displayedPhrases.isEmpty() -> {
                            SmartPhraseSearchEmptyView(palette = palette)
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 10.dp,
                                    end = 10.dp,
                                    top = 6.dp,
                                    bottom = if (hasBottomBanner) 56.dp else 8.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(displayedPhrases, key = { it.id }) { phrase ->
                                    SmartPhraseRow(
                                        phrase = phrase,
                                        palette = palette,
                                        onInsert = { onInsertPhrase(phrase) },
                                        onEdit = { onEditPhrase(phrase) },
                                        onDelete = { onDeletePhrase(phrase) },
                                    )
                                }
                            }
                        }
                    }

                    SmartPhraseBannerOverlay(
                        undoCandidate = undoCandidate,
                        restoreRefusedError = restoreRefusedError,
                        reducedMotion = reducedMotion,
                        palette = palette,
                        onUndo = onUndoDelete,
                        onDismissUndo = { undoCandidate = null },
                        onDismissNotice = { restoreRefusedError = null },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }

                if (isSearchOpen) {
                    InPanelSearchKeypad(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartPhraseBannerOverlay(
    undoCandidate: SmartPhrase?,
    restoreRefusedError: SmartPhraseError?,
    reducedMotion: Boolean,
    palette: UtilitiesPalette,
    onUndo: () -> Unit,
    onDismissUndo: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val enter = if (reducedMotion) EnterTransition.None else VerticalEnterTransition
    val exit = if (reducedMotion) ExitTransition.None else VerticalExitTransition
    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = undoCandidate != null,
            enter = enter,
            exit = exit,
        ) {
            undoCandidate?.let { deleted ->
                SmartPhraseUndoBanner(
                    deletedPhrase = deleted,
                    palette = palette,
                    onUndo = onUndo,
                    onDismiss = onDismissUndo,
                )
            }
        }
        AnimatedVisibility(
            visible = undoCandidate == null && restoreRefusedError != null,
            enter = enter,
            exit = exit,
        ) {
            restoreRefusedError?.let { refused ->
                SmartPhraseNoticeBanner(
                    message = smartPhraseRestoreRefusedMessage(refused),
                    palette = palette,
                    onDismiss = onDismissNotice,
                )
            }
        }
    }
}

@Composable
internal fun SmartPhraseHeaderRow(
    deviceLocked: Boolean,
    canSearch: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
) {
    val backA11y = stringRes(R.string.akshar__a11y__back_to_keyboard)
    val searchA11y = stringRes(R.string.akshar__smart_phrase__search)
    val addA11y = stringRes(R.string.akshar__smart_phrase__add_title)
    val sizeModifier = Modifier
        .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
        .aspectRatio(1f)

    SnyggRow(
        elementName = FlorisImeUi.ClipboardHeader.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.smartbarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggIconButton(
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
            onClick = onBack,
            modifier = sizeModifier.semantics { contentDescription = backA11y },
        ) {
            SnyggIcon(imageVector = Icons.AutoMirrored.Filled.ArrowBack)
        }
        SnyggIcon(
            elementName = FlorisImeUi.ClipboardHeaderText.elementName,
            imageVector = Icons.Default.Bolt,
            modifier = Modifier.padding(end = 4.dp).size(18.dp),
        )
        SnyggText(
            elementName = FlorisImeUi.ClipboardHeaderText.elementName,
            modifier = Modifier.weight(1f),
            text = stringRes(R.string.akshar__smart_phrase__title),
        )
        SnyggIconButton(
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
            onClick = onSearch,
            modifier = sizeModifier.semantics { contentDescription = searchA11y },
            enabled = canSearch,
        ) {
            SnyggIcon(imageVector = Icons.Default.Search)
        }
        SnyggIconButton(
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
            onClick = onAdd,
            modifier = sizeModifier.semantics { contentDescription = addA11y },
            enabled = !deviceLocked,
        ) {
            SnyggIcon(imageVector = Icons.Default.Add)
        }
    }
}

@Composable
private fun SmartPhraseSearchHeader(
    query: String,
    palette: UtilitiesPalette,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    val closeA11y = stringRes(R.string.akshar__smart_phrase__search_close)
    val clearA11y = stringRes(R.string.akshar__smart_phrase__search_clear)
    val sizeModifier = Modifier
        .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
        .aspectRatio(1f)

    SnyggRow(
        elementName = FlorisImeUi.ClipboardHeader.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.smartbarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggIconButton(
            elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
            onClick = onClose,
            modifier = sizeModifier.semantics { contentDescription = closeA11y },
        ) {
            SnyggIcon(imageVector = Icons.AutoMirrored.Filled.ArrowBack)
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.cardBorder),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
        ) {
            Text(
                text = query.ifEmpty { stringRes(R.string.akshar__smart_phrase__search_placeholder) },
                color = if (query.isEmpty()) palette.muted else palette.onSurface,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (query.isNotEmpty()) {
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = onClear,
                modifier = sizeModifier.semantics { contentDescription = clearA11y },
            ) {
                SnyggIcon(imageVector = Icons.Default.Close)
            }
        }
    }
}

@Composable
internal fun SmartPhraseRow(
    phrase: SmartPhrase,
    palette: UtilitiesPalette,
    onInsert: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val preview = remember(phrase.text) { SmartPhrasePanelModel.listRowPreview(phrase.text) }
    val insertA11y = stringRes(
        R.string.akshar__smart_phrase__insert_a11y,
        "phrase" to SmartPhrasePanelModel.singleLinePreview(phrase.text, maxChars = 60),
    )
    val editA11y = stringRes(R.string.akshar__smart_phrase__edit_action)
    val deleteA11y = stringRes(R.string.akshar__smart_phrase__delete_action)

    Surface(
        onClick = onInsert,
        shape = RoundedCornerShape(16.dp),
        color = palette.subtleAccentSurface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = insertA11y
                role = Role.Button
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = preview,
                    color = palette.onSurface,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    phrase.nepaliShortcut?.let { shortcut ->
                        SmartPhraseShortcutChip(text = shortcut, palette = palette)
                    }
                    phrase.romanShortcut?.let { shortcut ->
                        SmartPhraseShortcutChip(text = shortcut, palette = palette)
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                PanelActionIconButton(
                    icon = Icons.Default.Edit,
                    a11yLabel = editA11y,
                    tint = palette.onSurface,
                    onClick = onEdit,
                )
                PanelActionIconButton(
                    icon = Icons.Default.Close,
                    a11yLabel = deleteA11y,
                    tint = palette.muted,
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun SmartPhraseShortcutChip(
    text: String,
    palette: UtilitiesPalette,
) {
    Surface(
        shape = CircleShape,
        color = lerp(palette.badgeSurface, palette.accent, 0.10f),
        contentColor = palette.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = text,
                color = palette.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PanelActionIconButton(
    icon: ImageVector,
    a11yLabel: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = a11yLabel
                role = Role.Button
            }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun SmartPhraseEmptyView(
    palette: UtilitiesPalette,
    hasBottomBanner: Boolean,
    onAdd: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = 24.dp,
                end = 24.dp,
                top = 12.dp,
                bottom = if (hasBottomBanner) 56.dp else 12.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = lerp(palette.surfaceVariant, palette.accent, 0.14f),
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringRes(R.string.akshar__smart_phrase__empty_title),
            color = palette.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringRes(R.string.akshar__smart_phrase__empty_message),
            color = palette.muted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Surface(
            onClick = onAdd,
            shape = CircleShape,
            color = palette.accent,
            contentColor = palette.onAccent,
            modifier = Modifier.semantics { role = Role.Button },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringRes(R.string.akshar__smart_phrase__add_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SmartPhraseSearchEmptyView(palette: UtilitiesPalette) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringRes(R.string.akshar__smart_phrase__search_empty),
            color = palette.muted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SmartPhraseLockedView(palette: UtilitiesPalette) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringRes(R.string.akshar__smart_phrase__locked_title),
            color = palette.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringRes(R.string.akshar__smart_phrase__locked_message),
            color = palette.muted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun SmartPhraseUndoBanner(
    deletedPhrase: SmartPhrase,
    palette: UtilitiesPalette,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val preview = remember(deletedPhrase.text) {
        SmartPhrasePanelModel.singleLinePreview(deletedPhrase.text, maxChars = 28)
    }
    val dismissA11y = stringRes(R.string.akshar__smart_phrase__dismiss)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.cardBorder),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringRes(R.string.akshar__smart_phrase__deleted_banner, "phrase" to preview),
                color = palette.onSurface,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = onUndo,
                shape = CircleShape,
                color = palette.accent,
                contentColor = palette.onAccent,
                modifier = Modifier.semantics { role = Role.Button },
            ) {
                Text(
                    text = stringRes(R.string.akshar__smart_phrase__undo),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            PanelActionIconButton(
                icon = Icons.Default.Close,
                a11yLabel = dismissA11y,
                tint = palette.muted,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun SmartPhraseNoticeBanner(
    message: String,
    palette: UtilitiesPalette,
    onDismiss: () -> Unit,
) {
    val dismissA11y = stringRes(R.string.akshar__smart_phrase__dismiss)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = message,
                color = palette.onSurface,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            PanelActionIconButton(
                icon = Icons.Default.Close,
                a11yLabel = dismissA11y,
                tint = palette.muted,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun smartPhraseRestoreRefusedMessage(error: SmartPhraseError): String = when (error) {
    is SmartPhraseError.ShortcutTaken -> stringRes(
        R.string.akshar__smart_phrase__restore_refused_taken,
        "phrase" to SmartPhrasePanelModel.singleLinePreview(error.owner.text, maxChars = 32),
    )
    else -> stringRes(R.string.akshar__smart_phrase__restore_refused)
}

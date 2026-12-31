/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

package dev.patrickgold.florisboard.ime.media.emoji

import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.emoji2.text.EmojiCompat
import androidx.emoji2.widget.EmojiTextView
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.launch
import org.florisboard.lib.android.AndroidKeyguardManager
import org.florisboard.lib.android.showShortToast
import org.florisboard.lib.android.systemService
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.florisScrollbar
import org.florisboard.lib.compose.header
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggChip
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery
import kotlin.math.ceil

private val EmojiCategoryValues = EmojiCategory.entries
private val EmojiBaseWidth = 42.dp
private val EmojiDefaultFontSize = 22.sp

private val VariantsTriangleShapeLtr = GenericShape { size, _ ->
    moveTo(x = size.width, y = 0f)
    lineTo(x = size.width, y = size.height)
    lineTo(x = 0f, y = size.height)
}

private val VariantsTriangleShapeRtl = GenericShape { size, _ ->
    moveTo(x = 0f, y = 0f)
    lineTo(x = size.width, y = size.height)
    lineTo(x = 0f, y = size.height)
}

data class EmojiMappingForView(
    val pinned: List<EmojiSet>,
    val recent: List<EmojiSet>,
    val simple: List<EmojiSet>,
)

@Composable
fun EmojiPaletteView(
    fullEmojiMappings: EmojiData,
    modifier: Modifier = Modifier,
) {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val editorInstance by context.editorInstance()
    val keyboardManager by context.keyboardManager()
    val nlpManager by context.nlpManager()

    val activeEditorInfo by editorInstance.activeInfoFlow.collectAsState()
    val systemFontPaint = remember(Typeface.DEFAULT) {
        Paint().apply {
            typeface = Typeface.DEFAULT
        }
    }
    val metadataVersion = activeEditorInfo.emojiCompatMetadataVersion
    val replaceAll = activeEditorInfo.emojiCompatReplaceAll
    val emojiCompatInstance by FlorisEmojiCompat.getAsFlow(replaceAll).collectAsState()
    val emojiMappings = remember(emojiCompatInstance, fullEmojiMappings, metadataVersion, systemFontPaint) {
        fullEmojiMappings.byCategory.mapValues { (_, emojiSetList) ->
            emojiSetList.mapNotNull { emojiSet ->
                emojiSet.emojis.filter { emoji ->
                    emojiCompatInstance?.getEmojiMatch(emoji.value, metadataVersion) == EmojiCompat.EMOJI_SUPPORTED ||
                        systemFontPaint.hasGlyph(emoji.value)
                }.let { if (it.isEmpty()) null else EmojiSet(it) }
            }
        }
    }
    val androidKeyguardManager = remember { context.systemService(AndroidKeyguardManager::class) }

    val deviceLocked = androidKeyguardManager.let { it.isDeviceLocked || it.isKeyguardLocked }

    val preferredSkinTone by prefs.emoji.preferredSkinTone.collectAsState()
    val emojiHistoryEnabled by prefs.emoji.historyEnabled.collectAsState()

    var activeCategory by remember(emojiHistoryEnabled) {
        if (emojiHistoryEnabled) {
            mutableStateOf(EmojiCategory.RECENTLY_USED)
        } else {
            mutableStateOf(EmojiCategory.SMILEYS_EMOTION)
        }
    }
    var recentlyUsedVersion by remember { mutableIntStateOf(0) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var nepaliSearchEngine by remember { mutableStateOf(AksharEmojiSearchStore.engine) }
    val activeContent by editorInstance.activeContentFlow.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        nepaliSearchEngine = AksharEmojiSearchStore.ensureLoaded(context)
    }

    @Composable
    fun GridHeader(text: String) {
        SnyggText(
            elementName = FlorisImeUi.MediaEmojiSubheader.elementName,
            text = text,
        )
    }

    @Composable
    fun EmojiKeyWrapper(
        emojiSet: EmojiSet,
        glyphSize: TextUnit,
        isPinned: Boolean = false,
        isRecent: Boolean = false,
    ) {
        EmojiKey(
            emojiSet = emojiSet,
            emojiCompatInstance = emojiCompatInstance,
            preferredSkinTone = preferredSkinTone,
            glyphSize = glyphSize,
            isPinned = isPinned,
            isRecent = isRecent,
            onEmojiInput = { emoji ->
                keyboardManager.inputEventDispatcher.sendDownUp(emoji)
                if (nlpManager.currentPrivacyDecision().canLearn) {
                    scope.launch {
                        EmojiHistoryHelper.markEmojiUsed(prefs, emoji)
                    }
                }
            },
            onHistoryAction = {
                recentlyUsedVersion++
            },
        )
    }

    fun calculatePageNumbers(): Int {
        return when {
            !emojiHistoryEnabled -> EmojiCategoryValues.size - 1
            else -> EmojiCategoryValues.size
        }
    }

    fun pageNumberToCategory(pageNumber: Int): EmojiCategory {
        return when {
            !emojiHistoryEnabled -> EmojiCategoryValues[pageNumber + 1]
            else -> EmojiCategoryValues[pageNumber]
        }
    }

    fun categoryToPageNumber(category: EmojiCategory): Int {
        return if (emojiHistoryEnabled) {
            EmojiCategoryValues.indexOf(category)
        } else {
            EmojiCategoryValues.indexOf(category) - 1
        }
    }


    @Composable
    fun EmojiCategoriesTabRow(
        activeCategory: EmojiCategory,
        onCategoryChange: (EmojiCategory) -> Unit,
    ) {
        val inputFeedbackController = LocalInputFeedbackController.current
        val selectedTabIndex = categoryToPageNumber(activeCategory)
        val style = rememberSnyggThemeQuery(FlorisImeUi.MediaEmojiTab.elementName)
        PrimaryTabRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            selectedTabIndex = selectedTabIndex,
            containerColor = Color.Transparent,
            contentColor = style.foreground(),
            indicator = {
                val style = rememberSnyggThemeQuery(
                    elementName = FlorisImeUi.MediaEmojiTab.elementName,
                    selector = SnyggSelector.FOCUS,
                )
                TabRowDefaults.PrimaryIndicator(
                    Modifier.tabIndicatorOffset(selectedTabIndex),
                    height = 4.dp,
                    color = style.foreground(),
                )
            },
        ) {
            for (category in EmojiCategoryValues) {
                if (category == EmojiCategory.RECENTLY_USED && !emojiHistoryEnabled) {
                    continue
                }
                val categoryLabel = stringRes(
                    when (category) {
                        EmojiCategory.RECENTLY_USED -> R.string.akshar__a11y__emoji_category_recently_used
                        EmojiCategory.SMILEYS_EMOTION -> R.string.emoji__category__smileys_emotion
                        EmojiCategory.PEOPLE_BODY -> R.string.emoji__category__people_body
                        EmojiCategory.ANIMALS_NATURE -> R.string.emoji__category__animals_nature
                        EmojiCategory.FOOD_DRINK -> R.string.emoji__category__food_drink
                        EmojiCategory.TRAVEL_PLACES -> R.string.emoji__category__travel_places
                        EmojiCategory.ACTIVITIES -> R.string.emoji__category__activities
                        EmojiCategory.OBJECTS -> R.string.emoji__category__objects
                        EmojiCategory.SYMBOLS -> R.string.emoji__category__symbols
                        EmojiCategory.FLAGS -> R.string.emoji__category__flags
                    }
                )
                Tab(
                    onClick = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        onCategoryChange(category)
                    },
                    selected = activeCategory == category,
                    icon = { SnyggIcon(
                        elementName = FlorisImeUi.MediaEmojiTab.elementName,
                        selector = if (activeCategory == category) SnyggSelector.FOCUS else SnyggSelector.NONE,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                        imageVector = category.icon(),
                        contentDescription = categoryLabel,
                    ) },
                )
            }
        }
    }

    Column(
        modifier = modifier
    ) {
        if (isSearchOpen) {
            OfflineNepaliEmojiSearchView(
                engine = nepaliSearchEngine,
                query = searchQuery,
                composingHint = activeContent.composingText,
                emojiCompatInstance = emojiCompatInstance,
                onQueryChange = { searchQuery = it },
                onClose = {
                    isSearchOpen = false
                    searchQuery = ""
                },
                onEmojiSelect = { emoji ->
                    keyboardManager.inputEventDispatcher.sendDownUp(emoji)
                    if (nlpManager.currentPrivacyDecision().canLearn) {
                        scope.launch {
                            EmojiHistoryHelper.markEmojiUsed(prefs, emoji)
                        }
                        recentlyUsedVersion++
                    }
                },
            )
        } else {
            val pagerState = rememberPagerState(
                pageCount = { calculatePageNumbers() }
            )

            // Reset the pager to the first page when emojiHistory is enabled
            LaunchedEffect(emojiHistoryEnabled) {
                pagerState.animateScrollToPage(0)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(FlorisImeSizing.smartbarHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val searchOpenA11y = stringRes(R.string.akshar__emoji_search__open)
                SnyggIconButton(
                    elementName = FlorisImeUi.MediaEmojiTab.elementName,
                    onClick = { isSearchOpen = true },
                    modifier = Modifier
                        .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                        .aspectRatio(1f)
                        .semantics {
                            contentDescription = searchOpenA11y
                            role = Role.Button
                        },
                ) {
                    SnyggIcon(
                        elementName = FlorisImeUi.MediaEmojiTab.elementName,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    EmojiCategoriesTabRow(
                        activeCategory = activeCategory,
                        onCategoryChange = { category ->
                            activeCategory = category
                            scope.launch { pagerState.animateScrollToPage(categoryToPageNumber(activeCategory)) }
                        },
                    )
                }
            }
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // Akshar: larger emoji grid (~7 per row on 360-392dp phones, ~8 on 400-412dp phones)
                val gridSpec = remember(maxWidth) { EmojiGridSizing.compute(maxWidth.value) }
                val density = LocalDensity.current
                val glyphSize = remember(gridSpec, density) {
                    with(density) { gridSpec.glyphSizeDp.dp.toSp() }
                }
                HorizontalPager(pagerState, beyondViewportPageCount = 1) { page ->
                    // Every page needs its own lazyGridState in order to scroll correctly
                    val lazyGridState = rememberLazyGridState()

                    // Update the lazyGridState and active category on scroll
                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.currentPage }.collect { page ->
                            lazyGridState.scrollToItem(0)
                            activeCategory = pageNumberToCategory(page)
                            recentlyUsedVersion++
                        }
                    }

                    val category = pageNumberToCategory(page)
                    val emojiMapping = if (category == EmojiCategory.RECENTLY_USED) {
                        // Purposely using remember here to prevent recomposition, as this would cause rapid
                        // emoji changes for the user when in recently used category.
                        remember(recentlyUsedVersion) {
                            val data = prefs.emoji.historyData.get()
                            EmojiMappingForView(
                                pinned = data.pinned.map { EmojiSet(listOf(it)) },
                                recent = data.recent.map { EmojiSet(listOf(it)) },
                                simple = emptyList(),
                            )
                        }
                    } else {
                        EmojiMappingForView(
                            pinned = emptyList(),
                            recent = emptyList(),
                            simple = emojiMappings[category]!!,
                        )
                    }

                    val isEmojiHistoryEmpty = emojiMapping.pinned.isEmpty() && emojiMapping.recent.isEmpty()
                    when (category) {
                        EmojiCategory.RECENTLY_USED if deviceLocked -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(all = 8.dp),
                            ) {
                                Text(
                                    text = stringRes(R.string.emoji__history__phone_locked_message),
                                )
                            }
                        }
                        EmojiCategory.RECENTLY_USED if isEmojiHistoryEmpty -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(all = 8.dp),
                            ) {
                                Text(
                                    text = stringRes(R.string.emoji__history__empty_message),
                                )
                                Text(
                                    modifier = Modifier.padding(top = 8.dp),
                                    text = stringRes(R.string.emoji__history__usage_tip),
                                    fontStyle = FontStyle.Italic,
                                )
                            }
                        }
                        else -> key(emojiMapping) {
                            LazyVerticalGrid(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .florisScrollbar(lazyGridState),
                                columns = GridCells.Fixed(gridSpec.columns),
                                state = lazyGridState,
                            ) {
                                if (emojiMapping.pinned.isNotEmpty()) {
                                    header("header_pinned") {
                                        GridHeader(text = stringRes(R.string.emoji__history__pinned))
                                    }
                                    items(emojiMapping.pinned) { emojiSet ->
                                        EmojiKeyWrapper(emojiSet, glyphSize = glyphSize, isPinned = true)
                                    }
                                }
                                if (emojiMapping.recent.isNotEmpty()) {
                                    header("header_recent") {
                                        GridHeader(text = stringRes(R.string.emoji__history__recent))
                                    }
                                    items(emojiMapping.recent) { emojiSet ->
                                        EmojiKeyWrapper(emojiSet, glyphSize = glyphSize, isRecent = true)
                                    }
                                }
                                if (emojiMapping.simple.isNotEmpty()) {
                                    items(emojiMapping.simple) { emojiSet ->
                                        EmojiKeyWrapper(emojiSet, glyphSize = glyphSize)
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

private val QuickEmojiSearchTopics = listOf(
    "खुसी",
    "मुटु",
    "नमस्ते",
    "नेपाल",
    "चिया",
    "हिमाल",
    "म:म",
    "दियो",
    "फूल",
    "जन्मदिन",
    "हाँसो",
    "खाना",
    "fire",
    "cake",
)

private val RomanSearchKeypadRows = listOf(
    listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
    listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
    listOf("z", "x", "c", "v", "b", "n", "m"),
)

private val DevanagariSearchKeypadRows = listOf(
    listOf("क", "ख", "ग", "च", "ज", "त", "द", "न", "प", "फ"),
    listOf("ब", "भ", "म", "य", "र", "ल", "व", "स", "ह", "अ"),
    listOf("ा", "ि", "ी", "ु", "ू", "े", "ो", "ँ", "्", ":"),
)

@Composable
private fun OfflineNepaliEmojiSearchView(
    engine: NepaliEmojiSearchEngine,
    query: String,
    composingHint: String,
    emojiCompatInstance: EmojiCompat?,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onEmojiSelect: (Emoji) -> Unit,
) {
    val inputFeedbackController = LocalInputFeedbackController.current

    val results = remember(engine, query) {
        if (query.isBlank()) {
            engine.entries.take(24).map { NepaliEmojiSearchMatch(it, 1.0) }
        } else {
            engine.search(query, maxResults = 36)
        }
    }

    SnyggColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Header search bar
        SnyggRow(
            elementName = FlorisImeUi.ClipboardHeader.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val closeA11y = stringRes(R.string.akshar__emoji_search__close)
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = onClose,
                modifier = Modifier
                    .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                    .aspectRatio(1f)
                    .semantics {
                        contentDescription = closeA11y
                        role = Role.Button
                    },
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                )
            }
            SnyggBox(
                elementName = FlorisImeUi.ClipboardItem.elementName,
                attributes = mapOf("type" to "text"),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    text = if (query.isEmpty()) {
                        stringRes(R.string.akshar__emoji_search__placeholder)
                    } else {
                        query
                    },
                    color = if (query.isEmpty()) {
                        LocalContentColor.current.copy(alpha = 0.6f)
                    } else {
                        LocalContentColor.current
                    },
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (query.isNotEmpty()) {
                val clearA11y = stringRes(R.string.akshar__emoji_search__clear)
                SnyggIconButton(
                    elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                        .aspectRatio(1f)
                        .semantics {
                            contentDescription = clearA11y
                            role = Role.Button
                        },
                ) {
                    SnyggIcon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                    )
                }
            }
        }

        // Quick topic chips (shown when query is blank) or active composing word shortcut
        val trimmedComposing = composingHint.trim()
        if (query.isBlank() || (trimmedComposing.isNotEmpty() && trimmedComposing != query)) {
            SnyggRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .florisHorizontalScroll(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (trimmedComposing.isNotEmpty() && trimmedComposing != query) {
                    SnyggChip(
                        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                        attributes = mapOf("state" to "active"),
                        onClick = { onQueryChange(trimmedComposing) },
                        text = stringRes(R.string.akshar__emoji_search__use_typed, "word" to trimmedComposing),
                    )
                }
                if (query.isBlank()) {
                    for (topic in QuickEmojiSearchTopics) {
                        SnyggChip(
                            elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                            attributes = mapOf("state" to "inactive"),
                            onClick = { onQueryChange(topic) },
                            text = topic,
                        )
                    }
                }
            }
        }

        // Live emoji search results strip
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (results.isEmpty()) {
                SnyggText(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    text = stringRes(R.string.akshar__emoji_search__empty),
                )
            } else {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(results, key = { it.entry.emoji }) { match ->
                        val emojiObj = remember(match.entry) { match.entry.toEmoji() }
                        val emojiA11y = "${match.entry.nepaliName} ${match.entry.emoji}"
                        SnyggBox(
                            elementName = FlorisImeUi.MediaEmojiKey.elementName,
                            modifier = Modifier.widthIn(min = 48.dp, max = 74.dp),
                            clickAndSemanticsModifier = Modifier
                                .semantics(mergeDescendants = true) {
                                    contentDescription = emojiA11y
                                    role = Role.Button
                                }
                                .clickable(role = Role.Button) {
                                    inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                                    onEmojiSelect(emojiObj)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                EmojiText(
                                    text = match.entry.emoji,
                                    emojiCompatInstance = emojiCompatInstance,
                                )
                                Text(
                                    text = match.entry.nepaliName,
                                    color = LocalContentColor.current.copy(alpha = 0.72f),
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        EmojiSearchKeypad(query = query, onQueryChange = onQueryChange)
    }
}

/**
 * The compact keypad of the offline emoji search: Latin letters for Romanized Nepali and English, or
 * Devanagari. A search inside the keyboard cannot be typed with the keyboard itself, so it has its own
 * keys. Emoji Studio uses the same keypad for its two pickers.
 */
@Composable
internal fun EmojiSearchKeypad(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val inputFeedbackController = LocalInputFeedbackController.current
    var useDevanagariKeypad by remember { mutableStateOf(false) }
    val rows = if (useDevanagariKeypad) DevanagariSearchKeypadRows else RomanSearchKeypadRows
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 3.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((rowIdx, keys) in rows.withIndex()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (rowIdx == 2) {
                    SearchKeypadButton(
                        label = if (useDevanagariKeypad) "ABC" else "नेपाली",
                        modifier = Modifier.weight(1.6f),
                        onClick = { useDevanagariKeypad = !useDevanagariKeypad },
                    )
                }
                for (keyLabel in keys) {
                    SearchKeypadButton(
                        label = keyLabel,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                            onQueryChange(query + keyLabel)
                        },
                    )
                }
                if (rowIdx == 2) {
                    val backspaceDesc = stringRes(R.string.akshar__a11y__backspace)
                    SnyggBox(
                        elementName = FlorisImeUi.Key.elementName,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(32.dp),
                        clickAndSemanticsModifier = Modifier
                            .semantics {
                                contentDescription = backspaceDesc
                                role = Role.Button
                            }
                            .clickable(role = Role.Button) {
                                if (query.isNotEmpty()) {
                                    inputFeedbackController.keyPress(TextKeyData.DELETE)
                                    onQueryChange(query.dropLast(1))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        SnyggIcon(
                            modifier = Modifier.size(16.dp),
                            imageVector = Icons.AutoMirrored.Outlined.Backspace,
                            contentDescription = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchKeypadButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.Key.elementName,
        modifier = modifier.height(32.dp),
        clickAndSemanticsModifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = LocalContentColor.current,
            fontSize = if (label.length > 2) 10.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun EmojiKey(
    emojiSet: EmojiSet,
    emojiCompatInstance: EmojiCompat?,
    preferredSkinTone: EmojiSkinTone,
    glyphSize: TextUnit,
    isPinned: Boolean,
    isRecent: Boolean,
    onEmojiInput: (Emoji) -> Unit,
    onHistoryAction: () -> Unit,
) {
    val inputFeedbackController = LocalInputFeedbackController.current
    val base = emojiSet.base(withSkinTone = preferredSkinTone)
    val variations = emojiSet.variations(withoutSkinTone = preferredSkinTone)
    var showVariantsBox by remember { mutableStateOf(false) }

    SnyggBox(FlorisImeUi.MediaEmojiKey.elementName,
        modifier = Modifier
            .aspectRatio(1f)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                    },
                    onTap = {
                        onEmojiInput(base)
                    },
                    onLongPress = {
                        inputFeedbackController.keyLongPress(TextKeyData.UNSPECIFIED)
                        if (variations.isNotEmpty() || isPinned || isRecent) {
                            showVariantsBox = true
                        }
                    },
                )
            },
    ) {
        EmojiText(
            modifier = Modifier.align(Alignment.Center),
            text = base.value,
            emojiCompatInstance = emojiCompatInstance,
            fontSize = glyphSize,
        )
        if (variations.isNotEmpty() || isPinned || isRecent) {
            val style = rememberSnyggThemeQuery(FlorisImeUi.MediaEmojiKeyPopupExtendedIndicator.elementName)
            val shape = when (LocalLayoutDirection.current) {
                LayoutDirection.Ltr -> VariantsTriangleShapeLtr
                LayoutDirection.Rtl -> VariantsTriangleShapeRtl
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = (-4).dp, y = (-4).dp)
                    .size(4.dp)
                    .background(style.foreground(), shape),
            )
        }

        if (isPinned || isRecent) {
            EmojiHistoryPopup(
                emoji = base,
                visible = showVariantsBox,
                isCurrentlyPinned = isPinned,
                onHistoryAction = {
                    onHistoryAction()
                    showVariantsBox = false
                },
                onDismiss = {
                    showVariantsBox = false
                },
            )
        } else {
            EmojiVariationsPopup(
                variations = variations,
                visible = showVariantsBox,
                emojiCompatInstance = emojiCompatInstance,
                onEmojiTap = { emoji ->
                    onEmojiInput(emoji)
                    showVariantsBox = false
                },
                onDismiss = {
                    showVariantsBox = false
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmojiVariationsPopup(
    variations: List<Emoji>,
    visible: Boolean,
    emojiCompatInstance: EmojiCompat?,
    onEmojiTap: (Emoji) -> Unit,
    onDismiss: () -> Unit,
) {
    val emojiKeyHeight = FlorisImeSizing.smartbarHeight

    if (visible) {
        Popup(
            alignment = Alignment.TopCenter,
            offset = with(LocalDensity.current) {
                val y = -emojiKeyHeight * ceil(variations.size / 6f)
                IntOffset(x = 0, y = y.toPx().toInt())
            },
            onDismissRequest = onDismiss,
        ) {
            SnyggRow(
                elementName = FlorisImeUi.MediaEmojiKeyPopupBox.elementName,
                modifier = Modifier
                    .widthIn(max = EmojiBaseWidth * 6),
            ) {
                for (emoji in variations) {
                    SnyggBox(
                        elementName = FlorisImeUi.MediaEmojiKeyPopupElement.elementName,
                        modifier = Modifier
                            .pointerInput(Unit) {
                                detectTapGestures { onEmojiTap(emoji) }
                            }
                            .width(EmojiBaseWidth)
                            .height(emojiKeyHeight),
                    ) {
                        EmojiText(
                            modifier = Modifier.align(Alignment.Center),
                            text = emoji.value,
                            emojiCompatInstance = emojiCompatInstance,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmojiHistoryPopup(
    emoji: Emoji,
    visible: Boolean,
    isCurrentlyPinned: Boolean,
    onHistoryAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()
    val emojiKeyHeight = FlorisImeSizing.smartbarHeight
    val context = LocalContext.current
    val pinnedUS by prefs.emoji.historyPinnedUpdateStrategy.collectAsState()
    val recentUS by prefs.emoji.historyRecentUpdateStrategy.collectAsState()
    val showMoveLeft = isCurrentlyPinned && !pinnedUS.isAutomatic || !recentUS.isAutomatic
    val showMoveRight = isCurrentlyPinned && !pinnedUS.isAutomatic || !recentUS.isAutomatic

    @Composable
    fun Action(icon: ImageVector, action: suspend () -> Unit) {
        SnyggBox(
            elementName = FlorisImeUi.MediaEmojiKeyPopupElement.elementName,
            modifier = Modifier
                .pointerInput(Unit) {
                    detectTapGestures {
                        scope.launch {
                            action()
                            onHistoryAction()
                        }
                    }
                }
                .width(EmojiBaseWidth)
                .height(emojiKeyHeight),
        ) {
            SnyggIcon(
                modifier = Modifier.align(Alignment.Center),
                imageVector = icon,
            )
        }
    }

    val numActions = 1
    if (visible) {
        Popup(
            alignment = Alignment.TopCenter,
            offset = with(LocalDensity.current) {
                val y = -emojiKeyHeight * ceil(numActions / 6f)
                IntOffset(x = 0, y = y.toPx().toInt())
            },
            onDismissRequest = onDismiss,
        ) {
            SnyggRow(
                elementName = FlorisImeUi.MediaEmojiKeyPopupBox.elementName,
                modifier = Modifier
                    .widthIn(max = EmojiBaseWidth * 6),
            ) {
                if (isCurrentlyPinned) {
                    Action(
                        icon = Icons.Outlined.PushPin,
                        action = {
                            EmojiHistoryHelper.unpinEmoji(prefs, emoji)
                        },
                    )
                } else {
                    Action(
                        icon = Icons.Outlined.PushPin,
                        action = {
                            EmojiHistoryHelper.pinEmoji(prefs, emoji)
                        },
                    )
                }
                if (showMoveLeft) {
                    Action(
                        icon = Icons.AutoMirrored.Default.KeyboardArrowLeft,
                        action = {
                            EmojiHistoryHelper.moveEmoji(prefs, emoji, -1)
                        },
                    )
                }
                if (showMoveRight) {
                    Action(
                        icon = Icons.AutoMirrored.Default.KeyboardArrowRight,
                        action = {
                            EmojiHistoryHelper.moveEmoji(prefs, emoji, 1)
                        },
                    )
                }
                Action(
                    icon = Icons.Outlined.Delete,
                    action = {
                        EmojiHistoryHelper.removeEmoji(prefs, emoji)
                        context.showShortToast(
                            R.string.emoji__history__removal_success_message,
                            "emoji" to emoji.value,
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun EmojiText(
    text: String,
    emojiCompatInstance: EmojiCompat?,
    modifier: Modifier = Modifier,
    color: Color = Color.Black,
    fontSize: TextUnit = EmojiDefaultFontSize,
) {
    if (emojiCompatInstance != null) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                EmojiTextView(context).also {
                    it.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSize.value)
                    it.setTextColor(color.toArgb())
                }
            },
            update = { view ->
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSize.value)
                view.text = text
            },
        )
    } else {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                TextView(context).also {
                    it.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSize.value)
                    it.setTextColor(color.toArgb())
                }
            },
            update = { view ->
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSize.value)
                view.text = text
            },
        )
    }
}

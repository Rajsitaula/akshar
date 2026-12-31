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

package dev.patrickgold.florisboard.ime.media.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.media.emoji.AksharEmojiSearchStore
import dev.patrickgold.florisboard.ime.keyboard.InPanelSearchKeypad
import dev.patrickgold.florisboard.ime.smartbar.SelectionActionsPolicy
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.utilities.NepaliStickerSender
import dev.patrickgold.florisboard.ime.utilities.StickerSendOutcome
import dev.patrickgold.florisboard.ime.utilities.UtilitiesPalette
import dev.patrickgold.florisboard.ime.utilities.rememberUtilitiesPalette
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.florisboard.lib.android.showShortToast
import org.florisboard.lib.compose.stringRes

/** Most blends shown for one pair. */
private const val MAX_VARIANTS = 8

private val MixRowHeight = 82.dp
private val SlotSize = 50.dp
private val VariantSize = 74.dp
private val TileMinSize = 44.dp
private val TabRowHeight = 34.dp

/** What the lower part of the panel shows: saved blends, the Nepali presets, or one group of emoji. */
private sealed interface StudioPage {
    data object Saved : StudioPage

    data object Nepali : StudioPage

    data class Group(val group: StudioGroup) : StudioPage
}

/** The emoji whose picture stands for a group on its tab. */
private val GROUP_TABS: List<Pair<StudioGroup, String>> = listOf(
    StudioGroup.SMILEYS to "1f600",
    StudioGroup.ANIMALS to "1f436",
    StudioGroup.FOOD to "1f34e",
    StudioGroup.ACTIVITIES to "26bd",
    StudioGroup.TRAVEL to "1f680",
    StudioGroup.OBJECTS to "1f4a1",
)

/**
 * Emoji Studio tab of the Emoji / Media panel: two emoji are picked and blended into stickers.
 *
 * The top row holds the two picks and, once both are there, every blend the two give in both
 * orders; a tap sends a blend through the keyboard's sticker sender and the star keeps it. Below it
 * the emoji of the parts pack are offered by group, with the saved blends (favourites and recent
 * ones) as the first group and the keyboard's Nepali, Romanized and English emoji search beside the
 * groups. A pair without a blend is reported as such; two emoji are never shown side by side as if
 * that were a blend. Everything is computed on the phone from the parts pack in the app.
 */
@Composable
fun EmojiStudioPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs by FlorisPreferenceStore
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val scope = rememberCoroutineScope()
    val palette = rememberUtilitiesPalette()
    val inputFeedbackController = LocalInputFeedbackController.current

    val activeInfo by editorInstance.activeInfoFlow.collectAsState()
    val activeState by keyboardManager.activeState.collectAsState()
    val isPasswordField = remember(activeInfo, activeState.keyVariation) {
        activeState.keyVariation == KeyVariation.PASSWORD ||
            SelectionActionsPolicy.isPasswordVariation(activeInfo.inputAttributes.variation)
    }
    val isPrivacyBlocked = isPasswordField || activeState.isIncognitoMode ||
        activeInfo.imeOptions.flagNoPersonalizedLearning
    val acceptsStickers = remember(activeInfo) { editorInstance.acceptsImageStickers() }

    val historyEnabled by prefs.emoji.historyEnabled.collectAsState()
    val historyText by prefs.emoji.studioHistory.collectAsState()
    val history = remember(historyText) { StudioHistory.decode(historyText) }

    var index by remember { mutableStateOf<StudioIndex?>(null) }
    var search by remember { mutableStateOf<StudioSearch?>(null) }
    LaunchedEffect(Unit) {
        val loaded = EmojiStudioRepository.index(context)
        index = loaded
        // Without the keyboard's Nepali emoji words the English names of the pack still find every emoji.
        val engine = try {
            AksharEmojiSearchStore.ensureLoaded(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        search = StudioSearch(loaded) { query, limit ->
            engine?.search(query, limit)?.map { it.entry.emoji }.orEmpty()
        }
    }

    var first by remember { mutableStateOf<StudioEntry?>(null) }
    var second by remember { mutableStateOf<StudioEntry?>(null) }
    var activeSlot by remember { mutableIntStateOf(0) }
    var mixes by remember { mutableStateOf<List<StudioMix>?>(null) }
    var isUnreadable by remember { mutableStateOf(false) }
    var refused by remember(activeInfo) { mutableStateOf(false) }
    var page by remember { mutableStateOf<StudioPage>(StudioPage.Group(StudioGroup.SMILEYS)) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(first, second) {
        mixes = null
        isUnreadable = false
        val a = first
        val b = second
        if (a != null && b != null && a.id != b.id) {
            val one = EmojiStudioRepository.emoji(context, a)
            val two = EmojiStudioRepository.emoji(context, b)
            if (one == null || two == null) {
                isUnreadable = true
                mixes = emptyList()
            } else {
                mixes = EmojiStudioRepository.mixes(one, two, MAX_VARIANTS)
            }
        }
    }

    fun pick(entry: StudioEntry) {
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        if (activeSlot == 0) first = entry else second = entry
        // The next pick goes to the other place while that one is still empty.
        if (activeSlot == 0 && second == null) activeSlot = 1
        if (activeSlot == 1 && first == null) activeSlot = 0
    }

    /** Keeps [changed] on the device. A value that cannot be written is lost; the keyboard goes on. */
    fun save(changed: StudioHistory) {
        scope.launch {
            try {
                prefs.emoji.studioHistory.set(changed.encode())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun send(mix: StudioMix) {
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        scope.launch {
            val glyphs = listOf(mix.spec.baseId, mix.spec.donorId).mapNotNull { index?.byId(it)?.glyph }
            val outcome = try {
                NepaliStickerSender.sendRendered(
                    editorInstance = editorInstance,
                    description = glyphs.joinToString("").ifEmpty { "Emoji Studio" },
                    isPrivacyBlocked = isPrivacyBlocked,
                ) { format -> EmojiStudioRepository.renderForDelivery(context, mix, format) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                StickerSendOutcome.RENDER_FAILED
            }
            when (outcome) {
                StickerSendOutcome.SENT -> {
                    refused = false
                    // What was sent in a private field leaves no trace, and neither when history is off.
                    if (historyEnabled && !isPrivacyBlocked) save(history.used(mix.spec))
                }
                StickerSendOutcome.UNSUPPORTED_APP -> refused = true
                else -> outcome.feedbackRes?.let { res -> runCatching { context.showShortToast(res) } }
            }
        }
    }

    fun toggleFavourite(spec: StudioMixSpec) {
        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
        save(history.toggleFavourite(spec))
    }

    val loadedIndex = index
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp),
    ) {
        when {
            // The list of emoji is still being read: an empty panel for a moment.
            loadedIndex == null -> Unit
            // No artwork, no Studio: one plain sentence instead of pickers that could not work.
            loadedIndex.size == 0 -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                StudioMessage(stringRes(R.string.akshar__studio__pack_missing), palette)
            }
            isSearchOpen -> StudioSearchView(
                search = search,
                index = loadedIndex,
                query = query,
                palette = palette,
                onQueryChange = { query = it },
                onClose = {
                    isSearchOpen = false
                    query = ""
                },
                onPick = { entry ->
                    pick(entry)
                    isSearchOpen = false
                    query = ""
                },
            )
            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MixRowHeight),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudioSlot(
                        entry = first,
                        isActive = activeSlot == 0,
                        label = stringRes(R.string.akshar__studio__slot_first),
                        palette = palette,
                        onClick = {
                            if (activeSlot == 0 && first != null) first = null
                            activeSlot = 0
                        },
                    )
                    Text(
                        text = "+",
                        color = palette.muted,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    StudioSlot(
                        entry = second,
                        isActive = activeSlot == 1,
                        label = stringRes(R.string.akshar__studio__slot_second),
                        palette = palette,
                        onClick = {
                            if (activeSlot == 1 && second != null) second = null
                            activeSlot = 1
                        },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(MixRowHeight),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        val a = first
                        val b = second
                        val ready = mixes
                        when {
                            isPrivacyBlocked ->
                                StudioMessage(stringRes(R.string.akshar__studio__privacy_blocked), palette)
                            a == null || b == null ->
                                StudioMessage(stringRes(R.string.akshar__studio__hint_pick), palette)
                            a.id == b.id -> StudioMessage(stringRes(R.string.akshar__studio__hint_same), palette)
                            ready == null -> StudioMessage(stringRes(R.string.akshar__studio__blending), palette)
                            isUnreadable -> StudioMessage(stringRes(R.string.akshar__studio__pack_missing), palette)
                            ready.isEmpty() -> StudioMessage(stringRes(R.string.akshar__studio__not_blendable), palette)
                            else -> LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                items(ready, key = { it.spec.key }) { mix ->
                                    StudioMixTile(
                                        mix = mix,
                                        size = VariantSize,
                                        isFavourite = history.isFavourite(mix.spec),
                                        description = stringRes(
                                            R.string.akshar__studio__send_blend,
                                            "first" to a.name,
                                            "second" to b.name,
                                        ),
                                        palette = palette,
                                        onSend = { send(mix) },
                                        onToggleFavourite = { toggleFavourite(mix.spec) },
                                    )
                                }
                            }
                        }
                    }
                }

                val a = first
                val b = second
                if ((refused || !acceptsStickers) && !isPrivacyBlocked && a != null && b != null) {
                    // The app in front takes no pictures from a keyboard. Say so, and offer the two emoji as text.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringRes(R.string.akshar__studio__unsupported_app),
                            color = palette.muted,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        StudioChip(
                            text = stringRes(R.string.akshar__studio__insert_as_text, "emoji" to (a.glyph + b.glyph)),
                            palette = palette,
                            onClick = {
                                inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                                editorInstance.commitText(a.glyph + b.glyph)
                            },
                        )
                    }
                }

                StudioTabRow(
                    index = loadedIndex,
                    page = page,
                    palette = palette,
                    onPage = { page = it },
                    onSearch = { isSearchOpen = true },
                )

                when (val shown = page) {
                    StudioPage.Saved -> StudioSavedGrid(
                        history = history,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onSend = { send(it) },
                        onToggleFavourite = { toggleFavourite(it) },
                        onClearRecent = { save(history.withoutRecent()) },
                    )
                    StudioPage.Nepali -> StudioPresetGrid(
                        presets = StudioPresets.NEPALI,
                        history = history,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onSend = { send(it) },
                        onToggleFavourite = { toggleFavourite(it) },
                    )
                    is StudioPage.Group -> {
                        val entries = remember(loadedIndex, shown.group) { loadedIndex.inGroup(shown.group) }
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(TileMinSize),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            items(entries, key = { it.id }) { entry ->
                                StudioEmojiTile(
                                    entry = entry,
                                    isPicked = entry.id == first?.id || entry.id == second?.id,
                                    palette = palette,
                                    onClick = { pick(entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One of the two places an emoji is picked into. A tap on the active, filled place empties it. */
@Composable
private fun StudioSlot(
    entry: StudioEntry?,
    isActive: Boolean,
    label: String,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    val empty = stringRes(R.string.akshar__studio__slot_empty)
    val description = label + ": " + (entry?.name ?: empty)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (isActive) palette.subtleAccentSurface else palette.surface,
        border = BorderStroke(if (isActive) 2.dp else 1.dp, if (isActive) palette.accent else palette.cardBorder),
        modifier = Modifier
            .size(SlotSize)
            .semantics {
                contentDescription = description
                selected = isActive
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (entry != null) {
                StudioEmojiImage(entry = entry, size = SlotSize - 12.dp)
            } else {
                Text(text = "?", color = palette.muted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun StudioMessage(text: String, palette: UtilitiesPalette) {
    Text(
        text = text,
        color = palette.muted,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun StudioChip(text: String, palette: UtilitiesPalette, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = palette.subtleAccentSurface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.cardBorder),
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

/** The groups of the pack, the saved blends and the Nepali presets before them, the search after them. */
@Composable
private fun StudioTabRow(
    index: StudioIndex,
    page: StudioPage,
    palette: UtilitiesPalette,
    onPage: (StudioPage) -> Unit,
    onSearch: () -> Unit,
) {
    val inputFeedbackController = LocalInputFeedbackController.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(TabRowHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioTab(
                isSelected = page == StudioPage.Saved,
                description = stringRes(R.string.akshar__studio__saved),
                palette = palette,
                onClick = {
                    inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                    onPage(StudioPage.Saved)
                },
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = if (page == StudioPage.Saved) palette.accent else palette.muted,
                    modifier = Modifier.size(18.dp),
                )
            }
            // The Nepali presets are offered only when the pack holds the emoji that stands for them.
            val nepaliIcon = remember(index) { index.byId(StudioPresets.NEPALI_TAB_EMOJI) }
            if (nepaliIcon != null && StudioPresets.NEPALI.isNotEmpty()) {
                StudioTab(
                    isSelected = page == StudioPage.Nepali,
                    description = stringRes(R.string.akshar__studio__nepali),
                    palette = palette,
                    onClick = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        onPage(StudioPage.Nepali)
                    },
                ) {
                    StudioEmojiImage(entry = nepaliIcon, size = 20.dp)
                }
            }
            for ((tab, iconId) in GROUP_TABS) {
                val icon = remember(index, tab) { index.byId(iconId) ?: index.inGroup(tab).firstOrNull() }
                if (icon != null) {
                    StudioTab(
                        isSelected = page == StudioPage.Group(tab),
                        description = stringRes(groupLabel(tab)),
                        palette = palette,
                        onClick = {
                            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                            onPage(StudioPage.Group(tab))
                        },
                    ) {
                        StudioEmojiImage(entry = icon, size = 20.dp)
                    }
                }
            }
        }
        val searchLabel = stringRes(R.string.akshar__emoji_search__open)
        Box(
            modifier = Modifier
                .size(TabRowHeight)
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                    onSearch()
                }
                .semantics { contentDescription = searchLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = palette.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun groupLabel(group: StudioGroup): Int = when (group) {
    StudioGroup.SMILEYS -> R.string.emoji__category__smileys_emotion
    StudioGroup.ANIMALS -> R.string.emoji__category__animals_nature
    StudioGroup.FOOD -> R.string.emoji__category__food_drink
    StudioGroup.ACTIVITIES -> R.string.emoji__category__activities
    StudioGroup.TRAVEL -> R.string.emoji__category__travel_places
    StudioGroup.OBJECTS -> R.string.emoji__category__objects
    StudioGroup.SYMBOLS -> R.string.emoji__category__symbols
}

@Composable
private fun StudioTab(
    isSelected: Boolean,
    description: String,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) palette.subtleAccentSurface else Color.Transparent,
        border = if (isSelected) BorderStroke(1.dp, palette.accent) else null,
        modifier = Modifier.semantics {
            contentDescription = description
            selected = isSelected
        },
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/** One emoji of the pack in a picker. */
@Composable
private fun StudioEmojiTile(
    entry: StudioEntry,
    isPicked: Boolean,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .padding(2.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = entry.name
                selected = isPicked
            }
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (isPicked) palette.subtleAccentSurface else Color.Transparent,
        ) {
            StudioEmojiImage(entry = entry, size = TileMinSize - 14.dp)
        }
    }
}

/** The picture of [entry], drawn from the parts pack off the main thread and kept for the next time. */
@Composable
private fun StudioEmojiImage(entry: StudioEntry, size: Dp) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(24, 160)
    val bitmap by produceState<ImageBitmap?>(initialValue = null, entry.id, px) {
        value = EmojiStudioRepository.tile(context, entry, px)?.asImageBitmap()
    }
    val image = bitmap
    if (image != null) {
        Image(bitmap = image, contentDescription = null, modifier = Modifier.size(size))
    } else {
        Spacer(modifier = Modifier.size(size))
    }
}

/** A blend: a tap sends it, the star in its corner keeps or drops it as a favourite. */
@Composable
private fun StudioMixTile(
    mix: StudioMix,
    size: Dp,
    isFavourite: Boolean,
    description: String,
    palette: UtilitiesPalette,
    onSend: () -> Unit,
    onToggleFavourite: () -> Unit,
) {
    val px = with(LocalDensity.current) { (size - 10.dp).roundToPx() }.coerceIn(48, 256)
    val bitmap by produceState<ImageBitmap?>(initialValue = null, mix.spec.key, px) {
        value = EmojiStudioRepository.preview(mix, px)?.asImageBitmap()
    }
    val starLabel = stringRes(
        if (isFavourite) R.string.akshar__studio__favourite_remove else R.string.akshar__studio__favourite_add,
    )
    Box(modifier = Modifier.size(size)) {
        Surface(
            onClick = onSend,
            shape = RoundedCornerShape(14.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.cardBorder),
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = description },
        ) {
            Box(contentAlignment = Alignment.Center) {
                val image = bitmap
                if (image != null) {
                    Image(bitmap = image, contentDescription = null, modifier = Modifier.size(size - 10.dp))
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(34.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onToggleFavourite)
                .semantics { contentDescription = starLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isFavourite) Icons.Default.Star else Icons.Outlined.StarBorder,
                contentDescription = null,
                tint = if (isFavourite) palette.accent else palette.muted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** The favourite blends, then the recent ones. A blend is made again from the pack when it is shown. */
@Composable
private fun StudioSavedGrid(
    history: StudioHistory,
    palette: UtilitiesPalette,
    modifier: Modifier,
    onSend: (StudioMix) -> Unit,
    onToggleFavourite: (StudioMixSpec) -> Unit,
    onClearRecent: () -> Unit,
) {
    if (history.isEmpty) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            StudioMessage(stringRes(R.string.akshar__studio__saved_empty), palette)
        }
        return
    }
    val recent = remember(history) { history.recent.filter { it !in history.favourites } }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(VariantSize),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (history.favourites.isNotEmpty()) {
            item(key = "favourites", span = { GridItemSpan(maxLineSpan) }) {
                StudioSectionTitle(stringRes(R.string.akshar__studio__favourites), palette)
            }
            items(history.favourites, key = { "f" + it.key }) { spec ->
                StudioSavedTile(spec, isFavourite = true, palette, onSend, onToggleFavourite)
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StudioSectionTitle(stringRes(R.string.akshar__studio__recent), palette)
                    Spacer(modifier = Modifier.weight(1f))
                    StudioChip(stringRes(R.string.akshar__studio__clear_recent), palette, onClearRecent)
                }
            }
            items(recent, key = { "r" + it.key }) { spec ->
                StudioSavedTile(spec, isFavourite = false, palette, onSend, onToggleFavourite)
            }
        }
    }
}

/** Ready-made blends ([StudioPresets]): a tap sends one, the star keeps it with the favourites. */
@Composable
private fun StudioPresetGrid(
    presets: List<StudioMixSpec>,
    history: StudioHistory,
    palette: UtilitiesPalette,
    modifier: Modifier,
    onSend: (StudioMix) -> Unit,
    onToggleFavourite: (StudioMixSpec) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(VariantSize),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(presets, key = { it.key }) { spec ->
            StudioSavedTile(spec, isFavourite = history.isFavourite(spec), palette, onSend, onToggleFavourite)
        }
    }
}

@Composable
private fun StudioSectionTitle(text: String, palette: UtilitiesPalette) {
    Text(
        text = text,
        color = palette.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
    )
}

@Composable
private fun StudioSavedTile(
    spec: StudioMixSpec,
    isFavourite: Boolean,
    palette: UtilitiesPalette,
    onSend: (StudioMix) -> Unit,
    onToggleFavourite: (StudioMixSpec) -> Unit,
) {
    val context = LocalContext.current
    val mix by produceState<StudioMix?>(initialValue = null, spec) {
        value = EmojiStudioRepository.mix(context, spec)
    }
    val made = mix
    if (made == null) {
        // Still being made, or its emoji left the pack in a later version: an empty place, never a wrong picture.
        Spacer(modifier = Modifier.size(VariantSize))
    } else {
        StudioMixTile(
            mix = made,
            size = VariantSize,
            isFavourite = isFavourite,
            description = stringRes(R.string.akshar__studio__send_saved),
            palette = palette,
            onSend = { onSend(made) },
            onToggleFavourite = { onToggleFavourite(spec) },
        )
    }
}

/**
 * Search for the two pickers: the same words as the keyboard's emoji search (Nepali, Romanized Nepali
 * and English), typed on the same small keypad, answered with the emoji of the parts pack.
 */
@Composable
private fun ColumnScope.StudioSearchView(
    search: StudioSearch?,
    index: StudioIndex,
    query: String,
    palette: UtilitiesPalette,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onPick: (StudioEntry) -> Unit,
) {
    val results = remember(search, index, query) {
        when {
            query.isBlank() -> index.entries.take(36)
            // A word the search cannot cope with finds nothing; it does not close the keyboard.
            else -> runCatching { search?.search(query, limit = 48) }.getOrNull().orEmpty()
        }
    }
    val closeLabel = stringRes(R.string.akshar__emoji_search__close)
    val clearLabel = stringRes(R.string.akshar__emoji_search__clear)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClose)
                .semantics { contentDescription = closeLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = palette.onSurface,
                modifier = Modifier.size(20.dp),
            )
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
                text = query.ifEmpty { stringRes(R.string.akshar__emoji_search__placeholder) },
                color = if (query.isEmpty()) palette.muted else palette.onSurface,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onQueryChange("") }
                    .semantics { contentDescription = clearLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = palette.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (results.isEmpty()) {
            StudioMessage(stringRes(R.string.akshar__emoji_search__empty), palette)
        } else {
            LazyRow(verticalAlignment = Alignment.CenterVertically) {
                items(results, key = { it.id }) { entry ->
                    StudioEmojiTile(entry = entry, isPicked = false, palette = palette, onClick = { onPick(entry) })
                }
            }
        }
    }
    InPanelSearchKeypad(query = query, onQueryChange = onQueryChange)
}

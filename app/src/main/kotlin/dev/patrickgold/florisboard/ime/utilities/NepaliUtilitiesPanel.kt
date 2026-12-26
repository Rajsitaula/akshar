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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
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
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.NepaliSnippets
import org.akshar.linguistics.PreetiUnicodeConverter
import org.florisboard.lib.android.showShortToastSync
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.florisVerticalScroll
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggButton
import org.florisboard.lib.snygg.ui.SnyggChip
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery

private enum class NepaliUtilityTab(val label: String) {
    DATE("मिति / Date"),
    SNIPPETS("वाक्यांश"),
    NUMERALS("१२३ ↔ 123"),
    PREETI("Preeti ↔ यूनिकोड"),
    STYLISH("Style / शैली"),
    TRANSLATE("अनुवाद / Translate"),
}

private enum class PreetiDirection(val label: String) {
    PREETI_TO_UNICODE("Preeti → Unicode"),
    UNICODE_TO_PREETI("Unicode → Preeti"),
}

private val QuickTranslatePhrases = listOf(
    "नमस्ते",
    "धन्यवाद",
    "तपाईंलाई कस्तो छ",
    "सञ्चै छु",
    "शुभ बिहानी",
    "जन्मदिनको शुभकामना",
    "बाटोमा छु",
    "एकछिन पर्खनुहोस्",
    "Thank you",
    "Good morning",
    "See you again",
    "I need help",
    "Please call me",
    "How much does this cost",
)

/**
 * Dedicated Nepali-specific utilities panel powered by the shared KMP `:core:nepali-linguistics`
 * module and offline Akshar helpers:
 * - Bikram Sambat (1970-2100 BS) month calendar with the AD date of every day; tap a day to insert it;
 * - Categorized Nepali greetings, honorifics, formal letter, administrative & symbol snippets;
 * - Nepali (`०-९`) <-> ASCII (`0-9`) numeral conversion on selected or non-sensitive clipboard text;
 * - Clean-room Preeti <-> Unicode legacy text conversion (strictly separate from normal typing);
 * - Stylish English Unicode text converter with Devanagari script guard & accessibility warning;
 * - Pluggable opt-in offline Nepali <-> English phrasebook & word lookup with privacy blocking.
 */
@Composable
fun NepaliUtilitiesPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val clipboardManager by context.clipboardManager()

    val primaryClip by clipboardManager.primaryClipFlow.collectAsState()
    val activeContent by editorInstance.activeContentFlow.collectAsState()
    val activeInfo by editorInstance.activeInfoFlow.collectAsState()
    val activeState by keyboardManager.activeState.collectAsState()

    var activeTab by remember { mutableStateOf(NepaliUtilityTab.DATE) }

    val isPasswordField = remember(activeInfo, activeState.keyVariation) {
        activeState.keyVariation == KeyVariation.PASSWORD ||
            when (activeInfo.inputAttributes.variation) {
                InputAttributes.Variation.PASSWORD,
                InputAttributes.Variation.VISIBLE_PASSWORD,
                InputAttributes.Variation.WEB_PASSWORD,
                -> true
                else -> false
            }
    }
    val isIncognito = activeState.isIncognitoMode
    val isPrivacyBlocked = isPasswordField || isIncognito

    // Safe source text for numeral / Preeti / Stylish conversion: prefers selected text, falls back
    // to non-sensitive primary clipboard text (never exposes sensitive/password clips).
    val safeSourceText = remember(activeContent.selectedText, primaryClip, isPasswordField) {
        if (isPasswordField) {
            ""
        } else {
            val selected = activeContent.selectedText
            when {
                selected.isNotBlank() -> selected
                primaryClip != null && !primaryClip!!.isSensitive -> primaryClip!!.text?.toString().orEmpty()
                else -> ""
            }
        }
    }

    // Safe candidate text for manual tap-to-translate: selected text, composing text, or non-sensitive clip.
    val safeTranslateSourceText = remember(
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

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        // Header row: circular outlined back button + rounded pill segmented tab rail
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val backToKeyboardDesc = stringRes(R.string.akshar__a11y__back_to_keyboard)
            Surface(
                onClick = { keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT },
                shape = CircleShape,
                color = palette.surface,
                contentColor = palette.onSurface,
                border = BorderStroke(1.dp, palette.cardBorder),
                modifier = Modifier
                    .size(40.dp)
                    .semantics {
                        contentDescription = backToKeyboardDesc
                        role = Role.Button
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(palette.surfaceVariant)
                    .florisHorizontalScroll()
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (tab in NepaliUtilityTab.entries) {
                    val icon = when (tab) {
                        NepaliUtilityTab.DATE -> Icons.Default.CalendarMonth
                        NepaliUtilityTab.SNIPPETS -> Icons.Default.FormatQuote
                        NepaliUtilityTab.NUMERALS -> Icons.Default.Numbers
                        NepaliUtilityTab.PREETI -> Icons.AutoMirrored.Filled.CompareArrows
                        NepaliUtilityTab.STYLISH -> Icons.Default.TextFields
                        NepaliUtilityTab.TRANSLATE -> Icons.Default.Translate
                    }
                    val tabLabel = when (tab) {
                        NepaliUtilityTab.STYLISH -> stringRes(R.string.akshar__utilities__tab_stylish)
                        NepaliUtilityTab.TRANSLATE -> stringRes(R.string.akshar__utilities__tab_translate)
                        else -> tab.label
                    }
                    UtilityTabPill(
                        label = tabLabel,
                        icon = icon,
                        selected = activeTab == tab,
                        palette = palette,
                        onClick = { activeTab = tab },
                    )
                }
            }
        }

        // Body content
        SnyggColumn(
            elementName = FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .florisVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (activeTab) {
                NepaliUtilityTab.DATE -> BikramSambatDateSection(
                    palette = palette,
                    onInsert = { text -> runCatching { editorInstance.commitText(text) } },
                )
                NepaliUtilityTab.SNIPPETS -> NepaliSnippetsSection(
                    palette = palette,
                    onInsert = { text -> runCatching { editorInstance.commitText(text) } },
                )
                NepaliUtilityTab.NUMERALS -> NumeralConverterSection(
                    sourceText = safeSourceText,
                    palette = palette,
                    onInsert = { text -> runCatching { editorInstance.commitText(text) } },
                )
                NepaliUtilityTab.PREETI -> PreetiConverterSection(
                    sourceText = safeSourceText,
                    onInsert = { text -> runCatching { editorInstance.commitText(text) } },
                    onCopy = { text ->
                        runCatching {
                            clipboardManager.addNewPlaintext(text)
                            context.showShortToastSync("Converted text copied")
                        }
                    },
                )
                NepaliUtilityTab.STYLISH -> {
                    val copiedToast = stringRes(R.string.akshar__stylish__copied)
                    StylishTextSection(
                        sourceText = safeSourceText,
                        palette = palette,
                        onInsert = { text -> runCatching { editorInstance.commitText(text) } },
                        onCopy = { text ->
                            runCatching {
                                clipboardManager.addNewPlaintext(text)
                                context.showShortToastSync(copiedToast)
                            }
                        },
                    )
                }
                NepaliUtilityTab.TRANSLATE -> {
                    val copiedToast = stringRes(R.string.akshar__translate__copied)
                    TranslationSection(
                        sourceText = safeTranslateSourceText,
                        isSensitiveField = isPasswordField,
                        isIncognitoSession = isIncognito,
                        onInsert = { text -> runCatching { editorInstance.commitText(text) } },
                        onCopy = { text ->
                            runCatching {
                                clipboardManager.addNewPlaintext(text)
                                context.showShortToastSync(copiedToast)
                            }
                        },
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

internal data class UtilitiesPalette(
    val windowBg: Color,
    val onWindow: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val subtleAccentSurface: Color,
    val badgeSurface: Color,
    val accent: Color,
    val onAccent: Color,
    val muted: Color,
    val cardBorder: Color,
    val divider: Color,
)

@Composable
internal fun rememberUtilitiesPalette(): UtilitiesPalette {
    val windowStyle = rememberSnyggThemeQuery(FlorisImeUi.Window.elementName)
    val cardStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardItem.elementName)
    val trackStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardFilterRow.elementName)
    val activeChipStyle = rememberSnyggThemeQuery(
        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
        attributes = mapOf("state" to "active"),
    )
    val accentButtonStyle = rememberSnyggThemeQuery(FlorisImeUi.ClipboardHistoryDisabledButton.elementName)
    val hintStyle = rememberSnyggThemeQuery(FlorisImeUi.KeyHint.elementName)

    val windowBg = windowStyle.background(Color.Unspecified).takeOrElse { Color(0xFFEFEAE2) }
    val onWindow = windowStyle.foreground(Color.Unspecified).takeOrElse { Color(0xFF1B2A4A) }
    val rawSurface = cardStyle.background(Color.Unspecified).takeOrElse {
        lerp(windowBg, Color.White, 0.25f)
    }
    val surface = if (rawSurface.alpha < 0.1f) {
        lerp(windowBg, onWindow, 0.08f).copy(alpha = 0.92f)
    } else {
        rawSurface
    }
    val onSurface = cardStyle.foreground(Color.Unspecified).takeOrElse { onWindow }
    val rawTrack = trackStyle.background(Color.Unspecified).takeOrElse {
        lerp(windowBg, onWindow, 0.07f)
    }
    val surfaceVariant = if (rawTrack.alpha < 0.1f) {
        lerp(windowBg, onWindow, 0.09f)
    } else {
        rawTrack
    }
    val accent = activeChipStyle.background(Color.Unspecified).takeOrElse {
        accentButtonStyle.background(Color.Unspecified).takeOrElse { Color(0xFFC8102E) }
    }
    val onAccent = activeChipStyle.foreground(Color.Unspecified).takeOrElse {
        accentButtonStyle.foreground(Color.Unspecified).takeOrElse { Color.White }
    }
    val muted = hintStyle.foreground(Color.Unspecified).takeOrElse {
        onSurface.copy(alpha = 0.68f)
    }
    val subtleAccentSurface = lerp(surface, accent, 0.045f)
    val badgeSurface = lerp(surfaceVariant, accent, 0.06f)
    val cardBorder = lerp(onSurface, accent, 0.45f).copy(alpha = 0.22f)
    val divider = lerp(onSurface, accent, 0.30f).copy(alpha = 0.14f)

    return UtilitiesPalette(
        windowBg = windowBg,
        onWindow = onWindow,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        subtleAccentSurface = subtleAccentSurface,
        badgeSurface = badgeSurface,
        accent = accent,
        onAccent = onAccent,
        muted = muted,
        cardBorder = cardBorder,
        divider = divider,
    )
}

@Composable
private fun UtilityTabPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    val bg = if (selected) palette.accent else Color.Transparent
    val fg = if (selected) palette.onAccent else palette.onSurface.copy(alpha = 0.86f)
    val iconTint = if (selected) palette.onAccent else palette.muted
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = if (selected) 11.dp else 9.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun formatDayOffsetBadge(dayOffset: Int): String = when {
    dayOffset == 0 -> "आज · Today"
    dayOffset == -1 -> "हिजो · Yesterday"
    dayOffset == 1 -> "भोलि · Tomorrow"
    dayOffset > 1 -> "+${DevanagariScript.toNepaliDigits(dayOffset.toString())} दिन · +${dayOffset}d"
    else -> "-${DevanagariScript.toNepaliDigits((-dayOffset).toString())} दिन · ${dayOffset}d"
}

internal fun snippetCategoryLabels(category: NepaliSnippets.Category): Pair<String, String> = when (category) {
    NepaliSnippets.Category.GREETINGS -> "अभिवादन" to "Greetings"
    NepaliSnippets.Category.HONORIFICS -> "आदरार्थी" to "Honorifics"
    NepaliSnippets.Category.FORMAL_LETTER -> "निवेदन/पत्र" to "Formal Letters"
    NepaliSnippets.Category.ADMINISTRATIVE -> "प्रशासनिक" to "Administrative"
    NepaliSnippets.Category.PUNCTUATION -> "चिह्न/प्रतीक" to "Symbols"
}

/** The date format the keyboard date tool inserts, kept while the keyboard process runs. */
private object DateToolState {
    var insertFormat by mutableStateOf(BsDateInsertFormat.NEPALI)
}

/**
 * Month view of the Bikram Sambat calendar: every day shows its BS and AD date, today is
 * highlighted and weekends (Saturday and Sunday) are red. Tapping a day inserts that date in the chosen format (for
 * forms and letters); the format chips below the calendar pick the format.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BikramSambatDateSection(
    palette: UtilitiesPalette,
    onInsert: (String) -> Unit,
) {
    val todayEpochDay = rememberTodayEpochDay()
    var visibleMonth by remember { mutableStateOf(BsYearMonth.containing(todayEpochDay)) }
    // After midnight (or when the keyboard comes back on a later day) a calendar left on today's
    // month moves along. The outline marks the last inserted day, so it stays where it is.
    var shownToday by remember { mutableLongStateOf(todayEpochDay) }
    LaunchedEffect(todayEpochDay) {
        if (todayEpochDay != shownToday) {
            visibleMonth = visibleMonth.followToday(shownToday, todayEpochDay)
            shownToday = todayEpochDay
        }
    }
    var selectedEpochDay by remember { mutableStateOf<Long?>(null) }
    var lastInserted by remember { mutableStateOf<String?>(null) }
    val insertFormat = DateToolState.insertFormat
    val calendarColors = remember(palette) {
        BsCalendarColors(
            content = palette.onSurface,
            muted = palette.muted,
            accent = palette.accent,
            onAccent = palette.onAccent,
            weekend = weekendRedFor(palette.surface),
            controlBackground = palette.subtleAccentSurface,
        )
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        BsMonthCalendar(
            yearMonth = visibleMonth,
            todayEpochDay = todayEpochDay,
            selectedEpochDay = selectedEpochDay,
            colors = calendarColors,
            onYearMonthChange = { visibleMonth = it },
            onDayClick = { day ->
                val text = insertFormat.format(day.bs, day.ad)
                onInsert(text)
                selectedEpochDay = day.epochDay
                lastInserted = text
            },
            dayClickLabel = stringRes(R.string.akshar__calendar__insert_action),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
        )
    }

    val inserted = lastInserted
    Text(
        text = if (inserted != null) {
            stringRes(R.string.akshar__calendar__inserted, "date" to inserted)
        } else {
            stringRes(R.string.akshar__calendar__tap_day_hint, "format" to insertFormat.label)
        },
        color = if (inserted != null) palette.accent else palette.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 2.dp),
    )

    Text(
        text = stringRes(R.string.akshar__calendar__insert_as),
        color = palette.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 2.dp, top = 2.dp),
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (format in BsDateInsertFormat.entries) {
            DateFormatChip(
                label = format.label,
                isSelected = format == insertFormat,
                palette = palette,
                onClick = { DateToolState.insertFormat = format },
            )
        }
    }
}

@Composable
private fun DateFormatChip(
    label: String,
    isSelected: Boolean,
    palette: UtilitiesPalette,
    onClick: () -> Unit,
) {
    Surface(
        selected = isSelected,
        onClick = onClick,
        shape = CircleShape,
        color = if (isSelected) palette.accent else palette.subtleAccentSurface,
        contentColor = if (isSelected) palette.onAccent else palette.onSurface,
        border = if (isSelected) null else BorderStroke(1.dp, palette.cardBorder),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NepaliSnippetsSection(
    palette: UtilitiesPalette,
    onInsert: (String) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(NepaliSnippets.Category.GREETINGS) }
    val snippets = remember(selectedCategory) { NepaliSnippets.byCategory(selectedCategory) }
    val (selectedNepaliLabel, selectedEnglishLabel) = remember(selectedCategory) {
        snippetCategoryLabels(selectedCategory)
    }

    // Category selector card
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.subtleAccentSurface,
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Category",
                    color = palette.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "${snippets.size} phrases",
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (cat in NepaliSnippets.Category.entries) {
                    val isSelected = selectedCategory == cat
                    val (catLabel, _) = snippetCategoryLabels(cat)
                    Surface(
                        onClick = { selectedCategory = cat },
                        shape = CircleShape,
                        color = if (isSelected) palette.accent else palette.surface,
                        contentColor = if (isSelected) palette.onAccent else palette.onSurface,
                        border = if (isSelected) null else BorderStroke(1.dp, palette.cardBorder),
                    ) {
                        Text(
                            text = catLabel,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }

    // Active category subheader + tap hint
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$selectedNepaliLabel · $selectedEnglishLabel",
            color = palette.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "Tap to insert",
            color = palette.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
        )
    }

    // Ordered phrase tiles
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (snippet in snippets) {
            Surface(
                onClick = { onInsert(snippet.text) },
                shape = RoundedCornerShape(14.dp),
                color = palette.surface,
                contentColor = palette.onSurface,
                border = BorderStroke(1.dp, palette.cardBorder),
                modifier = Modifier.semantics {
                    contentDescription = snippet.text
                    role = Role.Button
                },
            ) {
                Text(
                    text = snippet.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NumeralConverterSection(
    sourceText: String,
    palette: UtilitiesPalette,
    onInsert: (String) -> Unit,
) {
    // Quick Nepali digits & currency row
    val quickItems = remember {
        listOf("०", "१", "२", "३", "४", "५", "६", "७", "८", "९", "₨", "रु.", "।", "॥")
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (item in quickItems) {
            Surface(
                onClick = { onInsert(item) },
                shape = RoundedCornerShape(12.dp),
                color = palette.surface,
                contentColor = palette.onSurface,
                border = BorderStroke(1.dp, palette.cardBorder),
            ) {
                Text(
                    text = item,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }

    if (sourceText.isBlank()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = palette.surface,
            contentColor = palette.onSurface,
            border = BorderStroke(1.dp, palette.cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                modifier = Modifier.padding(12.dp),
                text = "Select text or copy numbers to convert between नेपाली (०-९) and English (0-9) digits.",
                color = palette.muted,
                fontSize = 12.sp,
            )
        }
    } else {
        val toNepali = remember(sourceText) { DevanagariScript.toNepaliDigits(sourceText) }
        val toAscii = remember(sourceText) { DevanagariScript.toAsciiDigits(sourceText) }
        UtilityInsertCard(
            label = "→ नेपाली अङ्क (Tap to insert)",
            value = toNepali,
            palette = palette,
            modifier = Modifier.fillMaxWidth(),
            onClick = { onInsert(toNepali) },
        )
        UtilityInsertCard(
            label = "→ English digits (Tap to insert)",
            value = toAscii,
            palette = palette,
            modifier = Modifier.fillMaxWidth(),
            onClick = { onInsert(toAscii) },
        )
    }
}

@Composable
private fun PreetiConverterSection(
    sourceText: String,
    onInsert: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    var direction by remember { mutableStateOf(PreetiDirection.PREETI_TO_UNICODE) }

    SnyggRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (dir in PreetiDirection.entries) {
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to if (direction == dir) "active" else "inactive"),
                onClick = { direction = dir },
                imageVector = Icons.Default.SwapHoriz,
                text = dir.label,
            )
        }
    }

    if (sourceText.isBlank()) {
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            attributes = mapOf("type" to "text"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SnyggText(
                modifier = Modifier.padding(8.dp),
                text = "Select text or copy legacy Preeti / Unicode Nepali text to preview and insert the converted output. " +
                    "Sensitive clipboard entries are never read.",
            )
        }
    } else {
        val converted = remember(sourceText, direction) {
            when (direction) {
                PreetiDirection.PREETI_TO_UNICODE -> PreetiUnicodeConverter.preetiToUnicode(sourceText)
                PreetiDirection.UNICODE_TO_PREETI -> PreetiUnicodeConverter.unicodeToPreeti(sourceText)
            }
        }
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            attributes = mapOf("type" to "text"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Source: ${sourceText.take(120)}",
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = converted.take(240),
                    color = LocalContentColor.current,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SnyggRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = { onInsert(converted) },
            ) {
                SnyggText(text = "Insert Converted")
            }
            SnyggButton(
                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = { onCopy(converted) },
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy converted text",
                )
                Spacer(modifier = Modifier.width(6.dp))
                SnyggText(text = "Copy")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StylishTextSection(
    sourceText: String,
    palette: UtilitiesPalette,
    onInsert: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    val effectiveInput = if (sourceText.isNotBlank()) sourceText else StylishTextConverter.DEFAULT_PREVIEW_SAMPLE
    var selectedStyle by remember { mutableStateOf(StylishTextStyle.BOLD) }
    val previews = remember(effectiveInput) { StylishTextConverter.convertAll(effectiveInput) }

    // Mandatory bilingual accessibility warning for screen readers (TalkBack / VoiceOver)
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            SnyggIcon(
                modifier = Modifier.size(16.dp),
                imageVector = Icons.Default.Warning,
                contentDescription = null,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringRes(R.string.akshar__stylish__a11y_warning),
                    color = LocalContentColor.current,
                    fontSize = 11.sp,
                )
                Text(
                    text = stringRes(R.string.akshar__stylish__devanagari_guard),
                    color = LocalContentColor.current.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                )
            }
        }
    }

    if (sourceText.isBlank()) {
        Text(
            modifier = Modifier.padding(horizontal = 2.dp),
            text = stringRes(R.string.akshar__stylish__empty_hint),
            color = LocalContentColor.current.copy(alpha = 0.75f),
            fontSize = 11.sp,
        )
    }

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for ((style, converted) in previews) {
            UtilityInsertCard(
                label = "${style.displayName} (${style.sampleGlyphs})",
                value = converted.take(120),
                palette = palette,
                onClick = {
                    selectedStyle = style
                    onInsert(converted)
                },
            )
        }
    }

    val selectedConverted = remember(effectiveInput, selectedStyle) {
        StylishTextConverter.convert(effectiveInput, selectedStyle)
    }
    SnyggRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggButton(
            elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
            onClick = { onCopy(selectedConverted) },
        ) {
            SnyggIcon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = null,
            )
            Spacer(modifier = Modifier.width(6.dp))
            SnyggText(text = "Copy ${selectedStyle.displayName}")
        }
        Text(
            text = stringRes(R.string.akshar__stylish__insert_action),
            color = LocalContentColor.current.copy(alpha = 0.7f),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationSection(
    sourceText: String,
    isSensitiveField: Boolean,
    isIncognitoSession: Boolean,
    onInsert: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    val engine = AksharTranslationRegistry.defaultEngine
    val isPrivacyBlocked = isSensitiveField || isIncognitoSession
    var direction by remember { mutableStateOf(TranslationDirection.AUTO) }
    var lastResult by remember { mutableStateOf<TranslationResult?>(null) }

    // Clear any prior translation immediately if user focuses a password/PIN field or toggles Incognito.
    LaunchedEffect(isPrivacyBlocked) {
        if (isPrivacyBlocked) {
            lastResult = null
        }
    }

    // Edition isolation badge (Strict Offline vs Full)
    SnyggBox(
        elementName = FlorisImeUi.ClipboardItem.elementName,
        attributes = mapOf("type" to "text"),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            text = if (BuildConfig.IS_OFFLINE_EDITION) {
                stringRes(R.string.akshar__translate__offline_badge)
            } else {
                stringRes(R.string.akshar__translate__full_badge)
            },
            color = LocalContentColor.current,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }

    if (isPrivacyBlocked) {
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            attributes = mapOf("type" to "text"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                )
                SnyggText(text = stringRes(R.string.akshar__translate__privacy_blocked))
            }
        }
        return
    }

    // Direction selector chips
    SnyggRow(
        modifier = Modifier
            .fillMaxWidth()
            .florisHorizontalScroll(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dirLabels = listOf(
            TranslationDirection.AUTO to stringRes(R.string.akshar__translate__direction_auto),
            TranslationDirection.NEPALI_TO_ENGLISH to stringRes(R.string.akshar__translate__direction_ne_en),
            TranslationDirection.ENGLISH_TO_NEPALI to stringRes(R.string.akshar__translate__direction_en_ne),
        )
        for ((dir, label) in dirLabels) {
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to if (direction == dir) "active" else "inactive"),
                onClick = { direction = dir },
                text = label,
            )
        }
    }

    // Explicit manual Tap-to-Translate action bar (NEVER auto-sends keystrokes)
    if (sourceText.isBlank()) {
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            attributes = mapOf("type" to "text"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SnyggText(
                modifier = Modifier.padding(8.dp),
                text = stringRes(R.string.akshar__translate__empty_hint),
            )
        }
    } else {
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            attributes = mapOf("type" to "text"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = sourceText.take(160),
                    color = LocalContentColor.current,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                SnyggRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SnyggButton(
                        elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                        onClick = {
                            lastResult = engine.translateOnDemand(
                                TranslationRequest(
                                    text = sourceText,
                                    direction = direction,
                                    isSensitiveField = isSensitiveField,
                                    isIncognitoSession = isIncognitoSession,
                                )
                            )
                        },
                    ) {
                        SnyggIcon(
                            imageVector = Icons.Default.Translate,
                            contentDescription = null,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        SnyggText(text = stringRes(R.string.akshar__translate__tap_button))
                    }
                }
                Text(
                    text = stringRes(R.string.akshar__translate__tap_notice),
                    color = LocalContentColor.current.copy(alpha = 0.68f),
                    fontSize = 10.sp,
                )
            }
        }
    }

    // Explicit translation result display (only populated after user taps Translate or a phrase chip)
    val result = lastResult
    if (result != null) {
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            attributes = mapOf("type" to "text"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (result.matchType) {
                    TranslationMatchType.BLOCKED_PRIVACY -> {
                        SnyggText(text = stringRes(R.string.akshar__translate__privacy_blocked))
                    }
                    TranslationMatchType.NOT_FOUND -> {
                        SnyggText(
                            text = stringRes(
                                R.string.akshar__translate__not_found,
                                "query" to result.sourceText.take(40),
                            ),
                        )
                    }
                    else -> {
                        Text(
                            text = "${result.sourceText} ->",
                            color = LocalContentColor.current.copy(alpha = 0.7f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = result.translatedText,
                            color = LocalContentColor.current,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        SnyggRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SnyggButton(
                                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                                onClick = { onInsert(result.translatedText) },
                            ) {
                                SnyggText(text = stringRes(R.string.akshar__translate__insert_button))
                            }
                            SnyggButton(
                                elementName = FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                                onClick = { onCopy(result.translatedText) },
                            ) {
                                SnyggIcon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                SnyggText(text = stringRes(R.string.akshar__translate__copy_button))
                            }
                        }
                        if (result.alternatives.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                for (alt in result.alternatives) {
                                    SnyggChip(
                                        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                                        onClick = { onInsert(alt) },
                                        text = alt,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Quick everyday phrases (explicit tap-to-translate)
    Text(
        modifier = Modifier.padding(top = 2.dp),
        text = stringRes(R.string.akshar__translate__quick_phrases),
        color = LocalContentColor.current.copy(alpha = 0.75f),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (phrase in QuickTranslatePhrases) {
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                onClick = {
                    lastResult = engine.translateOnDemand(
                        TranslationRequest(
                            text = phrase,
                            direction = TranslationDirection.AUTO,
                            isSensitiveField = isSensitiveField,
                            isIncognitoSession = isIncognitoSession,
                        )
                    )
                },
                text = phrase,
            )
        }
    }
}

@Composable
private fun UtilityInsertCard(
    label: String,
    value: String,
    palette: UtilitiesPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cardA11y = "$label: $value"
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        contentColor = palette.onSurface,
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = cardA11y
            role = Role.Button
        },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = label,
                color = palette.muted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                color = palette.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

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

import dev.patrickgold.florisboard.app.settings.localization.AKSHAR_LAYOUT_CARD_SPECS
import dev.patrickgold.florisboard.ime.core.AksharDefaultSubtypes
import dev.patrickgold.florisboard.ime.core.AksharSubtypeDisplay
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickAction
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickActionArrangement
import dev.patrickgold.florisboard.ime.smartbar.quickaction.SMARTBAR_OVERFLOW_INDEX
import dev.patrickgold.florisboard.ime.smartbar.quickaction.ToggleOverflowPanelAction
import dev.patrickgold.florisboard.ime.smartbar.quickaction.buildSmartbarRowItems
import dev.patrickgold.florisboard.ime.smartbar.quickaction.overflowDynamicActions
import dev.patrickgold.florisboard.ime.smartbar.quickaction.smartbarOuterSlotWidthDp
import dev.patrickgold.florisboard.ime.smartbar.quickaction.smartbarSlotCount
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartbarLanguageSwitchTest {

    @Test
    fun `default Smartbar arrangement keeps Voice Input mic sticky with dedicated Flag switch directly to its right`() {
        val defaultSticky = QuickActionArrangement.Default.stickyAction
        assertEquals(QuickAction.InsertKey(TextKeyData.VOICE_INPUT), defaultSticky)
        assertTrue(
            shouldShowDedicatedSmartbarLanguageSwitch(
                stickyAction = defaultSticky,
                smartbarLayout = SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED,
            )
        )
        assertTrue(
            shouldShowDedicatedSmartbarLanguageSwitch(
                stickyAction = defaultSticky,
                smartbarLayout = SmartbarLayout.SUGGESTIONS_ACTIONS_EXTENDED,
            )
        )
    }

    @Test
    fun `dedicated Smartbar Flag switch avoids duplication if sticky action is already LANGUAGE_SWITCH`() {
        val langSticky = QuickAction.InsertKey(TextKeyData.LANGUAGE_SWITCH)
        assertFalse(
            shouldShowDedicatedSmartbarLanguageSwitch(
                stickyAction = langSticky,
                smartbarLayout = SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED,
            )
        )
        assertFalse(
            shouldShowDedicatedSmartbarLanguageSwitch(
                stickyAction = langSticky,
                smartbarLayout = SmartbarLayout.SUGGESTIONS_ACTIONS_EXTENDED,
            )
        )
        // In SUGGESTIONS_ONLY and ACTIONS_ONLY, stickyAction is not rendered separately so dedicated Flag stays visible.
        assertTrue(
            shouldShowDedicatedSmartbarLanguageSwitch(
                stickyAction = langSticky,
                smartbarLayout = SmartbarLayout.SUGGESTIONS_ONLY,
            )
        )
        assertTrue(
            shouldShowDedicatedSmartbarLanguageSwitch(
                stickyAction = langSticky,
                smartbarLayout = SmartbarLayout.ACTIONS_ONLY,
            )
        )
    }

    @Test
    fun `computeSmartbarFlagBadgeFontSizeSp scales all Akshar flag badges cleanly for single-line Smartbar display`() {
        assertEquals(18, computeSmartbarFlagBadgeFontSizeSp(AksharSubtypeDisplay.flagBadge(AksharDefaultSubtypes.TRADITIONAL_BAKAMAN)))
        assertEquals(18, computeSmartbarFlagBadgeFontSizeSp(AksharSubtypeDisplay.flagBadge(AksharDefaultSubtypes.ENGLISH_QWERTY)))
        assertEquals(13, computeSmartbarFlagBadgeFontSizeSp(AksharSubtypeDisplay.flagBadge(AksharDefaultSubtypes.UNICODE_PHONETIC)))
        assertEquals(13, computeSmartbarFlagBadgeFontSizeSp(AksharSubtypeDisplay.flagBadge(AksharDefaultSubtypes.DIRECT_NEPALI_ALPHABET)))
        assertEquals(11, computeSmartbarFlagBadgeFontSizeSp(AksharSubtypeDisplay.flagBadge(AksharDefaultSubtypes.ROMANIZED_NEPALI)))
    }

    @Test
    fun `shared onboarding and settings layout checklist exposes all six Akshar presets including Unicode Phonetic`() {
        val specLayoutIds = AKSHAR_LAYOUT_CARD_SPECS.map { it.preset.layoutMap.characters.componentId }
        assertEquals(
            listOf(
                "nepali_bakaman",
                "nepali_romanized",
                "nepali_unicode_phonetic",
                "nepali_alphabet",
                "nepali_bakaman_preeti",
                "qwerty",
            ),
            specLayoutIds,
        )
        val unicodePhoneticSpec = AKSHAR_LAYOUT_CARD_SPECS.first {
            it.preset.layoutMap.characters.componentId == "nepali_unicode_phonetic"
        }
        assertTrue(unicodePhoneticSpec.badgeRes != null, "Unicode Phonetic card should retain its Community requested badge")
        assertTrue(unicodePhoneticSpec.shiftPreviewKeys != null, "Unicode Phonetic card should expose Shift preview")
        assertTrue(unicodePhoneticSpec.fullNormalRows != null && unicodePhoneticSpec.fullShiftRows != null)
    }

    private fun alpha5AndAlpha6Default(): QuickActionArrangement = QuickActionArrangement(
        stickyAction = QuickAction.InsertKey(TextKeyData.VOICE_INPUT),
        dynamicActions = listOf(
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING),
            QuickAction.InsertKey(TextKeyData.UNDO),
            QuickAction.InsertKey(TextKeyData.REDO),
            QuickAction.InsertKey(TextKeyData.SETTINGS),
            QuickAction.InsertKey(TextKeyData.TOGGLE_FLOATING_WINDOW),
            QuickAction.InsertKey(TextKeyData.TOGGLE_RESIZE_MODE),
            QuickAction.InsertKey(TextKeyData.TOGGLE_COMPACT_LAYOUT),
            QuickAction.InsertKey(TextKeyData.TOGGLE_AUTOCORRECT),
            QuickAction.InsertKey(TextKeyData.TOGGLE_INCOGNITO_MODE),
            QuickAction.InsertKey(TextKeyData.ARROW_UP),
            QuickAction.InsertKey(TextKeyData.ARROW_DOWN),
            QuickAction.InsertKey(TextKeyData.ARROW_LEFT),
            QuickAction.InsertKey(TextKeyData.ARROW_RIGHT),
            QuickAction.InsertKey(TextKeyData.CLIPBOARD_CLEAR_PRIMARY_CLIP),
            QuickAction.InsertKey(TextKeyData.CLIPBOARD_COPY),
            QuickAction.InsertKey(TextKeyData.CLIPBOARD_CUT),
            QuickAction.InsertKey(TextKeyData.CLIPBOARD_PASTE),
            QuickAction.InsertKey(TextKeyData.CLIPBOARD_SELECT_ALL),
            QuickAction.InsertKey(TextKeyData.LANGUAGE_SWITCH),
            QuickAction.InsertKey(TextKeyData.FORWARD_DELETE),
            QuickAction.InsertKey(TextKeyData.IME_HIDE_UI),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA),
        ),
        hiddenActions = emptyList(),
    )

    @Test
    fun `default Smartbar quick action order matches the nine-control bar and moves TextEditing to options`() {
        val topSix = QuickActionArrangement.Default.dynamicActions.take(6)
        assertEquals(
            listOf(
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE),
                QuickAction.InsertKey(TextKeyData.SETTINGS),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING),
            ),
            topSix,
        )
        assertEquals(QuickAction.InsertKey(TextKeyData.VOICE_INPUT), QuickActionArrangement.Default.stickyAction)
        assertEquals(
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA),
            QuickActionArrangement.Default.dynamicActions.last(),
        )
    }

    @Test
    fun `options button stands between Sticker and Clipboard and overflow holds exactly the remaining actions`() {
        val visibleFive = QuickActionArrangement.Default.dynamicActions.take(5)
        val innerRow = buildSmartbarRowItems(visibleFive, showOverflowAction = true)
        assertEquals(
            listOf(
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS),
                ToggleOverflowPanelAction,
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE),
                QuickAction.InsertKey(TextKeyData.SETTINGS),
            ),
            innerRow,
        )
        val overflow = overflowDynamicActions(QuickActionArrangement.Default.dynamicActions, visibleFive.size)
        assertEquals(QuickActionArrangement.Default.dynamicActions.drop(5), overflow)
        assertEquals(QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING), overflow.first())
        assertTrue(visibleFive.none { it in overflow })
        assertEquals(QuickActionArrangement.Default.dynamicActions.size, visibleFive.size + overflow.size)

        // When 0 actions fit on the bar, overflow includes all dynamic actions (never drops index 0).
        assertEquals(
            QuickActionArrangement.Default.dynamicActions,
            overflowDynamicActions(QuickActionArrangement.Default.dynamicActions, 0),
        )
        // ACTIONS_ONLY prepends sticky voice action, so Options shifts one slot to stay between Sticker and Clipboard.
        val actionsOnlyVisible = listOf(QuickAction.InsertKey(TextKeyData.VOICE_INPUT)) + visibleFive.take(4)
        val actionsOnlyRow = buildSmartbarRowItems(
            visibleActions = actionsOnlyVisible,
            showOverflowAction = true,
            overflowIndex = SMARTBAR_OVERFLOW_INDEX + 1,
        )
        assertEquals(ToggleOverflowPanelAction, actionsOnlyRow[3])
        assertEquals(QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS), actionsOnlyRow[2])
        assertEquals(QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD), actionsOnlyRow[4])

        // When sticky action is null and Smartbar puts overflow in the sticky slot, row does not duplicate it.
        assertEquals(visibleFive, buildSmartbarRowItems(visibleFive, showOverflowAction = false))
    }

    @Test
    fun `all nine controls fit at 320 dp with equal slots and degrade cleanly on smaller widths`() {
        val outer320 = smartbarOuterSlotWidthDp(barWidthDp = 320f, barHeightDp = 44f, outerSlotCount = 3)
        val inner320 = 320f - 3f * outer320
        val slots320 = smartbarSlotCount(widthDp = inner320, heightDp = 44f)
        assertEquals(6, slots320)
        assertEquals(outer320, inner320 / slots320, 0.01f)
        assertEquals(320f / 9f, outer320, 0.01f)

        val outer360 = smartbarOuterSlotWidthDp(barWidthDp = 360f, barHeightDp = 44f, outerSlotCount = 3)
        val inner360 = 360f - 3f * outer360
        assertEquals(40f, outer360, 0.01f)
        assertEquals(6, smartbarSlotCount(widthDp = inner360, heightDp = 44f))
        assertEquals(40f, inner360 / 6f, 0.01f)

        assertEquals(44f, smartbarOuterSlotWidthDp(barWidthDp = 412f, barHeightDp = 44f, outerSlotCount = 3), 0.01f)
        assertEquals(6, smartbarSlotCount(widthDp = 188f, heightDp = 44f))
        assertEquals(4, smartbarSlotCount(widthDp = 130f, heightDp = 44f))
        assertEquals(12, smartbarSlotCount(widthDp = 540f, heightDp = 44f))
        assertEquals(0, smartbarSlotCount(widthDp = 0f, heightDp = 44f))
    }

    @Test
    fun `alpha 5 and alpha 6 default bars upgrade cleanly to the nine-control default`() {
        val smartPhrase = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE)
        val alpha5Raw = alpha5AndAlpha6Default()
        // AppPrefs.migrate appends a new action at the end before FlorisApplication runs the order migration.
        val alpha5AfterPrefMigrate = alpha5Raw.copy(dynamicActions = alpha5Raw.dynamicActions + smartPhrase)

        // alpha.6 shipped the same default bar as alpha.5; test both raw and post-AppPrefs-migrate forms.
        val alpha6Raw = alpha5AndAlpha6Default()
        val alpha6AfterPrefMigrate = alpha6Raw.copy(dynamicActions = alpha6Raw.dynamicActions + smartPhrase)

        assertEquals(QuickActionArrangement.Default, alpha5Raw.migrateSmartPhraseDefault())
        assertEquals(QuickActionArrangement.Default, alpha5AfterPrefMigrate.migrateSmartPhraseDefault())
        assertEquals(QuickActionArrangement.Default, alpha6Raw.migrateSmartPhraseDefault())
        assertEquals(QuickActionArrangement.Default, alpha6AfterPrefMigrate.migrateSmartPhraseDefault())
        // Idempotent on the new default.
        assertEquals(QuickActionArrangement.Default, QuickActionArrangement.Default.migrateSmartPhraseDefault())
    }

    @Test
    fun `pre-alpha-5 default bar chains through all migrations to the nine-control default`() {
        val emoji = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA)
        val stickers = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS)
        val smartPhrase = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE)
        val alpha4 = alpha5AndAlpha6Default().let { a5 ->
            val stored = a5.dynamicActions.dropLast(1).map { if (it == stickers) emoji else it } +
                stickers + smartPhrase
            a5.copy(dynamicActions = stored)
        }
        val upgraded = alpha4
            .migrateLegacyHandwritingFirstDefault()
            .migrateEmojiSecondDefault()
            .migrateSmartPhraseDefault()
        assertEquals(QuickActionArrangement.Default, upgraded)
    }

    @Test
    fun `customised bars keep their order with Smart Phrase added directly after Clipboard`() {
        val clipboard = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD)
        val smartPhrase = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE)
        val undo = QuickAction.InsertKey(TextKeyData.UNDO)
        val settings = QuickAction.InsertKey(TextKeyData.SETTINGS)
        val stickers = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS)
        val custom = QuickActionArrangement(
            stickyAction = QuickAction.InsertKey(TextKeyData.VOICE_INPUT),
            dynamicActions = listOf(undo, clipboard, stickers, settings),
            hiddenActions = listOf(QuickAction.InsertKey(TextKeyData.REDO)),
        )
        val expected = custom.copy(dynamicActions = listOf(undo, clipboard, smartPhrase, stickers, settings))
        assertEquals(expected, custom.migrateSmartPhraseDefault())
        // Also when AppPrefs.migrate already appended Smart Phrase at the end.
        val customAppended = custom.copy(dynamicActions = custom.dynamicActions + smartPhrase)
        assertEquals(expected, customAppended.migrateSmartPhraseDefault())
        // Idempotent once migrated.
        assertEquals(expected, expected.migrateSmartPhraseDefault())

        // If user customised stickyAction, keep it and insert Smart Phrase right after Clipboard.
        val customSticky = alpha5AndAlpha6Default().copy(
            stickyAction = settings,
            dynamicActions = alpha5AndAlpha6Default().dynamicActions.filter { it != settings },
        )
        val customStickyMigrated = customSticky.migrateSmartPhraseDefault()
        assertEquals(settings, customStickyMigrated.stickyAction)
        val clipIdx = customStickyMigrated.dynamicActions.indexOf(clipboard)
        assertEquals(smartPhrase, customStickyMigrated.dynamicActions[clipIdx + 1])

        // If Clipboard was hidden by the user, keep hiddenActions intact and add Smart Phrase to dynamicActions.
        val hiddenClipboard = QuickActionArrangement(
            stickyAction = QuickAction.InsertKey(TextKeyData.VOICE_INPUT),
            dynamicActions = listOf(undo, settings),
            hiddenActions = listOf(clipboard),
        )
        assertEquals(
            hiddenClipboard.copy(dynamicActions = listOf(undo, settings, smartPhrase)),
            hiddenClipboard.migrateSmartPhraseDefault(),
        )
    }

    @Test
    fun `former emoji-second default becomes the alpha 5 default and custom layouts stay`() {
        val emoji = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA)
        val stickers = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS)
        val alpha5 = alpha5AndAlpha6Default()
        // As the preference migration leaves it: the new action is appended to the stored order.
        val stored = alpha5.dynamicActions.dropLast(1)
            .map { if (it == stickers) emoji else it } + stickers
        val former = alpha5.copy(dynamicActions = stored)

        assertEquals(alpha5, former.migrateEmojiSecondDefault())
        assertEquals(alpha5, alpha5.migrateEmojiSecondDefault())

        val custom = former.copy(dynamicActions = listOf(emoji) + (stored - emoji))
        assertEquals(custom, custom.migrateEmojiSecondDefault())
    }

    @Test
    fun `legacy handwriting-first Smartbar default migrates cleanly to emoji-first while preserving custom layouts`() {
        val legacy = QuickActionArrangement(
            stickyAction = QuickAction.InsertKey(TextKeyData.VOICE_INPUT),
            dynamicActions = listOf(
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA),
                QuickAction.InsertKey(TextKeyData.UNDO),
            ),
            hiddenActions = emptyList(),
        )
        val migrated = legacy.migrateLegacyHandwritingFirstDefault()
        assertEquals(
            listOf(
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING),
                QuickAction.InsertKey(TextKeyData.UNDO),
            ),
            migrated.dynamicActions,
        )
        // Idempotent on second call
        assertEquals(migrated, migrated.migrateLegacyHandwritingFirstDefault())

        // Custom user arrangement is left completely untouched
        val custom = QuickActionArrangement(
            stickyAction = QuickAction.InsertKey(TextKeyData.VOICE_INPUT),
            dynamicActions = listOf(
                QuickAction.InsertKey(TextKeyData.SETTINGS),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
            ),
            hiddenActions = emptyList(),
        )
        assertEquals(custom, custom.migrateLegacyHandwritingFirstDefault())
    }
}

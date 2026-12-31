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

package dev.patrickgold.florisboard.ime.smartbar.quickaction

import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.lib.io.DefaultJsonConfig
import dev.patrickgold.jetpref.datastore.model.PreferenceSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.plus
import kotlinx.serialization.modules.polymorphic

val QuickActionJsonConfig = Json(DefaultJsonConfig) {
    classDiscriminator = "$"
    encodeDefaults = false
    ignoreUnknownKeys = true
    isLenient = false

    serializersModule += SerializersModule {
        polymorphic(QuickAction::class) {
            subclass(QuickAction.InsertKey::class, QuickAction.InsertKey.serializer())
            subclass(QuickAction.InsertText::class, QuickAction.InsertText.serializer())
            defaultDeserializer { QuickAction.InsertKey.serializer() }
        }
    }
}

@Serializable
data class QuickActionArrangement(
    val stickyAction: QuickAction?,
    val dynamicActions: List<QuickAction>,
    val hiddenActions: List<QuickAction>,
) {
    operator fun contains(action: QuickAction): Boolean {
        return stickyAction == action || dynamicActions.contains(action) || hiddenActions.contains(action)
    }

    fun distinct(): QuickActionArrangement {
        val distinctSet = mutableSetOf<QuickAction>()
        if (stickyAction != null) {
            distinctSet.add(stickyAction)
        }
        val distinctDynamicActions = dynamicActions.filter { distinctSet.add(it) }
        val distinctHiddenActions = hiddenActions.filter { distinctSet.add(it) }
        return QuickActionArrangement(
            stickyAction = stickyAction,
            dynamicActions = distinctDynamicActions,
            hiddenActions = distinctHiddenActions,
        )
    }

    /**
     * Upgrades Akshar's legacy default Smartbar order (`[Patro, Handwriting, Text Editing,
     * Clipboard, Emoji, ...]`) so Emoji appears directly on the visible top bar beside Patro while
     * Handwriting moves cleanly into the overflow option panel. User-customized arrangements are
     * preserved unchanged.
     */
    fun migrateLegacyHandwritingFirstDefault(): QuickActionArrangement {
        val patro = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES)
        val handwriting = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING)
        val textEditing = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING)
        val clipboard = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD)
        val emoji = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA)
        val legacyPrefix = listOf(patro, handwriting, textEditing, clipboard, emoji)
        if (dynamicActions.size >= legacyPrefix.size && dynamicActions.take(legacyPrefix.size) == legacyPrefix) {
            return copy(
                dynamicActions = listOf(patro, emoji, textEditing, clipboard, handwriting) +
                    dynamicActions.drop(legacyPrefix.size),
            )
        }
        return this
    }

    /**
     * Upgrades the former default order (`[Patro, Emoji, Text Editing, Clipboard, Handwriting, ...]`)
     * to the present one: Stickers take the place of Emoji, which now has a key on the bottom row and
     * moves to the end of the option panel. User-customized arrangements are preserved unchanged.
     */
    fun migrateEmojiSecondDefault(): QuickActionArrangement {
        val stickers = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS)
        val emoji = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA)
        val formerPrefix = listOf(
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
            emoji,
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
            QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING),
        )
        if (dynamicActions.take(formerPrefix.size) != formerPrefix) return this
        val rest = dynamicActions.drop(formerPrefix.size).filter { it != stickers }
        return copy(
            dynamicActions = formerPrefix.map { if (it == emoji) stickers else it } + rest + emoji,
            hiddenActions = hiddenActions.filter { it != stickers },
        )
    }

    /**
     * Upgrades the alpha.5 / alpha.6 default Smartbar order (`[Patro, Stickers, Text Editing,
     * Clipboard, Handwriting, ...]`) to the nine-control bar (`[Patro, Stickers, Clipboard,
     * Smart Phrase, Settings, Text Editing, Handwriting, ...]`, with Options between Stickers and
     * Clipboard). User-customised bars keep their order with Smart Phrase added directly after
     * Clipboard.
     */
    fun migrateSmartPhraseDefault(): QuickActionArrangement {
        val patro = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES)
        val stickers = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS)
        val textEditing = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING)
        val clipboard = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD)
        val handwriting = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING)
        val smartPhrase = QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE)
        val settings = QuickAction.InsertKey(TextKeyData.SETTINGS)
        val voice = QuickAction.InsertKey(TextKeyData.VOICE_INPUT)

        if (stickyAction == smartPhrase || smartPhrase in hiddenActions) return this

        val withoutSmartPhrase = dynamicActions.filter { it != smartPhrase }
        val formerPrefix = listOf(patro, stickers, textEditing, clipboard, handwriting)
        if (stickyAction == voice &&
            settings in withoutSmartPhrase &&
            withoutSmartPhrase.take(formerPrefix.size) == formerPrefix
        ) {
            val rest = withoutSmartPhrase.drop(formerPrefix.size).filter { it != settings }
            return copy(
                dynamicActions = listOf(
                    patro,
                    stickers,
                    clipboard,
                    smartPhrase,
                    settings,
                    textEditing,
                    handwriting,
                ) + rest,
                hiddenActions = hiddenActions.filter { it != smartPhrase },
            )
        }

        // Customised bar (or already on the new default): leave an explicitly placed Smart Phrase
        // alone; otherwise add it directly after Clipboard (or at the end if Clipboard is absent).
        if (smartPhrase in dynamicActions && dynamicActions.lastOrNull() != smartPhrase) return this
        val clipboardIndex = withoutSmartPhrase.indexOf(clipboard)
        val updated = if (clipboardIndex >= 0) {
            buildList(withoutSmartPhrase.size + 1) {
                addAll(withoutSmartPhrase.subList(0, clipboardIndex + 1))
                add(smartPhrase)
                addAll(withoutSmartPhrase.subList(clipboardIndex + 1, withoutSmartPhrase.size))
            }
        } else {
            withoutSmartPhrase + smartPhrase
        }
        return if (updated == dynamicActions) this else copy(dynamicActions = updated)
    }

    companion object {
        val Default = QuickActionArrangement(
            stickyAction = QuickAction.InsertKey(TextKeyData.VOICE_INPUT),
            dynamicActions = listOf(
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_NEPALI_UTILITIES),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_STICKERS),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_CLIPBOARD),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_SMART_PHRASE),
                QuickAction.InsertKey(TextKeyData.SETTINGS),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_TEXT_EDITING),
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_HANDWRITING),
                QuickAction.InsertKey(TextKeyData.UNDO),
                QuickAction.InsertKey(TextKeyData.REDO),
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
                // On the bottom row; here for those who switch that key off.
                QuickAction.InsertKey(TextKeyData.IME_UI_MODE_MEDIA),
            ),
            hiddenActions = listOf(
            ),
        )
    }

    object Serializer : PreferenceSerializer<QuickActionArrangement> {
        override fun serialize(value: QuickActionArrangement): String {
            return QuickActionJsonConfig.encodeToString(value)
        }

        override fun deserialize(value: String): QuickActionArrangement {
            return QuickActionJsonConfig.decodeFromString(value)
        }
    }
}

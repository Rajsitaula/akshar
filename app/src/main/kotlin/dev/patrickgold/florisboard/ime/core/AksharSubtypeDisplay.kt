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

package dev.patrickgold.florisboard.ime.core

import dev.patrickgold.florisboard.lib.FlorisLocale

/**
 * Computes Akshar's visual flag/mode badges and clear human-readable labels for each keyboard
 * subtype so users can immediately distinguish:
 * - Traditional Nepali Bakaman (`🇳🇵`)
 * - Preeti Half-Shift (`🇳🇵प`)
 * - Romanized Nepali (`🇺🇸→🇳🇵`)
 * - Nepali Unicode Phonetic (`🇳🇵य`)
 * - Direct Nepali Alphabet (`🇳🇵अ`)
 * - English QWERTY (`🇺🇸` / country flag)
 */
object AksharSubtypeDisplay {
    const val FLAG_NEPAL = "\uD83C\uDDF3\uD83C\uDDF5"       // 🇳🇵
    const val FLAG_US = "\uD83C\uDDFA\uD83C\uDDF8"          // 🇺🇸
    const val BADGE_PREETI = "${FLAG_NEPAL}प"                // 🇳🇵प
    const val BADGE_ROMANIZED = "$FLAG_US\u2192$FLAG_NEPAL" // 🇺🇸→🇳🇵
    const val BADGE_UNICODE_PHONETIC = "${FLAG_NEPAL}य"     // 🇳🇵य
    const val BADGE_ALPHABET = "${FLAG_NEPAL}अ"             // 🇳🇵अ

    const val SPACE_WATERMARK_NEPALI = "अक्षर"
    const val SPACE_WATERMARK_LATIN = "AKSHAR"

    /**
     * Compact flag/mode badge rendered on the Smartbar Language Switch button
     * (replacing the generic monochrome globe icon).
     */
    fun flagBadge(subtype: Subtype): String {
        val layoutId = subtype.layoutMap.characters.componentId
        return when (layoutId) {
            "nepali_bakaman" -> FLAG_NEPAL
            "nepali_bakaman_preeti" -> BADGE_PREETI
            "nepali_romanized" -> BADGE_ROMANIZED
            "nepali_unicode_phonetic" -> BADGE_UNICODE_PHONETIC
            "nepali_alphabet" -> BADGE_ALPHABET
            else -> flagForLocale(subtype.primaryLocale)
        }
    }

    /**
     * Whisper-subtle Spacebar brand watermark: "अक्षर" on Nepali layouts and uppercase "AKSHAR"
     * on English/Latin layouts, keeping the Spacebar clean while the Smartbar flag button shows
     * the exact active keyboard mode.
     */
    fun spaceBarWatermark(subtype: Subtype): String {
        val layoutId = subtype.layoutMap.characters.componentId
        val isNepali = layoutId.startsWith("nepali_") ||
            subtype.primaryLocale.language.equals("ne", ignoreCase = true)
        return if (isNepali) SPACE_WATERMARK_NEPALI else SPACE_WATERMARK_LATIN
    }

    /**
     * Clear Spacebar label distinguishing each Nepali typing mode (instead of showing an
     * identical "Nepali (Nepal)" label across Bakaman, Romanized, and Direct Alphabet).
     */
    fun spaceBarLabel(
        subtype: Subtype,
        displayLanguageNamesIn: DisplayLanguageNamesIn,
        fallbackLocaleDisplayName: String,
    ): String {
        return when (subtype.layoutMap.characters.componentId) {
            "nepali_bakaman" -> when (displayLanguageNamesIn) {
                DisplayLanguageNamesIn.NATIVE_LOCALE -> "नेपाली · बकमान"
                DisplayLanguageNamesIn.SYSTEM_LOCALE -> "नेपाली (Bakaman)"
            }
            "nepali_bakaman_preeti" -> when (displayLanguageNamesIn) {
                DisplayLanguageNamesIn.NATIVE_LOCALE -> "नेपाली · प्रीति/बकमान"
                DisplayLanguageNamesIn.SYSTEM_LOCALE -> "नेपाली (Preeti/Bakaman)"
            }
            "nepali_romanized" -> "Romanized → नेपाली"
            "nepali_unicode_phonetic" -> when (displayLanguageNamesIn) {
                DisplayLanguageNamesIn.NATIVE_LOCALE -> "नेपाली · युनिकोड"
                DisplayLanguageNamesIn.SYSTEM_LOCALE -> "नेपाली (Unicode Phonetic)"
            }
            "nepali_alphabet" -> when (displayLanguageNamesIn) {
                DisplayLanguageNamesIn.NATIVE_LOCALE -> "नेपाली · वर्णमाला"
                DisplayLanguageNamesIn.SYSTEM_LOCALE -> "नेपाली (Alphabet)"
            }
            else -> fallbackLocaleDisplayName
        }
    }

    /**
     * Rich display name with leading flag badge for Akshar's in-keyboard subtype picker panel.
     */
    fun pickerDisplayName(subtype: Subtype): String {
        val layoutId = subtype.layoutMap.characters.componentId
        return when (layoutId) {
            "nepali_bakaman" -> "$FLAG_NEPAL नेपाली - बकमान (Traditional Bakaman)"
            "nepali_bakaman_preeti" -> "$BADGE_PREETI नेपाली - प्रीति/बकमान (Preeti Half-Shift)"
            "nepali_romanized" -> "$BADGE_ROMANIZED नेपाली - Romanized (English → Nepali)"
            "nepali_unicode_phonetic" -> "$BADGE_UNICODE_PHONETIC नेपाली - युनिकोड ध्वन्यात्मक (Unicode Phonetic)"
            "nepali_alphabet" -> "$BADGE_ALPHABET नेपाली - वर्णमाला (Direct Alphabet)"
            else -> {
                val badge = flagForLocale(subtype.primaryLocale)
                val name = subtype.primaryLocale.displayName()
                "$badge $name"
            }
        }
    }

    /**
     * Human-readable screen reader label without raw flag emoji sequences so TalkBack announces
     * the active Nepali or English keyboard layout clearly instead of reading regional indicator
     * flag symbols aloud.
     */
    fun accessibilityLabel(subtype: Subtype): String {
        val layoutId = subtype.layoutMap.characters.componentId
        return when (layoutId) {
            "nepali_bakaman" -> "नेपाली बकमान (Nepali Traditional Bakaman)"
            "nepali_bakaman_preeti" -> "नेपाली प्रीति बकमान (Nepali Preeti Half-Shift)"
            "nepali_romanized" -> "रोमनाइज्ड नेपाली (Romanized Nepali, English to Nepali)"
            "nepali_unicode_phonetic" -> "नेपाली युनिकोड ध्वन्यात्मक (Nepali Unicode Phonetic)"
            "nepali_alphabet" -> "नेपाली वर्णमाला (Direct Nepali Alphabet)"
            else -> subtype.primaryLocale.displayName().ifBlank { subtype.primaryLocale.localeTag() }
        }
    }

    /**
     * Curated sort order for the Add Subtype presets list so all Nepali layouts (including
     * community-requested Unicode Phonetic and Preeti Half-Shift) appear at the very top
     * followed by English and then all other locales in their original order.
     */
    fun sortPresetsForPicker(presets: List<SubtypePreset>): List<SubtypePreset> {
        return presets.withIndex()
            .sortedWith(
                compareBy<IndexedValue<SubtypePreset>>(
                    { presetSortPriority(it.value) },
                    { it.index },
                )
            )
            .map { it.value }
    }

    private fun presetSortPriority(preset: SubtypePreset): Int {
        val lang = preset.locale.language.lowercase()
        val layoutId = preset.preferred.characters.componentId
        if (lang == "ne") {
            return when (layoutId) {
                "nepali_bakaman" -> 0
                "nepali_romanized" -> 1
                "nepali_unicode_phonetic" -> 2
                "nepali_alphabet" -> 3
                "nepali_bakaman_preeti" -> 4
                else -> 5
            }
        }
        if (lang == "en") {
            return when (preset.locale.country.uppercase()) {
                "US" -> 10
                "GB", "UK" -> 11
                "AU" -> 12
                "CA" -> 13
                else -> 14
            }
        }
        return 100
    }

    /**
     * Clear, flag-badged title for a [SubtypePreset] in the Add Subtype presets dialog and
     * suggested presets card. Avoids showing identical "Nepali (Nepal)" rows across all 5
     * Nepali layouts.
     */
    fun presetPickerTitle(
        preset: SubtypePreset,
        displayLanguageNamesIn: DisplayLanguageNamesIn,
    ): String {
        val layoutId = preset.preferred.characters.componentId
        return when (layoutId) {
            "nepali_bakaman",
            "nepali_bakaman_preeti",
            "nepali_romanized",
            "nepali_unicode_phonetic",
            "nepali_alphabet",
            -> pickerDisplayName(preset.toSubtype())
            else -> {
                val badge = flagForLocale(preset.locale)
                val name = when (displayLanguageNamesIn) {
                    DisplayLanguageNamesIn.SYSTEM_LOCALE -> preset.locale.displayName()
                    DisplayLanguageNamesIn.NATIVE_LOCALE -> preset.locale.displayName(preset.locale)
                }
                "$badge $name"
            }
        }
    }

    /**
     * Concise, recognizable secondary line for a [SubtypePreset] showing keycap hints for Akshar's
     * Nepali layouts instead of raw layout component IDs like `nepali_unicode_phonetic`.
     */
    fun presetPickerSubtitle(
        preset: SubtypePreset,
        layoutLabel: String? = null,
    ): String {
        return when (preset.preferred.characters.componentId) {
            "nepali_bakaman" -> "ब क म ा न · Traditional Unicode Bakaman"
            "nepali_romanized" -> "hamro → हाम्रो · Type Nepali with English letters"
            "nepali_unicode_phonetic" -> "Community requested · ट ◌ौ ◌े र त य · Direct Unicode"
            "nepali_alphabet" -> "अ आ इ ई उ · Alphabetical Nepali keys"
            "nepali_bakaman_preeti" -> "क् ख् ग् ण् ष् · Authentic Preeti Half-Shift"
            else -> layoutLabel?.takeIf { it.isNotBlank() } ?: preset.preferred.characters.componentId
        }
    }

    /**
     * Converts a [FlorisLocale]'s 2-letter ISO-3166 country code into its Unicode Regional
     * Indicator flag emoji (defaulting `ne` → `🇳🇵` and `en` → `🇺🇸`).
     */
    fun flagForLocale(locale: FlorisLocale): String {
        val lang = locale.language.lowercase()
        val country = locale.country.uppercase()
        if (country.length == 2 && country[0] in 'A'..'Z' && country[1] in 'A'..'Z') {
            val normalizedCountry = if (country == "UK") "GB" else country
            return countryCodeToFlagEmoji(normalizedCountry)
        }
        return when (lang) {
            "ne" -> FLAG_NEPAL
            "en" -> FLAG_US
            else -> lang.uppercase().ifBlank { "🌐" }
        }
    }

    private fun countryCodeToFlagEmoji(iso2: String): String {
        val base = 0x1F1E6
        val first = base + (iso2[0] - 'A')
        val second = base + (iso2[1] - 'A')
        return buildString(4) {
            append(Character.toChars(first))
            append(Character.toChars(second))
        }
    }
}

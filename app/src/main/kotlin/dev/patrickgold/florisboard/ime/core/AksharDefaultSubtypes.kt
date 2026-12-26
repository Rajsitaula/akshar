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

import dev.patrickgold.florisboard.ime.keyboard.extCoreComposer
import dev.patrickgold.florisboard.ime.keyboard.extCoreCurrencySet
import dev.patrickgold.florisboard.ime.keyboard.extCoreLayout
import dev.patrickgold.florisboard.ime.keyboard.extCorePopupMapping
import dev.patrickgold.florisboard.ime.keyboard.extCorePunctuationRule
import dev.patrickgold.florisboard.ime.nlp.latin.LatinLanguageProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliDevanagariProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.lib.FlorisLocale

/**
 * Default Akshar first-launch subtypes providing instant out-of-the-box access to
 * Traditional Nepali Bakaman (बकमान), Romanized Nepali, Direct Nepali Alphabet,
 * and English QWERTY with one-tap language switching.
 */
object AksharDefaultSubtypes {
    private val LOCALE_NE_NP = FlorisLocale.from("ne", "NP")
    private val LOCALE_EN_US = FlorisLocale.from("en", "US")

    val TRADITIONAL_BAKAMAN = Subtype(
        id = 1L,
        primaryLocale = LOCALE_NE_NP,
        secondaryLocales = emptyList(),
        nlpProviders = SubtypeNlpProviderMap(
            spelling = NepaliDevanagariProvider.ProviderId,
            suggestion = NepaliDevanagariProvider.ProviderId,
        ),
        composer = extCoreComposer("devanagari-unicode"),
        currencySet = extCoreCurrencySet("nepalese_rupee"),
        punctuationRule = extCorePunctuationRule("default"),
        popupMapping = extCorePopupMapping("ne-bakaman"),
        layoutMap = SubtypeLayoutMap(
            characters = extCoreLayout("nepali_bakaman"),
            symbols = extCoreLayout("nepali"),
            symbols2 = extCoreLayout("nepali"),
            numeric = extCoreLayout("nepali"),
            numericAdvanced = extCoreLayout("nepali"),
            numericRow = extCoreLayout("devanagari"),
        ),
    )

    val ROMANIZED_NEPALI = Subtype(
        id = 2L,
        primaryLocale = LOCALE_NE_NP,
        secondaryLocales = listOf(LOCALE_EN_US),
        nlpProviders = SubtypeNlpProviderMap(
            spelling = NepaliRomanizedProvider.ProviderId,
            suggestion = NepaliRomanizedProvider.ProviderId,
        ),
        composer = extCoreComposer("appender"),
        currencySet = extCoreCurrencySet("nepalese_rupee"),
        punctuationRule = extCorePunctuationRule("default"),
        popupMapping = extCorePopupMapping("ne-romanized"),
        layoutMap = SubtypeLayoutMap(
            characters = extCoreLayout("nepali_romanized"),
            symbols = extCoreLayout("nepali"),
            symbols2 = extCoreLayout("nepali"),
            numeric = extCoreLayout("nepali"),
            numericAdvanced = extCoreLayout("nepali"),
            numericRow = extCoreLayout("devanagari"),
        ),
    )

    val DIRECT_NEPALI_ALPHABET = Subtype(
        id = 3L,
        primaryLocale = LOCALE_NE_NP,
        secondaryLocales = emptyList(),
        nlpProviders = SubtypeNlpProviderMap(
            spelling = NepaliDevanagariProvider.ProviderId,
            suggestion = NepaliDevanagariProvider.ProviderId,
        ),
        composer = extCoreComposer("devanagari-unicode"),
        currencySet = extCoreCurrencySet("nepalese_rupee"),
        punctuationRule = extCorePunctuationRule("default"),
        popupMapping = extCorePopupMapping("ne-alphabet"),
        layoutMap = SubtypeLayoutMap(
            characters = extCoreLayout("nepali_alphabet"),
            symbols = extCoreLayout("nepali"),
            symbols2 = extCoreLayout("nepali"),
            numeric = extCoreLayout("nepali"),
            numericAdvanced = extCoreLayout("nepali"),
            numericRow = extCoreLayout("devanagari"),
        ),
    )

    val ENGLISH_QWERTY = Subtype(
        id = 4L,
        primaryLocale = LOCALE_EN_US,
        secondaryLocales = emptyList(),
        nlpProviders = SubtypeNlpProviderMap(
            spelling = LatinLanguageProvider.ProviderId,
            suggestion = LatinLanguageProvider.ProviderId,
        ),
        composer = extCoreComposer("appender"),
        currencySet = extCoreCurrencySet("dollar"),
        punctuationRule = extCorePunctuationRule("default"),
        popupMapping = extCorePopupMapping("en"),
        layoutMap = SubtypeLayoutMap(
            characters = extCoreLayout("qwerty"),
        ),
    )

    val UNICODE_PHONETIC = Subtype(
        id = 5L,
        primaryLocale = LOCALE_NE_NP,
        secondaryLocales = emptyList(),
        nlpProviders = SubtypeNlpProviderMap(
            spelling = NepaliDevanagariProvider.ProviderId,
            suggestion = NepaliDevanagariProvider.ProviderId,
        ),
        composer = extCoreComposer("devanagari-unicode"),
        currencySet = extCoreCurrencySet("nepalese_rupee"),
        punctuationRule = extCorePunctuationRule("default"),
        popupMapping = extCorePopupMapping("ne-unicode-phonetic"),
        layoutMap = SubtypeLayoutMap(
            characters = extCoreLayout("nepali_unicode_phonetic"),
            symbols = extCoreLayout("nepali"),
            symbols2 = extCoreLayout("nepali"),
            numeric = extCoreLayout("nepali"),
            numericAdvanced = extCoreLayout("nepali"),
            numericRow = extCoreLayout("devanagari"),
        ),
    )

    val PREETI_HALF_SHIFT = Subtype(
        id = 6L,
        primaryLocale = LOCALE_NE_NP,
        secondaryLocales = emptyList(),
        nlpProviders = SubtypeNlpProviderMap(
            spelling = NepaliDevanagariProvider.ProviderId,
            suggestion = NepaliDevanagariProvider.ProviderId,
        ),
        composer = extCoreComposer("devanagari-unicode"),
        currencySet = extCoreCurrencySet("nepalese_rupee"),
        punctuationRule = extCorePunctuationRule("default"),
        popupMapping = extCorePopupMapping("ne-preeti"),
        layoutMap = SubtypeLayoutMap(
            characters = extCoreLayout("nepali_bakaman_preeti"),
            symbols = extCoreLayout("nepali"),
            symbols2 = extCoreLayout("nepali"),
            numeric = extCoreLayout("nepali"),
            numericAdvanced = extCoreLayout("nepali"),
            numericRow = extCoreLayout("devanagari"),
        ),
    )

    val ALL: List<Subtype> = listOf(
        TRADITIONAL_BAKAMAN,
        ROMANIZED_NEPALI,
        DIRECT_NEPALI_ALPHABET,
        ENGLISH_QWERTY,
    )

    val ALL_KNOWN_PRESETS: List<Subtype> = listOf(
        TRADITIONAL_BAKAMAN,
        ROMANIZED_NEPALI,
        UNICODE_PHONETIC,
        DIRECT_NEPALI_ALPHABET,
        PREETI_HALF_SHIFT,
        ENGLISH_QWERTY,
    )
}

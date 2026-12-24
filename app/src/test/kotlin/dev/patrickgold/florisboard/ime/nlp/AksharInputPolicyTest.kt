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

package dev.patrickgold.florisboard.ime.nlp

import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.nlp.latin.LatinLanguageProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliDevanagariProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AksharInputPolicyTest {

    @Test
    fun `password fields are detected across KeyVariation and all Android password InputVariations`() {
        assertTrue(AksharInputPolicy.isPasswordField(KeyVariation.PASSWORD, InputAttributes.Variation.NORMAL))
        assertTrue(AksharInputPolicy.isPasswordField(KeyVariation.NORMAL, InputAttributes.Variation.PASSWORD))
        assertTrue(AksharInputPolicy.isPasswordField(KeyVariation.NORMAL, InputAttributes.Variation.VISIBLE_PASSWORD))
        assertTrue(AksharInputPolicy.isPasswordField(KeyVariation.NORMAL, InputAttributes.Variation.WEB_PASSWORD))

        assertFalse(AksharInputPolicy.isPasswordField(KeyVariation.NORMAL, InputAttributes.Variation.NORMAL))
        assertFalse(AksharInputPolicy.isPasswordField(KeyVariation.EMAIL_ADDRESS, InputAttributes.Variation.EMAIL_ADDRESS))
        assertFalse(AksharInputPolicy.isPasswordField(KeyVariation.URI, InputAttributes.Variation.URI))
    }

    @Test
    fun `auto-commit is disabled in password, email, and URI fields but enabled in normal prose`() {
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.PASSWORD, InputAttributes.Variation.NORMAL))
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.WEB_PASSWORD))
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.EMAIL_ADDRESS, InputAttributes.Variation.NORMAL))
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.WEB_EMAIL_ADDRESS))
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.URI, InputAttributes.Variation.NORMAL))
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.URI))

        assertTrue(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.NORMAL))
        assertTrue(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.SHORT_MESSAGE))
        assertTrue(AksharInputPolicy.isAutoCommitAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.LONG_MESSAGE))
    }

    @Test
    fun `private or sensitive input blocks learning for incognito, noPersonalizedLearning, and passwords`() {
        assertTrue(
            AksharInputPolicy.isPrivateOrSensitiveInput(
                isIncognitoMode = true,
                flagNoPersonalizedLearning = false,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = InputAttributes.Variation.NORMAL,
            )
        )
        assertTrue(
            AksharInputPolicy.isPrivateOrSensitiveInput(
                isIncognitoMode = false,
                flagNoPersonalizedLearning = true,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = InputAttributes.Variation.NORMAL,
            )
        )
        assertTrue(
            AksharInputPolicy.isPrivateOrSensitiveInput(
                isIncognitoMode = false,
                flagNoPersonalizedLearning = false,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = InputAttributes.Variation.VISIBLE_PASSWORD,
            )
        )
        assertFalse(
            AksharInputPolicy.isPrivateOrSensitiveInput(
                isIncognitoMode = false,
                flagNoPersonalizedLearning = false,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = InputAttributes.Variation.NORMAL,
            )
        )
    }

    @Test
    fun `candidate subtype guard prevents Romanized candidates from leaking into direct Devanagari or Latin`() {
        assertTrue(
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = NepaliRomanizedProvider.ProviderId,
                activeSubtypeProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = NepaliRomanizedProvider.ProviderId,
                activeSubtypeProviderId = NepaliDevanagariProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = NepaliDevanagariProvider.ProviderId,
                activeSubtypeProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = NepaliRomanizedProvider.ProviderId,
                activeSubtypeProviderId = LatinLanguageProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = null,
                activeSubtypeProviderId = NepaliDevanagariProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.isCandidateMatchingActiveSubtype(
                candidateProviderId = "",
                activeSubtypeProviderId = NepaliDevanagariProvider.ProviderId,
            )
        )
    }

    @Test
    fun `shouldAutoCommitBeforeChar commits on prose punctuation but protects Devanagari matras, emails, URLs, and identifiers`() {
        val normalKey = KeyVariation.NORMAL
        val normalInput = InputAttributes.Variation.NORMAL

        // Prose punctuation should auto-commit Romanized/English composing words
        for (punct in listOf(",", ".", "!", "?", ";", ")", "।", "॥")) {
            assertTrue(
                AksharInputPolicy.shouldAutoCommitBeforeChar(punct, "namaste", normalKey, normalInput),
                "Expected punctuation '$punct' to trigger auto-commit",
            )
        }

        // Letters, Devanagari vowel signs (matras), virama/halant, and ZWJ/ZWNJ must NOT commit mid-word
        for (nonBreak in listOf("a", "क", "\u093E", "\u093F", "\u0947", "\u094D", "\u0902", "\u0901", "\u200D", "\u200C")) {
            assertFalse(
                AksharInputPolicy.shouldAutoCommitBeforeChar(nonBreak, "क", normalKey, normalInput),
                "Expected character U+${nonBreak[0].code.toString(16)} to keep composing intact",
            )
        }

        // Email handles, identifiers, hashtags, digits, contractions, and URL prefixes must NOT trigger rewrite
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar("@", "ram", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar(".", "ram@gmail", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar("_", "hello", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar("#", "nepal", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar("2", "ram", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar("'", "don", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar(":", "https", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar("/", "https:", normalKey, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar(".", "www", normalKey, normalInput))

        // Sensitive fields never auto-commit even on prose punctuation
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar(".", "secret", KeyVariation.PASSWORD, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar(".", "ram", KeyVariation.EMAIL_ADDRESS, normalInput))
        assertFalse(AksharInputPolicy.shouldAutoCommitBeforeChar(".", "akshar", KeyVariation.URI, normalInput))
    }

    @Test
    fun `findDevanagariComposingRange captures Devanagari words with matras and conjuncts without swallowing punctuation or digits`() {
        val sentence = "हाम्रो नेपाल"
        assertEquals(
            EditorRange(7, 12),
            AksharInputPolicy.findDevanagariComposingRange(sentence, localLastCommitPosition = 0),
        )

        // Trailing Danda / Double Danda / Nepali digits must not start a composing region
        assertEquals(
            EditorRange.Unspecified,
            AksharInputPolicy.findDevanagariComposingRange("नमस्ते।", localLastCommitPosition = 0),
        )
        assertEquals(
            EditorRange.Unspecified,
            AksharInputPolicy.findDevanagariComposingRange("श्लोक॥", localLastCommitPosition = 0),
        )
        assertEquals(
            EditorRange.Unspecified,
            AksharInputPolicy.findDevanagariComposingRange("२०८२", localLastCommitPosition = 0),
        )

        // Word typed right after Danda without space should start AFTER the Danda
        val afterDanda = "नमस्ते।हाम्रो"
        assertEquals(
            EditorRange(7, afterDanda.length),
            AksharInputPolicy.findDevanagariComposingRange(afterDanda, localLastCommitPosition = 0),
        )

        // Respects conjunct with ZWJ inside a Nepali word, while rejecting orphan leading ZWJ
        val withConjunct = "अक्षर"
        assertEquals(
            EditorRange(0, withConjunct.length),
            AksharInputPolicy.findDevanagariComposingRange(withConjunct, localLastCommitPosition = 0),
        )
        assertEquals(
            EditorRange.Unspecified,
            AksharInputPolicy.findDevanagariComposingRange("\u200D", localLastCommitPosition = 0),
        )

        // Respects localLastCommitPosition floor
        assertEquals(
            EditorRange.Unspecified,
            AksharInputPolicy.findDevanagariComposingRange("नेपाल", localLastCommitPosition = 5),
        )
    }

    @Test
    fun `doubleSpacePeriodReplacement emits Nepali Danda on Nepali subtypes and ASCII period elsewhere`() {
        // Devanagari word ending in vowel sign (matra) + space on Nepali subtype -> Danda + space
        assertEquals(
            "। ",
            AksharInputPolicy.doubleSpacePeriodReplacement("नेपाली ", activeLocaleLanguage = "ne"),
        )
        assertEquals(
            "। ",
            AksharInputPolicy.doubleSpacePeriodReplacement("हाम्रो ", activeLocaleLanguage = "ne"),
        )
        // Devanagari word ending in consonant + space on Nepali subtype -> Danda + space
        assertEquals(
            "। ",
            AksharInputPolicy.doubleSpacePeriodReplacement("नेपाल ", activeLocaleLanguage = "ne"),
        )

        // A Latin loanword or a number still ends a Nepali sentence -> Danda
        assertEquals("। ", AksharInputPolicy.doubleSpacePeriodReplacement("phone ", activeLocaleLanguage = "ne"))
        assertEquals("। ", AksharInputPolicy.doubleSpacePeriodReplacement("25 ", activeLocaleLanguage = "ne"))
        // Technical fields keep the ASCII period even on Nepali subtypes
        assertEquals(
            ". ",
            AksharInputPolicy.doubleSpacePeriodReplacement("hello ", activeLocaleLanguage = "ne", isProseField = false),
        )

        // English subtype -> ASCII period + space
        assertEquals(
            ". ",
            AksharInputPolicy.doubleSpacePeriodReplacement("hello ", activeLocaleLanguage = "en"),
        )

        // Existing sentence-ending punctuation or multiple spaces must never duplicate punctuation
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement("नेपाल। ", activeLocaleLanguage = "ne"))
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement("hello. ", activeLocaleLanguage = "en"))
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement("hello? ", activeLocaleLanguage = "en"))
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement("hello! ", activeLocaleLanguage = "en"))
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement("नेपाल  ", activeLocaleLanguage = "ne"))
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement(" ", activeLocaleLanguage = "ne"))
        assertNull(AksharInputPolicy.doubleSpacePeriodReplacement("नेपाल", activeLocaleLanguage = "ne"))
    }

    @Test
    fun `transliteration input method policy decouples Romanized Nepali from flagTextNoSuggestions while preserving sensitive guards`() {
        assertTrue(AksharInputPolicy.isTransliterationInputMethod(NepaliRomanizedProvider.ProviderId))
        assertFalse(AksharInputPolicy.isTransliterationInputMethod(NepaliDevanagariProvider.ProviderId))
        assertFalse(AksharInputPolicy.isTransliterationInputMethod(LatinLanguageProvider.ProviderId))

        // Non-text specialized input classes are always protected
        assertTrue(AksharInputPolicy.isNonTextField(InputAttributes.Type.NUMBER))
        assertTrue(AksharInputPolicy.isNonTextField(InputAttributes.Type.PHONE))
        assertTrue(AksharInputPolicy.isNonTextField(InputAttributes.Type.DATETIME))
        assertFalse(AksharInputPolicy.isNonTextField(InputAttributes.Type.TEXT))
        assertFalse(AksharInputPolicy.isNonTextField(InputAttributes.Type.NULL))

        // Romanized Nepali tracks composing words in TYPE_TEXT_FLAG_NO_SUGGESTIONS search fields
        assertTrue(
            AksharInputPolicy.shouldTrackComposingWord(
                isRichInputEditor = true,
                flagTextNoSuggestions = true,
                inputType = InputAttributes.Type.TEXT,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = InputAttributes.Variation.FILTER,
                suggestionProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
        // But does NOT send host composing spans when flagTextNoSuggestions=true
        assertFalse(
            AksharInputPolicy.shouldSendEditorComposingSpan(
                isRichInputEditor = true,
                flagTextNoSuggestions = true,
            )
        )
        assertTrue(
            AksharInputPolicy.shouldSendEditorComposingSpan(
                isRichInputEditor = true,
                flagTextNoSuggestions = false,
            )
        )

        // Password, Email, URI+NO_SUGGESTIONS, and Number/Phone/DateTime stay blocked
        assertFalse(
            AksharInputPolicy.shouldTrackComposingWord(
                isRichInputEditor = true,
                flagTextNoSuggestions = true,
                inputType = InputAttributes.Type.TEXT,
                keyVariation = KeyVariation.PASSWORD,
                inputVariation = InputAttributes.Variation.PASSWORD,
                suggestionProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.shouldTrackComposingWord(
                isRichInputEditor = true,
                flagTextNoSuggestions = true,
                inputType = InputAttributes.Type.TEXT,
                keyVariation = KeyVariation.EMAIL_ADDRESS,
                inputVariation = InputAttributes.Variation.EMAIL_ADDRESS,
                suggestionProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.shouldTrackComposingWord(
                isRichInputEditor = true,
                flagTextNoSuggestions = true,
                inputType = InputAttributes.Type.TEXT,
                keyVariation = KeyVariation.URI,
                inputVariation = InputAttributes.Variation.URI,
                suggestionProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
        assertFalse(
            AksharInputPolicy.shouldTrackComposingWord(
                isRichInputEditor = true,
                flagTextNoSuggestions = false,
                inputType = InputAttributes.Type.NUMBER,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = InputAttributes.Variation.NORMAL,
                suggestionProviderId = NepaliRomanizedProvider.ProviderId,
            )
        )
    }
}

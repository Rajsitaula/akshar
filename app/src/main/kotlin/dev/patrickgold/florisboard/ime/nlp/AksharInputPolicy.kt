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
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import org.akshar.linguistics.DevanagariScript

/**
 * Single-source-of-truth input reliability and privacy policy shared across Akshar's IME
 * components ([NlpManager], [dev.patrickgold.florisboard.ime.keyboard.KeyboardManager],
 * Nepali Romanized / Devanagari / Latin providers).
 *
 * Designed as pure Kotlin without Android framework dependencies so every daily-driver edge case
 * (password/email/URI protection, mid-word layout switches, Devanagari composing boundaries,
 * auto-commit triggers, and Nepali Danda double-space period) is directly unit-tested on JVM.
 */
object AksharInputPolicy {
    private const val DEVANAGARI_ABBREVIATION_SIGN: Char = '\u0970'

    private val URL_SCHEMES: Set<String> = setOf("http", "https", "ftp", "mailto", "tel")

    private val SENTENCE_END_CHARS: Set<Char> = setOf('.', '!', '?', '‽', '।', '॥')

    /**
     * Returns `true` when the active input field is any password or PIN field where suggestions,
     * next-word predictions, auto-commit, and learning must be completely suppressed.
     */
    fun isPasswordField(
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
    ): Boolean {
        if (keyVariation == KeyVariation.PASSWORD) return true
        return when (inputVariation) {
            InputAttributes.Variation.PASSWORD,
            InputAttributes.Variation.VISIBLE_PASSWORD,
            InputAttributes.Variation.WEB_PASSWORD -> true
            else -> false
        }
    }

    /**
     * Returns `true` when the active input field expects an email address.
     */
    fun isEmailField(
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
    ): Boolean {
        if (keyVariation == KeyVariation.EMAIL_ADDRESS) return true
        return when (inputVariation) {
            InputAttributes.Variation.EMAIL_ADDRESS,
            InputAttributes.Variation.WEB_EMAIL_ADDRESS -> true
            else -> false
        }
    }

    /**
     * Returns `true` when the active input field expects a URI / URL (e.g. browser address bar).
     */
    fun isUriField(
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
    ): Boolean {
        return keyVariation == KeyVariation.URI || inputVariation == InputAttributes.Variation.URI
    }

    /**
     * Returns `true` when the active input field is a non-text specialized input class
     * (numeric, OTP/PIN number pad, phone number, or date/time).
     */
    fun isNonTextField(inputType: InputAttributes.Type): Boolean {
        return when (inputType) {
            InputAttributes.Type.NUMBER,
            InputAttributes.Type.PHONE,
            InputAttributes.Type.DATETIME -> true
            else -> false
        }
    }

    /**
     * Returns `true` when [suggestionProviderId] represents a fundamental input-method
     * transliteration provider (Romanized Nepali) whose Latin-to-Devanagari conversion is core
     * text input rather than optional predictive text or autocorrection.
     */
    fun isTransliterationInputMethod(suggestionProviderId: String): Boolean {
        return suggestionProviderId == NepaliRomanizedProvider.ProviderId
    }

    /**
     * Returns `true` when user typing must never be recorded into local word frequency, bigram,
     * or rejection-learning overlays (Incognito, Android's `flagNoPersonalizedLearning`,
     * password/PIN/OTP/payment fields, or structured/raw editors).
     *
     * Delegates to [PersonalizationPrivacyGate] so every privacy check shares one source of truth.
     * Note: Private sessions disable learning and data retention only; offline Romanized Nepali
     * transliteration remains active in ordinary and search fields.
     */
    fun isPrivateOrSensitiveInput(
        isIncognitoMode: Boolean,
        flagNoPersonalizedLearning: Boolean,
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        inputType: InputAttributes.Type = InputAttributes.Type.TEXT,
        incognitoMode: IncognitoMode = if (isIncognitoMode) IncognitoMode.FORCE_ON else IncognitoMode.DYNAMIC_ON_OFF,
        hintText: String? = null,
        privateImeOptions: String? = null,
        fieldName: String? = null,
        label: String? = null,
    ): Boolean {
        return !PersonalizationPrivacyGate.evaluate(
            inputType = inputType,
            inputVariation = inputVariation,
            keyVariation = keyVariation,
            flagNoPersonalizedLearning = flagNoPersonalizedLearning,
            incognitoMode = incognitoMode,
            isUserIncognitoToggled = isIncognitoMode,
            hintText = hintText,
            privateImeOptions = privateImeOptions,
            fieldName = fieldName,
            label = label,
        ).canLearn
    }

    /**
     * Returns `true` if automatic Space/punctuation/Enter/Search commit of top transliteration
     * or autocorrect candidates is safe for this field. Disabled in Password, Email, URI, and
     * numeric/phone/datetime fields so logins, OTPs, email addresses, and URLs are never rewritten.
     *
     * Ordinary search fields (including `IME_ACTION_SEARCH`, `TYPE_TEXT_VARIATION_FILTER`,
     * `TYPE_TEXT_VARIATION_WEB_EDIT_TEXT`, and `TYPE_TEXT_FLAG_NO_SUGGESTIONS`) remain allowed.
     */
    fun isAutoCommitAllowedForField(
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        inputType: InputAttributes.Type = InputAttributes.Type.TEXT,
    ): Boolean {
        if (isNonTextField(inputType)) return false
        if (isPasswordField(keyVariation, inputVariation)) return false
        if (isEmailField(keyVariation, inputVariation)) return false
        if (isUriField(keyVariation, inputVariation)) return false
        return true
    }

    /**
     * Determines whether Akshar should track the active composing word for linguistic processing.
     *
     * - For optional suggestion providers (English, direct Devanagari), Android's
     *   `TYPE_TEXT_FLAG_NO_SUGGESTIONS` disables word tracking as before.
     * - For Romanized Nepali (a fundamental transliteration input method), word tracking remains
     *   enabled across ordinary text and search fields even when the host app sets
     *   `TYPE_TEXT_FLAG_NO_SUGGESTIONS`, `TYPE_TEXT_VARIATION_FILTER`, `IME_ACTION_SEARCH`, or
     *   `flagNoPersonalizedLearning`, while still respecting Password, Email, URI, and
     *   Numeric/Phone/DateTime safeguards.
     */
    fun shouldTrackComposingWord(
        isRichInputEditor: Boolean,
        flagTextNoSuggestions: Boolean,
        inputType: InputAttributes.Type,
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        suggestionProviderId: String,
    ): Boolean {
        if (!isRichInputEditor) return false
        if (isNonTextField(inputType) || isPasswordField(keyVariation, inputVariation)) return false
        if (isTransliterationInputMethod(suggestionProviderId)) {
            if (isEmailField(keyVariation, inputVariation)) return false
            if (isUriField(keyVariation, inputVariation)) {
                return !flagTextNoSuggestions
            }
            return true
        }
        return !flagTextNoSuggestions
    }

    /**
     * Determines whether Akshar should attach an Android composing underline span to the host
     * editor via `InputConnection.setComposingRegion()`.
     *
     * On editors declaring `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (common in Facebook, Messenger,
     * Instagram, YouTube, SearchView, React Native, and WebView search bars), we keep composing
     * tracking internal to Akshar and commit replacements atomically via
     * `deleteSurroundingText()` + `commitText()` so host TextWatchers cannot strip or fight
     * composing spans.
     */
    fun shouldSendEditorComposingSpan(
        isRichInputEditor: Boolean,
        flagTextNoSuggestions: Boolean,
    ): Boolean {
        return isRichInputEditor && !flagTextNoSuggestions
    }

    /**
     * Determines whether Romanized Nepali should activate its internal shadow composing buffer
     * because the host editor is raw (`TYPE_NULL`) or failed to supply a valid selection/text
     * window (e.g. `initialSelStart = -1` with `getTextBeforeCursor() == null`).
     */
    fun shouldUseShadowComposingFallback(
        isRichInputEditor: Boolean,
        hasValidSelection: Boolean,
        inputType: InputAttributes.Type,
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        suggestionProviderId: String,
    ): Boolean {
        if (!isTransliterationInputMethod(suggestionProviderId)) return false
        if (isRichInputEditor && hasValidSelection) return false
        if (isNonTextField(inputType)) return false
        if (isPasswordField(keyVariation, inputVariation)) return false
        if (isEmailField(keyVariation, inputVariation)) return false
        if (isUriField(keyVariation, inputVariation)) return false
        return true
    }

    /**
     * Returns `true` for characters that can belong inside an in-progress Romanized Nepali token
     * (including Latin letters, digits, Romanized markers, and URL/email/handle chars so English
     * and structured tokens remain intact instead of splitting mid-token).
     */
    fun isRomanizedTokenChar(ch: Char): Boolean {
        return (ch in 'a'..'z') ||
            (ch in 'A'..'Z') ||
            (ch in '0'..'9') ||
            ch == '\'' ||
            ch == '*' ||
            ch == '^' ||
            ch == '@' ||
            ch == '#' ||
            ch == '.' ||
            ch == '_' ||
            ch == '-' ||
            ch == ':' ||
            ch == '/'
    }

    /**
     * Guards against stale candidate leakage across subtype switches: an auto-commit candidate
     * may only commit when its originating [SuggestionProvider] matches the currently active
     * subtype's suggestion provider.
     */
    fun isCandidateMatchingActiveSubtype(
        candidateProviderId: String?,
        activeSubtypeProviderId: String,
    ): Boolean {
        return !candidateProviderId.isNullOrEmpty() && candidateProviderId == activeSubtypeProviderId
    }

    /**
     * Determines whether typing [insertedText] should auto-commit the current composing candidate
     * first (for example on prose punctuation like `,`, `.`, `।`, `?`, `!`), or continue the
     * current token untouched (letters, Devanagari combining marks/virama/joiners, digits,
     * apostrophes, emails `@`, identifiers `_`, hashtags `#`, and URL prefixes `www.`, `https:`).
     */
    fun shouldAutoCommitBeforeChar(
        insertedText: String,
        composingText: String,
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        inputType: InputAttributes.Type = InputAttributes.Type.TEXT,
    ): Boolean {
        if (!isAutoCommitAllowedForField(keyVariation, inputVariation, inputType)) return false
        if (insertedText.isEmpty() || composingText.isEmpty()) return false

        val cp = Character.codePointAt(insertedText, 0)
        if (Character.isAlphabetic(cp)) return false

        val charType = Character.getType(cp)
        if (charType == Character.NON_SPACING_MARK.toInt() ||
            charType == Character.COMBINING_SPACING_MARK.toInt() ||
            charType == Character.ENCLOSING_MARK.toInt()
        ) {
            return false
        }

        val ch = insertedText[0]
        if (ch == DevanagariScript.ZWJ || ch == DevanagariScript.ZWNJ) return false
        if (ch in '0'..'9') return false
        if (ch == '\'' || ch == '\u2019') return false
        if (ch == '@' || ch == '_' || ch == '#') return false

        if (ch == ':' && composingText.lowercase() in URL_SCHEMES) return false
        if (ch == '/' && (composingText.contains(':') || composingText.contains('/') || composingText.contains('.'))) {
            return false
        }
        if (ch == '.' && (
                composingText.contains('@') ||
                    composingText.contains("://") ||
                    composingText.equals("www", ignoreCase = true)
                )
        ) {
            return false
        }

        return true
    }

    /**
     * Returns `true` for Devanagari letters and combining marks that belong inside a Nepali word,
     * strictly excluding Devanagari sentence punctuation (`।`, `॥`), abbreviation sign (`॰`),
     * and Devanagari digits (`०`-`९`).
     */
    fun isDevanagariWordChar(ch: Char): Boolean {
        if (!DevanagariScript.isDevanagari(ch)) return false
        if (ch == DevanagariScript.DANDA || ch == DevanagariScript.DOUBLE_DANDA) return false
        if (ch == DEVANAGARI_ABBREVIATION_SIGN) return false
        if (DevanagariScript.isNepaliDigit(ch)) return false
        return true
    }

    /**
     * Computes the local composing word range for direct Devanagari layouts (Bakaman, Preeti,
     * Nepali Unicode Phonetic, Direct Alphabet) without swallowing trailing Danda (`।`),
     * Double Danda (`॥`), Nepali digits (`०`-`९`), or orphan ZWJ/ZWNJ joiners.
     */
    fun findDevanagariComposingRange(
        textBeforeSelection: CharSequence,
        localLastCommitPosition: Int,
    ): EditorRange {
        val end = textBeforeSelection.length
        if (end == 0) return EditorRange.Unspecified
        val floor = localLastCommitPosition.coerceIn(0, end)
        var start = end
        var hasWordChar = false
        while (start > floor) {
            val ch = textBeforeSelection[start - 1]
            if (isDevanagariWordChar(ch)) {
                hasWordChar = true
                start--
            } else if (ch == DevanagariScript.ZWJ || ch == DevanagariScript.ZWNJ) {
                start--
            } else {
                break
            }
        }
        while (start < end && (textBeforeSelection[start] == DevanagariScript.ZWJ || textBeforeSelection[start] == DevanagariScript.ZWNJ)) {
            start++
        }
        return if (hasWordChar && start < end) EditorRange(start, end) else EditorRange.Unspecified
    }

    /**
     * Computes the replacement punctuation for double-space period.
     *
     * Handles multi-code-unit Devanagari syllables ending in matras (such as `"नेपाली "` or
     * `"हाम्रो "`), emits Nepali Danda (`"। "`) on Nepali subtypes (also after a Latin word or a
     * number, which is a sentence end once a space follows), emits ASCII `". "` on other
     * subtypes and in technical fields, and refuses to insert duplicate punctuation after
     * existing sentence terminators (`.`, `!`, `?`, `‽`, `।`, `॥`).
     */
    fun doubleSpacePeriodReplacement(
        textBeforeCursor: String,
        activeLocaleLanguage: String,
        isProseField: Boolean = true,
    ): String? {
        if (textBeforeCursor.length < 2 || textBeforeCursor.last() != ' ') return null
        val preceding = textBeforeCursor[textBeforeCursor.length - 2]
        if (preceding.isWhitespace() || preceding in SENTENCE_END_CHARS) return null
        val isNepali = activeLocaleLanguage.equals("ne", ignoreCase = true)
        return if (isNepali && isProseField) "। " else ". "
    }
}

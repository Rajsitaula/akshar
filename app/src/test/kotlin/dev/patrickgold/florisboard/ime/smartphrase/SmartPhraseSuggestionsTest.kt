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

import dev.patrickgold.florisboard.ime.editor.EditorContent
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyDecision
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartPhraseSuggestionsTest {
    private val sickText = "मलाई आज सञ्चो छैन ।"
    private val sickPhrase = SmartPhrase(id = 1L, text = sickText, nepaliShortcut = "मसछ", romanShortcut = "ias")
    private val homePhrase = SmartPhrase(id = 2L, text = "Kathmandu, Nepal", romanShortcut = "/home")
    private val multilineText = "Line 1\n\n\tदोस्रो लाइन 🙏🏽\nLine 3"
    private val multilinePhrase = SmartPhrase(id = 3L, text = multilineText, romanShortcut = "ml")
    private val index = SmartPhraseIndex(listOf(sickPhrase, homePhrase, multilinePhrase))

    private fun cursorContent(
        before: String,
        after: String = "",
        composing: String = "",
        currentWord: String = composing,
    ): EditorContent {
        val text = before + after
        val cursor = EditorRange.cursor(before.length)
        val composingRange = if (composing.isNotEmpty() && before.endsWith(composing)) {
            EditorRange(before.length - composing.length, before.length)
        } else {
            EditorRange.Unspecified
        }
        val wordRange = if (currentWord.isNotEmpty() && before.endsWith(currentWord)) {
            EditorRange(before.length - currentWord.length, before.length)
        } else {
            EditorRange.Unspecified
        }
        return EditorContent(
            text = text,
            offset = 0,
            localSelection = cursor,
            localComposing = composingRange,
            localCurrentWord = wordRange,
        )
    }

    @Test
    fun `matches Roman case-insensitively, Nepali normalized, sign shortcuts, and bracketed words`() {
        for (typed in listOf("ias", "IAS", "Ias", "मसछ")) {
            val match = assertNotNull(
                SmartPhraseSuggestions.match(
                    index = index,
                    content = cursorContent("हजुर $typed", composing = typed),
                    decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                    isPasswordField = false,
                    isNonTextField = false,
                ),
                typed,
            )
            assertEquals(sickText, match.phrase.text)
            assertEquals(typed, match.typed)
        }

        // Sign shortcut works even when composing holds only the letters or nothing.
        val signWithLetters = assertNotNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = cursorContent("at /home", composing = "home"),
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertEquals("/home", signWithLetters.typed)
        assertEquals("Kathmandu, Nepal", signWithLetters.phrase.text)

        val signNoComposing = assertNotNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = cursorContent("at /home", composing = ""),
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertEquals("/home", signNoComposing.typed)

        // Bracketed shortcut falls back to currentWordText when composing spans are off.
        val bracketed = assertNotNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = cursorContent("(ias", composing = "", currentWord = "ias"),
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertEquals("ias", bracketed.typed)
        assertEquals(sickText, bracketed.phrase.text)
    }

    @Test
    fun `never matches outside cursor mode or mid-word`() {
        val selected = EditorContent(
            text = "ias",
            offset = 0,
            localSelection = EditorRange(0, 3),
            localComposing = EditorRange.Unspecified,
            localCurrentWord = EditorRange.Unspecified,
        )
        assertNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = selected,
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = EditorContent.Unspecified,
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = cursorContent("ias", after = "m", composing = "ias"),
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertNotNull(
            SmartPhraseSuggestions.match(
                index = index,
                content = cursorContent("ias", after = ".", composing = "ias"),
                decision = PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
    }

    @Test
    fun `blocks suggestions in private, incognito, sensitive, password, and non-text fields`() {
        val content = cursorContent("ias", composing = "ias")
        assertNull(
            SmartPhraseSuggestions.match(
                index,
                content,
                PersonalizationPrivacyDecision.BLOCK_ALL,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertNull(
            SmartPhraseSuggestions.match(
                index,
                content,
                PersonalizationPrivacyDecision.READ_ONLY,
                isPasswordField = false,
                isNonTextField = false,
            ),
        )
        assertNull(
            SmartPhraseSuggestions.match(
                index,
                content,
                PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = true,
                isNonTextField = false,
            ),
        )
        assertNull(
            SmartPhraseSuggestions.match(
                index,
                content,
                PersonalizationPrivacyDecision.ALLOW_ALL,
                isPasswordField = false,
                isNonTextField = true,
            ),
        )

        // End-to-end with PersonalizationPrivacyGate rules.
        val blockedGates = listOf(
            PersonalizationPrivacyGate.evaluate(
                inputType = InputAttributes.Type.TEXT,
                inputVariation = InputAttributes.Variation.PASSWORD,
                keyVariation = KeyVariation.PASSWORD,
                flagNoPersonalizedLearning = false,
                incognitoMode = IncognitoMode.FORCE_OFF,
                isUserIncognitoToggled = false,
            ),
            PersonalizationPrivacyGate.evaluate(
                inputType = InputAttributes.Type.TEXT,
                inputVariation = InputAttributes.Variation.NORMAL,
                keyVariation = KeyVariation.NORMAL,
                flagNoPersonalizedLearning = false,
                incognitoMode = IncognitoMode.FORCE_ON,
                isUserIncognitoToggled = false,
            ),
            PersonalizationPrivacyGate.evaluate(
                inputType = InputAttributes.Type.TEXT,
                inputVariation = InputAttributes.Variation.NORMAL,
                keyVariation = KeyVariation.NORMAL,
                flagNoPersonalizedLearning = true,
                incognitoMode = IncognitoMode.FORCE_OFF,
                isUserIncognitoToggled = false,
            ),
            PersonalizationPrivacyGate.evaluate(
                inputType = InputAttributes.Type.TEXT,
                inputVariation = InputAttributes.Variation.NORMAL,
                keyVariation = KeyVariation.NORMAL,
                flagNoPersonalizedLearning = false,
                incognitoMode = IncognitoMode.DYNAMIC_ON_OFF,
                isUserIncognitoToggled = false,
                hintText = "Enter OTP code",
            ),
            PersonalizationPrivacyGate.evaluate(
                inputType = InputAttributes.Type.NUMBER,
                inputVariation = InputAttributes.Variation.NORMAL,
                keyVariation = KeyVariation.NORMAL,
                flagNoPersonalizedLearning = false,
                incognitoMode = IncognitoMode.DYNAMIC_ON_OFF,
                isUserIncognitoToggled = false,
            ),
        )
        for (decision in blockedGates) {
            assertFalse(
                SmartPhraseSuggestions.canSuggest(
                    decision = decision,
                    isPasswordField = false,
                    isNonTextField = false,
                ),
            )
        }
    }

    @Test
    fun `previewLabel collapses whitespace and never splits surrogate pairs or Devanagari clusters`() {
        assertEquals("Line 1 दोस्रो लाइन 🙏🏽 Line 3", SmartPhraseSuggestions.previewLabel(multilineText))
        assertEquals(sickText, SmartPhraseSuggestions.previewLabel(sickText))

        // Devanagari conjunct with matra: सञ्चो = स + (ञ + ् + च + ो).
        assertEquals("स\u2026", SmartPhraseSuggestions.previewLabel("सञ्चो", maxChars = 4))
        // Devanagari syllable with matra: नेपालको = ने + पा + ल + को.
        assertEquals("ने\u2026", SmartPhraseSuggestions.previewLabel("नेपालको", maxChars = 4))
        // Eyelash-ra cluster: गर्‍यो = ग + (र + ् + ZWJ + य + ो).
        assertEquals("ग\u2026", SmartPhraseSuggestions.previewLabel("गर्\u200Dयो है", maxChars = 5))
        // Single cluster longer than maxChars stays intact rather than splitting or returning empty.
        assertEquals("ञ्चो", SmartPhraseSuggestions.previewLabel("ञ्चो", maxChars = 3))
        assertEquals("ञ्चो\u2026", SmartPhraseSuggestions.previewLabel("ञ्चोabc", maxChars = 3))

        // Emoji surrogate pair + skin-tone modifier (🙏🏽 is 4 UTF-16 code units).
        val emojiCut = SmartPhraseSuggestions.previewLabel("Hello 🙏🏽 world", maxChars = 9)
        assertEquals("Hello\u2026", emojiCut)
        assertFalse(emojiCut.any { it.isHighSurrogate() || it.isLowSurrogate() })

        val emojiFit = SmartPhraseSuggestions.previewLabel("Hello 🙏🏽 world", maxChars = 11)
        assertEquals("Hello 🙏🏽\u2026", emojiFit)

        // Regional indicator flag pair (🇳🇵 is 4 UTF-16 code units).
        assertEquals("नेपाल\u2026", SmartPhraseSuggestions.previewLabel("नेपाल 🇳🇵 जिन्दाबाद", maxChars = 10))
        assertEquals("नेपाल 🇳🇵\u2026", SmartPhraseSuggestions.previewLabel("नेपाल 🇳🇵 जिन्दाबाद", maxChars = 11))

        // ZWJ emoji sequence stays whole.
        val zwjCut = SmartPhraseSuggestions.previewLabel("Hi 👩🏽\u200D💻 now", maxChars = 6)
        assertEquals("Hi\u2026", zwjCut)
    }

    @Test
    fun `resolveCommitTarget validates current editor text and rejects stale rows`() {
        val rich = cursorContent("at /home", composing = "home")
        assertEquals(
            SmartPhraseCommitTarget.RichEditor(deleteLength = 5),
            SmartPhraseSuggestions.resolveCommitTarget(
                content = rich,
                isRawInputEditor = false,
                isShadowFallbackActive = false,
                shadowToken = "",
                typed = "/home",
                text = "Kathmandu",
            ),
        )

        // Stale row after user backspaced or typed another character.
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = cursorContent("at /hom", composing = "hom"),
                isRawInputEditor = false,
                isShadowFallbackActive = false,
                shadowToken = "",
                typed = "/home",
                text = "Kathmandu",
            ),
        )
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = cursorContent("at /homex", composing = "homex"),
                isRawInputEditor = false,
                isShadowFallbackActive = false,
                shadowToken = "",
                typed = "/home",
                text = "Kathmandu",
            ),
        )
        // Stale row after cursor moved inside a word.
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = cursorContent("ias", after = "m", composing = "ias"),
                isRawInputEditor = false,
                isShadowFallbackActive = false,
                shadowToken = "",
                typed = "ias",
                text = sickText,
            ),
        )
        // Selection mode must not delete before cursor.
        val selected = EditorContent(
            text = "ias",
            offset = 0,
            localSelection = EditorRange(0, 3),
            localComposing = EditorRange.Unspecified,
            localCurrentWord = EditorRange.Unspecified,
        )
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = selected,
                isRawInputEditor = false,
                isShadowFallbackActive = false,
                shadowToken = "",
                typed = "ias",
                text = sickText,
            ),
        )

        // Shadow buffer on raw or selection-less editor.
        assertEquals(
            SmartPhraseCommitTarget.ShadowBuffer(deleteLength = 3),
            SmartPhraseSuggestions.resolveCommitTarget(
                content = EditorContent.Unspecified,
                isRawInputEditor = true,
                isShadowFallbackActive = true,
                shadowToken = "ias",
                typed = "ias",
                text = sickText,
            ),
        )
        // Stale shadow buffer rejects mismatch.
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = EditorContent.Unspecified,
                isRawInputEditor = true,
                isShadowFallbackActive = true,
                shadowToken = "ia",
                typed = "ias",
                text = sickText,
            ),
        )
        // Raw editor without shadow fallback rejects.
        assertEquals(
            SmartPhraseCommitTarget.Rejected,
            SmartPhraseSuggestions.resolveCommitTarget(
                content = EditorContent.Unspecified,
                isRawInputEditor = true,
                isShadowFallbackActive = false,
                shadowToken = "ias",
                typed = "ias",
                text = sickText,
            ),
        )
    }

    @Test
    fun `undo tracker handles stage, confirm, timeout, undo, and next-key dismissal safely`() {
        val tracker = SmartPhraseUndoTracker()
        assertNull(tracker.pendingPhrase)

        // Normal delete -> Undo flow.
        val t1 = tracker.stage(sickPhrase)
        assertEquals(sickPhrase, tracker.pendingPhrase)
        assertTrue(tracker.confirm(t1, sickPhrase))
        assertEquals(sickPhrase, tracker.takeForUndo())
        assertNull(tracker.pendingPhrase)
        assertFalse(tracker.expire(t1))

        // Delete -> timeout expiry.
        val t2 = tracker.stage(homePhrase)
        assertTrue(tracker.confirm(t2, homePhrase))
        assertTrue(tracker.expire(t2))
        assertNull(tracker.pendingPhrase)

        // Next key press dismisses before slow disk delete confirms: late confirm must not revive Undo.
        val t3 = tracker.stage(sickPhrase)
        assertTrue(tracker.dismiss())
        assertNull(tracker.pendingPhrase)
        assertFalse(tracker.confirm(t3, sickPhrase))
        assertNull(tracker.pendingPhrase)
        assertFalse(tracker.dismiss())
    }

    @Test
    fun `menu label layout adapts to narrow portrait and wide widths`() {
        assertFalse(SmartPhraseSuggestions.shouldUseFullMenuLabels(196))
        assertFalse(SmartPhraseSuggestions.shouldUseFullMenuLabels(288))
        assertTrue(SmartPhraseSuggestions.shouldUseFullMenuLabels(340))
        assertTrue(SmartPhraseSuggestions.shouldUseFullMenuLabels(480))
    }
}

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

import androidx.compose.ui.unit.LayoutDirection
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.editor.ImeOptions
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.keyboard.IncognitoMode
import dev.patrickgold.florisboard.ime.keyboard.KeyboardState
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyDecision
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import dev.patrickgold.florisboard.ime.nlp.latin.LatinLanguageProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliDevanagariProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.M3E_FUNCTION_KEY_CODES
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SmartPhrasePartBTest {

    // ---- ImeUiMode bit-packing & key data ----

    @Test
    fun `ImeUiMode SMART_PHRASE value 7 packs into KeyboardState without colliding with adjacent flags`() {
        assertEquals(7, ImeUiMode.SMART_PHRASE.value)
        assertEquals(ImeUiMode.SMART_PHRASE, ImeUiMode.fromInt(7))
        assertEquals(
            TextKeyData.IME_UI_MODE_SMART_PHRASE,
            TextKeyData.getCodeInfoAsTextKeyData(KeyCode.IME_UI_MODE_SMART_PHRASE),
        )
        assertTrue(KeyCode.IME_UI_MODE_SMART_PHRASE in M3E_FUNCTION_KEY_CODES)

        val state = KeyboardState.new()
        state.isKanaSmall = true
        state.layoutDirection = LayoutDirection.Ltr
        state.imeUiMode = ImeUiMode.SMART_PHRASE
        assertEquals(ImeUiMode.SMART_PHRASE, state.imeUiMode)
        assertEquals(LayoutDirection.Ltr, state.layoutDirection)
        assertTrue(state.isKanaSmall)

        state.layoutDirection = LayoutDirection.Rtl
        assertEquals(ImeUiMode.SMART_PHRASE, state.imeUiMode)
        assertEquals(LayoutDirection.Rtl, state.layoutDirection)

        state.imeUiMode = ImeUiMode.TEXT
        assertEquals(ImeUiMode.TEXT, state.imeUiMode)
        assertEquals(LayoutDirection.Rtl, state.layoutDirection)
        assertTrue(state.isKanaSmall)
    }

    // ---- Editor session lifecycle (in-memory handoff, rotation, process death) ----

    @Test
    fun `editor session keeps draft over rotation and finishes cleanly after process death`() {
        val manager = SmartPhraseEditorSessionManager()
        val initialText = "  Line one\nLine two 🙏  "
        manager.stagePending(SmartPhraseEditRequest.New(initialText))

        val attached = assertIs<SmartPhraseAttachResult.Ready>(manager.attach(null) { null }).state
        assertEquals(initialText, attached.draft.text)

        val edited = attached.draft.copy(nepaliShortcut = "मसछ", romanShortcut = "ias")
        manager.updateDraft(attached.sessionId, edited, SmartPhraseError.NoShortcut)

        // Screen rotation: activity recreates with the saved numeric sessionId in the same process.
        val rotated = assertIs<SmartPhraseAttachResult.Ready>(manager.attach(attached.sessionId) { null }).state
        assertEquals(edited, rotated.draft)
        assertEquals(SmartPhraseError.NoShortcut, rotated.error)

        // Process death: fresh in-memory session manager has no record for the old sessionId.
        val afterProcessDeath = SmartPhraseEditorSessionManager()
        assertIs<SmartPhraseAttachResult.MissingSession>(afterProcessDeath.attach(attached.sessionId) { null })
        assertIs<SmartPhraseAttachResult.MissingSession>(afterProcessDeath.attach(null) { null })

        // Normal close removes the draft from memory.
        manager.close(attached.sessionId)
        assertIs<SmartPhraseAttachResult.MissingSession>(manager.attach(attached.sessionId) { null })
    }

    @Test
    fun `editor session loads existing phrase for Edit, reports missing phrase, and handles onNewIntent`() {
        val phrase = SmartPhrase(id = 42L, text = "मलाई आज सञ्चो छैन ।", nepaliShortcut = "मसछ", romanShortcut = "ias")
        val manager = SmartPhraseEditorSessionManager()

        manager.stagePending(SmartPhraseEditRequest.Edit(999L))
        assertIs<SmartPhraseAttachResult.PhraseNotFound>(manager.attach(null) { id -> phrase.takeIf { it.id == id } })

        manager.stagePending(SmartPhraseEditRequest.Edit(42L))
        val first = assertIs<SmartPhraseAttachResult.Ready>(
            manager.attach(null) { id -> phrase.takeIf { it.id == id } },
        ).state
        assertEquals(phrase.text, first.draft.text)
        assertEquals("मसछ", first.draft.nepaliShortcut)
        assertEquals("ias", first.draft.romanShortcut)

        // New request arriving via onNewIntent replaces the previous session cleanly.
        manager.stagePending(SmartPhraseEditRequest.New("Fresh"))
        val replaced = assertIs<SmartPhraseAttachResult.Ready>(
            manager.replaceFromPending(first.sessionId) { null },
        ).state
        assertEquals("Fresh", replaced.draft.text)
        assertIs<SmartPhraseAttachResult.MissingSession>(manager.attach(first.sessionId) { null })
    }

    // ---- Editor field specs: no personalized learning & literal Latin Roman field ----

    @Test
    fun `every editor field disables personalized learning`() {
        val allImeOptions = listOf(
            SmartPhraseEditorFieldSpecs.PHRASE_IME_OPTIONS,
            SmartPhraseEditorFieldSpecs.NEPALI_SHORTCUT_IME_OPTIONS,
            SmartPhraseEditorFieldSpecs.ROMAN_SHORTCUT_IME_OPTIONS,
        )
        for (raw in allImeOptions) {
            val wrapped = ImeOptions.wrap(raw)
            assertTrue(wrapped.flagNoPersonalizedLearning, "Expected IME_FLAG_NO_PERSONALIZED_LEARNING")
            val decision = PersonalizationPrivacyGate.evaluate(
                inputType = InputAttributes.Type.TEXT,
                inputVariation = InputAttributes.Variation.NORMAL,
                keyVariation = KeyVariation.NORMAL,
                flagNoPersonalizedLearning = wrapped.flagNoPersonalizedLearning,
                incognitoMode = IncognitoMode.FORCE_OFF,
                isUserIncognitoToggled = false,
            )
            assertFalse(decision.canLearn, "Editor field must never learn typed text")
        }

        val phraseAttrs = InputAttributes.wrap(SmartPhraseEditorFieldSpecs.PHRASE_INPUT_TYPE)
        assertTrue(phraseAttrs.flagTextMultiLine)
        assertTrue(
            AksharInputPolicy.shouldTrackComposingWord(
                isRichInputEditor = true,
                flagTextNoSuggestions = phraseAttrs.flagTextNoSuggestions,
                inputType = phraseAttrs.type,
                keyVariation = KeyVariation.NORMAL,
                inputVariation = phraseAttrs.variation,
                suggestionProviderId = NepaliRomanizedProvider.ProviderId,
            ),
        )
    }

    @Test
    fun `Roman shortcut field disables composing, auto-commit, transliteration, and learning on every layout`() {
        val attrs = InputAttributes.wrap(SmartPhraseEditorFieldSpecs.ROMAN_SHORTCUT_INPUT_TYPE)
        val imeOpts = ImeOptions.wrap(SmartPhraseEditorFieldSpecs.ROMAN_SHORTCUT_IME_OPTIONS)
        assertEquals(InputAttributes.Type.TEXT, attrs.type)
        assertEquals(InputAttributes.Variation.VISIBLE_PASSWORD, attrs.variation)
        assertTrue(attrs.flagTextNoSuggestions)
        assertTrue(imeOpts.flagNoPersonalizedLearning)
        assertTrue(imeOpts.flagForceAscii)
        assertEquals(ImeOptions.Action.DONE, imeOpts.action)

        val keyVariation = KeyVariation.PASSWORD
        assertTrue(AksharInputPolicy.isPasswordField(keyVariation, attrs.variation))
        assertFalse(AksharInputPolicy.isAutoCommitAllowedForField(keyVariation, attrs.variation, attrs.type))
        assertFalse(
            AksharInputPolicy.shouldAutoCommitBeforeChar(".", "ias", keyVariation, attrs.variation, attrs.type),
        )

        val providers = listOf(
            NepaliRomanizedProvider.ProviderId,
            NepaliDevanagariProvider.ProviderId,
            LatinLanguageProvider.ProviderId,
        )
        for (providerId in providers) {
            assertFalse(
                AksharInputPolicy.shouldTrackComposingWord(
                    isRichInputEditor = true,
                    flagTextNoSuggestions = attrs.flagTextNoSuggestions,
                    inputType = attrs.type,
                    keyVariation = keyVariation,
                    inputVariation = attrs.variation,
                    suggestionProviderId = providerId,
                ),
                "Provider $providerId must not track composing words in the Roman shortcut field",
            )
            assertFalse(
                AksharInputPolicy.shouldUseShadowComposingFallback(
                    isRichInputEditor = false,
                    hasValidSelection = false,
                    inputType = attrs.type,
                    keyVariation = keyVariation,
                    inputVariation = attrs.variation,
                    suggestionProviderId = providerId,
                ),
            )
        }
        assertEquals(
            PersonalizationPrivacyDecision.BLOCK_ALL,
            PersonalizationPrivacyGate.evaluate(
                inputType = attrs.type,
                inputVariation = attrs.variation,
                keyVariation = keyVariation,
                flagNoPersonalizedLearning = imeOpts.flagNoPersonalizedLearning,
                incognitoMode = IncognitoMode.FORCE_OFF,
                isUserIncognitoToggled = false,
            ),
        )
    }

    // ---- Search (including Roman -> Nepali transliteration), previews, and error mapping ----

    @Test
    fun `search finds Nepali phrases from Roman queries via transliteration while keeping direct matches first`() {
        val transliterator = RomanizedNepaliTransliterator(
            lexicon = NepaliCoreLexicon.default(),
            englishEngine = EnglishWordEngine.builtIn(),
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val sick = SmartPhrase(1L, "मलाई आज सञ्चो छैन ।", nepaliShortcut = "मसछ", romanShortcut = "ias")
        val greet = SmartPhrase(2L, "नमस्ते, कस्तो छ?", nepaliShortcut = "नम", romanShortcut = "nm")
        val directShortcut = SmartPhrase(3L, "Namaste office reply", romanShortcut = "namaste")
        val index = SmartPhraseIndex(listOf(sick, greet, directShortcut))

        val transliterate: (String) -> List<String> = { q ->
            SmartPhrasePanelModel.transliterateQuery(q, transliterator)
        }

        // Roman query "namaste" finds the direct Roman shortcut first, then the Devanagari phrase "नमस्ते..."
        assertEquals(listOf(directShortcut, greet), SmartPhrasePanelModel.search(index, "namaste", transliterate))

        // Roman query "malai" has no Latin match in phrases, so transliteration finds "मलाई आज सञ्चो छैन ।".
        assertEquals(listOf(sick), SmartPhrasePanelModel.search(index, "malai", transliterate))

        // Devanagari direct query still works without transliteration.
        assertEquals(listOf(sick), SmartPhrasePanelModel.search(index, "मसछ", transliterate))
        assertEquals(listOf(sick), SmartPhrasePanelModel.search(index, "सञ्चो", transliterate))

        // Blank query returns all phrases in order.
        assertEquals(index.phrases, SmartPhrasePanelModel.search(index, "  ", transliterate))
    }

    @Test
    fun `previews collapse whitespace and never split emoji surrogates or Devanagari clusters`() {
        assertEquals("a b c", SmartPhrasePanelModel.singleLinePreview("  a\n\n  b\tc  ", maxChars = 20))
        assertEquals("", SmartPhrasePanelModel.singleLinePreview("abc", maxChars = 0))

        // Surrogate pair (emoji) must not be cut in half.
        val emoji = "\uD83D\uDE4F"
        assertEquals("ab\u2026", SmartPhrasePanelModel.singleLinePreview("ab$emoji$emoji", maxChars = 3))

        // Devanagari consonant + matra + conjunct must not leave a trailing halant or stray matra.
        val nepali = "नमस्ते साथी" // न म स ् त े  स ा थ ी
        val cutAtMatra = SmartPhrasePanelModel.singleLinePreview(nepali, maxChars = 5)
        assertFalse(cutAtMatra.dropLast(1).endsWith('\u094D'), "Must not end on halant: $cutAtMatra")
        assertTrue(cutAtMatra.endsWith('\u2026'))

        assertEquals("Line 1\nLine 2", SmartPhrasePanelModel.listRowPreview("\n\nLine 1\r\n\r\nLine 2\n"))
    }

    @Test
    fun `every SmartPhraseError maps to the right form target and clears on relevant edits`() {
        val owner = SmartPhrase(1L, "Hello", romanShortcut = "hi")
        assertEquals(SmartPhraseErrorTarget.TEXT, SmartPhrasePanelModel.errorTarget(SmartPhraseError.EmptyText))
        assertEquals(SmartPhraseErrorTarget.TEXT, SmartPhrasePanelModel.errorTarget(SmartPhraseError.TextTooLong))
        assertEquals(SmartPhraseErrorTarget.SHORTCUTS, SmartPhrasePanelModel.errorTarget(SmartPhraseError.NoShortcut))
        assertEquals(
            SmartPhraseErrorTarget.NEPALI_SHORTCUT,
            SmartPhrasePanelModel.errorTarget(SmartPhraseError.ShortcutHasSpace(SmartPhraseField.NEPALI_SHORTCUT)),
        )
        assertEquals(
            SmartPhraseErrorTarget.ROMAN_SHORTCUT,
            SmartPhrasePanelModel.errorTarget(SmartPhraseError.ShortcutTooLong(SmartPhraseField.ROMAN_SHORTCUT)),
        )
        assertEquals(
            SmartPhraseErrorTarget.ROMAN_SHORTCUT,
            SmartPhrasePanelModel.errorTarget(SmartPhraseError.ShortcutTaken(SmartPhraseField.ROMAN_SHORTCUT, owner)),
        )
        assertEquals(SmartPhraseErrorTarget.FORM, SmartPhrasePanelModel.errorTarget(SmartPhraseError.TooManyPhrases))
        assertEquals(SmartPhraseErrorTarget.FORM, SmartPhrasePanelModel.errorTarget(SmartPhraseError.NotSaved))
        assertEquals(SmartPhraseErrorTarget.FORM, SmartPhrasePanelModel.errorTarget(SmartPhraseError.NotFound))

        assertTrue(SmartPhrasePanelModel.shouldClearErrorOnEdit(SmartPhraseError.EmptyText, SmartPhraseField.TEXT))
        assertFalse(
            SmartPhrasePanelModel.shouldClearErrorOnEdit(SmartPhraseError.EmptyText, SmartPhraseField.ROMAN_SHORTCUT),
        )
        assertTrue(
            SmartPhrasePanelModel.shouldClearErrorOnEdit(SmartPhraseError.NoShortcut, SmartPhraseField.NEPALI_SHORTCUT),
        )
        assertTrue(
            SmartPhrasePanelModel.shouldClearErrorOnEdit(SmartPhraseError.NoShortcut, SmartPhraseField.ROMAN_SHORTCUT),
        )
        assertFalse(SmartPhrasePanelModel.shouldClearErrorOnEdit(SmartPhraseError.NoShortcut, SmartPhraseField.TEXT))
    }

    // ---- Bilingual string resources & manifest guards ----

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull { File(it, "src/main/res/values/strings.xml").isFile }
            ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name").orEmpty()
            if (name.isNotBlank()) map[name] = el.textContent.orEmpty()
        }
        return map
    }

    @Test
    fun `all Smart Phrase strings match between English and Nepali with exact labels and no em dashes`() {
        val appDir = resolveAppDir()
        val en = parseStrings(File(appDir, "src/main/res/values/strings.xml"))
        val ne = parseStrings(File(appDir, "src/main/res/values-ne/strings.xml"))

        val enKeys = en.keys.filter { it.startsWith("akshar__smart_phrase__") }.toSet()
        val neKeys = ne.keys.filter { it.startsWith("akshar__smart_phrase__") }.toSet()
        assertTrue(enKeys.isNotEmpty())
        assertEquals(enKeys, neKeys, "EN and NE must declare the exact same akshar__smart_phrase__ string keys")

        assertEquals("Smart Phrase", en["akshar__smart_phrase__title"])
        assertEquals("स्मार्ट वाक्यांश", ne["akshar__smart_phrase__title"])
        assertEquals("Add Smart Phrase", en["akshar__smart_phrase__add_title"])
        assertEquals("स्मार्ट वाक्यांश थप्नुहोस्", ne["akshar__smart_phrase__add_title"])

        val placeholderRegex = Regex("\\{[a-z_]+\\}")
        for (key in enKeys) {
            val enVal = assertNotNull(en[key], key)
            val neVal = assertNotNull(ne[key], key)
            assertTrue(enVal.isNotBlank(), "Blank EN string $key")
            assertTrue(neVal.isNotBlank(), "Blank NE string $key")
            assertFalse(enVal.contains('\u2014'), "Em dash in EN $key")
            assertFalse(neVal.contains('\u2014'), "Em dash in NE $key")
            val enPlaceholders = placeholderRegex.findAll(enVal).map { it.value }.toSet()
            val nePlaceholders = placeholderRegex.findAll(neVal).map { it.value }.toSet()
            assertEquals(enPlaceholders, nePlaceholders, "Mismatched placeholders in $key")
        }
    }

    @Test
    fun `manifest declares SmartPhraseEditorActivity as non-exported, excluded from recents, with own affinity`() {
        val appDir = resolveAppDir()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(appDir, "src/main/AndroidManifest.xml"))
        val activities = doc.getElementsByTagName("activity")
        var editorActivity: Element? = null
        for (i in 0 until activities.length) {
            val el = activities.item(i) as? Element ?: continue
            if (el.getAttribute("android:name").endsWith("SmartPhraseEditorActivity")) {
                editorActivity = el
                break
            }
        }
        val activity = assertNotNull(editorActivity, "SmartPhraseEditorActivity missing from AndroidManifest.xml")
        assertEquals("false", activity.getAttribute("android:exported"))
        assertEquals("true", activity.getAttribute("android:excludeFromRecents"))
        assertEquals("\${applicationId}.smartphrase", activity.getAttribute("android:taskAffinity"))
        assertEquals("@style/SmartPhraseEditorTheme", activity.getAttribute("android:theme"))
        assertEquals("adjustResize|stateVisible", activity.getAttribute("android:windowSoftInputMode"))
    }
}

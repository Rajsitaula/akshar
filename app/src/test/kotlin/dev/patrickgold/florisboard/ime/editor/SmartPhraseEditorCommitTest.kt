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
package dev.patrickgold.florisboard.ime.editor

import android.app.Application
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.core.SubtypeNlpProviderMap
import dev.patrickgold.florisboard.ime.nlp.BreakIteratorGroup
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.RomanizedWordBoundary
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseCommitTarget
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestions
import dev.patrickgold.florisboard.ime.text.composing.Appender
import dev.patrickgold.florisboard.ime.text.composing.Composer
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies verbatim Smart Phrase replacement and insertion through the real [AbstractEditorInstance]
 * across editors that report, hide, or ignore composing spans and under delayed selection updates.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SmartPhraseEditorCommitTest {
    private class TestEditor(
        val editor: SimulatedEditor,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        private val deliverAtOnce: Boolean = true,
    ) : AbstractEditorInstance(Host(editor.connection)) {
        private class Host(private val connection: InputConnection) : EditorHost {
            override val activeSubtype = Subtype.DEFAULT.copy(
                nlpProviders = SubtypeNlpProviderMap(suggestion = NepaliRomanizedProvider.ProviderId),
            )

            override fun currentInputConnection() = connection
            override fun reevaluateInputShiftState() = Unit
            override fun determineLocalComposing(
                textBeforeSelection: CharSequence,
                breakIterators: BreakIteratorGroup,
                localLastCommitPosition: Int,
            ) = RomanizedWordBoundary.composingRange(textBeforeSelection, localLastCommitPosition)
        }

        init {
            val info = EditorInfo().also {
                it.inputType = inputType
                it.initialSelStart = 0
                it.initialSelEnd = 0
            }
            handleStartInput(FlorisEditorInfo.wrap(info))
            deliver()
        }

        override fun determineComposingEnabled() = true
        override fun determineComposer(composerName: ExtensionComponentName): Composer = Appender
        override fun shouldDetermineComposingRegion(editorInfo: FlorisEditorInfo) = true

        fun deliver() {
            while (true) {
                val update = editor.updates.removeFirstOrNull() ?: return
                handleSelectionUpdate(update.old, update.new, update.composing)
            }
        }

        fun type(text: String) {
            for (ch in text) {
                commitChar(ch.toString())
                if (deliverAtOnce) deliver()
            }
        }

        fun commitPhrase(typed: String, text: String): Boolean {
            val target = SmartPhraseSuggestions.resolveCommitTarget(
                content = activeContent,
                isRawInputEditor = activeInfo.isRawInputEditor,
                isShadowFallbackActive = false,
                shadowToken = "",
                typed = typed,
                text = text,
            )
            if (target !is SmartPhraseCommitTarget.RichEditor) return false
            return replaceTextBeforeCursor(
                charsToDelete = target.deleteLength,
                replacement = text,
                markCommitted = true,
            ).also { if (deliverAtOnce) deliver() }
        }

        fun insertPhrase(text: String): Boolean =
            commitTextInternal(text, markCommitted = true).also { if (deliverAtOnce) deliver() }
    }

    private fun allEditors(): List<Pair<String, () -> TestEditor>> = buildList {
        for (spans in SpanBehaviour.entries) {
            for (batches in listOf(true, false)) {
                add("$spans batches=$batches" to { TestEditor(SimulatedEditor(spans, batches)) })
            }
        }
        add("no suggestions flag" to {
            val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            TestEditor(SimulatedEditor(), inputType = type)
        })
    }

    @Test
    fun `replaces exact shortcut with saved text verbatim and leaves no composing span on tail`() {
        val phrase = "मलाई आज सञ्चो छैन ।\nSee you tomorrow"
        for ((name, create) in allEditors()) {
            val ed = create()
            ed.type("Hello ias")
            assertTrue(name, ed.commitPhrase("ias", phrase))
            assertEquals(name, "Hello $phrase", ed.editor.text.toString())
            // Tail must stay finalized so pressing Space does not transliterate "tomorrow".
            assertEquals(name, "", ed.activeContent.composingText)
        }
    }

    @Test
    fun `replaces sign shortcut and bracketed shortcut cleanly`() {
        for ((name, create) in allEditors()) {
            val ed = create()
            ed.type("at /home")
            assertTrue(name, ed.commitPhrase("/home", "Kathmandu"))
            assertEquals(name, "at Kathmandu", ed.editor.text.toString())
            assertEquals(name, "", ed.activeContent.composingText)

            val bracket = create()
            bracket.type("(ias")
            assertTrue(name, bracket.commitPhrase("ias", "नमस्ते"))
            assertEquals(name, "(नमस्ते", bracket.editor.text.toString())
        }
    }

    @Test
    fun `stale row never deletes unrelated text and returns false`() {
        val ed = TestEditor(SimulatedEditor(), deliverAtOnce = false)
        ed.type("ias")
        ed.commitChar("x")
        assertFalse(ed.commitPhrase("ias", "मलाई आज सञ्चो छैन ।"))
        ed.deliver()
        assertEquals("iasx", ed.editor.text.toString())
    }

    @Test
    fun `insertPhrase writes exact text without reopening composing region`() {
        val text = "  Line 1\nLine 2 🙏🏽"
        for ((name, create) in allEditors()) {
            val ed = create()
            ed.type("Prefix ")
            assertTrue(name, ed.insertPhrase(text))
            assertEquals(name, "Prefix $text", ed.editor.text.toString())
            assertEquals(name, "", ed.activeContent.composingText)
        }
    }
}

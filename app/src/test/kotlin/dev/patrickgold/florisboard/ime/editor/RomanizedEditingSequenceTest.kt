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
import dev.patrickgold.florisboard.ime.nlp.RevertedWordGuard
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.RomanizedWordBoundary
import dev.patrickgold.florisboard.ime.text.composing.Appender
import dev.patrickgold.florisboard.ime.text.composing.Composer
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Types, commits, deletes and retypes words through the real [AbstractEditorInstance] in simulated
 * editors, and requires that Space converts the word at the cursor exactly as if it had been typed
 * in one go. The engine and the dictionary are the real ones; the words are drawn from the
 * dictionary, none is chosen by hand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RomanizedEditingSequenceTest {

    /** The keys of the keyboard, on top of the real editing code. */
    private class Keyboard(
        val editor: SimulatedEditor,
        private val host: Host = Host(editor.connection),
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        private val deliverAtOnce: Boolean = true,
    ) : AbstractEditorInstance(host) {
        class Host(private val connection: InputConnection) : EditorHost {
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

        private class Commit(val raw: String, val committed: String, val end: Int)

        val overlay = UserLexiconOverlay()
        private val guard = RevertedWordGuard<Commit>()
        private var lastCommit: Commit? = null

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

        fun deliver(count: Int = Int.MAX_VALUE) {
            var left = count
            while (left-- > 0) {
                val update = editor.updates.removeFirstOrNull() ?: return
                handleSelectionUpdate(update.old, update.new, update.composing)
            }
        }

        private fun afterKey() {
            if (deliverAtOnce) deliver()
        }

        fun type(letters: String) = letters.forEach {
            guard.onTextEdited()
            lastCommit = null
            commitChar(it.toString())
            afterKey()
        }

        fun space() {
            val content = activeContent
            val raw = content.composingText
            val candidate = if (guard.isKept(raw, content.composing.start)) {
                guard.takeRejection()?.let { overlay.recordRejection(it.raw, it.committed, isPrivateSession = false) }
                null
            } else {
                convert(raw, content.textBeforeSelection, overlay)
            }
            guard.onTextEdited()
            lastCommit = null
            if (candidate != null) assertTrue(finalizeComposingText(candidate))
            commitText(" ")
            if (candidate != null) lastCommit = Commit(raw, "$candidate ", activeContent.selection.end)
            afterKey()
        }

        fun pickAsTyped() {
            finalizeComposingText(activeContent.composingText)
            afterKey()
        }

        fun backspace(times: Int = 1) = repeat(times) {
            val commit = lastCommit
            lastCommit = null
            if (commit != null && activeContent.textBeforeSelection.endsWith(commit.committed)) {
                replaceTextBeforeCursor(commit.committed.length, commit.raw)
                guard.onReverted(commit.raw, activeContent.selection.end - commit.raw.length, commit)
            } else {
                guard.onTextEdited()
                if (activeContent.selection.isSelectionMode) {
                    commitText("")
                } else {
                    deleteAroundCursor(OperationUnit.CHARACTERS, OperationScope.BEFORE_CURSOR, n = 1)
                }
            }
            afterKey()
        }

        fun moveTo(position: Int) {
            lastCommit = null
            setSelection(EditorRange.cursor(position))
            afterKey()
        }

        fun tapAt(position: Int) {
            lastCommit = null
            editor.tapAt(position)
            afterKey()
        }

        val composing get() = activeContent.composingText
    }

    private companion object {
        private val assets = listOf(File("src/main/assets/ime/dict"), File("app/src/main/assets/ime/dict"))
            .first { it.isDirectory }

        private val engine by lazy {
            RomanizedNepaliTransliterator(
                lexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
                    bytes = File(assets, "ne_NP/akshar_ne_v1.akd").readBytes(),
                    base = NepaliCoreLexicon.default(),
                    verifyChecksum = true,
                ),
                englishEngine = EnglishWordEngine.fromTsv(File(assets, "en_US/akshar_en_v1.tsv").readText()),
                enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
            )
        }

        private val memory = HashMap<Triple<String, String?, String?>, String?>()

        /** What the fast rule engine commits for [raw], or `null` for a word that stays Latin. */
        fun convert(raw: String, textBefore: String, overlay: UserLexiconOverlay? = null): String? {
            if (raw.isBlank()) return null
            val (previous, beforePrevious) = RomanizedWordBoundary.previousTwoWords(textBefore, raw)
            fun compute(used: UserLexiconOverlay?) = engine.transliterate(
                romanizedWord = raw,
                previousNepaliWord = previous,
                maxCandidates = 4,
                overlay = used,
                previousPreviousNepaliWord = beforePrevious,
            ).firstOrNull { it.isAutoCommit }?.text
            if (overlay != null && overlay.snapshot.rejectionList.isNotEmpty()) return compute(overlay)
            return memory.getOrPut(Triple(raw, previous, beforePrevious)) { compute(null) }
        }

        /** Romanized dictionary words, evenly spread over the whole list, that Space converts. */
        val words: List<String> by lazy {
            val all = File(assets, "ne_NP/akshar_ne_v1.tsv").readLines()
            all.indices.step((all.size / 400).coerceAtLeast(1)).asSequence()
                .map { RomanizedNepaliTransliterator.romanizeDevanagari(all[it].substringBefore('\t')) }
                .filter { word -> word.length in 3..14 && word.all { it in 'a'..'z' } }
                .distinct()
                .filter { convert(it, it) != null }
                .take(200)
                .toList()
        }

        val editors: List<Pair<String, () -> Keyboard>> = buildList {
            for (spans in SpanBehaviour.entries) {
                for (batches in listOf(true, false)) {
                    add("$spans batches=$batches" to { Keyboard(SimulatedEditor(spans, batches)) })
                }
            }
            add("no suggestions flag" to {
                val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                Keyboard(SimulatedEditor(), inputType = type)
            })
        }
    }

    /** Runs [steps] for every word in every editor and lists all sequences with a wrong text. */
    private fun forAllWords(sample: List<String> = words, steps: Keyboard.(word: String) -> String) {
        assertTrue("only ${sample.size} words", sample.size >= 30)
        val failures = ArrayList<String>()
        for ((name, start) in editors) {
            for (word in sample) {
                val keyboard = start()
                val expected = keyboard.steps(word)
                val actual = keyboard.editor.text.toString()
                if (actual != expected) failures += "$name, $word: expected '$expected' but was '$actual'"
            }
        }
        val total = sample.size * editors.size
        assertEquals("${failures.size} of $total: ${failures.take(8)}", 0, failures.size)
    }

    private fun converted(word: String, before: String = "") = before + convert(word, before + word) + " "

    @Test
    fun `a word typed in one go is converted`() = forAllWords { word ->
        type(word)
        space()
        converted(word)
    }

    @Test
    fun `a word that is partly deleted after the commit and retyped is converted`() = forAllWords { word ->
        type(word)
        space()
        for (deleted in 1 until word.length) {
            // The first Backspace brings the typed letters back.
            backspace(1 + deleted)
            type(word.takeLast(deleted))
            assertEquals(word, composing)
            space()
        }
        converted(word)
    }

    @Test
    fun `a word that is deleted completely and retyped is converted`() = forAllWords { word ->
        type(word)
        space()
        backspace(1 + word.length)
        assertEquals("", editor.text.toString())
        type(word)
        space()
        converted(word)
    }

    @Test
    fun `another ending typed after the partial deletion is converted`() = forAllWords { word ->
        val other = words[(words.indexOf(word) + 7) % words.size]
        val kept = word.take(word.length / 2)
        type(word)
        space()
        backspace(1 + word.length - kept.length)
        type(other)
        space()
        convert(kept + other, kept + other)?.let { "$it " } ?: "$kept$other "
    }

    @Test
    fun `a tap inside a long run of equal text moves the cursor there`() {
        for ((name, start) in editors) {
            val keyboard = start()
            repeat(300) { keyboard.type("a") }
            keyboard.tapAt(200)
            assertEquals(name, 200, keyboard.activeContent.selection.start)
        }
    }

    @Test
    fun `letters typed after the rest of a Nepali word are converted`() = forAllWords { word ->
        type(word)
        space()
        // Moving the cursor away and back ends the chance to bring the typed letters back.
        tapAt(0)
        tapAt(editor.text.length)
        backspace(2)
        val rest = editor.text.toString()
        type(word)
        assertEquals(word, composing)
        space()
        converted(word, before = rest)
    }

    @Test
    fun `a word edited after moving the cursor back to it is converted`() = forAllWords { word ->
        type(word.dropLast(1))
        moveTo(1)
        moveTo(word.length - 1)
        type(word.takeLast(1))
        tapAt(0)
        tapAt(word.length)
        assertEquals(word, composing)
        space()
        converted(word)
    }

    @Test
    fun `moving back to a word before the last commit makes it the current word at once`() = forAllWords { word ->
        type(word)
        pickAsTyped()
        commitText(" ")
        type(word)
        space()
        moveTo(word.length)
        assertEquals(word, composing)
        editor.text.toString()
    }

    @Test
    fun `deleting a selected ending leaves the rest as the current word`() = forAllWords { word ->
        type(word)
        pickAsTyped()
        editor.select(word.length - 1, word.length)
        deliver()
        backspace()
        assertEquals(word.dropLast(1), composing)
        type(word.takeLast(1))
        space()
        converted(word)
    }

    @Test
    fun `reverting and committing the letters keeps them and only then records a rejection`() = forAllWords { word ->
        type(word)
        space()
        backspace()
        assertEquals(word, composing)
        assertEquals(0, overlay.snapshot.rejectionList.size)
        space()
        assertEquals(1, overlay.snapshot.rejectionList.size)
        "$word "
    }

    @Test
    fun `editing after a revert records no rejection`() = forAllWords { word ->
        type(word)
        space()
        backspace(2)
        type(word.takeLast(1))
        space()
        assertEquals(0, overlay.snapshot.rejectionList.size)
        converted(word)
    }

    @Test
    fun `a Latin word the user picked stays Latin`() = forAllWords { word ->
        type(word)
        pickAsTyped()
        space()
        backspace()
        space()
        "$word "
    }

    @Test
    fun `selection updates that arrive late or in bursts do not lose the word`() {
        val failures = ArrayList<String>()
        var runs = 0
        for (spans in SpanBehaviour.entries) {
            for (batches in listOf(true, false)) {
                for ((index, word) in words.withIndex()) {
                    for (burst in 1..3) {
                        val keyboard = Keyboard(SimulatedEditor(spans, batches), deliverAtOnce = false)
                        val steps = buildList<Keyboard.() -> Unit> {
                            word.forEach { add { type(it.toString()) } }
                            add { space() }
                            repeat(1 + word.length / 2) { add { backspace() } }
                            word.takeLast(word.length / 2).forEach { add { type(it.toString()) } }
                            add { space() }
                        }
                        steps.forEachIndexed { step, key ->
                            keyboard.key()
                            if ((step + index) % (burst + 1) == 0) keyboard.deliver(burst)
                        }
                        runs++
                        val actual = keyboard.editor.text.toString()
                        if (actual != converted(word)) failures += "$spans $batches $burst $word: '$actual'"
                    }
                }
            }
        }
        assertEquals("${failures.size} of $runs: ${failures.take(8)}", 0, failures.size)
    }

    @Test
    fun `a Latin word is one word again when it is edited after the commit`() = forAllWords { word ->
        type(word)
        pickAsTyped()
        commitText(" ")
        deliver()
        backspace(3)
        type(word.takeLast(2))
        assertEquals(word, composing)
        space()
        converted(word)
    }

    @Test
    fun `editing works at the end of a text longer than the text window`() = forAllWords(words.take(40)) { word ->
        val before = "घर ".repeat(150)
        commitText(before)
        deliver()
        type(word)
        space()
        backspace(3)
        type(word.takeLast(2))
        assertEquals(word, composing)
        space()
        converted(word, before)
    }

    @Test
    fun `many random edits always end in the converted word`() {
        val random = kotlin.random.Random(20261229)
        for ((name, start) in editors) {
            val keyboard = start()
            repeat(150) { round ->
                val before = keyboard.editor.text.toString()
                val word = words[random.nextInt(words.size)]
                keyboard.type(word)
                repeat(random.nextInt(4)) {
                    if (random.nextBoolean()) keyboard.space()
                    val undo = if (keyboard.editor.text.endsWith(" ")) 1 else 0
                    val deleted = random.nextInt(1, word.length + 1)
                    keyboard.backspace(undo + deleted)
                    if (random.nextInt(3) == 0) {
                        keyboard.tapAt(0)
                        keyboard.tapAt(keyboard.editor.text.length)
                    }
                    keyboard.type(word.takeLast(deleted))
                }
                keyboard.space()
                val expected = converted(word, before)
                assertEquals("$name, round $round, $word", expected, keyboard.editor.text.toString())
            }
        }
    }

    @Test
    fun `an editor that ignores spans never keeps the typed letters next to the word`() {
        // Space directly after the last letter, before the editor has reported anything at all.
        for (word in words) {
            val keyboard = Keyboard(SimulatedEditor(SpanBehaviour.IGNORES), deliverAtOnce = false)
            keyboard.type(word)
            keyboard.space()
            assertEquals(converted(word), keyboard.editor.text.toString())
        }
    }

    @Test
    fun `the end of an unreported span is not taken for foreign text`() {
        val queue = ExpectedContentQueue()
        val word = EditorRange(0, 2)
        val content = EditorContent("ab", 0, EditorRange.cursor(2), word, word)
        queue.push(content)
        assertEquals(content, queue.confirm(EditorRange.cursor(2), EditorRange.Unspecified, true, 128))
        queue.push(content)
        assertEquals(content, queue.confirm(EditorRange.cursor(2), word, true, 128))
        queue.push(content)
        assertTrue(queue.editorReportsSpans)
        assertEquals(null, queue.confirm(EditorRange.cursor(2), EditorRange.Unspecified, true, 128))
        queue.reset()
        assertFalse(queue.editorReportsSpans)
    }
}

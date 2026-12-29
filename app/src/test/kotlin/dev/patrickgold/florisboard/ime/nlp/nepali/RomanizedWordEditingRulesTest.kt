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

package dev.patrickgold.florisboard.ime.nlp.nepali

import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.editor.OperationUnit
import dev.patrickgold.florisboard.ime.nlp.RevertedWordGuard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The word at the cursor, the kept word after a revert, and the shadow token of raw editors. */
class RomanizedWordEditingRulesTest {
    private fun composing(text: String, commitPosition: Int = -1): String {
        val range = RomanizedWordBoundary.composingRange(text, commitPosition)
        return if (range.isValid) text.substring(range.start, range.end) else ""
    }

    private fun RomanizedComposingTracker.type(text: String) = text.forEach { onTextCommitted(it.toString()) }

    private fun RomanizedComposingTracker.delete(times: Int) = repeat(times) { onBackspace(OperationUnit.CHARACTERS) }

    @Test
    fun `the word starts after Devanagari and at a commit position it does not start at all`() {
        assertEquals("aste", composing("नमaste"))
        assertEquals("ram", composing("घर ram"))
        assertEquals("", composing("ram "))
        assertEquals("", composing("kalam", commitPosition = 5))
        assertEquals("ram", composing("घर ram", commitPosition = 2))
        assertEquals(EditorRange.Unspecified, RomanizedWordBoundary.composingRange("", 3))
    }

    @Test
    fun `letters added to a committed Latin word belong to it and marks do not`() {
        assertEquals("kalams", composing("kalams", commitPosition = 5))
        assertEquals("kalam", composing("kalam", commitPosition = 2))
        assertEquals(":", composing("kalam:", commitPosition = 5))
    }

    @Test
    fun `the rest of a partly deleted Nepali word is not the previous word`() {
        assertEquals("घर" to "मेरो", RomanizedWordBoundary.previousTwoWords("मेरो घर नमaste", "aste"))
        assertEquals("घर" to "मेरो", RomanizedWordBoundary.previousTwoWords("मेरो घर aste", "aste"))
        assertEquals(null to null, RomanizedWordBoundary.previousTwoWords("नमaste", "aste"))
        assertEquals("घर" to "मेरो", RomanizedWordBoundary.previousTwoWords("मेरो घर ", ""))
    }

    @Test
    fun `a reverted word is kept only at its place and only until it is edited`() {
        val guard = RevertedWordGuard<String>()
        guard.onReverted("kalam", 4, "candidate")
        assertTrue(guard.isKept("kalam", 4))
        assertFalse(guard.isKept("kalam", 9))
        assertFalse(guard.isKept("kala", 4))
        assertEquals("candidate", guard.takeRejection())
        assertNull(guard.takeRejection())
        assertTrue(guard.isKept("kalam", 4))
        guard.onTextEdited()
        assertFalse(guard.isKept("kalam", 4))
        assertNull(guard.takeRejection())
    }

    @Test
    fun `a reverted word whose rejection was recorded already is kept without another one`() {
        val guard = RevertedWordGuard<String>()
        guard.onReverted("teh", 0, candidate = null)
        assertTrue(guard.isKept("teh", 0))
        assertNull(guard.takeRejection())
    }

    @Test
    fun `a raw editor returns into a finished Latin word`() {
        val tracker = RomanizedComposingTracker()
        tracker.type("kalam ")
        tracker.delete(1)
        assertEquals("", tracker.currentToken)
        tracker.delete(2)
        assertEquals("kal", tracker.currentToken)
        tracker.type("am")
        assertEquals("kalam", tracker.currentToken)
        tracker.type(" ")
        tracker.delete(1)
        tracker.type("s")
        assertEquals("kalams", tracker.currentToken)
    }

    @Test
    fun `a raw editor starts a new token after a Nepali word`() {
        val tracker = RomanizedComposingTracker()
        tracker.type("kalam")
        tracker.onCandidateCommitted("कलम", replacedLength = 5)
        tracker.type(" ")
        tracker.delete(2)
        tracker.type("am")
        assertEquals("am", tracker.currentToken)
    }

    @Test
    fun `a late report of the own replacement does not end the next token`() {
        val tracker = RomanizedComposingTracker()
        tracker.type("kalam")
        tracker.onCandidateCommitted("कलम", replacedLength = 5)
        tracker.type(" gh")
        tracker.onCursorMoved(5, 3)
        tracker.onCursorMoved(3, 4)
        assertEquals("gh", tracker.currentToken)
        tracker.onCursorMoved(6, 1)
        assertEquals("", tracker.currentToken)
    }
}

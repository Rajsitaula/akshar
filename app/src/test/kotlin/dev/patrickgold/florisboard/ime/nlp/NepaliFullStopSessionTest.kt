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

import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class NepaliFullStopSessionTest {

    /** A tiny editor driven the way KeyboardManager drives the session. */
    private class FakeEditor(initial: String = "", private val isProseField: Boolean = true) {
        private val session = NepaliFullStopSession()
        val text = StringBuilder(initial)

        fun fullStop(isConsecutiveTap: Boolean = false) = apply {
            val step = session.onFullStopTap(text, text.length, isProseField, isConsecutiveTap)
            text.setLength(text.length - step.deleteBefore)
            text.append(step.insert)
            session.onStepApplied(step, text.length)
        }

        fun type(chars: String) = apply {
            for (ch in chars) {
                if (session.shouldRestorePeriod(text, text.length, ch.toString())) {
                    text.setCharAt(text.length - 1, '.')
                }
                text.append(ch)
            }
        }
    }

    private fun after(textBefore: String, isProseField: Boolean = true): String =
        FakeEditor(textBefore, isProseField).fullStop().text.toString().removePrefix(textBefore)

    @Test
    fun `Nepali sentence end, empty field and existing danda insert danda`() {
        assertEquals("।", after("म घर जान्छु"))
        assertEquals("।", after("ghar"))
        assertEquals("।", after(""))
        assertEquals("।", after("नेपाल।"))
        assertEquals("।", after("मेरो phone"))
        assertEquals("।", after("thik chha "))
        assertEquals("।", after("वर्ष २०८३"))
        assertEquals("।", after("@ram"))
    }

    @Test
    fun `technical text keeps a literal period`() {
        for (before in listOf(
            "3", "version 1", "192.168", "192.168.1.1", "बिहान 3", "name@site", "name@site.com",
            "https://example", "www", "www.google", "google.com", "my_file",
        )) {
            assertEquals(".", after(before), before)
        }
    }

    @Test
    fun `password, email, URI, number, phone and date fields keep a literal period`() {
        fun prose(
            key: KeyVariation = KeyVariation.NORMAL,
            input: InputAttributes.Variation = InputAttributes.Variation.NORMAL,
            type: InputAttributes.Type = InputAttributes.Type.TEXT,
        ) = AksharInputPolicy.isAutoCommitAllowedForField(key, input, type)

        val technical = listOf(
            prose(key = KeyVariation.URI, input = InputAttributes.Variation.URI),
            prose(key = KeyVariation.EMAIL_ADDRESS, input = InputAttributes.Variation.EMAIL_ADDRESS),
            prose(key = KeyVariation.PASSWORD, input = InputAttributes.Variation.PASSWORD),
            prose(type = InputAttributes.Type.NUMBER),
            prose(type = InputAttributes.Type.PHONE),
            prose(type = InputAttributes.Type.DATETIME),
        )
        for (isProse in technical) {
            assertFalse(isProse)
            assertEquals(".", after("", isProse))
            assertEquals(".", after("ghar", isProse))
        }
        assertTrue(prose())
    }

    @Test
    fun `example dot com and Devanagari decimals are repaired by the next character`() {
        assertEquals("example.com", FakeEditor("example").fullStop().type("com").text.toString())
        assertEquals("३.५", FakeEditor("३").fullStop().type("५").text.toString())
        assertEquals("192.168.1.1", FakeEditor("192").fullStop().type("168").fullStop().type("1")
            .fullStop().type("1").text.toString())
        assertEquals("name@site.com", FakeEditor("name@site").fullStop().type("com").text.toString())
    }

    @Test
    fun `repair leaves real sentence ends alone`() {
        assertEquals("घर। अब", FakeEditor("घर").fullStop().type(" अब").text.toString())
        assertEquals("phone। aba", FakeEditor("phone").fullStop().type(" aba").text.toString())
        assertEquals("घर।a", FakeEditor("घर").fullStop().type("a").text.toString())
        assertEquals("३।a", FakeEditor("३").fullStop().type("a").text.toString())
        // A danda that this key did not just insert is never touched.
        assertEquals("ok।a", FakeEditor("ok।").type("a").text.toString())
    }

    @Test
    fun `a quick second tap swaps the inserted mark once`() {
        val editor = FakeEditor("घर").fullStop()
        assertEquals("घर.", editor.fullStop(isConsecutiveTap = true).text.toString())
        // Further quick taps continue the run of periods (an ellipsis), never ".।".
        assertEquals("घर..", editor.fullStop(isConsecutiveTap = true).text.toString())
        assertEquals("घर...", editor.fullStop(isConsecutiveTap = true).text.toString())
        assertEquals("घर...", FakeEditor("घर..").fullStop().text.toString())
        assertEquals("25।", FakeEditor("25").fullStop().fullStop(isConsecutiveTap = true).text.toString())
        // Slow second tap types a second mark.
        assertEquals("घर।।", FakeEditor("घर").fullStop().fullStop().text.toString())
        // A mark chosen by swapping is not repaired afterwards.
        assertEquals("25।3", FakeEditor("25").fullStop().fullStop(isConsecutiveTap = true).type("3").text.toString())
    }

    @Test
    fun `swap handles an auto-space and ignores a moved cursor`() {
        val session = NepaliFullStopSession()
        session.onStepApplied(NepaliFullStopSession.Step(0, "।"), 5)
        assertEquals(
            NepaliFullStopSession.Step(2, ".", isSwap = true),
            session.onFullStopTap("abcd। ".takeLast(6), 5, isProseField = true, isConsecutiveTap = true),
        )
        assertEquals(
            0,
            session.onFullStopTap("घर।", 3, isProseField = true, isConsecutiveTap = true).deleteBefore,
        )
    }
}

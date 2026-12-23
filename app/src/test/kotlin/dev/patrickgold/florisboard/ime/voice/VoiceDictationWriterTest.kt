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


package dev.patrickgold.florisboard.ime.voice

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEndReason
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.text.VoiceCommitComposer
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextTestSupport
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextTestSupport.Segment
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextTestSupport.dictate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceDictationWriterTest {

    /** A field that only accepts appended text, and the writer under test in front of it. */
    private class Field(before: String = "", var accepting: Boolean = true) {
        val text = StringBuilder(before)
        val commits = ArrayList<String>()
        val composerContexts = ArrayList<String>()
        var attempts = 0

        val writer = VoiceDictationWriter(
            textBeforeCursor = { text.toString() },
            newComposer = { context ->
                composerContexts.add(context)
                VoiceCommitComposer(VoiceTextTestSupport.processor, context)
            },
            commit = { appended ->
                attempts++
                if (accepting) {
                    commits.add(appended)
                    text.append(appended)
                }
                accepting
            },
        )

        fun say(words: String, silenceBeforeMs: Int = 900) {
            writer.onSegment(ShrotaSegment(words, silenceBeforeMs, forcedSplit = false))
        }
    }

    private val first = "म घर जान्छु"
    private val second = "तपाईं कहाँ हुनुहुन्छ"

    /** What the composer alone returns for the same two segments: the writer must add nothing else. */
    private fun composed(before: String = ""): List<String> =
        dictate(before, Segment(first, 0), Segment(second, 900))

    @Test
    fun textIsOnlyAppended() {
        val field = Field()
        field.say(first, 0)
        val afterFirst = field.text.toString()
        field.say(second)
        assertTrue(field.text.startsWith(afterFirst))
        val afterSecond = field.text.toString()
        field.writer.onEnd(ShrotaEndReason.STOPPED)
        assertTrue(field.text.startsWith(afterSecond))
        assertEquals(composed().take(2), field.commits.take(2))
    }

    @Test
    fun aNormalEndCommitsTheClosingMarkAndOneSpace() {
        for (reason in listOf(ShrotaEndReason.STOPPED, ShrotaEndReason.SILENCE_TIMEOUT, ShrotaEndReason.MAX_DURATION)) {
            val field = Field()
            field.say(first, 0)
            field.say(second)
            field.writer.onEnd(reason)
            val expected = composed()
            assertEquals(expected[0] + expected[1] + expected[2] + " ", field.text.toString(), reason.name)
            assertEquals(3, field.commits.size, reason.name)
        }
    }

    @Test
    fun nothingIsCommittedAfterARefusedCommit() {
        val field = Field()
        field.say(first, 0)
        val written = field.text.toString()
        field.accepting = false
        field.say(second)
        assertEquals(2, field.attempts)
        // The field accepting again must not revive this dictation.
        field.accepting = true
        field.say(first)
        field.writer.onEnd(ShrotaEndReason.STOPPED)
        assertEquals(2, field.attempts)
        assertEquals(written, field.text.toString())
    }

    @Test
    fun aCancelledOrFailedEndCommitsNothing() {
        for (reason in listOf(ShrotaEndReason.CANCELLED, ShrotaEndReason.ERROR)) {
            val field = Field()
            field.say(first, 0)
            val written = field.text.toString()
            field.writer.onEnd(reason)
            assertEquals(1, field.attempts, reason.name)
            assertEquals(written, field.text.toString(), reason.name)
        }
    }

    @Test
    fun withoutSegmentsNoComposerIsCreatedAndNothingIsCommitted() {
        val field = Field("पहिले")
        field.say("   ", 0)
        field.writer.onEnd(ShrotaEndReason.STOPPED)
        assertEquals(emptyList<String>(), field.composerContexts)
        assertEquals(0, field.attempts)
    }

    @Test
    fun endingTwiceCommitsOnceAndLaterSegmentsAreIgnored() {
        val field = Field()
        field.say(first, 0)
        field.writer.onEnd(ShrotaEndReason.STOPPED)
        val written = field.text.toString()
        field.writer.onEnd(ShrotaEndReason.STOPPED)
        field.say(second)
        assertEquals(2, field.attempts)
        assertEquals(written, field.text.toString())
    }

    @Test
    fun theComposerIsCreatedAtTheFirstSegmentWithTheTextThereThen() {
        val field = Field("क")
        // Typed after the dictation started but before the recogniser produced anything.
        field.text.append(" ख")
        assertEquals(emptyList<String>(), field.composerContexts)
        field.say(first, 0)
        field.say(second)
        assertEquals(listOf("क ख"), field.composerContexts)
        assertEquals(composed("क ख")[0], field.commits[0])
    }
}

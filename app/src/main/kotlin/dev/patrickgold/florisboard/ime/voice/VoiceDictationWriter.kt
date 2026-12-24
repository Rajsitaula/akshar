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

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDictationListener
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEndReason
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.text.VoiceCommitComposer

/**
 * Turns the segments of one on-device dictation into text for the editor.
 *
 * Each recogniser segment goes through a [VoiceCommitComposer], which returns only text to append:
 * the mark that closes the previous segment (decided now that the pause and the next words are
 * known) followed by the new words. Nothing that was committed is ever rewritten. When the
 * dictation ends normally the closing mark of the last sentence and one space are appended, so
 * typing or a further dictation can continue.
 *
 * The composer is created at the first segment, not at the start: by then the recogniser has
 * loaded the full lexicon, and the text in front of the cursor is what it is at that moment.
 *
 * The field can change while the speaker pauses: a chat app clears it on Send, the user deletes a
 * word or moves the cursor. So before every later write the text in front of the cursor is read
 * again. When it no longer ends with what this writer wrote last, the sentence in progress is
 * forgotten: the next segment starts a new composer on the text that is there now, and an end of
 * dictation appends nothing, so no closing mark or space lands in text the speaker did not
 * dictate. A field that does not show its text cannot be checked and is written to as before.
 *
 * A failure inside the text stage never loses speech: from then on the recogniser's words are
 * written as they are, separated by spaces.
 *
 * Use one instance per dictation, on the main thread.
 *
 * @param textBeforeCursor reads the text in front of the cursor, or null when the field does not
 *  expose its text
 * @param newComposer creates the composer for that text
 * @param commit appends text to the field; returns false when writing is no longer allowed (the
 *  field changed or the dictation was cancelled), after which this writer stays silent
 */
internal class VoiceDictationWriter(
    private val textBeforeCursor: () -> String?,
    private val newComposer: (String) -> VoiceCommitComposer,
    private val commit: (String) -> Boolean,
) : ShrotaDictationListener {
    private var composer: VoiceCommitComposer? = null
    private var plainText = false
    private var writtenTail = ""
    private var refused = false
    private var ended = false

    override fun onSegment(segment: ShrotaSegment) {
        if (ended || refused || segment.text.isBlank()) return
        val before = textBeforeCursor()
        if (movedAwayFrom(before)) {
            composer = null
            writtenTail = ""
        }
        val text = compose(segment, before.orEmpty())
        if (text.isEmpty()) return
        if (commit(text)) {
            writtenTail = (writtenTail + text).takeLast(TAIL_CHARS)
        } else {
            refused = true
        }
    }

    override fun onEnd(reason: ShrotaEndReason) {
        if (ended) return
        ended = true
        val active = composer
        composer = null
        if (refused || writtenTail.isEmpty()) return
        // A cancelled or failed dictation leaves what was written exactly as it is.
        if (reason == ShrotaEndReason.CANCELLED || reason == ShrotaEndReason.ERROR) return
        if (movedAwayFrom(textBeforeCursor())) return
        val closingMark = if (active == null) "" else closingMarkOf(active)
        commit(closingMark + TRAILING_SEPARATOR)
    }

    /** True when [before] is known and no longer ends with the text this writer wrote last. */
    private fun movedAwayFrom(before: String?): Boolean =
        before != null && writtenTail.isNotEmpty() && !before.endsWith(writtenTail)

    private fun compose(segment: ShrotaSegment, before: String): String {
        if (!plainText) {
            try {
                val active = composer ?: newComposer(before).also { composer = it }
                return active.onSegment(segment.text, segment.silenceBeforeMs, segment.forcedSplit)
            } catch (_: Exception) {
                plainText = true
                composer = null
            }
        }
        val words = segment.text.trim()
        val last = if (writtenTail.isNotEmpty()) writtenTail.last() else before.lastOrNull()
        return if (last == null || last.isWhitespace()) words else WORD_SEPARATOR + words
    }

    private fun closingMarkOf(active: VoiceCommitComposer): String = try {
        active.onEnd(cancelled = false)
    } catch (_: Exception) {
        ""
    }

    private companion object {
        const val TRAILING_SEPARATOR = " "
        const val WORD_SEPARATOR = " "

        /** How much of the written text is compared with the field. Longer than any closing mark. */
        const val TAIL_CHARS = 12
    }
}

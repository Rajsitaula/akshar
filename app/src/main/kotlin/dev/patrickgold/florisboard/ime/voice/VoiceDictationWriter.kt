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
 * Use one instance per dictation, on the main thread.
 *
 * @param textBeforeCursor reads the text in front of the cursor
 * @param newComposer creates the composer for that text
 * @param commit appends text to the field; returns false when writing is no longer allowed (the
 *  field changed or the dictation was cancelled), after which this writer stays silent
 */
internal class VoiceDictationWriter(
    private val textBeforeCursor: () -> String,
    private val newComposer: (String) -> VoiceCommitComposer,
    private val commit: (String) -> Boolean,
) : ShrotaDictationListener {
    private var composer: VoiceCommitComposer? = null
    private var wroteText = false
    private var refused = false
    private var ended = false

    override fun onSegment(segment: ShrotaSegment) {
        if (ended || refused || segment.text.isBlank()) return
        val active = composer ?: newComposer(textBeforeCursor()).also { composer = it }
        val text = active.onSegment(segment.text, segment.silenceBeforeMs, segment.forcedSplit)
        if (text.isEmpty()) return
        if (commit(text)) wroteText = true else refused = true
    }

    override fun onEnd(reason: ShrotaEndReason) {
        if (ended) return
        ended = true
        val active = composer ?: return
        composer = null
        if (refused || !wroteText) return
        // A cancelled or failed dictation leaves what was written exactly as it is.
        if (reason == ShrotaEndReason.CANCELLED || reason == ShrotaEndReason.ERROR) return
        commit(active.onEnd(cancelled = false) + TRAILING_SEPARATOR)
    }

    private companion object {
        const val TRAILING_SEPARATOR = " "
    }
}

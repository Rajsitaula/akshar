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

package dev.patrickgold.florisboard.ime.voice.text

import org.akshar.linguistics.NepaliSentenceBoundary

/**
 * Builds the text of one dictation session out of recogniser segments, for an editor that only
 * accepts appended text.
 *
 * Guarantees:
 * - **Append only.** Every string returned by [onSegment] and [onEnd] is to be committed at the
 *   cursor as it is. Nothing that was returned earlier is ever changed.
 * - **Punctuation is decided late.** The mark that closes a segment is not known until the next
 *   segment arrives (it may continue the sentence) or dictation ends. So [onSegment] returns the
 *   mark and the space that close the *previous* segment, followed by the new segment without any
 *   trailing separator, and [onEnd] returns the closing mark of the last segment.
 * - **No duplicate punctuation and no stray spaces.** [textBeforeCursor] is the text in front of
 *   the cursor when dictation starts; it decides whether the first segment needs a leading space,
 *   and a mark is never placed after another mark.
 *
 * One composer serves one dictation session and one thread. It keeps the words of the sentence in
 * progress (no audio, nothing persistent) so that the processor can read them as context.
 *
 * @param processor the shared text stage
 * @param textBeforeCursor the text before the cursor at the start of dictation; a few hundred
 *  characters are enough
 */
class VoiceCommitComposer(
    private val processor: NepaliSpeechPostProcessor,
    textBeforeCursor: String,
) {
    /** Words since the last sentence-ending mark, including those typed before dictation started. */
    private val sentence = ArrayList<String>()

    /** The last character in front of the cursor, or `\u0000` when the field is empty. */
    private var lastChar: Char =
        if (textBeforeCursor.isEmpty()) NO_CHAR else textBeforeCursor[textBeforeCursor.length - 1]

    /** `true` once this session has committed a segment. */
    private var committed = false

    init {
        seedSentence(textBeforeCursor)
    }

    /**
     * Takes the raw text of the next recogniser segment and returns the text to commit now.
     *
     * @param rawText the recogniser output for the segment
     * @param silenceBeforeMs the silence between the previous segment and this one
     * @param forcedSplit `true` when the recogniser cut continuous speech to produce the boundary
     *  before this segment (segment length limit) instead of waiting for a pause. Such a segment
     *  continues the previous one: no mark is placed between them, and the two words at the cut are
     *  written as one when only together they are a word.
     */
    fun onSegment(rawText: String, silenceBeforeMs: Int, forcedSplit: Boolean): String {
        val words = processor.processSegment(rawText, sentence)
        if (words.isEmpty()) return ""
        val out = StringBuilder(rawText.length + 4)
        if (!committed) {
            if (needsSpaceAfter(lastChar)) out.append(' ')
        } else if (forcedSplit) {
            val last = sentence.lastOrNull()
            if (last != null && !isMark(lastChar) && processor.isSplitWord(last, words[0])) {
                sentence[sentence.size - 1] = last + words[0]
                out.append(words[0])
                words.removeAt(0)
                if (words.isNotEmpty()) out.append(' ')
            } else {
                out.append(' ')
            }
        } else {
            val mark = processor.boundary(sentence, words, silenceBeforeMs)
            appendMark(out, mark)
            out.append(' ')
        }
        for (i in words.indices) {
            if (i > 0) out.append(' ')
            out.append(words[i])
        }
        remember(words)
        committed = true
        if (out.isNotEmpty()) lastChar = out[out.length - 1]
        return out.toString()
    }

    /**
     * Ends the session and returns the closing mark of the last segment, or an empty string. A
     * cancelled session, and a session that committed nothing, return an empty string.
     */
    fun onEnd(cancelled: Boolean): String {
        if (cancelled || !committed || sentence.isEmpty()) return ""
        val out = StringBuilder(1)
        appendMark(out, processor.boundary(sentence, null, 0))
        if (out.isNotEmpty()) lastChar = out[out.length - 1]
        return out.toString()
    }

    // ---------------------------------------------------------------------------------------------

    private fun appendMark(out: StringBuilder, mark: NepaliSentenceBoundary.Mark) {
        if (mark == NepaliSentenceBoundary.Mark.NONE) return
        if (!isMark(lastChar)) out.append(mark.text)
        if (mark.endsSentence) sentence.clear()
    }

    /** Adds committed [words] to the sentence in progress; a mark inside them starts a new sentence. */
    private fun remember(words: List<String>) {
        for (w in words) {
            if (w.isEmpty()) continue
            val end = w[w.length - 1]
            if (isSentenceEnd(end)) {
                sentence.clear()
            } else {
                sentence.add(if (isMark(end)) w.substring(0, w.length - 1) else w)
            }
        }
        while (sentence.size > MAX_SENTENCE_WORDS) sentence.removeAt(0)
    }

    private fun seedSentence(text: String) {
        if (text.isEmpty()) return
        var start = text.length
        val floor = if (text.length > MAX_SEED_CHARS) text.length - MAX_SEED_CHARS else 0
        while (start > floor && !isSentenceEnd(text[start - 1]) && text[start - 1] != '\n') start--
        var wordStart = -1
        for (i in start until text.length) {
            val c = text[i]
            val letter = (c in '\u0900'..'\u0963') || (c in '\u0971'..'\u097F') || c == '\u200D' || c == '\u200C'
            if (letter) {
                if (wordStart < 0) wordStart = i
            } else if (wordStart >= 0) {
                sentence.add(text.substring(wordStart, i))
                wordStart = -1
            }
        }
        if (wordStart >= 0) sentence.add(text.substring(wordStart))
        while (sentence.size > MAX_SENTENCE_WORDS) sentence.removeAt(0)
    }

    private fun needsSpaceAfter(c: Char): Boolean {
        if (c == NO_CHAR) return false
        if (c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\u00A0') return false
        return c != '(' && c != '[' && c != '{' && c != '\u201C' && c != '\u2018' && c != '"' && c != '\''
    }

    private fun isSentenceEnd(c: Char): Boolean = c == '\u0964' || c == '?' || c == '!' || c == '\u0965' || c == '.'

    private fun isMark(c: Char): Boolean = isSentenceEnd(c) || c == ',' || c == ';' || c == ':'

    private companion object {
        const val NO_CHAR: Char = '\u0000'
        const val MAX_SENTENCE_WORDS: Int = 48
        const val MAX_SEED_CHARS: Int = 400
    }
}

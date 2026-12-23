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

import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.NepaliCoreLexicon
import java.io.File

/** Shared fixtures: the bundled Nepali lexicon, loaded once for all voice text tests. */
internal object VoiceTextTestSupport {

    const val ZWJ: String = "\u200D"

    private val appDir: File by lazy {
        listOf(File("."), File("app")).firstOrNull {
            File(it, "src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd").isFile
        } ?: error("Could not locate app directory from ${File(".").absolutePath}")
    }

    val lexicon: NepaliCoreLexicon by lazy {
        val bytes = File(appDir, "src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd").readBytes()
        AksharDictionaryLoader.loadNepaliBinaryLexicon(bytes)
    }

    val processor: NepaliSpeechPostProcessor by lazy { NepaliSpeechPostProcessor(lexicon) }

    /** One recogniser segment of a scripted dictation. */
    class Segment(val text: String, val silenceBeforeMs: Int = 900, val forcedSplit: Boolean = false)

    /** Runs a whole dictation and returns everything that was committed, in order. */
    fun dictate(textBeforeCursor: String, vararg segments: Segment, cancelled: Boolean = false): List<String> {
        val composer = VoiceCommitComposer(processor, textBeforeCursor)
        val commits = ArrayList<String>()
        for (s in segments) commits.add(composer.onSegment(s.text, s.silenceBeforeMs, s.forcedSplit))
        commits.add(composer.onEnd(cancelled))
        return commits
    }

    /** The text a field holds after a dictation of [segments] (each after a 900 ms pause). */
    fun dictateText(vararg segments: String): String =
        dictate("", *segments.map { Segment(it) }.toTypedArray()).joinToString("")
}

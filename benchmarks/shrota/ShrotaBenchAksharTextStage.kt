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

/*
 * The keyboard's own text stage for ShrotaBench: the commit path of an on-device dictation.
 * Benchmark only. Nothing here is compiled into the app.
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.VoiceDictationWriter
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEndReason
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.text.NepaliSpeechPostProcessor
import dev.patrickgold.florisboard.ime.voice.text.VoiceCommitComposer
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.NumberOptions
import org.akshar.linguistics.numbers.NumberStyle

/**
 * Runs the segments of one clip through the classes the keyboard uses, in the way the keyboard
 * uses them: a [VoiceDictationWriter] (the class `VoicePanelSession` gives the recognizer as its
 * listener) with a [VoiceCommitComposer] on a [NepaliSpeechPostProcessor], an empty text field,
 * every segment with its real pause and forced-split flag, and a normal end of dictation.
 *
 * Differences from the phone, all of them stated in the report that uses this class: the field is
 * always empty (no text before the cursor), there is no user dictionary, and the lexicon is the
 * bundled one given with `--lexicon`.
 *
 * `--text-options off=<rule>+<rule>` turns rule families off for measurements. The names are the
 * fields of [NepaliSpeechPostProcessor.Rules]. Without it the shipped rules run.
 * `--text-options numbers=smart` or `numbers=digits` runs the number engine as the keyboard does for
 * the settings "Digits where clearly a number" and "Always digits" (Devanagari digits); without it
 * numbers stay as spoken, which is the keyboard's default.
 */
class ShrotaBenchAksharTextStage : ShrotaBenchTextStage {
    private var processor: NepaliSpeechPostProcessor? = null
    private var description = "not configured"

    override fun configure(lexicon: NepaliCoreLexicon?, options: Map<String, String>) {
        requireNotNull(lexicon) { "the text stage needs --lexicon: the keyboard always has its lexicon loaded" }
        val off = (options["off"] ?: "").split("+").filter { it.isNotEmpty() }.toSet()
        val known = setOf(
            "sequenceRepair", "eyelashRa", "pluralSuffix", "joining", "correction", "boundaryMove", "agreement",
            "firstPersonOwnClause", "protectNumbers", "contextRepair",
        )
        require(known.containsAll(off)) { "unknown rule family in off=: ${off - known}; known: $known" }
        val rules = NepaliSpeechPostProcessor.Rules(
            sequenceRepair = "sequenceRepair" !in off,
            eyelashRa = "eyelashRa" !in off,
            pluralSuffix = "pluralSuffix" !in off,
            joining = "joining" !in off,
            correction = "correction" !in off,
            boundaryMove = "boundaryMove" !in off,
            agreement = "agreement" !in off,
            firstPersonOwnClause = "firstPersonOwnClause" !in off,
            protectNumbers = "protectNumbers" !in off,
            contextRepair = "contextRepair" !in off,
        )
        val numbers = when (val style = options["numbers"] ?: "words") {
            "words" -> null
            "smart" -> NumberOptions(style = NumberStyle.DIGITS_WHERE_NUMERIC, digits = DigitSystem.DEVANAGARI)
            "digits" -> NumberOptions(style = NumberStyle.ALWAYS_DIGITS, digits = DigitSystem.DEVANAGARI)
            else -> error("unknown numbers=$style; known: words, smart, digits")
        }
        processor = NepaliSpeechPostProcessor(lexicon, overlay = null, rules = rules, numbers = numbers)
        description = "VoiceDictationWriter + VoiceCommitComposer + NepaliSpeechPostProcessor, " +
            (if (off.isEmpty()) "shipped rules" else "rule families off: ${off.sorted().joinToString("+")}") +
            ", numbers: " + (options["numbers"] ?: "words")
    }

    override fun describe(): String = description

    override fun commit(segments: List<ShrotaSegment>): ShrotaBenchCommittedText {
        val shared = checkNotNull(processor) { "configure() was not called" }
        val commits = ArrayList<String>()
        val writer = VoiceDictationWriter(
            // The field starts empty and holds exactly what the writer appended.
            textBeforeCursor = { commits.joinToString("") },
            newComposer = { before -> VoiceCommitComposer(shared, before) },
            commit = { text -> commits.add(text) },
        )
        for (segment in segments) writer.onSegment(segment)
        val segmentCommits = commits.size
        writer.onEnd(ShrotaEndReason.STOPPED)

        // Stage grammar: the same commits without the marks the composer put in front of a segment
        // and without the closing mark of the dictation. The recognizer cannot write these
        // characters, so every one of them comes from the composer.
        val words = StringBuilder()
        for (i in 0 until segmentCommits) words.append(commits[i].trimStart { it in MARKS })
        return ShrotaBenchCommittedText(words.toString(), commits.joinToString(""))
    }

    private companion object {
        const val MARKS = "\u0964?!,"
    }
}

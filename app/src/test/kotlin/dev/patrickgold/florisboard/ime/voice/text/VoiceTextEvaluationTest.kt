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

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Measures punctuation restoration and the harmful-edit rate of the voice text stage on text that
 * is already correct.
 *
 * Method: a punctuated dictation is cut at its marks and at its marked pauses, the marks are
 * removed, and the pieces are fed to [VoiceCommitComposer] as recogniser segments (1200 ms of
 * silence after a sentence, 600 ms after a comma, 800 ms at an unmarked pause). The mark the
 * composer places at each boundary is compared with the mark that was removed; every word the
 * processor changed counts as a harmful edit, because the input was correct.
 *
 * The report is printed to standard output. The assertions are regression floors for the project's
 * own corpus, set below the measured values; they are not a quality target.
 *
 * A second, optional run reads punctuated transcripts from the directory named by the environment
 * variable `AKSHAR_VOICE_EVAL_FLEURS` (files `dev.tsv` and `test.tsv`, transcript in the third
 * column). Nothing from that directory is copied anywhere.
 */
class VoiceTextEvaluationTest {

    private class Piece(val text: String, val markAfter: Char)

    private class Counts {
        var truePositive = 0
        var falsePositive = 0
        var falseNegative = 0
        fun precision(): String = ratio(truePositive, truePositive + falsePositive)
        fun recall(): String = ratio(truePositive, truePositive + falseNegative)
    }

    private class Report(val name: String) {
        val marks = linkedMapOf('\u0964' to Counts(), '?' to Counts(), '!' to Counts(), ',' to Counts())
        var sentences = 0
        var dictations = 0
        var boundaries = 0
        var unmarkedBoundaries = 0
        var falseMarksAtUnmarked = 0
        var words = 0
        var changedWords = 0
        var changedDictations = 0
        var nanos = 0L
        var segments = 0
        val changes = ArrayList<String>()
        val markErrors = ArrayList<String>()

        fun print() {
            println("==== $name ====")
            println("dictations=$dictations sentences=$sentences boundaries=$boundaries words=$words")
            for ((mark, c) in marks) {
                println(
                    "mark '$mark': precision=${c.precision()} recall=${c.recall()} " +
                        "(tp=${c.truePositive} fp=${c.falsePositive} fn=${c.falseNegative})",
                )
            }
            println("marks placed at pauses that carry none: $falseMarksAtUnmarked of $unmarkedBoundaries")
            println(
                "harmful edits: $changedWords of $words words (${ratio(changedWords, words)}), " +
                    "$changedDictations of $dictations dictations",
            )
            println("time: ${nanos / 1000 / maxOf(segments, 1)} us per segment over $segments segments")
            for (line in changes.take(MAX_LISTED)) println("  edit: $line")
            for (line in markErrors.take(MAX_LISTED)) println("  mark: $line")
        }
    }

    private fun parse(dictation: String): List<Piece> {
        val pieces = ArrayList<Piece>()
        val current = StringBuilder()
        var i = 0
        while (i < dictation.length) {
            val c = dictation[i]
            val atEnd = i + 1 >= dictation.length || dictation[i + 1] == ' ' || dictation[i + 1] in STRIPPED
            when {
                (c == '\u0964' || c == '?' || c == '!' || c == ',') && atEnd -> {
                    flush(pieces, current, c)
                }
                c == '/' && atEnd && (i == 0 || dictation[i - 1] == ' ') -> flush(pieces, current, ' ')
                c in STRIPPED -> current.append(' ')
                else -> current.append(c)
            }
            i++
        }
        flush(pieces, current, ' ')
        return pieces
    }

    private fun flush(pieces: MutableList<Piece>, current: StringBuilder, mark: Char) {
        val text = current.toString().trim().replace(Regex("\\s+"), " ")
        current.setLength(0)
        if (text.isEmpty()) {
            // A mark right after another mark (or at the start) has no segment of its own.
            return
        }
        pieces.add(Piece(text, mark))
    }

    private fun leadingMark(commit: String): Char {
        if (commit.isEmpty()) return ' '
        val c = commit[0]
        return if (c == '\u0964' || c == '?' || c == '!' || c == ',') c else ' '
    }

    private fun evaluate(name: String, dictations: List<String>): Report {
        val report = Report(name)
        val processor = VoiceTextTestSupport.processor
        for (dictation in dictations) {
            val pieces = parse(dictation)
            if (pieces.isEmpty()) continue
            report.dictations++
            val composer = VoiceCommitComposer(processor, "")
            val predicted = CharArray(pieces.size) { ' ' }
            val output = StringBuilder()
            var changedHere = false
            for (i in pieces.indices) {
                val silence = when {
                    i == 0 -> 0
                    pieces[i - 1].markAfter == ',' -> 600
                    pieces[i - 1].markAfter == ' ' -> 800
                    else -> 1200
                }
                val start = System.nanoTime()
                val commit = composer.onSegment(pieces[i].text, silence, false)
                report.nanos += System.nanoTime() - start
                report.segments++
                if (i > 0) predicted[i - 1] = leadingMark(commit)
                output.append(commit)
                val committedWords = commit.trimStart('\u0964', '?', '!', ',', ' ')
                val before = pieces[i].text.split(' ')
                val after = committedWords.split(' ')
                report.words += before.size
                val changed = before.size - commonSubsequence(before, after)
                if (changed > 0 || before.size != after.size) {
                    report.changedWords += maxOf(changed, 1)
                    changedHere = true
                    report.changes.add("${pieces[i].text}  =>  $committedWords")
                }
            }
            val closing = composer.onEnd(false)
            predicted[pieces.size - 1] = leadingMark(closing)
            output.append(closing)
            if (changedHere) report.changedDictations++
            var wrong = false
            for (i in pieces.indices) {
                val expected = pieces[i].markAfter
                val actual = predicted[i]
                report.boundaries++
                if (expected == '\u0964' || expected == '?' || expected == '!') report.sentences++
                if (expected == ' ') {
                    report.unmarkedBoundaries++
                    if (actual != ' ') report.falseMarksAtUnmarked++
                }
                for ((mark, counts) in report.marks) {
                    if (expected == mark && actual == mark) counts.truePositive++
                    if (expected != mark && actual == mark) counts.falsePositive++
                    if (expected == mark && actual != mark) counts.falseNegative++
                }
                if (expected != actual) wrong = true
            }
            if (wrong) report.markErrors.add("$dictation  =>  $output")
        }
        return report
    }

    private fun commonSubsequence(a: List<String>, b: List<String>): Int {
        val table = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 1..a.size) {
            for (j in 1..b.size) {
                table[i][j] = if (a[i - 1] == b[j - 1]) {
                    table[i - 1][j - 1] + 1
                } else {
                    maxOf(table[i - 1][j], table[i][j - 1])
                }
            }
        }
        return table[a.size][b.size]
    }

    @Test
    fun `own corpus punctuation and harmful edit rate`() {
        val corpus = VoiceTextEvaluationCorpus.DICTATIONS
        val report = evaluate("Akshar voice text corpus", corpus)
        report.print()
        assertTrue(report.sentences >= 150, "corpus must hold at least 150 sentences, has ${report.sentences}")
        val danda = report.marks.getValue('\u0964')
        val question = report.marks.getValue('?')
        assertTrue(danda.truePositive * 100 >= 88 * (danda.truePositive + danda.falsePositive), "danda precision")
        assertTrue(danda.truePositive * 100 >= 80 * (danda.truePositive + danda.falseNegative), "danda recall")
        assertTrue(
            question.truePositive * 100 >= 88 * (question.truePositive + question.falsePositive),
            "question mark precision",
        )
        assertTrue(report.changedWords * 100 <= report.words, "harmful edits above one percent of words")
    }

    @Test
    fun `optional external transcripts`() {
        val dir = System.getenv("AKSHAR_VOICE_EVAL_FLEURS")?.let { File(it) }
        if (dir == null || !dir.isDirectory) {
            println("==== external transcripts: skipped (AKSHAR_VOICE_EVAL_FLEURS is not set) ====")
            return
        }
        val sentences = LinkedHashSet<String>()
        for (name in listOf("dev.tsv", "test.tsv")) {
            val file = File(dir, name)
            if (!file.isFile) continue
            file.forEachLine { line ->
                val columns = line.split('\t')
                if (columns.size > 2 && columns[2].isNotBlank()) sentences.add(columns[2].trim())
            }
        }
        val report = evaluate("external transcripts (${sentences.size} unique)", sentences.toList())
        report.print()
        assertTrue(report.dictations > 0)
    }

    private companion object {
        const val MAX_LISTED = 400
        const val STRIPPED = "\"'\u201C\u201D\u2018\u2019()[];:\u2013-"

        fun ratio(part: Int, whole: Int): String =
            if (whole == 0) "n/a" else String.format(java.util.Locale.ROOT, "%.3f", part.toDouble() / whole)
    }
}

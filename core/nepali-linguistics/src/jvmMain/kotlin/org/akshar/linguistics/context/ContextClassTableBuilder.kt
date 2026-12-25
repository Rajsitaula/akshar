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
package org.akshar.linguistics.context

import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.lm.NepaliLmText
import org.akshar.linguistics.morph.NepaliMorphology
import kotlin.math.abs
import kotlin.math.ln

/**
 * Counts, over running text, which [PreviousWordKind] stands before each word, and turns the
 * counts into a [RomanContextClassTable]. A build tool: the keyboard only reads the finished
 * table. The kind of a word is asked of the same [PreviousWordKinds.of] the keyboard asks, so
 * the table and its reader cannot drift apart.
 *
 * Text is expected as the language-model pipeline prepares it (`tools/lm`, `corpus/<source>/
 * train.txt`): one sentence a line, tokens separated by spaces, numbers written as `<num>`.
 */
class ContextClassTableBuilder(private val lexicon: NepaliCoreLexicon) {

    /** What a word must show to get a row. */
    data class Options(
        /** A word seen fewer times has no row. */
        val minCount: Int = 20,
        /** A word whose largest preference is smaller, in either direction, has no row. */
        val minPreference: Double = 0.5,
        /** Pseudo-count of the overall distribution added to every word, so few sightings stay near zero. */
        val smoothing: Double = 10.0,
        /**
         * Only words that share a loose Roman key with another counted word get a row: the table is
         * for keys with more than one reading, and it stays small.
         */
        val needsCompetitor: Boolean = true,
        /**
         * Two classes instead of four: after a number, or after a word that is not a number. The
         * counts of the three other kinds are pooled into one preference, which is written in each
         * of their columns, so the table keeps its shape and its reader needs no change.
         */
        val numberAgainstRest: Boolean = false,
    )

    class Row(val word: String, val key: String, val counts: IntArray, val preferences: DoubleArray)

    class Result(
        val bytes: ByteArray,
        val rows: List<Row>,
        /** Word tokens counted, per column: the four kinds, then sentence start. */
        val totals: LongArray,
        val wordsSeen: Int,
        val wordsWithEnoughCount: Int,
        val droppedForCollision: List<String>,
    )

    private val counts = HashMap<String, IntArray>()
    private val kindOfToken = HashMap<String, Int>()
    private val totals = LongArray(COLUMNS)

    /** Tokens read so far, of any class. */
    var tokens: Long = 0
        private set

    /** Sentences read so far. */
    var sentences: Long = 0
        private set

    /** Counts one sentence. Class tokens count as context and are not counted as words. */
    fun addSentence(sentence: List<String>) {
        if (sentence.isEmpty()) return
        sentences++
        var before = START
        for (token in sentence) {
            tokens++
            if (NepaliLmText.isModelWord(token)) {
                val word = NepaliWordForms.lookupKey(token)
                counts.getOrPut(word) { IntArray(COLUMNS) }[before]++
                totals[before]++
            }
            before = kindOfToken.getOrPut(token) { PreviousWordKinds.of(token, lexicon).ordinal }
        }
    }

    /** One line of prepared text. */
    fun addLine(line: String) {
        val sentence = line.trim().split(' ').filter { it.isNotEmpty() }
        addSentence(sentence)
    }

    fun build(options: Options = Options()): Result {
        val all = totals.sum().toDouble()
        val share = DoubleArray(COLUMNS) { if (all > 0) totals[it] / all else 0.0 }
        val kinds = PreviousWordKind.entries.size
        val eligible = ArrayList<Row>()
        var enough = 0
        for ((word, row) in counts) {
            val seen = row.sum()
            if (seen < options.minCount) continue
            enough++
            if (!NepaliMorphology.isRecognised(word, lexicon)) continue
            fun preference(count: Int, part: Double): Double =
                if (part <= 0.0) 0.0 else ln((count + options.smoothing * part) / (seen + options.smoothing)) - ln(part)
            val number = PreviousWordKind.NUMBER.ordinal
            val restCount = (0 until kinds).sumOf { if (it == number) 0 else row[it] }
            val restShare = (0 until kinds).sumOf { if (it == number) 0.0 else share[it] }
            val preferences = DoubleArray(kinds) { kind ->
                if (options.numberAgainstRest && kind != number) {
                    preference(restCount, restShare)
                } else {
                    preference(row[kind], share[kind])
                }
            }
            val key = NepaliPhonetics.looseKey(NepaliPhonetics.romanize(word))
            eligible.add(Row(word, key, row.copyOf(), preferences))
        }
        val perKey = eligible.groupingBy { it.key }.eachCount()
        val kept = eligible.filter { row ->
            (!options.needsCompetitor || (row.key.isNotEmpty() && perKey.getValue(row.key) >= 2)) &&
                row.preferences.maxOf { abs(it) } >= options.minPreference
        }.sortedBy { it.word }
        val dropped = ArrayList<String>()
        val bytes = RomanContextClassTable.write(kept.associate { it.word to it.preferences }, dropped)
        return Result(bytes, kept.filter { it.word !in dropped }, totals.copyOf(), counts.size, enough, dropped)
    }

    companion object {
        /** The column of a word that starts a sentence; counted so the shares are right, never stored. */
        const val START: Int = 4
        const val COLUMNS: Int = 5
    }
}

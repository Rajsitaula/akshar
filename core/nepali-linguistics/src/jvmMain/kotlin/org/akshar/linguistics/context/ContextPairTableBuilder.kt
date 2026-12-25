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
import kotlin.math.ln

/**
 * Counts, over running text, which reading of a Romanized key stands after which previous word,
 * and turns the counts into a pair table ([RomanContextClassTable.Rows.WORD_AFTER_WORD]). A build
 * tool, the sibling of [ContextClassTableBuilder]: the keyboard only reads the finished table.
 *
 * A key is the loose Roman key the keyboard looks words up under
 * (`NepaliPhonetics.looseKey(NepaliPhonetics.romanize(word))`). Only keys with two common
 * readings are counted, and only readings the engine recognises. The default reading of a key is
 * the one counted most often. A row `(previous word, reading)` is written when, after that
 * previous word, the leading reading of the key is not the default, so the table holds only what
 * would change the reading and nothing else. The Roman keys are made by a rule from the
 * Devanagari words: they are machine spellings, not what people were seen to type.
 *
 * Two passes over the same text: [countWords] for every sentence, [chooseKeys], then
 * [countPairs] for every sentence with its document and group, then [build] as often as wanted.
 * Text is expected as the language-model pipeline prepares it (`tools/lm`): one sentence a line,
 * tokens separated by spaces, numbers written as `<num>`.
 */
class ContextPairTableBuilder(private val lexicon: NepaliCoreLexicon) {

    /** Which keys are counted. Fixed before the second pass. */
    data class KeyOptions(
        /** A word seen fewer times is not a reading. */
        val minWordCount: Int = 5,
        /** The second reading of a key must be seen this often ... */
        val minReadingCount: Int = 100,
        /** ... and at least this share of the first, or the key has one reading that counts. */
        val minReadingRatio: Double = 0.1,
        /** Words that are never a reading and never a previous word (handed in by the builder). */
        val excludedWords: Set<String> = emptySet(),
    )

    /** What a row must show. */
    data class Options(
        /** The pair must be seen this often, ... */
        val minCount: Int = 5,
        /** ... in this many documents, ... */
        val minDocuments: Int = 5,
        /** ... of this many groups (authors, say; a document without a group is one of its own). */
        val minGroups: Int = 3,
        /** The leading reading must have at least this share of the key's uses after the previous word. */
        val minShare: Double = 0.0,
        /** The leading reading must be counted at least this many times as often as the next one there. */
        val margin: Double = 1.0,
        /** Only rows whose reading is not the default of its key; `false` keeps the lead of every context. */
        val decisionRowsOnly: Boolean = true,
        /** Pseudo-count of the key's overall shares added to a context, so few sightings stay near zero. */
        val smoothing: Double = 5.0,
        /** Words that are never a previous word (titles before names, say). */
        val excludedPrevious: Set<String> = emptySet(),
        /** A row of two of these words is left out (words of personal names). */
        val nameWords: Set<String> = emptySet(),
        /** Pairs that are left out whatever they show. */
        val excludedPairs: Set<Pair<String, String>> = emptySet(),
    )

    class Row(
        val previous: String,
        val word: String,
        val key: String,
        val count: Int,
        val documents: Int,
        /** Distinct groups seen, counted up to [GROUPS_TRACKED]. */
        val groups: Int,
        /** Uses of any reading of the key after the previous word. */
        val contextCount: Int,
        val preference: Double,
    )

    /** A counted key: its readings from the most to the least frequent; the first is the default. */
    class Key(val key: String, val readings: List<String>, val counts: List<Int>)

    class Result(
        val bytes: ByteArray,
        val rows: List<Row>,
        val keys: List<Key>,
        /** Contexts (key, previous word) that passed the limits, before the default and the lists were asked. */
        val contextsWithEvidence: Int,
        val droppedByLists: Int,
        val droppedForCollision: Int,
    )

    private class Entry {
        var count = 0
        var documents = 0
        var lastDocument = -1L
        var groups = LongArray(2)
        var groupCount = 0

        fun add(document: Long, group: Long) {
            count++
            if (document != lastDocument) {
                lastDocument = document
                documents++
            }
            if (groupCount >= GROUPS_TRACKED) return
            for (i in 0 until groupCount) if (groups[i] == group) return
            if (groupCount == groups.size) groups = groups.copyOf(minOf(groups.size * 2, GROUPS_TRACKED))
            groups[groupCount++] = group
        }
    }

    private val wordCounts = HashMap<String, Int>()
    private var keys: List<Key> = emptyList()
    private val keyOfReading = HashMap<String, Int>()
    private val readingIds = HashMap<String, Int>()
    private val readings = ArrayList<String>()
    private val previousIds = HashMap<String, Int>()
    private val previousWords = ArrayList<String>()
    private val contextOfToken = HashMap<String, Int>()
    private val groupIds = HashMap<String, Long>()
    private val entries = HashMap<Long, Entry>()
    private var excluded: Set<String> = emptySet()

    /** Word tokens read in the first pass. */
    var tokens: Long = 0
        private set

    /** Sentences read in the first pass. */
    var sentences: Long = 0
        private set

    /** Pairs counted in the second pass: a reading of a counted key after a previous word. */
    var pairTokens: Long = 0
        private set

    /** First pass: one sentence. */
    fun countWords(sentence: List<String>) {
        if (sentence.isEmpty()) return
        sentences++
        for (token in sentence) {
            if (!NepaliLmText.isModelWord(token)) continue
            tokens++
            wordCounts.merge(NepaliWordForms.lookupKey(token), 1, Int::plus)
        }
    }

    /** Between the passes: finds the keys with two common readings. Returns how many there are. */
    fun chooseKeys(options: KeyOptions = KeyOptions()): Int {
        excluded = options.excludedWords
        val byKey = HashMap<String, ArrayList<String>>()
        for ((word, count) in wordCounts) {
            if (count < options.minWordCount || word in excluded) continue
            val key = NepaliPhonetics.looseKey(NepaliPhonetics.romanize(word))
            if (key.isNotEmpty()) byKey.getOrPut(key) { ArrayList() }.add(word)
        }
        val chosen = ArrayList<Key>()
        for ((key, words) in byKey) {
            if (words.size < 2) continue
            words.sortWith(compareByDescending<String> { wordCounts.getValue(it) }.thenBy { it })
            // Only words the engine recognises can be offered, so only they are readings.
            val known = ArrayList<String>()
            for (word in words) {
                if (known.size < 2 && wordCounts.getValue(word) < options.minReadingCount) break
                if (NepaliMorphology.isRecognised(word, lexicon)) known.add(word)
            }
            if (known.size < 2) continue
            val first = wordCounts.getValue(known[0])
            val second = wordCounts.getValue(known[1])
            if (second < options.minReadingCount || second < options.minReadingRatio * first) continue
            chosen.add(Key(key, known, known.map { wordCounts.getValue(it) }))
        }
        chosen.sortBy { it.key }
        keys = chosen
        keyOfReading.clear()
        readingIds.clear()
        readings.clear()
        for ((index, key) in chosen.withIndex()) {
            for (word in key.readings) {
                keyOfReading[word] = index
                readingIds[word] = readings.size
                readings.add(word)
            }
        }
        wordCounts.clear()
        return chosen.size
    }

    /**
     * Second pass: one sentence of [document] (a number that changes from one document to the
     * next; the sentences of a document are adjacent). [group] names what the document belongs
     * to; `null` makes the document a group of its own.
     */
    fun countPairs(sentence: List<String>, document: Long, group: String? = null) {
        var groupId = Long.MIN_VALUE
        var before = NONE
        for (token in sentence) {
            val reading = if (before != NONE && NepaliLmText.isModelWord(token)) {
                readingIds[NepaliWordForms.lookupKey(token)]
            } else {
                null
            }
            if (reading != null) {
                if (groupId == Long.MIN_VALUE) {
                    groupId = if (group == null) {
                        -(document + 1)
                    } else {
                        groupIds.getOrPut(group) { groupIds.size.toLong() }
                    }
                }
                pairTokens++
                entries.getOrPut(before.toLong() shl 32 or reading.toLong()) { Entry() }.add(document, groupId)
            }
            before = contextOfToken.getOrPut(token) {
                val context = PreviousWordKinds.contextToken(token)
                if (context == null || context in excluded) {
                    NONE
                } else {
                    previousIds.getOrPut(context) {
                        previousWords.add(context)
                        previousWords.size - 1
                    }
                }
            }
        }
    }

    fun build(options: Options = Options()): Result {
        require(options.minGroups <= GROUPS_TRACKED) { "at most $GROUPS_TRACKED groups are told apart" }
        // (previous word, key) -> the entries of the key's readings there.
        val contexts = HashMap<Long, ArrayList<Long>>()
        for (packed in entries.keys) {
            val key = keyOfReading.getValue(readings[(packed and 0xFFFFFFFFL).toInt()])
            contexts.getOrPut((packed ushr 32 shl 32) or key.toLong()) { ArrayList() }.add(packed)
        }
        val rows = ArrayList<Row>()
        var withEvidence = 0
        var byLists = 0
        for ((context, members) in contexts) {
            val key = keys[(context and 0xFFFFFFFFL).toInt()]
            val previous = previousWords[(context ushr 32).toInt()]
            var total = 0
            var lead = -1L
            var leadCount = 0
            var nextCount = 0
            for (packed in members.sortedBy { readings[(it and 0xFFFFFFFFL).toInt()] }) {
                val count = entries.getValue(packed).count
                total += count
                if (count > leadCount) {
                    nextCount = leadCount
                    leadCount = count
                    lead = packed
                } else if (count > nextCount) {
                    nextCount = count
                }
            }
            val entry = entries.getValue(lead)
            if (entry.count < options.minCount || entry.documents < options.minDocuments ||
                entry.groupCount < options.minGroups
            ) {
                continue
            }
            if (leadCount < options.minShare * total || leadCount < options.margin * nextCount) continue
            withEvidence++
            val word = readings[(lead and 0xFFFFFFFFL).toInt()]
            if (options.decisionRowsOnly && word == key.readings[0]) continue
            if (previous in options.excludedPrevious || (previous to word) in options.excludedPairs ||
                (previous in options.nameWords && word in options.nameWords)
            ) {
                byLists++
                continue
            }
            val overall = key.counts[key.readings.indexOf(word)].toDouble() / key.counts.sum()
            val preference = ln((leadCount + options.smoothing * overall) / (total + options.smoothing)) - ln(overall)
            if (preference <= 0.0) continue
            rows.add(Row(previous, word, key.key, entry.count, entry.documents, entry.groupCount, total, preference))
        }
        rows.sortWith(compareBy({ it.key }, { it.previous }, { it.word }))
        val dropped = ArrayList<Pair<String, String>>()
        val values = rows.associate { (it.previous to it.word) to it.preference }
        val bytes = RomanContextClassTable.writePairs(values, dropped)
        val kept = if (dropped.isEmpty()) rows else rows.filter { (it.previous to it.word) !in dropped }
        return Result(bytes, kept, keys, withEvidence, byLists, dropped.size)
    }

    companion object {
        /** Distinct groups are counted per pair up to this number. */
        const val GROUPS_TRACKED: Int = 32
        private const val NONE = -1
    }
}

/**
 * What a pair table would decide on running text, counted without the keyboard: every token that
 * is a reading of a counted key is "typed" as its key; without the table the default reading of
 * the key is shown, with the table the reading that has a row after the previous word, if there
 * is one. An upper bound for the keyboard, where a row only shifts a score.
 */
class ContextPairTableCheck(keys: List<ContextPairTableBuilder.Key>, private val lexicon: NepaliCoreLexicon) {
    private val keyOfReading = HashMap<String, ContextPairTableBuilder.Key>().also { map ->
        for (key in keys) for (word in key.readings) map[word] = key
    }

    class Counts {
        var tokens = 0
        var defaultRight = 0
        var tableRight = 0
        var withRow = 0
        var corrected = 0
        var broken = 0

        /** Corrected and broken per kind of previous word. */
        val correctedByKind = IntArray(PreviousWordKind.entries.size)
        val brokenByKind = IntArray(PreviousWordKind.entries.size)

        /** Per key: corrected, broken. */
        val byKey = HashMap<String, IntArray>()
    }

    private val kindOfToken = HashMap<String, Int>()

    fun count(sentence: List<String>, table: RomanContextClassTable, into: Counts) {
        var previous: String? = null
        for (token in sentence) {
            val word = if (NepaliLmText.isModelWord(token)) NepaliWordForms.lookupKey(token) else null
            val key = if (word != null) keyOfReading[word] else null
            if (word != null && key != null) {
                into.tokens++
                val default = key.readings[0]
                var shown = default
                val context = previous?.let { PreviousWordKinds.contextToken(it) }
                if (context != null) {
                    var best = 0.0
                    for (reading in key.readings) {
                        val preference = table.pairPreference(context, reading)
                        if (preference > best) {
                            best = preference
                            shown = reading
                        }
                    }
                    if (best > 0.0) into.withRow++
                }
                if (default == word) into.defaultRight++
                if (shown == word) into.tableRight++
                if (shown != default && previous != null) {
                    val kind = kindOfToken.getOrPut(previous) { PreviousWordKinds.of(previous, lexicon).ordinal }
                    val perKey = into.byKey.getOrPut(key.key) { IntArray(2) }
                    if (shown == word) {
                        into.corrected++
                        into.correctedByKind[kind]++
                        perKey[0]++
                    } else if (default == word) {
                        into.broken++
                        into.brokenByKind[kind]++
                        perKey[1]++
                    }
                }
            }
            previous = token
        }
    }
}

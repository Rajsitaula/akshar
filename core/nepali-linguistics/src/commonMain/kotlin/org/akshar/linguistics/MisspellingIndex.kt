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

package org.akshar.linguistics

/**
 * Finds common words that a Roman spelling misses by one consonant: left out (`namte`, `maste` for
 * नमस्ते) or replaced by another (`namaske`). Wrong, missing and swapped vowels are found by the
 * phonetic keys of [NepaliCoreLexicon] already; a missing consonant changes those keys too much.
 *
 * Every word is stored under each of its keys with one consonant taken out, so a lookup costs a few
 * hash probes and never walks the dictionary. Only words of the starter list with a weight of at
 * least [MIN_FREQUENCY] are here: a rare word is a bad guess for a misspelling.
 */
internal class MisspellingIndex(entries: Iterable<Pair<NepaliCoreLexicon.Entry, List<String>>>) {

    /**
     * @property distance the cost of turning the typed key into the key of the word, 0 is equal.
     * @property isConfident a common word with enough of its sounds typed and no close rival. Names and
     *   rare words look like misspellings too (`bhimsen` is not बिर्सेँ), so every other match is only
     *   good enough to be offered.
     */
    class Match(val entry: NepaliCoreLexicon.Entry, val distance: Double, val isConfident: Boolean)

    private class Found(val slot: Slot, val distance: Double)

    private class Slot(val entry: NepaliCoreLexicon.Entry, val key: String, val ordinal: Int)

    private val slots = HashMap<String, MutableList<Slot>>()

    init {
        for ((entry, keys) in entries) {
            if (entry.frequency < MIN_FREQUENCY || entry.isSecondaryVariant) continue
            for (key in keys) {
                val consonants = NepaliPhonetics.skeleton(key)
                if (consonants.length < MIN_CONSONANTS || consonants == key) continue
                for (i in consonants.indices) {
                    slots.getOrPut(consonants.removeRange(i, i + 1)) { ArrayList(2) }.add(Slot(entry, key, i))
                }
            }
        }
    }

    /** The words one consonant away from the phonetic key [typed], each with its least distance. */
    fun find(typed: String): List<Match> {
        val consonants = NepaliPhonetics.skeleton(typed)
        if (typed.length < MIN_TYPED_LENGTH || consonants.length < MIN_CONSONANTS - 1 || consonants == typed) {
            return emptyList()
        }
        val best = LinkedHashMap<String, Found>()
        fun probe(skeleton: String, ordinal: Int?) {
            for (slot in slots[skeleton] ?: return) {
                if (ordinal != null && slot.ordinal != ordinal) continue
                // All consonants are right (`xetri`): the phonetic keys of the lexicon rank that better.
                if (NepaliPhonetics.skeleton(slot.key) == consonants) continue
                val d = distance(typed, slot.key)
                if (d > MAX_DISTANCE) continue
                val old = best[slot.entry.word]
                if (old == null || d < old.distance) best[slot.entry.word] = Found(slot, d)
            }
        }
        probe(consonants, ordinal = null)
        if (consonants.length >= MIN_CONSONANTS) {
            for (i in consonants.indices) probe(consonants.removeRange(i, i + 1), ordinal = i)
        }
        val found = best.values.sortedWith(
            Comparator { a, b ->
                val dCmp = a.distance.compareTo(b.distance)
                if (dCmp != 0) return@Comparator dCmp
                val fCmp = b.slot.entry.frequency.compareTo(a.slot.entry.frequency)
                if (fCmp != 0) fCmp else a.slot.entry.word.compareTo(b.slot.entry.word)
            },
        )
        return found.take(MAX_MATCHES).mapIndexed { i, it ->
            val rival = found.getOrNull(1)
            val isAlone = i == 0 && (rival == null || rival.distance - it.distance >= RIVAL_DISTANCE)
            Match(it.slot.entry, it.distance, isAlone && isConfident(typed, consonants, it))
        }
    }

    private fun isConfident(typed: String, consonants: String, found: Found): Boolean {
        val key = found.slot.key
        val soundsOfWord = NepaliPhonetics.skeleton(key).length
        if (typed[0] != key[0] || found.slot.entry.frequency < CONFIDENT_FREQUENCY) return false
        return if (consonants.length < soundsOfWord) {
            soundsOfWord >= CONFIDENT_CONSONANTS && found.distance <= 1.0 + SCHWA_COST
        } else {
            found.distance <= CONFUSED_COST
        }
    }

    private fun distance(typed: String, key: String): Double = WeightedEditDistance.distance(
        a = typed,
        b = key,
        maxCost = MAX_DISTANCE,
        substitution = { x, y ->
            when {
                isVowel(x) && isVowel(y) -> VOWEL_COST
                isVowel(x) || isVowel(y) -> UNLIKE_COST
                areConfused(x, y) -> CONFUSED_COST
                else -> 1.0
            }
        },
        insertion = { c, _ -> vowelCostOr(c) },
        deletion = { c, _ -> vowelCostOr(c) },
        transposition = 1.0,
    )

    /** `a` is in every bare consonant and is the vowel most often left out. */
    private fun vowelCostOr(c: Char): Double = if (c == 'a') SCHWA_COST else if (isVowel(c)) VOWEL_COST else 1.0

    private fun isVowel(c: Char): Boolean = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

    private fun areConfused(a: Char, b: Char): Boolean = CONFUSED.any { a in it && b in it }

    companion object {
        const val MIN_FREQUENCY = 200
        private const val MIN_CONSONANTS = 3
        private const val MIN_TYPED_LENGTH = 4
        private const val MAX_MATCHES = 2
        private const val MAX_DISTANCE = 1.4
        private const val VOWEL_COST = 0.4
        private const val SCHWA_COST = 0.2
        private const val CONFUSED_COST = 0.6
        private const val CONFIDENT_FREQUENCY = 250
        private const val CONFIDENT_CONSONANTS = 4
        private const val RIVAL_DISTANCE = 0.2
        private const val UNLIKE_COST = 1.5

        /** Letters taken for one another by their sound or by how Roman letters are read. */
        private val CONFUSED = listOf("sc", "ck", "kg", "td", "pb", "bv", "vw", "jz", "jg", "yi", "rl", "pf", "kq")
    }
}

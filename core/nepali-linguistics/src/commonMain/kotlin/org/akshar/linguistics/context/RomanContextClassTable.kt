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

import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.lm.Crc32

/**
 * How much more or less often a word follows each [PreviousWordKind] than it occurs overall: for
 * a word `w` and a kind `k` the value is `ln P(k before w) - ln P(k)`, counted over running text
 * by `ContextClassTableBuilder`. A positive value says the kind is typical before the word (a
 * classifier after a number), a negative one that it is unusual.
 *
 * The table is not a word list. It stores a 32-bit hash of each word's lookup form and one signed
 * byte per kind, sorted by hash, so it adds no vocabulary to memory and nothing can be read back
 * from it but "this hash, these four numbers". A word that is not in it has no preference. Two
 * different words share a hash about once in four billion pairs; the builder leaves out words
 * that collide.
 *
 * The same file and reader hold a second kind of row ([Rows.WORD_AFTER_WORD]): one value for a
 * word after one previous word, `ln P(w | previous, key) - ln P(w | key)` among the readings of
 * one Romanized key, counted by `ContextPairTableBuilder`. Such a row is stored under the hash of
 * the two lookup forms and has one column. A table holds rows of one kind only, and asking it for
 * the other kind answers 0.
 *
 * File layout (little endian): `AKCC`, version (1 byte), columns (1 byte), steps per unit of
 * natural logarithm (1 byte), kind of rows (1 byte, [Rows]), row count (4 bytes), the hashes
 * ascending as unsigned numbers (4 bytes each), the values (one byte per column per row), CRC-32
 * of everything before (4 bytes).
 */
class RomanContextClassTable private constructor(
    private val hashes: IntArray,
    private val values: ByteArray,
    private val kinds: Int,
    private val stepsPerUnit: Int,
    /** What a row of this table is. */
    val rows: Rows,
    /** The size of the file the table was read from. */
    val sizeBytes: Int,
) {
    /** What one row says. The order is the number in the file header. */
    enum class Rows {
        /** A word, with one value per [PreviousWordKind]. */
        WORD_BY_KIND,

        /** A word after one previous word, with one value. */
        WORD_AFTER_WORD,
    }

    /** The number of rows. */
    val size: Int get() = hashes.size

    /** The preference of [word] after a word of [kind] in natural-log units; 0 for a word without a row. */
    fun preference(word: String, kind: PreviousWordKind): Double {
        if (rows != Rows.WORD_BY_KIND || kind.ordinal >= kinds) return 0.0
        val row = rowOf(hashOf(word))
        return if (row < 0) 0.0 else values[row * kinds + kind.ordinal].toDouble() / stepsPerUnit
    }

    /**
     * The preference of [word] directly after [previous] in natural-log units; 0 for a pair
     * without a row. [previous] is a word, or [PreviousWordKinds.NUMBER_TOKEN] for a number
     * written in digits ([PreviousWordKinds.contextToken] gives the form the builder counted).
     */
    fun pairPreference(previous: String, word: String): Double {
        if (rows != Rows.WORD_AFTER_WORD) return 0.0
        val row = rowOf(hashOfPair(previous, word))
        return if (row < 0) 0.0 else values[row * kinds].toDouble() / stepsPerUnit
    }

    /** `true` when [word] has a row in a table of [Rows.WORD_BY_KIND]. */
    operator fun contains(word: String): Boolean = rows == Rows.WORD_BY_KIND && rowOf(hashOf(word)) >= 0

    private fun rowOf(hash: Int): Int {
        val wanted = hash xor Int.MIN_VALUE
        var low = 0
        var high = hashes.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val found = hashes[mid] xor Int.MIN_VALUE
            if (found < wanted) low = mid + 1 else if (found > wanted) high = mid - 1 else return mid
        }
        return -1
    }

    companion object {
        const val VERSION: Int = 1

        /** Values are stored in sixteenths of a unit of natural logarithm, from -8 to +7.94. */
        const val STEPS_PER_UNIT: Int = 16
        private const val HEADER_BYTES = 12
        private val MAGIC = byteArrayOf('A'.code.toByte(), 'K'.code.toByte(), 'C'.code.toByte(), 'C'.code.toByte())

        /** The hash a word is stored under: FNV-1a over the UTF-16 units of its lookup form. */
        fun hashOf(word: String): Int = hashInto(FNV_START, NepaliWordForms.lookupKey(word))

        /**
         * The hash a pair is stored under: FNV-1a over the lookup form of [previous], one space
         * (which no word holds) and the lookup form of [word].
         */
        fun hashOfPair(previous: String, word: String): Int {
            val first = hashInto(FNV_START, NepaliWordForms.lookupKey(previous))
            return hashInto(hashInto(first, " "), NepaliWordForms.lookupKey(word))
        }

        private const val FNV_START = -0x7ee3623b

        private fun hashInto(start: Int, text: String): Int {
            var hash = start
            for (c in text) {
                hash = (hash xor (c.code and 0xFF)) * 16777619
                hash = (hash xor (c.code ushr 8)) * 16777619
            }
            return hash
        }

        /** The table of a file, or an exception that says what is wrong with it. */
        fun load(bytes: ByteArray): RomanContextClassTable {
            require(bytes.size >= HEADER_BYTES + 4) { "context table: too short" }
            for (i in MAGIC.indices) require(bytes[i] == MAGIC[i]) { "context table: not an AKCC file" }
            require(bytes[4].toInt() == VERSION) { "context table: version ${bytes[4]}" }
            val kinds = bytes[5].toInt()
            val steps = bytes[6].toInt()
            val rows = Rows.entries.getOrNull(bytes[7].toInt())
            require(rows != null && kinds in 1..PreviousWordKind.entries.size && steps > 0) {
                "context table: bad header"
            }
            require(rows != Rows.WORD_AFTER_WORD || kinds == 1) { "context table: a pair row has one value" }
            val count = int(bytes, 8)
            require(count >= 0 && bytes.size.toLong() == HEADER_BYTES + count.toLong() * (4 + kinds) + 4) {
                "context table: length does not match $count rows"
            }
            val end = bytes.size - 4
            require(Crc32.of(bytes, 0, end) == int(bytes, end)) { "context table: checksum" }
            val hashes = IntArray(count) { int(bytes, HEADER_BYTES + it * 4) }
            for (i in 1 until count) {
                require((hashes[i - 1] xor Int.MIN_VALUE) < (hashes[i] xor Int.MIN_VALUE)) { "context table: order" }
            }
            val values = bytes.copyOfRange(HEADER_BYTES + count * 4, end)
            return RomanContextClassTable(hashes, values, kinds, steps, rows, bytes.size)
        }

        /** As [load]; `null` for a file that cannot be used. */
        fun loadOrNull(bytes: ByteArray): RomanContextClassTable? = try {
            load(bytes)
        } catch (_: Exception) {
            null
        }

        /**
         * The file for [rows]: per word its preference per [PreviousWordKind], in natural-log
         * units. Values are rounded to a step and cut to one byte. Words whose hashes collide are
         * left out and returned in [dropped].
         */
        fun write(rows: Map<String, DoubleArray>, dropped: MutableList<String>? = null): ByteArray {
            val kinds = PreviousWordKind.entries.size
            val byHash = HashMap<Int, String>()
            val collided = HashSet<Int>()
            for (word in rows.keys.sorted()) {
                val hash = hashOf(word)
                val other = byHash[hash]
                if (other != null && NepaliWordForms.lookupKey(other) != NepaliWordForms.lookupKey(word)) {
                    collided.add(hash)
                    dropped?.add(word)
                    if (other !in (dropped ?: emptyList())) dropped?.add(other)
                } else if (other == null) {
                    byHash[hash] = word
                }
            }
            for (hash in collided) byHash.remove(hash)
            return file(Rows.WORD_BY_KIND, kinds, byHash.mapValues { rows.getValue(it.value) })
        }

        /**
         * The file of a [Rows.WORD_AFTER_WORD] table for [rows]: per (previous word, word) its
         * preference in natural-log units. Pairs whose hashes collide are left out and returned
         * in [dropped].
         */
        fun writePairs(
            rows: Map<Pair<String, String>, Double>,
            dropped: MutableList<Pair<String, String>>? = null,
        ): ByteArray {
            fun formOf(pair: Pair<String, String>): Pair<String, String> =
                NepaliWordForms.lookupKey(pair.first) to NepaliWordForms.lookupKey(pair.second)
            val byHash = HashMap<Int, Pair<String, String>>()
            val collided = HashSet<Int>()
            for (pair in rows.keys.sortedWith(compareBy({ it.first }, { it.second }))) {
                val hash = hashOfPair(pair.first, pair.second)
                val other = byHash[hash]
                if (other != null && formOf(other) != formOf(pair)) {
                    collided.add(hash)
                    dropped?.add(pair)
                    if (other !in (dropped ?: emptyList())) dropped?.add(other)
                } else if (other == null) {
                    byHash[hash] = pair
                }
            }
            for (hash in collided) byHash.remove(hash)
            return file(Rows.WORD_AFTER_WORD, 1, byHash.mapValues { doubleArrayOf(rows.getValue(it.value)) })
        }

        private fun file(kind: Rows, columns: Int, byHash: Map<Int, DoubleArray>): ByteArray {
            val order = byHash.keys.sortedBy { it xor Int.MIN_VALUE }
            val out = ByteArray(HEADER_BYTES + order.size * (4 + columns) + 4)
            for (i in MAGIC.indices) out[i] = MAGIC[i]
            out[4] = VERSION.toByte()
            out[5] = columns.toByte()
            out[6] = STEPS_PER_UNIT.toByte()
            out[7] = kind.ordinal.toByte()
            putInt(out, 8, order.size)
            for ((i, hash) in order.withIndex()) {
                putInt(out, HEADER_BYTES + i * 4, hash)
                val row = byHash.getValue(hash)
                require(row.size == columns) { "context table: a row needs $columns values" }
                for (k in 0 until columns) {
                    val steps = kotlin.math.round(row[k] * STEPS_PER_UNIT).toInt().coerceIn(-128, 127)
                    out[HEADER_BYTES + order.size * 4 + i * columns + k] = steps.toByte()
                }
            }
            val end = out.size - 4
            putInt(out, end, Crc32.of(out, 0, end))
            return out
        }

        private fun int(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or
                ((bytes[at + 2].toInt() and 0xFF) shl 16) or ((bytes[at + 3].toInt() and 0xFF) shl 24)

        private fun putInt(bytes: ByteArray, at: Int, value: Int) {
            bytes[at] = value.toByte()
            bytes[at + 1] = (value ushr 8).toByte()
            bytes[at + 2] = (value ushr 16).toByte()
            bytes[at + 3] = (value ushr 24).toByte()
        }
    }
}

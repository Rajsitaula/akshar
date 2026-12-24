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

package org.akshar.linguistics.lm

/** Thrown when bytes are not a complete, undamaged AKLM language model file. */
class AksharLmFormatException(message: String) : IllegalArgumentException(message)

/**
 * One n-gram table of an AKLM file (the word model or the character model), read in place.
 *
 * Entries of order k are sorted by their symbols. Entry i of order k has its continuations at
 * `begin(k, i) until begin(k, i + 1)` of order k + 1; order 1 is indexed by symbol id. Scores are
 * 8-bit codebook indices or 16-bit linear codes, decoded to natural-log values on the fly. Nothing
 * is allocated per n-gram and nothing is allocated by a lookup.
 *
 * A history is a [Long] holding up to three symbol ids, 21 bits each, newest in the lowest bits,
 * each stored as `id + 1` so that 0 means "no symbol".
 */
internal class NgramTable(private val data: AklmBytes, private val base: Int, length: Int) {
    val order: Int
    val layout: Int
    val symbols: Int

    private val count = IntArray(MAX_ORDER + 2)
    private val wordWidth = IntArray(MAX_ORDER + 1)
    private val probWidth = IntArray(MAX_ORDER + 1)
    private val bowWidth = IntArray(MAX_ORDER + 1)
    private val beginWidth = IntArray(MAX_ORDER + 1)
    private val offWords = IntArray(MAX_ORDER + 1)
    private val offProbs = IntArray(MAX_ORDER + 1)
    private val offBows = IntArray(MAX_ORDER + 1)
    private val offBegins = IntArray(MAX_ORDER + 1)
    private val rowBits = IntArray(MAX_ORDER + 1)
    private val probBook = arrayOfNulls<FloatArray>(MAX_ORDER + 1)
    private val bowBook = arrayOfNulls<FloatArray>(MAX_ORDER + 1)
    private val probMin = FloatArray(MAX_ORDER + 1)
    private val probStep = FloatArray(MAX_ORDER + 1)
    private val bowMin = FloatArray(MAX_ORDER + 1)
    private val bowStep = FloatArray(MAX_ORDER + 1)
    private val columns: Boolean

    init {
        if (length < HEADER_LENGTH || base < 0 || base + length > data.size) fail("n-gram table too short")
        order = data[base].toInt() and 0xFF
        layout = data[base + 1].toInt() and 0xFF
        if (order !in 1..MAX_ORDER || (layout != LAYOUT_COLUMNS && layout != LAYOUT_BITS)) {
            fail("bad n-gram table header")
        }
        columns = layout == LAYOUT_COLUMNS
        symbols = int(base + 4)
        val end = base.toLong() + length
        for (k in 1..order) {
            val d = base + 8 + 32 * (k - 1)
            count[k] = int(d)
            wordWidth[k] = data[d + 4].toInt() and 0xFF
            probWidth[k] = data[d + 5].toInt() and 0xFF
            bowWidth[k] = data[d + 6].toInt() and 0xFF
            beginWidth[k] = data[d + 7].toInt() and 0xFF
            offWords[k] = base + int(d + 8)
            offProbs[k] = base + int(d + 12)
            offBows[k] = base + int(d + 16)
            offBegins[k] = base + int(d + 20)
            val probBits = if (columns) probWidth[k] * 8 else probWidth[k]
            val bowBits = if (columns) bowWidth[k] * 8 else bowWidth[k]
            if (count[k] < 0 || (probBits != 8 && probBits != 16)) fail("bad order descriptor")
            readBook(base + int(d + 24), probBits, end, k, true)
            if (k < order) {
                if (bowBits != 8 && bowBits != 16) fail("bad order descriptor")
                readBook(base + int(d + 28), bowBits, end, k, false)
            }
            rowBits[k] = wordWidth[k] + probWidth[k] + bowWidth[k] + beginWidth[k]
            checkExtent(k, end)
        }
        if (count[1] != symbols || symbols <= 0 || symbols > MAX_SYMBOLS) fail("bad symbol count")
        for (k in 1 until order) {
            if (begin(k, 0) != 0 || begin(k, count[k]) != count[k + 1]) fail("child ranges do not match the counts")
        }
    }

    fun count(k: Int): Int = count[k]

    private fun fail(message: String): Nothing = throw AksharLmFormatException(message)

    private fun int(offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or ((data[offset + 3].toInt() and 0xFF) shl 24)

    private fun readBook(offset: Int, bits: Int, end: Long, k: Int, prob: Boolean) {
        val size = if (bits == 8) 256 * 4 else 8
        if (offset < base || offset.toLong() + size > end) fail("decode table out of range")
        if (bits == 8) {
            val book = FloatArray(256) { Float.fromBits(int(offset + 4 * it)) }
            if (prob) probBook[k] = book else bowBook[k] = book
        } else {
            val minimum = Float.fromBits(int(offset))
            val step = Float.fromBits(int(offset + 4))
            if (prob) {
                probMin[k] = minimum
                probStep[k] = step
            } else {
                bowMin[k] = minimum
                bowStep[k] = step
            }
        }
    }

    private fun checkExtent(k: Int, end: Long) {
        val n = count[k].toLong()
        val children = k < order
        if (columns) {
            if (k >= 2 && (wordWidth[k] !in 1..3 || offWords[k] + n * wordWidth[k] > end)) fail("word column")
            if (offProbs[k] + n * probWidth[k] > end) fail("probability column")
            if (children) {
                if (beginWidth[k] !in 1..4) fail("child column")
                if (offBows[k] + n * bowWidth[k] > end || offBegins[k] + (n + 1) * beginWidth[k] > end) {
                    fail("backoff or child column")
                }
            }
            if (offWords[k] < base || offProbs[k] < base || offBows[k] < base || offBegins[k] < base) fail("offset")
        } else {
            if (wordWidth[k] > 31 || beginWidth[k] > 31) fail("field width")
            val rows = if (children) n + 1 else n
            if (offWords[k] < base || offWords[k] + (rows * rowBits[k] + 7) / 8 + 8 > end) fail("rows")
        }
    }

    private fun column(offset: Int, width: Int): Int = when (width) {
        1 -> data[offset].toInt() and 0xFF
        2 -> (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
        3 -> (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16)
        else -> int(offset)
    }

    /** `width` bits starting at bit `bit` of the rows of order [k], least significant bit first. */
    private fun bits(k: Int, bit: Long, width: Int): Int {
        val start = offWords[k] + (bit ushr 3).toInt()
        val shift = (bit and 7).toInt()
        var value = 0L
        val bytes = (shift + width + 7) ushr 3
        for (i in 0 until bytes) value = value or ((data[start + i].toLong() and 0xFF) shl (8 * i))
        return ((value ushr shift) and ((1L shl width) - 1)).toInt()
    }

    fun word(k: Int, index: Int): Int =
        if (columns) column(offWords[k] + index * wordWidth[k], wordWidth[k])
        else bits(k, index.toLong() * rowBits[k], wordWidth[k])

    fun logProbAt(k: Int, index: Int): Float {
        val code = if (columns) {
            column(offProbs[k] + index * probWidth[k], probWidth[k])
        } else {
            bits(k, index.toLong() * rowBits[k] + wordWidth[k], probWidth[k])
        }
        val book = probBook[k]
        return if (book != null) book[code] else probMin[k] + code * probStep[k]
    }

    fun logBowAt(k: Int, index: Int): Float {
        val code = if (columns) {
            column(offBows[k] + index * bowWidth[k], bowWidth[k])
        } else {
            bits(k, index.toLong() * rowBits[k] + wordWidth[k] + probWidth[k], bowWidth[k])
        }
        val book = bowBook[k]
        return if (book != null) book[code] else bowMin[k] + code * bowStep[k]
    }

    /** First continuation of entry [index] of order [k] in order k + 1 (k is below [order]). */
    fun begin(k: Int, index: Int): Int =
        if (columns) column(offBegins[k] + index * beginWidth[k], beginWidth[k])
        else bits(k, index.toLong() * rowBits[k] + wordWidth[k] + probWidth[k] + bowWidth[k], beginWidth[k])

    /** The entry of order [k] that continues entry [parent] of order k - 1 with [symbol], or -1. */
    fun findChild(k: Int, parent: Int, symbol: Int): Int {
        var low = begin(k - 1, parent)
        var high = begin(k - 1, parent + 1) - 1
        if (columns) {
            val width = wordWidth[k]
            val offset = offWords[k]
            while (low <= high) {
                val mid = (low + high) ushr 1
                val value = column(offset + mid * width, width)
                if (value < symbol) low = mid + 1 else if (value > symbol) high = mid - 1 else return mid
            }
        } else {
            while (low <= high) {
                val mid = (low + high) ushr 1
                val value = word(k, mid)
                if (value < symbol) low = mid + 1 else if (value > symbol) high = mid - 1 else return mid
            }
        }
        return -1
    }

    /**
     * The entry of the newest [size] symbols of [history] (their order is [size]), or -1.
     * [size] is at least 1 and not more than the number of symbols in [history].
     */
    fun findNode(history: Long, size: Int): Int {
        var node = ((history ushr (SLOT_BITS * (size - 1))) and SLOT_MASK).toInt() - 1
        if (node < 0 || node >= symbols) return -1
        var k = 2
        var slot = size - 2
        while (slot >= 0) {
            node = findChild(k, node, ((history ushr (SLOT_BITS * slot)) and SLOT_MASK).toInt() - 1)
            if (node < 0) return -1
            k++
            slot--
        }
        return node
    }

    fun hasChildren(k: Int, node: Int): Boolean = k < order && begin(k, node + 1) > begin(k, node)

    /** ln P([symbol] | [history]). [symbol] must be a valid symbol id. */
    fun logProb(history: Long, symbol: Int): Float {
        var backoff = 0f
        var size = historySize(history)
        if (size > order - 1) size = order - 1
        while (size > 0) {
            val node = findNode(history, size)
            if (node >= 0) {
                val entry = findChild(size + 1, node, symbol)
                if (entry >= 0) return backoff + logProbAt(size + 1, entry)
                backoff += logBowAt(size, node)
            }
            size--
        }
        return backoff + logProbAt(1, symbol)
    }

    /** [history] followed by [symbol], cut to the newest `order - 1` symbols. */
    fun push(history: Long, symbol: Int): Long {
        if (order <= 1) return 0L
        val mask = (1L shl (SLOT_BITS * (order - 1))) - 1
        return ((history shl SLOT_BITS) or (symbol + 1).toLong()) and mask
    }

    /** The longest suffix of [history] that has continuations in the table. */
    fun trim(history: Long): Long {
        var size = historySize(history)
        while (size > 0) {
            val node = findNode(history, size)
            if (node >= 0 && hasChildren(size, node)) break
            size--
        }
        return if (size == 0) 0L else history and ((1L shl (SLOT_BITS * size)) - 1)
    }

    companion object {
        const val MAX_ORDER = 4
        const val LAYOUT_COLUMNS = 1
        const val LAYOUT_BITS = 2
        const val HEADER_LENGTH = 8 + 4 * 32
        const val SLOT_BITS = 21
        const val SLOT_MASK = (1L shl SLOT_BITS) - 1
        const val MAX_SYMBOLS = (1 shl SLOT_BITS) - 2

        fun historySize(history: Long): Int = when {
            history == 0L -> 0
            history ushr SLOT_BITS == 0L -> 1
            history ushr (2 * SLOT_BITS) == 0L -> 2
            else -> 3
        }
    }
}

/** CRC-32 (the zlib and PNG polynomial), table driven. */
internal object Crc32 {
    private val table = IntArray(256) { index ->
        var c = index
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor -0x12477ce0 else c ushr 1 }
        c
    }

    fun of(data: ByteArray, from: Int, to: Int): Int {
        var crc = -1
        for (i in from until to) crc = table[(crc xor data[i].toInt()) and 0xFF] xor (crc ushr 8)
        return crc.inv()
    }

    fun of(data: AklmBytes, from: Int, to: Int): Int {
        var crc = -1
        for (i in from until to) crc = table[(crc xor data[i].toInt()) and 0xFF] xor (crc ushr 8)
        return crc.inv()
    }
}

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

import org.akshar.linguistics.DevanagariScript

/** One n-gram of a hand-made test model: symbol ids oldest first, natural-log scores. */
internal class TestNgram(val ids: List<Int>, val logProb: Float, val logBow: Float = 0f)

/**
 * A second, independent writer of the AKLM format, used only by tests. It is written from the
 * format description in `tools/lm/aklm.py`, not from that code, so a model made here and read by
 * the real reader checks both against the description.
 */
internal object AklmTestWriter {

    /** Reference score by definition: the longest stored n-gram wins, backoff weights add up. */
    fun reference(ngrams: List<TestNgram>, order: Int, context: List<Int>, symbol: Int): Float {
        val byIds = ngrams.associateBy { it.ids }
        var history = context.takeLast(order - 1)
        var backoff = 0f
        while (true) {
            val hit = byIds[history + symbol]
            if (hit != null) return backoff + hit.logProb
            if (history.isEmpty()) error("unigram $symbol missing")
            byIds[history]?.let { backoff += it.logBow }
            history = history.drop(1)
        }
    }

    fun table(ngrams: List<TestNgram>, order: Int, symbols: Int, layout: Int, probBits: Int, bowBits: Int): ByteArray {
        val byOrder = (1..order).map { k -> ngrams.filter { it.ids.size == k }.sortedWith(::compareIds) }
        require(byOrder[0].size == symbols && byOrder[0].indices.all { byOrder[0][it].ids[0] == it })
        val out = Bytes()
        val descriptors = Bytes()
        val body = Bytes()
        val headerLength = 8 + 4 * 32
        for (k in 1..order) {
            val entries = byOrder[k - 1]
            val children = k < order
            val probs = entries.map { it.logProb }
            val bows = entries.map { it.logBow }
            val begins = IntArray(entries.size + 1)
            if (children) {
                val next = byOrder[k]
                var position = 0
                for (i in entries.indices) {
                    begins[i] = position
                    while (position < next.size && next[position].ids.subList(0, k) == entries[i].ids) position++
                }
                begins[entries.size] = position
                require(position == next.size) { "an order ${k + 1} n-gram has no parent" }
            }
            val probCoder = Coder(probs, probBits, false)
            val bowCoder = Coder(bows, bowBits, true)
            val probTable = headerLength + body.size
            body.addAll(probCoder.table())
            val bowTable = if (children) headerLength + body.size else 0
            if (children) body.addAll(bowCoder.table())
            val nextCount = if (children) byOrder[k].size else 0
            descriptors.int(entries.size)
            if (layout == 1) {
                val wordWidth = if (k >= 2) bytesFor(symbols - 1) else 0
                val beginWidth = if (children) bytesFor(nextCount) else 0
                descriptors.byte(wordWidth).byte(probBits / 8).byte(if (children) bowBits / 8 else 0).byte(beginWidth)
                val offWords = if (k >= 2) headerLength + body.size else 0
                if (k >= 2) for (e in entries) body.little(e.ids.last(), wordWidth)
                val offProbs = headerLength + body.size
                for (p in probs) body.little(probCoder.encode(p), probBits / 8)
                val offBows = if (children) headerLength + body.size else 0
                if (children) for (b in bows) body.little(bowCoder.encode(b), bowBits / 8)
                val offBegins = if (children) headerLength + body.size else 0
                if (children) for (b in begins) body.little(b, beginWidth)
                descriptors.int(offWords).int(offProbs).int(offBows).int(offBegins)
            } else {
                val wordWidth = if (k >= 2) bitsFor(symbols - 1) else 0
                val beginWidth = if (children) bitsFor(nextCount) else 0
                descriptors.byte(wordWidth).byte(probBits).byte(if (children) bowBits else 0).byte(beginWidth)
                val rows = BitRows()
                for (i in 0..entries.size) {
                    if (i == entries.size && !children) break
                    val real = i < entries.size
                    if (k >= 2) rows.put(if (real) entries[i].ids.last() else 0, wordWidth)
                    rows.put(if (real) probCoder.encode(probs[i]) else 0, probBits)
                    if (children) {
                        rows.put(if (real) bowCoder.encode(bows[i]) else 0, bowBits)
                        rows.put(begins[i], beginWidth)
                    }
                }
                val offRows = headerLength + body.size
                body.addAll(rows.finish())
                descriptors.int(offRows).int(0).int(0).int(0)
            }
            descriptors.int(probTable).int(bowTable)
        }
        while (descriptors.size < 4 * 32) descriptors.byte(0)
        out.byte(order).byte(layout).byte(0).byte(0).int(symbols)
        out.addAll(descriptors.toByteArray())
        out.addAll(body.toByteArray())
        return out.toByteArray()
    }

    /** [keys] are the model keys of ids 5.., sorted; [forms] maps a key to a written form with joiners. */
    fun vocabulary(keys: List<String>, forms: Map<String, String>): ByteArray {
        require(keys == keys.sorted() && keys.toSet().size == keys.size)
        val blockSize = 16
        val pool = Bytes()
        val blocks = ArrayList<Int>()
        var previous = ""
        for ((i, key) in keys.withIndex()) {
            if (i % blockSize == 0) {
                blocks.add(pool.size)
                pool.byte(key.length)
                for (c in key) pool.byte(c - '\u0900')
            } else {
                var shared = 0
                while (shared < key.length && shared < previous.length && key[shared] == previous[shared]) shared++
                pool.byte(shared).byte(key.length - shared)
                for (j in shared until key.length) pool.byte(key[j] - '\u0900')
            }
            previous = key
        }
        val formIds = Bytes()
        val formOffsets = Bytes()
        val formData = Bytes()
        var formCount = 0
        for ((i, key) in keys.withIndex()) {
            val form = forms[key] ?: continue
            formIds.little(5 + i, 3)
            formOffsets.int(formData.size)
            formData.byte(form.length)
            for (c in form) {
                formData.byte(
                    when (c) {
                        DevanagariScript.ZWNJ -> 0x80
                        DevanagariScript.ZWJ -> 0x81
                        else -> c - '\u0900'
                    },
                )
            }
            formCount++
        }
        val out = Bytes()
        out.int(keys.size).int(blockSize).int(blocks.size).int(pool.size).int(formCount)
        for (b in blocks) out.int(b)
        out.addAll(pool.toByteArray())
        out.addAll(formIds.toByteArray())
        out.addAll(formOffsets.toByteArray())
        out.addAll(formData.toByteArray())
        return out.toByteArray()
    }

    fun topUnigrams(unigramLogProbs: List<Float>, limit: Int): ByteArray {
        val ranked = (5 until unigramLogProbs.size).sortedWith(compareBy({ -unigramLogProbs[it] }, { it })).take(limit)
        val out = Bytes()
        out.int(ranked.size)
        for (id in ranked) out.little(id, 3)
        return out.toByteArray()
    }

    fun file(
        vocabulary: ByteArray,
        words: ByteArray,
        top: ByteArray,
        chars: ByteArray?,
        charOrder: Int,
        vocabularySize: Int,
        layout: Int,
        order: Int,
        meta: String = "{}",
        extra: List<Pair<String, ByteArray>> = emptyList(),
    ): ByteArray {
        val sections = ArrayList<Pair<String, ByteArray>>()
        sections.add("VOCB" to vocabulary)
        sections.add("NGRM" to words)
        sections.add("TOPU" to top)
        if (chars != null) sections.add("CHRM" to chars)
        sections.add("META" to meta.encodeToByteArray())
        sections.addAll(extra)
        val tail = Bytes()
        tail.int(vocabularySize).byte(if (chars != null) charOrder else 0).byte(0).byte(0).byte(0).int(sections.size)
        var offset = 28 + 12 * sections.size
        for ((tag, blob) in sections) {
            tail.addAll(tag.encodeToByteArray())
            tail.int(offset).int(blob.size)
            offset += blob.size
        }
        for ((_, blob) in sections) tail.addAll(blob)
        val body = tail.toByteArray()
        val out = Bytes()
        out.addAll("AKLM".encodeToByteArray())
        out.little(1, 2).byte(layout).byte(order).int(offset).int(crc32(body))
        out.addAll(body)
        return out.toByteArray()
    }

    /** CRC-32 computed bit by bit, on purpose not the table code of the reader. */
    fun crc32(data: ByteArray): Int {
        var crc = -1
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1 }
        }
        return crc.inv()
    }

    /** Stores a new checksum after [data] was changed on purpose. */
    fun reseal(data: ByteArray): ByteArray {
        val out = data.copyOf()
        val crc = crc32(out.copyOfRange(16, out.size))
        for (i in 0 until 4) out[12 + i] = (crc ushr (8 * i)).toByte()
        return out
    }

    private fun compareIds(a: TestNgram, b: TestNgram): Int {
        for (i in a.ids.indices) {
            if (a.ids[i] != b.ids[i]) return a.ids[i].compareTo(b.ids[i])
        }
        return 0
    }

    private fun bytesFor(max: Int): Int =
        if (max < 1 shl 8) 1 else if (max < 1 shl 16) 2 else if (max < 1 shl 24) 3 else 4

    private fun bitsFor(max: Int): Int = maxOf(1, 32 - max.countLeadingZeroBits())

    /** 8 bits: a codebook of the distinct values (at most 256). 16 bits: a grid of step 1/256. */
    private class Coder(values: List<Float>, private val bits: Int, zeroFirst: Boolean) {
        private val book: List<Float>
        private val minimum: Float
        private val step = 1f / 256f

        init {
            val distinct = values.toSet().sorted()
            book = if (zeroFirst) listOf(0f) + distinct.filter { it != 0f } else distinct
            require(bits == 16 || book.size <= 256) { "too many distinct values for 8 bits" }
            val low = minOf(distinct.firstOrNull() ?: 0f, 0f)
            minimum = kotlin.math.floor(low)
        }

        fun encode(value: Float): Int =
            if (bits == 8) book.indexOf(value) else kotlin.math.round((value - minimum) / step).toInt()

        fun table(): ByteArray {
            val out = Bytes()
            if (bits == 8) {
                for (i in 0 until 256) out.int((if (i < book.size) book[i] else 0f).toRawBits())
            } else {
                out.int(minimum.toRawBits()).int(step.toRawBits())
            }
            return out.toByteArray()
        }
    }

    private class BitRows {
        private val out = Bytes()
        private var pending = 0L
        private var bits = 0

        fun put(value: Int, width: Int) {
            pending = pending or (value.toLong() shl bits)
            bits += width
            while (bits >= 8) {
                out.byte((pending and 0xFF).toInt())
                pending = pending ushr 8
                bits -= 8
            }
        }

        fun finish(): ByteArray {
            if (bits > 0) out.byte((pending and 0xFF).toInt())
            repeat(8) { out.byte(0) }
            return out.toByteArray()
        }
    }

    class Bytes {
        private var data = ByteArray(256)
        var size = 0
            private set

        fun byte(value: Int): Bytes {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = value.toByte()
            return this
        }

        fun little(value: Int, width: Int): Bytes {
            for (i in 0 until width) byte(value ushr (8 * i))
            return this
        }

        fun int(value: Int): Bytes = little(value, 4)

        fun addAll(bytes: ByteArray): Bytes {
            for (b in bytes) byte(b.toInt())
            return this
        }

        fun toByteArray(): ByteArray = data.copyOf(size)
    }
}

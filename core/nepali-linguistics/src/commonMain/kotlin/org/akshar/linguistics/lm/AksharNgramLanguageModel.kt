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

/**
 * The Akshar statistical word n-gram model: a backoff model of order 1 to 4 with quantised
 * scores, read in place from the bytes of a file in the AKLM format written by `tools/lm`.
 *
 * The bytes are kept as they are: an array read once, or [AklmBytes] over a memory-mapped file
 * so that the model stays out of the managed heap. Loading validates the header and the CRC-32
 * and builds only a few small decode tables. Lookups allocate nothing. Instances are immutable
 * and may be shared between threads: typing and the voice decoder use one loaded instance.
 *
 * Ids: [NepaliLanguageModel.UNKNOWN] 0, [BEGIN] 1, [END] 2, [NUMBER] 3, [FOREIGN] 4, then the
 * words in code point order. A state holds up to `order - 1` word ids, 21 bits each. [nextState]
 * shortens a state to the longest history the model has continuations for, so two histories that
 * the model cannot tell apart give the same state.
 *
 * Words are expected in the form [NepaliLmText] produces. [wordId] ignores ZWJ and ZWNJ, maps a
 * number to [NUMBER] and a word in Latin letters to [FOREIGN].
 */
class AksharNgramLanguageModel private constructor(
    private val data: AklmBytes,
    private val table: NgramTable,
    private val chars: NgramTable?,
    private val vocabBase: Int,
    private val topBase: Int,
    private val metaOffset: Int,
    private val metaLength: Int,
    /**
     * The weight this model asks for when it is mixed with other models
     * ([AksharMixtureLanguageModel]); 1 when the file does not say. It was fitted on development
     * text against the other packs and is renormalised over the models that are installed.
     */
    val mixtureWeight: Float,
) : NepaliLanguageModel {

    override val order: Int = table.order
    override val vocabularySize: Int = table.symbols
    override val startState: Long = if (order > 1) table.trim((BEGIN + 1).toLong()) else 0L

    /** Number of stored n-grams of order [k] (1..[order]). */
    fun ngramCount(k: Int): Int = if (k in 1..order) table.count(k) else 0

    /** Size of the model file in bytes. */
    val sizeBytes: Int get() = data.size

    /** 1 for byte columns, 2 for bit-packed rows. */
    val layout: Int get() = table.layout

    /** Order of the character model that scores unknown words, 0 when the file has none. */
    val characterOrder: Int get() = chars?.order ?: 0

    /** The build description stored in the file (JSON text). */
    fun metadataJson(): String = ByteArray(metaLength) { data[metaOffset + it] }.decodeToString()

    private val wordCount = int(vocabBase)
    private val blockSize = int(vocabBase + 4)
    private val blockCount = int(vocabBase + 8)
    private val poolLength = int(vocabBase + 12)
    private val formCount = int(vocabBase + 16)
    private val blockTable = vocabBase + 20
    private val pool = blockTable + 4 * blockCount
    private val formIds = pool + poolLength
    private val formOffsets = formIds + 3 * formCount
    private val formData = formOffsets + 4 * formCount
    private val topCount = int(topBase)

    private fun int(offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or ((data[offset + 3].toInt() and 0xFF) shl 24)

    private fun int3(offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16)

    // ---------------------------------------------------------------------------------------------
    // Vocabulary
    // ---------------------------------------------------------------------------------------------

    override fun wordId(word: CharSequence): Int {
        val length = word.length
        if (length == 0) return NepaliLanguageModel.UNKNOWN
        val first = word[0]
        if (!isWordChar(first) && first != DevanagariScript.ZWJ && first != DevanagariScript.ZWNJ) {
            return classId(word)
        }
        var key = word
        for (i in 0 until length) {
            val c = word[i]
            if (c == DevanagariScript.ZWJ || c == DevanagariScript.ZWNJ) {
                key = NepaliLmText.wordKey(word)
                break
            }
            if (c < '\u0900' || c > '\u097F') return NepaliLanguageModel.UNKNOWN
        }
        val size = key.length
        if (size == 0 || blockCount == 0) return NepaliLanguageModel.UNKNOWN
        // The last block whose first key is not above the word.
        var low = 0
        var high = blockCount - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (compareHead(mid, key, size) <= 0) low = mid else high = mid - 1
        }
        var position = pool + int(blockTable + 4 * low)
        val headLength = data[position].toInt() and 0xFF
        var matched = 0
        while (matched < headLength && matched < size && data[position + 1 + matched].toInt() == key[matched] - BASE) {
            matched++
        }
        if (matched == headLength && matched == size) return SPECIAL_COUNT + low * blockSize
        if (matched < headLength && (matched == size || data[position + 1 + matched].toInt() > key[matched] - BASE)) {
            return NepaliLanguageModel.UNKNOWN
        }
        position += 1 + headLength
        val entries = minOf(blockSize, wordCount - low * blockSize)
        for (i in 1 until entries) {
            val shared = data[position].toInt() and 0xFF
            val suffixLength = data[position + 1].toInt() and 0xFF
            val suffix = position + 2
            position = suffix + suffixLength
            if (shared > matched) continue
            if (shared < matched) return NepaliLanguageModel.UNKNOWN
            var j = 0
            var q = matched
            while (j < suffixLength && q < size && data[suffix + j].toInt() == key[q] - BASE) {
                j++
                q++
            }
            if (j == suffixLength) {
                if (q == size) return SPECIAL_COUNT + low * blockSize + i
                matched = q
                continue
            }
            if (q == size || data[suffix + j].toInt() > key[q] - BASE) return NepaliLanguageModel.UNKNOWN
            matched = q
        }
        return NepaliLanguageModel.UNKNOWN
    }

    /** Sign of (first key of [block]) compared with [key]. */
    private fun compareHead(block: Int, key: CharSequence, size: Int): Int {
        val position = pool + int(blockTable + 4 * block)
        val headLength = data[position].toInt() and 0xFF
        val common = minOf(headLength, size)
        for (i in 0 until common) {
            val difference = data[position + 1 + i].toInt() - (key[i] - BASE)
            if (difference != 0) return difference
        }
        return headLength - size
    }

    private fun classId(word: CharSequence): Int {
        if (word[0] == '<') {
            return when (word.toString()) {
                NepaliLmText.NUMBER_TOKEN -> NUMBER
                NepaliLmText.FOREIGN_TOKEN -> FOREIGN
                else -> NepaliLanguageModel.UNKNOWN
            }
        }
        var digits = 0
        var letters = 0
        for (i in 0 until word.length) {
            val c = word[i]
            when {
                NepaliLmText.isDigit(c) -> digits++
                NepaliLmText.isNumberSeparator(c) && digits > 0 -> Unit
                NepaliLmText.isForeignLetter(c) -> letters++
                c == '\'' && letters > 0 -> Unit
                else -> return NepaliLanguageModel.UNKNOWN
            }
        }
        return when {
            digits > 0 && letters == 0 -> NUMBER
            letters > 0 && digits == 0 -> FOREIGN
            else -> NepaliLanguageModel.UNKNOWN
        }
    }

    override fun wordOf(id: Int): String? {
        if (id < SPECIAL_COUNT || id >= vocabularySize) return null
        var low = 0
        var high = formCount - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val value = int3(formIds + 3 * mid)
            if (value < id) {
                low = mid + 1
            } else if (value > id) {
                high = mid - 1
            } else {
                val position = formData + int(formOffsets + 4 * mid)
                val size = data[position].toInt() and 0xFF
                val chars = CharArray(size)
                for (i in 0 until size) chars[i] = decodeChar(data[position + 1 + i].toInt() and 0xFF)
                return chars.concatToString()
            }
        }
        val index = id - SPECIAL_COUNT
        val block = index / blockSize
        var position = pool + int(blockTable + 4 * block)
        val buffer = CharArray(MAX_KEY_LENGTH)
        var size = data[position].toInt() and 0xFF
        for (i in 0 until size) buffer[i] = decodeChar(data[position + 1 + i].toInt() and 0xFF)
        position += 1 + size
        for (i in 0 until index % blockSize) {
            val shared = data[position].toInt() and 0xFF
            val suffixLength = data[position + 1].toInt() and 0xFF
            for (j in 0 until suffixLength) buffer[shared + j] = decodeChar(data[position + 2 + j].toInt() and 0xFF)
            size = shared + suffixLength
            position += 2 + suffixLength
        }
        return buffer.concatToString(0, size)
    }

    private fun decodeChar(code: Int): Char = when (code) {
        0x80 -> DevanagariScript.ZWNJ
        0x81 -> DevanagariScript.ZWJ
        else -> BASE + code
    }

    // ---------------------------------------------------------------------------------------------
    // Scores
    // ---------------------------------------------------------------------------------------------

    override fun logProb(state: Long, wordId: Int): Float {
        val id = if (wordId < 0 || wordId >= vocabularySize) NepaliLanguageModel.UNKNOWN else wordId
        return table.logProb(state, id)
    }

    override fun nextState(state: Long, wordId: Int): Long {
        if (order <= 1) return 0L
        val id = if (wordId < 0 || wordId >= vocabularySize) NepaliLanguageModel.UNKNOWN else wordId
        return table.trim(table.push(state, id))
    }

    override fun logProbEnd(state: Long): Float = table.logProb(state, END)

    /**
     * ln P(spelling of [word] | the word is unknown), the end of the word included: a character
     * n-gram model of Nepali word types. 0 when the file has no character model. ZWJ and ZWNJ are
     * ignored; a character outside the Devanagari block counts as an unknown character.
     */
    fun spellingLogProb(word: CharSequence): Float {
        val model = chars ?: return 0f
        var history = (CHAR_BEGIN + 1).toLong()
        var total = 0f
        for (i in 0 until word.length) {
            val c = word[i]
            if (c == DevanagariScript.ZWJ || c == DevanagariScript.ZWNJ) continue
            var symbol = if (c in '\u0900'..'\u097F') CHAR_FIRST + (c - BASE) else CHAR_UNKNOWN
            if (symbol >= model.symbols) symbol = CHAR_UNKNOWN
            total += model.logProb(history, symbol)
            history = model.push(history, symbol)
        }
        return total + model.logProb(history, CHAR_END)
    }

    override fun unknownWordLogProb(state: Long, word: CharSequence): Float =
        table.logProb(state, NepaliLanguageModel.UNKNOWN) + spellingLogProb(word)

    // ---------------------------------------------------------------------------------------------
    // Prediction
    // ---------------------------------------------------------------------------------------------

    override fun predict(state: Long, limit: Int): List<NepaliWordPrediction> {
        if (limit <= 0) return emptyList()
        val ids = IntArray(limit)
        val scores = FloatArray(limit)
        var found = 0
        // Continuation ranges of the histories already visited (longest first).
        val seenOrder = IntArray(NgramTable.MAX_ORDER)
        val seenLow = IntArray(NgramTable.MAX_ORDER)
        val seenHigh = IntArray(NgramTable.MAX_ORDER)
        var seen = 0
        var backoff = 0f
        var size = NgramTable.historySize(state)
        if (size > order - 1) size = order - 1
        while (size > 0) {
            val node = table.findNode(state, size)
            if (node >= 0) {
                val k = size + 1
                val low = table.begin(size, node)
                val high = table.begin(size, node + 1)
                for (entry in low until high) {
                    val score = backoff + table.logProbAt(k, entry)
                    if (found == limit && score < scores[limit - 1]) continue
                    val word = table.word(k, entry)
                    if (word < SPECIAL_COUNT || isSeen(word, seen, seenOrder, seenLow, seenHigh)) continue
                    found = insert(ids, scores, found, limit, word, score)
                }
                if (high > low) {
                    seenOrder[seen] = k
                    seenLow[seen] = low
                    seenHigh[seen] = high
                    seen++
                }
                backoff += table.logBowAt(size, node)
            }
            size--
        }
        // Unigrams: the stored list is sorted by probability, so the scan can stop early.
        var exhausted = true
        for (i in 0 until topCount) {
            val word = int3(topBase + 4 + 3 * i)
            val score = backoff + table.logProbAt(1, word)
            if (found == limit && score < scores[limit - 1]) {
                exhausted = false
                break
            }
            if (isSeen(word, seen, seenOrder, seenLow, seenHigh)) continue
            found = insert(ids, scores, found, limit, word, score)
        }
        if (exhausted && topCount < wordCount) {
            // Rare: every listed unigram was already a continuation. Look at all of them.
            for (word in SPECIAL_COUNT until vocabularySize) {
                val score = backoff + table.logProbAt(1, word)
                if (found == limit && score < scores[limit - 1]) continue
                if (isSeen(word, seen, seenOrder, seenLow, seenHigh) || contains(ids, found, word)) continue
                found = insert(ids, scores, found, limit, word, score)
            }
        }
        val out = ArrayList<NepaliWordPrediction>(found)
        for (i in 0 until found) {
            val text = wordOf(ids[i]) ?: continue
            out.add(NepaliWordPrediction(ids[i], text, scores[i]))
        }
        return out
    }

    private fun contains(ids: IntArray, found: Int, word: Int): Boolean {
        for (i in 0 until found) if (ids[i] == word) return true
        return false
    }

    private fun isSeen(word: Int, seen: Int, orders: IntArray, lows: IntArray, highs: IntArray): Boolean {
        for (s in 0 until seen) {
            val k = orders[s]
            var low = lows[s]
            var high = highs[s] - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val value = table.word(k, mid)
                if (value < word) low = mid + 1 else if (value > word) high = mid - 1 else return true
            }
        }
        return false
    }

    /** Keeps [ids] and [scores] sorted best first; equal scores are ordered by word id. */
    private fun insert(ids: IntArray, scores: FloatArray, found: Int, limit: Int, word: Int, score: Float): Int {
        var position = found
        while (position > 0 &&
            (scores[position - 1] < score || (scores[position - 1] == score && ids[position - 1] > word))
        ) {
            position--
        }
        if (position >= limit) return found
        val last = if (found < limit) found else limit - 1
        for (i in last downTo position + 1) {
            ids[i] = ids[i - 1]
            scores[i] = scores[i - 1]
        }
        ids[position] = word
        scores[position] = score
        return if (found < limit) found + 1 else found
    }

    companion object {
        /** Id of the sentence start. It is only ever a history, never a predicted word. */
        const val BEGIN: Int = 1

        /** Id of the sentence end; see [NepaliLanguageModel.logProbEnd]. */
        const val END: Int = 2

        /** Id of every number (ASCII or Devanagari digits). */
        const val NUMBER: Int = 3

        /** Id of every word written in Latin letters. */
        const val FOREIGN: Int = 4

        /** Number of ids that are not words; the first word has this id. */
        const val SPECIAL_COUNT: Int = 5

        /** Version of the AKLM format this reader understands. */
        const val FORMAT_VERSION: Int = 1

        /** Value of [layout] for tables stored as byte columns (fastest lookups). */
        const val LAYOUT_COLUMNS: Int = 1

        /** Value of [layout] for tables stored as bit-packed rows (smallest file). */
        const val LAYOUT_BITS: Int = 2

        private const val BASE: Char = '\u0900'
        private const val MAX_KEY_LENGTH = 256
        private const val HEADER_LENGTH = 28
        private const val CHAR_UNKNOWN = 0
        private const val CHAR_BEGIN = 1
        private const val CHAR_END = 2
        private const val CHAR_FIRST = 3

        private fun isWordChar(c: Char): Boolean = c in '\u0900'..'\u0963' || c in '\u0971'..'\u097F'

        /**
         * Reads a model from the complete bytes of an AKLM file. The array is used as it is and must
         * not be changed afterwards.
         *
         * @throws AksharLmFormatException when the bytes are not an undamaged AKLM file of a
         *   version this reader understands. Nothing is returned for a damaged file.
         */
        fun load(bytes: ByteArray): AksharNgramLanguageModel = load(AklmByteArray(bytes))

        /**
         * Reads a model in place from [bytes], for example a memory-mapped file. The checksum
         * pass reads every byte once; [verifyChecksum] false skips it for a file that was
         * verified when it was installed, so that only the pages a lookup touches are read. The
         * header and every section are validated either way.
         *
         * @throws AksharLmFormatException as [load] for an array.
         */
        fun load(bytes: AklmBytes, verifyChecksum: Boolean = true): AksharNgramLanguageModel {
            if (bytes.size < HEADER_LENGTH) throw AksharLmFormatException("file too short")
            if (bytes[0] != 'A'.code.toByte() || bytes[1] != 'K'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() || bytes[3] != 'M'.code.toByte()
            ) {
                throw AksharLmFormatException("not an AKLM file")
            }
            val version = u16(bytes, 4)
            if (version != FORMAT_VERSION) throw AksharLmFormatException("unsupported AKLM version $version")
            if (i32(bytes, 8) != bytes.size) throw AksharLmFormatException("length field does not match the file")
            if (verifyChecksum && Crc32.of(bytes, 16, bytes.size) != i32(bytes, 12)) {
                throw AksharLmFormatException("checksum mismatch")
            }
            val layout = bytes[6].toInt() and 0xFF
            val order = bytes[7].toInt() and 0xFF
            val vocabularySize = i32(bytes, 16)
            val sectionCount = i32(bytes, 24)
            if (sectionCount < 0 || sectionCount > 64 || HEADER_LENGTH + 12L * sectionCount > bytes.size) {
                throw AksharLmFormatException("bad section table")
            }
            var vocab = -1
            var vocabLength = 0
            var ngram = -1
            var ngramLength = 0
            var charOffset = -1
            var charLength = 0
            var top = -1
            var topLength = 0
            var meta = 0
            var metaLength = 0
            var mixtureWeight = 1f
            for (i in 0 until sectionCount) {
                val entry = HEADER_LENGTH + 12 * i
                val offset = i32(bytes, entry + 4)
                val length = i32(bytes, entry + 8)
                if (offset < 0 || length < 0 || offset.toLong() + length > bytes.size) {
                    throw AksharLmFormatException("section runs past the file")
                }
                when (CharArray(4) { (bytes[entry + it].toInt() and 0xFF).toChar() }.concatToString()) {
                    "VOCB" -> { vocab = offset; vocabLength = length }
                    "NGRM" -> { ngram = offset; ngramLength = length }
                    "CHRM" -> { charOffset = offset; charLength = length }
                    "TOPU" -> { top = offset; topLength = length }
                    "META" -> { meta = offset; metaLength = length }
                    "MIXW" -> {
                        if (length != 4) throw AksharLmFormatException("bad mixture weight section")
                        mixtureWeight = Float.fromBits(i32(bytes, offset))
                        if (!(mixtureWeight > 0f) || mixtureWeight.isInfinite()) {
                            throw AksharLmFormatException("bad mixture weight")
                        }
                    }
                }
            }
            if (vocab < 0 || ngram < 0 || top < 0) throw AksharLmFormatException("a required section is missing")
            val table = NgramTable(bytes, ngram, ngramLength)
            if (table.order != order || table.layout != layout || table.symbols != vocabularySize) {
                throw AksharLmFormatException("header and n-gram table disagree")
            }
            val chars = if (charOffset >= 0) NgramTable(bytes, charOffset, charLength) else null
            if (vocabLength < 20 || topLength < 4) throw AksharLmFormatException("section too short")
            val wordCount = i32(bytes, vocab)
            val blockSize = i32(bytes, vocab + 4)
            val blockCount = i32(bytes, vocab + 8)
            val poolLength = i32(bytes, vocab + 12)
            val formCount = i32(bytes, vocab + 16)
            if (wordCount < 0 || wordCount + SPECIAL_COUNT != vocabularySize || blockSize !in 1..256 ||
                blockCount != (wordCount + blockSize - 1) / blockSize || poolLength < 0 || formCount < 0 ||
                20L + 4L * blockCount + poolLength + 7L * formCount > vocabLength
            ) {
                throw AksharLmFormatException("bad vocabulary section")
            }
            val topCount = i32(bytes, top)
            if (topCount < 0 || 4L + 3L * topCount > topLength) throw AksharLmFormatException("bad unigram list")
            return AksharNgramLanguageModel(bytes, table, chars, vocab, top, meta, metaLength, mixtureWeight)
        }

        /** Like [load], but returns null instead of throwing. */
        fun loadOrNull(bytes: ByteArray): AksharNgramLanguageModel? = loadOrNull(AklmByteArray(bytes))

        /** Like [load], but returns null instead of throwing. */
        fun loadOrNull(bytes: AklmBytes, verifyChecksum: Boolean = true): AksharNgramLanguageModel? = try {
            load(bytes, verifyChecksum)
        } catch (_: AksharLmFormatException) {
            null
        }

        private fun u16(b: AklmBytes, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

        private fun i32(b: AklmBytes, o: Int): Int =
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
    }
}

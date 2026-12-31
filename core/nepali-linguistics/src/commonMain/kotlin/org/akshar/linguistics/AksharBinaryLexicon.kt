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

import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Compact, zero-materialization binary lexicon decoder and encoder for the Akshar `AKD1` v1 format.
 *
 * Design goals:
 * - 100% pure Kotlin Multiplatform (zero `java.*` imports or platform APIs).
 * - Zero per-word `String` or [NepaliCoreLexicon.Entry] allocations on [fromBytes]: keeps only
 *   the backing `bytes: ByteArray` and compact `IntArray` block offset tables in RAM.
 * - Sub-millisecond binary search with zero-allocation UTF-8 block-anchor comparison across
 *   word lookup, prefix scan, Romanized loose-key / skeleton indexes, Devanagari phonetic skeleton
 *   index, and multi-word expression (MWE) continuations.
 *
 * All fixed integers are big-endian, varints are unsigned LEB128, and all UTF-8 keys are sorted
 * in ascending unsigned UTF-8 byte order (identical to UTF-16 code-unit order for BMP strings).
 */
class AksharBinaryLexicon private constructor(
    private val bytes: ByteArray,
    val wordCount: Int,
    private val blockSize: Int,
    private val wordDataStart: Int,
    private val wordBlockOffsets: IntArray,
    private val romanSection: BlockSection?,
    private val skeletonSection: BlockSection?,
    private val mweSection: BlockSection?,
    private val devaSkeletonSection: BlockSection?,
    val provenance: String,
    /** Decides the pool order of entries and which entries glide typing may use. */
    private val eligibility: LexiconEligibilityConfig = LexiconEligibilityConfig.DEFAULT,
    sharedWordMetaTable: Lazy<IntArray>? = null,
    private val recognitionTail: TailSection? = null,
) {

    /**
     * The recognition tail: words that are known and nothing more, without a weight, a flags byte,
     * a Roman key or a skeleton key. A word found here is a listed word of the tier
     * [LexiconTier.UNVERIFIED]: text that equals it is left alone, and no feature offers it. It has
     * no word id, so no index, no prefix search and no ranking sees it.
     *
     * The words are stored as a minimal acyclic automaton, which is exact: a string is found when
     * and only when it is one of the words. A character is one label ([tailLabel]). A state is a
     * run of transitions, four bytes each: the label in the high byte, [TAIL_FINAL] when a word
     * ends on this transition, [TAIL_LAST] on the last transition of the state, and in the low 22
     * bits the index of the first transition of the next state (0: no further transition).
     */
    private class TailSection(
        val wordCount: Int,
        /** Byte offset of transition 0 (an unused entry, so that a target of 0 means "none"). */
        val transitionsStart: Int,
        val transitionCount: Int,
        /** Index of the first transition of the start state. */
        val root: Int,
    )

    private class BlockSection(
        val keyCount: Int,
        val dataStart: Int,
        val blockOffsets: IntArray,
    )

    /**
     * The same binary lexicon read with another eligibility configuration. The bytes and the
     * decoded metadata table are shared, not copied.
     */
    internal fun withEligibility(config: LexiconEligibilityConfig): AksharBinaryLexicon {
        if (config == eligibility) return this
        return AksharBinaryLexicon(
            bytes = bytes,
            wordCount = wordCount,
            blockSize = blockSize,
            wordDataStart = wordDataStart,
            wordBlockOffsets = wordBlockOffsets,
            romanSection = romanSection,
            skeletonSection = skeletonSection,
            mweSection = mweSection,
            devaSkeletonSection = devaSkeletonSection,
            provenance = provenance,
            eligibility = config,
            sharedWordMetaTable = wordMetaTableLazy,
            recognitionTail = recognitionTail,
        )
    }

    /** Words of the recognition tail (0 when the file has none). They are not part of [wordCount]. */
    val recognitionTailCount: Int get() = recognitionTail?.wordCount ?: 0

    val romanKeyCount: Int get() = romanSection?.keyCount ?: 0

    val skeletonKeyCount: Int get() = skeletonSection?.keyCount ?: 0

    val mweKeyCount: Int get() = mweSection?.keyCount ?: 0

    val devaSkeletonKeyCount: Int get() = devaSkeletonSection?.keyCount ?: 0

    val byteSize: Int get() = bytes.size

    /**
     * Compact O(1) lookup table packing `(freq shl 8) or flags` per `wordId` (`4 * wordCount` bytes,
     * ~0.52 MB for 136k entries). Built lazily on first posting/prefix query in a single linear pass
     * so posting-list ranking avoids repeated front-coded block decoding.
     */
    private val wordMetaTableLazy: Lazy<IntArray> =
        sharedWordMetaTable ?: lazy(LazyThreadSafetyMode.PUBLICATION) { buildWordMetaTable() }

    private val wordMetaTable: IntArray get() = wordMetaTableLazy.value

    /**
     * Eagerly materializes the compact [wordMetaTable] off the typing path so the first keystroke
     * pays zero lazy-index initialization latency.
     */
    fun warmUpIndexes() {
        wordMetaTable
    }

    private fun buildWordMetaTable(): IntArray {
        val table = IntArray(wordCount)
        val blockCount = wordBlockOffsets.size
        var id = 0
        for (b in 0 until blockCount) {
            var pos = wordDataStart + wordBlockOffsets[b]
            val entriesInBlock = minOf(blockSize, wordCount - b * blockSize)
            for (j in 0 until entriesInBlock) {
                if (j == 0) {
                    val p = readUVarintPacked(bytes, pos)
                    pos = unpackedPos(p) + unpackedValue(p)
                } else {
                    val pShared = readUVarintPacked(bytes, pos)
                    pos = unpackedPos(pShared)
                    val pSuf = readUVarintPacked(bytes, pos)
                    pos = unpackedPos(pSuf) + unpackedValue(pSuf)
                }
                val freq = readUInt16BE(bytes, pos).coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
                val flags = bytes[pos + 2].toInt() and 0xFF
                pos += 3
                table[id++] = (freq shl 8) or flags
            }
        }
        return table
    }

    /** `true` when [word] (canonical Devanagari) is in the word table or in the recognition tail. */
    operator fun contains(word: String): Boolean = wordId(word) >= 0 || inRecognitionTail(word)

    /** `true` when the word table has a record (weight and flags) for [word]. */
    internal fun hasRecord(word: String): Boolean = wordId(word) >= 0

    /** `true` when [word] is a word of the recognition tail: known, without a weight, never offered. */
    fun inRecognitionTail(word: String): Boolean {
        val tail = recognitionTail ?: return false
        if (word.isEmpty()) return false
        return tailContains(tail, canonicalIfNeeded(word))
    }

    private fun tailContains(tail: TailSection, word: String): Boolean {
        var state = tail.root
        var ends = false
        for (ch in word) {
            val label = tailLabel(ch)
            if (label < 0 || state <= 0) return false
            var at = state
            while (true) {
                if (at >= tail.transitionCount) return false
                val transition = readInt32BE(bytes, tail.transitionsStart + 4 * at)
                if ((transition ushr 24) == label) {
                    ends = (transition and TAIL_FINAL) != 0
                    state = transition and TAIL_TARGET_MASK
                    break
                }
                if ((transition and TAIL_LAST) != 0) return false
                at++
            }
        }
        return ends
    }

    /** Returns the `0`-based word id of [word], or `-1` if absent. */
    fun wordId(word: String): Int {
        if (word.isEmpty() || wordCount == 0) return -1
        val canonical = canonicalIfNeeded(word)
        val qBuf = borrowScratch(canonical.length * 3)
        return try {
            val qLen = encodeUtf8Into(canonical, qBuf)
            findWordIdUtf8(qBuf, qLen)
        } finally {
            returnScratch(qBuf)
        }
    }

    /**
     * Up to [limit] entries that [LexiconFeature.GLIDE_TYPING] may produce, ordered by class and
     * then by weight: ordinary candidates first by weight, penalized candidates after them. Entries
     * glide typing must never produce are left out (offensive words unless [allowOffensive]).
     *
     * In a large lexicon the ordinary entries alone exceed any practical [limit], so no penalized
     * entry is ever returned. Swipe typing therefore takes its vocabulary from [swipeEntries].
     * Uses O(wordCount) bucket counting over [wordMetaTable] so only selected words are decoded.
     */
    fun topEntries(limit: Int, allowOffensive: Boolean = false): List<NepaliCoreLexicon.Entry> {
        val maxFreq = AksharDictionaryLoader.MAX_FREQUENCY
        // Score offset per flags byte: -1 never produced, 0 penalized, maxFreq ordinary.
        val offsets = IntArray(256) { flags ->
            when (eligibility.of(LexiconFeature.GLIDE_TYPING, flags, allowOffensive).use) {
                CandidateUse.NORMAL -> maxFreq
                CandidateUse.PENALIZED -> 0
                else -> -1
            }
        }
        return selectByScore(limit, maxFreq * 2) { freq, flags ->
            val offset = offsets[flags]
            if (offset < 0) -1 else freq + offset
        }
    }

    /**
     * The entries swipe typing can decode, chosen by what each entry is and not by its place in a
     * count: every entry [LexiconFeature.GLIDE_TYPING] may produce (ordinary or penalized) whose
     * weight is at least [minFrequency]. They come by weight, an ordinary entry before a penalized
     * one of the same weight. [limit] only bounds memory: when it binds, the entries left out are
     * the ones with the least weight, whatever their tier.
     */
    fun swipeEntries(
        limit: Int,
        minFrequency: Int,
        allowOffensive: Boolean = false,
    ): List<NepaliCoreLexicon.Entry> {
        // Tie-break bit per flags byte: -1 never produced, 0 penalized, 1 ordinary.
        val bits = IntArray(256) { flags ->
            when (eligibility.of(LexiconFeature.GLIDE_TYPING, flags, allowOffensive).use) {
                CandidateUse.NORMAL -> 1
                CandidateUse.PENALIZED -> 0
                else -> -1
            }
        }
        return selectByScore(limit, AksharDictionaryLoader.MAX_FREQUENCY * 2 + 1) { freq, flags ->
            val bit = bits[flags]
            if (bit < 0 || freq < minFrequency) -1 else freq * 2 + bit
        }
    }

    /**
     * The [limit] entries with the highest [score] (0..[maxScore]; negative leaves the entry out),
     * best first, entries of one score in word table order. O(wordCount) bucket counting over
     * [wordMetaTable], so only the selected words are decoded.
     */
    private inline fun selectByScore(
        limit: Int,
        maxScore: Int,
        score: (freq: Int, flags: Int) -> Int,
    ): List<NepaliCoreLexicon.Entry> {
        if (limit <= 0 || wordCount == 0) return emptyList()
        val meta = wordMetaTable
        val cap = minOf(limit, wordCount)
        val maxFreq = AksharDictionaryLoader.MAX_FREQUENCY
        val counts = IntArray(maxScore + 1)
        var totalMatching = 0
        for (id in 0 until wordCount) {
            val packed = meta[id]
            val s = score((packed ushr 8).coerceIn(1, maxFreq), packed and 0xFF)
            if (s >= 0) {
                counts[s]++
                totalMatching++
            }
        }
        if (totalMatching == 0) return emptyList()
        val take = minOf(cap, totalMatching)
        var remaining = take
        var minScore = maxScore
        while (minScore > 0 && remaining > counts[minScore]) {
            remaining -= counts[minScore]
            minScore--
        }
        val offsets = IntArray(maxScore + 1)
        var cursor = 0
        for (s in maxScore downTo minScore) {
            offsets[s] = cursor
            cursor += if (s > minScore) counts[s] else remaining
        }
        val selectedIds = IntArray(take)
        var tiesAllowed = remaining
        for (id in 0 until wordCount) {
            val packed = meta[id]
            val s = score((packed ushr 8).coerceIn(1, maxFreq), packed and 0xFF)
            if (s < 0) continue
            if (s > minScore) {
                selectedIds[offsets[s]++] = id
            } else if (s == minScore && tiesAllowed > 0) {
                selectedIds[offsets[s]++] = id
                tiesAllowed--
            }
        }
        val selected = ArrayList<NepaliCoreLexicon.Entry>(take)
        val scratch = borrowScratch()
        try {
            for (i in 0 until take) {
                selected.add(decodeEntryWithScratch(selectedIds[i], scratch))
            }
        } finally {
            returnScratch(scratch)
        }
        return selected
    }

    /** The flags byte of [word], or -1 when the word table does not have it. Allocates no entry. */
    internal fun flagsOf(word: String): Int {
        val id = wordId(word)
        if (id >= 0) return unpackMetaFlags(readWordMetaPacked(id))
        return if (inRecognitionTail(word)) RECOGNITION_TAIL_FLAGS else -1
    }

    /** Returns the decoded [NepaliCoreLexicon.Entry] for [word], or `null` if absent. */
    fun entry(word: String): NepaliCoreLexicon.Entry? {
        if (word.isEmpty() || wordCount == 0) return null
        val canonical = canonicalIfNeeded(word)
        val qBuf = borrowScratch(canonical.length * 3)
        val id = try {
            val qLen = encodeUtf8Into(canonical, qBuf)
            findWordIdUtf8(qBuf, qLen)
        } finally {
            returnScratch(qBuf)
        }
        if (id < 0) {
            val tail = recognitionTail ?: return null
            if (!tailContains(tail, canonical)) return null
            return NepaliCoreLexicon.Entry(canonical, RECOGNITION_TAIL_WEIGHT, emptyList(), RECOGNITION_TAIL_FLAGS)
        }
        val meta = readWordMetaPacked(id)
        val freq = unpackMetaFreq(meta)
        val flags = unpackMetaFlags(meta)
        return NepaliCoreLexicon.Entry(canonical, freq, emptyList(), flags)
    }

    /** Decodes and returns the [NepaliCoreLexicon.Entry] at [wordId]. */
    fun entryAt(wordId: Int): NepaliCoreLexicon.Entry {
        if (wordId < 0 || wordId >= wordCount) {
            throw IndexOutOfBoundsException("wordId $wordId out of bounds for wordCount $wordCount")
        }
        val blockIdx = wordId / blockSize
        val targetJ = wordId % blockSize
        if (targetJ == 0) {
            var pos = wordDataStart + wordBlockOffsets[blockIdx]
            val p = readUVarintPacked(bytes, pos)
            val len = unpackedValue(p)
            pos = unpackedPos(p)
            if (len < 0 || pos + len > bytes.size) {
                throw IllegalArgumentException("Corrupt AKD1 word entry at block $blockIdx")
            }
            val metaPos = pos + len
            if (metaPos + 3 > bytes.size) {
                throw IllegalArgumentException("Truncated AKD1 word metadata at wordId $wordId")
            }
            val freq = readUInt16BE(bytes, metaPos).coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
            val flags = bytes[metaPos + 2].toInt() and 0xFF
            return NepaliCoreLexicon.Entry(bytes.decodeToString(pos, metaPos), freq, emptyList(), flags)
        }
        val scratch = borrowScratch()
        return try {
            decodeEntryWithScratch(wordId, scratch)
        } finally {
            returnScratch(scratch)
        }
    }

    private fun decodeEntryWithScratch(wordId: Int, scratch: ByteArray): NepaliCoreLexicon.Entry {
        val blockIdx = wordId / blockSize
        val targetJ = wordId % blockSize
        var pos = wordDataStart + wordBlockOffsets[blockIdx]
        if (targetJ == 0) {
            val p = readUVarintPacked(bytes, pos)
            val len = unpackedValue(p)
            pos = unpackedPos(p)
            if (len < 0 || pos + len > bytes.size) {
                throw IllegalArgumentException("Corrupt AKD1 word entry at block $blockIdx")
            }
            val metaPos = pos + len
            if (metaPos + 3 > bytes.size) {
                throw IllegalArgumentException("Truncated AKD1 word metadata at wordId $wordId")
            }
            val freq = readUInt16BE(bytes, metaPos).coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
            val flags = bytes[metaPos + 2].toInt() and 0xFF
            return NepaliCoreLexicon.Entry(bytes.decodeToString(pos, metaPos), freq, emptyList(), flags)
        }
        var buf = scratch
        var curLen = 0
        for (j in 0..targetJ) {
            if (j == 0) {
                val p = readUVarintPacked(bytes, pos)
                val len = unpackedValue(p)
                pos = unpackedPos(p)
                if (len < 0 || pos + len > bytes.size) {
                    throw IllegalArgumentException("Corrupt AKD1 word entry at block $blockIdx")
                }
                if (len > buf.size) buf = ByteArray(maxOf(len, buf.size * 2))
                bytes.copyInto(buf, 0, pos, pos + len)
                curLen = len
                pos += len
            } else {
                val pShared = readUVarintPacked(bytes, pos)
                val shared = unpackedValue(pShared)
                pos = unpackedPos(pShared)
                val pSuf = readUVarintPacked(bytes, pos)
                val sufLen = unpackedValue(pSuf)
                pos = unpackedPos(pSuf)
                if (shared < 0 || shared > curLen || sufLen < 0 || pos + sufLen > bytes.size) {
                    throw IllegalArgumentException("Corrupt AKD1 front-coded word at block $blockIdx entry $j")
                }
                val newLen = shared + sufLen
                if (newLen > buf.size) {
                    buf = buf.copyOf(maxOf(newLen, buf.size * 2))
                }
                bytes.copyInto(buf, shared, pos, pos + sufLen)
                curLen = newLen
                pos += sufLen
            }
            if (j == targetJ) {
                if (pos + 3 > bytes.size) {
                    throw IllegalArgumentException("Truncated AKD1 word metadata at wordId $wordId")
                }
                val freq = readUInt16BE(bytes, pos).coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
                val flags = bytes[pos + 2].toInt() and 0xFF
                return NepaliCoreLexicon.Entry(buf.decodeToString(0, curLen), freq, emptyList(), flags)
            }
            pos += 3
        }
        throw IllegalStateException("Unreachable wordId $wordId")
    }

    /**
     * Returns up to [limit] entries whose word starts with [prefix], ranked by
     * rank class (ordinary candidates before penalized and unverified entries), then descending
     * weight, then ascending word.
     */
    fun wordsWithPrefix(prefix: String, limit: Int = 16): List<NepaliCoreLexicon.Entry> {
        if (prefix.isEmpty() || limit <= 0 || wordCount == 0) return emptyList()
        val canonicalPrefix = canonicalIfNeeded(prefix)
        val scratch = borrowScratch(canonicalPrefix.length * 3)
        return try {
            val pLen = encodeUtf8Into(canonicalPrefix, scratch)
            val startBlock = findFirstPrefixBlock(wordDataStart, wordBlockOffsets, scratch, pLen)
            val cap = minOf(limit, wordCount)
            var bestMeta = LongArray(minOf(cap, 64))
            var bestSize = 0
            var worstPacked = Long.MAX_VALUE
            val blockCount = wordBlockOffsets.size

            outer@ for (b in startBlock until blockCount) {
                var pos = wordDataStart + wordBlockOffsets[b]
                val entriesInBlock = minOf(blockSize, wordCount - b * blockSize)
                val baseWordId = b * blockSize
                var matchLen = 0
                for (j in 0 until entriesInBlock) {
                    val matched: Boolean
                    if (j == 0) {
                        val p = readUVarintPacked(bytes, pos)
                        val len = unpackedValue(p)
                        pos = unpackedPos(p)
                        var m = 0
                        val minLen = minOf(len, pLen)
                        while (m < minLen && bytes[pos + m] == scratch[m]) m++
                        matchLen = m
                        if (m == pLen) {
                            matched = true
                        } else if (m < minLen && (bytes[pos + m].toInt() and 0xFF) > (scratch[m].toInt() and 0xFF)) {
                            break@outer
                        } else {
                            matched = false
                        }
                        pos += len
                    } else {
                        val pShared = readUVarintPacked(bytes, pos)
                        val shared = unpackedValue(pShared)
                        pos = unpackedPos(pShared)
                        val pSuf = readUVarintPacked(bytes, pos)
                        val sufLen = unpackedValue(pSuf)
                        pos = unpackedPos(pSuf)
                        if (matchLen == pLen) {
                            if (shared >= pLen) {
                                matched = true
                            } else {
                                break@outer
                            }
                        } else if (shared > matchLen) {
                            matched = false
                        } else if (shared < matchLen) {
                            break@outer
                        } else {
                            var k = 0
                            val remP = pLen - shared
                            val minRem = minOf(sufLen, remP)
                            while (k < minRem && bytes[pos + k] == scratch[shared + k]) k++
                            matchLen = shared + k
                            if (matchLen == pLen) {
                                matched = true
                            } else if (k < minRem &&
                                (bytes[pos + k].toInt() and 0xFF) > (scratch[shared + k].toInt() and 0xFF)
                            ) {
                                break@outer
                            } else {
                                matched = false
                            }
                        }
                        pos += sufLen
                    }
                    if (matched) {
                        val freq = readUInt16BE(bytes, pos).coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
                        val flags = bytes[pos + 2].toInt() and 0xFF
                        val packed = packRankedMeta(eligibility.rankClass(flags), freq, baseWordId + j)
                        if (packed < worstPacked) {
                            if (bestSize == bestMeta.size && bestSize < cap) {
                                bestMeta = bestMeta.copyOf(minOf(bestMeta.size * 2, cap))
                            }
                            bestSize = insertRankedMeta(bestMeta, bestSize, cap, packed)
                            if (bestSize == cap) worstPacked = bestMeta[cap - 1]
                        }
                    }
                    pos += 3
                }
            }
            if (bestSize == 0) {
                emptyList()
            } else {
                val out = ArrayList<NepaliCoreLexicon.Entry>(bestSize)
                for (i in 0 until bestSize) {
                    out.add(decodeEntryWithScratch((bestMeta[i] and 0xFFFFFFFFL).toInt(), scratch))
                }
                out
            }
        } finally {
            returnScratch(scratch)
        }
    }

    /** Exact lookup in the Romanized loose-key posting index, top [limit] by rank class, weight and word. */
    fun lookupRomanLooseKey(looseKey: String, limit: Int = 64): List<NepaliCoreLexicon.Entry> {
        val sec = romanSection ?: return emptyList()
        return lookupPostingSection(sec, looseKey, limit)
    }

    /** Exact lookup in the Romanized consonant-skeleton posting index, top [limit] by rank class, weight and word. */
    fun lookupRomanSkeleton(skeleton: String, limit: Int = 64): List<NepaliCoreLexicon.Entry> {
        val sec = skeletonSection ?: return emptyList()
        return lookupPostingSection(sec, skeleton, limit)
    }

    /** Prefix lookup over Romanized loose keys, top [limit] entries by rank class, weight and word. */
    fun romanPrefixEntries(looseKeyPrefix: String, limit: Int = 16): List<NepaliCoreLexicon.Entry> =
        romanPrefixEntriesInternal(looseKeyPrefix, limit, strictlyLonger = false)

    internal fun romanPrefixEntriesInternal(
        looseKeyPrefix: String,
        limit: Int,
        strictlyLonger: Boolean,
    ): List<NepaliCoreLexicon.Entry> {
        val sec = romanSection ?: return emptyList()
        if (looseKeyPrefix.isEmpty() || limit <= 0 || sec.keyCount == 0 || wordCount == 0) return emptyList()
        val scratch = borrowScratch(looseKeyPrefix.length * 3)
        return try {
            val pLen = encodeUtf8Into(looseKeyPrefix, scratch)
            val startBlock = findFirstPrefixBlock(sec.dataStart, sec.blockOffsets, scratch, pLen)
            val metaTable = wordMetaTable
            val cap = minOf(limit, wordCount)
            var bestMeta = LongArray(minOf(cap, 64))
            var bestSize = 0
            var worstPacked = Long.MAX_VALUE
            val blockCount = sec.blockOffsets.size

            outer@ for (b in startBlock until blockCount) {
                var pos = sec.dataStart + sec.blockOffsets[b]
                val entriesInBlock = minOf(blockSize, sec.keyCount - b * blockSize)
                var matchLen = 0
                for (j in 0 until entriesInBlock) {
                    val curLen: Int
                    val matched: Boolean
                    if (j == 0) {
                        val p = readUVarintPacked(bytes, pos)
                        val len = unpackedValue(p)
                        pos = unpackedPos(p)
                        curLen = len
                        var m = 0
                        val minLen = minOf(len, pLen)
                        while (m < minLen && bytes[pos + m] == scratch[m]) m++
                        matchLen = m
                        if (m == pLen) {
                            matched = true
                        } else if (m < minLen && (bytes[pos + m].toInt() and 0xFF) > (scratch[m].toInt() and 0xFF)) {
                            break@outer
                        } else {
                            matched = false
                        }
                        pos += len
                    } else {
                        val pShared = readUVarintPacked(bytes, pos)
                        val shared = unpackedValue(pShared)
                        pos = unpackedPos(pShared)
                        val pSuf = readUVarintPacked(bytes, pos)
                        val sufLen = unpackedValue(pSuf)
                        pos = unpackedPos(pSuf)
                        curLen = shared + sufLen
                        if (matchLen == pLen) {
                            if (shared >= pLen) {
                                matched = true
                            } else {
                                break@outer
                            }
                        } else if (shared > matchLen) {
                            matched = false
                        } else if (shared < matchLen) {
                            break@outer
                        } else {
                            var k = 0
                            val remP = pLen - shared
                            val minRem = minOf(sufLen, remP)
                            while (k < minRem && bytes[pos + k] == scratch[shared + k]) k++
                            matchLen = shared + k
                            if (matchLen == pLen) {
                                matched = true
                            } else if (k < minRem &&
                                (bytes[pos + k].toInt() and 0xFF) > (scratch[shared + k].toInt() and 0xFF)
                            ) {
                                break@outer
                            } else {
                                matched = false
                            }
                        }
                        pos += sufLen
                    }

                    val pCount = readUVarintPacked(bytes, pos)
                    val postingCount = unpackedValue(pCount)
                    pos = unpackedPos(pCount)

                    if (!matched || (strictlyLonger && curLen <= pLen)) {
                        pos = skipUVarints(pos, postingCount)
                        continue
                    }

                    var wordId = 0
                    for (pIdx in 0 until postingCount) {
                        val pd = readUVarintPacked(bytes, pos)
                        val delta = unpackedValue(pd)
                        pos = unpackedPos(pd)
                        wordId = if (pIdx == 0) delta else wordId + delta
                        if (wordId in 0 until wordCount) {
                            val packedWord = metaTable[wordId]
                            val freq = packedWord ushr 8
                            val flags = packedWord and 0xFF
                            val ranked = packRankedMeta(eligibility.rankClass(flags), freq, wordId)
                            if (ranked >= worstPacked) continue
                            var duplicate = false
                            for (k in 0 until bestSize) {
                                if ((bestMeta[k] and 0xFFFFFFFFL).toInt() == wordId) {
                                    duplicate = true
                                    break
                                }
                            }
                            if (!duplicate) {
                                if (bestSize == bestMeta.size && bestSize < cap) {
                                    bestMeta = bestMeta.copyOf(minOf(bestMeta.size * 2, cap))
                                }
                                bestSize = insertRankedMeta(bestMeta, bestSize, cap, ranked)
                                if (bestSize == cap) worstPacked = bestMeta[cap - 1]
                            }
                        }
                    }
                }
            }
            if (bestSize == 0) {
                emptyList()
            } else {
                val out = ArrayList<NepaliCoreLexicon.Entry>(bestSize)
                for (i in 0 until bestSize) {
                    out.add(decodeEntryWithScratch((bestMeta[i] and 0xFFFFFFFFL).toInt(), scratch))
                }
                out
            }
        } finally {
            returnScratch(scratch)
        }
    }

    /** Exact lookup in the Devanagari phonetic-skeleton posting index, top [limit] by rank class, weight and word. */
    fun lookupDevanagariSkeleton(skeleton: String, limit: Int = 64): List<NepaliCoreLexicon.Entry> {
        val sec = devaSkeletonSection ?: return emptyList()
        return lookupPostingSection(sec, skeleton, limit)
    }

    /** Returns multi-word expression (MWE) next-word continuations following [firstWord], strongest first. */
    fun mweNextWords(firstWord: String, limit: Int = 8): List<Pair<String, Int>> {
        val sec = mweSection ?: return emptyList()
        if (firstWord.isEmpty() || limit <= 0 || sec.keyCount == 0) return emptyList()
        val canonical = canonicalIfNeeded(firstWord)
        val scratch = borrowScratch(canonical.length * 3)
        return try {
            val qLen = encodeUtf8Into(canonical, scratch)
            val blockIdx = findCandidateBlock(sec.dataStart, sec.blockOffsets, scratch, qLen)
            if (blockIdx < 0) return emptyList()

            var pos = sec.dataStart + sec.blockOffsets[blockIdx]
            val entriesInBlock = minOf(blockSize, sec.keyCount - blockIdx * blockSize)
            var matchLen = 0

            for (j in 0 until entriesInBlock) {
                val cmp: Int
                if (j == 0) {
                    val p = readUVarintPacked(bytes, pos)
                    val len = unpackedValue(p)
                    pos = unpackedPos(p)
                    var m = 0
                    val minLen = minOf(len, qLen)
                    while (m < minLen && bytes[pos + m] == scratch[m]) m++
                    matchLen = m
                    cmp = when {
                        m == len && m == qLen -> 0
                        m == qLen -> 1
                        m < minLen && (bytes[pos + m].toInt() and 0xFF) > (scratch[m].toInt() and 0xFF) -> 1
                        else -> -1
                    }
                    pos += len
                } else {
                    val pShared = readUVarintPacked(bytes, pos)
                    val shared = unpackedValue(pShared)
                    pos = unpackedPos(pShared)
                    val pSuf = readUVarintPacked(bytes, pos)
                    val sufLen = unpackedValue(pSuf)
                    pos = unpackedPos(pSuf)
                    cmp = when {
                        shared > matchLen -> -1
                        shared < matchLen -> 1
                        else -> {
                            var k = 0
                            val remQ = qLen - shared
                            val minRem = minOf(sufLen, remQ)
                            while (k < minRem && bytes[pos + k] == scratch[shared + k]) k++
                            matchLen = shared + k
                            when {
                                k == sufLen && k == remQ -> 0
                                k == remQ -> 1
                                k < minRem &&
                                    (bytes[pos + k].toInt() and 0xFF) > (scratch[shared + k].toInt() and 0xFF) -> 1
                                else -> -1
                            }
                        }
                    }
                    pos += sufLen
                }

                val pCount = readUVarintPacked(bytes, pos)
                val targetCount = unpackedValue(pCount)
                pos = unpackedPos(pCount)

                if (cmp == 0) {
                    val targets = ArrayList<Pair<String, Int>>(targetCount)
                    for (t in 0 until targetCount) {
                        val pLen = readUVarintPacked(bytes, pos)
                        val tLen = unpackedValue(pLen)
                        pos = unpackedPos(pLen)
                        val targetWord = bytes.decodeToString(pos, pos + tLen)
                        pos += tLen
                        val weight = bytes[pos++].toInt() and 0xFF
                        targets.add(targetWord to weight)
                    }
                    targets.sortWith(
                        Comparator { a, b ->
                            val wCmp = b.second.compareTo(a.second)
                            if (wCmp != 0) wCmp else a.first.compareTo(b.first)
                        },
                    )
                    return if (targets.size > limit) targets.subList(0, limit).toList() else targets
                }
                if (cmp > 0) return emptyList()

                // Skip targets for this non-matching key.
                for (t in 0 until targetCount) {
                    val pLen = readUVarintPacked(bytes, pos)
                    val tLen = unpackedValue(pLen)
                    pos = unpackedPos(pLen) + tLen + 1
                }
            }
            emptyList()
        } finally {
            returnScratch(scratch)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Internal binary search and decoding primitives

    private fun findWordIdUtf8(queryUtf8: ByteArray, queryLen: Int): Int {
        val blockCount = wordBlockOffsets.size
        if (blockCount == 0) return -1
        var lo = 0
        var hi = blockCount - 1
        var blockIdx = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareBlockAnchor(wordDataStart + wordBlockOffsets[mid], queryUtf8, queryLen)
            if (cmp == 0) return mid * blockSize
            if (cmp < 0) {
                blockIdx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (blockIdx < 0) return -1

        var pos = wordDataStart + wordBlockOffsets[blockIdx]
        val entriesInBlock = minOf(blockSize, wordCount - blockIdx * blockSize)
        var matchLen = 0
        for (j in 0 until entriesInBlock) {
            if (j == 0) {
                val p = readUVarintPacked(bytes, pos)
                val len = unpackedValue(p)
                pos = unpackedPos(p)
                var m = 0
                val minLen = minOf(len, queryLen)
                while (m < minLen && bytes[pos + m] == queryUtf8[m]) m++
                matchLen = m
                pos += len + 3
            } else {
                val pShared = readUVarintPacked(bytes, pos)
                val shared = unpackedValue(pShared)
                pos = unpackedPos(pShared)
                val pSuf = readUVarintPacked(bytes, pos)
                val sufLen = unpackedValue(pSuf)
                pos = unpackedPos(pSuf)
                if (shared < matchLen) return -1
                if (shared == matchLen) {
                    var k = 0
                    val remQ = queryLen - shared
                    val minRem = minOf(sufLen, remQ)
                    while (k < minRem && bytes[pos + k] == queryUtf8[shared + k]) k++
                    matchLen = shared + k
                    if (k == sufLen && k == remQ) return blockIdx * blockSize + j
                    if (k == remQ) return -1
                    if (k < minRem && (bytes[pos + k].toInt() and 0xFF) > (queryUtf8[shared + k].toInt() and 0xFF)) {
                        return -1
                    }
                }
                pos += sufLen + 3
            }
        }
        return -1
    }

    private fun lookupPostingSection(
        sec: BlockSection,
        queryKey: String,
        limit: Int,
    ): List<NepaliCoreLexicon.Entry> {
        if (queryKey.isEmpty() || limit <= 0 || sec.keyCount == 0 || wordCount == 0) return emptyList()
        val scratch = borrowScratch(queryKey.length * 3)
        return try {
            val qLen = encodeUtf8Into(queryKey, scratch)
            val blockIdx = findCandidateBlock(sec.dataStart, sec.blockOffsets, scratch, qLen)
            if (blockIdx < 0) return emptyList()

            var pos = sec.dataStart + sec.blockOffsets[blockIdx]
            val entriesInBlock = minOf(blockSize, sec.keyCount - blockIdx * blockSize)
            var matchLen = 0

            for (j in 0 until entriesInBlock) {
                val cmp: Int
                if (j == 0) {
                    val p = readUVarintPacked(bytes, pos)
                    val len = unpackedValue(p)
                    pos = unpackedPos(p)
                    var m = 0
                    val minLen = minOf(len, qLen)
                    while (m < minLen && bytes[pos + m] == scratch[m]) m++
                    matchLen = m
                    cmp = when {
                        m == len && m == qLen -> 0
                        m == qLen -> 1
                        m < minLen && (bytes[pos + m].toInt() and 0xFF) > (scratch[m].toInt() and 0xFF) -> 1
                        else -> -1
                    }
                    pos += len
                } else {
                    val pShared = readUVarintPacked(bytes, pos)
                    val shared = unpackedValue(pShared)
                    pos = unpackedPos(pShared)
                    val pSuf = readUVarintPacked(bytes, pos)
                    val sufLen = unpackedValue(pSuf)
                    pos = unpackedPos(pSuf)
                    cmp = when {
                        shared > matchLen -> -1
                        shared < matchLen -> 1
                        else -> {
                            var k = 0
                            val remQ = qLen - shared
                            val minRem = minOf(sufLen, remQ)
                            while (k < minRem && bytes[pos + k] == scratch[shared + k]) k++
                            matchLen = shared + k
                            when {
                                k == sufLen && k == remQ -> 0
                                k == remQ -> 1
                                k < minRem &&
                                    (bytes[pos + k].toInt() and 0xFF) > (scratch[shared + k].toInt() and 0xFF) -> 1
                                else -> -1
                            }
                        }
                    }
                    pos += sufLen
                }

                val pCount = readUVarintPacked(bytes, pos)
                val postingCount = unpackedValue(pCount)
                pos = unpackedPos(pCount)

                if (cmp == 0) {
                    if (postingCount == 0) return emptyList()
                    if (postingCount == 1) {
                        val pd = readUVarintPacked(bytes, pos)
                        val wordId = unpackedValue(pd)
                        return if (wordId in 0 until wordCount) {
                            listOf(decodeEntryWithScratch(wordId, scratch))
                        } else {
                            emptyList()
                        }
                    }
                    val cap = minOf(postingCount, limit)
                    var bestMeta = LongArray(minOf(cap, 64))
                    var bestSize = 0
                    var worstPacked = Long.MAX_VALUE
                    var wordId = 0
                    val metaTable = wordMetaTable
                    for (pIdx in 0 until postingCount) {
                        val pd = readUVarintPacked(bytes, pos)
                        val delta = unpackedValue(pd)
                        pos = unpackedPos(pd)
                        wordId = if (pIdx == 0) delta else wordId + delta
                        if (wordId in 0 until wordCount) {
                            val packedWord = metaTable[wordId]
                            val freq = packedWord ushr 8
                            val flags = packedWord and 0xFF
                            val ranked = packRankedMeta(eligibility.rankClass(flags), freq, wordId)
                            if (ranked < worstPacked) {
                                if (bestSize == bestMeta.size && bestSize < cap) {
                                    bestMeta = bestMeta.copyOf(minOf(bestMeta.size * 2, cap))
                                }
                                bestSize = insertRankedMeta(bestMeta, bestSize, cap, ranked)
                                if (bestSize == cap) worstPacked = bestMeta[cap - 1]
                            }
                        }
                    }
                    if (bestSize == 0) return emptyList()
                    val out = ArrayList<NepaliCoreLexicon.Entry>(bestSize)
                    for (i in 0 until bestSize) {
                        out.add(decodeEntryWithScratch((bestMeta[i] and 0xFFFFFFFFL).toInt(), scratch))
                    }
                    return out
                }
                if (cmp > 0) return emptyList()
                pos = skipUVarints(pos, postingCount)
            }
            emptyList()
        } finally {
            returnScratch(scratch)
        }
    }

    /** Largest block index whose anchor is `<= queryUtf8[0..queryLen)`, or `-1` if all anchors are greater. */
    private fun findCandidateBlock(dataStart: Int, blockOffsets: IntArray, queryUtf8: ByteArray, queryLen: Int): Int {
        var lo = 0
        var hi = blockOffsets.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareBlockAnchor(dataStart + blockOffsets[mid], queryUtf8, queryLen)
            if (cmp <= 0) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    /** First block index that could contain a key starting with `prefixUtf8[0..prefixLen)`. */
    private fun findFirstPrefixBlock(
        dataStart: Int,
        blockOffsets: IntArray,
        prefixUtf8: ByteArray,
        prefixLen: Int,
    ): Int {
        var lo = 0
        var hi = blockOffsets.size - 1
        var startBlock = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareBlockAnchor(dataStart + blockOffsets[mid], prefixUtf8, prefixLen)
            if (cmp < 0) {
                startBlock = mid
                lo = mid + 1
            } else if (cmp == 0) {
                startBlock = mid
                break
            } else {
                hi = mid - 1
            }
        }
        return startBlock
    }

    private fun compareBlockAnchor(entryStart: Int, queryUtf8: ByteArray, queryLen: Int): Int {
        val p = readUVarintPacked(bytes, entryStart)
        val len = unpackedValue(p)
        val strStart = unpackedPos(p)
        if (len < 0 || strStart + len > bytes.size) {
            throw IllegalArgumentException("Corrupt AKD1 anchor length at offset $entryStart")
        }
        return compareUtf8(bytes, strStart, len, queryUtf8, 0, queryLen)
    }

    /** Reads `(freq, flags)` for [wordId] in O(1) via [wordMetaTable] without decoding UTF-8 blocks. */
    private fun readWordMetaPacked(wordId: Int): Long = wordMetaTable[wordId].toLong() and 0xFFFFFFFFL

    private fun skipUVarints(startPos: Int, count: Int): Int {
        var pos = startPos
        var remaining = count
        while (remaining > 0) {
            if (pos >= bytes.size) {
                throw IllegalArgumentException("Truncated AKD1 varint sequence at offset $pos")
            }
            if ((bytes[pos++].toInt() and 0x80) == 0) {
                remaining--
            }
        }
        return pos
    }

    companion object {
        const val HEADER_SIZE: Int = 48
        const val FORMAT_VERSION: Int = 1
        const val DEFAULT_BLOCK_SIZE: Int = 16

        const val HEADER_FLAG_ROMAN_INDEX: Int = 1
        const val HEADER_FLAG_SKELETON_INDEX: Int = 2
        const val HEADER_FLAG_MWE_TABLE: Int = 4
        const val HEADER_FLAG_DEVA_SKELETON_INDEX: Int = 8
        const val HEADER_FLAG_RECOGNITION_TAIL: Int = 16

        /** Tier UNVERIFIED with the extended bit: what every word of the recognition tail is. */
        const val RECOGNITION_TAIL_FLAGS: Int = (7 shl 4) or 4

        /** The weight of a word without a weight: the lowest of the lexicon scale. */
        const val RECOGNITION_TAIL_WEIGHT: Int = 1

        private const val TAIL_FINAL: Int = 1 shl 23
        private const val TAIL_LAST: Int = 1 shl 22
        private const val TAIL_TARGET_MASK: Int = (1 shl 22) - 1
        private const val TAIL_SECTION_HEADER: Int = 12

        /**
         * The label of [ch] in the recognition tail, or -1 when the tail cannot hold the character:
         * the Devanagari block U+0900..U+097F as its low seven bits, the two joiners as 0x80, 0x81.
         */
        internal fun tailLabel(ch: Char): Int {
            val code = ch.code
            return when {
                code in 0x0900..0x097F -> code - 0x0900
                code == 0x200C -> 0x80
                code == 0x200D -> 0x81
                else -> -1
            }
        }

        private const val MAGIC_0: Byte = 0x41 // 'A'
        private const val MAGIC_1: Byte = 0x4B // 'K'
        private const val MAGIC_2: Byte = 0x44 // 'D'
        private const val MAGIC_3: Byte = 0x31 // '1'

        /** Decodes an `AKD1` v1 binary lexicon without materializing per-word strings or entries. */
        fun fromBytes(bytes: ByteArray, verifyChecksum: Boolean = true): AksharBinaryLexicon {
            if (bytes.size < HEADER_SIZE) {
                throw IllegalArgumentException("AKD1 payload too small: ${bytes.size} bytes (min $HEADER_SIZE)")
            }
            if (bytes[0] != MAGIC_0 || bytes[1] != MAGIC_1 || bytes[2] != MAGIC_2 || bytes[3] != MAGIC_3) {
                throw IllegalArgumentException("Invalid AKD1 magic header")
            }
            val version = readUInt16BE(bytes, 4)
            if (version != FORMAT_VERSION) {
                throw IllegalArgumentException("Unsupported AKD1 version: $version (expected $FORMAT_VERSION)")
            }
            val blockSize = readUInt16BE(bytes, 6)
            if (blockSize < 1) {
                throw IllegalArgumentException("Invalid AKD1 blockSize: $blockSize")
            }
            val headerFlags = readInt32BE(bytes, 8)
            val wordCount = readUInt32Checked(bytes, 12, "wordCount")
            val wordSectionOffset = readUInt32Checked(bytes, 16, "wordSectionOffset")
            val romanSectionOffset = readUInt32Checked(bytes, 20, "romanSectionOffset")
            val skeletonSectionOffset = readUInt32Checked(bytes, 24, "skeletonSectionOffset")
            val mweSectionOffset = readUInt32Checked(bytes, 28, "mweSectionOffset")
            val devaSkeletonSectionOffset = readUInt32Checked(bytes, 32, "devaSkeletonSectionOffset")
            val provenanceOffset = readUInt32Checked(bytes, 36, "provenanceOffset")
            val expectedCrc = readInt32BE(bytes, 40)
            val tailSectionOffset = readUInt32Checked(bytes, 44, "recognitionTailOffset")

            if (verifyChecksum) {
                val actualCrc = crc32(bytes, HEADER_SIZE, bytes.size)
                if (actualCrc != expectedCrc) {
                    throw IllegalArgumentException(
                        "AKD1 CRC-32 mismatch: expected 0x${toHex8(expectedCrc)}, actual 0x${toHex8(actualCrc)}",
                    )
                }
            }

            // Section 1: Word Table (mandatory).
            if (wordSectionOffset < HEADER_SIZE || wordSectionOffset + 4 > bytes.size) {
                throw IllegalArgumentException("Invalid AKD1 wordSectionOffset: $wordSectionOffset")
            }
            val wordBlockCount = readUInt32Checked(bytes, wordSectionOffset, "wordBlockCount")
            val expectedWordBlocks = if (wordCount == 0) 0 else (wordCount + blockSize - 1) / blockSize
            if (wordBlockCount != expectedWordBlocks) {
                throw IllegalArgumentException(
                    "AKD1 wordBlockCount mismatch: $wordBlockCount (expected $expectedWordBlocks)",
                )
            }
            val wordDataStart = wordSectionOffset + 4 + wordBlockCount * 4
            if (wordDataStart < wordSectionOffset || wordDataStart > bytes.size) {
                throw IllegalArgumentException("AKD1 word block offset table exceeds buffer")
            }
            val wordBlockOffsets = readBlockOffsets(bytes, wordSectionOffset + 4, wordBlockCount, wordDataStart)

            val romanSection = parseOptionalSection(
                bytes,
                romanSectionOffset,
                blockSize,
                (headerFlags and HEADER_FLAG_ROMAN_INDEX) != 0,
                "roman",
            )
            val skeletonSection = parseOptionalSection(
                bytes,
                skeletonSectionOffset,
                blockSize,
                (headerFlags and HEADER_FLAG_SKELETON_INDEX) != 0,
                "skeleton",
            )
            val mweSection = parseOptionalSection(
                bytes,
                mweSectionOffset,
                blockSize,
                (headerFlags and HEADER_FLAG_MWE_TABLE) != 0,
                "mwe",
            )
            val devaSkeletonSection = parseOptionalSection(
                bytes,
                devaSkeletonSectionOffset,
                blockSize,
                (headerFlags and HEADER_FLAG_DEVA_SKELETON_INDEX) != 0,
                "devaSkeleton",
            )

            val provenance = if (provenanceOffset == 0) {
                ""
            } else {
                if (provenanceOffset < HEADER_SIZE || provenanceOffset + 2 > bytes.size) {
                    throw IllegalArgumentException("Invalid AKD1 provenanceOffset: $provenanceOffset")
                }
                val provLen = readUInt16BE(bytes, provenanceOffset)
                if (provenanceOffset + 2 + provLen > bytes.size) {
                    throw IllegalArgumentException("AKD1 provenance exceeds buffer")
                }
                bytes.decodeToString(provenanceOffset + 2, provenanceOffset + 2 + provLen)
            }

            val hasTail = (headerFlags and HEADER_FLAG_RECOGNITION_TAIL) != 0
            if (hasTail != (tailSectionOffset != 0)) {
                throw IllegalArgumentException("AKD1 recognition tail flag and offset disagree")
            }
            val tail = if (!hasTail) null else parseTailSection(bytes, tailSectionOffset)

            return AksharBinaryLexicon(
                bytes = bytes,
                wordCount = wordCount,
                blockSize = blockSize,
                wordDataStart = wordDataStart,
                wordBlockOffsets = wordBlockOffsets,
                romanSection = romanSection,
                skeletonSection = skeletonSection,
                mweSection = mweSection,
                devaSkeletonSection = devaSkeletonSection,
                provenance = provenance,
                recognitionTail = tail,
            )
        }

        /** Section 6: `tailWordCount`, `transitionCount`, `rootIndex`, then the transitions. */
        private fun parseTailSection(bytes: ByteArray, offset: Int): TailSection {
            if (offset < HEADER_SIZE || offset + TAIL_SECTION_HEADER > bytes.size) {
                throw IllegalArgumentException("Invalid AKD1 recognitionTailOffset: $offset")
            }
            val count = readUInt32Checked(bytes, offset, "recognitionTailWordCount")
            val transitions = readUInt32Checked(bytes, offset + 4, "recognitionTailTransitionCount")
            val root = readUInt32Checked(bytes, offset + 8, "recognitionTailRoot")
            val start = offset + TAIL_SECTION_HEADER
            if (transitions > TAIL_TARGET_MASK || transitions > (bytes.size - start) / 4) {
                throw IllegalArgumentException("AKD1 recognition tail exceeds buffer")
            }
            if (count <= 0 || root <= 0 || root >= transitions) {
                throw IllegalArgumentException("AKD1 recognition tail: $count words, root $root of $transitions")
            }
            return TailSection(count, start, transitions, root)
        }

        /**
         * Computes the canonical Devanagari phonetic skeleton of [word] (matching the Python AKD1
         * compiler bit-for-bit).
         */
        fun devanagariSkeleton(word: String): String {
            if (word.isEmpty()) return ""
            val normalized = DevanagariUnicodeComposer.normalizeDevanagari(word)
            val sb = StringBuilder(normalized.length)
            for (i in normalized.indices) {
                val c = normalized[i]
                val code = c.code
                // Ignore nukta, halant, vowel modifiers, dependent vowel signs, joiners, and hyphen.
                if (code == 0x093C ||
                    code == 0x094D ||
                    code in 0x0900..0x0903 ||
                    code in 0x093E..0x094C ||
                    code == 0x094E ||
                    code == 0x094F ||
                    code in 0x0955..0x0957 ||
                    code == 0x0962 ||
                    code == 0x0963 ||
                    code == 0x200C ||
                    code == 0x200D ||
                    c == '-'
                ) {
                    continue
                }
                val folded = when (c) {
                    '\u0936', '\u0937' -> '\u0938' // श, ष -> स
                    '\u0935' -> '\u092C' // व -> ब
                    '\u0923', '\u091E', '\u0919', '\u0929' -> '\u0928' // ण, ञ, ङ, ऩ -> न
                    '\u091F' -> '\u0924' // ट -> त
                    '\u0920' -> '\u0925' // ठ -> थ
                    '\u0921' -> '\u0926' // ड -> द
                    '\u0922' -> '\u0927' // ढ -> ध
                    '\u0908' -> '\u0907' // ई -> इ
                    '\u090A' -> '\u0909' // ऊ -> उ
                    '\u0910' -> '\u090F' // ऐ -> ए
                    '\u0914' -> '\u0913' // औ -> ओ
                    '\u0906' -> '\u0905' // आ -> अ
                    '\u0933', '\u0934' -> '\u0932' // ळ, ऴ -> ल
                    '\u0931' -> '\u0930' // ऱ -> र
                    else -> c
                }
                val fCode = folded.code
                val keep = fCode in 0x0904..0x0939 || fCode == 0x0950 || fCode in 0x0958..0x0961
                if (!keep) continue
                if (sb.isEmpty() || sb[sb.length - 1] != folded) {
                    sb.append(folded)
                }
            }
            return sb.toString()
        }

        /**
         * Pure-Kotlin `AKD1` v1 binary lexicon encoder for deterministic round-trip encoding and
         * multiplatform tests.
         */
        fun encode(
            entries: List<DictionaryRow>,
            mwes: List<Pair<String, List<Pair<String, Int>>>> = emptyList(),
            provenance: String = "",
            blockSize: Int = DEFAULT_BLOCK_SIZE,
        ): ByteArray {
            require(blockSize in 1..65535) { "blockSize must be in 1..65535, got $blockSize" }

            // 1. Canonicalize, deduplicate, and sort words by unsigned UTF-8 byte order.
            val dedup = HashMap<String, DictionaryRow>(entries.size * 2 + 16)
            for (r in entries) {
                val w = DevanagariUnicodeComposer.normalizeDevanagari(r.word.trim())
                if (w.isEmpty()) continue
                val freq = r.frequency.coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
                val flags = r.flags and 0xFF
                val old = dedup[w]
                dedup[w] = if (old == null) {
                    DictionaryRow(w, freq, flags)
                } else {
                    val bothExtended = old.isExtendedVocabulary &&
                        (flags and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0
                    DictionaryRow(
                        w,
                        maxOf(old.frequency, freq),
                        LexiconTier.mergeFlags(old.flags, flags, extended = bothExtended),
                    )
                }
            }

            class WordItem(val word: String, val utf8: ByteArray, val freq: Int, val flags: Int)

            val sortedWords = dedup.values
                .map { WordItem(it.word, it.word.encodeToByteArray(), it.frequency, it.flags) }
                .sortedWith { a, b -> compareUtf8(a.utf8, 0, a.utf8.size, b.utf8, 0, b.utf8.size) }

            // 2. Build inverted posting indexes (ascending wordId lists).
            val romanMap = HashMap<String, MutableList<Int>>()
            val skeletonMap = HashMap<String, MutableList<Int>>()
            val devaSkeletonMap = HashMap<String, MutableList<Int>>()

            for (wordId in sortedWords.indices) {
                val word = sortedWords[wordId].word
                val roman = NepaliPhonetics.romanize(word)
                val loose = NepaliPhonetics.looseKey(roman)
                if (loose.isNotEmpty()) {
                    romanMap.getOrPut(loose) { ArrayList(2) }.add(wordId)
                    val sk = NepaliPhonetics.skeleton(loose)
                    if (sk.isNotEmpty()) {
                        val skList = skeletonMap.getOrPut(sk) { ArrayList(2) }
                        if (skList.lastOrNull() != wordId) skList.add(wordId)
                    }
                }
                val dsk = devanagariSkeleton(word)
                if (dsk.isNotEmpty()) {
                    val dskList = devaSkeletonMap.getOrPut(dsk) { ArrayList(2) }
                    if (dskList.lastOrNull() != wordId) dskList.add(wordId)
                }
            }

            // 3. Normalize and deduplicate MWE entries.
            val mweMap = HashMap<String, MutableMap<String, Int>>()
            for ((rawFirst, rawTargets) in mwes) {
                val first = DevanagariUnicodeComposer.normalizeDevanagari(rawFirst.trim())
                if (first.isEmpty()) continue
                for ((rawTarget, rawWeight) in rawTargets) {
                    val target = DevanagariUnicodeComposer.normalizeDevanagari(rawTarget.trim())
                    if (target.isEmpty()) continue
                    val w = rawWeight.coerceIn(1, 255)
                    val m = mweMap.getOrPut(first) { LinkedHashMap() }
                    m[target] = maxOf(m[target] ?: 0, w)
                }
            }

            // 4. Serialize payload sections starting after the 48-byte header.
            val payload = ByteBufferBuilder(maxOf(256, sortedWords.size * 24))
            var headerFlags = 0

            val wordSectionOffset = HEADER_SIZE
            writeWordSection(payload, sortedWords.map { Triple(it.utf8, it.freq, it.flags) }, blockSize)

            val romanSectionOffset = if (romanMap.isNotEmpty()) {
                headerFlags = headerFlags or HEADER_FLAG_ROMAN_INDEX
                val off = HEADER_SIZE + payload.size
                writePostingSection(payload, romanMap, blockSize)
                off
            } else {
                0
            }

            val skeletonSectionOffset = if (skeletonMap.isNotEmpty()) {
                headerFlags = headerFlags or HEADER_FLAG_SKELETON_INDEX
                val off = HEADER_SIZE + payload.size
                writePostingSection(payload, skeletonMap, blockSize)
                off
            } else {
                0
            }

            val mweSectionOffset = if (mweMap.isNotEmpty()) {
                headerFlags = headerFlags or HEADER_FLAG_MWE_TABLE
                val off = HEADER_SIZE + payload.size
                writeMweSection(payload, mweMap, blockSize)
                off
            } else {
                0
            }

            val devaSkeletonSectionOffset = if (devaSkeletonMap.isNotEmpty()) {
                headerFlags = headerFlags or HEADER_FLAG_DEVA_SKELETON_INDEX
                val off = HEADER_SIZE + payload.size
                writePostingSection(payload, devaSkeletonMap, blockSize)
                off
            } else {
                0
            }

            val provenanceOffset = if (provenance.isNotEmpty()) {
                val provUtf8 = provenance.encodeToByteArray()
                require(provUtf8.size <= 65535) { "Provenance string exceeds 65535 UTF-8 bytes" }
                val off = HEADER_SIZE + payload.size
                payload.writeUInt16BE(provUtf8.size)
                payload.writeBytes(provUtf8)
                off
            } else {
                0
            }

            // 5. Assemble final image with 48-byte header + IEEE 802.3 CRC-32 of payload.
            val payloadBytes = payload.toByteArray()
            val out = ByteArray(HEADER_SIZE + payloadBytes.size)
            payloadBytes.copyInto(out, HEADER_SIZE)

            val payloadCrc = crc32(out, HEADER_SIZE, out.size)
            out[0] = MAGIC_0
            out[1] = MAGIC_1
            out[2] = MAGIC_2
            out[3] = MAGIC_3
            writeUInt16BE(out, 4, FORMAT_VERSION)
            writeUInt16BE(out, 6, blockSize)
            writeInt32BE(out, 8, headerFlags)
            writeInt32BE(out, 12, sortedWords.size)
            writeInt32BE(out, 16, wordSectionOffset)
            writeInt32BE(out, 20, romanSectionOffset)
            writeInt32BE(out, 24, skeletonSectionOffset)
            writeInt32BE(out, 28, mweSectionOffset)
            writeInt32BE(out, 32, devaSkeletonSectionOffset)
            writeInt32BE(out, 36, provenanceOffset)
            writeInt32BE(out, 40, payloadCrc)
            writeInt32BE(out, 44, 0) // offset of the recognition tail: none (see withRecognitionTail)
            return out
        }

        /**
         * [image] (an AKD1 file without a recognition tail) with [words] appended as its recognition
         * tail. A word the word table already holds is left out: its record there says more, and so
         * is a word with a character the tail has no label for. The dictionary build writes the same
         * section with `akd_compiler.py`.
         */
        fun withRecognitionTail(image: ByteArray, words: Collection<String>): ByteArray {
            val base = fromBytes(image)
            require(base.recognitionTail == null) { "the image already has a recognition tail" }
            // Each word as its labels, one char a label, in label order.
            val sorted = words.asSequence()
                .map { DevanagariUnicodeComposer.normalizeDevanagari(it.trim()) }
                .filter { word -> word.isNotEmpty() && word.all { tailLabel(it) >= 0 } && base.wordId(word) < 0 }
                .map { word -> CharArray(word.length) { tailLabel(word[it]).toChar() }.concatToString() }
                .distinct()
                .sorted()
                .toList()
            if (sorted.isEmpty()) return image
            val transitions = ArrayList<Int>(sorted.size)
            transitions.add(0)
            val known = HashMap<List<Int>, Int>()

            // The state that reads what is left of sorted[from until to] after [depth] labels, which
            // those words share. Equal states are stored once, so the automaton is minimal.
            fun state(from: Int, to: Int, depth: Int): Int {
                var lo = from
                if (lo < to && sorted[lo].length == depth) lo++
                if (lo >= to) return 0
                val out = ArrayList<Int>()
                var i = lo
                while (i < to) {
                    val label = sorted[i][depth]
                    var j = i + 1
                    while (j < to && sorted[j][depth] == label) j++
                    val ends = if (sorted[i].length == depth + 1) TAIL_FINAL else 0
                    out.add((label.code shl 24) or ends or state(i, j, depth + 1))
                    i = j
                }
                out[out.size - 1] = out[out.size - 1] or TAIL_LAST
                return known.getOrPut(out) {
                    val at = transitions.size
                    transitions.addAll(out)
                    at
                }
            }
            val root = state(0, sorted.size, 0)
            require(transitions.size <= TAIL_TARGET_MASK) { "recognition tail too large" }
            val section = ByteBufferBuilder(TAIL_SECTION_HEADER + transitions.size * 4)
            section.writeInt32BE(sorted.size)
            section.writeInt32BE(transitions.size)
            section.writeInt32BE(root)
            for (transition in transitions) section.writeInt32BE(transition)
            val tail = section.toByteArray()
            val out = ByteArray(image.size + tail.size)
            image.copyInto(out)
            tail.copyInto(out, image.size)
            writeInt32BE(out, 8, readInt32BE(image, 8) or HEADER_FLAG_RECOGNITION_TAIL)
            writeInt32BE(out, 44, image.size)
            writeInt32BE(out, 40, crc32(out, HEADER_SIZE, out.size))
            return out
        }

        // -----------------------------------------------------------------------------------------
        // Pure-Kotlin IEEE 802.3 CRC-32

        private val CRC32_TABLE: IntArray = IntArray(256) { i ->
            var c = i
            for (k in 0 until 8) {
                c = if ((c and 1) != 0) {
                    (c ushr 1) xor 0xEDB88320L.toInt()
                } else {
                    c ushr 1
                }
            }
            c
        }

        internal fun crc32(data: ByteArray, start: Int = 0, end: Int = data.size): Int {
            var crc = -1
            for (i in start until end) {
                crc = (crc ushr 8) xor CRC32_TABLE[(crc xor data[i].toInt()) and 0xFF]
            }
            return crc.inv()
        }

        // -----------------------------------------------------------------------------------------
        // Section encoders and validators

        private fun parseOptionalSection(
            bytes: ByteArray,
            offset: Int,
            blockSize: Int,
            flagSet: Boolean,
            name: String,
        ): BlockSection? {
            if (offset == 0) {
                if (flagSet) {
                    throw IllegalArgumentException("AKD1 header flag set for $name section but offset is 0")
                }
                return null
            }
            if (offset < HEADER_SIZE || offset + 8 > bytes.size) {
                throw IllegalArgumentException("Invalid AKD1 $name section offset: $offset")
            }
            val keyCount = readUInt32Checked(bytes, offset, "${name}KeyCount")
            val blockCount = readUInt32Checked(bytes, offset + 4, "${name}BlockCount")
            val expectedBlocks = if (keyCount == 0) 0 else (keyCount + blockSize - 1) / blockSize
            if (blockCount != expectedBlocks) {
                throw IllegalArgumentException(
                    "AKD1 $name blockCount mismatch: $blockCount (expected $expectedBlocks)",
                )
            }
            val dataStart = offset + 8 + blockCount * 4
            if (dataStart < offset || dataStart > bytes.size) {
                throw IllegalArgumentException("AKD1 $name block offset table exceeds buffer")
            }
            val offsets = readBlockOffsets(bytes, offset + 8, blockCount, dataStart)
            return BlockSection(keyCount, dataStart, offsets)
        }

        private fun readBlockOffsets(
            bytes: ByteArray,
            tableStart: Int,
            blockCount: Int,
            dataStart: Int,
        ): IntArray {
            val maxRel = bytes.size - dataStart
            val offsets = IntArray(blockCount)
            var prev = -1
            for (i in 0 until blockCount) {
                val rel = readUInt32Checked(bytes, tableStart + i * 4, "blockOffset[$i]")
                if (rel > maxRel || rel < prev) {
                    throw IllegalArgumentException("Invalid AKD1 blockOffset[$i]=$rel (maxRel=$maxRel)")
                }
                offsets[i] = rel
                prev = rel
            }
            return offsets
        }

        private fun writeWordSection(
            out: ByteBufferBuilder,
            items: List<Triple<ByteArray, Int, Int>>,
            blockSize: Int,
        ) {
            val blockCount = if (items.isEmpty()) 0 else (items.size + blockSize - 1) / blockSize
            val blockOffsets = IntArray(blockCount)
            val dataBuf = ByteBufferBuilder(maxOf(64, items.size * 12))
            for (b in 0 until blockCount) {
                blockOffsets[b] = dataBuf.size
                val startIdx = b * blockSize
                val endIdx = minOf(items.size, startIdx + blockSize)
                var prevUtf8: ByteArray? = null
                for (i in startIdx until endIdx) {
                    val (utf8, freq, flags) = items[i]
                    val prev = prevUtf8
                    if (prev == null) {
                        dataBuf.writeUVarint(utf8.size)
                        dataBuf.writeBytes(utf8)
                    } else {
                        val shared = commonPrefixBytes(prev, utf8)
                        val sufLen = utf8.size - shared
                        dataBuf.writeUVarint(shared)
                        dataBuf.writeUVarint(sufLen)
                        dataBuf.writeBytes(utf8, shared, sufLen)
                    }
                    dataBuf.writeUInt16BE(freq)
                    dataBuf.writeByte(flags)
                    prevUtf8 = utf8
                }
            }
            out.writeInt32BE(blockCount)
            for (off in blockOffsets) out.writeInt32BE(off)
            out.writeBytes(dataBuf.rawArray(), 0, dataBuf.size)
        }

        private fun writePostingSection(
            out: ByteBufferBuilder,
            map: Map<String, List<Int>>,
            blockSize: Int,
        ) {
            val items = map.entries
                .map { it.key.encodeToByteArray() to it.value }
                .sortedWith { a, b -> compareUtf8(a.first, 0, a.first.size, b.first, 0, b.first.size) }
            val blockCount = if (items.isEmpty()) 0 else (items.size + blockSize - 1) / blockSize
            val blockOffsets = IntArray(blockCount)
            val dataBuf = ByteBufferBuilder(maxOf(64, items.size * 12))

            for (b in 0 until blockCount) {
                blockOffsets[b] = dataBuf.size
                val startIdx = b * blockSize
                val endIdx = minOf(items.size, startIdx + blockSize)
                var prevUtf8: ByteArray? = null
                for (i in startIdx until endIdx) {
                    val (utf8, postings) = items[i]
                    val prev = prevUtf8
                    if (prev == null) {
                        dataBuf.writeUVarint(utf8.size)
                        dataBuf.writeBytes(utf8)
                    } else {
                        val shared = commonPrefixBytes(prev, utf8)
                        val sufLen = utf8.size - shared
                        dataBuf.writeUVarint(shared)
                        dataBuf.writeUVarint(sufLen)
                        dataBuf.writeBytes(utf8, shared, sufLen)
                    }
                    dataBuf.writeUVarint(postings.size)
                    var prevId = 0
                    for (pIdx in postings.indices) {
                        val id = postings[pIdx]
                        val delta = if (pIdx == 0) id else id - prevId
                        dataBuf.writeUVarint(delta)
                        prevId = id
                    }
                    prevUtf8 = utf8
                }
            }
            out.writeInt32BE(items.size)
            out.writeInt32BE(blockCount)
            for (off in blockOffsets) out.writeInt32BE(off)
            out.writeBytes(dataBuf.rawArray(), 0, dataBuf.size)
        }

        private fun writeMweSection(
            out: ByteBufferBuilder,
            map: Map<String, Map<String, Int>>,
            blockSize: Int,
        ) {
            val items = map.entries
                .map { entry ->
                    val keyUtf8 = entry.key.encodeToByteArray()
                    val targets = entry.value.entries
                        .map { it.key.encodeToByteArray() to it.value }
                        .sortedWith { a, b ->
                            val wCmp = b.second.compareTo(a.second)
                            if (wCmp != 0) wCmp else compareUtf8(a.first, 0, a.first.size, b.first, 0, b.first.size)
                        }
                    keyUtf8 to targets
                }
                .sortedWith { a, b -> compareUtf8(a.first, 0, a.first.size, b.first, 0, b.first.size) }

            val blockCount = if (items.isEmpty()) 0 else (items.size + blockSize - 1) / blockSize
            val blockOffsets = IntArray(blockCount)
            val dataBuf = ByteBufferBuilder(maxOf(64, items.size * 24))

            for (b in 0 until blockCount) {
                blockOffsets[b] = dataBuf.size
                val startIdx = b * blockSize
                val endIdx = minOf(items.size, startIdx + blockSize)
                var prevUtf8: ByteArray? = null
                for (i in startIdx until endIdx) {
                    val (utf8, targets) = items[i]
                    val prev = prevUtf8
                    if (prev == null) {
                        dataBuf.writeUVarint(utf8.size)
                        dataBuf.writeBytes(utf8)
                    } else {
                        val shared = commonPrefixBytes(prev, utf8)
                        val sufLen = utf8.size - shared
                        dataBuf.writeUVarint(shared)
                        dataBuf.writeUVarint(sufLen)
                        dataBuf.writeBytes(utf8, shared, sufLen)
                    }
                    dataBuf.writeUVarint(targets.size)
                    for ((targetUtf8, weight) in targets) {
                        dataBuf.writeUVarint(targetUtf8.size)
                        dataBuf.writeBytes(targetUtf8)
                        dataBuf.writeByte(weight)
                    }
                    prevUtf8 = utf8
                }
            }
            out.writeInt32BE(items.size)
            out.writeInt32BE(blockCount)
            for (off in blockOffsets) out.writeInt32BE(off)
            out.writeBytes(dataBuf.rawArray(), 0, dataBuf.size)
        }

        // -----------------------------------------------------------------------------------------
        // Lock-free KMP scratch buffer pool (each borrowed buffer is exclusively owned until returned)

        private const val SCRATCH_POOL_SIZE: Int = 12
        private const val DEFAULT_SCRATCH_SIZE: Int = 256
        private const val MAX_POOLED_SCRATCH_SIZE: Int = 1024

        @OptIn(ExperimentalAtomicApi::class)
        private val scratchPool: AtomicArray<ByteArray?> = AtomicArray(arrayOfNulls<ByteArray>(SCRATCH_POOL_SIZE))

        @OptIn(ExperimentalAtomicApi::class)
        private fun borrowScratch(minSize: Int = DEFAULT_SCRATCH_SIZE): ByteArray {
            for (i in 0 until SCRATCH_POOL_SIZE) {
                val buf = scratchPool.exchangeAt(i, null)
                if (buf != null) {
                    if (buf.size >= minSize) return buf
                    scratchPool.compareAndSetAt(i, null, buf)
                    return ByteArray(maxOf(minSize, DEFAULT_SCRATCH_SIZE))
                }
            }
            return ByteArray(maxOf(minSize, DEFAULT_SCRATCH_SIZE))
        }

        @OptIn(ExperimentalAtomicApi::class)
        private fun returnScratch(buf: ByteArray) {
            if (buf.size > MAX_POOLED_SCRATCH_SIZE) return
            // The buffer may hold the word being typed: never keep it in memory between lookups.
            buf.fill(0)
            for (i in 0 until SCRATCH_POOL_SIZE) {
                if (scratchPool.compareAndSetAt(i, null, buf)) return
            }
        }

        /**
         * Encodes [str] as UTF-8 into [dst] (which must hold at least `str.length * 3` bytes),
         * matching [String.encodeToByteArray] including surrogate pairs and U+FFFD replacement for
         * unpaired surrogates. Returns the number of bytes written.
         */
        private fun encodeUtf8Into(str: String, dst: ByteArray): Int {
            val len = str.length
            var out = 0
            var i = 0
            while (i < len) {
                val code = str[i].code
                when {
                    code < 0x80 -> {
                        dst[out++] = code.toByte()
                    }
                    code < 0x800 -> {
                        dst[out++] = (0xC0 or (code ushr 6)).toByte()
                        dst[out++] = (0x80 or (code and 0x3F)).toByte()
                    }
                    code in 0xD800..0xDBFF -> {
                        if (i + 1 < len) {
                            val low = str[i + 1].code
                            if (low in 0xDC00..0xDFFF) {
                                val cp = 0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)
                                dst[out++] = (0xF0 or (cp ushr 18)).toByte()
                                dst[out++] = (0x80 or ((cp ushr 12) and 0x3F)).toByte()
                                dst[out++] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                                dst[out++] = (0x80 or (cp and 0x3F)).toByte()
                                i += 2
                                continue
                            }
                        }
                        dst[out++] = 0xEF.toByte()
                        dst[out++] = 0xBF.toByte()
                        dst[out++] = 0xBD.toByte()
                    }
                    code in 0xDC00..0xDFFF -> {
                        dst[out++] = 0xEF.toByte()
                        dst[out++] = 0xBF.toByte()
                        dst[out++] = 0xBD.toByte()
                    }
                    else -> {
                        dst[out++] = (0xE0 or (code ushr 12)).toByte()
                        dst[out++] = (0x80 or ((code ushr 6) and 0x3F)).toByte()
                        dst[out++] = (0x80 or (code and 0x3F)).toByte()
                    }
                }
                i++
            }
            return out
        }

        // -----------------------------------------------------------------------------------------
        // Low-level byte & ranking helpers

        private fun unpackMetaFreq(packed: Long): Int = (packed ushr 8).toInt()

        private fun unpackMetaFlags(packed: Long): Int = (packed and 0xFFL).toInt()

        private fun commonPrefixBytes(a: ByteArray, b: ByteArray): Int {
            val max = minOf(a.size, b.size)
            var i = 0
            while (i < max && a[i] == b[i]) i++
            return i
        }

        private fun unpackedValue(packed: Long): Int = (packed and 0xFFFFFFFFL).toInt()

        private fun unpackedPos(packed: Long): Int = (packed ushr 32).toInt()

        private fun readUInt16BE(buf: ByteArray, offset: Int): Int =
            ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)

        private fun readInt32BE(buf: ByteArray, offset: Int): Int =
            ((buf[offset].toInt() and 0xFF) shl 24) or
                ((buf[offset + 1].toInt() and 0xFF) shl 16) or
                ((buf[offset + 2].toInt() and 0xFF) shl 8) or
                (buf[offset + 3].toInt() and 0xFF)

        private fun readUInt32Checked(buf: ByteArray, offset: Int, field: String): Int {
            val v = readInt32BE(buf, offset)
            if (v < 0) {
                throw IllegalArgumentException("AKD1 $field exceeds signed 32-bit range")
            }
            return v
        }

        private fun writeUInt16BE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 1] = (value and 0xFF).toByte()
        }

        private fun writeInt32BE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = ((value ushr 24) and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 3] = (value and 0xFF).toByte()
        }

        private fun toHex8(value: Int): String {
            val digits = "0123456789abcdef"
            val chars = CharArray(8)
            for (i in 0 until 8) {
                chars[7 - i] = digits[(value ushr (i * 4)) and 0xF]
            }
            return chars.concatToString()
        }

        /** Zero-allocation fast path: returns [word] unchanged when already canonically normalized. */
        private fun canonicalIfNeeded(word: String): String =
            DevanagariUnicodeComposer.normalizeDevanagari(word)
    }

    private class ByteBufferBuilder(initialCapacity: Int = 256) {
        private var buf = ByteArray(maxOf(16, initialCapacity))
        var size: Int = 0
            private set

        private fun ensureCapacity(needed: Int) {
            if (needed <= buf.size) return
            var next = buf.size * 2
            while (next < needed) next *= 2
            buf = buf.copyOf(next)
        }

        fun writeByte(v: Int) {
            ensureCapacity(size + 1)
            buf[size++] = (v and 0xFF).toByte()
        }

        fun writeUInt16BE(v: Int) {
            ensureCapacity(size + 2)
            buf[size++] = ((v ushr 8) and 0xFF).toByte()
            buf[size++] = (v and 0xFF).toByte()
        }

        fun writeInt32BE(v: Int) {
            ensureCapacity(size + 4)
            buf[size++] = ((v ushr 24) and 0xFF).toByte()
            buf[size++] = ((v ushr 16) and 0xFF).toByte()
            buf[size++] = ((v ushr 8) and 0xFF).toByte()
            buf[size++] = (v and 0xFF).toByte()
        }

        fun writeUVarint(v: Int) {
            require(v >= 0) { "Negative uvarint value: $v" }
            ensureCapacity(size + 5)
            var x = v
            while (x >= 0x80) {
                buf[size++] = ((x and 0x7F) or 0x80).toByte()
                x = x ushr 7
            }
            buf[size++] = (x and 0x7F).toByte()
        }

        fun writeBytes(src: ByteArray, offset: Int = 0, len: Int = src.size) {
            if (len == 0) return
            ensureCapacity(size + len)
            src.copyInto(buf, size, offset, offset + len)
            size += len
        }

        fun rawArray(): ByteArray = buf

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}

/**
 * Packs `(rank, freq, wordId)` into a non-negative `Long` whose ascending signed order is
 * ascending [rank], descending [freq], then ascending [wordId].
 */
private fun packRankedMeta(rank: Int, freq: Int, wordId: Int): Long =
    ((rank.toLong() and 0x7FFFL) shl 48) or
        (((0xFFFF - freq).toLong() and 0xFFFFL) shl 32) or
        (wordId.toLong() and 0xFFFFFFFFL)

private fun insertRankedMeta(best: LongArray, size: Int, limit: Int, packed: Long): Int {
    if (size >= limit && packed >= best[limit - 1]) return size
    var pos = if (size < limit) size else limit - 1
    while (pos > 0 && packed < best[pos - 1]) {
        best[pos] = best[pos - 1]
        pos--
    }
    best[pos] = packed
    return if (size < limit) size + 1 else limit
}

private fun compareUtf8(
    a: ByteArray,
    aOffset: Int,
    aLen: Int,
    b: ByteArray,
    bOffset: Int,
    bLen: Int,
): Int {
    val minLen = if (aLen < bLen) aLen else bLen
    for (i in 0 until minLen) {
        val av = a[aOffset + i].toInt() and 0xFF
        val bv = b[bOffset + i].toInt() and 0xFF
        if (av != bv) return av - bv
    }
    return aLen - bLen
}

private fun readUVarintPacked(buf: ByteArray, offset: Int): Long {
    if (offset < buf.size) {
        val b0 = buf[offset].toInt()
        if (b0 >= 0) return ((offset + 1).toLong() shl 32) or b0.toLong()
    }
    var pos = offset
    var result = 0
    var shift = 0
    while (true) {
        if (pos >= buf.size) {
            throw IllegalArgumentException("Truncated AKD1 varint at offset $pos")
        }
        val b = buf[pos++].toInt() and 0xFF
        result = result or ((b and 0x7F) shl shift)
        if ((b and 0x80) == 0) {
            return (pos.toLong() shl 32) or (result.toLong() and 0xFFFFFFFFL)
        }
        shift += 7
        if (shift >= 35) {
            throw IllegalArgumentException("AKD1 varint overflow at offset $offset")
        }
    }
}

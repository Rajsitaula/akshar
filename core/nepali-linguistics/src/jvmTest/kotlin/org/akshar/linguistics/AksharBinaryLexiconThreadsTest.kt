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

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Concurrency regression tests for [AksharBinaryLexicon]'s scratch buffer pool and zero-copy
 * front-coded block decoding across simultaneous reader threads.
 */
class AksharBinaryLexiconThreadsTest {

    @Test
    fun concurrentReadsOnBundledLexiconMatchSingleThreadedResults() {
        val akdFile = resolveRepoAsset("app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd")
        val binary = AksharBinaryLexicon.fromBytes(akdFile.readBytes())
        binary.warmUpIndexes()

        val wordIds = IntArray(64) { i -> (i * 2111) % binary.wordCount }
        val expectedById = wordIds.map { binary.entryAt(it) }
        val expectedWords = expectedById.map { it.word }
        val expectedWordIds = expectedWords.map { binary.wordId(it) }
        val expectedEntries = expectedWords.map { binary.entry(it) }
        val prefixes = listOf("न", "ने", "नेप", "क", "का", "ग", "म", "स", "भ", "प")
        val expectedPrefixes = prefixes.map { binary.wordsWithPrefix(it, 16) }
        val romanKeys = listOf("namaste", "nepal", "kathamandau", "gar", "x", "ks", "s", "k", "r", "m")
        val expectedRoman = romanKeys.map { binary.lookupRomanLooseKey(it, 32) }
        val expectedRomanPrefix = romanKeys.map { binary.romanPrefixEntries(it, 16) }
        val expectedSkeleton = romanKeys.map { binary.lookupRomanSkeleton(NepaliPhonetics.skeleton(it), 32) }
        val expectedDevaSkel = prefixes.map { binary.lookupDevanagariSkeleton(it, 32) }
        val mweHeads = listOf("नयाँ", "नेपाल", "काठमाडौँ", "मेरो", "तपाईंको")
        val expectedMwe = mweHeads.map { binary.mweNextWords(it, 8) }

        val threadCount = 12
        val start = CountDownLatch(1)
        val done = CountDownLatch(threadCount)
        val failure = AtomicReference<Throwable?>(null)

        val threads = List(threadCount) { tid ->
            Thread {
                try {
                    start.await()
                    for (iter in 0 until 25) {
                        val idx = (tid * 7 + iter) % wordIds.size
                        assertEquals(expectedById[idx], binary.entryAt(wordIds[idx]))
                        assertEquals(expectedWordIds[idx], binary.wordId(expectedWords[idx]))
                        assertEquals(expectedEntries[idx], binary.entry(expectedWords[idx]))

                        val pIdx = (tid + iter) % prefixes.size
                        assertEquals(expectedPrefixes[pIdx], binary.wordsWithPrefix(prefixes[pIdx], 16))
                        assertEquals(expectedDevaSkel[pIdx], binary.lookupDevanagariSkeleton(prefixes[pIdx], 32))

                        val rIdx = (tid + iter) % romanKeys.size
                        assertEquals(expectedRoman[rIdx], binary.lookupRomanLooseKey(romanKeys[rIdx], 32))
                        assertEquals(expectedRomanPrefix[rIdx], binary.romanPrefixEntries(romanKeys[rIdx], 16))
                        assertEquals(
                            expectedSkeleton[rIdx],
                            binary.lookupRomanSkeleton(NepaliPhonetics.skeleton(romanKeys[rIdx]), 32),
                        )

                        val mIdx = (tid + iter) % mweHeads.size
                        assertEquals(expectedMwe[mIdx], binary.mweNextWords(mweHeads[mIdx], 8))
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }.also { it.start() }
        }

        start.countDown()
        done.await()
        threads.forEach { it.join() }
        assertNull(failure.get(), "Concurrent read failure: ${failure.get()?.stackTraceToString()}")
    }

    @Test
    fun concurrentReadsHandleWordsLargerThanDefaultScratchBuffer() {
        val rows = ArrayList<DictionaryRow>(40)
        val base = "नेपालकाठमाडौंसगरमाथाहिमालय" // 26 Devanagari chars = 78 UTF-8 bytes
        for (i in 0 until 40) {
            val suffix = "कखगघचछजझतथदधनपफबभमयर"[i % 20]
            // 100+ Devanagari chars (> 300 UTF-8 bytes, exceeding the 256-byte default scratch buffer).
            val longWord = base + base + base + base + suffix + if (i >= 20) "नेपाल" else ""
            rows.add(DictionaryRow(longWord, 100 + i * 10, 0))
        }
        val bytes = AksharBinaryLexicon.encode(rows, provenance = "long-words-thread-test")
        val binary = AksharBinaryLexicon.fromBytes(bytes)
        val expected = (0 until binary.wordCount).map { binary.entryAt(it) }

        val threadCount = 12
        val start = CountDownLatch(1)
        val done = CountDownLatch(threadCount)
        val failure = AtomicReference<Throwable?>(null)

        val threads = List(threadCount) { tid ->
            Thread {
                try {
                    start.await()
                    for (iter in 0 until 40) {
                        val id = (tid * 5 + iter) % binary.wordCount
                        val entry = binary.entryAt(id)
                        assertEquals(expected[id], entry)
                        assertEquals(id, binary.wordId(entry.word))
                        assertEquals(entry, binary.entry(entry.word))
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }.also { it.start() }
        }

        start.countDown()
        done.await()
        threads.forEach { it.join() }
        assertNull(failure.get(), "Long-word concurrent read failure: ${failure.get()?.stackTraceToString()}")
    }

    private fun resolveRepoAsset(relativePath: String): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("Could not locate $relativePath from ${System.getProperty("user.dir")}")
    }
}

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

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.akshar.linguistics.TieredTestLexicons.row
import org.akshar.linguistics.morph.NepaliMorphology

/**
 * [NepaliCoreLexicon.clearRecognitionCache] may run while other threads read and fill the table,
 * as the end of an input session can arrive while a suggestion row is still being made.
 */
class RecognitionCacheThreadsTest {

    @Test
    fun theTableIsEmptiedWhileOtherThreadsReadAndFillIt() {
        val base = TieredTestLexicons.core(listOf(row("घर", LexiconTier.COMMON, 700)))
        val lexicon = base.withEligibility(LexiconEligibilityConfig.TIERS_OFF)
        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val asked = AtomicInteger(0)
        val readers = (0 until 3).map { n ->
            thread {
                try {
                    var i = 0
                    while (!stop.get()) {
                        val target = if ((i + n) % 2 == 0) lexicon else base
                        assertTrue(NepaliMorphology.recognise("घरलाई", target).isForm)
                        val unknown = "घर" + ('क' + (i % 30)) + ('क' + ((i / 30) % 30)) + ('क' + (n % 30))
                        assertTrue(!NepaliMorphology.isRecognised(unknown, target))
                        asked.incrementAndGet()
                        i++
                    }
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }
        }
        val deadline = System.nanoTime() + 300_000_000L
        var clears = 0
        while (System.nanoTime() < deadline || clears < 50) {
            lexicon.clearRecognitionCache()
            assertTrue(lexicon.recognitionCacheSize() >= 0)
            clears++
        }
        stop.set(true)
        readers.forEach { it.join() }
        assertNull(failure.get())
        assertTrue(asked.get() > 0)
        // With the readers gone, one more call leaves nothing in either table.
        lexicon.clearRecognitionCache()
        assertEquals(0, lexicon.recognitionCacheSize())
        assertEquals(0, base.recognitionCacheSize())
    }
}

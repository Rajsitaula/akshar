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

package dev.patrickgold.florisboard.ime.nlp

import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralRowGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Space against suggestion jobs that are late, overtaken or outdated, in controlled time. */
@OptIn(ExperimentalCoroutinesApi::class)
class SuggestionRowStoreTest {
    private val store = SuggestionRowStore()
    private val guard = NeuralRowGuard()

    private fun key(word: String, previous: String? = null, version: Long = 1L, subtype: Long = 1L) =
        SuggestionRowStore.Key(subtype, word, previous to null, canUsePersonalData = true, overlayVersion = version)

    private fun row(text: String): List<SuggestionCandidate> =
        listOf(WordSuggestionCandidate(text = text, isEligibleForAutoCommit = true))

    /** What Space commits for [word]: the finished row, or else the result of the fast engine. */
    private fun space(word: String): String =
        store.freshRow(key(word))?.first()?.text?.toString() ?: "sync:$word"

    /** The two steps of a suggestion request, as the keyboard runs them. */
    private fun CoroutineScope.suggest(word: String, rowAfter: Long, modelAfter: Long): Job {
        val sequence = store.newRequest()
        val ticket = guard.begin()
        return launch {
            delay(rowAfter)
            if (!store.publish(sequence, 1L, key(word), row("rule:$word"))) return@launch
            delay(modelAfter)
            store.refine(sequence, row("model:$word")) { swap -> guard.replaceIfCurrent(ticket, swap) }
        }
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(StandardTestDispatcher()) { body() }

    @Test
    fun `space before the row arrives uses the current word`() = test {
        suggest("ka", rowAfter = 1, modelAfter = 10)
        advanceUntilIdle()
        suggest("kal", rowAfter = 5, modelAfter = 10)
        runCurrent()
        assertEquals("sync:kal", space("kal"))
        advanceTimeBy(6)
        assertEquals("rule:kal", space("kal"))
        advanceUntilIdle()
        assertEquals("model:kal", space("kal"))
    }

    @Test
    fun `a slow job for older text never supplies the candidate`() = test {
        suggest("kalam", rowAfter = 50, modelAfter = 1)
        suggest("kala", rowAfter = 5, modelAfter = 100)
        advanceTimeBy(6)
        assertEquals("rule:kala", space("kala"))
        advanceTimeBy(60)
        assertEquals("rule:kala", space("kala"))
        assertEquals("sync:kalam", space("kalam"))
        advanceUntilIdle()
        assertEquals("model:kala", space("kala"))
    }

    @Test
    fun `retyping the same word does not revive a row of the time before`() = test {
        val words = listOf("kitab", "kita", "kit", "kita", "kitab")
        for (word in words) {
            suggest(word, rowAfter = 3, modelAfter = 3)
            advanceTimeBy(1)
            assertTrue(space(word) in setOf("sync:$word", "rule:$word", "model:$word"), space(word))
        }
        advanceUntilIdle()
        assertEquals("model:kitab", space("kitab"))
        assertEquals("sync:kita", space("kita"))
    }

    @Test
    fun `every order of arrival gives space the current word`() = test {
        val delays = listOf(1L, 4L, 9L)
        for (a in delays) for (b in delays) for (c in delays) for (pause in listOf(0L, 2L, 5L)) {
            listOf("ma" to a, "mal" to b, "ma" to c).forEach { (word, rowAfter) ->
                suggest(word, rowAfter, modelAfter = 2)
                advanceTimeBy(pause)
                assertEquals(word, space(word).substringAfter(':'))
            }
            advanceUntilIdle()
            assertEquals("ma", space("ma").substringAfter(':'))
        }
    }

    @Test
    fun `another context, learned data or layout makes a row outdated`() {
        assertTrue(store.publish(store.newRequest(), 1L, key("ma", "ghar"), row("x")))
        assertEquals(1, store.freshRow(key("ma", "ghar"))?.size)
        assertNull(store.freshRow(key("ma")))
        assertNull(store.freshRow(key("ma", "ghar", version = 2L)))
        assertNull(store.freshRow(key("ma", "ghar", subtype = 2L)))
        assertTrue(store.candidatesFor(2L).isEmpty())
    }

    @Test
    fun `a refined row is dropped after newer input or a commit`() {
        val sequence = store.newRequest()
        val ticket = guard.begin()
        store.publish(sequence, 1L, key("ma"), row("rule"))
        guard.rowUsed()
        assertFalse(store.refine(sequence, row("model")) { swap -> guard.replaceIfCurrent(ticket, swap) })
        store.newRequest()
        assertFalse(store.refine(sequence, row("model")) { swap -> swap().let { true } })
        assertEquals("rule", store.candidatesFor(1L).single().text)
    }
}

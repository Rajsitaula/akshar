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
package dev.patrickgold.florisboard.ime.smartphrase

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartPhraseStoreTest {
    @TempDir
    lateinit var dir: File

    private val sick = "मलाई आज सञ्चो छैन ।"

    private fun newStore() = SmartPhraseStore(dir).apply { runBlocking { load() } }

    private fun SmartPhraseStore.addNow(text: String, nepali: String = "", roman: String = "") =
        runBlocking { add(SmartPhraseDraft(text, nepali, roman)) }

    private fun SmartPhraseStore.match(before: String, after: String = "", composing: String = "") =
        index.value.match(before, after, composing)

    private fun saved(result: SmartPhraseResult) = assertIs<SmartPhraseResult.Saved>(result).phrase

    private fun refused(result: SmartPhraseResult) = assertIs<SmartPhraseResult.Refused>(result).error

    @Test
    fun `both shortcuts offer the phrase and the Roman one ignores case`() {
        val store = newStore()
        saved(store.addNow(sick, "मसछ", "ias"))
        for (typed in listOf("मसछ", "ias", "IAS", "Ias")) {
            val match = assertNotNull(store.match("हजुर $typed", composing = typed), typed)
            assertEquals(sick, match.phrase.text)
            assertEquals(typed, match.typed)
        }
    }

    @Test
    fun `only a whole shortcut before the cursor matches`() {
        val store = newStore()
        saved(store.addNow(sick, "मसछ", "ias"))
        assertNull(store.match("ia", composing = "ia"))
        assertNull(store.match("bias", composing = "bias"))
        assertNull(store.match("ias ", composing = ""))
        assertNull(store.match("ias", after = "m", composing = "ias"))
        assertNull(store.match("मसछ", after = "\u093E", composing = "मसछ"))
        assertNotNull(store.match("ias", after = " x", composing = "ias"))
        assertNotNull(store.match("ias", after = ".", composing = "ias"))
        assertNull(store.match("", composing = ""))
        assertNull(store.match("x".repeat(500), composing = ""))
    }

    @Test
    fun `a bracket before the shortcut stays and a shortcut may hold signs`() {
        val store = newStore()
        saved(store.addNow(sick, roman = "ias"))
        saved(store.addNow("Kathmandu", roman = "/home"))
        assertEquals("ias", store.match("(ias", composing = "ias")?.typed)
        assertEquals("/home", store.match("at /home", composing = "home")?.typed)
    }

    @Test
    fun `equal looking shortcuts are one shortcut`() {
        val store = newStore()
        saved(store.addNow("a", nepali = "\u0958ख")) // precomposed qa
        assertNotNull(store.match("\u0915\u093Cख", composing = "\u0915\u093Cख"))
        assertNotNull(store.match("\u0915\u093C\u200Dख"))
    }

    @Test
    fun `text is kept exactly`() {
        val text = "  Line one\n\nदोस्रो लाइन । 🙏🏽\tend \n"
        saved(newStore().addNow(text, roman = "x"))
        val again = newStore()
        assertEquals(text, again.match("x")?.phrase?.text)
    }

    @Test
    fun `a taken shortcut is refused and nothing changes`() {
        val store = newStore()
        val first = saved(store.addNow("one", "क", "abc"))
        val error = assertIs<SmartPhraseError.ShortcutTaken>(refused(store.addNow("two", roman = "ABC")))
        assertEquals(SmartPhraseField.ROMAN_SHORTCUT, error.field)
        assertEquals(first, error.owner)
        // The two fields share one name space, since either can be typed in either script.
        assertIs<SmartPhraseError.ShortcutTaken>(refused(store.addNow("two", nepali = "abc")))
        assertEquals(listOf(first), store.index.value.phrases)
        val second = saved(store.addNow("two", roman = "def"))
        val clash = runBlocking { store.update(second.id, SmartPhraseDraft("two", "क")) }
        assertIs<SmartPhraseError.ShortcutTaken>(refused(clash))
        assertEquals(second, store.index.value.byId(second.id))
    }

    @Test
    fun `incomplete drafts are refused`() {
        val store = newStore()
        assertEquals(SmartPhraseError.EmptyText, refused(store.addNow(" \n", roman = "a")))
        assertEquals(SmartPhraseError.NoShortcut, refused(store.addNow("text", " ", "\u200D")))
        assertIs<SmartPhraseError.ShortcutHasSpace>(refused(store.addNow("text", roman = "a b")))
        assertIs<SmartPhraseError.ShortcutTooLong>(refused(store.addNow("text", roman = "a".repeat(33))))
        assertEquals(SmartPhraseError.TextTooLong, refused(store.addNow("a".repeat(10_001), roman = "a")))
        val missing = runBlocking { store.update(99, SmartPhraseDraft("text", romanShortcut = "a")) }
        assertEquals(SmartPhraseError.NotFound, refused(missing))
    }

    @Test
    fun `editing frees the old shortcut at once and survives a restart`() {
        val store = newStore()
        val phrase = saved(store.addNow("old", roman = "aa"))
        saved(runBlocking { store.update(phrase.id, SmartPhraseDraft("new", romanShortcut = "bb")) })
        assertNull(store.match("aa"))
        assertEquals("new", store.match("bb")?.phrase?.text)
        val again = newStore()
        assertEquals(store.index.value.phrases, again.index.value.phrases)
    }

    @Test
    fun `a deleted phrase is gone at once and undo puts it back in its place`() {
        val store = newStore()
        val phrases = listOf("a", "b", "c").map { saved(store.addNow(it, roman = it)) }.reversed()
        assertEquals(phrases[1], runBlocking { store.delete(phrases[1].id) })
        assertNull(store.match("b"))
        assertNull(runBlocking { store.delete(phrases[1].id) })
        saved(runBlocking { store.restore(phrases[1]) })
        assertEquals(phrases, store.index.value.phrases)

        runBlocking { store.delete(phrases[1].id) }
        val newer = saved(store.addNow("other", roman = "b"))
        assertTrue(phrases.none { it.id == newer.id })
        assertIs<SmartPhraseError.ShortcutTaken>(refused(runBlocking { store.restore(phrases[1]) }))
    }

    @Test
    fun `a damaged file is set aside, not overwritten`() {
        File(dir, SmartPhraseStore.FILE_NAME).writeText("{ not json")
        val store = newStore()
        saved(store.addNow("a", roman = "a"))
        val kept = dir.listFiles().orEmpty().single { ".damaged-" in it.name }
        assertEquals("{ not json", kept.readText())
    }

    @Test
    fun `before the first load a change is refused and the saved phrases stay`() {
        val phrase = saved(newStore().addNow("a", roman = "a"))
        val locked = SmartPhraseStore(dir)
        assertEquals(SmartPhraseError.NotSaved, refused(locked.addNow("b", roman = "b")))
        runBlocking { locked.load() }
        assertEquals(listOf(phrase), locked.index.value.phrases)
    }

    @Test
    fun `search finds text and shortcuts, shortcuts first`() {
        val store = newStore()
        val home = saved(store.addNow("My address: Kathmandu", roman = "home"))
        val note = saved(store.addNow("I am at HOME", roman = "zz"))
        assertEquals(listOf(home, note), store.index.value.search("home"))
        assertEquals(listOf(home), store.index.value.search("kathm"))
        assertEquals(2, store.index.value.search(" ").size)
        assertTrue(store.index.value.search("none").isEmpty())
    }

    @Test
    fun `a lookup costs next to nothing with the most phrases`() {
        val index = SmartPhraseIndex(
            List(SmartPhraseRules.MAX_PHRASES) { SmartPhrase(it + 1L, "text $it", "क$it", "k$it") },
        )
        val before = "x".repeat(200) + " k1999"
        repeat(20_000) { index.match(before, "", "k1999") }
        val times = LongArray(20_000) {
            val start = System.nanoTime()
            index.match(before, "", "k1999")
            System.nanoTime() - start
        }.sorted()
        println("SMART_PHRASE_LOOKUP p50=${times[10_000]} ns p99=${times[19_800]} ns")
        assertTrue(times[10_000] < 200_000)
    }
}

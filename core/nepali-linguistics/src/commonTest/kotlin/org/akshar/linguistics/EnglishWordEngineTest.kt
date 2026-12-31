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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EnglishWordEngineTest {

    private val en = EnglishWordEngine.builtIn()

    private fun List<TransliterationCandidate>.texts() = map { it.text }
    private fun List<TransliterationCandidate>.autoCommitted() = singleOrNull { it.isAutoCommit }?.text

    @Test
    fun builtInStarterIsUsedWithoutExternalRows() {
        assertTrue(en.usesBuiltInStarter)
        assertTrue(en.size >= 400, "starter has ${en.size} words")
        assertTrue(en.isKnownEnglishWord("hello"))
        assertTrue(en.isKnownEnglishWord("Hello"))
        assertTrue(en.isKnownEnglishWord("HELLO"))
        assertFalse(en.isKnownEnglishWord("helo"))
        assertFalse(en.isKnownEnglishWord(""))
        // Proper nouns only match when capitalized.
        assertTrue(en.isKnownEnglishWord("Monday"))
        assertFalse(en.isKnownEnglishWord("monday"))
    }

    @Test
    fun prefixCompletion() {
        assertTrue("tomorrow" in en.wordsWithPrefix("tom"))
        val hel = en.wordsWithPrefix("hel", limit = 5)
        assertTrue("hello" in hel && "help" in hel)
        val s = en.suggest("tomo")
        assertEquals("tomo", s.first().text)
        assertTrue(s.first().isVerbatim)
        assertTrue("tomorrow" in s.texts())
        assertTrue(s.none { it.isAutoCommit }) // prefix of a known word: never auto-corrected
        assertEquals("Tomorrow", en.suggest("Tomo").texts()[1])
    }

    @Test
    fun conservativeAutocorrect() {
        assertEquals("the", en.suggest("teh").autoCommitted())
        assertEquals("the", en.suggest("hte").autoCommitted())
        assertEquals("receive", en.suggest("recieve").autoCommitted())
        assertEquals("world", en.suggest("wrold").autoCommitted())
        assertEquals("tomorrow", en.suggest("tomorow").autoCommitted())
        assertEquals("friend", en.suggest("freind").autoCommitted())
        val s = en.suggest("teh")
        assertEquals("the", s[0].text)
        assertEquals("teh", s[1].text)
        assertTrue(s[1].isVerbatim)
    }

    @Test
    fun autocorrectNeverTouchesSafeTokens() {
        // Known words.
        val known = en.suggest("work")
        assertEquals("work", known.first().text)
        assertTrue(known.none { it.isAutoCommit })
        // Short tokens, capitalized unknown tokens (possible names), prefixes of real words, ambiguity.
        assertTrue(en.suggest("th").none { it.isAutoCommit })
        assertTrue(en.suggest("Raj").none { it.isAutoCommit })
        assertTrue(en.suggest("Teh").none { it.isAutoCommit })
        assertTrue(en.suggest("goo").none { it.isAutoCommit })
        assertTrue(en.suggest("helo").none { it.isAutoCommit })
        // Disabled auto-correct still suggests the correction.
        val off = en.suggest("teh", autocorrectEnabled = false)
        assertTrue(off.none { it.isAutoCommit })
        assertTrue("the" in off.texts())
        // Non-word tokens are returned verbatim.
        assertEquals(listOf("user@example.com"), en.suggest("user@example.com").texts())
    }

    @Test
    fun overlayRejectionBlockingPersonalWordsAndShortcuts() {
        val overlay = UserLexiconOverlay()
        overlay.recordRejection("teh", "the", isPrivateSession = true)
        assertEquals("the", en.suggest("teh", overlay = overlay).autoCommitted())
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        assertEquals(null, en.suggest("teh", overlay = overlay).autoCommitted())

        val blocking = UserLexiconOverlay()
        blocking.blockWord("the")
        assertFalse("the" in en.suggest("teh", overlay = blocking).texts())

        val personal = UserLexiconOverlay()
        personal.addWord("Akshar", localeTag = "en")
        assertTrue("Akshar" in en.suggest("aks", overlay = personal).texts())
        val typed = en.suggest("akshar", overlay = personal)
        assertTrue(typed.none { it.isAutoCommit })

        val shortcuts = UserLexiconOverlay()
        shortcuts.addShortcut("addr", "Ward 10, Kathmandu")
        val s = en.suggest("addr", overlay = shortcuts)
        assertEquals("Ward 10, Kathmandu", s.first().text)
        assertFalse(s.first().isAutoCommit)
    }

    @Test
    fun loadedRowsReplaceStarterAndFilterOffensiveWords() {
        val tsv = "# akshar_en_v1.tsv (SCOWL)\nhello\t900\t0\nhelp\t800\t0\nhellish\t100\t1\nheliport\t50\t0\nNepal\t500\t0\n"
        val loaded = EnglishWordEngine.fromTsv(tsv)
        assertFalse(loaded.usesBuiltInStarter)
        assertEquals(5, loaded.size)
        assertFalse(loaded.isKnownEnglishWord("the"))
        assertTrue(loaded.isPossiblyOffensive("hellish"))
        assertFalse("hellish" in loaded.wordsWithPrefix("hel"))
        assertTrue("hellish" in loaded.wordsWithPrefix("hel", allowPossiblyOffensive = true))
        assertFalse("hellish" in loaded.suggest("hell").texts())
        assertTrue("hellish" in loaded.suggest("hell", allowPossiblyOffensive = true).texts())
        assertEquals("Nepal", loaded.suggest("nepa").texts()[1])
    }

    @Test
    fun nextWordPredictionAndCase() {
        assertEquals("you", en.suggest("", previousWord = "thank").first().text)
        assertEquals("morning", en.predictNextWords("Good").first().text)
        assertTrue(en.suggest("").isEmpty())
        assertEquals("THE", en.suggest("TEH").texts().firstOrNull { it != "TEH" })
    }

    @Test
    fun bilingualTransliterationRecognisesEnglishWords() {
        val tr = RomanizedNepaliTransliterator(englishEngine = en)
        val weather = tr.transliterate("weather")
        assertEquals("weather", weather.first().text)
        assertTrue(weather.first().isVerbatim)
        assertTrue(weather.none { it.isAutoCommit })
        assertEquals("monday", tr.transliterate("monday").first().text)
        // A token with an exact Nepali reading stays Nepali first.
        val jane = tr.transliterate("jane")
        assertEquals("जाने", jane.first().text)
        assertTrue(jane.first().isAutoCommit)
        // Without an engine the Phase 1 behaviour is unchanged.
        val phase1 = RomanizedNepaliTransliterator().transliterate("weather")
        assertTrue(phase1.first().isAutoCommit)
        assertFalse(phase1.first().isVerbatim)
        // Per-call engine overrides the constructor default.
        assertEquals("weather", RomanizedNepaliTransliterator().transliterate("weather", englishEngine = en).first().text)
    }

    @Test
    fun singlePassFromTsvMatchesReferenceParseTsvOnEdgeCases() {
        val cases = listOf(
            // BOM, CRLF, akshar-dict-v1 linear 255 scaling, column title, duplicates across case & tiers.
            "\uFEFF# akshar-dict-v1 locale=en-US\r\n" +
                "word\tfreq\tflags\r\n" +
                "Apple\t100\t16\r\n" +
                "Apple\t200\t36\r\n" +
                "apple\t50\t1\r\n" +
                "Banana\t128\t0\r\n" +
                "BANANA\t255\t0\r\n" +
                "don't\t150\t0\r\n" +
                "co-op\r\n" +
                "  zebra  \t10\t0\r\n",
            // Raw corpus counts > 1000 where a non-Latin row sets rawMax, plus whitespace-separated rows.
            "नेपाल\t100000\t0\n" +
                "hello   5000   0\n" +
                "Hello\t500\t1\n" +
                "world\n" +
                "world\t2000\t0\n" +
                "Zero\t0\t-3\n" +
                "Neg\t-10\t0\n",
            // Empty / comment-only falls back to built-in starter.
            "\uFEFF# comments only\n\n   \n",
        )
        val queries = listOf(
            "apple", "Apple", "banana", "Banana", "don't", "co-op",
            "zebra", "hello", "Hello", "world", "zero", "Zero", "neg", "Neg", "the",
        )
        for (tsv in cases) {
            val fast = EnglishWordEngine.fromTsv(tsv)
            val ref = EnglishWordEngine(rows = AksharDictionaryLoader.parseTsv(tsv))
            assertEquals(ref.usesBuiltInStarter, fast.usesBuiltInStarter)
            assertEquals(ref.size, fast.size)
            assertEquals(
                ref.topWords(100, allowPossiblyOffensive = true),
                fast.topWords(100, allowPossiblyOffensive = true),
            )
            assertEquals(
                ref.topWords(100, allowPossiblyOffensive = false),
                fast.topWords(100, allowPossiblyOffensive = false),
            )
            for (q in queries) {
                assertEquals(ref.isKnownEnglishWord(q), fast.isKnownEnglishWord(q), "isKnown($q)")
                assertEquals(ref.frequencyOf(q), fast.frequencyOf(q), "freq($q)")
                assertEquals(ref.isPossiblyOffensive(q), fast.isPossiblyOffensive(q), "offensive($q)")
                assertEquals(ref.wordsWithPrefix(q.take(2), 10, true), fast.wordsWithPrefix(q.take(2), 10, true))
                assertEquals(ref.suggest(q), fast.suggest(q), "suggest($q)")
            }
        }
    }
}

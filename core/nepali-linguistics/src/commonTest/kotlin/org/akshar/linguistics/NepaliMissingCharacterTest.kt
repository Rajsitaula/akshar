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

import org.akshar.linguistics.TieredTestLexicons.both
import org.akshar.linguistics.TieredTestLexicons.row
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * One character left out of a word: the corrector asks the lexicon for the typed word with one sign,
 * one letter or one conjunct member put back. Every word here is an invented letter string.
 */
class NepaliMissingCharacterTest {

    private companion object {
        const val HALANT = '\u094D'

        // Invented strings that hold every kind of character between them: vowel signs, a conjunct,
        // a doubled conjunct, a final halant, the visarga, both nasal signs, vowel letters.
        val WORDS = listOf(
            "किमालूड",
            "टस्पालिक",
            "दुःखालट",
            "पहाँटुक",
            "अंगालिट",
            "खट्टालु",
            "बआइलोट",
            "गफ्रामट",
            "झलकन्",
            "थोपट",
        )

        // A short word and the same word without the first member of its conjunct. The plain edit
        // distance between them (a consonant and a halant) is over the limit of a short word, and
        // the member is not the nasal of its neighbour, which an older rule already puts back.
        const val LONG = "टस्पाक"
        const val SHORT = "टपाक"

        fun isConsonant(c: Char): Boolean = c in '\u0915'..'\u0939'

        fun cost(typed: String, word: String): Double = NepaliAutocorrectEngine.missingCharacterCost(typed, word)

        /** [word] with one character taken out, or one conjunct member with its halant. */
        fun oneLess(word: String): Set<String> {
            val out = LinkedHashSet<String>()
            for (i in word.indices) {
                out.add(word.removeRange(i, i + 1))
                if (i + 2 < word.length && isConsonant(word[i]) && word[i + 1] == HALANT && isConsonant(word[i + 2])) {
                    out.add(word.removeRange(i, i + 2))
                    out.add(word.removeRange(i + 1, i + 3))
                }
                if (i + 2 == word.length && isConsonant(word[i]) && word[i + 1] == HALANT) out.add(word.take(i))
            }
            return out.filterTo(LinkedHashSet()) {
                it.length >= 2 && it != word && DevanagariUnicodeComposer.normalizeDevanagari(it) == it
            }
        }
    }

    @Test
    fun whatIsLeftOutDecidesTheCost() {
        assertEquals(NepaliAutocorrectEngine.VIRAMA_EDIT_COST, cost("झलकन", "झलकन्"))
        assertEquals(NepaliAutocorrectEngine.VIRAMA_EDIT_COST, cost("खटटालु", "खट्टालु"))
        assertEquals(NepaliAutocorrectEngine.NASAL_EDIT_COST, cost("पहाटुक", "पहाँटुक"))
        assertEquals(NepaliAutocorrectEngine.NASAL_EDIT_COST, cost("अगालिट", "अंगालिट"))
        assertEquals(NepaliAutocorrectEngine.MISSING_SIGN_COST, cost("कमालूड", "किमालूड"))
        assertEquals(NepaliAutocorrectEngine.MISSING_SIGN_COST, cost("थोपट", "थोपटा"))
        assertEquals(NepaliAutocorrectEngine.MISSING_SIGN_COST, cost("दुखालट", "दुःखालट"))
        assertEquals(NepaliAutocorrectEngine.MISSING_CONJUNCT_MEMBER_COST, cost("टपालिक", "टस्पालिक"))
        assertEquals(NepaliAutocorrectEngine.MISSING_CONJUNCT_MEMBER_COST, cost("टसालिक", "टस्पालिक"))
        assertEquals(NepaliAutocorrectEngine.MISSING_CONJUNCT_MEMBER_COST, cost("गफामट", "गफ्रामट"))
        // A last consonant with its halant is one slip as well.
        assertEquals(NepaliAutocorrectEngine.MISSING_CONJUNCT_MEMBER_COST, cost("झलक", "झलकन्"))
        assertEquals(NepaliAutocorrectEngine.GENERAL_EDIT_COST, cost("िमालूड", "किमालूड"))
        assertEquals(NepaliAutocorrectEngine.GENERAL_EDIT_COST, cost("किमालू", "किमालूड"))
        assertEquals(NepaliAutocorrectEngine.GENERAL_EDIT_COST, cost("बइलोट", "बआइलोट"))
        // A missing consonant costs the same whichever keys lie next to it.
        assertEquals(cost("थोट", "थोपट"), cost("थोट", "थोकट"))
    }

    @Test
    fun onlyOneCharacterPutBackHasSuchACost() {
        val no = WeightedEditDistance.EXCEEDED
        assertEquals(no, cost("थोपट", "थोपट"))
        assertEquals(no, cost("थोपट", "थोपत")) // another character, none missing
        assertEquals(no, cost("थोपट", "थोप")) // a character too many
        assertEquals(no, cost("थपट", "थोपटा")) // two signs missing in two places
        assertEquals(no, cost("किमाड", "किमालूड")) // a consonant with its vowel sign is two characters
        assertEquals(no, cost("झल", "झलकन्")) // three characters
        assertEquals(no, cost("थोप", "थोपटा")) // a last consonant with its vowel sign
    }

    @Test
    fun everyLexiconWordWithOneCharacterLeftOutIsFound() {
        for ((backing, lexicon) in both(WORDS.map { row(it, LexiconTier.COMMON, 500) })) {
            val engine = NepaliAutocorrectEngine(lexicon)
            var asked = 0
            for (word in WORDS) {
                for (typed in oneLess(word)) {
                    if (engine.isValidWord(typed)) continue
                    asked++
                    val hit = engine.corrections(typed, maxCandidates = 50).firstOrNull { it.word == word }
                    assertNotNull(hit, "$backing: $word is not found for $typed")
                    val slip = NepaliAutocorrectEngine.missingCharacterCost(typed, word)
                    assertTrue(slip <= NepaliAutocorrectEngine.GENERAL_EDIT_COST, "$backing: $typed")
                    assertTrue(hit.cost <= slip, "$backing: $word for $typed costs ${hit.cost}, over $slip")
                }
            }
            assertTrue(asked >= 40, "$backing: only $asked typed forms were asked")
        }
    }

    @Test
    fun aConjunctMemberLeftOutOfAShortWordIsFound() {
        for ((backing, lexicon) in both(listOf(row(LONG, LexiconTier.COMMON, 500)))) {
            val engine = NepaliAutocorrectEngine(lexicon)
            val hit = engine.corrections(SHORT).firstOrNull()
            assertEquals(LONG, hit?.word, backing)
            assertEquals(NepaliAutocorrectEngine.MISSING_CONJUNCT_MEMBER_COST, hit?.cost, backing)
            // The plain distance alone would not have reached it.
            assertTrue(engine.editCost(SHORT, LONG) > 1.0, backing)
        }
    }

    @Test
    fun aWordFoundThisWayIsSuggestedAndNeverCommitted() {
        for ((backing, lexicon) in both(WORDS.map { row(it, LexiconTier.COMMON, 1000) })) {
            val engine = NepaliAutocorrectEngine(lexicon)
            for ((typed, word) in listOf("टपालिक" to "टस्पालिक", "कमालूड" to "किमालूड", "दुखालट" to "दुःखालट")) {
                val hit = engine.corrections(typed).first()
                assertEquals(word, hit.word, backing)
                val label = "$backing: $typed"
                assertTrue(hit.confidence <= NepaliAutocorrectEngine.MISSING_CHARACTER_MAX_CONFIDENCE, label)
                assertTrue(hit.confidence < NepaliAutocorrectEngine.DEFAULT_AUTO_COMMIT_THRESHOLD, label)
                val listed = engine.suggest(typed, conservativeAutocorrectOptIn = true)
                assertEquals(word, listed.first().text, backing)
                assertTrue(listed.none { it.isAutoCommit }, "$backing: $typed")
            }
        }
    }

    @Test
    fun aRecognisedTypedWordGetsNoLongerNeighbour() {
        val rows = listOf(row(LONG, LexiconTier.COMMON, 900), row(SHORT, LexiconTier.RARE, 5))
        for ((backing, lexicon) in both(rows)) {
            val engine = NepaliAutocorrectEngine(lexicon)
            assertTrue(engine.isValidWord(SHORT), backing)
            assertTrue(engine.corrections(SHORT).none { it.word == LONG }, backing)
            assertTrue(engine.suggest(SHORT).first().isVerbatim, backing)
        }
    }

    @Test
    fun theEligibilityPolicyDecidesWhatMayBeOffered() {
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            for ((backing, lexicon) in both(listOf(row(LONG, tier, 600)))) {
                val label = "$tier ($backing)"
                val engine = NepaliAutocorrectEngine(lexicon)
                val mayBeOffered = tier in TieredTestLexicons.ORDINARY_TIERS ||
                    tier == LexiconTier.RARE || tier == LexiconTier.REGIONAL
                assertEquals(mayBeOffered, engine.corrections(SHORT).any { it.word == LONG }, label)
            }
        }
    }

    @Test
    fun personalAndBlockedWordsAreRespected() {
        val engine = NepaliAutocorrectEngine(TieredTestLexicons.binary(listOf(row(LONG, LexiconTier.COMMON, 500))))
        val blocking = UserLexiconOverlay()
        blocking.blockWord(LONG)
        assertTrue(engine.corrections(SHORT, overlay = blocking).none { it.word == LONG })

        val personal = UserLexiconOverlay()
        personal.addWord("गस्फाट", frequency = 300)
        val hit = engine.corrections("गफाट", overlay = personal).firstOrNull { it.word == "गस्फाट" }
        assertNotNull(hit)
        assertTrue(hit.isPersonal)
        assertEquals(NepaliAutocorrectEngine.MISSING_CONJUNCT_MEMBER_COST, hit.cost)
        val listed = engine.suggest("गफाट", conservativeAutocorrectOptIn = true, overlay = personal)
        assertTrue(listed.none { it.isAutoCommit })
    }

    @Test
    fun wordsThatAreNotOneCharacterApartAreLeftToTheOtherRules() {
        val engine = NepaliAutocorrectEngine(TieredTestLexicons.binary(listOf(row("किमालूड", LexiconTier.COMMON, 500))))
        // One phonetic slip, nothing missing: found as before, at the cost of that slip.
        val hit = engine.corrections("किमालुड").first()
        assertEquals("किमालूड", hit.word)
        assertEquals(NepaliAutocorrectEngine.PHONETIC_CONFUSION_COST, hit.cost)
        // Two characters missing in two places is not this rule's business.
        assertTrue(engine.corrections("कमाड").none { it.word == "किमालूड" })
    }
}

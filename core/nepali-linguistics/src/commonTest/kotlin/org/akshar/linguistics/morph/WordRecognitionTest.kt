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


package org.akshar.linguistics.morph

import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DictionaryRow
import org.akshar.linguistics.LexiconEligibilityConfig
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.LexiconTier
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.TieredTestLexicons
import org.akshar.linguistics.TieredTestLexicons.row
import org.akshar.linguistics.UserLexiconOverlay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [NepaliMorphology.recognise] is the one answer to "is this a word" for every feature. The
 * lexicons here hold roots with explicit tiers and almost no inflected form, so a form is known
 * only because the rules lead from it to a root, and it is treated as the tier of that root says.
 */
class WordRecognitionTest {

    private val rows: List<DictionaryRow> = listOf(
        row("घर", LexiconTier.COMMON, 700),
        row("गर्नु", LexiconTier.COMMON, 800),
        row("काठमाडौँ", LexiconTier.PROPER_NOUN, 500),
        row("अक्षता", LexiconTier.RARE, 40, low = DictionaryRow.FLAG_EXTENDED_VOCABULARY),
        row("झिल्के", LexiconTier.REGIONAL, 40),
        row("टिकटक", LexiconTier.UNVERIFIED, 30),
        row("विध्यालय", LexiconTier.MISSPELLING, 30),
        row("विद्यालय", LexiconTier.COMMON, 600),
        row("सम्झ", LexiconTier.FRAGMENT, 30),
        row("घरमा", LexiconTier.INFLECTED, 650),
    )

    private fun each(test: (String, org.akshar.linguistics.NepaliCoreLexicon) -> Unit) {
        for ((name, lexicon) in TieredTestLexicons.both(rows)) test(name, lexicon)
    }

    @Test
    fun aListedWordKeepsItsOwnRecord() = each { name, lexicon ->
        val known = NepaliMorphology.recognise("घरमा", lexicon)
        assertTrue(known.isListed, name)
        assertFalse(known.isForm, name)
        assertEquals(650, known.weight, name)
        assertEquals(LexiconTier.INFLECTED, known.tier, name)
        assertEquals("घरमा", known.root, name)
    }

    @Test
    fun aFormThatIsNotListedTakesTheTierOfItsRoot() = each { name, lexicon ->
        val ordinary = NepaliMorphology.recognise("घरहरूलाई", lexicon)
        assertTrue(ordinary.isForm, name)
        assertFalse(ordinary.isListed, name)
        assertEquals("घर", ordinary.root, name)
        assertEquals(LexiconTier.INFLECTED, ordinary.tier, name)
        assertEquals(LexiconTier.INFLECTED, NepaliMorphology.recognise("काठमाडौँमा", lexicon).tier, name)
        assertEquals(LexiconTier.INFLECTED, NepaliMorphology.recognise("गर्छु", lexicon).tier, name)
        assertEquals(LexiconTier.RARE, NepaliMorphology.recognise("अक्षताहरू", lexicon).tier, name)
        assertEquals(LexiconTier.REGIONAL, NepaliMorphology.recognise("झिल्केलाई", lexicon).tier, name)
        assertEquals(LexiconTier.UNVERIFIED, NepaliMorphology.recognise("टिकटकमा", lexicon).tier, name)
    }

    @Test
    fun everyFeatureGetsThePolicyOfTheFormsTier() = each { name, lexicon ->
        val ordinary = NepaliMorphology.recognise("घरहरूलाई", lexicon)
        val rare = NepaliMorphology.recognise("अक्षताहरू", lexicon)
        val unverified = NepaliMorphology.recognise("टिकटकमा", lexicon)
        for (feature in LexiconFeature.entries) {
            assertEquals(CandidateUse.NORMAL, ordinary.eligibility(feature)?.use, "$name $feature")
            val policy = org.akshar.linguistics.LexiconEligibilityPolicy
            assertEquals(policy.ofTier(feature, LexiconTier.RARE), rare.eligibility(feature), "$name $feature")
            val expected = policy.ofTier(feature, LexiconTier.UNVERIFIED)
            assertEquals(expected, unverified.eligibility(feature), "$name $feature")
        }
        // Tiers 7, 8 and 9 are never a correct word that autocorrection may produce.
        assertEquals(CandidateUse.NEVER, unverified.eligibility(LexiconFeature.AUTOCORRECTION)?.use, name)
        assertNull(NepaliMorphology.recognise("विध्यालयमा", lexicon).eligibility(LexiconFeature.AUTOCORRECTION), name)
    }

    @Test
    fun aFragmentOrAMisspellingIsNeitherAWordNorARoot() = each { name, lexicon ->
        for (word in listOf("विध्यालय", "सम्झ")) {
            val known = NepaliMorphology.recognise(word, lexicon)
            assertTrue(known.isListed, "$name $word")
            assertFalse(known.isKnown(), "$name $word")
            assertFalse(NepaliMorphology.isRecognised(word, lexicon), "$name $word")
        }
        // Nothing is built on them: the misspelt root does not make its case form a word.
        for (form in listOf("विध्यालयमा", "विध्यालयहरूको")) {
            assertFalse(NepaliMorphology.isRecognised(form, lexicon), "$name $form")
            assertNull(NepaliMorphology.analyze(form, lexicon), "$name $form")
            assertFalse(NepaliWordForms.isKnown(form, lexicon), "$name $form")
            assertFalse(NepaliMorphologyEngine.isValidInflectedDevanagari(form, lexicon), "$name $form")
            assertFalse(NepaliAutocorrectEngine(lexicon).isValidWord(form), "$name $form")
        }
        assertTrue(NepaliMorphology.isRecognised("विद्यालयमा", lexicon), name)
    }

    @Test
    fun theOlderEntryPointsGiveTheSameAnswer() = each { name, lexicon ->
        val engine = NepaliAutocorrectEngine(lexicon)
        val words = listOf(
            "घर", "घरहरूलाई", "गर्छु", "गरेको", "टिकटकमा", "अक्षताहरू", "घरक", "गर्छुु", "विध्यालय", "कखग",
        )
        for (word in words) {
            val known = NepaliMorphology.isRecognised(word, lexicon)
            assertEquals(known, NepaliWordForms.isKnown(word, lexicon), "$name isKnown $word")
            assertEquals(known, engine.isValidWord(word), "$name isValidWord $word")
            assertEquals(known, lexicon.lookup(word).isWord, "$name lookup $word")
        }
    }

    @Test
    fun lookupReportsAFormAndItsRoot() = each { name, lexicon ->
        val form = lexicon.lookup("घरहरूलाई")
        assertTrue(form.isWord, name)
        assertTrue(form.isForm, name)
        assertEquals("घर", form.root, name)
        assertEquals(LexiconTier.INFLECTED, form.tier, name)
        assertTrue(form.frequency in 1..700, "$name ${form.frequency}")
        val stored = lexicon.lookup("घरमा")
        assertFalse(stored.isForm, name)
        assertEquals("घर", stored.root, name)
        assertEquals(650, stored.frequency, name)
        val root = lexicon.lookup("घर")
        assertNull(root.root, name)
        assertFalse(lexicon.lookup("कखग").isWord, name)
    }

    @Test
    fun aDerivedWeightFollowsTheRootAndNeverBeatsAStoredRecord() = each { name, lexicon ->
        val common = NepaliMorphology.recognise("घरलाई", lexicon).weight
        val rare = NepaliMorphology.recognise("अक्षतालाई", lexicon).weight
        assertTrue(common in 1..MorphWeights.MAX_DERIVED, "$name $common")
        assertTrue(common > rare, "$name $common $rare")
        assertTrue(common <= 700, "$name a form is not more frequent than its root: $common")
        val longer = NepaliMorphology.recognise("घरहरूलाई", lexicon).weight
        assertTrue(longer <= common, "$name $longer $common")
        assertEquals(650, NepaliMorphology.recognise("घरमा", lexicon).weight, name)
        assertEquals(0, NepaliMorphology.recognise("कखग", lexicon).weight, name)
    }

    @Test
    fun answersComeFromOneBoundedTableOfTheLexicon() = each { name, lexicon ->
        val first = NepaliMorphology.recognise("घरहरूलाई", lexicon)
        assertSame(first, NepaliMorphology.recognise("घरहरूलाई", lexicon), name)
        assertSame(first, lexicon.recognitionCache.get("घरहरूलाई"), name)
        // Far more words than slots: the table does not grow, and every answer stays right.
        val capacity = lexicon.recognitionCache.capacity
        for (i in 0 until capacity * 3) {
            val word = "घर" + ('क' + (i % 30)) + ('क' + ((i / 30) % 30)) + ('क' + (i / 900))
            assertFalse(NepaliMorphology.isRecognised(word, lexicon), "$name $word")
        }
        assertEquals(capacity, lexicon.recognitionCache.capacity, name)
        val again = NepaliMorphology.recognise("घरहरूलाई", lexicon)
        assertTrue(again.isForm, name)
        assertEquals(first.weight, again.weight, name)
        assertEquals("घर", again.root, name)
    }

    @Test
    fun aCacheOfAnySizeGivesTheSameAnswers() {
        val small = RecognitionCache(slots = 2)
        assertEquals(2, small.capacity)
        assertEquals(8, RecognitionCache(slots = 5).capacity)
        val lexicon = TieredTestLexicons.core(rows)
        val one = NepaliMorphology.recognise("घरमा", lexicon)
        val two = NepaliMorphology.recognise("घरलाई", lexicon)
        small.put(one)
        small.put(two)
        val found = listOfNotNull(small.get("घरमा"), small.get("घरलाई"))
        assertTrue(found.isNotEmpty())
        for (r in found) assertTrue(r === one || r === two)
        assertNull(small.get("घरको"))
    }

    @Test
    fun theUsersWordsOutrankTheTableAndAreNotRememberedInIt() = each { name, lexicon ->
        val overlay = UserLexiconOverlay()
        assertFalse(NepaliMorphology.isRecognised("झ्यापुलीमा", lexicon, overlay), name)
        overlay.addWord("झ्यापुली")
        val personal = NepaliMorphology.recognise("झ्यापुली", lexicon, overlay)
        assertTrue(personal.isPersonal, name)
        assertEquals(CandidateUse.NORMAL, personal.eligibility(LexiconFeature.AUTOCORRECTION)?.use, name)
        assertTrue(NepaliMorphology.isRecognised("झ्यापुलीमा", lexicon, overlay), name)
        // Without the overlay the lexicon still does not know the word or its form.
        assertFalse(NepaliMorphology.isRecognised("झ्यापुली", lexicon), name)
        assertFalse(NepaliMorphology.isRecognised("झ्यापुलीमा", lexicon), name)
        overlay.blockWord("घरमा")
        assertFalse(NepaliMorphology.isRecognised("घरमा", lexicon, overlay), name)
        assertTrue(NepaliMorphology.isRecognised("घरमा", lexicon), name)
    }

    @Test
    fun withTiersOffEveryListedWordIsARootAgain() {
        val lexicon = TieredTestLexicons.core(rows, config = LexiconEligibilityConfig.TIERS_OFF)
        assertTrue(NepaliMorphology.isRecognised("विध्यालय", lexicon))
        assertTrue(NepaliMorphology.isRecognised("विध्यालयमा", lexicon))
    }

    @Test
    fun nextWordPredictionJudgesAnUnlistedFormByItsRoot() {
        val bigrams = listOf(
            TieredTestLexicons.bigram("मेरो", "घरहरूमा", 90),
            TieredTestLexicons.bigram("मेरो", "टिकटकमा", 95),
            TieredTestLexicons.bigram("मेरो", "अक्षताहरू", 85),
        )
        for ((name, lexicon) in TieredTestLexicons.both(rows + row("मेरो", LexiconTier.COMMON, 900), bigrams)) {
            val next = NepaliWordPredictor(lexicon).predictNextWords("मेरो", maxCandidates = 5).map { it.text }
            assertTrue("घरहरूमा" in next, "$name $next")
            // A form of an unverified or a rare root is not offered unasked, as its root is not.
            assertFalse("टिकटकमा" in next, "$name $next")
            assertFalse("अक्षताहरू" in next, "$name $next")
        }
    }

    @Test
    fun theLenientAnswerOnlyAddsJoinedWordsAndWeakRoots() = each { name, lexicon ->
        val joined = NepaliMorphology.recognise("गर्दैछ", lexicon, weakRoots = true)
        assertFalse(joined.isKnown(), name)
        assertTrue(joined.isKnown(Spelling.JOINED, weakRoots = true), name)
        assertNotNull(joined.analysis, name)
        // An accepted alternative is not a joined word; it is left alone by the caller that asks for it.
        val alternative = NepaliMorphology.recognise("घरहरु", lexicon, weakRoots = true)
        assertFalse(alternative.isKnown(Spelling.JOINED, weakRoots = true), name)
        assertTrue(alternative.isKnown(Spelling.ALTERNATIVE), name)
        assertTrue(alternative.isKnown(Spelling.MISSPELT), name)
        assertFalse(alternative.isForm, name)
    }

    @Test
    fun aShapingJoinerDoesNotHideAWord() = each { name, lexicon ->
        val plain = NepaliMorphology.recognise("घरमा", lexicon)
        val joined = NepaliMorphology.recognise("घर\u200Cमा", lexicon)
        assertTrue(joined.isKnown(), name)
        assertEquals(plain.weight, joined.weight, name)
        assertEquals("घरमा", joined.word, name)
        // The eyelash joiner is part of the spelling and stays.
        assertEquals("गर\u094D\u200Dयो", NepaliMorphology.recognise("गर\u094D\u200Dयो", lexicon).word, name)
    }

    @Test
    fun aDerivedWeightIsWholeStepsBelowTheRoot() = each { name, lexicon ->
        val form = NepaliMorphology.recognise("अक्षतालाई", lexicon)
        val analysis = assertNotNull(form.analysis, name)
        assertFalse(form.isListed, name)
        val root = lexicon.entry(analysis.root)?.frequency ?: 0
        assertEquals(MorphWeights.derive(root, analysis), form.weight, name)
        assertTrue(form.weight in MorphWeights.FLOOR..MorphWeights.MAX_DERIVED, name)
        assertEquals(MorphWeights.FLOOR, MorphWeights.derive(MorphWeights.FLOOR, analysis), name)
        assertTrue(MorphWeights.derive(1000, analysis) <= MorphWeights.MAX_DERIVED, name)
        assertEquals(20, MorphWeights.derive(520, analysis) - MorphWeights.derive(500, analysis), name)
    }

    @Test
    fun aWeakFormIsLeftAloneButIsNotEvidence() = each { name, lexicon ->
        val form = NepaliMorphology.recognise("अक्षतालाई", lexicon)
        assertFalse(form.isWeakForm, name)
        assertTrue(form.isKnown(), name)
        val strict = lexicon.withEligibility(lexicon.eligibility.copy(weakFormMaxWeight = form.weight))
        val weak = NepaliMorphology.recognise("अक्षतालाई", strict)
        assertTrue(weak.isWeakForm, name)
        assertEquals(LexiconTier.UNVERIFIED, weak.tier, name)
        assertFalse(weak.isKnown(), name)
        assertTrue(weak.isKnown(Spelling.JOINED, weakRoots = true), name)
        assertFalse(NepaliMorphology.isRecognised("अक्षतालाई", strict), name)
        // A form with more behind it and a listed word are not touched.
        val common = NepaliMorphology.recognise("घरहरूलाई", strict)
        assertFalse(common.isWeakForm, "$name ${common.weight} ${form.weight}")
        assertTrue(common.isKnown(), name)
        assertFalse(NepaliMorphology.recognise("घरमा", strict).isWeakForm, name)
    }

    @Test
    fun aRefusedRareEntryStillHostsEndingsAsTheFormOfACommonWord() {
        val pair = listOf(
            row("आगो", LexiconTier.COMMON, 470),
            row("आगा", LexiconTier.RARE, 4, low = DictionaryRow.FLAG_EXTENDED_VOCABULARY),
        )
        for ((name, lexicon) in TieredTestLexicons.both(pair)) {
            val form = NepaliMorphology.recognise("आगाको", lexicon)
            assertTrue(form.isForm, name)
            assertTrue(form.isKnown(), name)
        }
    }
}

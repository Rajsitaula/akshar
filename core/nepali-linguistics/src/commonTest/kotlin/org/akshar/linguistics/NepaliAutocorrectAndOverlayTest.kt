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
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NepaliAutocorrectAndOverlayTest {

    private val engine = NepaliAutocorrectEngine()

    private fun List<TransliterationCandidate>.texts() = map { it.text }

    // ------------------------------------------------------------------ edit costs

    @Test
    fun phoneticConfusionsAreCheap() {
        val e = NepaliAutocorrectEngine.PHONETIC_CONFUSION_COST
        assertEquals(e, engine.editCost("बिद्यार्थी", "विद्यार्थी")) // ब/व
        assertEquals(e, engine.editCost("शहर", "सहर")) // श/स
        assertEquals(e, engine.editCost("षहर", "सहर")) // ष/स
        assertEquals(e, engine.editCost("पानि", "पानी")) // ि/ी
        assertEquals(e, engine.editCost("दुध", "दूध")) // ु/ू
        assertEquals(e, engine.editCost("गुण", "गुन")) // ण/न
        assertEquals(e, engine.editCost("टाढा", "ताढा")) // त/ट
        assertEquals(e, engine.editCost("डर", "दर")) // द/ड
        assertEquals(e, engine.editCost("हुँदा", "हुंदा")) // ँ/ं
        assertTrue(NepaliAutocorrectEngine.isPhoneticConfusion('श', 'ष'))
        assertFalse(NepaliAutocorrectEngine.isPhoneticConfusion('क', 'ख'))
    }

    @Test
    fun anAcceptedAlternativeIsLeftAsTypedAndItsStandardSpellingIsOffered() {
        // हरु for हरू is in common use and is not the standard: recognized, never replaced, and the
        // standard spelling one tap away.
        for (typed in listOf("घरहरु", "घरहरुको")) {
            val standard = typed.replace("हरु", "हरू")
            assertTrue(engine.isValidWord(typed), typed)
            assertEquals(NepaliAutocorrectEngine.SpellingConfidence.RECOGNISED, engine.spellingConfidence(typed))
            assertEquals(standard, engine.standardSpelling(typed))
            val row = engine.suggest(typed, conservativeAutocorrectOptIn = true)
            assertEquals(listOf(typed, standard), row.take(2).texts())
            assertTrue(row.first().isVerbatim, typed)
            assertTrue(row.none { it.isAutoCommit }, typed)
        }
        // The standard spelling and a plain word have nothing to recommend.
        for (typed in listOf("घरहरू", "घर")) assertNull(engine.standardSpelling(typed), typed)
        // No feature produces the alternative: a completion is the standard form.
        val completions = NepaliWordPredictor().predictCompletions("घरहर").map { it.text }
        assertTrue(completions.none { it.contains("हरु") }, completions.toString())
        // A confirmed mistake (the eyelash left out) is not of this class.
        assertNull(engine.standardSpelling("गर्यो"))
    }

    @Test
    fun bakamanNeighbourAndGeneralEditCosts() {
        // a = ब and s = क are neighbouring keys on the Bakaman layout.
        assertTrue(NepaliAutocorrectEngine.isBakamanNeighbour('ब', 'क'))
        assertEquals(NepaliAutocorrectEngine.ADJACENT_KEY_COST, engine.editCost("बमल", "कमल"))
        assertEquals(NepaliAutocorrectEngine.GENERAL_EDIT_COST, engine.editCost("हमल", "कमल"))
        assertEquals(NepaliAutocorrectEngine.GENERAL_EDIT_COST, engine.editCost("कमल", "कमलो"))
        assertEquals(0.0, engine.editCost("नेपाल", "नेपाल"))
    }

    @Test
    fun correctionsFindTheIntendedWord() {
        assertEquals("विद्यार्थी", engine.corrections("बिद्यार्थी").first().word)
        assertEquals("सहर", engine.corrections("शहर").first().word)
        assertEquals("पानी", engine.corrections("पानि").first().word)
        assertEquals("नमस्ते", engine.corrections("नमश्ते").first().word)
        assertEquals("धन्यवाद", engine.corrections("धन्यबाद").first().word)
        assertTrue(engine.corrections("बिद्यार्थी").first().confidence >= NepaliAutocorrectEngine.DEFAULT_AUTO_COMMIT_THRESHOLD)
    }

    // ------------------------------------------------------------------ conservative gating

    @Test
    fun directTypingIsSuggestionsOnlyByDefault() {
        val s = engine.suggest("बिद्यार्थी")
        assertTrue(s.none { it.isAutoCommit })
        assertEquals("विद्यार्थी", s.first().text)
        assertTrue(s.any { it.text == "बिद्यार्थी" && it.isVerbatim })
    }

    @Test
    fun optInAutocorrectCommitsOnlyConfidentCorrections() {
        val s = engine.suggest("बिद्यार्थी", conservativeAutocorrectOptIn = true)
        assertEquals("विद्यार्थी", s.first().text)
        assertTrue(s.first().isAutoCommit)
        assertEquals(1, s.count { it.isAutoCommit })
        // Above the confidence threshold only.
        assertTrue(engine.suggest("बिद्यार्थी", conservativeAutocorrectOptIn = true, autoCommitThreshold = 0.99).none { it.isAutoCommit })
        // A general edit (missing anusvara) is never confident enough.
        assertTrue(engine.suggest("काठमाडौ", conservativeAutocorrectOptIn = true).none { it.isAutoCommit })
    }

    @Test
    fun validShortAndProperNounTokensAreNeverAutoCorrected() {
        val valid = engine.suggest("सहर", conservativeAutocorrectOptIn = true)
        assertEquals("सहर", valid.first().text)
        assertTrue(valid.none { it.isAutoCommit })
        assertTrue(engine.suggest("कम", conservativeAutocorrectOptIn = true).none { it.isAutoCommit })
        assertTrue(engine.suggest("बिद्यार्थी", conservativeAutocorrectOptIn = true, isLikelyProperNoun = true).none { it.isAutoCommit })
    }

    // ------------------------------------------------------------------ overlay: rejection learning

    @Test
    fun rejectionLearningSuppressesTheCorrection() {
        val overlay = UserLexiconOverlay()
        assertTrue(overlay.recordRejection("बिद्यार्थी", "विद्यार्थी", isPrivateSession = false))
        assertEquals(1, overlay.rejectionCount("बिद्यार्थी", "विद्यार्थी"))
        assertTrue(overlay.isCorrectionSuppressed("बिद्यार्थी", "विद्यार्थी"))
        val s = engine.suggest("बिद्यार्थी", conservativeAutocorrectOptIn = true, overlay = overlay)
        assertTrue(s.none { it.isAutoCommit })
        assertTrue("विद्यार्थी" in s.texts()) // still offered as a suggestion
        overlay.recordRejection("बिद्यार्थी", "विद्यार्थी", isPrivateSession = false)
        assertEquals(2, overlay.rejectionCount("बिद्यार्थी", "विद्यार्थी"))
        overlay.clearRejections()
        assertEquals(0, overlay.rejectionCount("बिद्यार्थी", "विद्यार्थी"))
    }

    @Test
    fun privateSessionNeverLearns() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("सितौला")
        val before = overlay.snapshot
        val exportBefore = overlay.exportToTsv()
        assertFalse(overlay.recordRejection("बिद्यार्थी", "विद्यार्थी", isPrivateSession = true))
        assertFalse(overlay.recordRejection("teh", "the", isPrivateSession = true))
        assertSame(before, overlay.snapshot)
        assertEquals(exportBefore, overlay.exportToTsv())
        assertEquals(0, overlay.rejectionCount("बिद्यार्थी", "विद्यार्थी"))
        assertFalse(overlay.isCorrectionSuppressed("बिद्यार्थी", "विद्यार्थी"))
        assertTrue(engine.suggest("बिद्यार्थी", conservativeAutocorrectOptIn = true, overlay = overlay).first().isAutoCommit)
    }

    // ------------------------------------------------------------------ overlay: personal words, blocked, shortcuts

    @Test
    fun personalWordsAreValidBoostedAndCompleted() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("सितौला", frequency = 500)
        assertTrue(overlay.isPersonalWord("सितौला"))
        assertEquals("ne", overlay.personalWord("सितौला")?.localeTag)
        assertTrue(engine.isValidWord("सितौला", overlay))
        val typed = engine.suggest("सितौला", conservativeAutocorrectOptIn = true, overlay = overlay)
        assertEquals("सितौला", typed.first().text)
        assertTrue(typed.none { it.isAutoCommit })
        // Misspelling of a personal word is corrected towards it.
        assertEquals("सितौला", engine.corrections("शितौला", overlay = overlay).first().word)
        // Completion through the predictor and the Romanized transliterator.
        assertEquals("सितौला", NepaliWordPredictor().predictCompletions("सितौ", overlay = overlay).first().text)
        assertEquals("सितौला", RomanizedNepaliTransliterator().transliterate("sitaula", overlay = overlay).first().text)
    }

    @Test
    fun blockedWordsAreNeverSuggested() {
        val overlay = UserLexiconOverlay()
        overlay.blockWord("विद्यार्थी")
        assertTrue(overlay.isBlocked("विद्यार्थी"))
        assertTrue(engine.corrections("बिद्यार्थी", overlay = overlay).none { it.word == "विद्यार्थी" })
        assertTrue(engine.suggest("बिद्यार्थी", overlay = overlay).none { it.text == "विद्यार्थी" })
        assertTrue(NepaliWordPredictor().predictCompletions("विद्या", maxCandidates = 8, overlay = overlay).none { it.text == "विद्यार्थी" })
        assertTrue(RomanizedNepaliTransliterator().transliterate("bidyarthi", overlay = overlay).none { it.text == "विद्यार्थी" })
        overlay.unblockWord("विद्यार्थी")
        assertFalse(overlay.isBlocked("विद्यार्थी"))
    }

    @Test
    fun textExpansionShortcuts() {
        val overlay = UserLexiconOverlay()
        overlay.addShortcut("नम", "नमस्ते, आरामै हुनुहुन्छ?")
        overlay.addShortcut("addr", "Ward 10, Kathmandu")
        assertEquals("नमस्ते, आरामै हुनुहुन्छ?", overlay.expansionFor("नम"))
        assertEquals("Ward 10, Kathmandu", overlay.expansionFor("Addr"))

        val predicted = NepaliWordPredictor().predictCompletions("नम", overlay = overlay)
        assertEquals("नमस्ते, आरामै हुनुहुन्छ?", predicted.first().text)
        assertFalse(predicted.first().isAutoCommit)

        val corrected = engine.suggest("नम", overlay = overlay)
        assertEquals("नमस्ते, आरामै हुनुहुन्छ?", corrected.first().text)

        val romanized = RomanizedNepaliTransliterator().transliterate("addr", overlay = overlay)
        assertEquals("Ward 10, Kathmandu", romanized.first().text)
        assertFalse(romanized.first().isAutoCommit)
        assertTrue(romanized.size <= 5)
        overlay.removeShortcut("addr")
        assertNull(overlay.expansionFor("addr"))
    }

    @Test
    fun offensiveWordsNeedExplicitPermission() {
        val lex = AksharDictionaryLoader.loadNepaliLexicon("गालीशब्द\t900\t1\n")
        val ac = NepaliAutocorrectEngine(lex)
        assertTrue(ac.corrections("गालीसब्द").none { it.word == "गालीशब्द" })
        assertEquals("गालीशब्द", ac.corrections("गालीसब्द", allowPossiblyOffensive = true).first().word)
        assertTrue(ac.suggest("गालीसब्द").none { it.text == "गालीशब्द" })
        assertTrue(ac.suggest("गालीसब्द", allowPossiblyOffensive = true).any { it.text == "गालीशब्द" })
    }

    // ------------------------------------------------------------------ overlay: persistence

    @Test
    fun exportImportRoundTrip() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("सितौला", 500)
        overlay.addWord("Akshar", 300, "en")
        overlay.addShortcut("नम", "नमस्ते,\tआरामै\nहुनुहुन्छ?")
        overlay.blockWord("खराब")
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        val tsv = overlay.exportToTsv()
        assertTrue(tsv.startsWith(UserLexiconOverlay.TSV_HEADER))

        val copy = UserLexiconOverlay()
        assertEquals(5, copy.importFromTsv(tsv))
        assertEquals(tsv, copy.exportToTsv())
        assertEquals("नमस्ते,\tआरामै\nहुनुहुन्छ?", copy.expansionFor("नम"))
        assertEquals("en", copy.personalWord("akshar")?.localeTag)
        assertTrue(copy.isBlocked("खराब"))
        assertTrue(copy.isCorrectionSuppressed("teh", "the"))
    }

    @Test
    fun importPlainWordListAndReplace() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("पुरानो")
        assertEquals(2, overlay.importFromTsv("# my list\nअक्षरा\t250\nhello\n"))
        assertEquals(250, overlay.personalWord("अक्षरा")?.frequency)
        assertEquals("en", overlay.personalWord("hello")?.localeTag)
        assertTrue(overlay.isPersonalWord("पुरानो"))
        overlay.importFromTsv("word\tनयाँ\t100\tne\n", replace = true)
        assertFalse(overlay.isPersonalWord("पुरानो"))
        assertTrue(overlay.isPersonalWord("नयाँ"))
        // Blocking removes a personal word; adding it again unblocks it.
        overlay.blockWord("नयाँ")
        assertFalse(overlay.isPersonalWord("नयाँ"))
        overlay.addWord("नयाँ")
        assertFalse(overlay.isBlocked("नयाँ"))
        overlay.clear()
        assertTrue(overlay.snapshot.isEmpty)
    }

    @Test
    fun snapshotsAreImmutable() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("एक")
        val first = overlay.snapshot
        overlay.addWord("दुई")
        overlay.blockWord("तीन")
        assertEquals(listOf("एक"), first.personalWords.map { it.word })
        assertTrue(first.blockedWords.isEmpty())
        assertEquals(setOf("एक", "दुई"), overlay.snapshot.personalWords.map { it.word }.toSet())
        assertEquals(listOf("एक"), UserLexiconOverlay(first).snapshot.personalWords.map { it.word })
    }
}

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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PersonalizationOverlayAndRankingTest {

    private val lexicon = NepaliCoreLexicon.default()
    private val english = EnglishWordEngine.builtIn()
    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = english,
        enhancementConfig = TransliterationEnhancementConfig.DISABLED,
    )
    private val archATransliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = english,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )
    private val predictor = NepaliWordPredictor(lexicon)
    private val autocorrect = NepaliAutocorrectEngine(lexicon)

    private fun List<TransliterationCandidate>.texts(): List<String> = map { it.text }
    private fun List<TransliterationCandidate>.autoCommitText(): String? = firstOrNull { it.isAutoCommit }?.text

    // ------------------------------------------------------------------ B1: Normalizer & dedupe

    @Test
    fun normalizerDeduplicatesNuktaCombiningMarksEyelashRaJoinersAndCase() {
        // Precomposed vs decomposed nukta: क़ (U+0958) vs क + ़ (U+0915 U+093C).
        assertEquals(
            PersonalizationNormalizer.lookupKey("\u0958"),
            PersonalizationNormalizer.lookupKey("\u0915\u093C"),
        )
        assertEquals("\u0915\u093C", PersonalizationNormalizer.normalizeDisplay("\u0958"))

        // Misordered combining marks: क + ं + ि vs किं.
        assertEquals(
            PersonalizationNormalizer.lookupKey("\u0915\u0902\u093F"),
            PersonalizationNormalizer.lookupKey("\u0915\u093F\u0902"),
        )
        assertEquals("\u0915\u093F\u0902", PersonalizationNormalizer.normalizeDisplay("\u0915\u0902\u093F"))

        // Alternate eyelash-ra (ऱ्) vs preferred eyelash-ra (र्‍) share one lookup key,
        // while normalizeDisplay preserves the saved eyelash-ra form verbatim.
        val altEyelash = "\u0917\u0931\u094D\u092F\u094B" // गऱ्यो
        val prefEyelash = "\u0917\u0930\u094D\u200D\u092F\u094B" // गर्‍यो
        assertEquals(
            PersonalizationNormalizer.lookupKey(altEyelash),
            PersonalizationNormalizer.lookupKey(prefEyelash),
        )
        assertEquals(altEyelash, PersonalizationNormalizer.normalizeDisplay(altEyelash))
        assertEquals(prefEyelash, PersonalizationNormalizer.normalizeDisplay(prefEyelash))

        // Orphan leading and trailing ZWJ/ZWNJ are stripped; medial joiners are preserved.
        assertEquals(prefEyelash, PersonalizationNormalizer.normalizeDisplay("  \u200D$prefEyelash\u200C  "))
        assertEquals(prefEyelash, PersonalizationNormalizer.lookupKey("\u200C\u200D$prefEyelash\u200D\u200C"))
        assertEquals("", PersonalizationNormalizer.normalizeDisplay(" \u200D\u200C "))

        // Latin case folding dedupes on lookupKey while keeping display case.
        assertEquals(
            PersonalizationNormalizer.lookupKey("Kathmandu"),
            PersonalizationNormalizer.lookupKey("kathmandu"),
        )
        assertEquals("Kathmandu", PersonalizationNormalizer.normalizeDisplay("  Kathmandu  "))

        // Overlay maps dedupe all four classes to a single entry and preserve manual eyelash-ra display text.
        val overlay = UserLexiconOverlay()
        overlay.addWord("\u0958लम")
        overlay.addWord("\u0915\u093Cलम")
        assertEquals(1, overlay.snapshot.personalWords.size)

        overlay.addWord("\u0915\u0902\u093Fतु")
        overlay.addWord("\u0915\u093F\u0902तु")
        assertEquals(2, overlay.snapshot.personalWords.size)

        overlay.addWord("Kathmandu", localeTag = "en")
        overlay.addWord("kathmandu", localeTag = "en")
        assertEquals(3, overlay.snapshot.personalWords.size)

        val eyelashOverlay = UserLexiconOverlay()
        eyelashOverlay.addWord(altEyelash, frequency = 900)
        assertEquals(altEyelash, eyelashOverlay.personalWord(prefEyelash)?.word)
        assertTrue(altEyelash in predictor.predictCompletions("\u0917\u0930\u094D\u200D", overlay = eyelashOverlay).texts())
        eyelashOverlay.addWord(prefEyelash, frequency = 900)
        assertEquals(1, eyelashOverlay.snapshot.personalWords.size)
    }

    @Test
    fun lookupKeyFastPathReturnsSameInstanceAndMatchesSlowPathOnEdgeCases() {
        val alreadyKeys = listOf(
            "",
            "kathmandu",
            "hello-world",
            "don't",
            "नमस्ते",
            "गर्\u200Dयो",
            "क्\u200Cष",
            "\u0929",
            "\u0931",
            "\u0931\u093C\u094D",
            "\u0915\u093C\u093F\u0902",
        )
        for (k in alreadyKeys) {
            val copy = StringBuilder(k).toString()
            assertSame(copy, PersonalizationNormalizer.lookupKey(copy), "lookupKey same instance for $k")
            assertSame(copy, PersonalizationNormalizer.normalizeDisplay(copy), "normalizeDisplay same instance for $k")
        }
        // Cases that MUST take the slow path and normalize accurately.
        assertEquals("kathmandu", PersonalizationNormalizer.lookupKey("Kathmandu"))
        assertEquals("kathmandu", PersonalizationNormalizer.lookupKey("  kathmandu "))
        assertEquals("kathmandu", PersonalizationNormalizer.lookupKey("\u00A0kathmandu\u00A0"))
        assertEquals("é", PersonalizationNormalizer.lookupKey("É"))
        assertEquals("गर्\u200Dयो", PersonalizationNormalizer.lookupKey("गऱ्यो"))
        assertEquals("गर्\u200Dयो", PersonalizationNormalizer.lookupKey("ग\u0930\u093C\u094Dयो"))
        assertEquals("गर्\u200Dयो", PersonalizationNormalizer.lookupKey("\u200Dगर्\u200Dयो\u200C"))
        assertEquals("गर्\u200Dयो", PersonalizationNormalizer.lookupKey("ग\u0931\u0902\u094Dयो").replace("ं", ""))
        assertEquals("गर्\u200Dयों", PersonalizationNormalizer.lookupKey("ग\u0931\u094Dयो\u0902"))

        // Empty overlay short-circuits cleanly and filled overlay matches bigram/rejection lookups.
        val empty = UserLexiconOverlay()
        assertTrue(empty.personalWordsWithPrefix("  \u0958  ").isEmpty())
        assertTrue(empty.personalWordsWithRomanPrefix("  namaste  ").isEmpty())
        assertEquals(0, empty.userBigramWeight("मेरो", "नेपाल"))
        assertEquals(0, empty.rejectionCount("teh", "the"))
        assertEquals(0.0, empty.romanizedPreferenceBoost("hamro", "हाम्रो"))
        assertEquals(0.0, empty.wordUsageBoost("नेपाल"))

        val filled = UserLexiconOverlay()
        filled.recordCommittedBigram("मेरो", "गऱ्यो", isPrivateSession = false)
        assertTrue(filled.userBigramWeight("मेरो", "गर्\u200Dयो") > 0)
        assertEquals(0, filled.userBigramWeight("अज्ञात", "गर्\u200Dयो"))
        filled.recordRejection("  Teh ", "The", isPrivateSession = false)
        assertEquals(1, filled.rejectionCount("teh", "THE"))
        assertEquals(0, filled.rejectionCount("other", "the"))
    }

    // ------------------------------------------------------------------ Constraint 2: Null vs empty equivalence

    @Test
    fun nullOverlayAndEmptyOverlayProduceIdenticalResultsAcross30PlusInputs() {
        val emptyOverlay = UserLexiconOverlay()
        assertTrue(emptyOverlay.snapshot.isEmpty)

        val romanizedInputs = listOf(
            // 1 to 3 letter tokens
            "k", "m", "ma", "xa", "cha", "ho", "ni", "ta", "ram", "kam", "dan", "sah", "raj",
            // Everyday Romanized Nepali words
            "namaste", "nepal", "mero", "naam", "tapai", "sahitya", "shiksha", "ghar",
            "janchhu", "ramro", "hunchha", "dhanyabad", "pokhara", "bhanjyang",
            // Alias & code-switching words
            "haha", "lol", "omg", "plz", "reply", "vlog", "kathmandu", "maya",
            "office", "meeting", "weather", "monday", "computer", "testo", "vayo",
            // Bypassed tokens
            "https://projectakshar.org", "user@example.com", "2081", "@akshar",
        )
        assertTrue(romanizedInputs.size >= 30)

        for (token in romanizedInputs) {
            assertEquals(
                transliterator.transliterate(token, overlay = null),
                transliterator.transliterate(token, overlay = emptyOverlay),
                "DISABLED mismatch for '$token'",
            )
            assertEquals(
                archATransliterator.transliterate(token, overlay = null),
                archATransliterator.transliterate(token, overlay = emptyOverlay),
                "ARCHITECTURE_A mismatch for '$token'",
            )
            assertEquals(
                english.suggest(token, overlay = null),
                english.suggest(token, overlay = emptyOverlay),
                "EnglishWordEngine mismatch for '$token'",
            )
        }

        // Also check contextual transliteration, Devanagari prediction, and autocorrect.
        assertEquals(
            archATransliterator.transliterate("naam", previousNepaliWord = "मेरो", overlay = null),
            archATransliterator.transliterate("naam", previousNepaliWord = "मेरो", overlay = emptyOverlay),
        )
        for (prefix in listOf("नम", "नेपा", "साहि", "गर्न")) {
            assertEquals(
                predictor.predictCompletions(prefix, overlay = null),
                predictor.predictCompletions(prefix, overlay = emptyOverlay),
                "NepaliWordPredictor completion mismatch for '$prefix'",
            )
        }
        assertEquals(
            predictor.predictNextWords("मेरो", overlay = null),
            predictor.predictNextWords("मेरो", overlay = emptyOverlay),
        )
        for (deva in listOf("बिद्यार्थी", "शहर", "पानि", "नेपाल")) {
            assertEquals(
                autocorrect.suggest(deva, conservativeAutocorrectOptIn = true, overlay = null),
                autocorrect.suggest(deva, conservativeAutocorrectOptIn = true, overlay = emptyOverlay),
                "NepaliAutocorrectEngine mismatch for '$deva'",
            )
        }
    }

    // ------------------------------------------------------------------ B5: sahitya prefix completion example

    @Test
    fun sahityaPersonalPrefixCompletionPreservesAutoCommitForExplicitAndLearned() {
        val explicitOverlay = UserLexiconOverlay().apply {
            addWord("साहित्यपोको", frequency = 400, localeTag = "ne")
        }
        val learnedOverlay = UserLexiconOverlay().apply {
            repeat(3) {
                recordConfirmedWord(
                    word = "साहित्यपोको",
                    isExplicitTap = false,
                    knownInStaticLexicon = false,
                    epochDay = 20_000L,
                    isPrivateSession = false,
                )
            }
        }
        assertTrue(learnedOverlay.personalWord("साहित्यपोको")?.isExplicit == false)

        val engines = listOf(transliterator, archATransliterator)
        val overlays = listOf("explicit" to explicitOverlay, "learned" to learnedOverlay)
        val prefixes = listOf("sah", "sahit", "sahitya", "sahityap", "sahityapo")

        for (engine in engines) {
            for ((label, overlay) in overlays) {
                val sahitya = engine.transliterate("sahitya", overlay = overlay)
                assertEquals("साहित्य", sahitya.first().text, "[$label] sahitya first=${sahitya.texts()}")
                assertTrue(sahitya.first().isAutoCommit, "[$label] sahitya first must stay auto-commit")
                val top3 = sahitya.take(3)
                val postCand = top3.firstOrNull { it.text == "साहित्यपोको" }
                assertNotNull(postCand, "[$label] साहित्यपोको must be in top 3 for sahitya: ${sahitya.texts()}")
                assertFalse(postCand.isAutoCommit, "[$label] personal prefix must never auto-commit")
                assertEquals(1, sahitya.count { it.isAutoCommit })

                for (p in prefixes) {
                    val baseline = engine.transliterate(p, overlay = null)
                    val withOverlay = engine.transliterate(p, overlay = overlay)
                    assertEquals(
                        baseline.autoCommitText(),
                        withOverlay.autoCommitText(),
                        "[$label] auto-commit changed for prefix '$p': baseline=${baseline.texts()}, with=${withOverlay.texts()}",
                    )
                    val offered = withOverlay.firstOrNull { it.text == "साहित्यपोको" }
                    assertNotNull(offered, "[$label] साहित्यपोको must be offered for '$p': ${withOverlay.texts()}")
                    assertFalse(offered.isAutoCommit, "[$label] साहित्यपोको must not auto-commit for '$p'")
                    // Confidence ordering invariant across non-verbatim candidates stays valid.
                    for (i in 1 until withOverlay.size) {
                        if (!withOverlay[i].isVerbatim && !withOverlay[i - 1].isVerbatim) {
                            assertTrue(
                                withOverlay[i - 1].confidence >= withOverlay[i].confidence,
                                "[$label] non-increasing confidence violated for '$p'",
                            )
                        }
                    }
                }

                // Full word match (`sahityapoko`) promotes साहित्यपोको to rank 1 and auto-commits.
                val full = engine.transliterate("sahityapoko", overlay = overlay)
                assertEquals("साहित्यपोको", full.first().text, "[$label] full word=${full.texts()}")
                assertTrue(full.first().isAutoCommit, "[$label] full personal word should auto-commit")
            }
        }

        // Minimum query length for personalWordsWithRomanPrefix is 3.
        assertTrue(explicitOverlay.personalWordsWithRomanPrefix("sa", limit = 4).isEmpty())
        assertTrue(explicitOverlay.personalWordsWithRomanPrefix("sah", limit = 4).any { it.word == "साहित्यपोको" })
    }

    // ------------------------------------------------------------------ B5: Bounded usage boost

    @Test
    fun boundedUsageBoostNeverHijacksMayaOrKathmanduAfter1000Uses() {
        val overlay = UserLexiconOverlay()
        repeat(1_000) {
            overlay.recordCommittedWord("काठमाडौँ", isPrivateSession = false)
        }
        assertTrue(overlay.wordUsageBoost("काठमाडौँ") <= 0.65)
        assertEquals("माया", archATransliterator.transliterate("maya", overlay = overlay).first().text)
        assertEquals(
            archATransliterator.transliterate("kathmandu", overlay = null).first().text,
            archATransliterator.transliterate("kathmandu", overlay = overlay).first().text,
        )

        val otherOverlay = UserLexiconOverlay()
        repeat(1_000) {
            otherOverlay.recordCommittedWord("नमस्ते", isPrivateSession = false)
        }
        assertEquals("माया", transliterator.transliterate("maya", overlay = otherOverlay).first().text)
        assertEquals(
            transliterator.transliterate("kathmandu", overlay = null).first().text,
            transliterator.transliterate("kathmandu", overlay = otherOverlay).first().text,
        )
    }

    // ------------------------------------------------------------------ B5: Romanized preferences

    @Test
    fun romanizedPreferencesRequireTwoPicksAndClearWhenNetDropsToZero() {
        val overlay = UserLexiconOverlay()
        val baselineTop = archATransliterator.transliterate("kathmandu", overlay = null).first()
        assertEquals("काठमाडौं", baselineTop.text)
        assertTrue(baselineTop.isAutoCommit)

        // Single explicit pick only breaks near-ties (<= +0.20) and must not flip kathmandu.
        assertTrue(
            overlay.recordRomanizedPreference(
                romanInput = "kathmandu",
                targetWord = "काठमाडौँ",
                isVerbatim = false,
                epochDay = 20_000L,
                isPrivateSession = false,
            ),
        )
        assertTrue(overlay.romanizedPreferenceBoost("kathmandu", "काठमाडौँ") <= 0.20 + 1e-9)
        assertEquals("काठमाडौं", archATransliterator.transliterate("kathmandu", overlay = overlay).first().text)

        // Second explicit pick activates the preference: काठमाडौँ becomes first and auto-commits.
        assertTrue(
            overlay.recordRomanizedPreference(
                romanInput = "kathmandu",
                targetWord = "काठमाडौँ",
                isVerbatim = false,
                epochDay = 20_000L,
                isPrivateSession = false,
            ),
        )
        val boost = overlay.romanizedPreferenceBoost("kathmandu", "काठमाडौँ")
        assertTrue(boost > 0.20 && boost <= 1.15, "Expected active boost in (0.20, 1.15], got $boost")
        val afterTwo = archATransliterator.transliterate("kathmandu", overlay = overlay)
        assertEquals("काठमाडौँ", afterTwo.first().text, "afterTwo=${afterTwo.texts()}")
        assertTrue(afterTwo.first().isAutoCommit)

        // Auto-commit recency refresh updates day without changing counts or creating new preferences.
        assertFalse(overlay.refreshRomanizedPreferenceRecency("unseen", "अज्ञात", epochDay = 20_005L))
        assertTrue(overlay.refreshRomanizedPreferenceRecency("kathmandu", "काठमाडौँ", epochDay = 20_005L))
        val refreshed = overlay.romanizedPreferences("kathmandu").single()
        assertEquals(2, refreshed.acceptCount)
        assertEquals(20_005L, refreshed.lastUsedEpochDay)

        // Rejections bringing net to 0 remove the preference effect.
        assertTrue(overlay.recordRomanizedPreferenceRejection("kathmandu", "काठमाडौँ", epochDay = 20_006L))
        assertEquals(1, overlay.romanizedPreferences("kathmandu").single().netAccepts)
        assertTrue(overlay.recordRomanizedPreferenceRejection("kathmandu", "काठमाडौँ", epochDay = 20_006L))
        assertEquals(0, overlay.romanizedPreferences("kathmandu").single().netAccepts)
        assertEquals(0.0, overlay.romanizedPreferenceBoost("kathmandu", "काठमाडौँ"))
        assertEquals("काठमाडौं", archATransliterator.transliterate("kathmandu", overlay = overlay).first().text)

        // Missing target injection at ~4.6 + boost (never injected if blocked).
        val injectOverlay = UserLexiconOverlay()
        repeat(2) {
            injectOverlay.recordRomanizedPreference("xyzcustom", "कस्टमशब्द", isVerbatim = false, epochDay = 20_000L)
        }
        val injected = transliterator.transliterate("xyzcustom", overlay = injectOverlay)
        assertEquals("कस्टमशब्द", injected.first().text)
        assertTrue(injected.first().isAutoCommit)
        injectOverlay.blockWord("कस्टमशब्द")
        assertFalse("कस्टमशब्द" in transliterator.transliterate("xyzcustom", overlay = injectOverlay).texts())
    }

    @Test
    fun romanizedPreferencesNeverStoreSensitiveOrDevanagariInput() {
        val overlay = UserLexiconOverlay()
        val rejected = listOf(
            "abc123" to "एबीसी",
            "user@example.com" to "user@example.com",
            "example.com" to "example.com",
            "kathmandu" to "काठमाडौँ१२३",
            "नमस्ते" to "नमस्ते",
        )
        for ((input, target) in rejected) {
            repeat(2) {
                assertFalse(
                    overlay.recordRomanizedPreference(input, target, isVerbatim = input == target, epochDay = 20_000L),
                    "must not store a preference for '$input' -> '$target'",
                )
            }
        }
        assertTrue(overlay.snapshot.romanPreferenceList.isEmpty())
        assertTrue(overlay.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_000L))
        assertEquals(1, overlay.snapshot.romanPreferenceList.size)
    }

    // ------------------------------------------------------------------ B5: Latin personal words

    @Test
    fun onlyLatinWordsSavedForNepaliOrAllLanguagesKeepRomanizedInputLatin() {
        val baseline = transliterator.transliterate("pokharalab")
        assertFalse(baseline.first().isVerbatim, "baseline=${baseline.texts()}")

        // English dictionary words and learned Latin words leave Romanized output unchanged.
        val englishOverlay = UserLexiconOverlay().apply { addWord("PokharaLab", localeTag = "en_US") }
        val learnedOverlay = UserLexiconOverlay().apply {
            addLearnedWord("pokharalab", frequency = 200, localeTag = "ne", confirmCount = 3, lastUsedEpochDay = 10L)
        }
        assertNotNull(learnedOverlay.personalWord("pokharalab"))
        for ((label, overlay) in listOf("en_US" to englishOverlay, "learned" to learnedOverlay)) {
            val result = transliterator.transliterate("pokharalab", overlay = overlay)
            assertEquals(baseline.texts(), result.texts(), "[$label]")
            assertEquals(baseline.autoCommitText(), result.autoCommitText(), "[$label]")
        }

        // A Latin word saved for Nepali or "All languages" (und) still keeps the typed Latin first.
        for (tag in listOf("ne", "und")) {
            val overlay = UserLexiconOverlay().apply { addWord("PokharaLab", localeTag = tag) }
            val result = transliterator.transliterate("pokharalab", overlay = overlay)
            assertEquals("pokharalab", result.first().text, "[$tag] ${result.texts()}")
            assertTrue(result.first().isVerbatim, "[$tag]")
            assertTrue(result.none { it.isAutoCommit }, "[$tag]")
        }
    }

    // ------------------------------------------------------------------ B5: Verbatim escape hatch

    @Test
    fun twoExplicitVerbatimPicksMakeReplyWinAndStopAliasAutoCommit() {
        // Baseline under ARCHITECTURE_A: DirectNepaliAliasesData maps reply -> रिप्लाई.
        val baseline = archATransliterator.transliterate("reply")
        assertEquals("रिप्लाई", baseline.first().text)
        assertTrue(baseline.first().isAutoCommit)

        val overlay = UserLexiconOverlay()
        // One verbatim pick is not yet confirmed.
        overlay.recordRomanizedPreference("reply", "reply", isVerbatim = true, epochDay = 20_000L)
        assertFalse(overlay.prefersVerbatimRoman("reply"))
        assertEquals("रिप्लाई", archATransliterator.transliterate("reply", overlay = overlay).first().text)

        // Two explicit verbatim picks make reply win and stop रिप्लाई from auto-committing.
        overlay.recordRomanizedPreference("reply", "reply", isVerbatim = true, epochDay = 20_000L)
        assertTrue(overlay.prefersVerbatimRoman("reply"))
        assertFalse(overlay.prefersNepaliRoman("reply"))
        val afterTwo = archATransliterator.transliterate("reply", overlay = overlay)
        assertEquals("reply", afterTwo.first().text, "afterTwo=${afterTwo.texts()}")
        assertTrue(afterTwo.first().isVerbatim)
        assertTrue(afterTwo.none { it.isAutoCommit }, "रिप्लाई must not auto-commit after confirmed verbatim preference")
    }

    // ------------------------------------------------------------------ B5: Rejections and blocks

    @Test
    fun rejectionPenaltyDemotesAndBlockedWordsNeverSurfaceThroughAnyPath() {
        val overlay = UserLexiconOverlay()
        // 1 rejection suppresses auto-commit and applies -0.40 penalty.
        assertTrue(overlay.recordRejection("kathmandu", "काठमाडौं", isPrivateSession = false))
        val afterOne = archATransliterator.transliterate("kathmandu", overlay = overlay)
        assertFalse(afterOne.first().isAutoCommit)
        // 2 rejections apply -0.80 penalty (6.66 - 0.80 = 5.86 < 6.20), demoting काठमाडौं below काठमाडौँ.
        assertTrue(overlay.recordRejection("kathmandu", "काठमाडौं", isPrivateSession = false))
        val afterTwo = archATransliterator.transliterate("kathmandu", overlay = overlay)
        assertEquals("काठमाडौँ", afterTwo.first().text, "afterTwo=${afterTwo.texts()}")

        // Blocked words never surface via prefix completion, whole-word match, or preference injection.
        val blockOverlay = UserLexiconOverlay()
        blockOverlay.addWord("साहित्यपोको", frequency = 500)
        repeat(3) {
            blockOverlay.recordRomanizedPreference("sahityapoko", "साहित्यपोको", isVerbatim = false, epochDay = 20_000L)
        }
        blockOverlay.blockWord("साहित्यपोको")
        assertTrue(blockOverlay.isBlocked("साहित्यपोको"))
        assertFalse("साहित्यपोको" in blockOverlay.personalWordsWithRomanPrefix("sahitya", limit = 4).map { it.word })
        assertFalse("साहित्यपोको" in transliterator.transliterate("sahitya", overlay = blockOverlay).texts())
        assertFalse("साहित्यपोको" in transliterator.transliterate("sahityapoko", overlay = blockOverlay).texts())
        assertEquals(0.0, blockOverlay.romanizedPreferenceBoost("sahityapoko", "साहित्यपोको"))
    }

    // ------------------------------------------------------------------ B5: Whole-word thresholds (0.78 vs 0.60)

    @Test
    fun learnedWordsRequireHigherSimilarityThresholdThanExplicitWords() {
        // सितौला has looseKey "sitaul":
        // - "sitola" -> looseKey "sitol" -> similarity 4/6 = 0.6667 (in [0.60, 0.78))
        // - "situla" -> looseKey "situl" -> similarity 5/6 = 0.8333 (>= 0.78)
        val explicitOverlay = UserLexiconOverlay().apply {
            addWord("सितौला", frequency = 400)
        }
        val learnedOverlay = UserLexiconOverlay().apply {
            addLearnedWord("सितौला", frequency = 120, confirmCount = 3, lastUsedEpochDay = 20_000L)
        }

        // Explicit matches at q = 0.6667 (>= 0.60).
        assertTrue("सितौला" in transliterator.transliterate("sitola", overlay = explicitOverlay).texts())
        // Learned rejects q = 0.6667 (< 0.78).
        assertFalse("सितौला" in transliterator.transliterate("sitola", overlay = learnedOverlay).texts())
        // Learned accepts q = 0.8333 (>= 0.78).
        assertEquals("सितौला", transliterator.transliterate("situla", overlay = learnedOverlay).first().text)
    }

    // ------------------------------------------------------------------ B5: Staging, rollback, filter & privacy

    @Test
    fun stagingPromotionRollbackSensitiveFilterAndPrivateSessionNoOp() {
        val overlay = UserLexiconOverlay()

        // Promotion at 3 confirmed commits (never promoted at 1 or 2).
        assertFalse(overlay.recordConfirmedWord("अक्षरा", isExplicitTap = false, knownInStaticLexicon = false, epochDay = 100L, isPrivateSession = false))
        assertFalse(overlay.isPersonalWord("अक्षरा"))
        assertEquals(1, overlay.snapshot.stagedWordList.size)
        // Staging must NEVER be exported.
        assertFalse("अक्षरा" in overlay.exportToTsv())

        assertFalse(overlay.recordConfirmedWord("अक्षरा", isExplicitTap = false, knownInStaticLexicon = false, epochDay = 100L, isPrivateSession = false))
        assertFalse(overlay.isPersonalWord("अक्षरा"))

        // Rollback decrements staged count from 2 -> 1, so next commit reaches 2 (still not promoted).
        assertTrue(overlay.rollbackWordConfirmation("अक्षरा", wasExplicitTap = false, isPrivateSession = false))
        assertFalse(overlay.recordConfirmedWord("अक्षरा", isExplicitTap = false, knownInStaticLexicon = false, epochDay = 100L, isPrivateSession = false))
        assertFalse(overlay.isPersonalWord("अक्षरा"))

        // 3rd net commit promotes to learned word.
        assertTrue(overlay.recordConfirmedWord("अक्षरा", isExplicitTap = false, knownInStaticLexicon = false, epochDay = 100L, isPrivateSession = false))
        val learned = overlay.personalWord("अक्षरा")
        assertNotNull(learned)
        assertFalse(learned.isExplicit)
        assertEquals(3, learned.confirmCount)
        assertEquals(100L, learned.lastUsedEpochDay)

        // Rolling back right after promotion demotes it back to staging.
        assertTrue(overlay.rollbackWordConfirmation("अक्षरा", wasExplicitTap = false, isPrivateSession = false))
        assertFalse(overlay.isPersonalWord("अक्षरा"))
        assertEquals(1, overlay.snapshot.stagedWordList.size)

        // Promotion at 2 explicit taps.
        assertFalse(overlay.recordConfirmedWord("सितौला", isExplicitTap = true, knownInStaticLexicon = false, epochDay = 101L, isPrivateSession = false))
        assertFalse(overlay.isPersonalWord("सितौला"))
        assertTrue(overlay.recordConfirmedWord("सितौला", isExplicitTap = true, knownInStaticLexicon = false, epochDay = 101L, isPrivateSession = false))
        assertTrue(overlay.personalWord("सितौला")?.isExplicit == false)

        // Known static-lexicon words only update usage and never become learned entries.
        repeat(5) {
            assertFalse(overlay.recordConfirmedWord("नेपाल", isExplicitTap = true, knownInStaticLexicon = true, epochDay = 101L, isPrivateSession = false))
        }
        assertFalse(overlay.isPersonalWord("नेपाल"))
        assertTrue(overlay.wordUsageBoost("नेपाल") > 0.0)

        // Tokens rejected by SensitiveTokenFilter are never staged or learned.
        for (sensitive in listOf("482910", "user@bank.com", "abcDef", "https://example.com", "9841000000")) {
            repeat(5) {
                assertFalse(overlay.recordConfirmedWord(sensitive, isExplicitTap = true, knownInStaticLexicon = false, epochDay = 101L, isPrivateSession = false))
            }
            assertFalse(overlay.isPersonalWord(sensitive), "Sensitive token must not be learned: $sensitive")
            assertEquals(0.0, overlay.wordUsageBoost(sensitive), "Sensitive token must not record usage: $sensitive")
            assertFalse(overlay.snapshot.stagedWordList.any { it.word == sensitive })
        }

        // Private session is strictly a no-op across all new APIs.
        val snapBeforePrivate = overlay.snapshot
        assertFalse(overlay.recordConfirmedWord("गोप्यशब्द", isExplicitTap = true, knownInStaticLexicon = false, epochDay = 102L, isPrivateSession = true))
        assertFalse(overlay.addLearnedWord("गोप्यशब्द", lastUsedEpochDay = 102L, isPrivateSession = true))
        assertFalse(overlay.rollbackWordConfirmation("सितौला", wasExplicitTap = true, isPrivateSession = true))
        assertFalse(overlay.recordRomanizedPreference("gopya", "गोप्यशब्द", isVerbatim = false, epochDay = 102L, isPrivateSession = true))
        assertFalse(overlay.refreshRomanizedPreferenceRecency("gopya", "गोप्यशब्द", epochDay = 102L, isPrivateSession = true))
        assertFalse(overlay.recordRomanizedPreferenceRejection("gopya", "गोप्यशब्द", epochDay = 102L, isPrivateSession = true))
        assertSame(snapBeforePrivate, overlay.snapshot)

        // Staging FIFO cap of 256 holds.
        val capOverlay = UserLexiconOverlay()
        val cons = "कखगघचछजझतथदधनपफबभमयर"
        for (i in 0 until 270) {
            val w = "शब्द" + cons[i / cons.length] + cons[i % cons.length]
            capOverlay.recordConfirmedWord(w, isExplicitTap = false, knownInStaticLexicon = false, epochDay = 1L, isPrivateSession = false)
        }
        assertEquals(UserLexiconOverlay.MAX_STAGING_WORDS, capOverlay.snapshot.stagedWordList.size)
        assertFalse(capOverlay.snapshot.stagedWordList.any { it.word == "शब्दकक" })
    }

    // ------------------------------------------------------------------ B5: Decay and caps

    @Test
    fun decayAndEvictionNeverTouchExplicitWordsAndEnforceCaps() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("म्यानुअल", frequency = 500, localeTag = "ne")
        overlay.addLearnedWord("पुरानोसिकाइ", frequency = 200, localeTag = "ne", confirmCount = 4, lastUsedEpochDay = 10L)
        overlay.addLearnedWord("नयाँसिकाइ", frequency = 200, localeTag = "ne", confirmCount = 4, lastUsedEpochDay = 90L)
        repeat(10) {
            overlay.recordRomanizedPreference("oldkey", "पुरानो", isVerbatim = false, epochDay = 10L)
            overlay.recordRomanizedPreference("newkey", "नयाँ", isVerbatim = false, epochDay = 90L)
        }

        // Day 105: age(10) = 95 (> 30 and > 90), age(90) = 15 (<= 30 and <= 90).
        val decayed = UserLexiconOverlay.decaySnapshot(overlay.snapshot, nowEpochDay = 105L)
        assertEquals(500, decayed.words[PersonalizationNormalizer.lookupKey("म्यानुअल")]?.frequency)
        assertEquals(170, decayed.words[PersonalizationNormalizer.lookupKey("पुरानोसिकाइ")]?.frequency) // 200 * 0.85
        assertEquals(200, decayed.words[PersonalizationNormalizer.lookupKey("नयाँसिकाइ")]?.frequency)
        assertEquals(8, decayed.romanPreferences["oldkey"]?.single()?.acceptCount) // 10 * 0.85 = 8
        assertEquals(10, decayed.romanPreferences["newkey"]?.single()?.acceptCount)

        // Floor of 1 on repeated decay.
        var snap = decayed
        repeat(50) { snap = UserLexiconOverlay.decaySnapshot(snap, nowEpochDay = 1_000L) }
        assertEquals(500, snap.words[PersonalizationNormalizer.lookupKey("म्यानुअल")]?.frequency)
        assertEquals(1, snap.words[PersonalizationNormalizer.lookupKey("पुरानोसिकाइ")]?.frequency)
        assertEquals(1, snap.romanPreferences["oldkey"]?.single()?.acceptCount)

        // Eviction removes only lowest-scoring learned entries and never touches explicit words.
        val evicted = UserLexiconOverlay.evictOverCap(
            snapshot = overlay.snapshot,
            nowEpochDay = 105L,
            maxLearnedNepali = 1,
            maxLearnedEnglish = 1,
            maxRomanPreferences = 1,
        )
        assertNotNull(evicted.words[PersonalizationNormalizer.lookupKey("म्यानुअल")])
        assertNotNull(evicted.words[PersonalizationNormalizer.lookupKey("नयाँसिकाइ")])
        assertNull(evicted.words[PersonalizationNormalizer.lookupKey("पुरानोसिकाइ")])
        assertTrue(evicted.romanPreferences.containsKey("newkey"))
        assertFalse(evicted.romanPreferences.containsKey("oldkey"))

        // Per-input Romanized preference cap of 4 holds.
        val prefCap = UserLexiconOverlay()
        for (target in listOf("एक", "दुई", "तीन", "चार", "पाँच")) {
            prefCap.recordRomanizedPreference("sameinput", target, isVerbatim = false, epochDay = 50L)
        }
        assertEquals(UserLexiconOverlay.MAX_ROMAN_PREFS_PER_INPUT, prefCap.romanizedPreferences("sameinput").size)

        // Default full caps (2000 ne, 1000 en, 1500 prefs) hold with explicit words preserved.
        val cons = "कखगघचछजझतथदधनपफबभमयर"
        val latin = "bcdfghjklmnpqrstvwxz"
        val sb = StringBuilder()
        sb.append(UserLexiconOverlay.TSV_HEADER).append('\n')
        sb.append("word\tसाहित्यपोको\t500\tne\n")
        sb.append("word\tAksharManual\t500\ten\n")
        for (i in 0 until 2_010) {
            val w = "अ" + cons[i / 400] + cons[(i / 20) % 20] + cons[i % 20]
            sb.append("learned\t").append(w).append('\t').append(100 + (i % 100)).append("\tne\t3\t").append(10 + (i % 50)).append('\n')
        }
        for (i in 0 until 1_010) {
            val w = "ka" + latin[i / 100] + "a" + latin[(i % 100) / 5] + "e" + latin[i % 5]
            sb.append("learned\t").append(w).append('\t').append(100 + (i % 100)).append("\ten\t3\t").append(10 + (i % 50)).append('\n')
        }
        for (i in 0 until 1_510) {
            val rk = "rk" + latin[i / 100] + latin[(i % 100) / 5] + latin[i % 5]
            sb.append("roman_pref\t").append(rk).append("\tनेपाल\t0\t").append(2 + (i % 5)).append("\t0\t").append(10 + (i % 50)).append('\n')
        }
        val fullOverlay = UserLexiconOverlay()
        fullOverlay.importFromTsv(sb.toString())
        val snapFull = fullOverlay.snapshot
        assertEquals(2, snapFull.explicitWords.size)
        assertEquals(UserLexiconOverlay.MAX_LEARNED_NEPALI_WORDS, snapFull.learnedWords.count { it.localeTag == "ne" })
        assertEquals(UserLexiconOverlay.MAX_LEARNED_ENGLISH_WORDS, snapFull.learnedWords.count { it.localeTag == "en" })
        assertEquals(UserLexiconOverlay.MAX_ROMAN_PREFERENCES, snapFull.romanPreferenceList.size)
        assertTrue(fullOverlay.isPersonalWord("साहित्यपोको"))
        assertTrue(fullOverlay.isPersonalWord("AksharManual"))
        assertTrue(fullOverlay.personalWordsWithRomanPrefix("sahitya", limit = 4).any { it.word == "साहित्यपोको" })
    }

    // ------------------------------------------------------------------ B5: Monotonic version

    @Test
    fun snapshotVersionIncrementsOnEveryMutationIncludingRemoveAddAndClear() {
        val overlay = UserLexiconOverlay()
        var v = overlay.snapshot.version
        assertEquals(0L, v)

        fun assertVersionIncreased(label: String) {
            val next = overlay.snapshot.version
            assertTrue(next > v, "$label must increment version (was $v, got $next)")
            v = next
        }

        overlay.addWord("अक्षर")
        assertVersionIncreased("addWord")
        overlay.removeWord("अक्षर")
        assertVersionIncreased("removeWord")
        overlay.addWord("नेपाल")
        assertVersionIncreased("re-add same count")
        overlay.addLearnedWord("साहित्यपोको", lastUsedEpochDay = 10L)
        assertVersionIncreased("addLearnedWord")
        overlay.addShortcut("नम", "नमस्ते")
        assertVersionIncreased("addShortcut")
        overlay.removeShortcut("नम")
        assertVersionIncreased("removeShortcut")
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        assertVersionIncreased("recordRejection")
        overlay.clearRejections()
        assertVersionIncreased("clearRejections")
        overlay.recordCommittedWord("नेपाल", isPrivateSession = false)
        assertVersionIncreased("recordCommittedWord")
        overlay.recordCommittedBigram("मेरो", "नेपाल", isPrivateSession = false)
        assertVersionIncreased("recordCommittedBigram")
        overlay.recordConfirmedWord("नयाँशब्द", isExplicitTap = false, knownInStaticLexicon = false, epochDay = 10L, isPrivateSession = false)
        assertVersionIncreased("recordConfirmedWord")
        overlay.rollbackWordConfirmation("नयाँशब्द", wasExplicitTap = false, isPrivateSession = false)
        assertVersionIncreased("rollbackWordConfirmation")
        overlay.recordRomanizedPreference("reply", "reply", isVerbatim = true, epochDay = 10L)
        assertVersionIncreased("recordRomanizedPreference 1")
        overlay.recordRomanizedPreference("reply", "reply", isVerbatim = true, epochDay = 10L)
        assertVersionIncreased("recordRomanizedPreference 2")
        overlay.refreshRomanizedPreferenceRecency("reply", "reply", epochDay = 11L)
        assertVersionIncreased("refreshRomanizedPreferenceRecency")
        overlay.recordRomanizedPreferenceRejection("reply", "reply", epochDay = 11L)
        assertVersionIncreased("recordRomanizedPreferenceRejection")
        overlay.blockWord("खराब")
        assertVersionIncreased("blockWord")
        overlay.unblockWord("खराब")
        assertVersionIncreased("unblockWord")
        overlay.applyDecay(nowEpochDay = 200L)
        assertVersionIncreased("applyDecay")
        overlay.clearLearnedHistory()
        assertVersionIncreased("clearLearnedHistory")
        overlay.clear()
        assertVersionIncreased("clear (must stay monotonic, never reset to 0)")
        assertTrue(overlay.snapshot.isEmpty)
        assertNotEquals(0L, overlay.snapshot.version)
    }

    @Test
    fun vocabularyVersionChangesOnlyWhenWordsOrShortcutsChange() {
        val overlay = UserLexiconOverlay()
        val start = overlay.snapshot.vocabularyVersion

        // Usage, rejections and Romanized preferences never invalidate word-list caches.
        overlay.recordCommittedWord("नमस्ते", isPrivateSession = false)
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        overlay.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 1L)
        assertEquals(start, overlay.snapshot.vocabularyVersion)

        overlay.addWord("सितौला")
        val afterAdd = overlay.snapshot.vocabularyVersion
        assertTrue(afterAdd > start)
        // Same word again with another frequency keeps the same word set.
        overlay.addWord("सितौला", frequency = 900)
        assertEquals(afterAdd, overlay.snapshot.vocabularyVersion)

        overlay.addShortcut("नम", "नमस्ते")
        val afterShortcut = overlay.snapshot.vocabularyVersion
        assertTrue(afterShortcut > afterAdd)

        overlay.removeWord("सितौला")
        val afterRemove = overlay.snapshot.vocabularyVersion
        assertTrue(afterRemove > afterShortcut)

        overlay.clear()
        assertTrue(overlay.snapshot.vocabularyVersion > afterRemove)
    }

    // ------------------------------------------------------------------ B5: TSV round-trip & old-format import

    @Test
    fun tsvRoundTripIncludesLearnedWordsAndPreferencesExcludesStagingAndImportsOldFormat() {
        val overlay = UserLexiconOverlay()
        overlay.addWord("सितौला", frequency = 500, localeTag = "ne")
        overlay.addWord("Akshar", frequency = 350, localeTag = "en")
        overlay.addLearnedWord("साहित्यपोको", frequency = 180, localeTag = "ne", confirmCount = 5, lastUsedEpochDay = 20_100L)
        overlay.addLearnedWord("pokhareli", frequency = 140, localeTag = "en", confirmCount = 3, lastUsedEpochDay = 20_105L)
        overlay.addShortcut("नम", "नमस्ते, आरामै हुनुहुन्छ?")
        overlay.blockWord("निषेधित")
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        overlay.recordCommittedWord("सितौला", isPrivateSession = false)
        overlay.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_100L)
        overlay.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_102L)
        overlay.recordRomanizedPreference("reply", "reply", isVerbatim = true, epochDay = 20_103L)
        overlay.recordRomanizedPreferenceRejection("reply", "reply", epochDay = 20_104L)
        // Staged word must NOT be exported.
        overlay.recordConfirmedWord("अस्थायीशब्द", isExplicitTap = false, knownInStaticLexicon = false, epochDay = 20_105L, isPrivateSession = false)

        val tsv = overlay.exportToTsv()
        assertTrue(tsv.startsWith(UserLexiconOverlay.TSV_HEADER))
        assertTrue("\nlearned\t" in tsv)
        assertTrue("\nroman_pref\t" in tsv)
        assertFalse("अस्थायीशब्द" in tsv)

        val restored = UserLexiconOverlay()
        assertTrue(restored.importFromTsv(tsv) >= 10)
        assertEquals(tsv, restored.exportToTsv())

        val restoredExplicit = restored.personalWord("सितौला")
        assertNotNull(restoredExplicit)
        assertTrue(restoredExplicit.isExplicit)

        val restoredLearned = restored.personalWord("साहित्यपोको")
        assertNotNull(restoredLearned)
        assertFalse(restoredLearned.isExplicit)
        assertEquals(180, restoredLearned.frequency)
        assertEquals(5, restoredLearned.confirmCount)
        assertEquals(20_100L, restoredLearned.lastUsedEpochDay)

        val restoredKathmanduPref = restored.romanizedPreferences("kathmandu").single()
        assertEquals("काठमाडौँ", restoredKathmanduPref.targetWord)
        assertFalse(restoredKathmanduPref.isVerbatim)
        assertEquals(2, restoredKathmanduPref.acceptCount)
        assertEquals(0, restoredKathmanduPref.rejectCount)
        assertEquals(20_102L, restoredKathmanduPref.lastUsedEpochDay)

        val restoredReplyPref = restored.romanizedPreferences("reply").single()
        assertTrue(restoredReplyPref.isVerbatim)
        assertEquals(1, restoredReplyPref.acceptCount)
        assertEquals(1, restoredReplyPref.rejectCount)

        // Old-format TSV (pre-step-B kinds only) imports cleanly with explicit provenance.
        val oldTsv = """
            # akshar-user-lexicon v1
            word	अक्षरा	450	ne
            shortcut	addr	Ward 10, Kathmandu
            blocked	खराब
            rejection	पानि	पानी	2
            bigram	मेरो	अक्षरा	3
            usage	अक्षरा	4	12
        """.trimIndent()
        val legacy = UserLexiconOverlay()
        assertEquals(6, legacy.importFromTsv(oldTsv))
        assertTrue(legacy.personalWord("अक्षरा")?.isExplicit == true)
        assertEquals("Ward 10, Kathmandu", legacy.expansionFor("addr"))
        assertTrue(legacy.isBlocked("खराब"))
        assertEquals(2, legacy.rejectionCount("पानि", "पानी"))
        assertTrue(legacy.userBigramWeight("मेरो", "अक्षरा") > 0)
        assertTrue(legacy.wordUsageBoost("अक्षरा") > 0.0)
    }

    // ------------------------------------------------------------------ B3: Predictor & English engine ranking

    @Test
    fun predictorAndEnglishEngineRespectExplicitLearnedAndAutocorrectRules() {
        // NepaliWordPredictor: explicit (+1.00) outranks learned (+0.50) at equal frequency.
        val predLex = NepaliCoreLexicon.fromText("कमल 500 kamal\nकमला 500 kamala\n")
        val pred = NepaliWordPredictor(predLex)
        val predOverlay = UserLexiconOverlay().apply {
            addWord("कमल", frequency = 500, localeTag = "ne")
            addLearnedWord("कमला", frequency = 500, localeTag = "ne", confirmCount = 3, lastUsedEpochDay = 10L)
        }
        assertEquals("कमल", pred.predictCompletions("कम", overlay = predOverlay).first().text)

        // EnglishWordEngine: bounded usage boost reorders equal-frequency completions.
        val customEn = EnglishWordEngine.fromTsv("travel\t500\t0\ntrain\t500\t0\n")
        val usageOverlay = UserLexiconOverlay()
        repeat(10) { usageOverlay.recordCommittedWord("travel", isPrivateSession = false) }
        val enSuggest = customEn.suggest("tra", overlay = usageOverlay).filterNot { it.isVerbatim }
        assertEquals("travel", enSuggest.first().text)

        // EnglishWordEngine: learned English word is valid (never autocorrected away), suggested
        // as a completion, and NEVER used as an autocorrect target.
        val enOverlay = UserLexiconOverlay().apply {
            addLearnedWord("aksharapp", frequency = 250, localeTag = "en", confirmCount = 4, lastUsedEpochDay = 20L)
            addLearnedWord("tomorow", frequency = 250, localeTag = "en", confirmCount = 4, lastUsedEpochDay = 20L)
        }
        // Valid learned word is never autocorrected away (even when static English would correct tomorow -> tomorrow).
        val typedLearned = english.suggest("tomorow", overlay = enOverlay)
        assertEquals("tomorow", typedLearned.first().text)
        assertTrue(typedLearned.none { it.isAutoCommit })

        // Learned English word is suggested on prefix, never auto-committed.
        val prefixLearned = english.suggest("aksha", overlay = enOverlay)
        val suggestedApp = prefixLearned.firstOrNull { it.text == "aksharapp" }
        assertNotNull(suggestedApp)
        assertFalse(suggestedApp.isAutoCommit)

        // 1-edit typo of a learned English word never auto-corrects to the learned word.
        val typoOfLearned = english.suggest("aksharap", overlay = enOverlay)
        assertTrue(typoOfLearned.none { it.isAutoCommit })
    }

    // ------------------------------------------------------------------ C1: Learned-state TSV persistence boundary

    @Test
    fun exportLearnedStateTsvExcludesExplicitShortcutsBigramsStagingAndSensitiveRows() {
        val overlay = UserLexiconOverlay()
        // Excluded record kinds: explicit words, shortcuts, bigrams, RAM staging.
        overlay.addWord("सितौला", frequency = 500, localeTag = "ne")
        overlay.addWord("Akshar", frequency = 450, localeTag = "en")
        overlay.addShortcut("नम", "नमस्ते, आरामै हुनुहुन्छ?")
        overlay.recordCommittedBigram("मेरो", "नेपाल", isPrivateSession = false)
        overlay.recordConfirmedWord(
            word = "अस्थायीशब्द",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 20_100L,
            isPrivateSession = false,
        )

        // Included learnable rows across all 5 persisted kinds.
        overlay.addLearnedWord(
            word = "साहित्यपोस्ट",
            frequency = 180,
            localeTag = "ne",
            confirmCount = 4,
            lastUsedEpochDay = 20_100L,
        )
        overlay.addLearnedWord(
            word = "pokhareli",
            frequency = 140,
            localeTag = "en",
            confirmCount = 3,
            lastUsedEpochDay = 20_101L,
        )
        overlay.recordCommittedWord("नेपाल", isPrivateSession = false)
        overlay.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_102L)
        overlay.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_103L)
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        overlay.blockWord("निषेधित")

        // Sensitive rows injected via unfiltered RAM methods must be dropped at export.
        overlay.recordCommittedWord("482910", isPrivateSession = false)
        overlay.recordCommittedWord("user@example.com", isPrivateSession = false)
        overlay.recordCommittedWord("https://example.com", isPrivateSession = false)
        overlay.recordRejection("482910", "४८२९१०", isPrivateSession = false)
        overlay.recordRejection("user@example.com", "user", isPrivateSession = false)
        overlay.recordRejection("https://akshar.org", "akshar", isPrivateSession = false)
        overlay.blockWord("9841000000")
        overlay.blockWord("secret@bank.com")

        val learnedTsv = overlay.exportLearnedStateTsv()
        assertTrue(learnedTsv.startsWith(UserLexiconOverlay.TSV_HEADER + "\n"))

        val recordKinds = learnedTsv.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.substringBefore('\t') }
            .toSet()
        assertEquals(setOf("learned", "blocked", "rejection", "usage", "roman_pref"), recordKinds)

        // None of the excluded kinds or staging data appear.
        assertFalse("\nword\t" in learnedTsv)
        assertFalse("\nshortcut\t" in learnedTsv)
        assertFalse("\nbigram\t" in learnedTsv)
        assertFalse("सितौला" in learnedTsv)
        assertFalse("Akshar" in learnedTsv)
        assertFalse("आरामै" in learnedTsv)
        assertFalse("अस्थायीशब्द" in learnedTsv)

        // None of the sensitive rows appear.
        assertFalse("482910" in learnedTsv)
        assertFalse("user@example.com" in learnedTsv)
        assertFalse("https://example.com" in learnedTsv)
        assertFalse("https://akshar.org" in learnedTsv)
        assertFalse("9841000000" in learnedTsv)
        assertFalse("secret@bank.com" in learnedTsv)

        // All learnable rows across the 5 persisted kinds are present.
        assertTrue("साहित्यपोस्ट" in learnedTsv)
        assertTrue("pokhareli" in learnedTsv)
        assertTrue("नेपाल" in learnedTsv)
        assertTrue("काठमाडौँ" in learnedTsv)
        assertTrue("teh\tthe" in learnedTsv)
        assertTrue("निषेधित" in learnedTsv)

        // Existing exportToTsv behaviour remains unchanged (still exports explicit, shortcut, bigram).
        val fullTsv = overlay.exportToTsv()
        assertTrue("\nword\t" in fullTsv)
        assertTrue("\nshortcut\t" in fullTsv)
        assertTrue("\nbigram\t" in fullTsv)
    }

    @Test
    fun importLearnedStateTsvFiltersSensitiveRowsPreservesExplicitWordsEnforcesCapsAndBumpsVersion() {
        val target = UserLexiconOverlay()
        target.addWord("सितौला", frequency = 700, localeTag = "ne")
        target.addWord("Akshar", frequency = 650, localeTag = "en")
        target.addShortcut("नम", "नमस्ते")
        val versionBefore = target.snapshot.version
        val vocabVersionBefore = target.snapshot.vocabularyVersion

        // Malformed, sensitive, explicit-colliding, and disallowed-kind rows must all be skipped.
        val adversarialTsv = """
            # akshar-user-lexicon v1
            word	इम्पोर्टनगर्ने	500	ne
            shortcut	bad	ignored
            bigram	मेरो	नेपाल	5
            plainword	200
            unknown_kind	foo	bar
            learned	482910	150	en	3	100
            learned	user@example.com	150	en	3	100
            learned	https://example.com	150	en	3	100
            learned	सितौला	120	ne	3	100
            learned	अक्षरा	notanumber	ne	3	100
            blocked	सितौला
            blocked	9841000000
            usage	482910	5	1
            usage	user@bank.com	5	2
            usage	https://example.com	5	3
            rejection	1234	abcd	2
            rejection	user@example.com	user	2
            rejection	https://example.com	example	2
            roman_pref	नमस्ते	नमस्ते	0	3	0	100
            roman_pref	abc123	एबीसी	0	3	0	100
            roman_pref	user@example.com	user	1	3	0	100
            roman_pref	kathmandu	काठमाडौँ१२३	0	3	0	100
            roman_pref	kathmandu	काठमाडौँ	badbool	3	0	100
        """.trimIndent()

        assertEquals(0, target.importLearnedStateTsv(adversarialTsv))
        assertEquals(versionBefore, target.snapshot.version)
        assertEquals(vocabVersionBefore, target.snapshot.vocabularyVersion)
        assertEquals(700, target.personalWord("सितौला")?.frequency)
        assertTrue(target.personalWord("सितौला")?.isExplicit == true)
        assertFalse(target.isBlocked("सितौला"))
        assertEquals("नमस्ते", target.expansionFor("नम"))
        assertFalse(target.isPersonalWord("इम्पोर्टनगर्ने"))
        assertFalse(target.isPersonalWord("plainword"))
        assertEquals(0, target.userBigramWeight("मेरो", "नेपाल"))

        // Round trip from a populated source into target keeps target's explicit words & shortcuts.
        val source = UserLexiconOverlay()
        source.addWord("म्यानुअलस्रोत", frequency = 500, localeTag = "ne")
        source.addShortcut("src", "source-only")
        source.addLearnedWord(
            word = "साहित्यपोस्ट",
            frequency = 180,
            localeTag = "ne",
            confirmCount = 5,
            lastUsedEpochDay = 20_200L,
        )
        source.addLearnedWord(
            word = "pokhareli",
            frequency = 140,
            localeTag = "en",
            confirmCount = 3,
            lastUsedEpochDay = 20_201L,
        )
        source.recordCommittedWord("नेपाल", isPrivateSession = false)
        source.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_202L)
        source.recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_203L)
        source.recordRejection("teh", "the", isPrivateSession = false)
        source.blockWord("निषेधित")

        val exported = source.exportLearnedStateTsv()
        val applied = target.importLearnedStateTsv(exported)
        assertEquals(6, applied)
        assertTrue(target.snapshot.version > versionBefore)
        assertTrue(target.snapshot.vocabularyVersion > vocabVersionBefore)

        // Explicit words & shortcuts in target are untouched; source's explicit/shortcut were not copied.
        assertEquals(700, target.personalWord("सितौला")?.frequency)
        assertTrue(target.personalWord("सितौला")?.isExplicit == true)
        assertEquals(650, target.personalWord("Akshar")?.frequency)
        assertTrue(target.personalWord("Akshar")?.isExplicit == true)
        assertEquals("नमस्ते", target.expansionFor("नम"))
        assertFalse(target.isPersonalWord("म्यानुअलस्रोत"))
        assertNull(target.expansionFor("src"))

        // Imported learned state is intact.
        val learnedNe = target.personalWord("साहित्यपोस्ट")
        assertNotNull(learnedNe)
        assertFalse(learnedNe.isExplicit)
        assertEquals(180, learnedNe.frequency)
        assertEquals(5, learnedNe.confirmCount)
        assertEquals(20_200L, learnedNe.lastUsedEpochDay)
        assertEquals(140, target.personalWord("pokhareli")?.frequency)
        assertTrue(target.wordUsageBoost("नेपाल") > 0.0)
        assertEquals(2, target.romanizedPreferences("kathmandu").single().acceptCount)
        assertEquals(1, target.rejectionCount("teh", "the"))
        assertTrue(target.isBlocked("निषेधित"))
        assertEquals(exported, target.exportLearnedStateTsv())

        // Importing only non-word learned records bumps version without bumping vocabularyVersion.
        val vBeforeUsage = target.snapshot.version
        val vvBeforeUsage = target.snapshot.vocabularyVersion
        assertEquals(1, target.importLearnedStateTsv("# akshar-user-lexicon v1\nusage\tकाठमाडौं\t3\t99\n"))
        assertTrue(target.snapshot.version > vBeforeUsage)
        assertEquals(vvBeforeUsage, target.snapshot.vocabularyVersion)

        // Full caps (2000 ne, 1000 en, 1500 roman_pref) hold on importLearnedStateTsv while keeping explicit words.
        val cons = "कखगघचछजझतथदधनपफबभमयर"
        val latin = "bcdfghjklmnpqrstvwxz"
        val sb = StringBuilder()
        sb.append(UserLexiconOverlay.TSV_HEADER).append('\n')
        for (i in 0 until 2_010) {
            val w = "अ" + cons[i / 400] + cons[(i / 20) % 20] + cons[i % 20]
            sb.append("learned\t").append(w).append('\t').append(100 + (i % 100))
                .append("\tne\t3\t").append(10 + (i % 50)).append('\n')
        }
        for (i in 0 until 1_010) {
            val w = "ka" + latin[i / 100] + "a" + latin[(i % 100) / 5] + "e" + latin[i % 5]
            sb.append("learned\t").append(w).append('\t').append(100 + (i % 100))
                .append("\ten\t3\t").append(10 + (i % 50)).append('\n')
        }
        for (i in 0 until 1_510) {
            val rk = "ka" + latin[i / 100] + "e" + latin[(i % 100) / 5] + "i" + latin[i % 5]
            sb.append("roman_pref\t").append(rk).append("\tनेपाल\t0\t")
                .append(2 + (i % 5)).append("\t0\t").append(10 + (i % 50)).append('\n')
        }
        val cappedOverlay = UserLexiconOverlay().apply {
            addWord("म्यानुअल", frequency = 500, localeTag = "ne")
            addWord("AksharManual", frequency = 500, localeTag = "en")
        }
        assertTrue(cappedOverlay.importLearnedStateTsv(sb.toString()) >= 4_530)
        val snapCapped = cappedOverlay.snapshot
        assertEquals(2, snapCapped.explicitWords.size)
        assertEquals(
            UserLexiconOverlay.MAX_LEARNED_NEPALI_WORDS,
            snapCapped.learnedWords.count { it.localeTag == "ne" },
        )
        assertEquals(
            UserLexiconOverlay.MAX_LEARNED_ENGLISH_WORDS,
            snapCapped.learnedWords.count { it.localeTag == "en" },
        )
        assertEquals(UserLexiconOverlay.MAX_ROMAN_PREFERENCES, snapCapped.romanPreferenceList.size)
        assertTrue(cappedOverlay.isPersonalWord("म्यानुअल"))
        assertTrue(cappedOverlay.isPersonalWord("AksharManual"))
    }
}

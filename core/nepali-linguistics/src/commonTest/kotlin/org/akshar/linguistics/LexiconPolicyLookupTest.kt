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

import org.akshar.linguistics.TieredTestLexicons.aliasFile
import org.akshar.linguistics.TieredTestLexicons.both
import org.akshar.linguistics.TieredTestLexicons.row
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Romanized transliteration, the neural re-ranker, the glide vocabulary, explicit lookup and the
 * alias table ask the eligibility policy. Every lexicon here is synthetic and carries explicit tiers.
 */
class LexiconPolicyLookupTest {

    private companion object {
        // Invented letter strings. SHORT_I and LONG_I differ only in vowel length, so one
        // single-vowel Romanized spelling reads as either of them.
        const val SHORT_I = "तिपालट"
        const val LONG_I = "तीपालट"

        const val TARGET = "किमालूड"
        const val OTHER = "गोसानेप"
        const val WRONG = "पटमालि"
        const val RIGHT = "फडमालीक"
        const val UNLISTED = "झुपालेङ"
        const val NEURAL_QUERY = "qorvanti"

        val OFFENSIVE = DictionaryRow.FLAG_POSSIBLY_OFFENSIVE

        fun roman(word: String): String = RomanizedNepaliTransliterator.romanizeDevanagari(word)

        fun singleVowel(word: String): String = NepaliPhonetics.singleVowelRoman(roman(word))

        /** Spellings one keyboard slip away from [latin]: neighbours swapped, or one letter lost. */
        fun slips(latin: String): List<String> {
            val out = LinkedHashSet<String>()
            for (i in 0 until latin.length - 1) {
                if (latin[i] == latin[i + 1]) continue
                out.add(latin.substring(0, i) + latin[i + 1] + latin[i] + latin.substring(i + 2))
            }
            for (i in 1 until latin.length) out.add(latin.removeRange(i, i + 1))
            out.remove(latin)
            return out.toList()
        }

        fun texts(candidates: List<TransliterationCandidate>): List<String> = candidates.map { it.text }

        /** Everything [lexicon] offers for [latin]; the list is wide so that nothing is cut off. */
        fun offered(lexicon: NepaliCoreLexicon, latin: String, allowOffensive: Boolean = false): List<String> =
            texts(
                RomanizedNepaliTransliterator(lexicon)
                    .transliterate(latin, maxCandidates = WIDE, allowPossiblyOffensive = allowOffensive),
            )

        const val WIDE = 20

        val BACKINGS: List<Pair<String, (List<DictionaryRow>) -> NepaliCoreLexicon>> = listOf(
            "core" to { rows -> TieredTestLexicons.core(rows) },
            "binary" to { rows -> TieredTestLexicons.binary(rows) },
        )
    }

    // ---- Romanized transliteration ---------------------------------------------------------------

    @Test
    fun penalizedEntryRanksBelowAnOrdinaryEntryOfTheSameFit() {
        val typed = singleVowel(SHORT_I)
        assertEquals(typed, singleVowel(LONG_I), "the two words must read the same")
        fun order(
            shortTier: LexiconTier,
            longTier: LexiconTier,
            config: LexiconEligibilityConfig,
        ): List<List<String>> {
            val rows = listOf(row(SHORT_I, shortTier, 400), row(LONG_I, longTier, 400))
            return both(rows, config = config).map { (_, lexicon) ->
                offered(lexicon, typed).filter { it == SHORT_I || it == LONG_I }
            }
        }
        val on = LexiconEligibilityConfig.DEFAULT
        for (tier in listOf(LexiconTier.RARE, LexiconTier.REGIONAL)) {
            for (found in order(LexiconTier.COMMON, tier, on)) assertEquals(listOf(SHORT_I, LONG_I), found, "$tier")
            for (found in order(tier, LexiconTier.COMMON, on)) assertEquals(listOf(LONG_I, SHORT_I), found, "$tier")
        }
        // The margin comes from the configuration: a large one decides whatever else differs.
        val wide = on.copy(transliterationMargin = 3.0)
        for (found in order(LexiconTier.COMMON, LexiconTier.RARE, wide)) assertEquals(SHORT_I, found.first())
        for (found in order(LexiconTier.RARE, LexiconTier.COMMON, wide)) assertEquals(LONG_I, found.first())
    }

    @Test
    fun rareWordSpelledExactlyStaysReachable() {
        for (tier in listOf(LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.UNVERIFIED)) {
            val rows = listOf(row(TARGET, tier, 60), row(OTHER, LexiconTier.COMMON, 900))
            for ((backing, lexicon) in both(rows)) {
                val found = RomanizedNepaliTransliterator(lexicon).transliterate(roman(TARGET))
                assertEquals(TARGET, found.first().text, "$tier ($backing)")
            }
        }
    }

    @Test
    fun exactOnlyEntryIsNotProducedFromAFuzzyMatch() {
        val exact = roman(TARGET)
        for ((backing, build) in BACKINGS) {
            val control = build(listOf(row(TARGET, LexiconTier.COMMON, 600)))
            val without = build(listOf(row(OTHER, LexiconTier.COMMON, 600)))
            val unverified = build(listOf(row(TARGET, LexiconTier.UNVERIFIED, 600)))
            val off = unverified.withEligibility(LexiconEligibilityConfig.TIERS_OFF)
            assertTrue(TARGET in offered(unverified, exact), backing)
            var checked = 0
            for (slip in slips(exact)) {
                // A slip counts only when the lexicon is what leads from it to the word: an
                // ordinary entry is found, and without the entry the letters do not spell the word.
                if (TARGET !in offered(control, slip) || TARGET in offered(without, slip)) continue
                checked++
                assertFalse(TARGET in offered(unverified, slip), "$slip ($backing)")
                // The switch: without tier eligibility the entry is an ordinary one again.
                assertTrue(TARGET in offered(off, slip), "$slip ($backing)")
            }
            assertTrue(checked > 0, "no slip of $exact exercised the lexicon ($backing)")
        }
    }

    @Test
    fun fragmentsAndMisspellingsAreNotCompletedAndAMisspellingLeadsToItsPreferredForm() {
        val prefix = roman(WRONG).dropLast(2)
        assertTrue(prefix.length >= 3, prefix)
        for ((backing, lexicon) in both(listOf(row(WRONG, LexiconTier.COMMON, 600)))) {
            assertTrue(WRONG in offered(lexicon, prefix), "control: an ordinary word completes ($backing)")
        }
        for (tier in listOf(LexiconTier.FRAGMENT, LexiconTier.MISSPELLING, LexiconTier.UNVERIFIED)) {
            for ((backing, lexicon) in both(listOf(row(WRONG, tier, 600)))) {
                assertFalse(WRONG in offered(lexicon, prefix), "$tier ($backing)")
            }
        }
        val rows = listOf(row(WRONG, LexiconTier.MISSPELLING, 600), row(RIGHT, LexiconTier.COMMON, 500))
        val aliases = aliasFile(Triple(WRONG, RIGHT, "misspelling"))
        for ((backing, lexicon) in both(rows, aliases = aliases)) {
            val found = offered(lexicon, roman(WRONG))
            val right = found.indexOf(RIGHT)
            val wrong = found.indexOf(WRONG)
            assertTrue(right >= 0, "$found ($backing)")
            // The typed letters may still spell the wrong form, but never ahead of the right one.
            assertTrue(wrong < 0 || right < wrong, "$found ($backing)")
        }
    }

    @Test
    fun completionOfARomanizedPrefixFollowsThePolicy() {
        val prefix = roman(TARGET).dropLast(2)
        assertTrue(prefix.length >= 3, prefix)
        fun completes(lexicon: NepaliCoreLexicon, allowOffensive: Boolean = false): Boolean =
            TARGET in offered(lexicon, prefix, allowOffensive)
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            val expected = tier in TieredTestLexicons.ORDINARY_TIERS || tier == LexiconTier.RARE ||
                tier == LexiconTier.REGIONAL || tier == LexiconTier.BOUND_MARKER
            for ((backing, lexicon) in both(listOf(row(TARGET, tier, 600)))) {
                assertEquals(expected, completes(lexicon), "$tier ($backing)")
            }
        }
        for ((backing, lexicon) in both(listOf(row(TARGET, LexiconTier.COMMON, 600, low = OFFENSIVE)))) {
            assertFalse(completes(lexicon), backing)
            assertTrue(completes(lexicon, allowOffensive = true), backing)
        }
    }

    @Test
    fun boundMarkerAndOffensiveWordAreWrittenWhenSpelledOut() {
        val rows = listOf(
            row(TARGET, LexiconTier.BOUND_MARKER, 600),
            row(OTHER, LexiconTier.COMMON, 600, low = OFFENSIVE),
        )
        for ((backing, lexicon) in both(rows)) {
            val transliterator = RomanizedNepaliTransliterator(lexicon)
            assertEquals(TARGET, transliterator.transliterate(roman(TARGET)).first().text, backing)
            val offensive = transliterator.transliterate(roman(OTHER))
            assertTrue(offensive.any { it.text == OTHER }, backing)
            assertTrue(offensive.none { it.isAutoCommit }, backing)
        }
    }

    // ---- Neural re-ranking -----------------------------------------------------------------------

    private class FixedBeam(private val beam: List<Pair<String, Double>>) : NeuralFallbackEngine {
        override var isLoaded: Boolean = false
            private set

        override fun ensureLoaded(): Boolean {
            isLoaded = true
            return true
        }

        override fun releaseMemory() {
            isLoaded = false
        }

        override fun estimatedMemoryBytes(): Long = 0L

        override fun cancelInFlight(): Long = 1L

        override fun currentGeneration(): Long = 1L

        override fun beamSearch(
            roman: String,
            beamSize: Int,
            maxResults: Int,
            cancelGen: Long,
        ): List<Pair<String, Double>> = beam.take(maxResults)

        override fun scoreCandidates(roman: String, candidates: List<String>, cancelGen: Long): DoubleArray =
            DoubleArray(candidates.size) { -1.0 }
    }

    private fun neuralTexts(
        lexicon: NepaliCoreLexicon,
        guess: String,
        allowOffensive: Boolean = false,
        overlay: UserLexiconOverlay? = null,
    ): List<String> {
        val coordinator = HybridTransliterationCoordinator(
            lexicon = lexicon,
            enhancementConfig = TransliterationEnhancementConfig.DISABLED,
            neuralEngine = FixedBeam(listOf(guess to -0.1)),
        )
        // The gate is not under test: the refinement is asked for directly.
        val stage1 = Stage1Result(emptyList(), shouldRunNeural = true, skipReason = null, servedFromCache = false)
        val refined = coordinator.stage2Refine(
            NEURAL_QUERY,
            stage1,
            maxCandidates = WIDE,
            overlay = overlay,
            allowPossiblyOffensive = allowOffensive,
        )
        assertTrue(refined.neuralExecuted)
        return texts(refined.candidates)
    }

    @Test
    fun aNeuralGuessIsNeverAnExactReadingSoExactOnlyEntriesAreDropped() {
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            val expected = tier in TieredTestLexicons.ORDINARY_TIERS || tier == LexiconTier.RARE ||
                tier == LexiconTier.REGIONAL || tier == LexiconTier.BOUND_MARKER
            for ((backing, lexicon) in both(listOf(row(TARGET, tier, 600)))) {
                assertEquals(expected, TARGET in neuralTexts(lexicon, TARGET), "$tier ($backing)")
            }
        }
        for ((backing, lexicon) in both(listOf(row(TARGET, LexiconTier.COMMON, 600, low = OFFENSIVE)))) {
            assertFalse(TARGET in neuralTexts(lexicon, TARGET), backing)
            assertTrue(TARGET in neuralTexts(lexicon, TARGET, allowOffensive = true), backing)
        }
        for ((backing, lexicon) in both(listOf(row(TARGET, LexiconTier.UNVERIFIED, 600)))) {
            // A word the lexicon does not list is a name or a new word and stays.
            assertTrue(UNLISTED in neuralTexts(lexicon, UNLISTED), backing)
            val overlay = UserLexiconOverlay()
            overlay.addWord(TARGET)
            assertTrue(TARGET in neuralTexts(lexicon, TARGET, overlay = overlay), backing)
        }
    }

    // ---- Glide typing vocabulary -----------------------------------------------------------------

    private fun glideRows(): List<DictionaryRow> {
        val weights = mapOf(
            LexiconTier.COMMON to 500,
            LexiconTier.INFLECTED to 400,
            LexiconTier.PROPER_NOUN to 300,
            LexiconTier.RARE to 999,
            LexiconTier.REGIONAL to 998,
            LexiconTier.BOUND_MARKER to 997,
        )
        return TieredTestLexicons.WRITTEN_TIERS.map { row(glideWord(it), it, weights[it] ?: 1000) } +
            row(OTHER, LexiconTier.COMMON, 1000, low = OFFENSIVE)
    }

    private fun glideWord(tier: LexiconTier): String = "नकाल" + "कटडपबगजमसर"[tier.code]

    @Test
    fun glideVocabularyHoldsOrdinaryWordsFirstThenPenalizedOnesAndNothingElse() {
        val ordinary = TieredTestLexicons.ORDINARY_TIERS.map { glideWord(it) }
        val penalized = listOf(LexiconTier.RARE, LexiconTier.REGIONAL, LexiconTier.BOUND_MARKER).map { glideWord(it) }
        val rows = glideRows()
        for ((backing, lexicon) in both(rows)) {
            assertEquals(ordinary + penalized, lexicon.topEntries(50).map { it.word }, backing)
            assertEquals(ordinary, lexicon.topEntries(3).map { it.word }, backing)
            val withOffensive = lexicon.topEntries(4, allowOffensive = true).map { it.word }
            assertEquals(listOf(OTHER) + ordinary, withOffensive, backing)
            assertTrue(lexicon.topEntries(0).isEmpty(), backing)
        }
        // The compact dictionary answers the same on its own.
        val akd = AksharBinaryLexicon.fromBytes(AksharBinaryLexicon.encode(rows))
        assertEquals(ordinary + penalized, akd.topEntries(50).map { it.word })
        assertEquals(ordinary, akd.topEntries(3).map { it.word })
        assertEquals(listOf(OTHER) + ordinary, akd.topEntries(4, allowOffensive = true).map { it.word })
        for ((backing, lexicon) in both(rows, config = LexiconEligibilityConfig.TIERS_OFF)) {
            // The switch: without tier eligibility every entry but the offensive one is vocabulary.
            val all = TieredTestLexicons.WRITTEN_TIERS.map { glideWord(it) }.toSet()
            assertEquals(all, lexicon.topEntries(50).map { it.word }.toSet(), backing)
        }
    }

    @Test
    fun poolOrderPutsUnproducibleEntriesBehindWhateverTheirWeight() {
        for ((backing, lexicon) in both(glideRows())) {
            val words = lexicon.wordsWithPrefix("नकाल").map { it.word }
            val rank = words.map { LexiconEligibilityPolicy.rankClass(lexicon.entry(it)!!.flags) }
            assertEquals(rank.sorted(), rank, "$words ($backing)")
            assertEquals(TieredTestLexicons.WRITTEN_TIERS.size, words.size, backing)
        }
    }

    // ---- Explicit lookup -------------------------------------------------------------------------

    @Test
    fun lookupFindsEveryRealWordAndSaysWhatItIs() {
        for (tier in TieredTestLexicons.WRITTEN_TIERS) {
            for ((backing, lexicon) in both(listOf(row(TARGET, tier, 321)))) {
                val label = "$tier ($backing)"
                val found = lexicon.lookup(" $TARGET ")
                assertEquals(TARGET, found.word, label)
                assertEquals(tier, found.tier, label)
                assertEquals(321, found.frequency, label)
                val isWord = tier != LexiconTier.FRAGMENT && tier != LexiconTier.MISSPELLING
                assertEquals(isWord, found.isWord, label)
                assertEquals(isWord, lexicon.isRecognized(TARGET), label)
                assertTrue(TARGET in lexicon, "a listed entry stays listed: $label")
                assertFalse(found.isPersonal || found.isPossiblyOffensive || found.isSecondaryVariant, label)
                assertNull(found.preferredForm, label)
            }
        }
    }

    @Test
    fun lookupReportsFlagsAliasesAndPersonalWords() {
        val low = OFFENSIVE or DictionaryRow.FLAG_SECONDARY_VARIANT or DictionaryRow.FLAG_COMPOUND
        val rows = listOf(
            row(TARGET, LexiconTier.REGIONAL, 200, low = low),
            row(WRONG, LexiconTier.MISSPELLING, 100),
            row(RIGHT, LexiconTier.COMMON, 500),
            DictionaryRow(OTHER, 150, DictionaryRow.FLAG_EXTENDED_VOCABULARY),
        )
        val aliases = aliasFile(Triple(WRONG, RIGHT, "misspelling"), Triple(UNLISTED, RIGHT, "eyelash"))
        for ((backing, lexicon) in both(rows, aliases = aliases)) {
            val flagged = lexicon.lookup(TARGET)
            assertTrue(flagged.isWord && flagged.isPossiblyOffensive, backing)
            assertTrue(flagged.isSecondaryVariant && flagged.isCompound, backing)
            assertEquals(LexiconTier.REGIONAL, flagged.tier, backing)

            val wrong = lexicon.lookup(WRONG)
            assertFalse(wrong.isWord, backing)
            assertEquals(RIGHT, wrong.preferredForm, backing)
            assertEquals(LexiconAliasKind.MISSPELLING, wrong.aliasKind, backing)
            assertEquals(RIGHT, lexicon.preferredFormOf(WRONG), backing)

            // An alias input that is not an entry: not a word, but its preferred form is known.
            val aliasOnly = lexicon.lookup(UNLISTED)
            assertFalse(aliasOnly.isWord, backing)
            assertNull(aliasOnly.tier, backing)
            assertEquals(RIGHT, aliasOnly.preferredForm, backing)
            assertEquals(LexiconAliasKind.EYELASH, aliasOnly.aliasKind, backing)

            // A file written before tiers: extended vocabulary reads as rare.
            assertEquals(LexiconTier.RARE, lexicon.lookup(OTHER).tier, backing)

            val unknown = lexicon.lookup("ठिमाङ")
            assertFalse(unknown.isWord, backing)
            assertNull(unknown.tier, backing)
            assertEquals(0, unknown.frequency, backing)
            assertFalse(lexicon.lookup("").isWord, backing)

            val overlay = UserLexiconOverlay()
            overlay.addWord(WRONG)
            val personal = lexicon.lookup(WRONG, overlay)
            assertTrue(personal.isWord && personal.isPersonal, backing)
            assertEquals(LexiconTier.MISSPELLING, personal.tier, backing)
        }
    }

    // ---- Alias table -----------------------------------------------------------------------------

    @Test
    fun aliasTableReadsTheContractFormatAndToleratesDamage() {
        val content = "\uFEFF" + LexiconAliasTable.HEADER + "\r\n" +
            "# a comment\r\n" +
            "\r\n" +
            "$WRONG\t$RIGHT\tmisspelling\r\n" +
            "$WRONG\t$OTHER\tjoiner\r\n" + // listed twice: the first row wins
            "$UNLISTED\t$RIGHT\tconjunct-order\n" +
            "$TARGET\t$RIGHT\n" + // no kind
            "$SHORT_I\t$LONG_I\tsomething-new\n" + // a kind of a later version
            "$RIGHT\t$RIGHT\tvariant\n" + // points at itself
            "no-tab-here\n" +
            "\t$RIGHT\tjoiner\n"
        val table = LexiconAliasTable.parse(content)
        assertFalse(table.isEmpty)
        assertEquals(4, table.size)
        assertEquals(LexiconAlias(WRONG, RIGHT, LexiconAliasKind.MISSPELLING), table.aliasOf(WRONG))
        assertEquals(LexiconAliasKind.CONJUNCT_ORDER, table.aliasOf(UNLISTED)?.kind)
        assertEquals(LexiconAliasKind.OTHER, table.aliasOf(TARGET)?.kind)
        assertEquals(LexiconAliasKind.OTHER, table.aliasOf(SHORT_I)?.kind)
        assertEquals(RIGHT, table.preferredOf(WRONG))
        assertNull(table.aliasOf(RIGHT))
        assertNull(table.aliasOf(""))
        assertNull(table.aliasOf("no-tab-here"))
        for (kind in LexiconAliasKind.entries) assertEquals(kind, LexiconAliasKind.ofLabel(kind.label))
        assertTrue(LexiconAliasKind.MISSPELLING.isCorrection && LexiconAliasKind.EYELASH.isCorrection)
        assertFalse(LexiconAliasKind.VARIANT.isCorrection || LexiconAliasKind.OTHER.isCorrection)
    }

    @Test
    fun aMissingOrEmptyAliasFileLeavesTheLexiconAsItWas() {
        val lexicon = TieredTestLexicons.core(listOf(row(RIGHT, LexiconTier.COMMON, 500)))
        assertSame(lexicon, AksharDictionaryLoader.attachAliases(lexicon, null))
        assertSame(lexicon, AksharDictionaryLoader.attachAliases(lexicon, ""))
        assertSame(lexicon, AksharDictionaryLoader.attachAliases(lexicon, LexiconAliasTable.HEADER + "\n"))
        assertSame(lexicon, AksharDictionaryLoader.attachAliases(lexicon, "\u0000\u0001 not a table"))
        assertTrue(lexicon.aliases.isEmpty)
        assertSame(LexiconAliasTable.EMPTY, LexiconAliasTable.parse(""))
        assertNull(lexicon.preferredFormOf(WRONG))
        assertNull(lexicon.lookup(WRONG).preferredForm)
        assertNull(NepaliConservativeCorrector.correct(WRONG, null, null, lexicon))
    }

    @Test
    fun aliasesAndEligibilityTravelWithTheLexiconWithoutCopyingIt() {
        val base = TieredTestLexicons.core(
            listOf(row(RIGHT, LexiconTier.COMMON, 500), row(TARGET, LexiconTier.UNVERIFIED, 500)),
        )
        val withAliases = AksharDictionaryLoader.attachAliases(base, aliasFile(Triple(WRONG, RIGHT, "misspelling")))
        assertEquals(1, withAliases.aliases.size)
        assertSame(base.entries, withAliases.entries)
        assertSame(base.eligibility, withAliases.eligibility)

        val off = withAliases.withEligibility(LexiconEligibilityConfig.TIERS_OFF)
        assertSame(withAliases.aliases, off.aliases)
        assertFalse(off.eligibility.tierEligibility)
        assertSame(withAliases, withAliases.withEligibility(LexiconEligibilityConfig.DEFAULT))
        // A further dictionary merged in keeps both.
        val merged = AksharDictionaryLoader.mergeIntoNepaliLexicon(off, listOf(row(OTHER, LexiconTier.RARE, 100)))
        assertSame(off.aliases, merged.aliases)
        assertFalse(merged.eligibility.tierEligibility)
        // An alias never becomes an output of its own: the preferred form must be a word.
        val dangling = AksharDictionaryLoader.attachAliases(base, aliasFile(Triple(WRONG, UNLISTED, "misspelling")))
        assertNull(dangling.preferredFormOf(WRONG))
        val blocked = UserLexiconOverlay()
        blocked.blockWord(RIGHT)
        assertNull(withAliases.preferredFormOf(WRONG, blocked))
    }

    // ---- Tier codes through the loaders ----------------------------------------------------------

    @Test
    fun aTierWrittenInTheDictionaryWinsOverAnUnclassifiedStarterEntry() {
        val starter = NepaliCoreLexicon.fromText("$TARGET 700\n$RIGHT 600")
        assertEquals(LexiconTier.COMMON, starter.lookup(TARGET).tier)

        val merged = AksharDictionaryLoader.mergeIntoNepaliLexicon(
            starter,
            listOf(row(TARGET, LexiconTier.MISSPELLING, 10)),
        )
        assertEquals(LexiconTier.MISSPELLING, merged.lookup(TARGET).tier)
        assertEquals(700, merged.lookup(TARGET).frequency)
        assertFalse(merged.isRecognized(TARGET))

        val reviewed = listOf(row(TARGET, LexiconTier.UNVERIFIED, 10), row(OTHER, LexiconTier.REGIONAL, 10))
        val layered = AksharDictionaryLoader.loadNepaliBinaryLexicon(AksharBinaryLexicon.encode(reviewed), starter)
        assertEquals(LexiconTier.UNVERIFIED, layered.lookup(TARGET).tier)
        assertEquals(LexiconTier.REGIONAL, layered.lookup(OTHER).tier)
        assertEquals(LexiconTier.COMMON, layered.lookup(RIGHT).tier)
        // The starter word is now judged by the reviewed tier in every feature.
        assertFalse(layered.topEntries(50).any { it.word == TARGET })
        assertTrue(layered.topEntries(50).any { it.word == RIGHT })
        assertTrue(NepaliAutocorrectEngine(layered).corrections("किमालुड").none { it.word == TARGET })

        val rareFlags = row(TARGET, LexiconTier.RARE).flags
        val parsed = AksharDictionaryLoader.parseTsv("$TARGET\t100\t$rareFlags\n$TARGET\t90\t0")
        assertEquals(1, parsed.size)
        assertEquals(LexiconTier.RARE, LexiconTier.ofFlags(parsed[0].flags))
    }
}

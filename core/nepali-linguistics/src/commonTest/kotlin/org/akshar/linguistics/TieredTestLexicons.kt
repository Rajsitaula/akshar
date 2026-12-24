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

/**
 * Small synthetic lexicons with explicit tiers for the eligibility tests. The words are invented
 * letter strings, not vocabulary: a test must show what the policy does with a tier, not what the
 * shipped dictionary happens to contain.
 */
internal object TieredTestLexicons {

    /** One lexicon row of [tier]. [low] carries the flag bits of the low nibble. */
    fun row(word: String, tier: LexiconTier, frequency: Int = 400, low: Int = 0): DictionaryRow =
        DictionaryRow(word, frequency, LexiconTier.withTier(low, tier))

    fun bigram(previous: String, next: String, weight: Int): NepaliCoreLexicon.Bigram =
        NepaliCoreLexicon.Bigram(
            NepaliCoreLexicon.canonicalWord(previous),
            NepaliCoreLexicon.canonicalWord(next),
            weight,
        )

    /** The text of an alias file: the header and one `input, preferred, kind` row per triple. */
    fun aliasFile(vararg rows: Triple<String, String, String>): String =
        buildString {
            append(LexiconAliasTable.HEADER).append('\n')
            for ((input, preferred, kind) in rows) {
                append(input).append('\t').append(preferred).append('\t').append(kind).append('\n')
            }
        }

    /** A lexicon whose words all live in the in-memory list (as the starter lexicon does). */
    fun core(
        rows: List<DictionaryRow>,
        bigrams: List<NepaliCoreLexicon.Bigram> = emptyList(),
        aliases: String? = null,
        config: LexiconEligibilityConfig = LexiconEligibilityConfig.DEFAULT,
    ): NepaliCoreLexicon {
        val entries = rows.map {
            NepaliCoreLexicon.Entry(NepaliCoreLexicon.canonicalWord(it.word), it.frequency, emptyList(), it.flags)
        }
        val lexicon = NepaliCoreLexicon(entries, bigrams, emptyList(), null, config)
        return AksharDictionaryLoader.attachAliases(lexicon, aliases)
    }

    /** A lexicon whose words all live in the compact binary index (as the shipped dictionary does). */
    fun binary(
        rows: List<DictionaryRow>,
        bigrams: List<NepaliCoreLexicon.Bigram> = emptyList(),
        aliases: String? = null,
        config: LexiconEligibilityConfig = LexiconEligibilityConfig.DEFAULT,
    ): NepaliCoreLexicon {
        val base = NepaliCoreLexicon(emptyList(), bigrams, emptyList(), null, config)
        val lexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(AksharBinaryLexicon.encode(rows), base)
        return AksharDictionaryLoader.attachAliases(lexicon, aliases)
    }

    /** Both storage forms of the same words, so a rule is shown to hold whichever holds the entry. */
    fun both(
        rows: List<DictionaryRow>,
        bigrams: List<NepaliCoreLexicon.Bigram> = emptyList(),
        aliases: String? = null,
        config: LexiconEligibilityConfig = LexiconEligibilityConfig.DEFAULT,
    ): List<Pair<String, NepaliCoreLexicon>> = listOf(
        "core" to core(rows, bigrams, aliases, config),
        "binary" to binary(rows, bigrams, aliases, config),
    )

    /** Tiers whose entries are real words. */
    val WORD_TIERS: List<LexiconTier> = listOf(
        LexiconTier.COMMON,
        LexiconTier.RARE,
        LexiconTier.INFLECTED,
        LexiconTier.REGIONAL,
        LexiconTier.PROPER_NOUN,
        LexiconTier.BOUND_MARKER,
        LexiconTier.UNVERIFIED,
    )

    /** Tiers whose entries are ordinary candidates in every feature. */
    val ORDINARY_TIERS: List<LexiconTier> = listOf(
        LexiconTier.COMMON,
        LexiconTier.INFLECTED,
        LexiconTier.PROPER_NOUN,
    )

    /** Every tier a dictionary file can write. */
    val WRITTEN_TIERS: List<LexiconTier> = WORD_TIERS + listOf(LexiconTier.FRAGMENT, LexiconTier.MISSPELLING)
}

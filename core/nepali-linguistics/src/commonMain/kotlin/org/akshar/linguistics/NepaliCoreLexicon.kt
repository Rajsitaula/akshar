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

import org.akshar.linguistics.morph.MorphWeights
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.RecognitionCache
import kotlin.math.exp
import kotlin.math.ln

/**
 * Nepali lexicon: words with a frequency weight (1..1000), optional Romanized aliases and flags,
 * plus word bigrams for next-word prediction.
 *
 * [default] returns the **provisional built-in starter lexicon** ([NepaliLexiconData]): everyday,
 * conversational, formal, literary and administrative vocabulary, verb inflections, Nepal geography
 * and proper nouns. It guarantees a useful offline experience out of the box, but it is designed to
 * be augmented or superseded by loaded external open dictionaries (e.g. `akshar_ne_v1.tsv` built from
 * the MPP `ne_NP` Hunspell dictionary, merged with [AksharDictionaryLoader.mergeIntoNepaliLexicon])
 * and by future owner-provided or user-imported linguistic resources ([UserLexiconOverlay]).
 *
 * Scalability: the lexicon is built to hold 50,000+ words on memory-constrained devices (iOS
 * keyboard extensions have a 30–60 MB Jetsam ceiling). Prefix queries use a binary search over a
 * sorted array of unique words, so they cost `O(log n + matches)` instead of a linear scan, and the
 * Romanized phonetic indexes are only built lazily the first time Romanized lookups are used.
 *
 * Words are stored in canonical form ([DevanagariUnicodeComposer.normalizeDevanagari]).
 *
 * Text format, one record per line (`#` starts a comment line, `~` stands for ZWJ U+200D):
 * - entries: `word frequency [alias ...]`, e.g. `नमस्ते 960 namaste namastey`
 * - bigrams: `previous next weight`, e.g. `मेरो नाम 100`
 * - trigrams: `prevPrev previous next weight`, e.g. `म घर जान्छु 95`
 */
class NepaliCoreLexicon private constructor(
    private val byWord: Map<String, Entry>,
    /** All in-memory core entries, most frequent first. */
    val entries: List<Entry>,
    private val sortedWords: Array<String>,
    private val bigramsByPrevious: Map<String, Map<String, Int>>,
    private val trigramsByContext: Map<String, Map<String, Map<String, Int>>>,
    internal val binaryIndex: AksharBinaryLexicon?,
    sharedRomanIndex: Lazy<RomanIndex>?,
    /**
     * The numbers and the switch of tier eligibility. Every engine built on this lexicon reads
     * them from here. Change them with [withEligibility].
     */
    val eligibility: LexiconEligibilityConfig,
    /** Correction aliases that ship next to the lexicon. Set with [withAliases]. */
    val aliases: LexiconAliasTable,
    /** The lexicon this one was made from, see [clearRecognitionCache]. `null` for a lexicon made from text. */
    private val derivedFrom: NepaliCoreLexicon?,
) {

    internal constructor(
        rawEntries: List<Entry>,
        rawBigrams: List<Bigram>,
        rawTrigrams: List<Trigram> = emptyList(),
        binaryIndex: AksharBinaryLexicon? = null,
        eligibility: LexiconEligibilityConfig = LexiconEligibilityConfig.DEFAULT,
        aliases: LexiconAliasTable = LexiconAliasTable.EMPTY,
        derivedFrom: NepaliCoreLexicon? = null,
    ) : this(
        prepared = prepare(rawEntries, rawBigrams, rawTrigrams, eligibility),
        binaryIndex = binaryIndex?.withEligibility(eligibility),
        sharedRomanIndex = null,
        eligibility = eligibility,
        aliases = aliases,
        derivedFrom = derivedFrom,
    )

    private constructor(
        prepared: Prepared,
        binaryIndex: AksharBinaryLexicon?,
        sharedRomanIndex: Lazy<RomanIndex>?,
        eligibility: LexiconEligibilityConfig,
        aliases: LexiconAliasTable,
        derivedFrom: NepaliCoreLexicon?,
    ) : this(
        byWord = prepared.byWord,
        entries = prepared.entries,
        sortedWords = prepared.sortedWords,
        bigramsByPrevious = prepared.bigramsByPrevious,
        trigramsByContext = prepared.trigramsByContext,
        binaryIndex = binaryIndex,
        sharedRomanIndex = sharedRomanIndex,
        eligibility = eligibility,
        aliases = aliases,
        derivedFrom = derivedFrom,
    )

    private class Prepared(
        val byWord: Map<String, Entry>,
        val entries: List<Entry>,
        val sortedWords: Array<String>,
        val bigramsByPrevious: Map<String, Map<String, Int>>,
        val trigramsByContext: Map<String, Map<String, Map<String, Int>>>,
    )

    /**
     * A lexicon word. [flags] is a bit set of [AksharDictionaryLoader] flags, e.g.
     * [DictionaryRow.FLAG_POSSIBLY_OFFENSIVE].
     */
    data class Entry(val word: String, val frequency: Int, val aliases: List<String>, val flags: Int = 0) {
        /** `true` when the entry must not be offered unsolicited unless offensive words are allowed. */
        val isPossiblyOffensive: Boolean get() = (flags and DictionaryRow.FLAG_POSSIBLY_OFFENSIVE) != 0

        /** `true` when the entry is a secondary living orthographic variant. */
        val isSecondaryVariant: Boolean get() = (flags and DictionaryRow.FLAG_SECONDARY_VARIANT) != 0

        /** `true` when the entry belongs to extended literary/technical/low-frequency vocabulary. */
        val isExtendedVocabulary: Boolean get() = (flags and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0

        /** `true` when the entry is a compound or hyphenated word. */
        val isCompound: Boolean get() = (flags and DictionaryRow.FLAG_COMPOUND) != 0

        /** The tier written in [flags]. What a feature may do with it: [NepaliCoreLexicon.eligibilityOf]. */
        val tier: LexiconTier get() = LexiconTier.ofFlags(flags)
    }

    data class Bigram(val previous: String, val next: String, val weight: Int)

    data class Trigram(val prevPrev: String, val previous: String, val next: String, val weight: Int)

    internal class RomanMatch(
        val entry: Entry,
        val quality: Double,
        val explicitAlias: Boolean,
        val autoExact: Boolean,
        val romanization: String = "",
        val inCoreLexicon: Boolean = true,
        /**
         * The table of Roman spellings lists the word for this input and no other word is as good a
         * reading of it. [LexiconAliasTable.withRomanSpellings]
         */
        val listedSpelling: Boolean = false,
    ) {
        /** `true` when the input is a full spelling of the word, not only close to one. */
        val isExact: Boolean get() = explicitAlias || autoExact || listedSpelling
    }

    private class RomanIndex(
        val romanization: Map<String, String>,
        val looseKeysByWord: Map<String, List<String>>,
        val looseIndex: Map<String, List<Entry>>,
        val skeletonIndex: Map<String, List<Entry>>,
        /** All loose keys, sorted, for prefix completion by binary search. */
        val sortedLooseKeys: Array<String>,
        /** Entries owning [sortedLooseKeys] at the same position. */
        val sortedLooseKeyEntries: Array<Entry>,
        /** Common words by their keys with one consonant left out. */
        val misspellings: MisspellingIndex,
    )

    /** Romanized phonetic indexes over core in-memory entries only, built lazily on first use. */
    private val romanIndexLazy: Lazy<RomanIndex> = sharedRomanIndex ?: lazy { buildRomanIndex() }

    /**
     * The remembered answers of [org.akshar.linguistics.morph.NepaliMorphology.recognise] for this
     * lexicon: one bounded table, shared by every feature that reads the lexicon.
     */
    internal var recognitionCache: RecognitionCache = RecognitionCache()

    /**
     * Forgets every remembered word analysis of this lexicon. The table holds the words that were
     * asked about, among them the candidate words of what the user typed, so a keyboard calls this
     * when an input session ends, whichever engines ran in it.
     *
     * Every lexicon object has a table of its own: a lexicon made from another one
     * ([withAliases], [withEligibility], a binary index or a merged dictionary laid over a base)
     * starts with an empty table and neither shares nor copies the table of the lexicon it was
     * made from. Engines built on the earlier object, for example on [default] before the
     * dictionary was loaded, filled that earlier table. So this call empties the table of this
     * lexicon and of every lexicon it was made from, back to the first. It does not reach a
     * lexicon that was made from this one later: call it on the object the engines hold.
     *
     * Safe from any thread at any time, also while other threads read or fill the table: a slot
     * holds one immutable answer and is replaced whole. A lookup that is in progress during the
     * call may store its answer just afterwards, so call this after the last request of the
     * session (as [NeuralPrimaryCoordinator.endSession] does for its own requests).
     */
    fun clearRecognitionCache() {
        var lexicon: NepaliCoreLexicon? = this
        while (lexicon != null) {
            lexicon.recognitionCache.clear()
            lexicon = lexicon.derivedFrom
        }
    }

    /**
     * How many word analyses are remembered now in the tables [clearRecognitionCache] empties:
     * this lexicon's and those of the lexicons it was made from. A count, no text. 0 after
     * [clearRecognitionCache] when nothing reads the lexicon meanwhile.
     */
    fun recognitionCacheSize(): Int {
        var total = 0
        var lexicon: NepaliCoreLexicon? = this
        while (lexicon != null) {
            total += lexicon.recognitionCache.size()
            lexicon = lexicon.derivedFrom
        }
        return total
    }

    private val romanIndex: RomanIndex get() = romanIndexLazy.value

    /**
     * Eagerly builds the lazy Romanized phonetic index and binary word metadata table off the
     * typing path so the first Romanized keystroke does not stall.
     */
    fun warmUpIndexes() {
        romanIndex
        binaryIndex?.warmUpIndexes()
    }

    /** Pool order of this lexicon: rank class, then weight, then the word. */
    private val entryOrder: Comparator<Entry> = entryOrder(eligibility)

    internal fun withBinaryIndex(binary: AksharBinaryLexicon): NepaliCoreLexicon =
        NepaliCoreLexicon(
            byWord = byWord,
            entries = entries,
            sortedWords = sortedWords,
            bigramsByPrevious = bigramsByPrevious,
            trigramsByContext = trigramsByContext,
            binaryIndex = binary.withEligibility(eligibility),
            sharedRomanIndex = romanIndexLazy,
            eligibility = eligibility,
            aliases = aliases,
            derivedFrom = this,
        )

    /**
     * The same lexicon read with another eligibility configuration, for example
     * [LexiconEligibilityConfig.TIERS_OFF] in an ablation run. The word data is shared, not copied.
     */
    fun withEligibility(config: LexiconEligibilityConfig): NepaliCoreLexicon {
        if (config == eligibility) return this
        val reordered = entries.sortedWith(entryOrder(config))
        var sameOrder = true
        for (i in reordered.indices) {
            if (reordered[i] !== entries[i]) {
                sameOrder = false
                break
            }
        }
        return NepaliCoreLexicon(
            byWord = byWord,
            entries = if (sameOrder) entries else reordered,
            sortedWords = sortedWords,
            bigramsByPrevious = bigramsByPrevious,
            trigramsByContext = trigramsByContext,
            binaryIndex = binaryIndex?.withEligibility(config),
            sharedRomanIndex = if (sameOrder) romanIndexLazy else null,
            eligibility = config,
            aliases = aliases,
            derivedFrom = this,
        )
    }

    /** The same lexicon with the correction alias [table]. The word data is shared, not copied. */
    fun withAliases(table: LexiconAliasTable): NepaliCoreLexicon {
        if (table === aliases) return this
        return NepaliCoreLexicon(
            byWord = byWord,
            entries = entries,
            sortedWords = sortedWords,
            bigramsByPrevious = bigramsByPrevious,
            trigramsByContext = trigramsByContext,
            binaryIndex = binaryIndex,
            sharedRomanIndex = romanIndexLazy,
            eligibility = eligibility,
            aliases = table,
            derivedFrom = this,
        )
    }

    private fun buildRomanIndex(): RomanIndex {
        val roman = HashMap<String, String>(entries.size * 2)
        val keys = HashMap<String, List<String>>(entries.size * 2)
        val loose = HashMap<String, MutableList<Entry>>()
        val skel = HashMap<String, MutableList<Entry>>()
        val keyPairs = ArrayList<Pair<String, Entry>>(entries.size + entries.size / 2)
        for (e in entries) {
            val r = NepaliPhonetics.romanize(e.word)
            roman[e.word] = r
            val hasKsha = e.word.contains("\u0915\u094D\u0937")
            val entryKeys = (listOf(NepaliPhonetics.looseKey(r)) +
                e.aliases.map { NepaliPhonetics.looseKey(it, xAsKsh = hasKsha) })
                .filter { it.isNotEmpty() }
                .distinct()
            keys[e.word] = entryKeys
            for (k in entryKeys) {
                loose.getOrPut(k) { ArrayList() }.add(e)
                val s = NepaliPhonetics.skeleton(k)
                val list = skel.getOrPut(s) { ArrayList() }
                if (list.lastOrNull() !== e) list.add(e)
                keyPairs.add(k to e)
            }
        }
        keyPairs.sortWith(Comparator { a, b -> a.first.compareTo(b.first) })
        return RomanIndex(
            romanization = roman,
            looseKeysByWord = keys,
            looseIndex = loose,
            skeletonIndex = skel,
            sortedLooseKeys = Array(keyPairs.size) { keyPairs[it].first },
            sortedLooseKeyEntries = Array(keyPairs.size) { keyPairs[it].second },
            misspellings = MisspellingIndex(entries.map { it to keys.getValue(it.word) }),
        )
    }

    val size: Int
        get() = if (binaryIndex == null) entries.size else maxOf(entries.size, binaryIndex.wordCount)

    val bigramCount: Int get() = bigramsByPrevious.values.sumOf { it.size }

    val trigramCount: Int get() = trigramsByContext.values.sumOf { byPrev -> byPrev.values.sumOf { it.size } }

    operator fun contains(word: String): Boolean =
        byWord.containsKey(word) || (binaryIndex?.contains(word) == true)

    fun entry(word: String): Entry? {
        val core = byWord[word]
        val bin = binaryIndex?.entry(word)
        // A starter word says more than the recognition tail does: the tail has no record to merge.
        if (core != null && bin != null && binaryIndex?.hasRecord(word) != true) return core
        return mergeEntry(core, bin)
    }

    /**
     * Words the lexicon recognizes and never offers: the recognition tail of the binary lexicon.
     * They are not part of [size], have no weight and no Roman key, and are read as
     * [LexiconTier.UNVERIFIED] by [entry], [flagsOf] and everything built on them.
     */
    val recognitionOnlySize: Int get() = binaryIndex?.recognitionTailCount ?: 0

    /** `true` when [word] is known only through the recognition tail. */
    fun isRecognitionOnly(word: String): Boolean =
        !byWord.containsKey(word) && binaryIndex?.inRecognitionTail(word) == true

    /**
     * `true` when [word], whose flags are [flags], may be the root of a form: every word, except a
     * word known only through the recognition tail while [LexiconEligibilityConfig.recognitionTailRoots]
     * is off. The tail is asked only for flags a tail word has, so an ordinary root costs nothing.
     */
    internal fun mayBeRoot(word: String, flags: Int): Boolean =
        flags != AksharBinaryLexicon.RECOGNITION_TAIL_FLAGS || eligibility.recognitionTailRoots ||
            recognitionOnlySize == 0 || !isRecognitionOnly(word)

    fun frequencyOf(word: String): Int = entry(word)?.frequency ?: 0

    /** The flags of [word] as [entry] would report them, or -1 when the lexicon does not list it. */
    internal fun flagsOf(word: String): Int {
        val core = byWord[word]
        val bin = binaryIndex?.flagsOf(word) ?: -1
        if (core == null) return bin
        if (bin < 0 || binaryIndex?.hasRecord(word) != true) return core.flags
        return LexiconTier.mergeFlags(bin, core.flags, extended = core.isExtendedVocabulary)
    }

    /**
     * What [feature] may do with [entry]. This is the only place the engines ask: it applies the
     * lexicon's [eligibility] configuration, and it lets a word the user has taught the keyboard
     * ([overlay]) outrank its tier.
     */
    fun eligibilityOf(
        entry: Entry,
        feature: LexiconFeature,
        allowOffensive: Boolean = false,
        overlay: UserLexiconOverlay? = null,
    ): LexiconEligibility =
        if (overlay != null && overlay.isPersonalWord(entry.word)) {
            eligibility.ofPersonal(feature, entry.flags, allowOffensive)
        } else {
            eligibility.of(feature, entry.flags, allowOffensive)
        }

    /** [eligibilityOf] for a word, or `null` when the lexicon does not list [word]. */
    fun eligibilityOf(
        word: String,
        feature: LexiconFeature,
        allowOffensive: Boolean = false,
        overlay: UserLexiconOverlay? = null,
    ): LexiconEligibility? = entry(word)?.let { eligibilityOf(it, feature, allowOffensive, overlay) }

    /**
     * `true` when [word] counts as a known word: a lexicon entry of a tier that is a word (so not
     * a fragment or a confirmed misspelling), or a word the user has taught the keyboard.
     */
    fun isRecognized(word: String, overlay: UserLexiconOverlay? = null): Boolean {
        if (overlay != null && overlay.isPersonalWord(word)) return true
        val flags = flagsOf(word)
        return flags >= 0 && eligibility.isWord(flags)
    }

    /**
     * The form to write instead of [word] when [word] should be corrected: the alias table lists
     * it with a kind that is a correction, and the preferred form is a word. `null` otherwise, in
     * particular for an accepted variant spelling, which is valid as typed.
     */
    fun preferredFormOf(word: String, overlay: UserLexiconOverlay? = null): String? {
        if (aliases.isEmpty) return null
        val alias = aliases.aliasOf(word) ?: return null
        if (!alias.kind.isCorrection || alias.preferred == word) return null
        if (overlay != null && overlay.isBlocked(alias.preferred)) return null
        return alias.preferred.takeIf { isRecognized(it, overlay) }
    }

    /**
     * Explicit dictionary lookup: is [text] a word, and what is it. Every real entry is found
     * whatever its tier, with its variant and offensive information and, for an alias input, the
     * preferred form. Nothing is filtered here: the caller asked for this word.
     */
    fun lookup(text: String, overlay: UserLexiconOverlay? = null): LexiconLookupResult {
        val word = canonicalWord(text.trim())
        val own = if (word.isEmpty()) null else entry(word)
        val personal = word.isNotEmpty() && overlay?.isPersonalWord(word) == true
        val alias = if (word.isEmpty()) null else aliases.aliasOf(text.trim()) ?: aliases.aliasOf(word)
        // The same answer every feature gets: a stored word, or a regular form of a stored root.
        val known = if (word.isEmpty()) null else NepaliMorphology.recognise(word, this, overlay, analyseListed = true)
        val reading = known?.analysis?.takeIf { it.spelling <= org.akshar.linguistics.morph.Spelling.VARIANT }
        return LexiconLookupResult(
            word = word,
            isWord = known?.isKnown() == true,
            tier = own?.let { eligibility.tierOf(it.flags) } ?: known?.tier,
            frequency = own?.frequency ?: known?.weight ?: 0,
            isSecondaryVariant = own?.isSecondaryVariant == true,
            isPossiblyOffensive = own?.isPossiblyOffensive == true,
            isCompound = own?.isCompound == true,
            isPersonal = personal,
            preferredForm = alias?.preferred,
            aliasKind = alias?.kind,
            isForm = known?.isForm == true,
            root = reading?.root?.takeIf { it != word },
        )
    }

    /** `true` when [word] is known and flagged as possibly offensive. */
    fun isPossiblyOffensive(word: String): Boolean = entry(word)?.isPossiblyOffensive == true

    /** Plain romanization of [word] as used for phonetic indexing, or `null` if unknown. */
    fun romanizationOf(word: String): String? =
        romanIndex.romanization[word] ?: if (binaryIndex?.contains(word) == true) NepaliPhonetics.romanize(word) else null

    /**
     * Up to [limit] entries glide (swipe) typing may produce, across both the core [entries] list
     * and the compact [binaryIndex] (when loaded), deduplicated by word and ordered by class first.
     *
     * Eligibility for [LexiconFeature.GLIDE_TYPING] is applied here: entries that glide typing must
     * never produce (offensive words unless [allowOffensive], unverified words, fragments,
     * misspellings) are left out, ordinary candidates come first by weight, and penalized
     * candidates (rare, regional, bound markers) follow them.
     *
     * Because every ordinary entry precedes every penalized one, a [limit] below the number of
     * ordinary entries returns no penalized entry at all, however common the word. The swipe
     * vocabulary is therefore taken from [swipeEntries], which selects by weight.
     */
    fun topEntries(limit: Int, allowOffensive: Boolean = false): List<Entry> {
        if (limit <= 0) return emptyList()
        val bin = binaryIndex
        fun use(entry: Entry): CandidateUse =
            eligibility.of(LexiconFeature.GLIDE_TYPING, entry.flags, allowOffensive).use
        val merged = LinkedHashMap<String, Entry>(minOf(limit, size.coerceAtLeast(16)) * 2)
        for (entry in entries) {
            // The dictionary asset may classify a starter word, so the merged entry is judged.
            val whole = if (bin == null) entry else mergeEntry(entry, bin.entry(entry.word)) ?: entry
            if (use(whole) >= CandidateUse.PENALIZED) merged[entry.word] = whole
        }
        if (bin != null) {
            for (entry in bin.topEntries(limit, allowOffensive)) {
                if (entry.word in merged || byWord.containsKey(entry.word)) continue
                merged[entry.word] = entry
            }
        }
        return merged.values
            .sortedWith(
                Comparator { a, b ->
                    val aNorm = if (use(a) == CandidateUse.NORMAL) 1 else 0
                    val bNorm = if (use(b) == CandidateUse.NORMAL) 1 else 0
                    if (aNorm != bNorm) return@Comparator bNorm - aNorm
                    val freqCmp = b.frequency.compareTo(a.frequency)
                    if (freqCmp != 0) freqCmp else a.word.compareTo(b.word)
                },
            )
            .take(limit)
    }

    /**
     * The swipe (glide) typing vocabulary: the entries a person is likely to swipe, chosen by what
     * each entry is and not by its place in a count.
     *
     * An entry is taken when [LexiconFeature.GLIDE_TYPING] may produce it (ordinary or penalized;
     * offensive words only with [allowOffensive]) and running text has shown it: its weight is at
     * least [minFrequency], by default one step above the weight of a stored word that no corpus
     * attests ([MorphWeights.FLOOR]). A starter word ([entries]) needs no such evidence, because
     * the starter list is itself a list of everyday words. A penalized entry (rare, regional, bound
     * marker) is in the vocabulary like any other; that it ranks below an ordinary candidate of
     * similar fit is decided where the candidates are scored, not by leaving it out.
     *
     * The result is ordered by weight, an ordinary entry before a penalized one of the same
     * weight, then by word. [limit] only bounds memory: when more entries qualify, the ones left
     * out are the ones with the least weight, so changing the tier of one word moves that word and
     * nothing else.
     */
    fun swipeEntries(
        limit: Int,
        allowOffensive: Boolean = false,
        minFrequency: Int = SWIPE_MIN_FREQUENCY,
    ): List<Entry> {
        if (limit <= 0) return emptyList()
        val bin = binaryIndex
        fun use(entry: Entry): CandidateUse =
            eligibility.of(LexiconFeature.GLIDE_TYPING, entry.flags, allowOffensive).use
        val merged = LinkedHashMap<String, Entry>(minOf(limit, size.coerceAtLeast(16)) * 2)
        for (entry in entries) {
            // The dictionary asset may classify a starter word, so the merged entry is judged.
            val whole = if (bin == null) entry else mergeEntry(entry, bin.entry(entry.word)) ?: entry
            if (use(whole) >= CandidateUse.PENALIZED) merged[entry.word] = whole
        }
        if (bin != null) {
            for (entry in bin.swipeEntries(limit, minFrequency, allowOffensive)) {
                if (entry.word in merged || byWord.containsKey(entry.word)) continue
                merged[entry.word] = entry
            }
        }
        return merged.values
            .sortedWith(
                Comparator { a, b ->
                    val freqCmp = b.frequency.compareTo(a.frequency)
                    if (freqCmp != 0) return@Comparator freqCmp
                    val aNorm = if (use(a) == CandidateUse.NORMAL) 1 else 0
                    val bNorm = if (use(b) == CandidateUse.NORMAL) 1 else 0
                    if (aNorm != bNorm) bNorm - aNorm else a.word.compareTo(b.word)
                },
            )
            .take(limit)
    }

    /**
     * Entries starting with [prefix] (canonical Devanagari), ranked by rank class, weight and word.
     *
     * Runs a binary search over the sorted core word array (and compact [binaryIndex] when present)
     * and selects the top [limit] matches, keeping core conversational words ahead of extended
     * vocabulary while surfacing specific uncommon/literary matches cleanly.
     */
    fun wordsWithPrefix(prefix: String, limit: Int = Int.MAX_VALUE): List<Entry> {
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        val bin = binaryIndex
        val from = lowerBound(sortedWords, prefix)
        var to = from
        while (to < sortedWords.size && sortedWords[to].startsWith(prefix)) to++

        if (bin == null) {
            if (from == to) return emptyList()
            return topEntries(to - from, limit, entryOrder) { byWord.getValue(sortedWords[from + it]) }
        }

        val fetchLimit = if (limit > Int.MAX_VALUE - 16) Int.MAX_VALUE else limit + 16
        val merged = LinkedHashMap<String, Entry>()
        if (from < to) {
            val coreTop = topEntries(to - from, fetchLimit, entryOrder) { byWord.getValue(sortedWords[from + it]) }
            for (e in coreTop) {
                merged[e.word] = mergeEntry(e, bin.entry(e.word)) ?: e
            }
        }
        for (b in bin.wordsWithPrefix(prefix, fetchLimit)) {
            if (b.word !in merged) {
                merged[b.word] = mergeEntry(byWord[b.word], b) ?: b
            }
        }
        if (merged.isEmpty()) return emptyList()
        val list = merged.values.toList()
        return topEntries(list.size, limit, entryOrder) { list[it] }
    }

    /** Multi-word expression (MWE) continuations following [previous] from the compact binary lexicon. */
    fun mweNextWords(previous: String, limit: Int = 8): List<Pair<String, Int>> =
        binaryIndex?.mweNextWords(previous, limit).orEmpty()

    /**
     * Fast Devanagari phonetic-skeleton candidate lookup across the compact binary lexicon
     * (including single-character skeleton deletions when length >= 4 for nasal/conjunct recovery).
     */
    internal fun devaSkeletonCandidates(word: String, limit: Int = 96): List<Entry> {
        val bin = binaryIndex ?: return emptyList()
        if (limit <= 0 || word.isEmpty()) return emptyList()
        val sk = AksharBinaryLexicon.devanagariSkeleton(word)
        if (sk.isEmpty()) return emptyList()

        val merged = LinkedHashMap<String, Entry>()
        fun collect(key: String, cap: Int) {
            for (e in bin.lookupDevanagariSkeleton(key, cap)) {
                if (e.word !in merged) {
                    merged[e.word] = mergeEntry(byWord[e.word], e) ?: e
                }
            }
        }
        collect(sk, limit)
        if (sk.length >= 4) {
            val perVariantCap = maxOf(16, limit / 2)
            val seenVariants = HashSet<String>(sk.length)
            for (i in sk.indices) {
                val variant = sk.removeRange(i, i + 1)
                if (variant.isNotEmpty() && seenVariants.add(variant)) {
                    collect(variant, perVariantCap)
                }
            }
        }
        if (merged.isEmpty()) return emptyList()
        val list = merged.values.toList()
        return topEntries(list.size, limit, entryOrder) { list[it] }
    }

    fun bigramWeight(previous: String, next: String): Int = bigramsByPrevious[previous]?.get(next) ?: 0

    fun trigramWeight(prevPrev: String, previous: String, next: String): Int =
        trigramsByContext[prevPrev]?.get(previous)?.get(next) ?: 0

    /** Words known to follow [previous], strongest first. */
    fun nextWords(previous: String): List<Pair<String, Int>> {
        val m = bigramsByPrevious[previous] ?: return emptyList()
        return m.entries
            .sortedWith(
                Comparator { a, b ->
                    val vCmp = b.value.compareTo(a.value)
                    if (vCmp != 0) vCmp else frequencyOf(b.key).compareTo(frequencyOf(a.key))
                },
            )
            .map { it.key to it.value }
    }

    /**
     * Words known to follow `[prevPrev, previous]`, combining trigram and bigram evidence
     * (falling back cleanly to [nextWords] when [prevPrev] is absent or unseen).
     */
    fun nextWordsForContext(prevPrev: String?, previous: String): List<Pair<String, Int>> {
        val combined = combinedTrigramWeights(prevPrev, previous) ?: return nextWords(previous)
        return combined.entries
            .sortedWith(
                Comparator { a, b ->
                    val vCmp = b.value.compareTo(a.value)
                    if (vCmp != 0) return@Comparator vCmp
                    val fCmp = frequencyOf(b.key).compareTo(frequencyOf(a.key))
                    if (fCmp != 0) fCmp else a.key.compareTo(b.key)
                },
            )
            .map { it.key to it.value }
    }

    /** Caller-owned weights for prediction, before phrase and user boosts determine the final order. */
    internal fun nextWordWeights(prevPrev: String?, previous: String): MutableMap<String, Int> =
        combinedTrigramWeights(prevPrev, previous) ?: bigramsByPrevious[previous]?.toMutableMap() ?: LinkedHashMap()

    private fun combinedTrigramWeights(prevPrev: String?, previous: String): MutableMap<String, Int>? {
        if (prevPrev.isNullOrEmpty()) return null
        val trigramMap = trigramsByContext[prevPrev]?.get(previous) ?: return null
        val bigramMap = bigramsByPrevious[previous]
        val combined = LinkedHashMap<String, Int>()
        for ((w, tw) in trigramMap) {
            val bw = bigramMap?.get(w) ?: 0
            combined[w] = 100 + tw * 2 + bw
        }
        if (bigramMap != null) {
            for ((w, bw) in bigramMap) {
                if (w !in combined) combined[w] = bw
            }
        }
        return combined
    }

    /** All bigrams of this lexicon (used when merging external dictionaries). */
    internal fun bigrams(): List<Bigram> {
        val result = ArrayList<Bigram>(bigramCount)
        for ((previous, m) in bigramsByPrevious) for ((next, w) in m) result.add(Bigram(previous, next, w))
        return result
    }

    /** All trigrams of this lexicon (used when merging external dictionaries). */
    internal fun trigrams(): List<Trigram> {
        val result = ArrayList<Trigram>(trigramCount)
        for ((prevPrev, byPrev) in trigramsByContext) {
            for ((previous, m) in byPrev) {
                for ((next, w) in m) result.add(Trigram(prevPrev, previous, next, w))
            }
        }
        return result
    }

    /** Common words that the lowercase Latin token [input] misses by one consonant, closest first. */
    internal fun misspelledWords(input: String): List<MisspellingIndex.Match> =
        NepaliPhonetics.looseKeys(input).flatMap { romanIndex.misspellings.find(it) }

    /** Phonetic lookup of a lowercase Latin token against core romanizations, aliases, and binary index. */
    internal fun lookupRomanized(input: String): List<RomanMatch> {
        val lower = input.lowercase()
        val queryKeys = NepaliPhonetics.looseKeys(lower)
        if (queryKeys.isEmpty()) return emptyList()
        val index = romanIndex
        val bin = binaryIndex
        val candidates = LinkedHashMap<String, Entry>()
        val listed = aliases.wordsSpelled(lower)
        for (word in listed) entry(word)?.let { candidates[word] = it }
        var hasExactLooseHit = false

        fun addCore(list: List<Entry>?, exactLoose: Boolean) {
            if (list.isNullOrEmpty()) return
            if (exactLoose) hasExactLooseHit = true
            for (e in list) {
                if (e.word !in candidates) {
                    candidates[e.word] = mergeEntry(e, bin?.entry(e.word)) ?: e
                }
            }
        }

        fun addBinary(list: List<Entry>, exactLoose: Boolean) {
            if (list.isEmpty()) return
            if (exactLoose) hasExactLooseHit = true
            for (e in list) {
                if (e.word !in candidates) {
                    candidates[e.word] = mergeEntry(byWord[e.word], e) ?: e
                }
            }
        }

        val qCount = queryKeys.size
        val queryWithNasal = arrayOfNulls<String>(qCount)
        val queryElided = arrayOfNulls<String>(qCount)
        for (qIdx in 0 until qCount) {
            val qk = queryKeys[qIdx]
            addCore(index.looseIndex[qk], exactLoose = true)
            if (bin != null) {
                addBinary(bin.lookupRomanLooseKey(qk, BINARY_ROMAN_LIMIT), exactLoose = true)
            }
            // Also probe trailing nasal 'n' so Romanized forms omitting candrabindu/anusvara
            // (e.g. `bujhe` -> `बुझेँ`, `gare` -> `गरेँ`, `kaha` -> `कहाँ`, `tapai` -> `तपाईं`) recall cleanly.
            if (qk.length >= 3 && !qk.endsWith('n')) {
                val withNasal = qk + "n"
                queryWithNasal[qIdx] = withNasal
                addCore(index.looseIndex[withNasal], exactLoose = false)
                if (bin != null) {
                    addBinary(bin.lookupRomanLooseKey(withNasal, BINARY_TYPO_LIMIT), exactLoose = false)
                }
            }
            // Also probe intervocalic glide 'y' elision (`bayen` -> `baen`, `gayek` -> `gaek`)
            // common across Nepali past/participle spellings (`bhayena`/`vayena`, `bhayera`/`vayera`).
            val glideElided = elideIntervocalicY(qk)
            if (glideElided != null) {
                queryElided[qIdx] = glideElided
                addCore(index.looseIndex[glideElided], exactLoose = false)
                if (bin != null) {
                    addBinary(bin.lookupRomanLooseKey(glideElided, BINARY_TYPO_LIMIT), exactLoose = false)
                }
            }
            val sk = NepaliPhonetics.skeleton(qk)
            addCore(index.skeletonIndex[sk], exactLoose = false)
            if (bin != null) {
                addBinary(bin.lookupRomanSkeleton(sk, BINARY_ROMAN_LIMIT), exactLoose = false)
            }
        }

        // Romanized typo recovery when exact loose-key hits are empty on tokens >= 4 chars.
        val typoQualityByWord = if (!hasExactLooseHit && lower.length >= 4) {
            val map = HashMap<String, Double>()
            fun probeTypo(variantKey: String, typoQuality: Double) {
                index.looseIndex[variantKey]?.forEach { e ->
                    if (e.word !in candidates) {
                        candidates[e.word] = mergeEntry(e, bin?.entry(e.word)) ?: e
                    }
                    val old = map[e.word]
                    if (old == null || typoQuality > old) map[e.word] = typoQuality
                }
                if (bin != null) {
                    for (e in bin.lookupRomanLooseKey(variantKey, BINARY_TYPO_LIMIT)) {
                        if (e.word !in candidates) {
                            candidates[e.word] = mergeEntry(byWord[e.word], e) ?: e
                        }
                        val old = map[e.word]
                        if (old == null || typoQuality > old) map[e.word] = typoQuality
                    }
                }
            }

            val seenVariants = HashSet<String>()
            for (qk in queryKeys) {
                if (qk.length >= 4) {
                    val transQ = if (qk.length >= 5) TYPO_TRANSPOSITION_LONG_QUALITY else TYPO_TRANSPOSITION_SHORT_QUALITY
                    val chars = qk.toCharArray()
                    for (i in 0 until chars.size - 1) {
                        if (chars[i] == chars[i + 1]) continue
                        val tmp = chars[i]
                        chars[i] = chars[i + 1]
                        chars[i + 1] = tmp
                        val swapped = chars.concatToString()
                        chars[i + 1] = chars[i]
                        chars[i] = tmp
                        if (seenVariants.add(swapped)) probeTypo(swapped, transQ)
                    }
                }
                if (qk.length >= 6) {
                    for (i in qk.indices) {
                        val deleted = qk.removeRange(i, i + 1)
                        if (deleted.length >= 5 && seenVariants.add(deleted)) {
                            probeTypo(deleted, TYPO_DELETION_QUALITY)
                        }
                    }
                }
            }
            map
        } else {
            null
        }

        val result = ArrayList<RomanMatch>(candidates.size)
        val levPrev = IntArray(32)
        val levCur = IntArray(32)
        for (e in candidates.values) {
            val r = index.romanization[e.word] ?: NepaliPhonetics.romanize(e.word)
            val wordKeys = index.looseKeysByWord[e.word]
            var quality = 0.0
            var nasalChecked = false
            var hasNasalMark = false
            if (wordKeys != null) {
                for (kIdx in wordKeys.indices) {
                    val k = wordKeys[kIdx]
                    for (qIdx in 0 until qCount) {
                        val qk = queryKeys[qIdx]
                        val q = NepaliPhonetics.similarity(qk, k, levPrev, levCur)
                        if (q > quality) quality = q
                        val withNasal = queryWithNasal[qIdx]
                        if (withNasal != null && k == withNasal) {
                            if (!nasalChecked) {
                                hasNasalMark = e.word.contains(DevanagariScript.CANDRABINDU) ||
                                    e.word.contains(DevanagariScript.ANUSVARA)
                                nasalChecked = true
                            }
                            if (hasNasalMark && OMITTED_NASAL_QUALITY > quality) quality = OMITTED_NASAL_QUALITY
                        }
                        val elided = queryElided[qIdx]
                        if (elided != null && k == elided && GLIDE_ELIDED_QUALITY > quality) {
                            quality = GLIDE_ELIDED_QUALITY
                        }
                    }
                }
            } else {
                val k = NepaliPhonetics.looseKey(r)
                if (k.isNotEmpty()) {
                    for (qIdx in 0 until qCount) {
                        val qk = queryKeys[qIdx]
                        val q = NepaliPhonetics.similarity(qk, k, levPrev, levCur)
                        if (q > quality) quality = q
                        val withNasal = queryWithNasal[qIdx]
                        if (withNasal != null && k == withNasal) {
                            if (!nasalChecked) {
                                hasNasalMark = e.word.contains(DevanagariScript.CANDRABINDU) ||
                                    e.word.contains(DevanagariScript.ANUSVARA)
                                nasalChecked = true
                            }
                            if (hasNasalMark && OMITTED_NASAL_QUALITY > quality) quality = OMITTED_NASAL_QUALITY
                        }
                        val elided = queryElided[qIdx]
                        if (elided != null && k == elided && GLIDE_ELIDED_QUALITY > quality) {
                            quality = GLIDE_ELIDED_QUALITY
                        }
                    }
                }
            }
            val typoQ = typoQualityByWord?.get(e.word)
            if (typoQ != null && typoQ > quality) quality = typoQ
            if (listed.isNotEmpty() && e.word in listed) quality = maxOf(quality, LISTED_SPELLING_QUALITY)
            if (quality < MIN_MATCH_QUALITY) continue
            val hasTrailingSchwa = r.endsWith("a") && !r.endsWith("aa")
            val autoExact = if (lower == r) {
                true
            } else {
                val rNoSchwa = if (hasTrailingSchwa) r.substring(0, r.length - 1) else r
                lower == rNoSchwa ||
                    lower == NepaliPhonetics.singleVowelRoman(r) ||
                    (hasTrailingSchwa && lower == NepaliPhonetics.singleVowelRoman(rNoSchwa))
            }
            result.add(
                RomanMatch(
                    entry = e,
                    quality = quality,
                    explicitAlias = lower in e.aliases,
                    autoExact = autoExact,
                    romanization = r,
                    inCoreLexicon = byWord.containsKey(e.word),
                ),
            )
        }
        if (listed.isNotEmpty()) preferListed(listed, result)
        return result
    }

    /**
     * Marks the first listed word as the spelling of the input, unless the lexicon reads the input as
     * another word that is written so or is at least as common: `man` stays मन.
     */
    private fun preferListed(listed: List<String>, matches: MutableList<RomanMatch>) {
        val at = listed.firstNotNullOfOrNull { word -> matches.indexOfFirst { it.entry.word == word }.takeIf { it >= 0 } }
            ?: return
        val m = matches[at]
        val hasRival = matches.any {
            it !== m && (it.isExact || it.quality >= RIVAL_QUALITY && it.entry.frequency >= m.entry.frequency) &&
                it.entry.word !in listed && it.entry.frequency >= RIVAL_FREQUENCY
        }
        if (hasRival) return
        matches[at] = RomanMatch(
            m.entry, 1.0, m.explicitAlias, m.autoExact, m.romanization, m.inCoreLexicon, listedSpelling = true,
        )
    }

    /** Entries one of whose phonetic keys strictly extends [looseKey], ranked by rank class, weight and word. */
    internal fun romanPrefixCompletions(looseKey: String, limit: Int): List<Entry> {
        if (looseKey.isEmpty() || limit <= 0) return emptyList()
        val index = romanIndex
        val bin = binaryIndex
        val keys = index.sortedLooseKeys
        val from = lowerBound(keys, looseKey)
        val merged = LinkedHashMap<String, Entry>()
        var i = from
        while (i < keys.size && keys[i].startsWith(looseKey)) {
            if (keys[i].length > looseKey.length) {
                val e = index.sortedLooseKeyEntries[i]
                if (e.word !in merged) {
                    merged[e.word] = mergeEntry(e, bin?.entry(e.word)) ?: e
                }
            }
            i++
        }
        if (bin != null) {
            val binLimit = if (limit > Int.MAX_VALUE - 8) Int.MAX_VALUE else limit + 8
            for (e in bin.romanPrefixEntriesInternal(looseKey, binLimit, strictlyLonger = true)) {
                if (e.word !in merged) {
                    merged[e.word] = mergeEntry(byWord[e.word], e) ?: e
                }
            }
        }
        if (merged.isEmpty()) return emptyList()
        val list = merged.values.toList()
        return topEntries(list.size, limit, entryOrder) { list[it] }
    }

    private fun mergeEntry(core: Entry?, bin: Entry?): Entry? {
        if (core == null) return bin
        if (bin == null) return core
        // The starter list decides the extended bit, as before tiers. A tier code written in the
        // dictionary asset is a reviewed classification and is kept; codes are never OR-ed.
        return Entry(
            word = core.word,
            frequency = maxOf(core.frequency, bin.frequency),
            aliases = core.aliases,
            flags = LexiconTier.mergeFlags(bin.flags, core.flags, extended = core.isExtendedVocabulary),
        )
    }

    companion object {
        internal const val MIN_MATCH_QUALITY = 0.6

        /**
         * The least weight of a dictionary entry in the swipe vocabulary ([swipeEntries]): one step
         * above [MorphWeights.FLOOR], the weight of a stored word that no corpus attests.
         */
        const val SWIPE_MIN_FREQUENCY: Int = MorphWeights.FLOOR + 1

        private const val BINARY_ROMAN_LIMIT = 64
        private const val BINARY_TYPO_LIMIT = 16
        private const val TYPO_TRANSPOSITION_LONG_QUALITY = 0.78
        private const val TYPO_TRANSPOSITION_SHORT_QUALITY = 0.74
        private const val TYPO_DELETION_QUALITY = 0.74
        private const val OMITTED_NASAL_QUALITY = 0.96
        private const val GLIDE_ELIDED_QUALITY = 0.96

        /** Quality of a listed spelling that another reading outranks: offered, not leading. */
        private const val LISTED_SPELLING_QUALITY = 0.97

        /** A reading by sound this close, of a word this common, is not displaced by a listed spelling. */
        private const val RIVAL_QUALITY = 0.99
        private const val RIVAL_FREQUENCY = 120

        private fun elideIntervocalicY(key: String): String? {
            if (key.length < 4 || !key.contains('y')) return null
            val sb = StringBuilder(key.length)
            var changed = false
            for (i in key.indices) {
                val c = key[i]
                if (c == 'y' && i > 0 && i + 1 < key.length &&
                    isAsciiVowel(key[i - 1]) && key[i + 1] == 'e'
                ) {
                    changed = true
                    continue
                }
                sb.append(c)
            }
            return if (changed && sb.length >= 3) sb.toString() else null
        }

        private fun isAsciiVowel(c: Char): Boolean = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

        private val WHITESPACE = Regex("\\s+")

        /**
         * Pool order under [config]: entries that are ordinary candidates first
         * ([LexiconEligibilityConfig.rankClass]), then descending weight, then the word.
         */
        internal fun entryOrder(config: LexiconEligibilityConfig): Comparator<Entry> =
            Comparator { a, b ->
                val rankCmp = config.rankClass(a.flags).compareTo(config.rankClass(b.flags))
                if (rankCmp != 0) return@Comparator rankCmp
                val freqCmp = b.frequency.compareTo(a.frequency)
                if (freqCmp != 0) freqCmp else a.word.compareTo(b.word)
            }

        private fun prepare(
            rawEntries: List<Entry>,
            rawBigrams: List<Bigram>,
            rawTrigrams: List<Trigram>,
            eligibility: LexiconEligibilityConfig,
        ): Prepared {
            val merged = LinkedHashMap<String, Entry>()
            for (e in rawEntries) {
                val old = merged[e.word]
                merged[e.word] = if (old == null) {
                    e
                } else {
                    Entry(
                        e.word,
                        maxOf(old.frequency, e.frequency),
                        (old.aliases + e.aliases).distinct(),
                        LexiconTier.mergeFlags(
                            old.flags,
                            e.flags,
                            extended = old.isExtendedVocabulary && e.isExtendedVocabulary,
                        ),
                    )
                }
            }
            val sortedEntries = merged.values.sortedWith(entryOrder(eligibility))
            val sortedWordArray = merged.keys.toTypedArray().also { it.sort() }

            val bigrams = HashMap<String, MutableMap<String, Int>>()
            for (b in rawBigrams) {
                val m = bigrams.getOrPut(b.previous) { LinkedHashMap() }
                m[b.next] = maxOf(m[b.next] ?: 0, b.weight)
            }

            val trigrams = HashMap<String, MutableMap<String, MutableMap<String, Int>>>()
            for (t in rawTrigrams) {
                val byPrev = trigrams.getOrPut(t.prevPrev) { HashMap() }
                val m = byPrev.getOrPut(t.previous) { LinkedHashMap() }
                m[t.next] = maxOf(m[t.next] ?: 0, t.weight)
            }
            return Prepared(merged, sortedEntries, sortedWordArray, bigrams, trigrams)
        }

        private val DEFAULT: NepaliCoreLexicon by lazy {
            fromText(
                NepaliLexiconData.entryChunks.joinToString("\n"),
                NepaliLexiconData.bigramChunks.joinToString("\n"),
                NepaliLexiconData.trigramChunks.joinToString("\n"),
            )
        }

        /**
         * The shared **provisional built-in starter lexicon** (parsed once, thread-safe). Merge an
         * external dictionary into it with [AksharDictionaryLoader.mergeIntoNepaliLexicon].
         */
        fun default(): NepaliCoreLexicon = DEFAULT

        /** Builds a lexicon from text in the format described on [NepaliCoreLexicon]. */
        fun fromText(
            entriesText: String,
            bigramsText: String = "",
            trigramsText: String = "",
        ): NepaliCoreLexicon {
            val entries = ArrayList<Entry>()
            for (line in entriesText.lineSequence()) {
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) continue
                val parts = t.split(WHITESPACE)
                val word = canonicalWord(parts[0])
                if (word.isEmpty()) continue
                val freq = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 1000) ?: 1
                val aliases = if (parts.size > 2) parts.subList(2, parts.size).map { it.lowercase() } else emptyList()
                entries.add(Entry(word, freq, aliases))
            }
            val bigrams = ArrayList<Bigram>()
            for (line in bigramsText.lineSequence()) {
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) continue
                val parts = t.split(WHITESPACE)
                if (parts.size < 2) continue
                val weight = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 100) ?: 50
                bigrams.add(Bigram(canonicalWord(parts[0]), canonicalWord(parts[1]), weight))
            }
            val trigrams = ArrayList<Trigram>()
            for (line in trigramsText.lineSequence()) {
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) continue
                val parts = t.split(WHITESPACE)
                if (parts.size < 3) continue
                val weight = parts.getOrNull(3)?.toIntOrNull()?.coerceIn(1, 100) ?: 50
                trigrams.add(Trigram(canonicalWord(parts[0]), canonicalWord(parts[1]), canonicalWord(parts[2]), weight))
            }
            return NepaliCoreLexicon(entries, bigrams, trigrams)
        }

        internal fun canonicalWord(raw: String): String =
            DevanagariUnicodeComposer.normalizeDevanagari(raw.replace('~', DevanagariScript.ZWJ))

        /**
         * Selects the [limit] best of [count] entries (by [order]) without sorting the whole
         * range when [limit] is small.
         */
        private inline fun topEntries(
            count: Int,
            limit: Int,
            order: Comparator<Entry>,
            at: (Int) -> Entry,
        ): List<Entry> {
            if (limit >= count || limit > TOP_K_SELECTION_MAX) {
                val all = ArrayList<Entry>(count)
                for (i in 0 until count) all.add(at(i))
                all.sortWith(order)
                return if (limit < all.size) all.subList(0, limit).toList() else all
            }
            val best = ArrayList<Entry>(limit + 1)
            for (i in 0 until count) {
                val e = at(i)
                if (best.size == limit && order.compare(e, best[limit - 1]) >= 0) continue
                var pos = best.size
                while (pos > 0 && order.compare(e, best[pos - 1]) < 0) pos--
                best.add(pos, e)
                if (best.size > limit) best.removeAt(best.size - 1)
            }
            return best
        }

        private const val TOP_K_SELECTION_MAX = 64
    }
}

/** First index in sorted [array] whose element is `>=` [key]. */
internal fun lowerBound(array: Array<String>, key: String): Int {
    var lo = 0
    var hi = array.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (array[mid] < key) lo = mid + 1 else hi = mid
    }
    return lo
}

internal fun frequencyNorm(frequency: Int): Double = ln(1.0 + frequency.coerceAtLeast(0)) / ln(1001.0)

internal fun softmax(scores: List<Double>): List<Double> {
    val n = scores.size
    if (n == 0) return emptyList()
    var max = scores[0]
    for (i in 1 until n) {
        val v = scores[i]
        if (v > max) max = v
    }
    val exps = DoubleArray(n)
    var sum = 0.0
    for (i in 0 until n) {
        val e = exp(scores[i] - max)
        exps[i] = e
        sum += e
    }
    val out = ArrayList<Double>(n)
    for (i in 0 until n) out.add(exps[i] / sum)
    return out
}

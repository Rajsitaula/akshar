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

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.exp
import kotlin.math.ln

/**
 * The user's personal language data, layered on top of the shared lexicons:
 * - **personal words** ([addWord] for explicit entries, [recordConfirmedWord] / [addLearnedWord]
 *   for auto-learned entries) - boosted in suggestions and never auto-corrected away;
 * - **text-expansion shortcuts** ([addShortcut]) - e.g. `नम` -> `नमस्ते, आरामै हुनुहुन्छ?`;
 * - **Romanized preferences** ([recordRomanizedPreference]) - confirmed input-to-target picks
 *   (including verbatim English escape hatches);
 * - **blocked words** ([blockWord]) - never suggested through any path;
 * - **correction rejections** ([recordRejection]) - once the user undoes an auto-correction it is
 *   no longer auto-applied for that input. Nothing is learned in private (incognito) sessions.
 *
 * Thread safety without platform locks: all state lives in an immutable [Snapshot] published
 * through an atomic reference, tagged with a monotonic [Snapshot.version]. Readers always see a
 * consistent snapshot; writers use a copy-on-write compare-and-set loop, so concurrent updates are
 * never lost. The class is pure Kotlin and works identically on Android and iOS.
 *
 * Lookups are keyed by [PersonalizationNormalizer.lookupKey], while display strings keep the form
 * the user saved or committed via [PersonalizationNormalizer.normalizeDisplay].
 */
@OptIn(ExperimentalAtomicApi::class)
class UserLexiconOverlay(initial: Snapshot = Snapshot.EMPTY) {

    /**
     * A personal word. [localeTag] is a BCP-47 tag such as `ne` or `en`.
     * Explicit words ([isExplicit] = `true`) come from manual dictionary edits or imports and are
     * never decayed or evicted; auto-learned words ([isExplicit] = `false`) are bounded, decayed,
     * and evicted by recency-weighted frequency.
     */
    data class PersonalWord(
        val word: String,
        val frequency: Int = DEFAULT_PERSONAL_FREQUENCY,
        val localeTag: String = "ne",
        val isExplicit: Boolean = true,
        val confirmCount: Int = 1,
        val lastUsedEpochDay: Long = 0L,
    )

    /** A text-expansion shortcut. */
    data class Shortcut(val shortcut: String, val expansion: String)

    /** A rejected auto-correction: the user typed [rawTyped] and undid [rejectedText] [count] times. */
    data class Rejection(val rawTyped: String, val rejectedText: String, val count: Int)

    /** A locally learned word transition: [nextWord] followed [previousWord] [count] times. */
    data class UserBigram(val previousWord: String, val nextWord: String, val count: Int)

    /** A locally learned word usage entry for bounded recency and frequency preference. */
    data class UserWordUsage(val word: String, val count: Int, val lastUsedSeq: Long)

    /**
     * A user's Romanized input-to-target preference. Becomes active once [acceptCount] is at least
     * [ROMAN_PREF_MIN_ACCEPTS] (2) and [netAccepts] is at least 1.
     */
    data class RomanizedPreference(
        val romanKey: String,
        val targetWord: String,
        val isVerbatim: Boolean = false,
        val acceptCount: Int = 1,
        val rejectCount: Int = 0,
        val lastUsedEpochDay: Long = 0L,
    ) {
        /** Net confirmations (`acceptCount - rejectCount`). */
        val netAccepts: Int get() = acceptCount - rejectCount

        /** `true` when this preference is confirmed and active. */
        val isActive: Boolean get() = acceptCount >= ROMAN_PREF_MIN_ACCEPTS && netAccepts >= 1
    }

    /**
     * The word the user keeps choosing for one Romanized input ([romanizedChoice]).
     *
     * @property evidence net explicit picks of [targetWord], counted up to [CHOICE_EVIDENCE_CAP].
     * @property lead [evidence] less the evidence of the next most picked target of the input.
     * @property strength `1.0` for a confirmed choice, a third or two thirds for a growing one.
     */
    data class RomanizedChoice(
        val targetWord: String,
        val isVerbatim: Boolean,
        val evidence: Int,
        val lead: Int,
        val strength: Double,
    ) {
        /** `true` when this choice leads the row and is what Space commits. */
        val isConfirmed: Boolean get() = strength >= 1.0
    }

    /** Volatile RAM-only staging entry for an unknown word awaiting promotion to learned vocabulary. */
    data class StagedWord(
        val word: String,
        val localeTag: String,
        val commitCount: Int,
        val explicitTapCount: Int,
        val lastUsedEpochDay: Long,
    )

    internal class SortedRomanIndex(
        val keys: Array<String>,
        val words: Array<PersonalWord>,
    )

    /**
     * Immutable state of an overlay. All maps are keyed by [lookupKey].
     *
     * [version] increases on every mutation. [vocabularyVersion] increases only when the set of
     * personal words or shortcuts changes, so word-list caches (such as swipe typing vocabularies)
     * are not rebuilt after every committed word, usage update, preference or rejection.
     */
    class Snapshot internal constructor(
        internal val words: Map<String, PersonalWord>,
        internal val shortcuts: Map<String, Shortcut>,
        internal val blocked: Map<String, String>,
        internal val rejections: Map<String, Rejection>,
        internal val bigrams: Map<String, UserBigram> = emptyMap(),
        internal val wordUsages: Map<String, UserWordUsage> = emptyMap(),
        internal val usageSeq: Long = 0L,
        internal val romanPreferences: Map<String, List<RomanizedPreference>> = emptyMap(),
        internal val staging: Map<String, StagedWord> = emptyMap(),
        val version: Long = 0L,
        val vocabularyVersion: Long = 0L,
    ) {
        val personalWords: List<PersonalWord> get() = words.values.toList()
        val explicitWords: List<PersonalWord> get() = words.values.filter { it.isExplicit }
        val learnedWords: List<PersonalWord> get() = words.values.filter { !it.isExplicit }
        val shortcutList: List<Shortcut> get() = shortcuts.values.toList()
        val blockedWords: Set<String> get() = blocked.values.toSet()
        val rejectionList: List<Rejection> get() = rejections.values.toList()
        val userBigramList: List<UserBigram> get() = bigrams.values.toList()
        val userWordUsageList: List<UserWordUsage> get() = wordUsages.values.toList()
        val romanPreferenceList: List<RomanizedPreference> get() = romanPreferences.values.flatten()
        val stagedWordList: List<StagedWord> get() = staging.values.toList()

        val isEmpty: Boolean
            get() = words.isEmpty() && shortcuts.isEmpty() && blocked.isEmpty() &&
                rejections.isEmpty() && bigrams.isEmpty() && wordUsages.isEmpty() &&
                romanPreferences.isEmpty() && staging.isEmpty()

        /**
         * `true` when any engine-visible personal data is present. Unpromoted RAM staging entries
         * alone return `false` so empty or staging-only overlays follow the exact static path.
         */
        internal val hasActiveOverlayData: Boolean
            get() = words.isNotEmpty() || shortcuts.isNotEmpty() || blocked.isNotEmpty() ||
                rejections.isNotEmpty() || bigrams.isNotEmpty() || wordUsages.isNotEmpty() ||
                romanPreferences.isNotEmpty()

        /**
         * `true` when [other] holds the very same words, Romanized choices, undone corrections and
         * removed suggestions as this snapshot, so that only use counts, word pairs or staging can
         * differ. Compares references, which costs nothing: a mutation that leaves these alone
         * keeps their tables. A `false` may be a false alarm; a `true` never is.
         */
        fun hasSameChoicesAs(other: Snapshot): Boolean =
            words === other.words && romanPreferences === other.romanPreferences &&
                rejections === other.rejections && blocked === other.blocked

        /** Personal words sorted by lookup key, for prefix queries (built once per snapshot). */
        internal val sortedWordKeys: Array<String> by lazy { words.keys.toTypedArray().also { it.sort() } }

        /** Loose phonetic keys of non-blocked personal Devanagari words, for Romanized matching. */
        internal val romanKeys: List<Pair<PersonalWord, String>> by lazy {
            words.values.filter {
                DevanagariUnicodeComposer.containsDevanagari(it.word) && !blocked.containsKey(lookupKey(it.word))
            }.map {
                it to NepaliPhonetics.looseKey(NepaliPhonetics.romanize(it.word))
            }.filter { it.second.isNotEmpty() }
        }

        /** Sorted Romanized loose-key index of personal Devanagari words, built lazily per snapshot. */
        internal val sortedRomanIndex: SortedRomanIndex by lazy {
            val pairs = romanKeys
            if (pairs.isEmpty()) {
                SortedRomanIndex(emptyArray(), emptyArray())
            } else {
                val sorted = pairs.sortedWith(
                    Comparator { a, b ->
                        val kCmp = a.second.compareTo(b.second)
                        if (kCmp != 0) return@Comparator kCmp
                        if (a.first.isExplicit != b.first.isExplicit) {
                            return@Comparator if (a.first.isExplicit) -1 else 1
                        }
                        val fCmp = b.first.frequency.compareTo(a.first.frequency)
                        if (fCmp != 0) fCmp else a.first.word.compareTo(b.first.word)
                    },
                )
                SortedRomanIndex(
                    keys = Array(sorted.size) { sorted[it].second },
                    words = Array(sorted.size) { sorted[it].first },
                )
            }
        }

        /** Learned user bigrams grouped by normalized previous-word key, built lazily per snapshot. */
        internal val bigramsByPrevious: Map<String, List<UserBigram>> by lazy {
            if (bigrams.isEmpty()) {
                emptyMap()
            } else {
                val grouped = HashMap<String, MutableList<UserBigram>>()
                for (b in bigrams.values) {
                    grouped.getOrPut(lookupKey(b.previousWord)) { ArrayList() }.add(b)
                }
                grouped
            }
        }

        /**
         * Learned user bigrams indexed by `(prevKey -> (nextKey -> UserBigram))`, built lazily per
         * immutable snapshot so [userBigramWeight] avoids composite key allocations and skips
         * normalizing `nextWord` whenever `prevKey` has no learned bigrams.
         */
        internal val bigramsByPrevAndNext: Map<String, Map<String, UserBigram>> by lazy {
            if (bigrams.isEmpty()) {
                emptyMap()
            } else {
                val grouped = HashMap<String, HashMap<String, UserBigram>>()
                for (b in bigrams.values) {
                    grouped.getOrPut(lookupKey(b.previousWord)) { HashMap() }[lookupKey(b.nextWord)] = b
                }
                grouped
            }
        }

        /**
         * Learned rejections indexed by `(rawKey -> (rejectedKey -> Rejection))`, built lazily per
         * immutable snapshot so [rejectionCount] avoids composite key allocations and skips
         * normalizing `rejectedText` whenever `rawTyped` has no recorded rejections.
         */
        internal val rejectionsByRaw: Map<String, Map<String, Rejection>> by lazy {
            if (rejections.isEmpty()) {
                emptyMap()
            } else {
                val grouped = HashMap<String, HashMap<String, Rejection>>()
                for (r in rejections.values) {
                    grouped.getOrPut(lookupKey(r.rawTyped)) { HashMap() }[lookupKey(r.rejectedText)] = r
                }
                grouped
            }
        }

        internal fun copy(
            words: Map<String, PersonalWord> = this.words,
            shortcuts: Map<String, Shortcut> = this.shortcuts,
            blocked: Map<String, String> = this.blocked,
            rejections: Map<String, Rejection> = this.rejections,
            bigrams: Map<String, UserBigram> = this.bigrams,
            wordUsages: Map<String, UserWordUsage> = this.wordUsages,
            usageSeq: Long = this.usageSeq,
            romanPreferences: Map<String, List<RomanizedPreference>> = this.romanPreferences,
            staging: Map<String, StagedWord> = this.staging,
            version: Long = this.version + 1L,
            vocabularyVersion: Long = if (sameKeys(words, this.words) && sameKeys(shortcuts, this.shortcuts)) {
                this.vocabularyVersion
            } else {
                this.vocabularyVersion + 1L
            },
        ) = Snapshot(
            words = words,
            shortcuts = shortcuts,
            blocked = blocked,
            rejections = rejections,
            bigrams = bigrams,
            wordUsages = wordUsages,
            usageSeq = usageSeq,
            romanPreferences = romanPreferences,
            staging = staging,
            version = version,
            vocabularyVersion = vocabularyVersion,
        )

        companion object {
            private fun sameKeys(a: Map<String, *>, b: Map<String, *>): Boolean =
                a === b || (a.size == b.size && a.keys == b.keys)

            val EMPTY: Snapshot = Snapshot(
                words = emptyMap(),
                shortcuts = emptyMap(),
                blocked = emptyMap(),
                rejections = emptyMap(),
                bigrams = emptyMap(),
                wordUsages = emptyMap(),
                usageSeq = 0L,
                romanPreferences = emptyMap(),
                staging = emptyMap(),
                version = 0L,
            )
        }
    }

    private val state = AtomicReference(initial)

    /** The current immutable state. */
    val snapshot: Snapshot get() = state.load()

    private inline fun update(transform: (Snapshot) -> Snapshot) {
        while (true) {
            val current = state.load()
            val next = transform(current)
            if (next === current || state.compareAndSet(current, next)) return
        }
    }

    // ---------------------------------------------------------------- personal words

    /**
     * Adds (or updates) an explicit personal word. Blank words are ignored.
     * Adding an explicit word unblocks it and clears any pending staging entry for it.
     */
    fun addWord(word: String, frequency: Int = DEFAULT_PERSONAL_FREQUENCY, localeTag: String = defaultLocaleFor(word)) {
        val display = canonical(word)
        if (display.isEmpty()) return
        val key = lookupKey(display)
        if (key.isEmpty()) return
        update { s ->
            s.copy(
                words = s.words + (
                    key to PersonalWord(
                        word = display,
                        frequency = frequency.coerceIn(1, 1000),
                        localeTag = localeTag,
                        isExplicit = true,
                        confirmCount = 1,
                        lastUsedEpochDay = 0L,
                    )
                ),
                blocked = s.blocked - key,
                staging = s.staging - key,
            )
        }
    }

    /**
     * Adds or updates an auto-learned personal word (`isExplicit = false`).
     *
     * Strictly a no-op when [isPrivateSession] is `true`, [word] fails
     * [SensitiveTokenFilter.isLearnable], [word] is blocked, or an explicit personal word already
     * exists for the same normalized key. Enforces per-language learned caps via recency-weighted
     * eviction.
     *
     * @return `true` when the learned word was stored or updated.
     */
    fun addLearnedWord(
        word: String,
        frequency: Int = DEFAULT_LEARNED_FREQUENCY,
        localeTag: String = defaultLocaleFor(word),
        confirmCount: Int = LEARNED_COMMIT_THRESHOLD,
        lastUsedEpochDay: Long = 0L,
        isPrivateSession: Boolean = false,
    ): Boolean {
        if (isPrivateSession) return false
        val display = canonical(word)
        if (display.isEmpty() || !SensitiveTokenFilter.isLearnable(display)) return false
        val key = lookupKey(display)
        if (key.isEmpty()) return false
        val safeDay = lastUsedEpochDay.coerceAtLeast(0L)
        val bucket = normalizeLangBucket(localeTag, display)
        var stored = false
        update { s ->
            stored = false
            if (key in s.blocked) return@update s
            val existing = s.words[key]
            if (existing != null && existing.isExplicit) return@update s
            val entry = PersonalWord(
                word = display,
                frequency = frequency.coerceIn(1, 1000),
                localeTag = bucket,
                isExplicit = false,
                confirmCount = confirmCount.coerceIn(1, MAX_CONFIRM_COUNT),
                lastUsedEpochDay = maxOf(existing?.lastUsedEpochDay ?: 0L, safeDay),
            )
            val merged = LinkedHashMap(s.words)
            merged[key] = entry
            val bounded = enforceLearnedWordCaps(
                words = merged,
                nowEpochDay = safeDay,
                maxLearnedNepali = MAX_LEARNED_NEPALI_WORDS,
                maxLearnedEnglish = MAX_LEARNED_ENGLISH_WORDS,
                protectedKey = key,
            )
            stored = true
            s.copy(
                words = bounded,
                staging = s.staging - key,
            )
        }
        return stored
    }

    fun removeWord(word: String) {
        val key = lookupKey(word)
        if (key.isEmpty()) return
        update { s ->
            if (key !in s.words) return@update s
            // Deleting a word in the dictionary also forgets the choices that pointed at it.
            val keptChoices = removeBlockedFromPreferences(s.romanPreferences, setOf(key))
            s.copy(words = s.words - key, romanPreferences = keptChoices)
        }
    }

    /** `true` when the user has taught the keyboard at least one word. */
    val hasPersonalWords: Boolean get() = snapshot.words.isNotEmpty()

    fun personalWord(word: String): PersonalWord? {
        val s = snapshot
        if (s.words.isEmpty()) return null
        val key = lookupKey(word)
        if (key.isEmpty()) return null
        return s.words[key]
    }

    fun isPersonalWord(word: String): Boolean {
        val s = snapshot
        if (s.words.isEmpty()) return false
        val key = lookupKey(word)
        return key.isNotEmpty() && s.words.containsKey(key)
    }

    /** Personal words whose lookup key starts with [prefix], most frequent first. */
    fun personalWordsWithPrefix(
        prefix: String,
        localeTag: String? = null,
        limit: Int = Int.MAX_VALUE,
    ): List<PersonalWord> {
        if (limit <= 0) return emptyList()
        val s = snapshot
        if (s.words.isEmpty()) return emptyList()
        val key = lookupKey(prefix)
        if (key.isEmpty()) return emptyList()
        val keys = s.sortedWordKeys
        val result = ArrayList<PersonalWord>()
        var i = lowerBound(keys, key)
        while (i < keys.size && keys[i].startsWith(key)) {
            val w = s.words.getValue(keys[i])
            if ((s.blocked.isEmpty() || !s.blocked.containsKey(keys[i])) &&
                (localeTag == null || w.localeTag == localeTag)
            ) {
                result.add(w)
            }
            i++
        }
        result.sortWith(
            Comparator { a, b ->
                val fCmp = b.frequency.compareTo(a.frequency)
                if (fCmp != 0) fCmp else a.word.compareTo(b.word)
            },
        )
        return if (result.size > limit) result.subList(0, limit).toList() else result
    }

    /**
     * Personal Devanagari words whose Romanized loose key strictly extends the loose key of
     * [token], explicit and most frequent first. Uses binary search over the snapshot's lazily
     * built sorted Romanized index. Requires at least [MIN_ROMAN_PREFIX_LENGTH] (3) letters.
     */
    fun personalWordsWithRomanPrefix(token: String, limit: Int = Int.MAX_VALUE): List<PersonalWord> {
        if (limit <= 0) return emptyList()
        val s = snapshot
        if (s.words.isEmpty()) return emptyList()
        val trimmed = token.trim().lowercase()
        if (trimmed.length < MIN_ROMAN_PREFIX_LENGTH) return emptyList()
        val queryKeys = NepaliPhonetics.looseKeys(trimmed)
        if (queryKeys.isEmpty()) return emptyList()
        val index = s.sortedRomanIndex
        val keys = index.keys
        if (keys.isEmpty()) return emptyList()

        val matched = LinkedHashMap<String, PersonalWord>()
        for (qk in queryKeys) {
            if (qk.length < MIN_ROMAN_PREFIX_LENGTH) continue
            var i = lowerBound(keys, qk)
            while (i < keys.size && keys[i].startsWith(qk)) {
                if (keys[i].length > qk.length) {
                    val w = index.words[i]
                    val wk = lookupKey(w.word)
                    if (!s.blocked.containsKey(wk) && wk !in matched) {
                        matched[wk] = w
                    }
                }
                i++
            }
        }
        if (matched.isEmpty()) return emptyList()
        val result = matched.values.sortedWith(
            Comparator { a, b ->
                if (a.isExplicit != b.isExplicit) return@Comparator if (a.isExplicit) -1 else 1
                val fCmp = b.frequency.compareTo(a.frequency)
                if (fCmp != 0) fCmp else a.word.compareTo(b.word)
            },
        )
        return if (result.size > limit) result.subList(0, limit).toList() else result
    }

    /**
     * Whole-word phonetic match of personal Devanagari words against Latin [token].
     *
     * Explicit personal words require similarity `>=` [EXPLICIT_ROMAN_MATCH_MIN_QUALITY] (`0.60`);
     * auto-learned personal words require `>=` [LEARNED_ROMAN_MATCH_MIN_QUALITY] (`0.78`).
     * Strict prefixes of longer personal words (except omitted trailing nasal on `ँ`/`ं`) are
     * excluded here and surfaced as non-auto-commit completions via [personalWordsWithRomanPrefix].
     */
    internal fun personalWordsMatchingRoman(token: String): List<Pair<PersonalWord, Double>> {
        val s = snapshot
        if (s.words.isEmpty()) return emptyList()
        val queryKeys = NepaliPhonetics.looseKeys(token.lowercase())
        if (queryKeys.isEmpty()) return emptyList()
        val result = ArrayList<Pair<PersonalWord, Double>>()
        for ((w, k) in s.romanKeys) {
            val minQ = if (w.isExplicit) EXPLICIT_ROMAN_MATCH_MIN_QUALITY else LEARNED_ROMAN_MATCH_MIN_QUALITY
            var q = 0.0
            for (qk in queryKeys) {
                // Keep strict prefixes for prefix-completion path so Space auto-commit never shifts.
                if (k.length > qk.length && k.startsWith(qk)) {
                    val omittedFinalNasal = k.length == qk.length + 1 && k[qk.length] == 'n' &&
                        (w.word.contains(DevanagariScript.CANDRABINDU) || w.word.contains(DevanagariScript.ANUSVARA))
                    if (!omittedFinalNasal) continue
                }
                val minLen = minOf(qk.length, k.length)
                val maxLen = maxOf(qk.length, k.length)
                if (maxLen > 0 && minLen.toDouble() / maxLen < minQ) continue
                val sim = NepaliPhonetics.similarity(qk, k)
                if (sim > q) q = sim
            }
            if (q >= minQ) result.add(w to q)
        }
        return result
    }

    // ---------------------------------------------------------------- learned-word staging

    /**
     * Records a confirmed word commit for bounded usage tracking and RAM-only unknown-word staging.
     *
     * - Strictly a no-op when [isPrivateSession] is `true`, or when [word] is blank or blocked.
     * - Words already known to the static lexicon ([knownInStaticLexicon] = `true`) only update
     *   usage history and never become learned personal entries.
     * - Explicit personal words only update usage history.
     * - Already-learned words increment their confirm count, refresh [epochDay], gently raise
     *   their learned frequency, and update usage history.
     * - Unknown words that pass [SensitiveTokenFilter.isLearnable] are held in RAM-only FIFO
     *   staging (cap [MAX_STAGING_WORDS] = 256, never exported) and promoted to learned vocabulary
     *   after [LEARNED_COMMIT_THRESHOLD] (3) confirmed commits or
     *   [LEARNED_EXPLICIT_TAP_THRESHOLD] (2) explicit candidate taps.
     *
     * @return `true` if this call promoted a previously unknown word into learned vocabulary.
     */
    fun recordConfirmedWord(
        word: String,
        isExplicitTap: Boolean,
        knownInStaticLexicon: Boolean,
        epochDay: Long,
        isPrivateSession: Boolean,
        localeTag: String = defaultLocaleFor(word),
    ): Boolean {
        if (isPrivateSession) return false
        val display = canonical(word)
        if (display.isEmpty()) return false
        val key = lookupKey(display)
        if (key.isEmpty()) return false
        val safeDay = epochDay.coerceAtLeast(0L)
        val bucket = normalizeLangBucket(localeTag, display)
        var promoted = false
        update { s ->
            promoted = false
            if (key in s.blocked) return@update s
            val existing = s.words[key]

            // Known static-lexicon words or explicit manual words: usage boost only.
            if (knownInStaticLexicon || (existing != null && existing.isExplicit)) {
                val (updatedUsages, nextSeq) = appendWordUsage(s.wordUsages, s.usageSeq, key, display)
                return@update s.copy(wordUsages = updatedUsages, usageSeq = nextSeq)
            }

            // Already-learned personal word: reinforce confirm count, recency, frequency, and usage.
            if (existing != null) {
                val updatedEntry = existing.copy(
                    frequency = (existing.frequency + LEARNED_FREQUENCY_STEP).coerceAtMost(MAX_LEARNED_FREQUENCY),
                    confirmCount = (existing.confirmCount + 1).coerceAtMost(MAX_CONFIRM_COUNT),
                    lastUsedEpochDay = maxOf(existing.lastUsedEpochDay, safeDay),
                )
                val (updatedUsages, nextSeq) = appendWordUsage(s.wordUsages, s.usageSeq, key, existing.word)
                return@update s.copy(
                    words = s.words + (key to updatedEntry),
                    wordUsages = updatedUsages,
                    usageSeq = nextSeq,
                )
            }

            // Unknown word: must pass SensitiveTokenFilter before entering RAM staging or learned words.
            if (!SensitiveTokenFilter.isLearnable(display)) return@update s

            val prevStage = s.staging[key]
            val newCommits = (prevStage?.commitCount ?: 0) + 1
            val newTaps = (prevStage?.explicitTapCount ?: 0) + (if (isExplicitTap) 1 else 0)
            val shouldPromote = newCommits >= LEARNED_COMMIT_THRESHOLD ||
                newTaps >= LEARNED_EXPLICIT_TAP_THRESHOLD

            if (shouldPromote) {
                val learnedEntry = PersonalWord(
                    word = display,
                    frequency = DEFAULT_LEARNED_FREQUENCY,
                    localeTag = bucket,
                    isExplicit = false,
                    confirmCount = newCommits.coerceIn(1, MAX_CONFIRM_COUNT),
                    lastUsedEpochDay = safeDay,
                )
                val mergedWords = LinkedHashMap(s.words)
                mergedWords[key] = learnedEntry
                val boundedWords = enforceLearnedWordCaps(
                    words = mergedWords,
                    nowEpochDay = safeDay,
                    maxLearnedNepali = MAX_LEARNED_NEPALI_WORDS,
                    maxLearnedEnglish = MAX_LEARNED_ENGLISH_WORDS,
                    protectedKey = key,
                )
                val (updatedUsages, nextSeq) = appendWordUsage(s.wordUsages, s.usageSeq, key, display)
                promoted = true
                s.copy(
                    words = boundedWords,
                    staging = s.staging - key,
                    wordUsages = updatedUsages,
                    usageSeq = nextSeq,
                )
            } else {
                val updatedStaging = LinkedHashMap<String, StagedWord>(minOf(s.staging.size + 1, MAX_STAGING_WORDS + 1))
                updatedStaging.putAll(s.staging)
                updatedStaging[key] = StagedWord(
                    word = display,
                    localeTag = bucket,
                    commitCount = newCommits,
                    explicitTapCount = newTaps,
                    lastUsedEpochDay = maxOf(prevStage?.lastUsedEpochDay ?: 0L, safeDay),
                )
                while (updatedStaging.size > MAX_STAGING_WORDS) {
                    val oldestKey = updatedStaging.keys.first()
                    updatedStaging.remove(oldestKey)
                }
                s.copy(staging = updatedStaging)
            }
        }
        return promoted
    }

    /**
     * Rolls back one confirmation for [word] when the user immediately reverts a commit.
     *
     * Decrements RAM staging counts (removing the staged entry at 0), demotes a newly promoted
     * auto-learned word back to staging if its confirm count falls below the promotion threshold,
     * and decrements bounded usage history. Never modifies explicit personal words, and is
     * strictly a no-op when [isPrivateSession] is `true`.
     *
     * @return `true` if any state was rolled back.
     */
    fun rollbackWordConfirmation(
        word: String,
        wasExplicitTap: Boolean = false,
        isPrivateSession: Boolean = false,
    ): Boolean {
        if (isPrivateSession) return false
        val key = lookupKey(word)
        if (key.isEmpty()) return false
        var rolledBack = false
        update { s ->
            rolledBack = false
            var nextWords = s.words
            var nextStaging = s.staging
            var nextUsages = s.wordUsages

            val staged = s.staging[key]
            if (staged != null) {
                val newCommits = staged.commitCount - 1
                val newTaps = (staged.explicitTapCount - (if (wasExplicitTap) 1 else 0)).coerceAtLeast(0)
                nextStaging = if (newCommits <= 0) {
                    s.staging - key
                } else {
                    val updated = LinkedHashMap(s.staging)
                    updated[key] = staged.copy(commitCount = newCommits, explicitTapCount = newTaps)
                    updated
                }
                rolledBack = true
            } else {
                val learned = s.words[key]
                if (learned != null && !learned.isExplicit) {
                    val newConfirms = learned.confirmCount - 1
                    val threshold = if (wasExplicitTap) LEARNED_EXPLICIT_TAP_THRESHOLD else LEARNED_COMMIT_THRESHOLD
                    if (newConfirms <= 0) {
                        nextWords = s.words - key
                    } else if (newConfirms < threshold) {
                        nextWords = s.words - key
                        val updatedStaging = LinkedHashMap(s.staging)
                        val stagedTaps = if (wasExplicitTap) {
                            newConfirms.coerceAtMost(LEARNED_EXPLICIT_TAP_THRESHOLD - 1)
                        } else {
                            0
                        }
                        updatedStaging[key] = StagedWord(
                            word = learned.word,
                            localeTag = normalizeLangBucket(learned.localeTag, learned.word),
                            commitCount = newConfirms,
                            explicitTapCount = stagedTaps,
                            lastUsedEpochDay = learned.lastUsedEpochDay,
                        )
                        while (updatedStaging.size > MAX_STAGING_WORDS) {
                            val oldestKey = updatedStaging.keys.first()
                            updatedStaging.remove(oldestKey)
                        }
                        nextStaging = updatedStaging
                    } else {
                        val reducedFreq = (learned.frequency - LEARNED_FREQUENCY_STEP).coerceAtLeast(DEFAULT_LEARNED_FREQUENCY)
                        nextWords = s.words + (key to learned.copy(confirmCount = newConfirms, frequency = reducedFreq))
                    }
                    rolledBack = true
                }
            }

            val usage = s.wordUsages[key]
            if (usage != null) {
                val newCount = usage.count - 1
                nextUsages = if (newCount <= 0) {
                    s.wordUsages - key
                } else {
                    val updated = LinkedHashMap(s.wordUsages)
                    updated[key] = usage.copy(count = newCount)
                    updated
                }
                rolledBack = true
            }

            if (!rolledBack) {
                s
            } else {
                s.copy(
                    words = nextWords,
                    staging = nextStaging,
                    wordUsages = nextUsages,
                )
            }
        }
        return rolledBack
    }

    // ---------------------------------------------------------------- Romanized preferences

    /**
     * Records an explicit user pick of [targetWord] for Romanized input [romanInput].
     *
     * Strictly a no-op when [isPrivateSession] is `true`, inputs are blank, [targetWord] is
     * blocked, [romanInput] contains Devanagari, or either side fails
     * [SensitiveTokenFilter.isLearnable] (codes, numbers, emails, URLs and similar tokens are never
     * kept). Stores up to [MAX_ROMAN_PREFS_PER_INPUT] (4) targets per input and up to
     * [MAX_ROMAN_PREFERENCES] (1,500) total entries with recency-weighted eviction.
     */
    fun recordRomanizedPreference(
        romanInput: String,
        targetWord: String,
        isVerbatim: Boolean = false,
        epochDay: Long = 0L,
        isPrivateSession: Boolean = false,
    ): Boolean {
        if (isPrivateSession) return false
        // One preference for every capitalisation of the typed letters: the check and the key both
        // see the case-folded input, so `Hamro`, `haMro` and `HAMRO` teach what `hamro` teaches.
        val foldedInput = PersonalizationNormalizer.romanInputKey(romanInput)
        if (DevanagariUnicodeComposer.containsDevanagari(foldedInput) ||
            !isChoiceInput(foldedInput) ||
            !isChoiceTarget(targetWord)
        ) {
            return false
        }
        val rawKey = lookupKey(foldedInput)
        val displayTarget = canonical(targetWord)
        val targetKey = lookupKey(displayTarget)
        if (rawKey.isEmpty() || displayTarget.isEmpty() || targetKey.isEmpty()) return false
        val safeDay = epochDay.coerceAtLeast(0L)
        var recorded = false
        update { s ->
            recorded = false
            if (targetKey in s.blocked) return@update s
            val existingList = s.romanPreferences[rawKey].orEmpty()
            val updatedList = ArrayList<RomanizedPreference>(existingList.size + 1)
            var found = false
            val pickedBefore = existingList.firstOrNull { lookupKey(it.targetWord) == targetKey }
            // A repeated pick (the second in a row or later) counts against the other targets of the
            // same input, so a changed mind reverses an earlier choice in a few picks however often
            // that one was picked. A first, possibly accidental pick takes nothing from the others.
            val competes = pickedBefore != null && pickedBefore.netAccepts >= 1
            for (pref in existingList) {
                if (lookupKey(pref.targetWord) == targetKey) {
                    updatedList.add(
                        pref.copy(
                            targetWord = displayTarget,
                            isVerbatim = isVerbatim,
                            acceptCount = (pref.acceptCount + 1).coerceAtMost(MAX_ROMAN_PREF_COUNT),
                            lastUsedEpochDay = maxOf(pref.lastUsedEpochDay, safeDay),
                        ),
                    )
                    found = true
                } else if (competes && pref.netAccepts >= 1) {
                    val remaining = choiceEvidence(pref) - 1
                    if (remaining >= 1) updatedList.add(pref.copy(acceptCount = remaining, rejectCount = 0))
                } else {
                    updatedList.add(pref)
                }
            }
            if (!found) {
                updatedList.add(
                    RomanizedPreference(
                        romanKey = rawKey,
                        targetWord = displayTarget,
                        isVerbatim = isVerbatim,
                        acceptCount = 1,
                        rejectCount = 0,
                        lastUsedEpochDay = safeDay,
                    ),
                )
            }
            // Enforce per-input cap (max 4 targets), protecting the just-recorded target.
            while (updatedList.size > MAX_ROMAN_PREFS_PER_INPUT) {
                val victimIdx = lowestScoringPrefIndex(updatedList, safeDay, protectedTargetKey = targetKey)
                if (victimIdx < 0) break
                updatedList.removeAt(victimIdx)
            }
            val nextMap = LinkedHashMap(s.romanPreferences)
            nextMap[rawKey] = updatedList
            val bounded = enforceRomanPrefCap(
                prefs = nextMap,
                nowEpochDay = safeDay,
                maxTotal = MAX_ROMAN_PREFERENCES,
                protectedInputKey = rawKey,
                protectedTargetKey = targetKey,
            )
            recorded = true
            // The user chose this word for this input on purpose: an earlier undo of the same pair no
            // longer keeps Space from committing it.
            val undoKey = rejectionKey(foldedInput, displayTarget)
            val rejections = if (undoKey in s.rejections) s.rejections - undoKey else s.rejections
            s.copy(romanPreferences = bounded, rejections = rejections)
        }
        return recorded
    }

    /**
     * Refreshes [RomanizedPreference.lastUsedEpochDay] for an already-active preference without
     * creating a new preference or incrementing [RomanizedPreference.acceptCount]. Used on
     * auto-commit so engine defaults never self-reinforce.
     */
    fun refreshRomanizedPreferenceRecency(
        romanInput: String,
        targetWord: String,
        epochDay: Long,
        isPrivateSession: Boolean = false,
    ): Boolean {
        if (isPrivateSession) return false
        val rawKey = lookupKey(romanInput)
        val targetKey = lookupKey(targetWord)
        if (rawKey.isEmpty() || targetKey.isEmpty()) return false
        val safeDay = epochDay.coerceAtLeast(0L)
        var refreshed = false
        update { s ->
            refreshed = false
            val existingList = s.romanPreferences[rawKey] ?: return@update s
            val idx = existingList.indexOfFirst { lookupKey(it.targetWord) == targetKey }
            if (idx < 0) return@update s
            val entry = existingList[idx]
            if (!entry.isActive || safeDay <= entry.lastUsedEpochDay) return@update s
            val updatedList = ArrayList(existingList)
            updatedList[idx] = entry.copy(lastUsedEpochDay = safeDay)
            refreshed = true
            s.copy(romanPreferences = s.romanPreferences + (rawKey to updatedList))
        }
        return refreshed
    }

    /**
     * Records a rejection against an existing Romanized preference for ([romanInput], [rejectedTarget]).
     * Strictly a no-op when [isPrivateSession] is `true` or when no preference exists for the pair.
     */
    fun recordRomanizedPreferenceRejection(
        romanInput: String,
        rejectedTarget: String,
        epochDay: Long = 0L,
        isPrivateSession: Boolean = false,
    ): Boolean {
        if (isPrivateSession) return false
        val rawKey = lookupKey(romanInput)
        val targetKey = lookupKey(rejectedTarget)
        if (rawKey.isEmpty() || targetKey.isEmpty()) return false
        val safeDay = epochDay.coerceAtLeast(0L)
        var recorded = false
        update { s ->
            recorded = false
            val existingList = s.romanPreferences[rawKey] ?: return@update s
            val idx = existingList.indexOfFirst { lookupKey(it.targetWord) == targetKey }
            if (idx < 0) return@update s
            val old = existingList[idx]
            val updatedList = ArrayList(existingList)
            updatedList[idx] = old.copy(
                rejectCount = (old.rejectCount + 1).coerceAtMost(MAX_REJECTION_COUNT),
                lastUsedEpochDay = maxOf(old.lastUsedEpochDay, safeDay),
            )
            recorded = true
            s.copy(romanPreferences = s.romanPreferences + (rawKey to updatedList))
        }
        return recorded
    }

    /** All non-blocked Romanized preferences recorded for [romanInput]. */
    fun romanizedPreferences(romanInput: String): List<RomanizedPreference> {
        val s = snapshot
        if (s.romanPreferences.isEmpty()) return emptyList()
        val rawKey = lookupKey(romanInput)
        if (rawKey.isEmpty()) return emptyList()
        val entries = s.romanPreferences[rawKey] ?: return emptyList()
        return if (s.blocked.isEmpty()) {
            entries
        } else {
            entries.filter { !s.blocked.containsKey(lookupKey(it.targetWord)) }
        }
    }

    /** Confirmed active non-blocked Romanized preferences for [romanInput], strongest first. */
    fun activeRomanizedPreferences(romanInput: String): List<RomanizedPreference> {
        val entries = romanizedPreferences(romanInput)
        if (entries.isEmpty()) return emptyList()
        return entries
            .filter { it.isActive }
            .sortedWith(
                Comparator { a, b ->
                    val nCmp = b.netAccepts.compareTo(a.netAccepts)
                    if (nCmp != 0) return@Comparator nCmp
                    val dCmp = b.lastUsedEpochDay.compareTo(a.lastUsedEpochDay)
                    if (dCmp != 0) dCmp else a.targetWord.compareTo(b.targetWord)
                },
            )
    }

    /**
     * Bounded preference boost for ([romanInput], [candidate]):
     * - `0.0` when unseen, blocked, or `acceptCount - rejectCount <= 0`;
     * - [ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK] (`+0.20`) on a single unrejected accept (near-tie break only);
     * - `min(1.15, 0.45 + 0.35 * ln(1 + netAccepts))` when active (`accept >= 2`, `net >= 1`).
     */
    fun romanizedPreferenceBoost(romanInput: String, candidate: String): Double {
        val s = snapshot
        if (s.romanPreferences.isEmpty()) return 0.0
        val rawKey = lookupKey(romanInput)
        if (rawKey.isEmpty()) return 0.0
        val entries = s.romanPreferences[rawKey] ?: return 0.0
        val candKey = lookupKey(candidate)
        if (candKey.isEmpty() || (s.blocked.isNotEmpty() && s.blocked.containsKey(candKey))) return 0.0
        val pref = entries.firstOrNull { lookupKey(it.targetWord) == candKey } ?: return 0.0
        val net = pref.netAccepts
        if (net <= 0) return 0.0
        if (pref.isActive) {
            return minOf(
                MAX_ROMAN_PREF_BOOST,
                ROMAN_PREF_BASE_BOOST + ROMAN_PREF_LOG_SCALE * ln(1.0 + net.toDouble()),
            )
        }
        return if (pref.acceptCount == 1) ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK else 0.0
    }

    /**
     * The word the user keeps choosing for [romanInput], and how sure that choice is.
     *
     * Every explicit pick is one piece of evidence for its target, counted up to
     * [CHOICE_EVIDENCE_CAP]; a rejected or blocked target has none. The target with the most evidence
     * leads, and its `lead` is its evidence less that of the next target. Its [RomanizedChoice.strength]:
     *
     * - `1.0`, a confirmed choice, from [CHOICE_CONFIRM_PICKS] picks with a lead of at least
     *   [CHOICE_CONFIRM_LEAD]: about three consistent picks;
     * - a third or two thirds below that, for a lead of one or of two and more;
     * - no choice at all (`null`) without a lead.
     *
     * `null` also when nothing was picked for [romanInput]. Reads one immutable snapshot and
     * allocates nothing unless the input has preferences.
     */
    fun romanizedChoice(romanInput: String): RomanizedChoice? {
        val s = snapshot
        if (s.romanPreferences.isEmpty()) return null
        val entries = s.romanPreferences[lookupKey(romanInput)] ?: return null
        var best: RomanizedPreference? = null
        var bestEvidence = 0
        var nextEvidence = 0
        for (pref in entries) {
            val evidence = choiceEvidence(pref)
            if (evidence <= 0) continue
            if (s.blocked.isNotEmpty() && s.blocked.containsKey(lookupKey(pref.targetWord))) continue
            val leads = best == null || evidence > bestEvidence ||
                (evidence == bestEvidence && pref.lastUsedEpochDay > best.lastUsedEpochDay)
            if (leads) {
                nextEvidence = bestEvidence
                best = pref
                bestEvidence = evidence
            } else if (evidence > nextEvidence) {
                nextEvidence = evidence
            }
        }
        val leader = best ?: return null
        val lead = bestEvidence - nextEvidence
        if (lead <= 0) return null
        val strength = when {
            bestEvidence >= CHOICE_CONFIRM_PICKS && lead >= CHOICE_CONFIRM_LEAD -> 1.0
            lead >= 2 -> 2.0 / 3.0
            else -> 1.0 / 3.0
        }
        return RomanizedChoice(leader.targetWord, leader.isVerbatim, bestEvidence, lead, strength)
    }

    /**
     * Moves the user's chosen word for [romanInput] up in [scores] (candidate word to score, higher
     * is better), in place. Both stages of Romanized typing call this as their last ranking step, so
     * the rule row, the neural row and the word Space commits follow the same choice.
     *
     * The step is relative to the row, so it works on any score scale: from the second pick the
     * chosen word closes the part of its gap to the best candidate that the strength of the choice
     * gives ([romanizedChoice]), and a confirmed choice is placed above the best candidate by
     * [CHOICE_LEAD_MARGIN]. A choice for the typed letters themselves (a verbatim choice) and a word
     * that is not in [scores] change nothing here.
     *
     * A single pick moves nothing here and never changes which word is first: if the one picked word
     * leads only by what that pick itself added ([ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK] and its one
     * recorded use, times [boostScale]), it is put back just below the word it passed.
     *
     * @param boostScale how much one unit of the bounded personal boost of a word is worth in
     *   [scores]: `1.0` in the rule engine. The neural-primary ranker passes its own factor plus the
     *   weight it gives the rule engine's margin, through which the same boost reaches it again.
     */
    fun applyRomanizedChoice(romanInput: String, scores: MutableMap<String, Double>, boostScale: Double = 1.0) {
        if (scores.size < 2) return
        val choice = romanizedChoice(romanInput) ?: return
        if (choice.isVerbatim) return
        val word = if (choice.targetWord in scores) {
            choice.targetWord
        } else {
            val key = lookupKey(choice.targetWord)
            scores.keys.firstOrNull { lookupKey(it) == key } ?: return
        }
        val own = scores.getValue(word)
        var top = Double.NEGATIVE_INFINITY
        for ((other, score) in scores) if (other != word && score > top) top = score
        if (choice.evidence == 1) {
            // One pick is remembered and moves nothing by itself; it only may not reach first place.
            if (own >= top) {
                val usedOnce = (snapshot.wordUsages[lookupKey(word)]?.count ?: 0) <= 1
                val fromThePick = ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK + if (usedOnce) wordUsageBoost(word) else 0.0
                if (own - boostScale * fromThePick < top) scores[word] = top - CHOICE_SINGLE_PICK_GAP
            }
            return
        }
        if (choice.strength >= 1.0) {
            if (own < top + CHOICE_LEAD_MARGIN) scores[word] = top + CHOICE_LEAD_MARGIN
        } else if (own < top) {
            scores[word] = own + choice.strength * (top - own)
        }
    }

    /** `true` when the user confirmed the verbatim Latin form for [romanInput] over any Nepali preference. */
    fun prefersVerbatimRoman(romanInput: String): Boolean {
        val active = activeRomanizedPreferences(romanInput)
        if (active.isEmpty()) return false
        val bestVerbatim = active.firstOrNull { it.isVerbatim } ?: return false
        val bestNepali = active.firstOrNull { !it.isVerbatim } ?: return true
        return bestVerbatim.netAccepts > bestNepali.netAccepts ||
            (bestVerbatim.netAccepts == bestNepali.netAccepts &&
                bestVerbatim.lastUsedEpochDay >= bestNepali.lastUsedEpochDay)
    }

    /** `true` when the user confirmed a non-verbatim Nepali form for [romanInput] over any verbatim preference. */
    fun prefersNepaliRoman(romanInput: String): Boolean {
        val active = activeRomanizedPreferences(romanInput)
        if (active.isEmpty()) return false
        val bestNepali = active.firstOrNull { !it.isVerbatim } ?: return false
        val bestVerbatim = active.firstOrNull { it.isVerbatim } ?: return true
        return bestNepali.netAccepts > bestVerbatim.netAccepts ||
            (bestNepali.netAccepts == bestVerbatim.netAccepts &&
                bestNepali.lastUsedEpochDay > bestVerbatim.lastUsedEpochDay)
    }

    // ---------------------------------------------------------------- decay and eviction

    /**
     * Applies [decaySnapshot] to the live overlay state for [nowEpochDay].
     * Explicit words are never touched.
     *
     * @return `true` when any learned word or preference was decayed.
     */
    fun applyDecay(nowEpochDay: Long): Boolean {
        var changed = false
        update { s ->
            val decayed = decaySnapshot(s, nowEpochDay)
            changed = decayed !== s
            decayed
        }
        return changed
    }

    /**
     * Applies [evictOverCap] to the live overlay state for [nowEpochDay].
     * Explicit words are never touched.
     *
     * @return `true` when any learned entry was evicted.
     */
    fun evictLearnedOverCap(
        nowEpochDay: Long,
        maxLearnedNepali: Int = MAX_LEARNED_NEPALI_WORDS,
        maxLearnedEnglish: Int = MAX_LEARNED_ENGLISH_WORDS,
        maxRomanPreferences: Int = MAX_ROMAN_PREFERENCES,
    ): Boolean {
        var changed = false
        update { s ->
            val evicted = evictOverCap(
                snapshot = s,
                nowEpochDay = nowEpochDay,
                maxLearnedNepali = maxLearnedNepali,
                maxLearnedEnglish = maxLearnedEnglish,
                maxRomanPreferences = maxRomanPreferences,
            )
            changed = evicted !== s
            evicted
        }
        return changed
    }

    // ---------------------------------------------------------------- shortcuts

    /** Adds a text-expansion shortcut; typing [shortcut] offers [expansion] as a suggestion. */
    fun addShortcut(shortcut: String, expansion: String) {
        val trigger = canonical(shortcut)
        if (trigger.isEmpty() || expansion.isEmpty()) return
        val key = lookupKey(trigger)
        if (key.isEmpty()) return
        update { s -> s.copy(shortcuts = s.shortcuts + (key to Shortcut(trigger, expansion))) }
    }

    fun removeShortcut(shortcut: String) {
        val key = lookupKey(shortcut)
        if (key.isEmpty()) return
        update { s -> if (key in s.shortcuts) s.copy(shortcuts = s.shortcuts - key) else s }
    }

    /** Expansion for the exact (case-insensitive, canonicalized) [shortcut], or `null`. */
    fun expansionFor(shortcut: String): String? {
        val s = snapshot
        if (s.shortcuts.isEmpty()) return null
        val key = lookupKey(shortcut)
        return if (key.isEmpty()) null else s.shortcuts[key]?.expansion
    }

    // ---------------------------------------------------------------- blocked words

    /** Blocks [word]: it will never be suggested through any path. Blocking a personal word removes it. */
    fun blockWord(word: String) {
        val display = canonical(word)
        if (display.isEmpty()) return
        val key = lookupKey(display)
        if (key.isEmpty()) return
        update { s ->
            val cleanedPrefs = if (s.romanPreferences.isEmpty()) {
                s.romanPreferences
            } else {
                removeBlockedFromPreferences(s.romanPreferences, setOf(key))
            }
            s.copy(
                blocked = s.blocked + (key to display),
                words = s.words - key,
                wordUsages = s.wordUsages - key,
                staging = s.staging - key,
                romanPreferences = cleanedPrefs,
            )
        }
    }

    fun unblockWord(word: String) {
        val key = lookupKey(word)
        if (key.isEmpty()) return
        update { s -> if (key in s.blocked) s.copy(blocked = s.blocked - key) else s }
    }

    fun isBlocked(word: String): Boolean {
        val blocked = snapshot.blocked
        if (blocked.isEmpty()) return false
        val key = lookupKey(word)
        return key.isNotEmpty() && blocked.containsKey(key)
    }

    // ---------------------------------------------------------------- rejection learning

    /**
     * Records that the user undid the auto-correction of [rawTyped] into [rejectedText].
     *
     * When [isPrivateSession] is `true` this is strictly a no-op: nothing is stored and the overlay
     * is left untouched. Otherwise the rejection count is incremented and the correction is
     * suppressed from then on ([isCorrectionSuppressed]).
     *
     * @return `true` when the rejection was recorded.
     */
    fun recordRejection(rawTyped: String, rejectedText: String, isPrivateSession: Boolean): Boolean {
        if (isPrivateSession) return false
        val raw = canonical(rawTyped)
        val rejected = canonical(rejectedText)
        if (raw.isEmpty() || rejected.isEmpty() || lookupKey(raw) == lookupKey(rejected)) return false
        val key = rejectionKey(raw, rejected)
        update { s ->
            val old = s.rejections[key]
            val nextCount = ((old?.count ?: 0) + 1).coerceAtMost(MAX_REJECTION_COUNT)
            s.copy(rejections = s.rejections + (key to Rejection(raw, rejected, nextCount)))
        }
        return true
    }

    fun rejectionCount(rawTyped: String, rejectedText: String): Int {
        val s = snapshot
        if (s.rejections.isEmpty()) return 0
        val rawKey = lookupKey(rawTyped)
        val byRejected = s.rejectionsByRaw[rawKey] ?: return 0
        return byRejected[lookupKey(rejectedText)]?.count ?: 0
    }

    /** `true` when correcting [rawTyped] into [candidate] was rejected at least [REJECTION_SUPPRESS_THRESHOLD] times. */
    fun isCorrectionSuppressed(rawTyped: String, candidate: String): Boolean =
        rejectionCount(rawTyped, candidate) >= REJECTION_SUPPRESS_THRESHOLD

    fun clearRejections() {
        update { s -> if (s.rejections.isEmpty()) s else s.copy(rejections = emptyMap()) }
    }

    // ---------------------------------------------------------------- local user bigram learning

    /**
     * Records a locally committed `(previousWord, nextWord)` transition for contextual ranking and
     * next-word prediction.
     *
     * Strictly a no-op when [isPrivateSession] is `true`. Entries are bounded by LRU eviction to at
     * most [MAX_USER_BIGRAMS] (512) entries to keep memory usage tiny across Android and iOS.
     */
    fun recordCommittedBigram(
        previousWord: String,
        nextWord: String,
        isPrivateSession: Boolean = false,
    ) {
        if (isPrivateSession) return
        val prev = canonical(previousWord)
        val next = canonical(nextWord)
        if (prev.isEmpty() || next.isEmpty()) return
        val key = bigramKey(prev, next)
        update { s ->
            val old = s.bigrams[key]
            val nextCount = ((old?.count ?: 0) + 1).coerceAtMost(MAX_USER_BIGRAM_COUNT)
            val updated = LinkedHashMap<String, UserBigram>(minOf(s.bigrams.size + 1, MAX_USER_BIGRAMS + 1))
            for ((k, v) in s.bigrams) {
                if (k != key) updated[k] = v
            }
            updated[key] = UserBigram(prev, next, nextCount)
            while (updated.size > MAX_USER_BIGRAMS) {
                val oldestKey = updated.keys.first()
                updated.remove(oldestKey)
            }
            s.copy(bigrams = updated)
        }
    }

    /** Weight on the 1..100 scale for a user-learned transition, or `0` if unseen or blocked. */
    fun userBigramWeight(previousWord: String, nextWord: String): Int {
        val s = snapshot
        if (s.bigrams.isEmpty()) return 0
        val prevKey = lookupKey(previousWord)
        if (prevKey.isEmpty()) return 0
        val byNext = s.bigramsByPrevAndNext[prevKey] ?: return 0
        val nextKey = lookupKey(nextWord)
        if (nextKey.isEmpty()) return 0
        if (s.blocked.isNotEmpty() && s.blocked.containsKey(nextKey)) return 0
        val entry = byNext[nextKey] ?: return 0
        return countToBigramWeight(entry.count)
    }

    /** User-learned words following [previousWord], strongest first (up to [limit]). */
    fun userNextWords(previousWord: String, limit: Int = 5): List<Pair<String, Int>> {
        if (limit <= 0) return emptyList()
        val s = snapshot
        if (s.bigrams.isEmpty()) return emptyList()
        val prevKey = lookupKey(previousWord)
        if (prevKey.isEmpty()) return emptyList()
        val entries = s.bigramsByPrevious[prevKey] ?: return emptyList()
        val filtered = if (s.blocked.isEmpty()) {
            entries
        } else {
            entries.filter { !s.blocked.containsKey(lookupKey(it.nextWord)) }
        }
        return filtered
            .map { it.nextWord to countToBigramWeight(it.count) }
            .sortedWith(
                Comparator { a, b ->
                    val wCmp = b.second.compareTo(a.second)
                    if (wCmp != 0) wCmp else a.first.compareTo(b.first)
                },
            )
            .take(limit)
    }

    // ---------------------------------------------------------------- local user word usage history

    /**
     * Records a locally committed [word] for bounded frequency and recency preference.
     *
     * Strictly a no-op when [isPrivateSession] is `true`, or when [word] is blank or blocked.
     * Entries are bounded by LRU eviction to at most [MAX_USER_WORD_USAGE] (1024) entries.
     */
    fun recordCommittedWord(word: String, isPrivateSession: Boolean = false) {
        if (isPrivateSession) return
        val display = canonical(word)
        if (display.isEmpty()) return
        val key = lookupKey(display)
        if (key.isEmpty()) return
        update { s ->
            if (key in s.blocked) return@update s
            val (updated, nextSeq) = appendWordUsage(s.wordUsages, s.usageSeq, key, display)
            s.copy(wordUsages = updated, usageSeq = nextSeq)
        }
    }

    /**
     * Bounded local usage preference for [word] in `0.0..MAX_WORD_USAGE_BOOST` (`0.0..0.45`,
     * strictly within the `+0.65` usage cap), smoothly combining frequency count and recency.
     * Returns `0.0` if [word] is unseen or blocked.
     */
    fun wordUsageBoost(word: String): Double {
        val s = snapshot
        if (s.wordUsages.isEmpty()) return 0.0
        val key = lookupKey(word)
        if (key.isEmpty()) return 0.0
        val usage = s.wordUsages[key] ?: return 0.0
        if (s.blocked.isNotEmpty() && s.blocked.containsKey(key)) return 0.0
        if (usage.count <= 0) return 0.0
        val freqPart = USAGE_FREQ_WEIGHT * (ln(1.0 + usage.count.toDouble()) / ln(33.0)).coerceIn(0.0, 1.0)
        val age = (s.usageSeq - usage.lastUsedSeq).coerceAtLeast(0L).toDouble()
        val recencyPart = USAGE_RECENCY_WEIGHT / (1.0 + age / 24.0)
        return (freqPart + recencyPart).coerceIn(0.0, MAX_WORD_USAGE_BOOST)
    }

    /**
     * Clears locally learned history (auto-learned words, RAM staging, Romanized preferences,
     * bigrams, word usage history, and correction rejections) while keeping explicit user-added
     * personal words, shortcuts, and blocked words intact.
     */
    fun clearLearnedHistory() {
        update { s ->
            val hasLearnedWords = s.words.values.any { !it.isExplicit }
            if (!hasLearnedWords && s.bigrams.isEmpty() && s.wordUsages.isEmpty() &&
                s.rejections.isEmpty() && s.romanPreferences.isEmpty() && s.staging.isEmpty()
            ) {
                s
            } else {
                val explicitOnly = if (hasLearnedWords) {
                    s.words.filterValues { it.isExplicit }
                } else {
                    s.words
                }
                s.copy(
                    words = explicitOnly,
                    rejections = emptyMap(),
                    bigrams = emptyMap(),
                    wordUsages = emptyMap(),
                    usageSeq = 0L,
                    romanPreferences = emptyMap(),
                    staging = emptyMap(),
                )
            }
        }
    }

    /** Removes all personal data while monotonically incrementing [Snapshot.version]. */
    fun clear() {
        update { s ->
            if (s.isEmpty) {
                s
            } else {
                Snapshot(
                    words = emptyMap(),
                    shortcuts = emptyMap(),
                    blocked = emptyMap(),
                    rejections = emptyMap(),
                    bigrams = emptyMap(),
                    wordUsages = emptyMap(),
                    usageSeq = 0L,
                    romanPreferences = emptyMap(),
                    staging = emptyMap(),
                    version = s.version + 1L,
                    vocabularyVersion = s.vocabularyVersion + 1L,
                )
            }
        }
    }

    // ---------------------------------------------------------------- import / export

    /**
     * Serializes the overlay as TSV (`#` header, one record per line). Tabs, newlines and
     * backslashes inside values are escaped as `\t`, `\n` and `\\`. RAM-only staging entries are
     * never exported.
     * ```
     * word       <word>      <frequency>  <localeTag>
     * learned    <word>      <frequency>  <localeTag>  <confirmCount>  <lastUsedEpochDay>
     * shortcut   <shortcut>  <expansion>
     * blocked    <word>
     * rejection  <rawTyped>  <rejected>   <count>
     * bigram     <previous>  <next>       <count>
     * usage      <word>      <count>      <lastUsedSeq>
     * roman_pref <romanKey>  <targetWord> <isVerbatim:0|1> <acceptCount> <rejectCount> <lastUsedEpochDay>
     * ```
     */
    fun exportToTsv(): String {
        val s = snapshot
        val sb = StringBuilder()
        sb.append(TSV_HEADER).append('\n')
        for (w in s.words.values.filter { it.isExplicit }.sortedBy { it.word }) {
            sb.append(KIND_WORD).append('\t').append(escape(w.word)).append('\t').append(w.frequency)
                .append('\t').append(escape(w.localeTag)).append('\n')
        }
        for (w in s.words.values.filter { !it.isExplicit }.sortedBy { it.word }) {
            sb.append(KIND_LEARNED).append('\t').append(escape(w.word)).append('\t').append(w.frequency)
                .append('\t').append(escape(w.localeTag)).append('\t').append(w.confirmCount)
                .append('\t').append(w.lastUsedEpochDay).append('\n')
        }
        for (sc in s.shortcuts.values.sortedBy { it.shortcut }) {
            sb.append(KIND_SHORTCUT).append('\t').append(escape(sc.shortcut)).append('\t').append(escape(sc.expansion)).append('\n')
        }
        for (b in s.blocked.values.sorted()) sb.append(KIND_BLOCKED).append('\t').append(escape(b)).append('\n')
        for (r in s.rejections.values.sortedWith(compareBy({ it.rawTyped }, { it.rejectedText }))) {
            sb.append(KIND_REJECTION).append('\t').append(escape(r.rawTyped)).append('\t').append(escape(r.rejectedText))
                .append('\t').append(r.count).append('\n')
        }
        for (b in s.bigrams.values.sortedWith(compareBy({ it.previousWord }, { it.nextWord }))) {
            sb.append(KIND_BIGRAM).append('\t').append(escape(b.previousWord)).append('\t').append(escape(b.nextWord))
                .append('\t').append(b.count).append('\n')
        }
        for (u in s.wordUsages.values.sortedWith(compareBy({ it.lastUsedSeq }, { it.word }))) {
            sb.append(KIND_USAGE).append('\t').append(escape(u.word)).append('\t').append(u.count)
                .append('\t').append(u.lastUsedSeq).append('\n')
        }
        for (p in s.romanPreferences.values.flatten().sortedWith(compareBy({ it.romanKey }, { it.targetWord }))) {
            sb.append(KIND_ROMAN_PREF).append('\t').append(escape(p.romanKey)).append('\t').append(escape(p.targetWord))
                .append('\t').append(if (p.isVerbatim) 1 else 0).append('\t').append(p.acceptCount)
                .append('\t').append(p.rejectCount).append('\t').append(p.lastUsedEpochDay).append('\n')
        }
        return sb.toString()
    }

    /**
     * Serializes only the persisted learned state using the same `# akshar-user-lexicon v1` header
     * and escaping as [exportToTsv]: auto-learned words (`learned`), blocked words (`blocked`),
     * correction rejections (`rejection`), word usages (`usage`), and Romanized preferences
     * (`roman_pref`).
     *
     * Explicit personal words (`word`), shortcuts (`shortcut`), bigrams (`bigram`), and RAM-only
     * staging entries are never exported. Every row is checked against
     * [SensitiveTokenFilter.isLearnable] (and Romanized preference inputs must not contain
     * Devanagari); failing rows are dropped silently.
     *
     * @param includeUsageHistory `false` leaves the `usage` rows out: what is written is then only
     *   what the user did on purpose (picked a candidate, undid a correction, removed a suggestion),
     *   and no record of which words were typed how often.
     */
    fun exportLearnedStateTsv(includeUsageHistory: Boolean = true): String {
        val s = snapshot
        val sb = StringBuilder()
        sb.append(TSV_HEADER).append('\n')
        for (w in s.words.values.filter { !it.isExplicit }.sortedBy { it.word }) {
            if (!SensitiveTokenFilter.isLearnable(w.word)) continue
            sb.append(KIND_LEARNED).append('\t')
                .append(escape(w.word)).append('\t')
                .append(w.frequency).append('\t')
                .append(escape(w.localeTag)).append('\t')
                .append(w.confirmCount).append('\t')
                .append(w.lastUsedEpochDay).append('\n')
        }
        for (b in s.blocked.values.sorted()) {
            if (!SensitiveTokenFilter.isLearnable(b)) continue
            sb.append(KIND_BLOCKED).append('\t').append(escape(b)).append('\n')
        }
        for (r in s.rejections.values.sortedWith(compareBy({ it.rawTyped }, { it.rejectedText }))) {
            if (!SensitiveTokenFilter.isLearnable(r.rawTyped) || !SensitiveTokenFilter.isLearnable(r.rejectedText)) {
                continue
            }
            sb.append(KIND_REJECTION).append('\t')
                .append(escape(r.rawTyped)).append('\t')
                .append(escape(r.rejectedText)).append('\t')
                .append(r.count).append('\n')
        }
        for (u in s.wordUsages.values.sortedWith(compareBy({ it.lastUsedSeq }, { it.word }))) {
            if (!includeUsageHistory) break
            if (!SensitiveTokenFilter.isLearnable(u.word)) continue
            sb.append(KIND_USAGE).append('\t')
                .append(escape(u.word)).append('\t')
                .append(u.count).append('\t')
                .append(u.lastUsedSeq).append('\n')
        }
        for (p in s.romanPreferences.values.flatten().sortedWith(compareBy({ it.romanKey }, { it.targetWord }))) {
            if (DevanagariUnicodeComposer.containsDevanagari(p.romanKey) ||
                !isChoiceInput(p.romanKey) ||
                !isChoiceTarget(p.targetWord)
            ) {
                continue
            }
            sb.append(KIND_ROMAN_PREF).append('\t')
                .append(escape(p.romanKey)).append('\t')
                .append(escape(p.targetWord)).append('\t')
                .append(if (p.isVerbatim) 1 else 0).append('\t')
                .append(p.acceptCount).append('\t')
                .append(p.rejectCount).append('\t')
                .append(p.lastUsedEpochDay).append('\n')
        }
        return sb.toString()
    }

    /**
     * Merges persisted learned state produced by [exportLearnedStateTsv] into the current overlay:
     * auto-learned words (`learned`), blocked words (`blocked`), correction rejections
     * (`rejection`), word usages (`usage`), and Romanized preferences (`roman_pref`).
     *
     * Explicit personal words and shortcuts are never added, changed, or removed; a learned or
     * blocked row whose lookup key matches an existing explicit personal word is skipped. Unknown
     * or malformed lines, other record kinds (`word`, `shortcut`, `bigram`, plain word lists), and
     * rows failing [SensitiveTokenFilter.isLearnable] (or Romanized preferences with Devanagari
     * input) are skipped silently. Enforces overlay caps and updates [Snapshot.version] (and
     * [Snapshot.vocabularyVersion] when the word set changes).
     *
     * @return the number of rows applied.
     */
    fun importLearnedStateTsv(tsv: String): Int {
        val learnedWords = LinkedHashMap<String, PersonalWord>()
        val blocked = LinkedHashMap<String, String>()
        val rejections = LinkedHashMap<String, Rejection>()
        val usages = LinkedHashMap<String, UserWordUsage>()
        val romanPrefs = LinkedHashMap<String, MutableList<RomanizedPreference>>()
        var maxEpochDay = 0L

        for (rawLine in tsv.lineSequence()) {
            val line = rawLine.removePrefix("\uFEFF").trimEnd('\r')
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val cols = line.split('\t').map { unescape(it.trim()) }
            when (cols[0]) {
                KIND_LEARNED -> {
                    val w = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(w)
                    if (w.isEmpty() || key.isEmpty() || !SensitiveTokenFilter.isLearnable(w)) continue
                    val freqCol = cols.getOrNull(2)?.takeIf { it.isNotEmpty() }
                    val f = if (freqCol != null) {
                        freqCol.toIntOrNull()?.coerceIn(1, 1000) ?: continue
                    } else {
                        DEFAULT_LEARNED_FREQUENCY
                    }
                    val tag = normalizeLangBucket(
                        cols.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: defaultLocaleFor(w),
                        w,
                    )
                    val confirmsCol = cols.getOrNull(4)?.takeIf { it.isNotEmpty() }
                    val confirms = if (confirmsCol != null) {
                        confirmsCol.toIntOrNull()?.coerceIn(1, MAX_CONFIRM_COUNT) ?: continue
                    } else {
                        LEARNED_COMMIT_THRESHOLD
                    }
                    val dayCol = cols.getOrNull(5)?.takeIf { it.isNotEmpty() }
                    val day = if (dayCol != null) {
                        dayCol.toLongOrNull()?.coerceAtLeast(0L) ?: continue
                    } else {
                        0L
                    }
                    if (day > maxEpochDay) maxEpochDay = day
                    learnedWords[key] = PersonalWord(
                        word = w,
                        frequency = f,
                        localeTag = tag,
                        isExplicit = false,
                        confirmCount = confirms,
                        lastUsedEpochDay = day,
                    )
                }
                KIND_BLOCKED -> {
                    val b = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(b)
                    if (b.isEmpty() || key.isEmpty() || !SensitiveTokenFilter.isLearnable(b)) continue
                    blocked[key] = b
                }
                KIND_REJECTION -> {
                    val raw = canonical(cols.getOrNull(1).orEmpty())
                    val rej = canonical(cols.getOrNull(2).orEmpty())
                    if (raw.isEmpty() || rej.isEmpty() || lookupKey(raw) == lookupKey(rej)) continue
                    if (!SensitiveTokenFilter.isLearnable(raw) || !SensitiveTokenFilter.isLearnable(rej)) continue
                    val countCol = cols.getOrNull(3)?.takeIf { it.isNotEmpty() }
                    val count = if (countCol != null) {
                        countCol.toIntOrNull()?.coerceIn(1, MAX_REJECTION_COUNT) ?: continue
                    } else {
                        1
                    }
                    rejections[rejectionKey(raw, rej)] = Rejection(raw, rej, count)
                }
                KIND_USAGE -> {
                    val w = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(w)
                    if (w.isEmpty() || key.isEmpty() || !SensitiveTokenFilter.isLearnable(w)) continue
                    val countCol = cols.getOrNull(2)?.takeIf { it.isNotEmpty() }
                    val count = if (countCol != null) {
                        countCol.toIntOrNull()?.coerceIn(1, MAX_USER_WORD_USAGE_COUNT) ?: continue
                    } else {
                        1
                    }
                    val seqCol = cols.getOrNull(3)?.takeIf { it.isNotEmpty() }
                    val seq = if (seqCol != null) {
                        seqCol.toLongOrNull()?.coerceAtLeast(1L) ?: continue
                    } else {
                        1L
                    }
                    usages[key] = UserWordUsage(w, count, seq)
                }
                KIND_ROMAN_PREF -> {
                    val rawInput = cols.getOrNull(1).orEmpty()
                    val rk = lookupKey(rawInput)
                    val target = canonical(cols.getOrNull(2).orEmpty())
                    val targetKey = lookupKey(target)
                    if (rk.isEmpty() || target.isEmpty() || targetKey.isEmpty()) continue
                    if (DevanagariUnicodeComposer.containsDevanagari(rawInput) ||
                        !isChoiceInput(PersonalizationNormalizer.romanInputKey(rawInput)) ||
                        !isChoiceTarget(target)
                    ) {
                        continue
                    }
                    val verbCol = cols.getOrNull(3)?.takeIf { it.isNotEmpty() }?.lowercase()
                    val isVerbatim = when (verbCol) {
                        null, "0", "false" -> false
                        "1", "true" -> true
                        else -> continue
                    }
                    val acceptsCol = cols.getOrNull(4)?.takeIf { it.isNotEmpty() }
                    val accepts = if (acceptsCol != null) {
                        acceptsCol.toIntOrNull()?.coerceIn(1, MAX_ROMAN_PREF_COUNT) ?: continue
                    } else {
                        1
                    }
                    val rejectsCol = cols.getOrNull(5)?.takeIf { it.isNotEmpty() }
                    val rejects = if (rejectsCol != null) {
                        rejectsCol.toIntOrNull()?.coerceIn(0, MAX_REJECTION_COUNT) ?: continue
                    } else {
                        0
                    }
                    val dayCol = cols.getOrNull(6)?.takeIf { it.isNotEmpty() }
                    val day = if (dayCol != null) {
                        dayCol.toLongOrNull()?.coerceAtLeast(0L) ?: continue
                    } else {
                        0L
                    }
                    if (day > maxEpochDay) maxEpochDay = day
                    val list = romanPrefs.getOrPut(rk) { ArrayList() }
                    val existingIdx = list.indexOfFirst { lookupKey(it.targetWord) == targetKey }
                    val entry = RomanizedPreference(rk, target, isVerbatim, accepts, rejects, day)
                    if (existingIdx >= 0) list[existingIdx] = entry else list.add(entry)
                }
                else -> continue
            }
        }

        if (learnedWords.isEmpty() && blocked.isEmpty() && rejections.isEmpty() &&
            usages.isEmpty() && romanPrefs.isEmpty()
        ) {
            return 0
        }

        var applied = 0
        update { s ->
            applied = 0
            var evictNowDay = maxEpochDay
            for (w in s.words.values) {
                if (!w.isExplicit && w.lastUsedEpochDay > evictNowDay) evictNowDay = w.lastUsedEpochDay
            }
            for (list in s.romanPreferences.values) {
                for (p in list) {
                    if (p.lastUsedEpochDay > evictNowDay) evictNowDay = p.lastUsedEpochDay
                }
            }

            val mergedBlocked = LinkedHashMap<String, String>(s.blocked.size + blocked.size)
            mergedBlocked.putAll(s.blocked)
            for ((k, b) in blocked) {
                if (s.words[k]?.isExplicit == true) continue
                mergedBlocked[k] = b
                applied++
            }

            val mergedWords = LinkedHashMap<String, PersonalWord>(s.words.size + learnedWords.size)
            for ((k, w) in s.words) {
                if (w.isExplicit || k !in mergedBlocked) {
                    mergedWords[k] = w
                }
            }
            for ((k, lw) in learnedWords) {
                if (k in mergedBlocked) continue
                val existing = mergedWords[k]
                if (existing != null && existing.isExplicit) continue
                mergedWords[k] = if (existing == null) {
                    lw
                } else {
                    lw.copy(
                        frequency = maxOf(existing.frequency, lw.frequency),
                        confirmCount = maxOf(existing.confirmCount, lw.confirmCount),
                        lastUsedEpochDay = maxOf(existing.lastUsedEpochDay, lw.lastUsedEpochDay),
                    )
                }
                applied++
            }
            val boundedWords = enforceLearnedWordCaps(
                words = mergedWords,
                nowEpochDay = evictNowDay,
                maxLearnedNepali = MAX_LEARNED_NEPALI_WORDS,
                maxLearnedEnglish = MAX_LEARNED_ENGLISH_WORDS,
                protectedKey = null,
            )

            val mergedRejections = LinkedHashMap<String, Rejection>(s.rejections.size + rejections.size)
            mergedRejections.putAll(s.rejections)
            for ((k, r) in rejections) {
                val existing = mergedRejections[k]
                mergedRejections[k] = if (existing == null) {
                    r
                } else {
                    r.copy(count = maxOf(existing.count, r.count))
                }
                applied++
            }

            val mergedUsages = LinkedHashMap<String, UserWordUsage>(s.wordUsages.size + usages.size)
            for ((k, u) in s.wordUsages) {
                if (k !in mergedBlocked) mergedUsages[k] = u
            }
            for ((k, u) in usages) {
                if (k in mergedBlocked) continue
                val existing = mergedUsages[k]
                mergedUsages[k] = if (existing == null) {
                    u
                } else {
                    u.copy(
                        count = maxOf(existing.count, u.count),
                        lastUsedSeq = maxOf(existing.lastUsedSeq, u.lastUsedSeq),
                    )
                }
                applied++
            }
            while (mergedUsages.size > MAX_USER_WORD_USAGE) {
                val oldestKey = mergedUsages.keys.first()
                mergedUsages.remove(oldestKey)
            }
            var maxSeq = s.usageSeq
            for (u in mergedUsages.values) {
                if (u.lastUsedSeq > maxSeq) maxSeq = u.lastUsedSeq
            }

            val mergedPrefs = LinkedHashMap<String, List<RomanizedPreference>>()
            for ((rk, list) in s.romanPreferences) {
                mergedPrefs[rk] = ArrayList(list)
            }
            for ((rk, incoming) in romanPrefs) {
                val current = ArrayList(mergedPrefs[rk].orEmpty())
                for (pref in incoming) {
                    val tk = lookupKey(pref.targetWord)
                    if (tk in mergedBlocked) continue
                    val idx = current.indexOfFirst { lookupKey(it.targetWord) == tk }
                    if (idx >= 0) {
                        val existing = current[idx]
                        current[idx] = pref.copy(
                            isVerbatim = if (existing.lastUsedEpochDay > pref.lastUsedEpochDay) {
                                existing.isVerbatim
                            } else {
                                pref.isVerbatim
                            },
                            acceptCount = maxOf(existing.acceptCount, pref.acceptCount),
                            rejectCount = maxOf(existing.rejectCount, pref.rejectCount),
                            lastUsedEpochDay = maxOf(existing.lastUsedEpochDay, pref.lastUsedEpochDay),
                        )
                    } else {
                        current.add(pref)
                    }
                    applied++
                }
                while (current.size > MAX_ROMAN_PREFS_PER_INPUT) {
                    val victimIdx = lowestScoringPrefIndex(current, evictNowDay, protectedTargetKey = null)
                    if (victimIdx < 0) break
                    current.removeAt(victimIdx)
                }
                if (current.isNotEmpty()) {
                    mergedPrefs[rk] = current
                }
            }
            val unblockedPrefs = removeBlockedFromPreferences(mergedPrefs, mergedBlocked.keys)
            val boundedPrefs = enforceRomanPrefCap(
                prefs = unblockedPrefs,
                nowEpochDay = evictNowDay,
                maxTotal = MAX_ROMAN_PREFERENCES,
                protectedInputKey = null,
                protectedTargetKey = null,
            )

            if (applied == 0) return@update s

            val mergedStaging = LinkedHashMap(s.staging)
            for (k in mergedBlocked.keys) mergedStaging.remove(k)
            for (k in boundedWords.keys) mergedStaging.remove(k)

            s.copy(
                words = boundedWords,
                blocked = mergedBlocked,
                rejections = mergedRejections,
                wordUsages = mergedUsages,
                usageSeq = maxSeq,
                romanPreferences = boundedPrefs,
                staging = mergedStaging,
            )
        }
        return applied
    }

    /**
     * Imports records produced by [exportToTsv]. Lines that do not start with a record kind are read
     * as a plain user word list (`word` or `word<TAB>frequency`), so any word list can be imported.
     * Unknown or malformed lines are skipped. Existing data is kept unless [replace] is `true`.
     *
     * @return the number of records imported.
     */
    fun importFromTsv(tsv: String, replace: Boolean = false): Int {
        val explicitWords = LinkedHashMap<String, PersonalWord>()
        val learnedWords = LinkedHashMap<String, PersonalWord>()
        val shortcuts = LinkedHashMap<String, Shortcut>()
        val blocked = LinkedHashMap<String, String>()
        val rejections = LinkedHashMap<String, Rejection>()
        val bigrams = LinkedHashMap<String, UserBigram>()
        val usages = LinkedHashMap<String, UserWordUsage>()
        val romanPrefs = LinkedHashMap<String, MutableList<RomanizedPreference>>()
        var maxEpochDay = 0L
        var imported = 0
        for (rawLine in tsv.lineSequence()) {
            val line = rawLine.removePrefix("\uFEFF").trimEnd('\r')
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val cols = line.split('\t').map { unescape(it.trim()) }
            when (cols[0]) {
                KIND_WORD -> {
                    val w = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(w)
                    if (w.isEmpty() || key.isEmpty()) continue
                    val f = cols.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 1000) ?: DEFAULT_PERSONAL_FREQUENCY
                    val tag = cols.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: defaultLocaleFor(w)
                    explicitWords[key] = PersonalWord(w, f, tag, isExplicit = true, confirmCount = 1, lastUsedEpochDay = 0L)
                }
                KIND_LEARNED -> {
                    val w = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(w)
                    if (w.isEmpty() || key.isEmpty() || !SensitiveTokenFilter.isLearnable(w)) continue
                    val f = cols.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 1000) ?: DEFAULT_LEARNED_FREQUENCY
                    val tag = normalizeLangBucket(cols.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: defaultLocaleFor(w), w)
                    val confirms = cols.getOrNull(4)?.toIntOrNull()?.coerceIn(1, MAX_CONFIRM_COUNT) ?: LEARNED_COMMIT_THRESHOLD
                    val day = cols.getOrNull(5)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    if (day > maxEpochDay) maxEpochDay = day
                    learnedWords[key] = PersonalWord(w, f, tag, isExplicit = false, confirmCount = confirms, lastUsedEpochDay = day)
                }
                KIND_SHORTCUT -> {
                    val sc = canonical(cols.getOrNull(1).orEmpty())
                    val exp = cols.getOrNull(2).orEmpty()
                    val key = lookupKey(sc)
                    if (sc.isEmpty() || exp.isEmpty() || key.isEmpty()) continue
                    shortcuts[key] = Shortcut(sc, exp)
                }
                KIND_BLOCKED -> {
                    val b = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(b)
                    if (b.isEmpty() || key.isEmpty()) continue
                    blocked[key] = b
                }
                KIND_REJECTION -> {
                    val raw = canonical(cols.getOrNull(1).orEmpty())
                    val rej = canonical(cols.getOrNull(2).orEmpty())
                    val count = cols.getOrNull(3)?.toIntOrNull()?.coerceIn(1, MAX_REJECTION_COUNT) ?: 1
                    if (raw.isEmpty() || rej.isEmpty()) continue
                    rejections[rejectionKey(raw, rej)] = Rejection(raw, rej, count)
                }
                KIND_BIGRAM -> {
                    val prev = canonical(cols.getOrNull(1).orEmpty())
                    val next = canonical(cols.getOrNull(2).orEmpty())
                    val count = cols.getOrNull(3)?.toIntOrNull()?.coerceIn(1, MAX_USER_BIGRAM_COUNT) ?: 1
                    if (prev.isEmpty() || next.isEmpty()) continue
                    bigrams[bigramKey(prev, next)] = UserBigram(prev, next, count)
                }
                KIND_USAGE -> {
                    val w = canonical(cols.getOrNull(1).orEmpty())
                    val key = lookupKey(w)
                    val count = cols.getOrNull(2)?.toIntOrNull()?.coerceIn(1, MAX_USER_WORD_USAGE_COUNT) ?: 1
                    val seq = cols.getOrNull(3)?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L
                    if (w.isEmpty() || key.isEmpty()) continue
                    usages[key] = UserWordUsage(w, count, seq)
                }
                KIND_ROMAN_PREF -> {
                    val rk = lookupKey(cols.getOrNull(1).orEmpty())
                    val target = canonical(cols.getOrNull(2).orEmpty())
                    val targetKey = lookupKey(target)
                    if (rk.isEmpty() || target.isEmpty() || targetKey.isEmpty()) continue
                    val rawVerb = cols.getOrNull(3)?.lowercase()
                    val isVerbatim = rawVerb == "1" || rawVerb == "true"
                    val accepts = cols.getOrNull(4)?.toIntOrNull()?.coerceIn(1, MAX_ROMAN_PREF_COUNT) ?: 1
                    val rejects = cols.getOrNull(5)?.toIntOrNull()?.coerceIn(0, MAX_REJECTION_COUNT) ?: 0
                    val day = cols.getOrNull(6)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    if (day > maxEpochDay) maxEpochDay = day
                    val list = romanPrefs.getOrPut(rk) { ArrayList() }
                    val existingIdx = list.indexOfFirst { lookupKey(it.targetWord) == targetKey }
                    val entry = RomanizedPreference(rk, target, isVerbatim, accepts, rejects, day)
                    if (existingIdx >= 0) list[existingIdx] = entry else list.add(entry)
                }
                else -> {
                    val row = AksharDictionaryLoader.parseTsv(line).firstOrNull() ?: continue
                    val w = canonical(row.word)
                    val key = lookupKey(w)
                    if (w.isEmpty() || key.isEmpty()) continue
                    explicitWords[key] = PersonalWord(
                        word = w,
                        frequency = if (cols.size >= 2) row.frequency.coerceIn(1, 1000) else DEFAULT_PERSONAL_FREQUENCY,
                        localeTag = defaultLocaleFor(w),
                        isExplicit = true,
                        confirmCount = 1,
                        lastUsedEpochDay = 0L,
                    )
                }
            }
            imported++
        }
        update { s ->
            if (imported == 0 && (!replace || s.isEmpty)) return@update s
            val baseWords = if (replace) emptyMap() else s.words
            val baseShortcuts = if (replace) emptyMap() else s.shortcuts
            val baseBlocked = if (replace) emptyMap() else s.blocked
            val baseRejections = if (replace) emptyMap() else s.rejections
            val baseBigrams = if (replace) emptyMap() else s.bigrams
            val baseUsages = if (replace) emptyMap() else s.wordUsages
            val baseSeq = if (replace) 0L else s.usageSeq
            val baseRomanPrefs = if (replace) emptyMap() else s.romanPreferences
            val baseStaging = if (replace) emptyMap() else s.staging

            val mergedBlocked = baseBlocked + blocked
            val mergedWords = LinkedHashMap<String, PersonalWord>(baseWords.size + learnedWords.size + explicitWords.size)
            mergedWords.putAll(baseWords)
            // Apply learned words without downgrading existing explicit words.
            for ((k, lw) in learnedWords) {
                val existing = mergedWords[k]
                if (existing == null || !existing.isExplicit) {
                    mergedWords[k] = lw
                }
            }
            // Explicit words always take precedence over learned words.
            mergedWords.putAll(explicitWords)
            for (k in mergedBlocked.keys) mergedWords.remove(k)
            val boundedWords = enforceLearnedWordCaps(
                words = mergedWords,
                nowEpochDay = maxEpochDay,
                maxLearnedNepali = MAX_LEARNED_NEPALI_WORDS,
                maxLearnedEnglish = MAX_LEARNED_ENGLISH_WORDS,
                protectedKey = null,
            )

            val mergedBigrams = LinkedHashMap<String, UserBigram>(baseBigrams + bigrams)
            while (mergedBigrams.size > MAX_USER_BIGRAMS) {
                val oldestKey = mergedBigrams.keys.first()
                mergedBigrams.remove(oldestKey)
            }
            val mergedUsages = LinkedHashMap<String, UserWordUsage>(baseUsages + usages)
            for (k in mergedBlocked.keys) mergedUsages.remove(k)
            while (mergedUsages.size > MAX_USER_WORD_USAGE) {
                val oldestKey = mergedUsages.keys.first()
                mergedUsages.remove(oldestKey)
            }
            var maxSeq = baseSeq
            for (u in mergedUsages.values) {
                if (u.lastUsedSeq > maxSeq) maxSeq = u.lastUsedSeq
            }

            val mergedPrefs = LinkedHashMap<String, List<RomanizedPreference>>()
            for ((rk, list) in baseRomanPrefs) {
                mergedPrefs[rk] = ArrayList(list)
            }
            for ((rk, incoming) in romanPrefs) {
                val current = ArrayList(mergedPrefs[rk].orEmpty())
                for (pref in incoming) {
                    val tk = lookupKey(pref.targetWord)
                    val idx = current.indexOfFirst { lookupKey(it.targetWord) == tk }
                    if (idx >= 0) current[idx] = pref else current.add(pref)
                }
                while (current.size > MAX_ROMAN_PREFS_PER_INPUT) {
                    val victimIdx = lowestScoringPrefIndex(current, maxEpochDay, protectedTargetKey = null)
                    if (victimIdx < 0) break
                    current.removeAt(victimIdx)
                }
                mergedPrefs[rk] = current
            }
            val unblockedPrefs = removeBlockedFromPreferences(mergedPrefs, mergedBlocked.keys)
            val boundedPrefs = enforceRomanPrefCap(
                prefs = unblockedPrefs,
                nowEpochDay = maxEpochDay,
                maxTotal = MAX_ROMAN_PREFERENCES,
                protectedInputKey = null,
                protectedTargetKey = null,
            )

            val mergedStaging = LinkedHashMap(baseStaging)
            for (k in mergedBlocked.keys) mergedStaging.remove(k)
            for (k in boundedWords.keys) mergedStaging.remove(k)

            Snapshot(
                words = boundedWords,
                shortcuts = baseShortcuts + shortcuts,
                blocked = mergedBlocked,
                rejections = baseRejections + rejections,
                bigrams = mergedBigrams,
                wordUsages = mergedUsages,
                usageSeq = maxSeq,
                romanPreferences = boundedPrefs,
                staging = mergedStaging,
                version = s.version + 1L,
                vocabularyVersion = s.vocabularyVersion + 1L,
            )
        }
        return imported
    }

    companion object {
        const val DEFAULT_PERSONAL_FREQUENCY: Int = 400
        const val DEFAULT_LEARNED_FREQUENCY: Int = 120

        /** Number of rejections after which an auto-correction is no longer auto-applied. */
        const val REJECTION_SUPPRESS_THRESHOLD: Int = 1

        /** Maximum number of locally learned user bigrams kept in memory (LRU eviction). */
        const val MAX_USER_BIGRAMS: Int = 512

        /** Maximum number of locally tracked committed word usages kept in memory (LRU eviction). */
        const val MAX_USER_WORD_USAGE: Int = 1024

        /** Maximum auto-learned Nepali personal words (explicit words are never capped here). */
        const val MAX_LEARNED_NEPALI_WORDS: Int = 2_000

        /** Maximum auto-learned English personal words (explicit words are never capped here). */
        const val MAX_LEARNED_ENGLISH_WORDS: Int = 1_000

        /** Maximum RAM-only staging entries awaiting promotion (FIFO eviction). */
        const val MAX_STAGING_WORDS: Int = 256

        /** Confirmed commits required to promote an unknown word to learned vocabulary. */
        const val LEARNED_COMMIT_THRESHOLD: Int = 3

        /** Explicit candidate taps required to promote an unknown word to learned vocabulary. */
        const val LEARNED_EXPLICIT_TAP_THRESHOLD: Int = 2

        /** Maximum Romanized preference targets kept per normalized input. */
        const val MAX_ROMAN_PREFS_PER_INPUT: Int = 4

        /** Maximum total Romanized preferences across all inputs. */
        const val MAX_ROMAN_PREFERENCES: Int = 1_500

        /** Minimum explicit acceptances required before a Romanized preference becomes active. */
        const val ROMAN_PREF_MIN_ACCEPTS: Int = 2

        /** Minimum Romanized prefix length (both input and loose key) for personal prefix completion. */
        const val MIN_ROMAN_PREFIX_LENGTH: Int = 3

        /** Whole-word Romanized phonetic similarity floor for explicit personal words. */
        const val EXPLICIT_ROMAN_MATCH_MIN_QUALITY: Double = NepaliCoreLexicon.MIN_MATCH_QUALITY

        /** Stricter whole-word Romanized phonetic similarity floor for auto-learned personal words. */
        const val LEARNED_ROMAN_MATCH_MIN_QUALITY: Double = 0.78

        /** Hard cap for [wordUsageBoost] (strictly inside the +0.65 usage / +0.50 English caps). */
        const val MAX_WORD_USAGE_BOOST: Double = 0.45

        /** Consistent explicit picks that make a choice confirmed: it then leads its row. */
        const val CHOICE_CONFIRM_PICKS: Int = 3

        /** A confirmed choice is ahead of every other picked target of its input by at least this. */
        const val CHOICE_CONFIRM_LEAD: Int = 2

        /** Picks counted as evidence for one target. Bounds how many picks a reversal can take. */
        const val CHOICE_EVIDENCE_CAP: Int = 5

        /** How far above the best other candidate a confirmed choice is placed. */
        const val CHOICE_LEAD_MARGIN: Double = 0.5

        /** How far below the word it passed a singly picked word is put back. */
        const val CHOICE_SINGLE_PICK_GAP: Double = 0.01

        /**
         * `true` when the case-folded Romanized input [folded] may key a choice: whatever
         * [SensitiveTokenFilter.isLearnable] accepts, and also one or two plain Latin letters
         * (`ma`, `ho`, `ko`), which that filter refuses as vocabulary and which are the most
         * ambiguous inputs of all. Nothing with a digit, a sign or another script passes.
         */
        internal fun isChoiceInput(folded: String): Boolean =
            SensitiveTokenFilter.isLearnable(folded) || isShortLatinWord(folded)

        private fun isShortLatinWord(text: String): Boolean =
            text.length in 1..2 && text.all { it in 'a'..'z' || it in 'A'..'Z' }

        /**
         * `true` when [word] may be kept as the target of a Romanized choice: whatever
         * [SensitiveTokenFilter.isLearnable] accepts, a typed word of one or two Latin letters, and
         * a Devanagari word of a single letter with its vowel signs (`म`, `छ`, `हो`, `छौं`). The
         * filter refuses those as new vocabulary, but as a target they are a candidate the engine
         * offered for ordinary typed letters, they cannot be a code, a number or an address, and
         * they are the words typed most often.
         */
        internal fun isChoiceTarget(word: String): Boolean {
            if (SensitiveTokenFilter.isLearnable(word)) return true
            val trimmed = word.trim()
            if (isShortLatinWord(trimmed)) return true
            if (trimmed.isEmpty() || trimmed.length > MAX_SHORT_CHOICE_TARGET_LENGTH) return false
            var letters = 0
            for (c in trimmed) {
                when {
                    DevanagariScript.isConsonant(c) || DevanagariScript.isIndependentVowel(c) -> letters++
                    DevanagariScript.isCombiningMark(c) -> if (letters == 0) return false
                    else -> return false
                }
            }
            return letters == 1
        }

        private const val MAX_SHORT_CHOICE_TARGET_LENGTH: Int = 4

        /** Net explicit picks of [pref] as choice evidence: none when rejected, at most the cap. */
        internal fun choiceEvidence(pref: RomanizedPreference): Int =
            pref.netAccepts.coerceIn(0, CHOICE_EVIDENCE_CAP)

        /** Hard cap for [romanizedPreferenceBoost]. */
        const val MAX_ROMAN_PREF_BOOST: Double = 1.15

        /** Near-tie breaker boost for a single unrejected explicit Romanized pick. */
        const val ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK: Double = 0.20

        /** Age in days after which untouched learned words decay by [DECAY_FACTOR]. */
        const val LEARNED_WORD_DECAY_AGE_DAYS: Long = 30L

        /** Age in days after which untouched Romanized preferences decay by [DECAY_FACTOR]. */
        const val ROMAN_PREF_DECAY_AGE_DAYS: Long = 90L

        /** Multiplicative decay factor applied to stale learned words and preferences (floor 1). */
        const val DECAY_FACTOR: Double = 0.85

        const val TSV_HEADER: String = "# akshar-user-lexicon v1"

        private const val MAX_USER_BIGRAM_COUNT: Int = 10_000
        private const val MAX_USER_WORD_USAGE_COUNT: Int = 100_000
        private const val MAX_CONFIRM_COUNT: Int = 10_000
        private const val MAX_ROMAN_PREF_COUNT: Int = 10_000
        private const val MAX_REJECTION_COUNT: Int = 1_000
        private const val MAX_LEARNED_FREQUENCY: Int = 600
        private const val LEARNED_FREQUENCY_STEP: Int = 20

        private const val USAGE_FREQ_WEIGHT: Double = 0.30
        private const val USAGE_RECENCY_WEIGHT: Double = 0.15

        private const val ROMAN_PREF_BASE_BOOST: Double = 0.45
        private const val ROMAN_PREF_LOG_SCALE: Double = 0.35

        private const val WORD_EVICTION_AGE_RATE: Double = 0.02
        private const val PREF_EVICTION_AGE_RATE: Double = 0.015

        private const val KIND_WORD = "word"
        private const val KIND_LEARNED = "learned"
        private const val KIND_SHORTCUT = "shortcut"
        private const val KIND_BLOCKED = "blocked"
        private const val KIND_REJECTION = "rejection"
        private const val KIND_BIGRAM = "bigram"
        private const val KIND_USAGE = "usage"
        private const val KIND_ROMAN_PREF = "roman_pref"

        /**
         * Pure decay helper: decays untouched learned words (age > 30 days) and Romanized
         * preferences (age > 90 days) by [DECAY_FACTOR] (floor 1). Explicit words are never touched.
         * Returns the exact same [snapshot] if no entry changed.
         */
        fun decaySnapshot(snapshot: Snapshot, nowEpochDay: Long): Snapshot {
            var anyChanged = false

            val nextWords = LinkedHashMap<String, PersonalWord>(snapshot.words.size)
            for ((k, w) in snapshot.words) {
                if (!w.isExplicit && nowEpochDay - w.lastUsedEpochDay > LEARNED_WORD_DECAY_AGE_DAYS) {
                    val decayedFreq = maxOf(1, (w.frequency * DECAY_FACTOR).toInt())
                    if (decayedFreq != w.frequency) {
                        nextWords[k] = w.copy(frequency = decayedFreq)
                        anyChanged = true
                    } else {
                        nextWords[k] = w
                    }
                } else {
                    nextWords[k] = w
                }
            }

            val nextPrefs = LinkedHashMap<String, List<RomanizedPreference>>(snapshot.romanPreferences.size)
            for ((rk, list) in snapshot.romanPreferences) {
                var listChanged = false
                val updated = ArrayList<RomanizedPreference>(list.size)
                for (p in list) {
                    if (nowEpochDay - p.lastUsedEpochDay > ROMAN_PREF_DECAY_AGE_DAYS) {
                        val decayedAccept = maxOf(1, (p.acceptCount * DECAY_FACTOR).toInt())
                        if (decayedAccept != p.acceptCount) {
                            updated.add(p.copy(acceptCount = decayedAccept))
                            listChanged = true
                            anyChanged = true
                        } else {
                            updated.add(p)
                        }
                    } else {
                        updated.add(p)
                    }
                }
                nextPrefs[rk] = if (listChanged) updated else list
            }

            return if (!anyChanged) {
                snapshot
            } else {
                snapshot.copy(words = nextWords, romanPreferences = nextPrefs)
            }
        }

        /**
         * Pure eviction helper: trims learned Nepali words, learned English words, and Romanized
         * preferences to their caps by removing the lowest recency-weighted entries. Explicit
         * personal words are never evicted. Returns the exact same [snapshot] if already under caps.
         */
        fun evictOverCap(
            snapshot: Snapshot,
            nowEpochDay: Long,
            maxLearnedNepali: Int = MAX_LEARNED_NEPALI_WORDS,
            maxLearnedEnglish: Int = MAX_LEARNED_ENGLISH_WORDS,
            maxRomanPreferences: Int = MAX_ROMAN_PREFERENCES,
        ): Snapshot {
            val boundedWords = enforceLearnedWordCaps(
                words = snapshot.words,
                nowEpochDay = nowEpochDay,
                maxLearnedNepali = maxLearnedNepali.coerceAtLeast(0),
                maxLearnedEnglish = maxLearnedEnglish.coerceAtLeast(0),
                protectedKey = null,
            )
            val boundedPrefs = enforceRomanPrefCap(
                prefs = snapshot.romanPreferences,
                nowEpochDay = nowEpochDay,
                maxTotal = maxRomanPreferences.coerceAtLeast(0),
                protectedInputKey = null,
                protectedTargetKey = null,
            )
            return if (boundedWords === snapshot.words && boundedPrefs === snapshot.romanPreferences) {
                snapshot
            } else {
                snapshot.copy(words = boundedWords, romanPreferences = boundedPrefs)
            }
        }

        /** Canonical display form: trimmed, Devanagari normalized, orphan joiners stripped. */
        internal fun canonical(word: String): String = PersonalizationNormalizer.normalizeDisplay(word)

        /** Case-insensitive deduplication key unifying nukta, combining marks, and eyelash-ra. */
        internal fun lookupKey(word: String): String = PersonalizationNormalizer.lookupKey(word)

        private fun rejectionKey(raw: String, rejected: String): String = lookupKey(raw) + "\u0000" + lookupKey(rejected)

        private fun bigramKey(previous: String, next: String): String = lookupKey(previous) + "\u0000" + lookupKey(next)

        private fun normalizeLangBucket(localeTag: String, word: String): String {
            val lower = localeTag.trim().lowercase()
            return when {
                lower == "ne" || lower.startsWith("ne_") || lower.startsWith("ne-") -> "ne"
                lower == "en" || lower.startsWith("en_") || lower.startsWith("en-") -> "en"
                DevanagariUnicodeComposer.containsDevanagari(word) -> "ne"
                else -> "en"
            }
        }

        private fun wordRetentionScore(word: PersonalWord, nowEpochDay: Long): Double {
            val ageDays = (nowEpochDay - word.lastUsedEpochDay).coerceAtLeast(0L).toDouble()
            return word.frequency.toDouble() * exp(-WORD_EVICTION_AGE_RATE * ageDays)
        }

        private fun romanPrefRetentionScore(pref: RomanizedPreference, nowEpochDay: Long): Double {
            val ageDays = (nowEpochDay - pref.lastUsedEpochDay).coerceAtLeast(0L).toDouble()
            val net = pref.netAccepts
            return if (net > 0) {
                net.toDouble() * exp(-PREF_EVICTION_AGE_RATE * ageDays)
            } else {
                net.toDouble() - 0.01 * ageDays
            }
        }

        private fun enforceLearnedWordCaps(
            words: Map<String, PersonalWord>,
            nowEpochDay: Long,
            maxLearnedNepali: Int,
            maxLearnedEnglish: Int,
            protectedKey: String?,
        ): Map<String, PersonalWord> {
            val learnedNe = ArrayList<Pair<String, PersonalWord>>()
            val learnedEn = ArrayList<Pair<String, PersonalWord>>()
            for ((k, w) in words) {
                if (w.isExplicit) continue
                if (normalizeLangBucket(w.localeTag, w.word) == "ne") {
                    learnedNe.add(k to w)
                } else {
                    learnedEn.add(k to w)
                }
            }
            if (learnedNe.size <= maxLearnedNepali && learnedEn.size <= maxLearnedEnglish) {
                return words
            }
            val victims = HashSet<String>()
            fun collectVictims(bucket: List<Pair<String, PersonalWord>>, cap: Int) {
                val excess = bucket.size - cap
                if (excess <= 0) return
                val sorted = bucket
                    .filter { it.first != protectedKey }
                    .sortedWith(
                        compareBy<Pair<String, PersonalWord>> { wordRetentionScore(it.second, nowEpochDay) }
                            .thenBy { it.second.lastUsedEpochDay }
                            .thenBy { it.first },
                    )
                for (i in 0 until minOf(excess, sorted.size)) {
                    victims.add(sorted[i].first)
                }
            }
            collectVictims(learnedNe, maxLearnedNepali)
            collectVictims(learnedEn, maxLearnedEnglish)
            if (victims.isEmpty()) return words
            val result = LinkedHashMap<String, PersonalWord>(words.size - victims.size)
            for ((k, w) in words) {
                if (k !in victims) result[k] = w
            }
            return result
        }

        private fun lowestScoringPrefIndex(
            list: List<RomanizedPreference>,
            nowEpochDay: Long,
            protectedTargetKey: String?,
        ): Int {
            var bestIdx = -1
            var bestScore = Double.POSITIVE_INFINITY
            var bestDay = Long.MAX_VALUE
            var bestTarget = ""
            for (i in list.indices) {
                val pref = list[i]
                if (protectedTargetKey != null && lookupKey(pref.targetWord) == protectedTargetKey) continue
                val score = romanPrefRetentionScore(pref, nowEpochDay)
                val isLower = bestIdx < 0 ||
                    score < bestScore ||
                    (score == bestScore && pref.lastUsedEpochDay < bestDay) ||
                    (score == bestScore && pref.lastUsedEpochDay == bestDay && pref.targetWord < bestTarget)
                if (isLower) {
                    bestIdx = i
                    bestScore = score
                    bestDay = pref.lastUsedEpochDay
                    bestTarget = pref.targetWord
                }
            }
            return bestIdx
        }

        private fun enforceRomanPrefCap(
            prefs: Map<String, List<RomanizedPreference>>,
            nowEpochDay: Long,
            maxTotal: Int,
            protectedInputKey: String?,
            protectedTargetKey: String?,
        ): Map<String, List<RomanizedPreference>> {
            var total = 0
            for (list in prefs.values) total += list.size
            if (total <= maxTotal) return prefs

            val excess = total - maxTotal
            val all = ArrayList<Triple<String, String, RomanizedPreference>>(total)
            for ((rk, list) in prefs) {
                for (p in list) {
                    val tk = lookupKey(p.targetWord)
                    if (rk == protectedInputKey && tk == protectedTargetKey) continue
                    all.add(Triple(rk, tk, p))
                }
            }
            all.sortWith(
                compareBy<Triple<String, String, RomanizedPreference>> { romanPrefRetentionScore(it.third, nowEpochDay) }
                    .thenBy { it.third.lastUsedEpochDay }
                    .thenBy { it.first }
                    .thenBy { it.second },
            )
            val victims = HashSet<Pair<String, String>>()
            for (i in 0 until minOf(excess, all.size)) {
                victims.add(all[i].first to all[i].second)
            }
            if (victims.isEmpty()) return prefs
            val result = LinkedHashMap<String, List<RomanizedPreference>>(prefs.size)
            for ((rk, list) in prefs) {
                val kept = list.filter { (rk to lookupKey(it.targetWord)) !in victims }
                if (kept.isNotEmpty()) result[rk] = kept
            }
            return result
        }

        private fun removeBlockedFromPreferences(
            prefs: Map<String, List<RomanizedPreference>>,
            blockedKeys: Set<String>,
        ): Map<String, List<RomanizedPreference>> {
            if (prefs.isEmpty() || blockedKeys.isEmpty()) return prefs
            var changed = false
            val result = LinkedHashMap<String, List<RomanizedPreference>>(prefs.size)
            for ((rk, list) in prefs) {
                val kept = list.filter { lookupKey(it.targetWord) !in blockedKeys }
                if (kept.size != list.size) changed = true
                if (kept.isNotEmpty()) result[rk] = kept
            }
            return if (changed) result else prefs
        }

        private fun appendWordUsage(
            existing: Map<String, UserWordUsage>,
            currentSeq: Long,
            key: String,
            display: String,
        ): Pair<Map<String, UserWordUsage>, Long> {
            val old = existing[key]
            val nextCount = ((old?.count ?: 0) + 1).coerceAtMost(MAX_USER_WORD_USAGE_COUNT)
            val nextSeq = currentSeq + 1L
            val updated = LinkedHashMap<String, UserWordUsage>(minOf(existing.size + 1, MAX_USER_WORD_USAGE + 1))
            for ((k, v) in existing) {
                if (k != key) updated[k] = v
            }
            updated[key] = UserWordUsage(display, nextCount, nextSeq)
            while (updated.size > MAX_USER_WORD_USAGE) {
                val oldestKey = updated.keys.first()
                updated.remove(oldestKey)
            }
            return updated to nextSeq
        }

        private fun countToBigramWeight(count: Int): Int = when {
            count <= 0 -> 0
            count == 1 -> 30
            count == 2 -> 50
            count == 3 -> 65
            count == 4 -> 75
            else -> minOf(100, 75 + (count - 4) * 5)
        }

        private fun defaultLocaleFor(word: String): String =
            if (DevanagariUnicodeComposer.containsDevanagari(word)) "ne" else "en"

        private fun escape(value: String): String {
            if (value.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return value
            val sb = StringBuilder(value.length + 8)
            for (c in value) {
                when (c) {
                    '\\' -> sb.append("\\\\")
                    '\t' -> sb.append("\\t")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun unescape(value: String): String {
            if ('\\' !in value) return value
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        '\\' -> sb.append('\\')
                        else -> sb.append(c).append(value[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}

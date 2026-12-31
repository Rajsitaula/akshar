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

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Pure-Kotlin English word engine for the bilingual (Nepali–English) keyboard: prefix completion,
 * bigram next-word prediction and **conservative** auto-correction.
 *
 * Word data comes from loaded `akshar_en_v1.tsv` rows (SCOWL-derived, see [AksharDictionaryLoader]).
 * When no Latin rows are given, a small built-in everyday-English starter list (~400 words) is used
 * so the engine is useful offline. Personal words, shortcuts, blocked words and rejected corrections
 * come from an optional [UserLexiconOverlay] passed to [suggest].
 *
 * Words are kept in a sorted array of lower-case keys: prefix queries are binary searches and the
 * memory footprint is a few arrays, suitable for iOS keyboard extensions.
 *
 * Auto-correction only fires (`isAutoCommit = true`) when *all* of these hold: auto-correct is
 * enabled; the typed token is at least 3 letters, all lower-case (capitalized unknown tokens are
 * treated as possible proper nouns), not a known or personal word and not the beginning of a longer
 * known word; the best correction costs at most one cheap edit (transposition, doubled letter,
 * neighbouring QWERTY key) or one ordinary edit for tokens of 5+ letters; it is reasonably frequent
 * and clearly better than the runner-up; it is not blocked, not possibly offensive (unless allowed)
 * and the user has not rejected it before.
 */
class EnglishWordEngine private constructor(
    private val keys: Array<String>,
    private val display: Array<String>,
    private val freqs: IntArray,
    private val flagBits: IntArray,
    private val hasLowercaseForm: BooleanArray,
    private val charMasks: IntArray,
    private val bigramsByPrevious: Map<String, Map<String, Int>>,
    /** `true` when no external Latin rows were supplied and the built-in starter list is in use. */
    val usesBuiltInStarter: Boolean,
    /** Names with a capital inside, which Romanized typing leaves as typed. */
    val names: MixedCaseNames,
) {

    private constructor(b: Built) : this(
        keys = b.keys,
        display = b.display,
        freqs = b.freqs,
        flagBits = b.flagBits,
        hasLowercaseForm = b.hasLowercaseForm,
        charMasks = b.charMasks,
        bigramsByPrevious = b.bigramsByPrevious,
        usesBuiltInStarter = b.usesBuiltInStarter,
        names = b.names,
    )

    constructor(
        rows: List<DictionaryRow> = emptyList(),
        bigrams: List<NepaliCoreLexicon.Bigram> = emptyList(),
        names: MixedCaseNames = MixedCaseNames.EMPTY,
    ) : this(buildFromRows(rows, bigrams, names))

    private class Built(
        val keys: Array<String>,
        val display: Array<String>,
        val freqs: IntArray,
        val flagBits: IntArray,
        val hasLowercaseForm: BooleanArray,
        val charMasks: IntArray,
        val bigramsByPrevious: Map<String, Map<String, Int>>,
        val usesBuiltInStarter: Boolean,
        val names: MixedCaseNames,
    )

    /** Start/end indices in [keys] per first ASCII letter (`'a'..'z'`), bounding binary search and scans. */
    private val firstLetterBounds: IntArray = buildFirstLetterBounds(keys)

    val size: Int get() = keys.size

    private fun indexOf(lowerKey: String): Int {
        if (lowerKey.isEmpty()) return -1
        val b = lowerKey[0].code - 'a'.code
        if (b !in 0..25) return -1
        var lo = firstLetterBounds[b]
        var hi = firstLetterBounds[b + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = keys[mid].compareTo(lowerKey)
            if (cmp < 0) {
                lo = mid + 1
            } else if (cmp > 0) {
                hi = mid - 1
            } else {
                return mid
            }
        }
        return -1
    }

    private fun indexOfChars(buf: CharArray, len: Int): Int {
        if (len <= 0) return -1
        val b = buf[0].code - 'a'.code
        if (b !in 0..25) return -1
        var lo = firstLetterBounds[b]
        var hi = firstLetterBounds[b + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareStringToChars(keys[mid], buf, len)
            if (cmp < 0) {
                lo = mid + 1
            } else if (cmp > 0) {
                hi = mid - 1
            } else {
                return mid
            }
        }
        return -1
    }

    private fun lowerBoundInBucket(lowerKey: String): Int {
        val b = lowerKey[0].code - 'a'.code
        if (b !in 0..25) return keys.size
        var lo = firstLetterBounds[b]
        var hi = firstLetterBounds[b + 1]
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid] < lowerKey) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * `true` when [word] is a dictionary word. Lower-case input only matches words that have a
     * lower-case form (so `jane` is not taken for the name `Jane`); capitalized input matches either.
     */
    fun isKnownEnglishWord(word: String): Boolean {
        val w = word.trim()
        if (w.isEmpty()) return false
        val i = indexOf(w.lowercase())
        if (i < 0) return false
        return hasLowercaseForm[i] || w[0].isUpperCase()
    }

    fun frequencyOf(word: String): Int {
        val i = indexOf(word.trim().lowercase())
        return if (i < 0) 0 else freqs[i]
    }

    fun isPossiblyOffensive(word: String): Boolean {
        val i = indexOf(word.trim().lowercase())
        return i >= 0 && (flagBits[i] and DictionaryRow.FLAG_POSSIBLY_OFFENSIVE) != 0
    }

    private fun isTopWordCandidate(i: Int, allowPossiblyOffensive: Boolean): Boolean {
        if (!allowPossiblyOffensive && (flagBits[i] and DictionaryRow.FLAG_POSSIBLY_OFFENSIVE) != 0) return false
        val key = keys[i]
        if (key.length !in 2..20) return false
        for (j in 0 until key.length) {
            if (key[j] !in 'a'..'z') return false
        }
        return true
    }

    /**
     * Returns up to [limit] highest-frequency non-offensive lowercase ASCII words (`a..z`, length
     * `2..20`) with normalized weights in `0.05..1.0` for offline English and bilingual swipe typing.
     */
    fun topWords(limit: Int = 20_000, allowPossiblyOffensive: Boolean = false): List<Pair<String, Double>> {
        if (limit <= 0 || keys.isEmpty()) return emptyList()
        val counts = IntArray(1001)
        var totalValid = 0
        for (i in keys.indices) {
            if (!isTopWordCandidate(i, allowPossiblyOffensive)) continue
            counts[freqs[i].coerceIn(1, 1000)]++
            totalValid++
        }
        if (totalValid == 0) return emptyList()
        val cap = minOf(limit, totalValid)
        var remaining = cap
        var minFreq = 1000
        while (minFreq > 1 && remaining > counts[minFreq]) {
            remaining -= counts[minFreq]
            minFreq--
        }
        val offsets = IntArray(1001)
        var cursor = 0
        for (f in 1000 downTo minFreq) {
            offsets[f] = cursor
            cursor += if (f > minFreq) counts[f] else remaining
        }
        // `keys` is sorted ascending, so scanning `i` ascending preserves lexicographic order for ties.
        val selected = IntArray(cap)
        var tiesLeft = remaining
        for (i in keys.indices) {
            if (!isTopWordCandidate(i, allowPossiblyOffensive)) continue
            val f = freqs[i].coerceIn(1, 1000)
            if (f > minFreq) {
                selected[offsets[f]++] = i
            } else if (f == minFreq && tiesLeft > 0) {
                selected[offsets[f]++] = i
                tiesLeft--
            }
        }
        val out = ArrayList<Pair<String, Double>>(cap)
        for (idx in 0 until cap) {
            val i = selected[idx]
            val weight = (freqs[i].coerceIn(1, 1000) / 1000.0).coerceIn(0.05, 1.0)
            out.add(keys[i] to weight)
        }
        return out
    }

    /** Dictionary words starting with [prefix] (case-insensitive), most frequent first, in display form. */
    fun wordsWithPrefix(prefix: String, limit: Int = 8, allowPossiblyOffensive: Boolean = false): List<String> {
        val indices = prefixIndices(prefix.trim().lowercase(), limit, allowPossiblyOffensive, null)
        if (indices.isEmpty()) return emptyList()
        val out = ArrayList<String>(indices.size)
        for (idx in indices) out.add(display[idx])
        return out
    }

    private fun prefixIndices(
        lowerPrefix: String,
        limit: Int,
        allowOffensive: Boolean,
        overlay: UserLexiconOverlay?,
    ): IntArray {
        if (lowerPrefix.isEmpty() || limit <= 0) return EMPTY_INT_ARRAY
        val b = lowerPrefix[0].code - 'a'.code
        if (b !in 0..25) return EMPTY_INT_ARRAY
        val bucketEnd = firstLetterBounds[b + 1]
        val from = lowerBoundInBucket(lowerPrefix)
        val best = IntArray(limit)
        var size = 0
        var i = from
        while (i < bucketEnd && keys[i].startsWith(lowerPrefix)) {
            val freq = freqs[i]
            if (size < limit || freq > freqs[best[size - 1]]) {
                if (allowed(i, allowOffensive, overlay)) {
                    var pos = if (size < limit) size else limit - 1
                    while (pos > 0 && freqs[best[pos - 1]] < freq) {
                        best[pos] = best[pos - 1]
                        pos--
                    }
                    best[pos] = i
                    if (size < limit) size++
                }
            }
            i++
        }
        return if (size == limit) best else best.copyOf(size)
    }

    private fun allowed(i: Int, allowOffensive: Boolean, overlay: UserLexiconOverlay?): Boolean {
        if (!allowOffensive && (flagBits[i] and DictionaryRow.FLAG_POSSIBLY_OFFENSIVE) != 0) return false
        return overlay == null || !overlay.isBlocked(keys[i])
    }

    /**
     * `true` when a longer lower-case dictionary word starts with [lowerToken] (the user may still be
     * typing it). Proper nouns are ignored, so `teh` is still corrected despite `Tehran`.
     */
    private fun isProperPrefixOfKnownWord(lowerToken: String, allowOffensive: Boolean, overlay: UserLexiconOverlay?): Boolean {
        if (lowerToken.isEmpty()) return false
        val b = lowerToken[0].code - 'a'.code
        if (b !in 0..25) return false
        val bucketEnd = firstLetterBounds[b + 1]
        var i = lowerBoundInBucket(lowerToken)
        while (i < bucketEnd && keys[i].startsWith(lowerToken)) {
            if (keys[i].length > lowerToken.length && hasLowercaseForm[i] && allowed(i, allowOffensive, overlay)) return true
            i++
        }
        return false
    }

    fun bigramWeight(previous: String, next: String): Int =
        bigramsByPrevious[previous.trim().lowercase()]?.get(next.trim().lowercase()) ?: 0

    /** Words that typically follow [previousWord], strongest first. */
    fun predictNextWords(
        previousWord: String,
        maxCandidates: Int = 5,
        allowPossiblyOffensive: Boolean = false,
        overlay: UserLexiconOverlay? = null,
    ): List<TransliterationCandidate> {
        if (maxCandidates <= 0) return emptyList()
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val m = bigramsByPrevious[previousWord.trim().lowercase()] ?: return emptyList()
        val next = m.entries.filter { (w, _) ->
            val i = indexOf(w)
            (i < 0 || allowed(i, allowPossiblyOffensive, activeOverlay)) && activeOverlay?.isBlocked(w) != true
        }.sortedWith(
            Comparator { a, b ->
                val vCmp = b.value.compareTo(a.value)
                if (vCmp != 0) vCmp else frequencyOf(b.key).compareTo(frequencyOf(a.key))
            },
        ).take(maxCandidates)
        val total = next.sumOf { it.value }.toDouble()
        return next.map { (w, weight) ->
            val i = indexOf(w)
            TransliterationCandidate(if (i >= 0) display[i] else w, if (total > 0) weight / total else 0.0, isAutoCommit = false)
        }
    }

    /** A correction candidate with its weighted edit cost. */
    internal data class Correction(val index: Int, val cost: Double)

    /** Dictionary words within a small weighted edit distance of [lowerToken], cheapest first. */
    internal fun corrections(
        lowerToken: String,
        maxCost: Double,
        allowOffensive: Boolean,
        overlay: UserLexiconOverlay?,
    ): List<Correction> {
        var foundIds = IntArray(16)
        var foundCount = 0
        var firstCost = 0.0
        var found: HashMap<Int, Double>? = null
        val n = lowerToken.length
        var buf0 = DoubleArray(n + 4)
        var buf1 = DoubleArray(n + 4)
        var buf2 = DoubleArray(n + 4)
        fun consider(i: Int) {
            if (i < 0 || keys[i] == lowerToken) return
            for (k in 0 until foundCount) {
                if (foundIds[k] == i) return
            }
            if (!allowed(i, allowOffensive, overlay)) return
            val w = keys[i]
            val needed = w.length + 1
            if (needed > buf0.size) {
                buf0 = DoubleArray(needed)
                buf1 = DoubleArray(needed)
                buf2 = DoubleArray(needed)
            }
            val d = costWithScratch(lowerToken, w, maxCost, buf0, buf1, buf2)
            if (d <= maxCost) {
                if (foundCount == foundIds.size) foundIds = foundIds.copyOf(foundIds.size * 2)
                foundIds[foundCount] = i
                if (foundCount == 0) {
                    firstCost = d
                } else {
                    val map = found ?: HashMap<Int, Double>().also {
                        it[foundIds[0]] = firstCost
                        found = it
                    }
                    map[i] = d
                }
                foundCount++
            }
        }
        // 1. All single edits (catches first-letter errors cheaply via zero-alloc CharArray binary search).
        if (n > 1) {
            val delBuf = CharArray(n - 1)
            for (p in 0 until n) {
                for (k in 0 until p) delBuf[k] = lowerToken[k]
                for (k in p + 1 until n) delBuf[k - 1] = lowerToken[k]
                consider(indexOfChars(delBuf, n - 1))
            }
        }
        val swapBuf = lowerToken.toCharArray()
        for (p in 0 until n - 1) {
            val a = swapBuf[p]
            val b = swapBuf[p + 1]
            if (a != b) {
                swapBuf[p] = b
                swapBuf[p + 1] = a
                consider(indexOfChars(swapBuf, n))
                swapBuf[p] = a
                swapBuf[p + 1] = b
            }
        }
        val insBuf = CharArray(n + 1)
        for (p in 0..n) {
            for (k in 0 until p) insBuf[k] = lowerToken[k]
            for (k in p until n) insBuf[k + 1] = lowerToken[k]
            for (ch in 'a'..'z') {
                insBuf[p] = ch
                consider(indexOfChars(insBuf, n + 1))
            }
        }
        val subBuf = lowerToken.toCharArray()
        for (p in 0 until n) {
            val orig = subBuf[p]
            for (ch in 'a'..'z') {
                if (ch != orig) {
                    subBuf[p] = ch
                    consider(indexOfChars(subBuf, n))
                }
            }
            subBuf[p] = orig
        }
        // 2. Longer tokens: bounded scan of words sharing the first letter (two edits allowed).
        // Exact lower-bound bitmask prefilter: every distinct ASCII letter missing on either side
        // costs at least MIN_EDIT_COST (0.6) to insert/delete/substitute, so > maxCost / 0.6
        // distinct missing letters can never pass the cost threshold.
        if (n >= 5 && maxCost > 1.0) {
            val b = lowerToken[0].code - 'a'.code
            if (b in 0..25) {
                val tokenMask = asciiCharMask(lowerToken)
                val maxDistinctDiff = (maxCost / MIN_EDIT_COST + 1e-9).toInt()
                val minLen = n - 2
                val maxLen = n + 2
                val bucketEnd = firstLetterBounds[b + 1]
                for (i in firstLetterBounds[b] until bucketEnd) {
                    val len = keys[i].length
                    if (len in minLen..maxLen) {
                        val m = charMasks[i]
                        if ((tokenMask and m.inv()).countOneBits() <= maxDistinctDiff &&
                            (m and tokenMask.inv()).countOneBits() <= maxDistinctDiff
                        ) {
                            consider(i)
                        }
                    }
                }
            }
        }
        if (foundCount == 0) return emptyList()
        if (foundCount == 1) return listOf(Correction(foundIds[0], firstCost))
        val map = found!!
        val list = ArrayList<Correction>(map.size)
        for ((idx, cost) in map) list.add(Correction(idx, cost))
        list.sortWith(
            Comparator { a, b ->
                val cCmp = a.cost.compareTo(b.cost)
                if (cCmp != 0) cCmp else freqs[b.index].compareTo(freqs[a.index])
            },
        )
        return list
    }

    /**
     * Suggestions for the word being typed.
     *
     * - blank [composing]: next-word predictions after [previousWord];
     * - otherwise: the typed word verbatim, prefix completions, personal words and spelling
     *   corrections, plus the shortcut expansion of [overlay] (first, never auto-committed).
     *
     * At most one candidate has `isAutoCommit = true`, and only under the conservative rules described
     * on [EnglishWordEngine].
     */
    fun suggest(
        composing: String,
        previousWord: String? = null,
        maxCandidates: Int = 5,
        allowPossiblyOffensive: Boolean = false,
        autocorrectEnabled: Boolean = true,
        overlay: UserLexiconOverlay? = null,
    ): List<TransliterationCandidate> {
        if (maxCandidates <= 0) return emptyList()
        val activeOverlay = overlay?.takeIf { it.snapshot.hasActiveOverlayData }
        val token = composing.trim()
        val previous = previousWord?.trim()?.takeIf { it.isNotEmpty() }
        if (token.isEmpty()) {
            return if (previous != null) predictNextWords(previous, maxCandidates, allowPossiblyOffensive, activeOverlay) else emptyList()
        }
        val expansion = activeOverlay?.expansionFor(token)
        val head = ArrayList<TransliterationCandidate>()
        if (expansion != null) head.add(TransliterationCandidate(expansion, 1.0, isAutoCommit = false))
        if (!isWordToken(token)) {
            head.add(TransliterationCandidate(token, 1.0, isAutoCommit = false, isVerbatim = true))
            return head.take(maxCandidates)
        }

        val lower = token.lowercase()
        // Both explicit and learned personal words are valid words and never auto-corrected away.
        val isPersonal = activeOverlay?.isPersonalWord(token) == true
        val known = isKnownEnglishWord(token) || isPersonal
        val scores = LinkedHashMap<String, Double>()
        fun offer(word: String, score: Double) {
            if (word.lowercase() == lower) return
            if (activeOverlay != null && activeOverlay.isBlocked(word)) return
            val old = scores[word]
            if (old == null || score > old) scores[word] = score
        }
        fun bigramBoost(word: String): Double {
            if (previous == null) return 0.0
            val w = bigramWeight(previous, word)
            return if (w > 0) 1.0 + w / 100.0 else 0.0
        }

        for (i in prefixIndices(lower, PREFIX_POOL, allowPossiblyOffensive, activeOverlay)) {
            val w = applyCase(token, display[i])
            val usageBoost = activeOverlay?.wordUsageBoost(keys[i])?.coerceAtMost(MAX_USAGE_BOOST) ?: 0.0
            offer(w, 1.0 + 1.5 * frequencyNorm(freqs[i]) + bigramBoost(keys[i]) + usageBoost)
        }
        activeOverlay?.personalWordsWithPrefix(token, limit = PREFIX_POOL)?.forEach { p ->
            if (!DevanagariUnicodeComposer.containsDevanagari(p.word)) {
                val personalBoost = if (p.isExplicit) EXPLICIT_PERSONAL_BOOST else LEARNED_PERSONAL_BOOST
                val usageBoost = activeOverlay.wordUsageBoost(p.word).coerceAtMost(MAX_USAGE_BOOST)
                val totalPersonalBoost = (personalBoost + usageBoost).coerceAtMost(MAX_TOTAL_PERSONAL_BOOST)
                offer(applyCase(token, p.word), 1.0 + 1.5 * frequencyNorm(p.frequency) + bigramBoost(p.word) + totalPersonalBoost)
            }
        }

        // Autocorrect targets come exclusively from static dictionary entries (learned English
        // words may be suggested above, but are never used as autocorrect targets).
        var autoCorrection: String? = null
        if (!known && lower.length >= 2) {
            val maxCost = if (lower.length >= 5) 2.0 else 1.0
            val corr = corrections(lower, maxCost, allowPossiblyOffensive, activeOverlay)
            var bestScore = Double.NEGATIVE_INFINITY
            var secondScore = Double.NEGATIVE_INFINITY
            var best: Correction? = null
            for (c in corr.take(CORRECTION_POOL)) {
                val w = applyCase(token, display[c.index])
                val usageBoost = activeOverlay?.wordUsageBoost(keys[c.index])?.coerceAtMost(MAX_USAGE_BOOST) ?: 0.0
                var s = 2.6 - 1.6 * c.cost + 1.2 * frequencyNorm(freqs[c.index]) + bigramBoost(keys[c.index]) + usageBoost
                if (activeOverlay != null && activeOverlay.isCorrectionSuppressed(token, w)) s -= 0.8
                offer(w, s)
                if (s > bestScore) {
                    secondScore = bestScore
                    bestScore = s
                    best = c
                } else if (s > secondScore) {
                    secondScore = s
                }
            }
            if (best != null && autocorrectEnabled) {
                val target = applyCase(token, display[best.index])
                val costOk = best.cost <= CHEAP_EDIT_COST || (lower.length >= 5 && best.cost <= 1.0)
                val eligible = lower.length >= MIN_AUTOCORRECT_LENGTH &&
                    token == lower &&
                    costOk &&
                    freqs[best.index] >= MIN_AUTOCORRECT_FREQUENCY &&
                    bestScore - secondScore >= MIN_AUTOCORRECT_MARGIN &&
                    !isProperPrefixOfKnownWord(lower, allowPossiblyOffensive, activeOverlay) &&
                    activeOverlay?.isCorrectionSuppressed(token, target) != true
                if (eligible) autoCorrection = target
            }
        }

        val verbatimScore = when {
            known -> 5.0 + frequencyNorm(frequencyOf(token))
            autoCorrection != null -> 1.0
            else -> 3.0
        }
        val ranked = scores.entries.sortedWith(
            Comparator { a, b ->
                val vCmp = b.value.compareTo(a.value)
                if (vCmp != 0) vCmp else a.key.compareTo(b.key)
            },
        ).map { it.key to it.value }

        val ordered = ArrayList<Triple<String, Double, Int>>() // text, score, kind (0 normal, 1 verbatim, 2 auto)
        if (autoCorrection != null) {
            ordered.add(Triple(autoCorrection, (ranked.firstOrNull()?.second ?: 3.0) + 1.0, 2))
            ordered.add(Triple(token, verbatimScore, 1))
            for ((w, s) in ranked) if (w != autoCorrection) ordered.add(Triple(w, s, 0))
        } else {
            ordered.add(Triple(token, verbatimScore, 1))
            for ((w, s) in ranked) ordered.add(Triple(w, s, 0))
        }
        val slots = (maxCandidates - head.size).coerceAtLeast(if (head.isEmpty()) 1 else 0)
        val body = ordered.take(slots)
        val conf = softmax(body.map { it.second })
        for ((i, t) in body.withIndex()) {
            head.add(TransliterationCandidate(t.first, conf[i], isAutoCommit = t.third == 2, isVerbatim = t.third == 1))
        }
        return head.take(maxCandidates)
    }

    companion object {
        const val MIN_AUTOCORRECT_LENGTH: Int = 3
        const val MIN_AUTOCORRECT_FREQUENCY: Int = 50
        internal const val MIN_AUTOCORRECT_MARGIN: Double = 0.3
        internal const val CHEAP_EDIT_COST: Double = 0.75
        private const val PREFIX_POOL = 12
        private const val CORRECTION_POOL = 8
        // Bounded English personalization constants (usage <= +0.50, total personalization <= +1.15).
        private const val EXPLICIT_PERSONAL_BOOST = 0.80
        private const val LEARNED_PERSONAL_BOOST = 0.50
        private const val MAX_USAGE_BOOST = 0.50
        private const val MAX_TOTAL_PERSONAL_BOOST = 1.15
        private val EMPTY_INT_ARRAY = IntArray(0)

        /** `true` for tokens made of Latin letters with optional inner apostrophes/hyphens. */
        fun isWordToken(token: String): Boolean {
            if (token.isEmpty() || !(token[0].isAsciiLetter())) return false
            return token.all { it.isAsciiLetter() || it == '\'' || it == '-' }
        }

        private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

        /** Applies the case pattern of [typed] (ALL CAPS / Capitalized) to [word]. */
        internal fun applyCase(typed: String, word: String): String = when {
            typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase()
            typed[0].isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }

        // QWERTY rows used for neighbouring-key substitution costs.
        private const val MIN_EDIT_COST: Double = 0.6
        private val QWERTY_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

        /** Precomputed O(1) 26x26 substitution cost table for ASCII `'a'..'z'`. */
        private val QWERTY_SUB_TABLE: DoubleArray = DoubleArray(26 * 26) { idx ->
            val a = ('a'.code + idx / 26).toChar()
            val b = ('a'.code + idx % 26).toChar()
            computeQwertySubstitutionCost(a, b)
        }

        private fun computeQwertySubstitutionCost(a: Char, b: Char): Double {
            for ((r, row) in QWERTY_ROWS.withIndex()) {
                val i = row.indexOf(a)
                if (i < 0) continue
                if (row.getOrNull(i - 1) == b || row.getOrNull(i + 1) == b) return 0.6
                val below = QWERTY_ROWS.getOrNull(r + 1)
                if (below != null && (below.getOrNull(i) == b || below.getOrNull(i - 1) == b)) return 0.8
                val above = QWERTY_ROWS.getOrNull(r - 1)
                if (above != null && (above.getOrNull(i) == b || above.getOrNull(i + 1) == b)) return 0.8
            }
            return 1.0
        }

        /** 0.6 for horizontally neighbouring QWERTY keys, 0.8 for vertical neighbours, else 1.0. */
        private fun qwertySubstitutionCost(a: Char, b: Char): Double {
            val ai = a.code - 'a'.code
            val bi = b.code - 'a'.code
            if (ai in 0..25 && bi in 0..25) return QWERTY_SUB_TABLE[ai * 26 + bi]
            return 1.0
        }

        private fun asciiCharMask(word: String): Int {
            var mask = 0
            for (i in word.indices) {
                val bit = word[i].code - 'a'.code
                if (bit in 0..25) mask = mask or (1 shl bit)
            }
            return mask
        }

        private fun buildFirstLetterBounds(keys: Array<String>): IntArray {
            val bounds = IntArray(27)
            val n = keys.size
            var i = 0
            for (b in 0 until 26) {
                val ch = ('a'.code + b).toChar()
                while (i < n && keys[i].isNotEmpty() && keys[i][0] < ch) i++
                bounds[b] = i
                while (i < n && keys[i].isNotEmpty() && keys[i][0] == ch) i++
            }
            bounds[26] = n
            return bounds
        }

        private fun compareStringToChars(s: String, buf: CharArray, len: Int): Int {
            val sLen = s.length
            val minLen = if (sLen < len) sLen else len
            for (i in 0 until minLen) {
                val diff = s[i].code - buf[i].code
                if (diff != 0) return diff
            }
            return sLen - len
        }

        /** Weighted edit cost between lower-case [typed] and dictionary key [word]. */
        internal fun cost(typed: String, word: String, maxCost: Double): Double = WeightedEditDistance.distance(
            typed, word, maxCost,
            substitution = { x, y -> qwertySubstitutionCost(x, y) },
            insertion = { c, prev -> if (prev != WeightedEditDistance.NO_PREV_CHAR && c == prev) 0.6 else 1.0 },
            deletion = { c, prev -> if (prev != WeightedEditDistance.NO_PREV_CHAR && c == prev) 0.6 else 1.0 },
            transposition = 0.5,
        )

        private fun costWithScratch(
            typed: String,
            word: String,
            maxCost: Double,
            buf0: DoubleArray,
            buf1: DoubleArray,
            buf2: DoubleArray,
        ): Double = WeightedEditDistance.distance(
            typed, word, maxCost, buf0, buf1, buf2,
            substitution = { x, y -> qwertySubstitutionCost(x, y) },
            insertion = { c, prev -> if (prev != WeightedEditDistance.NO_PREV_CHAR && c == prev) 0.6 else 1.0 },
            deletion = { c, prev -> if (prev != WeightedEditDistance.NO_PREV_CHAR && c == prev) 0.6 else 1.0 },
            transposition = 0.5,
        )

        /** Linear 1..255 -> 1..1000 scaling table matching [AksharDictionaryLoader.parseTsv]. */
        private val SCALE_255_TABLE: IntArray = IntArray(256) { f ->
            if (f <= 0) {
                1
            } else {
                (f.toDouble() * AksharDictionaryLoader.MAX_FREQUENCY / AksharDictionaryLoader.AKSHAR_DICT_V1_SCALE_MAX)
                    .roundToInt()
                    .coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)
            }
        }

        private fun buildFromRows(
            rows: List<DictionaryRow>,
            bigrams: List<NepaliCoreLexicon.Bigram>,
            names: MixedCaseNames,
        ): Built {
            val latin = rows.filter { isWordToken(it.word) }
            val usesStarter = latin.isEmpty()
            val source = if (usesStarter) starterRows() else latin

            class Agg(var display: String, var freq: Int, var flags: Int, var lower: Boolean)
            val agg = HashMap<String, Agg>(source.size * 2)
            for (r in source) {
                val key = r.word.lowercase()
                val isLower = r.word == key
                val a = agg[key]
                if (a == null) {
                    agg[key] = Agg(r.word, r.frequency.coerceIn(1, 1000), r.flags, isLower)
                } else {
                    a.freq = maxOf(a.freq, r.frequency.coerceIn(1, 1000))
                    a.flags = a.flags or r.flags
                    if (isLower && !a.lower) {
                        a.display = r.word
                        a.lower = true
                    }
                }
            }
            val n = agg.size
            val keys = agg.keys.toTypedArray().also { it.sort() }
            val display = arrayOfNulls<String>(n)
            val freqs = IntArray(n)
            val flagBits = IntArray(n)
            val hasLowercaseForm = BooleanArray(n)
            val charMasks = IntArray(n)
            for (i in 0 until n) {
                val k = keys[i]
                val a = agg.getValue(k)
                display[i] = a.display
                freqs[i] = a.freq
                flagBits[i] = a.flags
                hasLowercaseForm[i] = a.lower
                charMasks[i] = asciiCharMask(k)
            }
            @Suppress("UNCHECKED_CAST")
            return Built(
                keys = keys,
                display = display as Array<String>,
                freqs = freqs,
                flagBits = flagBits,
                hasLowercaseForm = hasLowercaseForm,
                charMasks = charMasks,
                bigramsByPrevious = buildBigramsMap(bigrams),
                usesBuiltInStarter = usesStarter,
                names = names,
            )
        }

        /**
         * Parses an `akshar_en_v1.tsv` file into an engine in a single pass over [content],
         * matching `EnglishWordEngine(parseTsv(content), parseBigramsTsv(bigramsTsv), ...)` while
         * avoiding per-line splits, intermediate [DictionaryRow] objects and hash-map churn.
         */
        fun fromTsv(content: String, bigramsTsv: String = "", namesText: String = ""): EnglishWordEngine {
            val names = if (namesText.isEmpty()) MixedCaseNames.EMPTY else MixedCaseNames.fromText(namesText)
            val bigramsMap = if (bigramsTsv.isEmpty()) {
                STARTER_BIGRAMS_MAP
            } else {
                buildBigramsMap(AksharDictionaryLoader.parseBigramsTsv(bigramsTsv))
            }

            val len = content.length
            val initCap = (len / 13 + 64).coerceIn(64, 65_536)
            var rawKeys = arrayOfNulls<String>(initCap)
            var rawDisplays = arrayOfNulls<String>(initCap)
            // Positive = explicit frequency from file; negative = negated default frequency.
            var rawFreqs = IntArray(initCap)
            var rawFlags = IntArray(initCap)
            var rawMasks = IntArray(initCap)
            val bucketCounts = IntArray(26)
            var lowerBuf = CharArray(64)

            var count = 0
            var rawMax = 0
            var scaleMax = 0
            var pos = if (len > 0 && content[0] == '\uFEFF') 1 else 0
            val headerPrefix = AksharDictionaryLoader.AKSHAR_DICT_V1_HEADER
            val headerPrefixLen = headerPrefix.length
            val defaultFreq = AksharDictionaryLoader.DEFAULT_FREQUENCY.coerceIn(1, AksharDictionaryLoader.MAX_FREQUENCY)

            while (pos < len) {
                val lineStart = pos
                while (pos < len && content[pos] != '\n' && content[pos] != '\r') pos++
                val lineEnd = pos
                if (pos < len) {
                    if (content[pos] == '\r' && pos + 1 < len && content[pos + 1] == '\n') pos += 2 else pos++
                }

                // Match parseTsv: trimEnd('\r', '\n', ' ', '\t'), then trimStart().
                var e = lineEnd
                while (e > lineStart) {
                    val ch = content[e - 1]
                    if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') e-- else break
                }
                var s = lineStart
                while (s < e && content[s].isWhitespace()) s++
                if (s >= e) continue

                if (content[s] == '#') {
                    if (scaleMax == 0 && e - s >= headerPrefixLen &&
                        content.regionMatches(s, headerPrefix, 0, headerPrefixLen)
                    ) {
                        scaleMax = AksharDictionaryLoader.AKSHAR_DICT_V1_SCALE_MAX
                    }
                    continue
                }

                // Find tab1 inside [s, e) without allocating substrings or split lists.
                var tab1 = -1
                for (i in s until e) {
                    if (content[i] == '\t') {
                        tab1 = i
                        break
                    }
                }

                val wStart = s
                var wEnd: Int
                val hasCol1: Boolean
                var c1Start = 0
                var c1End = 0
                var c2Start = 0
                var c2End = 0

                if (tab1 >= 0) {
                    wEnd = tab1
                    while (wEnd > wStart && content[wEnd - 1].isWhitespace()) wEnd--
                    if (wStart >= wEnd) continue
                    hasCol1 = true
                    var tab2 = -1
                    for (i in tab1 + 1 until e) {
                        if (content[i] == '\t') {
                            tab2 = i
                            break
                        }
                    }
                    c1Start = tab1 + 1
                    c1End = if (tab2 >= 0) tab2 else e
                    while (c1Start < c1End && content[c1Start].isWhitespace()) c1Start++
                    while (c1End > c1Start && content[c1End - 1].isWhitespace()) c1End--
                    if (tab2 >= 0) {
                        var tab3 = -1
                        for (i in tab2 + 1 until e) {
                            if (content[i] == '\t') {
                                tab3 = i
                                break
                            }
                        }
                        c2Start = tab2 + 1
                        c2End = if (tab3 >= 0) tab3 else e
                        while (c2Start < c2End && content[c2Start].isWhitespace()) c2Start++
                        while (c2End > c2Start && content[c2End - 1].isWhitespace()) c2End--
                    }
                } else {
                    wEnd = s
                    while (wEnd < e && !content[wEnd].isWhitespace()) wEnd++
                    var p = wEnd
                    while (p < e && content[p].isWhitespace()) p++
                    if (p < e) {
                        hasCol1 = true
                        c1Start = p
                        while (p < e && !content[p].isWhitespace()) p++
                        c1End = p
                        while (p < e && content[p].isWhitespace()) p++
                        if (p < e) {
                            c2Start = p
                            while (p < e && !content[p].isWhitespace()) p++
                            c2End = p
                        }
                    } else {
                        hasCol1 = false
                    }
                }

                if (hasCol1 && isWordColumnTitle(content, wStart, wEnd, c1Start, c1End)) continue

                val fileFreq = if (c1Start < c1End) parseLongClampedOrNull(content, c1Start, c1End) else null
                if (fileFreq != null && fileFreq > rawMax) rawMax = fileFreq

                // Single scan over [wStart, wEnd): validate isWordToken, detect case, compute mask.
                val firstCh = content[wStart]
                val bucket: Int
                var allLower: Boolean
                if (firstCh in 'a'..'z') {
                    bucket = firstCh.code - 'a'.code
                    allLower = true
                } else if (firstCh in 'A'..'Z') {
                    bucket = firstCh.code - 'A'.code
                    allLower = false
                } else {
                    continue
                }
                var mask = 1 shl bucket
                var valid = true
                for (i in wStart + 1 until wEnd) {
                    val c = content[i]
                    when {
                        c in 'a'..'z' -> mask = mask or (1 shl (c.code - 'a'.code))
                        c in 'A'..'Z' -> {
                            allLower = false
                            mask = mask or (1 shl (c.code - 'A'.code))
                        }
                        c == '\'' || c == '-' -> Unit
                        else -> {
                            valid = false
                            break
                        }
                    }
                }
                if (!valid) continue

                val flags = if (c2Start < c2End) parseNonNegIntOrZero(content, c2Start, c2End) else 0
                val displayWord = content.substring(wStart, wEnd)
                val keyWord = if (allLower) {
                    displayWord
                } else {
                    val wLen = wEnd - wStart
                    if (wLen > lowerBuf.size) lowerBuf = CharArray(wLen)
                    for (i in 0 until wLen) {
                        val c = content[wStart + i]
                        lowerBuf[i] = if (c in 'A'..'Z') (c.code + 32).toChar() else c
                    }
                    lowerBuf.concatToString(0, wLen)
                }

                if (count == rawKeys.size) {
                    val nextCap = rawKeys.size * 2
                    rawKeys = rawKeys.copyOf(nextCap)
                    rawDisplays = rawDisplays.copyOf(nextCap)
                    rawFreqs = rawFreqs.copyOf(nextCap)
                    rawFlags = rawFlags.copyOf(nextCap)
                    rawMasks = rawMasks.copyOf(nextCap)
                }
                rawKeys[count] = keyWord
                rawDisplays[count] = displayWord
                rawFreqs[count] = fileFreq ?: -defaultFreq
                rawFlags[count] = flags
                rawMasks[count] = mask
                bucketCounts[bucket]++
                count++
            }

            if (count == 0) {
                return EnglishWordEngine(
                    buildFromRows(
                        emptyList(),
                        if (bigramsTsv.isEmpty()) emptyList() else AksharDictionaryLoader.parseBigramsTsv(bigramsTsv),
                        names,
                    ),
                )
            }

            // Bucket-scatter by first ASCII letter (0..25), preserving original line order per bucket.
            val bucketStarts = IntArray(26)
            val bucketCursors = IntArray(26)
            var offset = 0
            var maxBucket = 0
            for (b in 0 until 26) {
                bucketStarts[b] = offset
                bucketCursors[b] = offset
                val sz = bucketCounts[b]
                if (sz > maxBucket) maxBucket = sz
                offset += sz
            }
            val order = IntArray(count)
            for (i in 0 until count) {
                val b = rawKeys[i]!![0].code - 'a'.code
                order[bucketCursors[b]++] = i
            }

            // Stable primitive mergesort inside each bucket.
            val scratch = IntArray(maxBucket)
            for (b in 0 until 26) {
                val lo = bucketStarts[b]
                val hi = bucketCursors[b]
                if (hi - lo > 1) mergeSortBucket(order, scratch, rawKeys, lo, hi)
            }

            // Check whether any duplicate lowercase keys exist (akshar_en_v1.tsv has 0).
            var hasDuplicates = false
            for (i in 1 until count) {
                if (rawKeys[order[i]] == rawKeys[order[i - 1]]) {
                    hasDuplicates = true
                    break
                }
            }

            val logDenom = if (scaleMax == 0 && rawMax > AksharDictionaryLoader.MAX_FREQUENCY) {
                ln(1.0 + rawMax)
            } else {
                0.0
            }

            if (!hasDuplicates) {
                val keys = arrayOfNulls<String>(count)
                val display = arrayOfNulls<String>(count)
                val freqs = IntArray(count)
                val flagBits = IntArray(count)
                val hasLower = BooleanArray(count)
                val charMasks = IntArray(count)
                for (i in 0 until count) {
                    val idx = order[i]
                    val k = rawKeys[idx]!!
                    val d = rawDisplays[idx]!!
                    val rf = rawFreqs[idx]
                    keys[i] = k
                    display[i] = d
                    freqs[i] = scaleParsedFreq(rf, scaleMax, logDenom)
                    flagBits[i] = rawFlags[idx]
                    hasLower[i] = (d === k)
                    charMasks[i] = rawMasks[idx]
                }
                @Suppress("UNCHECKED_CAST")
                return EnglishWordEngine(
                    keys = keys as Array<String>,
                    display = display as Array<String>,
                    freqs = freqs,
                    flagBits = flagBits,
                    hasLowercaseForm = hasLower,
                    charMasks = charMasks,
                    bigramsByPrevious = bigramsMap,
                    usesBuiltInStarter = false,
                    names = names,
                )
            }

            // General path with duplicate lowercase keys: preserve exact parseTsv + constructor merge rules.
            return buildDeduplicatedFromSorted(
                order = order,
                count = count,
                rawKeys = rawKeys,
                rawDisplays = rawDisplays,
                rawFreqs = rawFreqs,
                rawFlags = rawFlags,
                rawMasks = rawMasks,
                scaleMax = scaleMax,
                logDenom = logDenom,
                bigramsMap = bigramsMap,
                names = names,
            )
        }

        private fun scaleParsedFreq(rawSignedFreq: Int, scaleMax: Int, logDenom: Double): Int {
            if (rawSignedFreq < 0) return (-rawSignedFreq).coerceIn(1, 1000)
            if (scaleMax == AksharDictionaryLoader.AKSHAR_DICT_V1_SCALE_MAX) {
                return if (rawSignedFreq <= 255) {
                    SCALE_255_TABLE[rawSignedFreq]
                } else {
                    1000
                }
            }
            if (scaleMax > 0) {
                return (rawSignedFreq.toDouble() * AksharDictionaryLoader.MAX_FREQUENCY / scaleMax)
                    .roundToInt()
                    .coerceIn(1, 1000)
            }
            if (logDenom > 0.0) {
                return (1.0 + (AksharDictionaryLoader.MAX_FREQUENCY - 1) * ln(1.0 + rawSignedFreq) / logDenom)
                    .roundToInt()
                    .coerceIn(1, 1000)
            }
            return rawSignedFreq.coerceIn(1, 1000)
        }

        private fun buildDeduplicatedFromSorted(
            order: IntArray,
            count: Int,
            rawKeys: Array<String?>,
            rawDisplays: Array<String?>,
            rawFreqs: IntArray,
            rawFlags: IntArray,
            rawMasks: IntArray,
            scaleMax: Int,
            logDenom: Double,
            bigramsMap: Map<String, Map<String, Int>>,
            names: MixedCaseNames,
        ): EnglishWordEngine {
            var uniqueCount = 1
            for (i in 1 until count) {
                if (rawKeys[order[i]] != rawKeys[order[i - 1]]) uniqueCount++
            }
            val keys = arrayOfNulls<String>(uniqueCount)
            val display = arrayOfNulls<String>(uniqueCount)
            val freqs = IntArray(uniqueCount)
            val flagBits = IntArray(uniqueCount)
            val hasLower = BooleanArray(uniqueCount)
            val charMasks = IntArray(uniqueCount)

            // Reusable tiny per-run buffers for exact-case parseTsv merge before case-insensitive merge.
            var exactWords = arrayOfNulls<String>(4)
            var exactFreqs = IntArray(4)
            var exactFlags = IntArray(4)
            var exactExplicit = BooleanArray(4)

            var outIdx = 0
            var i = 0
            while (i < count) {
                val k = rawKeys[order[i]]!!
                var j = i + 1
                while (j < count && rawKeys[order[j]] == k) j++
                if (j == i + 1) {
                    val idx = order[i]
                    val d = rawDisplays[idx]!!
                    keys[outIdx] = k
                    display[outIdx] = d
                    freqs[outIdx] = scaleParsedFreq(rawFreqs[idx], scaleMax, logDenom)
                    flagBits[outIdx] = rawFlags[idx]
                    hasLower[outIdx] = (d === k)
                    charMasks[outIdx] = rawMasks[idx]
                } else {
                    // Stage 1: exact-case dedup in original file order (matching AksharDictionaryLoader.parseTsv).
                    var exactCount = 0
                    for (p in i until j) {
                        val idx = order[p]
                        val w = rawDisplays[idx]!!
                        val rf = rawFreqs[idx]
                        val isExp = rf > 0
                        val f = if (isExp) rf else -rf
                        val fl = rawFlags[idx]
                        var found = -1
                        for (eIdx in 0 until exactCount) {
                            if (exactWords[eIdx] == w) {
                                found = eIdx
                                break
                            }
                        }
                        if (found < 0) {
                            if (exactCount == exactWords.size) {
                                val nextCap = exactWords.size * 2
                                exactWords = exactWords.copyOf(nextCap)
                                exactFreqs = exactFreqs.copyOf(nextCap)
                                exactFlags = exactFlags.copyOf(nextCap)
                                exactExplicit = exactExplicit.copyOf(nextCap)
                            }
                            exactWords[exactCount] = w
                            exactFreqs[exactCount] = f
                            exactFlags[exactCount] = fl
                            exactExplicit[exactCount] = isExp
                            exactCount++
                        } else {
                            val oldFl = exactFlags[found]
                            val extended = (oldFl and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0 ||
                                (fl and DictionaryRow.FLAG_EXTENDED_VOCABULARY) != 0
                            if (f > exactFreqs[found]) exactFreqs[found] = f
                            exactFlags[found] = LexiconTier.mergeFlags(oldFl, fl, extended)
                            if (isExp) exactExplicit[found] = true
                        }
                    }

                    // Stage 2: scale each exact-case row, then merge case-insensitively (matching constructor).
                    var bestDisplay = ""
                    var bestFreq = 0
                    var bestFlags = 0
                    var bestLower = false
                    for (eIdx in 0 until exactCount) {
                        val w = exactWords[eIdx]!!
                        val signedF = if (exactExplicit[eIdx]) exactFreqs[eIdx] else -exactFreqs[eIdx]
                        val sf = scaleParsedFreq(signedF, scaleMax, logDenom)
                        val fl = exactFlags[eIdx]
                        val isLow = (w == k)
                        if (eIdx == 0) {
                            bestDisplay = w
                            bestFreq = sf
                            bestFlags = fl
                            bestLower = isLow
                        } else {
                            if (sf > bestFreq) bestFreq = sf
                            bestFlags = bestFlags or fl
                            if (isLow && !bestLower) {
                                bestDisplay = w
                                bestLower = true
                            }
                        }
                    }
                    keys[outIdx] = k
                    display[outIdx] = bestDisplay
                    freqs[outIdx] = bestFreq
                    flagBits[outIdx] = bestFlags
                    hasLower[outIdx] = bestLower
                    charMasks[outIdx] = rawMasks[order[i]]
                }
                outIdx++
                i = j
            }
            @Suppress("UNCHECKED_CAST")
            return EnglishWordEngine(
                keys = keys as Array<String>,
                display = display as Array<String>,
                freqs = freqs,
                flagBits = flagBits,
                hasLowercaseForm = hasLower,
                charMasks = charMasks,
                bigramsByPrevious = bigramsMap,
                usesBuiltInStarter = false,
                names = names,
            )
        }

        private fun mergeSortBucket(
            order: IntArray,
            scratch: IntArray,
            keys: Array<String?>,
            lo: Int,
            hi: Int,
        ) {
            val size = hi - lo
            if (size <= 24) {
                for (i in lo + 1 until hi) {
                    val cur = order[i]
                    val curKey = keys[cur]!!
                    var j = i - 1
                    while (j >= lo && keys[order[j]]!! > curKey) {
                        order[j + 1] = order[j]
                        j--
                    }
                    order[j + 1] = cur
                }
                return
            }
            val mid = (lo + hi) ushr 1
            mergeSortBucket(order, scratch, keys, lo, mid)
            mergeSortBucket(order, scratch, keys, mid, hi)
            if (keys[order[mid - 1]]!! <= keys[order[mid]]!!) return
            var i = lo
            var j = mid
            var k = 0
            while (i < mid && j < hi) {
                if (keys[order[i]]!! <= keys[order[j]]!!) {
                    scratch[k++] = order[i++]
                } else {
                    scratch[k++] = order[j++]
                }
            }
            while (i < mid) scratch[k++] = order[i++]
            scratch.copyInto(order, lo, 0, k)
        }

        private fun isWordColumnTitle(s: String, wS: Int, wE: Int, c1S: Int, c1E: Int): Boolean {
            if (wE - wS != 4 || !s.regionMatches(wS, "word", 0, 4, ignoreCase = true)) return false
            val c1Len = c1E - c1S
            return (c1Len == 4 && s.regionMatches(c1S, "freq", 0, 4, ignoreCase = true)) ||
                (c1Len == 5 && s.regionMatches(c1S, "count", 0, 5, ignoreCase = true)) ||
                (c1Len == 9 && s.regionMatches(c1S, "frequency", 0, 9, ignoreCase = true))
        }

        private fun parseLongClampedOrNull(s: String, start: Int, end: Int): Int? {
            val len = end - start
            if (len <= 0) return null
            val c0 = s[start]
            if (len <= 18 && c0 in '0'..'9') {
                var v = (c0 - '0').toLong()
                for (i in start + 1 until end) {
                    val c = s[i]
                    if (c !in '0'..'9') return null
                    v = v * 10L + (c - '0')
                }
                return when {
                    v < 1L -> 1
                    v > Int.MAX_VALUE.toLong() -> Int.MAX_VALUE
                    else -> v.toInt()
                }
            }
            return s.substring(start, end).toLongOrNull()?.coerceIn(1L, Int.MAX_VALUE.toLong())?.toInt()
        }

        private fun parseNonNegIntOrZero(s: String, start: Int, end: Int): Int {
            val len = end - start
            if (len <= 0) return 0
            val c0 = s[start]
            if (len <= 9 && c0 in '0'..'9') {
                var v = c0 - '0'
                for (i in start + 1 until end) {
                    val c = s[i]
                    if (c !in '0'..'9') return 0
                    v = v * 10 + (c - '0')
                }
                return v
            }
            return s.substring(start, end).toIntOrNull()?.coerceAtLeast(0) ?: 0
        }

        private val BUILT_IN: EnglishWordEngine by lazy { EnglishWordEngine() }

        /** Shared engine backed by the built-in starter list (thread-safe, built once). */
        fun builtIn(): EnglishWordEngine = BUILT_IN

        private fun starterRows(): List<DictionaryRow> {
            val rows = ArrayList<DictionaryRow>(450)
            for ((freq, block) in EnglishStarterWords.TIERS) {
                for (w in block.split(' ', '\n')) if (w.isNotBlank()) rows.add(DictionaryRow(w.trim(), freq))
            }
            return rows
        }

        private val STARTER_BIGRAMS: List<NepaliCoreLexicon.Bigram> by lazy {
            EnglishStarterWords.BIGRAMS.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map {
                val p = it.split(' ')
                NepaliCoreLexicon.Bigram(p[0], p[1], p.getOrNull(2)?.toIntOrNull() ?: 50)
            }.toList()
        }

        private val STARTER_BIGRAMS_MAP: Map<String, Map<String, Int>> by lazy {
            val bg = HashMap<String, MutableMap<String, Int>>()
            for (b in STARTER_BIGRAMS) {
                val m = bg.getOrPut(b.previous.lowercase()) { LinkedHashMap() }
                val next = b.next.lowercase()
                m[next] = maxOf(m[next] ?: 0, b.weight)
            }
            bg
        }

        private fun buildBigramsMap(extra: List<NepaliCoreLexicon.Bigram>): Map<String, Map<String, Int>> {
            if (extra.isEmpty()) return STARTER_BIGRAMS_MAP
            val bg = HashMap<String, MutableMap<String, Int>>(STARTER_BIGRAMS_MAP.size + extra.size)
            for ((prev, nexts) in STARTER_BIGRAMS_MAP) {
                bg[prev] = LinkedHashMap(nexts)
            }
            for (b in extra) {
                val m = bg.getOrPut(b.previous.lowercase()) { LinkedHashMap() }
                val next = b.next.lowercase()
                m[next] = maxOf(m[next] ?: 0, b.weight)
            }
            return bg
        }
    }
}

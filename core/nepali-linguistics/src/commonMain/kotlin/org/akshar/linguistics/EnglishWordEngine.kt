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
class EnglishWordEngine(
    rows: List<DictionaryRow> = emptyList(),
    bigrams: List<NepaliCoreLexicon.Bigram> = emptyList(),
    /** Names with a capital inside, which Romanized typing leaves as typed. */
    val names: MixedCaseNames = MixedCaseNames.EMPTY,
) {

    private val keys: Array<String>
    private val display: Array<String>
    private val freqs: IntArray
    private val flagBits: IntArray
    private val hasLowercaseForm: BooleanArray
    private val charMasks: IntArray
    private val bigramsByPrevious: Map<String, Map<String, Int>>

    /** `true` when no external Latin rows were supplied and the built-in starter list is in use. */
    val usesBuiltInStarter: Boolean

    init {
        val latin = rows.filter { isWordToken(it.word) }
        usesBuiltInStarter = latin.isEmpty()
        val source = if (usesBuiltInStarter) starterRows() else latin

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
        keys = agg.keys.toTypedArray().also { it.sort() }
        display = Array(keys.size) { agg.getValue(keys[it]).display }
        freqs = IntArray(keys.size) { agg.getValue(keys[it]).freq }
        flagBits = IntArray(keys.size) { agg.getValue(keys[it]).flags }
        hasLowercaseForm = BooleanArray(keys.size) { agg.getValue(keys[it]).lower }
        charMasks = IntArray(keys.size) { asciiCharMask(keys[it]) }

        val bg = HashMap<String, MutableMap<String, Int>>()
        for (b in STARTER_BIGRAMS + bigrams) {
            val m = bg.getOrPut(b.previous.lowercase()) { LinkedHashMap() }
            val next = b.next.lowercase()
            m[next] = maxOf(m[next] ?: 0, b.weight)
        }
        bigramsByPrevious = bg
    }

    val size: Int get() = keys.size

    private fun indexOf(lowerKey: String): Int {
        val i = lowerBound(keys, lowerKey)
        return if (i < keys.size && keys[i] == lowerKey) i else -1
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
        val from = lowerBound(keys, lowerPrefix)
        val best = IntArray(limit)
        var size = 0
        var i = from
        while (i < keys.size && keys[i].startsWith(lowerPrefix)) {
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
        var i = lowerBound(keys, lowerToken)
        while (i < keys.size && keys[i].startsWith(lowerToken)) {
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
        // 1. All single edits (catches first-letter errors cheaply via binary search).
        if (n > 1) {
            val delBuf = CharArray(n - 1)
            for (p in 0 until n) {
                for (k in 0 until p) delBuf[k] = lowerToken[k]
                for (k in p + 1 until n) delBuf[k - 1] = lowerToken[k]
                consider(indexOf(delBuf.concatToString()))
            }
        }
        val swapBuf = lowerToken.toCharArray()
        for (p in 0 until n - 1) {
            val a = swapBuf[p]
            val b = swapBuf[p + 1]
            if (a != b) {
                swapBuf[p] = b
                swapBuf[p + 1] = a
                consider(indexOf(swapBuf.concatToString()))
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
                consider(indexOf(insBuf.concatToString()))
            }
        }
        val subBuf = lowerToken.toCharArray()
        for (p in 0 until n) {
            val orig = subBuf[p]
            for (ch in 'a'..'z') {
                if (ch != orig) {
                    subBuf[p] = ch
                    consider(indexOf(subBuf.concatToString()))
                }
            }
            subBuf[p] = orig
        }
        // 2. Longer tokens: bounded scan of words sharing the first letter (two edits allowed).
        // Exact lower-bound bitmask prefilter: every distinct ASCII letter missing on either side
        // costs at least MIN_EDIT_COST (0.6) to insert/delete/substitute, so > maxCost / 0.6
        // distinct missing letters can never pass the cost threshold.
        if (n >= 5 && maxCost > 1.0) {
            val firstChar = lowerToken[0]
            val first = lowerToken.substring(0, 1)
            val tokenMask = asciiCharMask(lowerToken)
            val maxDistinctDiff = (maxCost / MIN_EDIT_COST + 1e-9).toInt()
            val minLen = n - 2
            val maxLen = n + 2
            var i = lowerBound(keys, first)
            while (i < keys.size) {
                val w = keys[i]
                if (w.isEmpty() || w[0] != firstChar) break
                val len = w.length
                if (len in minLen..maxLen) {
                    val m = charMasks[i]
                    if ((tokenMask and m.inv()).countOneBits() <= maxDistinctDiff &&
                        (m and tokenMask.inv()).countOneBits() <= maxDistinctDiff
                    ) {
                        consider(i)
                    }
                }
                i++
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

        /** Weighted edit cost between lower-case [typed] and dictionary key [word]. */
        internal fun cost(typed: String, word: String, maxCost: Double): Double = WeightedEditDistance.distance(
            typed, word, maxCost,
            substitution = { x, y -> qwertySubstitutionCost(x, y) },
            insertion = { c, prev -> if (c == prev) 0.6 else 1.0 },
            deletion = { c, prev -> if (c == prev) 0.6 else 1.0 },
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
            insertion = { c, prev -> if (c == prev) 0.6 else 1.0 },
            deletion = { c, prev -> if (c == prev) 0.6 else 1.0 },
            transposition = 0.5,
        )

        /** Parses an `akshar_en_v1.tsv` file into an engine. */
        fun fromTsv(content: String, bigramsTsv: String = "", namesText: String = ""): EnglishWordEngine =
            EnglishWordEngine(
                rows = AksharDictionaryLoader.parseTsv(content),
                bigrams = AksharDictionaryLoader.parseBigramsTsv(bigramsTsv),
                names = if (namesText.isEmpty()) MixedCaseNames.EMPTY else MixedCaseNames.fromText(namesText),
            )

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
    }
}

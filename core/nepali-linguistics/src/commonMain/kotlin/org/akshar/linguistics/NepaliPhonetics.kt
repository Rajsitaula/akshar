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

import org.akshar.linguistics.DevanagariScript.NUKTA
import org.akshar.linguistics.DevanagariScript.VIRAMA
import org.akshar.linguistics.DevanagariScript.isConsonant
import org.akshar.linguistics.DevanagariScript.isDependentVowel
import org.akshar.linguistics.DevanagariScript.isJoiner

/**
 * Phonetic keys shared by the lexicon index and the transliterator.
 *
 * - [romanize] turns a Devanagari word into a plain, ITRANS-like lowercase romanization
 *   (`नमस्ते` -> `namaste`, `काठमाडौं` -> `kaathamaadaun`).
 * - [looseKey] folds any Latin spelling into a coarse key that ignores vowel length, aspiration,
 *   dental/retroflex and sibilant distinctions, b/v/w, doubled letters and a final schwa, so that
 *   common Nepali chat spellings (`chha`/`cha`, `ramro`/`raamro`, `dhanyabad`/`dhanyawad`) collide.
 * - [skeleton] additionally removes vowels and is used for broad recall.
 */
internal object NepaliPhonetics {

    fun romanize(devanagari: String): String {
        val s = devanagari
        val sb = StringBuilder(s.length * 2)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (isConsonant(c)) {
                // ज्ञ is pronounced "gy" in Nepali.
                if (c == '\u091C' && i + 2 < s.length && s[i + 1] == VIRAMA && s[i + 2] == '\u091E') {
                    sb.append("gy")
                    i += 3
                } else {
                    var roman = consonantRoman(c)
                    i++
                    if (i < s.length && s[i] == NUKTA) {
                        roman = nuktaRoman(c) ?: roman
                        i++
                    }
                    sb.append(roman)
                }
                // Vowel part of the syllable.
                if (i < s.length && s[i] == VIRAMA) {
                    i++
                    while (i < s.length && isJoiner(s[i])) i++
                } else if (i < s.length && isDependentVowel(s[i])) {
                    sb.append(matraRoman(s[i]))
                    i++
                } else {
                    sb.append('a')
                }
                continue
            }
            when {
                c == '\u0902' || c == '\u0901' -> sb.append('n')
                c == '\u0903' -> sb.append('h')
                isDependentVowel(c) -> sb.append(matraRoman(c))
                c == NUKTA || c == VIRAMA || isJoiner(c) -> Unit
                DevanagariScript.isNepaliDigit(c) -> sb.append('0' + (c - DevanagariScript.DIGIT_ZERO))
                else -> {
                    val v = independentVowelRoman(c)
                    if (v != null) sb.append(v) else if (c.isLetter()) sb.append(c.lowercaseChar())
                }
            }
            i++
        }
        return sb.toString()
    }

    /**
     * `xh` in chat spelling is `छ` like `x` alone (`hunxha`, `gareko xha`). English words with these
     * letters nearly all begin with `exh` (`exhibition`) and are left as they are.
     */
    fun chatXhAsChh(lowerRoman: String): String =
        if ("xh" !in lowerRoman || lowerRoman.startsWith("exh")) lowerRoman else lowerRoman.replace("xh", "chh")

    fun looseKey(latin: String): String = foldLooseKey(latin, xAsKsh = false)

    internal fun looseKey(latin: String, xAsKsh: Boolean): String = foldLooseKey(latin, xAsKsh)

    /**
     * Generates all candidate loose keys for [latin]. When [latin] contains `'x'`, emits both the
     * Nepali chat mapping (`x -> chh/c`, e.g. `hunxa` -> `हुन्छ`) and the Sanskrit mapping
     * (`x -> ksh/ks`, e.g. `xetra` -> `क्षेत्र`, `parikxa` -> `परीक्षा`).
     */
    fun looseKeys(latin: String): List<String> {
        var hasX = false
        for (i in 0 until latin.length) {
            val c = latin[i]
            if (c == 'x' || c == 'X') {
                hasX = true
                break
            }
        }
        val chat = foldLooseKey(latin, xAsKsh = false)
        if (!hasX) {
            return if (chat.isEmpty()) emptyList() else listOf(chat)
        }
        val sanskrit = foldLooseKey(latin, xAsKsh = true)
        val out = ArrayList<String>(2)
        if (chat.isNotEmpty()) out.add(chat)
        if (sanskrit.isNotEmpty() && sanskrit != chat) out.add(sanskrit)
        return out
    }

    /**
     * Single-pass equivalent of the ordered loose-key replacement rules:
     * `chh->c`, `ch->c`, `ksh->ks`, `x->c|ks`, `sh->s`, `ph->p`, `f->p`, `kh->k`, `gh->g`,
     * `jh->j`, `th->t`, `dh->d`, `bh->b`, `rh->r`, `w->b`, `v->b`, `q->k`, `z->j`, `jn->gy`,
     * `ee->i`, `oo->u`, `ou->au`, followed by adjacent deduplication and trailing `'a'` strip.
     */
    private fun foldLooseKey(latin: String, xAsKsh: Boolean): String {
        val len = latin.length
        if (len == 0) return ""
        var allLowerAscii = true
        for (i in 0 until len) {
            if (latin[i] !in 'a'..'z') {
                allLowerAscii = false
                break
            }
        }
        val src: CharSequence
        val n: Int
        if (allLowerAscii) {
            src = latin
            n = len
        } else {
            val filtered = CharArray(len)
            var count = 0
            for (i in 0 until len) {
                val ch = latin[i]
                val c = if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch.lowercaseChar()
                if (c in 'a'..'z') filtered[count++] = c
            }
            if (count == 0) return ""
            src = CharArraySequence(filtered, count)
            n = count
        }

        val out = CharArray(if (xAsKsh) n * 2 else n)
        var outLen = 0
        var i = 0
        while (i < n) {
            val c = src[i]
            val next = if (i + 1 < n) src[i + 1] else '\u0000'
            val next2 = if (i + 2 < n) src[i + 2] else '\u0000'
            val next3 = if (i + 3 < n) src[i + 3] else '\u0000'
            when (c) {
                'c' -> {
                    if (outLen == 0 || out[outLen - 1] != 'c') out[outLen++] = 'c'
                    i += if (next == 'h') {
                        if (next2 == 'h') {
                            if (next3 == 'h') 4 else 3
                        } else {
                            2
                        }
                    } else {
                        1
                    }
                }
                'k' -> {
                    if (next == 's' && next2 == 'h') {
                        if (outLen == 0 || out[outLen - 1] != 'k') out[outLen++] = 'k'
                        if (outLen == 0 || out[outLen - 1] != 's') out[outLen++] = 's'
                        i += if (next3 == 'h') 4 else 3
                    } else {
                        if (outLen == 0 || out[outLen - 1] != 'k') out[outLen++] = 'k'
                        i += if (next == 'h') 2 else 1
                    }
                }
                'x' -> {
                    if (xAsKsh) {
                        if (outLen == 0 || out[outLen - 1] != 'k') out[outLen++] = 'k'
                        if (outLen == 0 || out[outLen - 1] != 's') out[outLen++] = 's'
                        i += if (next == 'h') 2 else 1
                    } else {
                        if (outLen == 0 || out[outLen - 1] != 'c') out[outLen++] = 'c'
                        i++
                    }
                }
                's', 'p', 'g', 't', 'd', 'b', 'r' -> {
                    if (outLen == 0 || out[outLen - 1] != c) out[outLen++] = c
                    i += if (next == 'h') 2 else 1
                }
                'f' -> {
                    if (outLen == 0 || out[outLen - 1] != 'p') out[outLen++] = 'p'
                    i++
                }
                'j' -> {
                    if (next == 'h') {
                        if (next2 == 'n') {
                            if (outLen == 0 || out[outLen - 1] != 'g') out[outLen++] = 'g'
                            if (outLen == 0 || out[outLen - 1] != 'y') out[outLen++] = 'y'
                            i += 3
                        } else {
                            if (outLen == 0 || out[outLen - 1] != 'j') out[outLen++] = 'j'
                            i += 2
                        }
                    } else if (next == 'n') {
                        if (outLen == 0 || out[outLen - 1] != 'g') out[outLen++] = 'g'
                        if (outLen == 0 || out[outLen - 1] != 'y') out[outLen++] = 'y'
                        i += 2
                    } else {
                        if (outLen == 0 || out[outLen - 1] != 'j') out[outLen++] = 'j'
                        i++
                    }
                }
                'z' -> {
                    if (next == 'n') {
                        if (outLen == 0 || out[outLen - 1] != 'g') out[outLen++] = 'g'
                        if (outLen == 0 || out[outLen - 1] != 'y') out[outLen++] = 'y'
                        i += 2
                    } else {
                        if (outLen == 0 || out[outLen - 1] != 'j') out[outLen++] = 'j'
                        i++
                    }
                }
                'w', 'v' -> {
                    if (outLen == 0 || out[outLen - 1] != 'b') out[outLen++] = 'b'
                    i++
                }
                'q' -> {
                    if (outLen == 0 || out[outLen - 1] != 'k') out[outLen++] = 'k'
                    i++
                }
                'e' -> {
                    if (next == 'e') {
                        if (outLen == 0 || out[outLen - 1] != 'i') out[outLen++] = 'i'
                        i += 2
                    } else {
                        if (outLen == 0 || out[outLen - 1] != 'e') out[outLen++] = 'e'
                        i++
                    }
                }
                'o' -> {
                    if (next == 'o') {
                        if (outLen == 0 || out[outLen - 1] != 'u') out[outLen++] = 'u'
                        i += 2
                    } else if (next == 'u') {
                        if (outLen == 0 || out[outLen - 1] != 'a') out[outLen++] = 'a'
                        if (outLen == 0 || out[outLen - 1] != 'u') out[outLen++] = 'u'
                        i += 2
                    } else {
                        if (outLen == 0 || out[outLen - 1] != 'o') out[outLen++] = 'o'
                        i++
                    }
                }
                else -> {
                    if (outLen == 0 || out[outLen - 1] != c) out[outLen++] = c
                    i++
                }
            }
        }
        if (outLen > 1 && out[outLen - 1] == 'a') outLen--
        return out.concatToString(0, outLen)
    }

    private class CharArraySequence(private val chars: CharArray, override val length: Int) : CharSequence {
        override fun get(index: Int): Char = chars[index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            chars.concatToString(startIndex, endIndex)
    }

    fun skeleton(looseKey: String): String {
        val sb = StringBuilder(looseKey.length)
        for (c in looseKey) {
            if (c != 'a' && c != 'e' && c != 'i' && c != 'o' && c != 'u') sb.append(c)
        }
        return if (sb.isEmpty()) looseKey else sb.toString()
    }

    /** `1 - levenshtein(a, b) / max(len)`, in `[0, 1]`. */
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / maxLen
    }

    /** Zero-allocation [similarity] reusing caller-provided `IntArray` scratch rows when large enough. */
    internal fun similarity(a: String, b: String, prevBuf: IntArray, curBuf: IntArray): Double {
        if (a == b) return 1.0
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        return 1.0 - levenshtein(a, b, prevBuf, curBuf).toDouble() / maxLen
    }

    /**
     * Collapses pure Devanagari vowel-length markers (`aa`->`a`, `ii`->`i`, `uu`->`u`) in an
     * internal [romanize] string so single-vowel Romanized typing (`pat`, `mar`, `dan`, `nam`)
     * matches words containing `ा`/`ी`/`ू` on equal footing with short-vowel words.
     */
    fun singleVowelRoman(romanized: String): String {
        val len = romanized.length
        var hasDouble = false
        for (i in 0 until len - 1) {
            val c = romanized[i]
            if ((c == 'a' || c == 'i' || c == 'u') && romanized[i + 1] == c) {
                hasDouble = true
                break
            }
        }
        if (!hasDouble) return romanized
        val sb = StringBuilder(len)
        var i = 0
        while (i < len) {
            val c = romanized[i]
            if (i + 1 < len && romanized[i + 1] == c && (c == 'a' || c == 'i' || c == 'u')) {
                sb.append(c)
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /**
     * Fine-grained phonetic fidelity in `[0.0, 1.0]` comparing raw lowercase Romanized [lowerLatin]
     * against [devanagariWord] (via its romanization [romanizedWord]).
     *
     * Unlike [looseKey], this preserves aspiration (`kh`/`gh`/`chh`/`jh`/`th`/`dh`/`ph`/`bh`),
     * sibilants (`sh`/`s`), geminate consonants (`nn`/`tt`), and vowel qualities (`i`/`u`/`e`/`o`),
     * while charging small costs for common Nepali typing variations (medial schwa syncope,
     * omitted candrabindu/anusvara `n`, intervocalic `y` glide, `ch`/`chh`, `s`/`sh`, `b`/`v`,
     * and colloquial `v` for `भ`).
     */
    fun precomputeFineKey(lowerLatin: String, xAsKsh: Boolean = false): String =
        fineKey(lowerLatin, vAsBh = false, xAsKsh = xAsKsh)

    fun phoneticFidelity(
        lowerLatin: String,
        devanagariWord: String,
        romanizedWord: String = romanize(devanagariWord),
        strictAspiration: Boolean = false,
        precomputedQueryNoKsha: String? = null,
        precomputedQueryVBhNoKsha: String? = null,
        precomputedTargetNoKsha: String? = null,
        buf0: DoubleArray? = null,
        buf1: DoubleArray? = null,
        buf2: DoubleArray? = null,
    ): Double {
        val hasKsha = devanagariWord.contains("\u0915\u094D\u0937")
        val targetKey = if (!hasKsha && precomputedTargetNoKsha != null) {
            precomputedTargetNoKsha
        } else {
            fineKey(romanizedWord, vAsBh = false, xAsKsh = hasKsha)
        }
        if (targetKey.isEmpty()) return 0.0
        val queryStandard = if (!hasKsha && precomputedQueryNoKsha != null) {
            precomputedQueryNoKsha
        } else {
            fineKey(lowerLatin, vAsBh = false, xAsKsh = hasKsha)
        }
        if (queryStandard.isEmpty()) return 0.0
        var best = fineSimilarity(queryStandard, targetKey, strictAspiration, buf0, buf1, buf2)
        if (lowerLatin.any { it == 'v' || it == 'w' } && devanagariWord.contains('\u092D')) {
            val queryVBh = if (!hasKsha && precomputedQueryVBhNoKsha != null) {
                precomputedQueryVBhNoKsha
            } else {
                fineKey(lowerLatin, vAsBh = true, xAsKsh = hasKsha)
            }
            val vBhSim = (fineSimilarity(queryVBh, targetKey, strictAspiration, buf0, buf1, buf2) - 0.03)
                .coerceAtLeast(0.0)
            if (vBhSim > best) best = vBhSim
        }
        return best
    }

    fun precomputeFineKeyVBh(lowerLatin: String): String? =
        if (lowerLatin.any { it == 'v' || it == 'w' }) fineKey(lowerLatin, vAsBh = true, xAsKsh = false) else null

    /**
     * Combined fidelity + unrequested aspiration flip count avoiding duplicate `fineKey` passes.
     */
    fun unrequestedAspirationCount(
        lowerLatin: String,
        romanizedWord: String,
        precomputedQueryNoKsha: String? = null,
        precomputedTargetNoKsha: String? = null,
    ): Int {
        val q = precomputedQueryNoKsha ?: fineKey(lowerLatin, vAsBh = false, xAsKsh = false)
        val t = precomputedTargetNoKsha ?: fineKey(romanizedWord, vAsBh = false, xAsKsh = false)
        return unrequestedAspirationCountFromKeys(q, t)
    }

    private fun unrequestedAspirationCountFromKeys(q: String, t: String): Int {
        if (q.length != t.length || q.isEmpty()) return 0
        var flips = 0
        for (i in q.indices) {
            val a = q[i]
            val b = t[i]
            if (a == b) continue
            if (isAspirationPair(a, b) && b.isUpperCase()) {
                flips++
            } else if (!isAspirationPair(a, b)) {
                return 0
            }
        }
        return flips
    }

    private fun fineKey(latin: String, vAsBh: Boolean, xAsKsh: Boolean): String {
        val sb = StringBuilder(latin.length)
        var i = 0
        val n = latin.length
        while (i < n) {
            val c = latin[i].lowercaseChar()
            if (c !in 'a'..'z') {
                i++
                continue
            }
            val next = if (i + 1 < n) latin[i + 1].lowercaseChar() else '\u0000'
            val next2 = if (i + 2 < n) latin[i + 2].lowercaseChar() else '\u0000'
            when {
                c == 'k' && next == 's' && next2 == 'h' -> { sb.append('X'); i += 3 }
                c == 'c' && next == 'h' && next2 == 'h' -> { sb.append('C'); i += 3 }
                c == 'c' && next == 'h' -> { sb.append('c'); i += 2 }
                c == 'k' && next == 'h' -> { sb.append('K'); i += 2 }
                c == 'g' && next == 'h' -> { sb.append('G'); i += 2 }
                c == 'j' && next == 'h' -> { sb.append('J'); i += 2 }
                c == 't' && next == 'h' -> { sb.append('T'); i += 2 }
                c == 'd' && next == 'h' -> { sb.append('D'); i += 2 }
                c == 'p' && next == 'h' -> { sb.append('P'); i += 2 }
                c == 'b' && next == 'h' -> { sb.append('B'); i += 2 }
                c == 's' && next == 'h' -> { sb.append('S'); i += 2 }
                (c == 'g' && next == 'y') || (c == 'j' && next == 'n') -> { sb.append('Q'); i += 2 }
                c == 'e' && next == 'e' -> { appendVowel(sb, 'i'); i += 2 }
                c == 'i' && next == 'i' -> { appendVowel(sb, 'i'); i += 2 }
                c == 'o' && next == 'o' -> { appendVowel(sb, 'u'); i += 2 }
                c == 'u' && next == 'u' -> { appendVowel(sb, 'u'); i += 2 }
                c == 'a' && next == 'a' -> { appendVowel(sb, 'a'); i += 2 }
                c == 'o' && next == 'u' -> { appendVowel(sb, 'a'); appendVowel(sb, 'u'); i += 2 }
                c == 'x' -> { sb.append(if (xAsKsh) 'X' else 'C'); i++ }
                c == 'f' -> { sb.append('P'); i++ }
                c == 'v' || c == 'w' -> { sb.append(if (vAsBh) 'B' else 'v'); i++ }
                c == 'q' -> { sb.append('k'); i++ }
                c == 'z' -> { sb.append('j'); i++ }
                c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' -> { appendVowel(sb, c); i++ }
                else -> { sb.append(c); i++ }
            }
        }
        if (sb.length > 1 && sb[sb.length - 1] == 'a') sb.setLength(sb.length - 1)
        return sb.toString()
    }

    private fun appendVowel(sb: StringBuilder, v: Char) {
        if (sb.isEmpty() || sb[sb.length - 1] != v) sb.append(v)
    }

    private fun fineSimilarity(
        a: String,
        b: String,
        strictAspiration: Boolean = false,
        buf0: DoubleArray? = null,
        buf1: DoubleArray? = null,
        buf2: DoubleArray? = null,
    ): Double {
        if (a == b) return 1.0
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        val needed = b.length + 1
        val b0: DoubleArray
        val b1: DoubleArray
        val b2: DoubleArray
        if (buf0 != null && buf1 != null && buf2 != null &&
            buf0.size >= needed && buf1.size >= needed && buf2.size >= needed
        ) {
            b0 = buf0
            b1 = buf1
            b2 = buf2
        } else {
            b0 = DoubleArray(needed)
            b1 = DoubleArray(needed)
            b2 = DoubleArray(needed)
        }
        val d = if (strictAspiration) {
            WeightedEditDistance.distance(
                a = a,
                b = b,
                maxCost = maxLen.toDouble(),
                buf0 = b0,
                buf1 = b1,
                buf2 = b2,
                substitution = { x, y -> fineSubCostStrict(x, y) },
                insertion = { c, _ -> fineInsDelCostStrict(c) },
                deletion = { c, _ -> fineInsDelCostStrict(c) },
                transposition = 0.85,
            )
        } else {
            WeightedEditDistance.distance(
                a = a,
                b = b,
                maxCost = maxLen.toDouble(),
                buf0 = b0,
                buf1 = b1,
                buf2 = b2,
                substitution = { x, y -> fineSubCost(x, y) },
                insertion = { c, _ -> fineInsDelCost(c) },
                deletion = { c, _ -> fineInsDelCost(c) },
                transposition = 0.85,
            )
        }
        if (d == WeightedEditDistance.EXCEEDED) return 0.0
        return (1.0 - d / maxLen).coerceIn(0.0, 1.0)
    }

    private fun fineInsDelCost(c: Char): Double = when (c) {
        'a', 'n', 'y' -> 0.35
        else -> 1.0
    }

    private fun fineInsDelCostStrict(c: Char): Double = when (c) {
        'n', 'y' -> 0.35
        'a' -> 0.55
        else -> 1.0
    }

    private fun fineSubCost(x: Char, y: Char): Double = when {
        x == y -> 0.0
        (x == 'c' && y == 'C') || (x == 'C' && y == 'c') -> 0.25
        (x == 's' && y == 'S') || (x == 'S' && y == 's') -> 0.30
        (x == 'b' && y == 'v') || (x == 'v' && y == 'b') -> 0.30
        else -> 1.0
    }

    private fun fineSubCostStrict(x: Char, y: Char): Double = when {
        x == y -> 0.0
        (x == 'c' && y == 'C') || (x == 'C' && y == 'c') -> 0.25
        (x == 's' && y == 'S') || (x == 'S' && y == 's') -> 0.30
        (x == 'b' && y == 'v') || (x == 'v' && y == 'b') -> 0.30
        // Stronger penalty for unrequested aspiration flips (`k/kh`, `g/gh`, `t/th`, `d/dh`, `p/ph`, `b/bh`)
        // so `khitab` prefers `खिताब` over `किताब` and `garam` prefers `गरम` over `घरमा`.
        isAspirationPair(x, y) -> 1.35
        else -> 1.0
    }

    private fun isAspirationPair(x: Char, y: Char): Boolean =
        (x == 'k' && y == 'K') || (x == 'K' && y == 'k') ||
            (x == 'g' && y == 'G') || (x == 'G' && y == 'g') ||
            (x == 't' && y == 'T') || (x == 'T' && y == 't') ||
            (x == 'd' && y == 'D') || (x == 'D' && y == 'd') ||
            (x == 'p' && y == 'P') || (x == 'P' && y == 'p') ||
            (x == 'b' && y == 'B') || (x == 'B' && y == 'b') ||
            (x == 'j' && y == 'J') || (x == 'J' && y == 'j')

    fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val needed = b.length + 1
        return levenshtein(a, b, IntArray(needed), IntArray(needed))
    }

    internal fun levenshtein(a: String, b: String, prevBuf: IntArray, curBuf: IntArray): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val m = b.length
        val needed = m + 1
        var prev = if (prevBuf.size >= needed) prevBuf else IntArray(needed)
        var cur = if (curBuf.size >= needed) curBuf else IntArray(needed)
        for (j in 0..m) prev[j] = j
        for (i in 1..a.length) {
            val ca = a[i - 1]
            cur[0] = i
            for (j in 1..m) {
                val cost = if (ca == b[j - 1]) 0 else 1
                val bestDelIns = if (cur[j - 1] < prev[j]) cur[j - 1] + 1 else prev[j] + 1
                val sub = prev[j - 1] + cost
                cur[j] = if (bestDelIns < sub) bestDelIns else sub
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[m]
    }

    private fun consonantRoman(c: Char): String = when (c) {
        '\u0915' -> "k"
        '\u0916' -> "kh"
        '\u0917' -> "g"
        '\u0918' -> "gh"
        '\u0919' -> "ng"
        '\u091A' -> "ch"
        '\u091B' -> "chh"
        '\u091C' -> "j"
        '\u091D' -> "jh"
        '\u091E' -> "n"
        '\u091F' -> "t"
        '\u0920' -> "th"
        '\u0921' -> "d"
        '\u0922' -> "dh"
        '\u0923' -> "n"
        '\u0924' -> "t"
        '\u0925' -> "th"
        '\u0926' -> "d"
        '\u0927' -> "dh"
        '\u0928', '\u0929' -> "n"
        '\u092A' -> "p"
        '\u092B' -> "ph"
        '\u092C' -> "b"
        '\u092D' -> "bh"
        '\u092E' -> "m"
        '\u092F' -> "y"
        '\u0930', '\u0931' -> "r"
        '\u0932', '\u0933', '\u0934' -> "l"
        '\u0935' -> "w"
        '\u0936', '\u0937' -> "sh"
        '\u0938' -> "s"
        '\u0939' -> "h"
        '\u0958' -> "k"
        '\u0959' -> "kh"
        '\u095A' -> "g"
        '\u095B' -> "z"
        '\u095C' -> "r"
        '\u095D' -> "rh"
        '\u095E' -> "f"
        '\u095F' -> "y"
        else -> ""
    }

    private fun nuktaRoman(c: Char): String? = when (c) {
        '\u0921' -> "r"
        '\u0922' -> "rh"
        '\u092B' -> "f"
        '\u091C' -> "z"
        else -> null
    }

    private fun matraRoman(c: Char): String = when (c) {
        '\u093E' -> "aa"
        '\u093F' -> "i"
        '\u0940' -> "ii"
        '\u0941' -> "u"
        '\u0942' -> "uu"
        '\u0943' -> "ri"
        '\u0944' -> "rii"
        '\u0945', '\u0946', '\u0947' -> "e"
        '\u0948' -> "ai"
        '\u0949', '\u094A', '\u094B' -> "o"
        '\u094C' -> "au"
        else -> ""
    }

    private fun independentVowelRoman(c: Char): String? = when (c) {
        '\u0905' -> "a"
        '\u0906' -> "aa"
        '\u0907' -> "i"
        '\u0908' -> "ii"
        '\u0909' -> "u"
        '\u090A' -> "uu"
        '\u090B' -> "ri"
        '\u090D', '\u090E', '\u090F' -> "e"
        '\u0910' -> "ai"
        '\u0911', '\u0912', '\u0913' -> "o"
        '\u0914' -> "au"
        '\u0950' -> "om"
        else -> null
    }
}

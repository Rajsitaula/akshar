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

/**
 * Rule-based Romanized-Nepali to Devanagari generator for words that are not in the lexicon.
 *
 * The input is segmented greedily into consonant and vowel units (`ksh`, `chh`, `shr`, `gy`, `kh`,
 * `gh`, `ch`, `jh`, `th`, `dh`, `ph`, `bh`, `sh`, single letters, `aa`/`ai`/`au`/`ee`/`oo`/...).
 * Every unit has weighted Devanagari alternatives and a beam search over the resulting lattice picks
 * the most likely spellings. Adjacent consonants form a conjunct with halanta (`st` -> `स्त`,
 * `tr` -> `त्र`) or, less likely, keep their inherent schwa; `n`/`m` before a consonant may become a
 * homorganic nasal (`ङ्`, `ञ्`, `न्`, `म्`) or anusvara/candrabindu; `ri` after a consonant may be the
 * vowel sign `ृ`.
 */
internal object PhoneticSyllableLattice {

    class Generated(val text: String, val logScore: Double)

    private class Option(val text: String, val logWeight: Double)

    private sealed class LatticeUnit

    private class Cons(
        val latin: String,
        val options: List<Option>,
        val nasalModifiers: List<Option>,
    ) : LatticeUnit()

    private class Vow(val latin: String, val matra: List<Option>, val independent: List<Option>) : LatticeUnit()

    private class State(
        val text: String,
        val score: Double,
        val pendingConsonant: Boolean,
        val skipNext: Boolean,
    )

    private const val BEAM_WIDTH = 48

    private val LOG_SCHWA_BETWEEN = ln(0.42)
    private val LOG_FINAL_HALANTA = ln(0.18)
    private val STATE_SCORE_ORDER = Comparator<State> { a, b -> b.score.compareTo(a.score) }

    fun generate(latinWord: String, maxResults: Int = 8, enhancedMode: Boolean = false): List<Generated> {
        val units = tokenize(latinWord.lowercase(), enhancedMode)
        if (units.isEmpty()) return emptyList()

        var beam = listOf(State("", 0.0, pendingConsonant = false, skipNext = false))
        for ((index, unit) in units.withIndex()) {
            val next = ArrayList<State>()
            val following = units.getOrNull(index + 1)
            for (state in beam) {
                if (state.skipNext) {
                    next.add(State(state.text, state.score, pendingConsonant = false, skipNext = false))
                    continue
                }
                when (unit) {
                    is Cons -> expandConsonant(state, unit, following, next)
                    is Vow -> {
                        val opts = if (state.pendingConsonant) unit.matra else unit.independent
                        for (o in opts) next.add(State(state.text + o.text, state.score + o.logWeight, false, false))
                    }
                }
            }
            beam = prune(next)
        }

        val finals = ArrayList<State>()
        for (state in beam) {
            finals.add(state)
            if (state.pendingConsonant) {
                finals.add(State(state.text + DevanagariScript.VIRAMA, state.score + LOG_FINAL_HALANTA, false, false))
            }
        }
        finals.sortWith(STATE_SCORE_ORDER)
        val best = LinkedHashMap<String, Double>()
        for (s in finals) {
            if (s.text.isEmpty()) continue
            val text = DevanagariUnicodeComposer.normalizeDevanagari(s.text)
            if (text !in best) best[text] = s.score
        }
        return best.entries.take(maxResults).map { Generated(it.key, it.value) }
    }

    private fun expandConsonant(state: State, unit: Cons, following: LatticeUnit?, out: MutableList<State>) {
        val vocalicR = unit.latin == "r" && state.pendingConsonant && following is Vow && following.latin == "i"
        for (o in unit.options) {
            if (state.pendingConsonant) {
                out.add(State(state.text + DevanagariScript.VIRAMA + o.text, state.score + o.logWeight, true, false))
                out.add(State(state.text + o.text, state.score + o.logWeight + LOG_SCHWA_BETWEEN, true, false))
            } else {
                out.add(State(state.text + o.text, state.score + o.logWeight, true, false))
            }
        }
        if (vocalicR) {
            // C + "ri" -> C + ृ (कृषि, दृष्टि, पृथ्वी); the following "i" unit is consumed.
            val weight = vocalicRWeight(state.text.lastOrNull())
            out.add(State(state.text + DevanagariScript.VOWEL_SIGN_VOCALIC_R, state.score + ln(weight), false, true))
        }
        if (!state.pendingConsonant && state.text.isNotEmpty()) {
            for (m in unit.nasalModifiers) {
                out.add(State(state.text + m.text, state.score + m.logWeight, false, false))
            }
        }
    }

    /** Likelihood of `C + ri` meaning `C + ृ` rather than `C + ्रि`, by the preceding consonant. */
    private fun vocalicRWeight(consonant: Char?): Double = when (consonant) {
        '\u0915', '\u092E' -> 0.95 // कृ मृ (कृषि, कृपया, मृत्यु)
        '\u0926', '\u0917', '\u0939', '\u0927' -> 0.9 // दृ गृ हृ धृ (दृष्टि, गृह, हृदय)
        '\u0928', '\u0935', '\u092C' -> 0.75 // नृ वृ बृ (नृत्य, वृद्धि)
        '\u0938', '\u0936', '\u092A' -> 0.6 // सृ शृ पृ (सृष्टि, शृङ्खला, पृथ्वी)
        '\u0924' -> 0.35 // त्रि is far more common than तृ
        else -> 0.5
    }

    private fun prune(states: MutableList<State>): List<State> {
        states.sortWith(STATE_SCORE_ORDER)
        val seen = HashSet<String>()
        val result = ArrayList<State>(BEAM_WIDTH)
        for (s in states) {
            val key = s.text + (if (s.pendingConsonant) "|c" else "|v") + (if (s.skipNext) "|s" else "")
            if (seen.add(key)) {
                result.add(s)
                if (result.size >= BEAM_WIDTH) break
            }
        }
        return result
    }

    // ---------------------------------------------------------------------------------------------
    // Tokenization

    private val NASAL_VOWEL_PATTERNS = listOf("aaun", "aun", "aen", "ain")

    private val VOWEL_PATTERNS = listOf(
        "aai", "aau", "aa", "ai", "au", "ae", "ao", "ee", "ii", "oo", "uu", "ei", "ou",
        "ia", "iu", "ui", "eo", "oe", "a", "i", "u", "e", "o",
    )

    private val CONSONANT_PATTERNS = listOf(
        "ksh", "chh", "shr", "kx", "kh", "gh", "ch", "jh", "th", "dh", "ph", "bh", "sh", "gy", "jn",
        "k", "g", "c", "j", "t", "d", "n", "p", "f", "b", "m", "y", "r", "l", "v", "w", "s", "h", "x", "q", "z",
    )

    private val SANSKRIT_X_INITIAL_STEMS = listOf(
        "xetra", "xama", "xamta", "xaya", "xatri", "xetri", "xiti", "xati",
    )

    private fun isVowelStart(s: String, i: Int): Boolean = i < s.length && s[i] in "aeiou"

    private val SANSKRIT_JN_PREFIXES = listOf("", "a", "vi", "bi", "san", "sam", "pra", "su", "abhi", "anu", "upa", "pari")

    private fun isSanskritJnContext(s: String, start: Int): Boolean {
        val prefix = s.substring(0, start)
        return SANSKRIT_JN_PREFIXES.any { prefix == it || prefix.endsWith(it) && it.length >= 2 }
    }

    private fun tokenize(input: String, enhancedMode: Boolean = false): List<LatticeUnit> {
        val s = input.filter { it in 'a'..'z' }
        val units = ArrayList<LatticeUnit>()
        var i = 0
        while (i < s.length) {
            if (enhancedMode && i >= 2 && s.startsWith("haru", i)) {
                val afterHaru = s.substring(i + 4)
                val looksLikePlural = afterHaru.isEmpty() ||
                    afterHaru == "ko" || afterHaru == "ka" || afterHaru == "ki" ||
                    afterHaru == "le" || afterHaru == "lai" || afterHaru == "ma" ||
                    afterHaru == "bata" || afterHaru == "sanga" || afterHaru == "sita" ||
                    afterHaru == "samma" || afterHaru == "dekhi" || afterHaru == "prati" ||
                    afterHaru == "mathi" || afterHaru == "dwara" || afterHaru.startsWith("madhye")
                if (looksLikePlural) {
                    units.add(Cons("haru", opts("\u0939\u0930\u0942" to 0.95, "\u0939\u0930\u0941" to 0.35), emptyList()))
                    i += 4
                    continue
                }
            }
            val nasalVowel = NASAL_VOWEL_PATTERNS.firstOrNull { pat ->
                s.startsWith(pat, i) && !isVowelStart(s, i + pat.length)
            }
            if (nasalVowel != null) {
                val isFinal = i + nasalVowel.length == s.length
                units.add(nasalVowelUnit(nasalVowel, isFinal))
                i += nasalVowel.length
                continue
            }
            val vowel = VOWEL_PATTERNS.firstOrNull { s.startsWith(it, i) }
            if (vowel != null) {
                val isFinal = i + vowel.length == s.length
                units.add(vowelUnit(vowel, isFinal, s, i, enhancedMode))
                i += vowel.length
                continue
            }
            var pattern = CONSONANT_PATTERNS.firstOrNull { s.startsWith(it, i) } ?: s.substring(i, i + 1)
            // "gy"/"jn" only denote ज्ञ before a vowel; in enhancedMode also prevent cross-morpheme
            // `rajniti` -> `रज्ञिति` by requiring a Sanskrit prefix for `jn`.
            if ((pattern == "gy" || pattern == "jn") && !isVowelStart(s, i + 2)) pattern = pattern.substring(0, 1)
            if (enhancedMode && pattern == "jn" && !isSanskritJnContext(s, i)) pattern = "j"
            val end = i + pattern.length
            // Word-final "ng" is ङ (भन्ज्याङ, सुरुङ).
            if (pattern == "n" && end < s.length && s[end] == 'g' && end + 1 == s.length) {
                units.add(Cons("ng", opts("\u0919" to 0.9, "\u0919\u094D\u0917" to 0.3), nasal(0.35, 0.2)))
                i = end + 1
                continue
            }
            val prevIsVowel = units.lastOrNull() is Vow
            units.add(consonantUnit(pattern, s, i, end, prevIsVowel, enhancedMode))
            i = end
        }
        return units
    }

    private fun isSanskritXContext(s: String, start: Int, end: Int, isKx: Boolean): Boolean {
        val prefix = s.substring(0, start)
        val tail = s.substring(end)
        if (isKx) {
            if ((prefix == "si" || prefix == "pa") &&
                (tail == "u" || tail == "au" || tail == "in" || tail == "an" || tail == "aun")
            ) {
                return false
            }
            return prefix == "a" || prefix == "pa" || prefix == "mo" || prefix == "su" ||
                prefix == "di" || prefix == "bi" || prefix == "bhi" || prefix == "si" ||
                prefix == "shi" || prefix == "la" || prefix == "ka" || prefix == "da" ||
                prefix.endsWith("ri") || prefix.endsWith("ra") || prefix.endsWith("pe") ||
                prefix.endsWith("mi") || prefix.endsWith("ti") || prefix.endsWith("ya")
        }
        if (start == 0) {
            if (SANSKRIT_X_INITIAL_STEMS.any { s.startsWith(it) }) return true
            return s.startsWith("xan") && s.length > 3
        }
        return prefix.endsWith("la") || prefix.endsWith("ra") || prefix.endsWith("si") ||
            prefix.endsWith("shi") || prefix.endsWith("pari") || prefix.endsWith("prati") ||
            prefix.endsWith("sami") || prefix == "da" || prefix == "di" || prefix == "su" ||
            prefix == "ri" || prefix == "bi" || prefix == "bhi"
    }

    private fun consonantUnit(
        p: String,
        s: String,
        start: Int,
        end: Int,
        prevIsVowel: Boolean,
        enhancedMode: Boolean = false,
    ): Cons {
        val nextIsConsonant = end < s.length && !isVowelStart(s, end)
        val atEnd = end >= s.length
        val nextTwo = if (end < s.length) s.substring(end, minOf(end + 3, s.length)) else ""
        val options: List<Option> = when (p) {
            "ksh" -> opts("\u0915\u094D\u0937" to 1.0)
            "chh" -> opts("\u091B" to 1.0)
            "shr" -> opts("\u0936\u094D\u0930" to 1.0, "\u0938\u094D\u0930" to 0.3)
            "kx" -> if (isSanskritXContext(s, start, end, isKx = true)) {
                opts("\u0915\u094D\u0937" to 0.95, "\u0915\u094D\u091B" to 0.35)
            } else {
                opts("\u0915\u094D\u091B" to 0.95, "\u0915\u094D\u0937" to 0.35)
            }
            "kh" -> opts("\u0916" to 1.0)
            "gh" -> opts("\u0918" to 1.0)
            "ch" -> opts("\u091A" to 0.85, "\u091B" to 0.6)
            "jh" -> opts("\u091D" to 1.0)
            "th" -> opts("\u0925" to 0.8, "\u0920" to 0.6)
            "dh" -> opts("\u0927" to 0.8, "\u0922" to 0.5)
            "ph" -> opts("\u092B" to 1.0)
            "bh" -> opts("\u092D" to 1.0)
            "sh" -> opts("\u0936" to 0.8, "\u0937" to 0.6, "\u0938" to 0.3)
            "gy", "jn" -> opts("\u091C\u094D\u091E" to 0.85, "\u0917\u094D\u092F" to 0.45)
            "k" -> opts("\u0915" to 1.0)
            "g" -> opts("\u0917" to 1.0)
            "c" -> if (enhancedMode && (atEnd || nextTwo.startsWith("a") || nextTwo.startsWith("o") ||
                    nextTwo.startsWith("u") || nextTwo.startsWith("l") || nextTwo.startsWith("r") ||
                    nextTwo.startsWith("k") || nextTwo.startsWith("t"))
            ) {
                opts("\u0915" to 0.85, "\u091A" to 0.55, "\u091B" to 0.3)
            } else if (enhancedMode && (nextTwo.startsWith("i") || nextTwo.startsWith("e") || nextTwo.startsWith("y"))) {
                opts("\u0938" to 0.70, "\u091A" to 0.65, "\u0915" to 0.35)
            } else {
                opts("\u091A" to 0.7, "\u091B" to 0.4, "\u0915" to 0.3)
            }
            "j" -> opts("\u091C" to 1.0)
            "t" -> opts("\u0924" to 0.8, "\u091F" to 0.6)
            "d" -> opts("\u0926" to 0.8, "\u0921" to 0.6)
            "n" -> when {
                nextTwo.startsWith("k") || nextTwo.startsWith("g") -> opts("\u0919" to 0.75, "\u0928" to 0.45)
                nextTwo.startsWith("c") || nextTwo.startsWith("j") -> if (enhancedMode) {
                    opts("\u091E" to 0.72, "\u0928" to 0.68)
                } else {
                    opts("\u0928" to 0.7, "\u091E" to 0.5)
                }
                atEnd || nextIsConsonant -> opts("\u0928" to 1.0)
                else -> opts("\u0928" to 1.0, "\u0923" to 0.15)
            }
            "p" -> opts("\u092A" to 1.0)
            "f" -> opts("\u092B" to 1.0)
            "b" -> opts("\u092C" to 0.9, "\u0935" to 0.4)
            "m" -> opts("\u092E" to 1.0)
            "y" -> opts("\u092F" to 1.0)
            "r" -> opts("\u0930" to 1.0)
            "l" -> opts("\u0932" to 1.0)
            "v", "w" -> opts("\u0935" to 1.0)
            "s" -> opts("\u0938" to 0.9, "\u0936" to 0.4, "\u0937" to 0.25)
            "h" -> opts("\u0939" to 1.0)
            "x" -> if (isSanskritXContext(s, start, end, isKx = false)) {
                opts("\u0915\u094D\u0937" to 0.95, "\u091B" to 0.35, "\u0915\u094D\u0938" to 0.2)
            } else {
                opts("\u091B" to 0.95, "\u0915\u094D\u0937" to 0.35, "\u0915\u094D\u0938" to 0.15)
            }
            "q" -> opts("\u0915" to 1.0)
            "z" -> opts("\u091C" to 1.0)
            else -> emptyList()
        }
        val nasalMods = when {
            (p == "n" || p == "m") && prevIsVowel && nextIsConsonant -> nasal(0.5, 0.3)
            p == "n" && prevIsVowel && atEnd -> nasal(0.3, 0.2)
            else -> emptyList()
        }
        return Cons(p, options, nasalMods)
    }

    private fun nasalVowelUnit(v: String, isFinal: Boolean): Vow = when (v) {
        "aaun" -> Vow(
            v,
            opts("\u093E\u0909\u0901" to 0.9, "\u093E\u090A\u0901" to 0.8, "\u093E\u0914\u0902" to 0.55),
            opts("\u0906\u0909\u0901" to 0.9, "\u0906\u090A\u0901" to 0.8),
        )
        "aun" -> if (isFinal) {
            Vow(
                v,
                opts("\u093E\u0909\u0901" to 0.85, "\u094C\u0902" to 0.85, "\u093E\u090A\u0901" to 0.75, "\u094C\u0928" to 0.35),
                opts("\u0914\u0902" to 0.85, "\u0909\u0901" to 0.75, "\u0906\u0909\u0901" to 0.7, "\u0914\u0928" to 0.35),
            )
        } else {
            Vow(
                v,
                opts("\u093E\u0909\u0901" to 0.85, "\u094C\u0902" to 0.8, "\u094C\u0928" to 0.35),
                opts("\u0906\u0909\u0901" to 0.85, "\u0914\u0902" to 0.75, "\u0909\u0901" to 0.65),
            )
        }
        "aen" -> Vow(
            v,
            opts("\u090F\u0901" to 0.85, "\u093E\u090F\u0901" to 0.8, "\u090F\u0928" to 0.4),
            opts("\u0906\u090F\u0901" to 0.85, "\u090F\u0901" to 0.7, "\u0906\u090F\u0928" to 0.4),
        )
        "ain" -> Vow(
            v,
            opts("\u0948\u0902" to 0.85, "\u0907\u0901" to 0.5, "\u0948\u0928" to 0.45),
            opts("\u0910\u0902" to 0.85, "\u0905\u0907\u0901" to 0.65, "\u0910\u0928" to 0.45),
        )
        else -> Vow(v, opts("" to 1.0), opts("" to 1.0))
    }

    private fun vowelUnit(
        v: String,
        isFinal: Boolean,
        fullWord: String = "",
        startIndex: Int = 0,
        enhancedMode: Boolean = false,
    ): Vow = when (v) {
        "a" -> if (isFinal) {
            val favorFinalAa = enhancedMode && fullWord.length >= 5 && (
                fullWord.endsWith("ma") || fullWord.endsWith("ka") || fullWord.endsWith("ta") ||
                    fullWord.endsWith("dwara") || fullWord.endsWith("bata")
                )
            if (favorFinalAa) {
                Vow(v, opts("\u093E" to 0.82, "" to 0.50), opts("\u0905" to 0.8, "\u0906" to 0.5))
            } else {
                Vow(v, opts("" to 0.65, "\u093E" to 0.6), opts("\u0905" to 0.8, "\u0906" to 0.5))
            }
        } else {
            Vow(v, opts("" to 0.8, "\u093E" to 0.55), opts("\u0905" to 0.8, "\u0906" to 0.5))
        }
        "aa" -> Vow(v, opts("\u093E" to 1.0), opts("\u0906" to 1.0))
        "ai" -> Vow(v, opts("\u0948" to 0.75, "\u093E\u0908" to 0.55, "\u093E\u0907" to 0.35), opts("\u0910" to 0.75, "\u0906\u0908" to 0.5))
        "aai" -> Vow(v, opts("\u093E\u0908" to 0.8, "\u093E\u0907" to 0.5), opts("\u0906\u0908" to 0.8, "\u0906\u0907" to 0.5))
        "au" -> if (enhancedMode && fullWord.startsWith("nu", startIndex + 2)) {
            Vow(v, opts("\u093E\u0909" to 0.88, "\u094C" to 0.55), opts("\u0906\u0909" to 0.88, "\u0914" to 0.55))
        } else {
            Vow(v, opts("\u094C" to 0.75, "\u093E\u0909" to 0.55), opts("\u0914" to 0.75, "\u0906\u0909" to 0.5))
        }
        "aau" -> Vow(
            v,
            opts("\u093E\u0909" to 0.85, "\u093E\u0909\u0901" to 0.7, "\u094C" to 0.3),
            opts("\u0906\u0909" to 0.85, "\u0906\u0909\u0901" to 0.75),
        )
        "ae" -> if (isFinal) {
            Vow(
                v,
                opts("\u090F" to 0.75, "\u093E\u090F" to 0.65, "\u090F\u0901" to 0.55, "\u093E\u090F\u0901" to 0.5, "\u0948" to 0.4),
                opts("\u0906\u090F" to 0.75, "\u090F" to 0.7, "\u0906\u090F\u0901" to 0.55, "\u0910" to 0.45),
            )
        } else {
            Vow(
                v,
                opts("\u090F" to 0.75, "\u093E\u090F" to 0.65, "\u0948" to 0.45),
                opts("\u0906\u090F" to 0.75, "\u090F" to 0.7, "\u0910" to 0.45),
            )
        }
        "ao" -> Vow(
            v,
            opts("\u093E\u0913" to 0.75, "\u094B" to 0.65, "\u0913" to 0.45),
            opts("\u0906\u0913" to 0.75, "\u0913" to 0.7),
        )
        "ia" -> Vow(
            v,
            opts("\u093F\u092F\u093E" to 0.75, "\u093F\u0906" to 0.4),
            opts("\u0907\u092F\u093E" to 0.75, "\u0907\u0906" to 0.4),
        )
        "iu" -> Vow(
            v,
            opts("\u093F\u0909" to 0.85, "\u093F\u0909\u0901" to 0.5),
            opts("\u0907\u0909" to 0.85),
        )
        "ui" -> Vow(
            v,
            opts("\u0941\u0908" to 0.75, "\u0941\u0907" to 0.7),
            opts("\u0909\u0907" to 0.75, "\u0909\u0908" to 0.65),
        )
        "eo" -> Vow(v, opts("\u0947\u0913" to 0.8), opts("\u090F\u0913" to 0.8))
        "oe" -> Vow(v, opts("\u094B\u090F" to 0.8), opts("\u0913\u090F" to 0.8))
        "i" -> if (isFinal) {
            Vow(v, opts("\u0940" to 0.75, "\u093F" to 0.7), opts("\u0907" to 0.8, "\u0908" to 0.6))
        } else {
            Vow(v, opts("\u093F" to 0.8, "\u0940" to 0.55), opts("\u0907" to 0.8, "\u0908" to 0.5))
        }
        "ee", "ii" -> Vow(v, opts("\u0940" to 1.0), opts("\u0908" to 1.0))
        "u" -> Vow(v, opts("\u0941" to 0.8, "\u0942" to 0.5), opts("\u0909" to 0.8, "\u090A" to 0.45))
        "oo", "uu" -> Vow(v, opts("\u0942" to 1.0), opts("\u090A" to 1.0))
        "e" -> Vow(v, opts("\u0947" to 1.0), opts("\u090F" to 1.0))
        "ei" -> Vow(v, opts("\u0948" to 0.6, "\u0947\u0908" to 0.4), opts("\u0910" to 0.6, "\u090F\u0908" to 0.4))
        "o" -> Vow(v, opts("\u094B" to 1.0), opts("\u0913" to 1.0))
        "ou" -> Vow(v, opts("\u094C" to 0.8, "\u094B\u0909" to 0.3), opts("\u0914" to 0.8))
        else -> Vow(v, opts("" to 1.0), opts("" to 1.0))
    }

    private fun nasal(anusvara: Double, candrabindu: Double): List<Option> =
        opts("\u0902" to anusvara, "\u0901" to candrabindu)

    private fun opts(vararg pairs: Pair<String, Double>): List<Option> = pairs.map { Option(it.first, ln(it.second)) }
}

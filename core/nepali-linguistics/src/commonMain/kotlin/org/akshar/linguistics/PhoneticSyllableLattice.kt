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
        val seenPending = HashSet<String>(BEAM_WIDTH * 2)
        val seenReady = HashSet<String>(BEAM_WIDTH * 2)
        var seenPendingSkip: HashSet<String>? = null
        var seenReadySkip: HashSet<String>? = null
        val result = ArrayList<State>(BEAM_WIDTH)
        for (s in states) {
            val added = if (!s.skipNext) {
                if (s.pendingConsonant) seenPending.add(s.text) else seenReady.add(s.text)
            } else if (s.pendingConsonant) {
                val set = seenPendingSkip ?: HashSet<String>().also { seenPendingSkip = it }
                set.add(s.text)
            } else {
                val set = seenReadySkip ?: HashSet<String>().also { seenReadySkip = it }
                set.add(s.text)
            }
            if (added) {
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
                    units.add(UNIT_HARU)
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
                units.add(UNIT_FINAL_NG)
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
        val nextCh = if (end < s.length) s[end] else '\u0000'
        val options: List<Option> = when (p) {
            "ksh" -> OPT_KSH
            "chh" -> OPT_CHH
            "shr" -> OPT_SHR
            "kx" -> if (isSanskritXContext(s, start, end, isKx = true)) OPT_KX_SANSKRIT else OPT_KX_CHAT
            "kh" -> OPT_KH
            "gh" -> OPT_GH
            "ch" -> OPT_CH
            "jh" -> OPT_JH
            "th" -> OPT_TH
            "dh" -> OPT_DH
            "ph" -> OPT_PH
            "bh" -> OPT_BH
            "sh" -> OPT_SH
            "gy", "jn" -> OPT_GY
            "k" -> OPT_K
            "g" -> OPT_G
            "c" -> if (enhancedMode && (atEnd || nextCh == 'a' || nextCh == 'o' || nextCh == 'u' ||
                    nextCh == 'l' || nextCh == 'r' || nextCh == 'k' || nextCh == 't')
            ) {
                OPT_C_HARD
            } else if (enhancedMode && (nextCh == 'i' || nextCh == 'e' || nextCh == 'y')) {
                OPT_C_SOFT
            } else {
                OPT_C_DEFAULT
            }
            "j" -> OPT_J
            "t" -> OPT_T
            "d" -> OPT_D
            "n" -> when {
                nextCh == 'k' || nextCh == 'g' -> OPT_N_VELAR
                nextCh == 'c' || nextCh == 'j' -> if (enhancedMode) OPT_N_PALATAL_ENH else OPT_N_PALATAL
                atEnd || nextIsConsonant -> OPT_N_PLAIN
                else -> OPT_N_VOWEL
            }
            "p" -> OPT_P
            "f" -> OPT_F
            "b" -> OPT_B
            "m" -> OPT_M
            "y" -> OPT_Y
            "r" -> OPT_R
            "l" -> OPT_L
            "v", "w" -> OPT_V
            "s" -> OPT_S
            "h" -> OPT_H
            "x" -> if (isSanskritXContext(s, start, end, isKx = false)) OPT_X_SANSKRIT else OPT_X_CHAT
            "q" -> OPT_K
            "z" -> OPT_J
            else -> emptyList()
        }
        val nasalMods = when {
            (p == "n" || p == "m") && prevIsVowel && nextIsConsonant -> NASAL_MEDIAL
            p == "n" && prevIsVowel && atEnd -> NASAL_FINAL
            else -> emptyList()
        }
        return Cons(p, options, nasalMods)
    }

    private fun nasalVowelUnit(v: String, isFinal: Boolean): Vow = when (v) {
        "aaun" -> VOW_AAUN
        "aun" -> if (isFinal) VOW_AUN_FINAL else VOW_AUN_MEDIAL
        "aen" -> VOW_AEN
        "ain" -> VOW_AIN
        else -> Vow(v, OPT_EMPTY_STR, OPT_EMPTY_STR)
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
            if (favorFinalAa) VOW_A_FINAL_AA else VOW_A_FINAL
        } else {
            VOW_A_MEDIAL
        }
        "aa" -> VOW_AA
        "ai" -> VOW_AI
        "aai" -> VOW_AAI
        "au" -> if (enhancedMode && fullWord.startsWith("nu", startIndex + 2)) VOW_AU_NU else VOW_AU
        "aau" -> VOW_AAU
        "ae" -> if (isFinal) VOW_AE_FINAL else VOW_AE_MEDIAL
        "ao" -> VOW_AO
        "ia" -> VOW_IA
        "iu" -> VOW_IU
        "ui" -> VOW_UI
        "eo" -> VOW_EO
        "oe" -> VOW_OE
        "i" -> if (isFinal) VOW_I_FINAL else VOW_I_MEDIAL
        "ee" -> VOW_EE
        "ii" -> VOW_II
        "u" -> VOW_U
        "oo" -> VOW_OO
        "uu" -> VOW_UU
        "e" -> VOW_E
        "ei" -> VOW_EI
        "o" -> VOW_O
        "ou" -> VOW_OU
        else -> Vow(v, OPT_EMPTY_STR, OPT_EMPTY_STR)
    }

    private fun nasal(anusvara: Double, candrabindu: Double): List<Option> =
        opts("\u0902" to anusvara, "\u0901" to candrabindu)

    private fun opts(vararg pairs: Pair<String, Double>): List<Option> = pairs.map { Option(it.first, ln(it.second)) }

    // Precomputed constant option tables (avoids per-keystroke Pair/Double/ln()/List allocations).
    private val OPT_EMPTY_STR = opts("" to 1.0)
    private val NASAL_MEDIAL = nasal(0.5, 0.3)
    private val NASAL_FINAL = nasal(0.3, 0.2)
    private val UNIT_HARU = Cons("haru", opts("\u0939\u0930\u0942" to 0.95, "\u0939\u0930\u0941" to 0.35), emptyList())
    private val UNIT_FINAL_NG = Cons("ng", opts("\u0919" to 0.9, "\u0919\u094D\u0917" to 0.3), nasal(0.35, 0.2))

    private val OPT_KSH = opts("\u0915\u094D\u0937" to 1.0)
    private val OPT_CHH = opts("\u091B" to 1.0)
    private val OPT_SHR = opts("\u0936\u094D\u0930" to 1.0, "\u0938\u094D\u0930" to 0.3)
    private val OPT_KX_SANSKRIT = opts("\u0915\u094D\u0937" to 0.95, "\u0915\u094D\u091B" to 0.35)
    private val OPT_KX_CHAT = opts("\u0915\u094D\u091B" to 0.95, "\u0915\u094D\u0937" to 0.35)
    private val OPT_KH = opts("\u0916" to 1.0)
    private val OPT_GH = opts("\u0918" to 1.0)
    private val OPT_CH = opts("\u091A" to 0.85, "\u091B" to 0.6)
    private val OPT_JH = opts("\u091D" to 1.0)
    private val OPT_TH = opts("\u0925" to 0.8, "\u0920" to 0.6)
    private val OPT_DH = opts("\u0927" to 0.8, "\u0922" to 0.5)
    private val OPT_PH = opts("\u092B" to 1.0)
    private val OPT_BH = opts("\u092D" to 1.0)
    private val OPT_SH = opts("\u0936" to 0.8, "\u0937" to 0.6, "\u0938" to 0.3)
    private val OPT_GY = opts("\u091C\u094D\u091E" to 0.85, "\u0917\u094D\u092F" to 0.45)
    private val OPT_K = opts("\u0915" to 1.0)
    private val OPT_G = opts("\u0917" to 1.0)
    private val OPT_C_HARD = opts("\u0915" to 0.85, "\u091A" to 0.55, "\u091B" to 0.3)
    private val OPT_C_SOFT = opts("\u0938" to 0.70, "\u091A" to 0.65, "\u0915" to 0.35)
    private val OPT_C_DEFAULT = opts("\u091A" to 0.7, "\u091B" to 0.4, "\u0915" to 0.3)
    private val OPT_J = opts("\u091C" to 1.0)
    private val OPT_T = opts("\u0924" to 0.8, "\u091F" to 0.6)
    private val OPT_D = opts("\u0926" to 0.8, "\u0921" to 0.6)
    private val OPT_N_VELAR = opts("\u0919" to 0.75, "\u0928" to 0.45)
    private val OPT_N_PALATAL_ENH = opts("\u091E" to 0.72, "\u0928" to 0.68)
    private val OPT_N_PALATAL = opts("\u0928" to 0.7, "\u091E" to 0.5)
    private val OPT_N_PLAIN = opts("\u0928" to 1.0)
    private val OPT_N_VOWEL = opts("\u0928" to 1.0, "\u0923" to 0.15)
    private val OPT_P = opts("\u092A" to 1.0)
    private val OPT_F = opts("\u092B" to 1.0)
    private val OPT_B = opts("\u092C" to 0.9, "\u0935" to 0.4)
    private val OPT_M = opts("\u092E" to 1.0)
    private val OPT_Y = opts("\u092F" to 1.0)
    private val OPT_R = opts("\u0930" to 1.0)
    private val OPT_L = opts("\u0932" to 1.0)
    private val OPT_V = opts("\u0935" to 1.0)
    private val OPT_S = opts("\u0938" to 0.9, "\u0936" to 0.4, "\u0937" to 0.25)
    private val OPT_H = opts("\u0939" to 1.0)
    private val OPT_X_SANSKRIT = opts("\u0915\u094D\u0937" to 0.95, "\u091B" to 0.35, "\u0915\u094D\u0938" to 0.2)
    private val OPT_X_CHAT = opts("\u091B" to 0.95, "\u0915\u094D\u0937" to 0.35, "\u0915\u094D\u0938" to 0.15)

    private val VOW_AAUN = Vow(
        "aaun",
        opts("\u093E\u0909\u0901" to 0.9, "\u093E\u090A\u0901" to 0.8, "\u093E\u0914\u0902" to 0.55),
        opts("\u0906\u0909\u0901" to 0.9, "\u0906\u090A\u0901" to 0.8),
    )
    private val VOW_AUN_FINAL = Vow(
        "aun",
        opts(
            "\u093E\u0909\u0901" to 0.85,
            "\u094C\u0902" to 0.85,
            "\u093E\u090A\u0901" to 0.75,
            "\u094C\u0928" to 0.35,
        ),
        opts("\u0914\u0902" to 0.85, "\u0909\u0901" to 0.75, "\u0906\u0909\u0901" to 0.7, "\u0914\u0928" to 0.35),
    )
    private val VOW_AUN_MEDIAL = Vow(
        "aun",
        opts("\u093E\u0909\u0901" to 0.85, "\u094C\u0902" to 0.8, "\u094C\u0928" to 0.35),
        opts("\u0906\u0909\u0901" to 0.85, "\u0914\u0902" to 0.75, "\u0909\u0901" to 0.65),
    )
    private val VOW_AEN = Vow(
        "aen",
        opts("\u090F\u0901" to 0.85, "\u093E\u090F\u0901" to 0.8, "\u090F\u0928" to 0.4),
        opts("\u0906\u090F\u0901" to 0.85, "\u090F\u0901" to 0.7, "\u0906\u090F\u0928" to 0.4),
    )
    private val VOW_AIN = Vow(
        "ain",
        opts("\u0948\u0902" to 0.85, "\u0907\u0901" to 0.5, "\u0948\u0928" to 0.45),
        opts("\u0910\u0902" to 0.85, "\u0905\u0907\u0901" to 0.65, "\u0910\u0928" to 0.45),
    )
    private val VOW_A_IND = opts("\u0905" to 0.8, "\u0906" to 0.5)
    private val VOW_A_FINAL_AA = Vow("a", opts("\u093E" to 0.82, "" to 0.50), VOW_A_IND)
    private val VOW_A_FINAL = Vow("a", opts("" to 0.65, "\u093E" to 0.6), VOW_A_IND)
    private val VOW_A_MEDIAL = Vow("a", opts("" to 0.8, "\u093E" to 0.55), VOW_A_IND)
    private val VOW_AA = Vow("aa", opts("\u093E" to 1.0), opts("\u0906" to 1.0))
    private val VOW_AI = Vow(
        "ai",
        opts("\u0948" to 0.75, "\u093E\u0908" to 0.55, "\u093E\u0907" to 0.35),
        opts("\u0910" to 0.75, "\u0906\u0908" to 0.5),
    )
    private val VOW_AAI = Vow(
        "aai",
        opts("\u093E\u0908" to 0.8, "\u093E\u0907" to 0.5),
        opts("\u0906\u0908" to 0.8, "\u0906\u0907" to 0.5),
    )
    private val VOW_AU_NU = Vow(
        "au",
        opts("\u093E\u0909" to 0.88, "\u094C" to 0.55),
        opts("\u0906\u0909" to 0.88, "\u0914" to 0.55),
    )
    private val VOW_AU = Vow(
        "au",
        opts("\u094C" to 0.75, "\u093E\u0909" to 0.55),
        opts("\u0914" to 0.75, "\u0906\u0909" to 0.5),
    )
    private val VOW_AAU = Vow(
        "aau",
        opts("\u093E\u0909" to 0.85, "\u093E\u0909\u0901" to 0.7, "\u094C" to 0.3),
        opts("\u0906\u0909" to 0.85, "\u0906\u0909\u0901" to 0.75),
    )
    private val VOW_AE_FINAL = Vow(
        "ae",
        opts(
            "\u090F" to 0.75,
            "\u093E\u090F" to 0.65,
            "\u090F\u0901" to 0.55,
            "\u093E\u090F\u0901" to 0.5,
            "\u0948" to 0.4,
        ),
        opts("\u0906\u090F" to 0.75, "\u090F" to 0.7, "\u0906\u090F\u0901" to 0.55, "\u0910" to 0.45),
    )
    private val VOW_AE_MEDIAL = Vow(
        "ae",
        opts("\u090F" to 0.75, "\u093E\u090F" to 0.65, "\u0948" to 0.45),
        opts("\u0906\u090F" to 0.75, "\u090F" to 0.7, "\u0910" to 0.45),
    )
    private val VOW_AO = Vow(
        "ao",
        opts("\u093E\u0913" to 0.75, "\u094B" to 0.65, "\u0913" to 0.45),
        opts("\u0906\u0913" to 0.75, "\u0913" to 0.7),
    )
    private val VOW_IA = Vow(
        "ia",
        opts("\u093F\u092F\u093E" to 0.75, "\u093F\u0906" to 0.4),
        opts("\u0907\u092F\u093E" to 0.75, "\u0907\u0906" to 0.4),
    )
    private val VOW_IU = Vow(
        "iu",
        opts("\u093F\u0909" to 0.85, "\u093F\u0909\u0901" to 0.5),
        opts("\u0907\u0909" to 0.85),
    )
    private val VOW_UI = Vow(
        "ui",
        opts("\u0941\u0908" to 0.75, "\u0941\u0907" to 0.7),
        opts("\u0909\u0907" to 0.75, "\u0909\u0908" to 0.65),
    )
    private val VOW_EO = Vow("eo", opts("\u0947\u0913" to 0.8), opts("\u090F\u0913" to 0.8))
    private val VOW_OE = Vow("oe", opts("\u094B\u090F" to 0.8), opts("\u0913\u090F" to 0.8))
    private val VOW_I_FINAL = Vow("i", opts("\u0940" to 0.75, "\u093F" to 0.7), opts("\u0907" to 0.8, "\u0908" to 0.6))
    private val VOW_I_MEDIAL = Vow("i", opts("\u093F" to 0.8, "\u0940" to 0.55), opts("\u0907" to 0.8, "\u0908" to 0.5))
    private val VOW_EE_MATRA = opts("\u0940" to 1.0)
    private val VOW_EE_IND = opts("\u0908" to 1.0)
    private val VOW_EE = Vow("ee", VOW_EE_MATRA, VOW_EE_IND)
    private val VOW_II = Vow("ii", VOW_EE_MATRA, VOW_EE_IND)
    private val VOW_U = Vow("u", opts("\u0941" to 0.8, "\u0942" to 0.5), opts("\u0909" to 0.8, "\u090A" to 0.45))
    private val VOW_OO_MATRA = opts("\u0942" to 1.0)
    private val VOW_OO_IND = opts("\u090A" to 1.0)
    private val VOW_OO = Vow("oo", VOW_OO_MATRA, VOW_OO_IND)
    private val VOW_UU = Vow("uu", VOW_OO_MATRA, VOW_OO_IND)
    private val VOW_E = Vow("e", opts("\u0947" to 1.0), opts("\u090F" to 1.0))
    private val VOW_EI = Vow(
        "ei",
        opts("\u0948" to 0.6, "\u0947\u0908" to 0.4),
        opts("\u0910" to 0.6, "\u090F\u0908" to 0.4),
    )
    private val VOW_O = Vow("o", opts("\u094B" to 1.0), opts("\u0913" to 1.0))
    private val VOW_OU = Vow("ou", opts("\u094C" to 0.8, "\u094B\u0909" to 0.3), opts("\u0914" to 0.8))
}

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
 *
 * ---
 * Nepali Byakaran (subject-verb agreement, contextual lexical disambiguation) and Padayog
 * postposition/honorific joining rules adapted from NikitHamal/transliteration
 * (`desktop/crates/tlm-core/src/post.rs`, commit `a555f6d3eb253aa35449f85121d07bf9aeda4722`,
 * MIT License, Copyright (c) 2026 Nikit Hamal), with fixes to prevent over-triggering on
 * concessive `गए पनि` clauses.
 */

package org.akshar.linguistics

import org.akshar.linguistics.morph.NepaliMorphology

/**
 * Pure Kotlin Multiplatform Nepali sentence-level grammar (Byakaran) and optional Padayog
 * postposition joining post-processor.
 *
 * **Safety policy for live IME typing:**
 * - Keep grammatical adjustments strictly conservative.
 * - **Never silently rewrite previously committed user text.** For interactive keyboard typing,
 *   use [suggestConservativeCorrections] to surface optional tap-to-apply suggestions or only
 *   apply contextual disambiguation to the currently composing word before commit.
 * - Full sentence [postProcess] is intended only for explicit document/clipboard/Akshar Lab
 *   conversion where the user actively requests sentence-level formatting.
 */
object NepaliGrammarPostProcessor {

    data class TokenSpan(
        val sourceRoman: String,
        val output: String,
        val isWord: Boolean,
    )

    enum class GrammarSuggestionReason {
        CONTEXTUAL_DISAMBIGUATION,
        SUBJECT_VERB_AGREEMENT,
    }

    /**
     * Non-destructive suggestion describing a conservative, high-precision grammatical improvement
     * for token [tokenIndex]. Callers must never apply this silently to already-committed text.
     */
    data class GrammarSuggestion(
        val tokenIndex: Int,
        val original: String,
        val suggested: String,
        val reason: GrammarSuggestionReason,
    )

    private val CLAUSE_PUNCT: Set<String> = setOf("।", "?", "!", ",", ";")
    private val MA_NEXT: Set<String> = setOf("लाई", "ले", "को", "का", "बाट", "भन्दा", "सँग", "सित", "देखि", "सम्म", "प्रति")
    private val MA_PUNCT: Set<String> = setOf("।", "?", "!", ",", ";", "\"", "'", "“", "‘", "(", ":", "-", "—")
    private val SUBJ_1P: Set<String> = setOf("हामी", "हामीले")
    private val SUBJ_1S: Set<String> = setOf("म", "मैले")
    private val SUBJ_2: Set<String> = setOf("तिमी", "तिमीले")
    private val RESET_SUBJ: Set<String> = setOf(
        "ऊ", "उनी", "उसले", "उनले", "यसले", "त्यसले", "तिनीहरू", "उनीहरू", "यो", "त्यो", "तपाईं", "तपाईंले",
    )
    private val NOT_SUBJ_NEXT: Set<String> = setOf("लाई", "को", "का", "की", "सँग", "बाट", "देखि", "भन्दा", "सित", "प्रति")
    private val KHAN_NEXT: Set<String> = setOf(
        "man", "jana", "jane", "gaye", "gayo", "gayau", "gaya", "janxu", "jaanxu",
        "janchu", "janchhu", "jaanchhu", "jaanchu", "janxa", "janchha", "jaanchha", "gayeko", "jam",
    )
    private val KI_SUBJ: Set<String> = setOf(
        "तिमी", "म", "हामी", "ऊ", "उनी", "तपाईं", "उहाँ", "तिमीले", "हामीले", "मैले", "उनीहरू", "तिनीहरू",
    )
    private val KI_VERB: List<String> = listOf(
        "यो", "छ", "छन्", "हो", "भो", "थियो", "छु", "छौ", "छौं", "छौँ", "एँ", "ला", "हुन्छ", "यौ", "यौं", "यौँ", "छिन्", "ेँ", "ने",
    )
    private val VERBISH: List<String> = listOf(
        "छु", "छ", "छौं", "छौँ", "छौ", "छन्", "यो", "एँ", "ए", "ये", "यौ", "यौं", "यौँ",
        "एको", "थियो", "हुन्छ", "ेर", "दै", "ने", "ला", "ली", "इन्", "इयो", "ेँ",
        "होस्", "नुस्", "नुभयो", "नुहुन्छ", "काले", "एपछि", "सकेपछि",
    )
    private val PARTICLES: Set<String> = setOf(
        "र", "तर", "कि", "अनि", "भने", "जब", "अब", "त", "नि", "पनि", "के", "कसरी", "किन",
        "भोलि", "आज", "हिजो", "अहिले", "फेरि", "चाहिँ", "बिना", "लागि", "त्यसैले", "किनभने",
        "किनकि", "जसले", "तैपनि", "अर्थात्", "पछि", "अगाडि", "अघि", "गर्दा", "हुँदा", "भनेर",
    )
    private val PANI_PREV: Set<String> = setOf("यहाँ", "त्यहाँ", "कहाँ", "धारामा", "तातो", "चिसो", "सफा", "फोहोर", "पिउने")
    private val PANI_NEXT: Set<String> = setOf("छ", "छैन", "थियो", "थिएन", "पर्यो", "पर्‍यो", "पर्छ")
    private val PANI_PREV2: Set<String> = setOf("आज", "भोलि", "हिजो", "अहिले", "त", "धेरै", "बिहानै")
    private val PANI_NEXT2: Set<String> = setOf("परेन", "पर्दैन", "परिरहेको", "पर्दै")

    private val JOIN_POSTPOSITIONS: Set<String> = setOf(
        "का", "की", "को", "तिर", "देखि", "प्रति", "बाट", "भन्दा", "मा", "मै",
        "लाई", "ले", "सँग", "सँगै", "सम्म", "हरु", "हरू",
        "हरूका", "हरूको", "हरूबाट", "हरूमा", "हरूलाई", "हरूले", "हरूसँग",
    )
    private val WHO_NEXT: Set<String> = setOf("हो", "हुन्", "हुनुहुन्छ", "होइन", "छ", "छन्", "हुन्छ")
    private val PRONOUNS: Set<String> = setOf("तपाईं", "तिमी", "ऊ", "यो", "त्यो", "उनी", "को")
    private val POSSESSIVES: Set<String> = setOf("मेरो", "तिम्रो", "हाम्रो", "उसको", "यसको", "उनको", "तपाईंको", "तिनको", "उहाँको")
    private val HONORIFIC_AUX: Set<String> = setOf(
        "हुन्छ", "भयो", "भएको", "हुनुभयो", "हुनुहोस्", "हुनुहुन्छ", "भएन", "हुनेछ",
        "हुँदैन", "हुनुहुन्न", "पर्छ", "पर्दैन", "पर्‍यो", "पर्ने", "पर्नेछ",
    )
    private val PAR_AUX: Set<String> = setOf("पर्छ", "पर्दैन", "पर्‍यो", "पर्यो", "पर्ने", "पर्नेछ")
    private val SANGAI_NOT: List<String> = listOf("मा", "देखि", "बाट", "सम्म", "लाई", "भन्दा", "एर")
    private val PRATI_NOT: Set<String> = setOf(
        "एक", "दुई", "तीन", "चार", "पाँच", "छ", "सात", "आठ", "नौ", "दस",
        "अन्तिम", "डिजिटल", "नयाँ", "अर्को", "पहिलो", "सक्कल", "छाया",
    )
    private val BHANDA_NOT: Set<String> = setOf("राम्ररी", "भनेर", "गरेर")
    private val MA_JOIN_NOT: List<String> = listOf("ले", "लाई", "बाट", "देखि", "सम्म", "होस्", "नुस्", "पछि")

    /**
     * Non-destructively computes conservative grammatical suggestions over [tokens] without
     * mutating input tokens or rewriting previously committed text.
     *
     * Only surfaces high-precision contextual disambiguations (`ma`, `khana`, `pani`, `ki`) and
     * lexicon-attested subject-verb agreement suggestions. Postposition joining (Padayog) is
     * never suggested automatically for already-committed words.
     */
    fun suggestConservativeCorrections(
        tokens: List<TokenSpan>,
        lexicon: NepaliCoreLexicon,
    ): List<GrammarSuggestion> {
        if (tokens.isEmpty()) return emptyList()
        val copy = tokens.map { it.copy() }.toMutableList()
        applyAgreement(copy, lexicon)
        val out = ArrayList<GrammarSuggestion>()
        for (i in tokens.indices) {
            val orig = tokens[i].output
            val next = copy[i].output
            if (orig != next) {
                val srcLower = tokens[i].sourceRoman.lowercase()
                val reason = if (srcLower == "ma" || srcLower == "khana" || srcLower == "pani" || srcLower == "ki") {
                    GrammarSuggestionReason.CONTEXTUAL_DISAMBIGUATION
                } else {
                    GrammarSuggestionReason.SUBJECT_VERB_AGREEMENT
                }
                out.add(
                    GrammarSuggestion(
                        tokenIndex = i,
                        original = orig,
                        suggested = next,
                        reason = reason,
                    ),
                )
            }
        }
        return out
    }

    /**
     * Applies Byakaran agreement + contextual lexical disambiguation over [tokens], and
     * optionally applies Padayog postposition/honorific joining when [joinPostpositions] is `true`.
     */
    fun postProcess(
        tokens: List<TokenSpan>,
        lexicon: NepaliCoreLexicon,
        joinPostpositions: Boolean = false,
    ): String {
        val segs = tokens.map { it.copy() }.toMutableList()
        applyAgreement(segs, lexicon)
        return if (joinPostpositions) {
            joinPadayog(segs)
        } else {
            segs.joinToString(separator = "") { it.output }
        }
    }

    private fun isWs(s: String): Boolean = s.isNotEmpty() && s.all { it.isWhitespace() }

    private fun prevOf(segs: List<TokenSpan>, i: Int): String {
        for (j in (i - 1) downTo 0) {
            val o = segs[j].output
            if ('\n' in o) return ""
            if (!isWs(o)) return o
        }
        return ""
    }

    private fun nextOut(segs: List<TokenSpan>, i: Int): String {
        for (j in (i + 1) until segs.size) {
            val o = segs[j].output
            if (!isWs(o)) return o
        }
        return ""
    }

    private fun nextWordSrcLower(segs: List<TokenSpan>, i: Int): String? {
        for (j in (i + 1) until segs.size) {
            if (isWs(segs[j].output)) continue
            return if (segs[j].isWord) segs[j].sourceRoman.lowercase() else null
        }
        return null
    }

    /**
     * Subject-verb agreement for one clause of Devanagari [words] that were not typed in Roman
     * letters (speech recognition, pasted text). It applies the agreement rules of [postProcess]
     * and nothing else: the Roman-keyed disambiguations, the `पठाउ`/`पढाउ` rule and the `कि`/`की`
     * rule are off, and a first-person `ए` past is completed to `एँ` only when the clause goes on
     * after it with a word that cannot make it a conditional (`गए भने`, `गए पनि`, `गए हुन्छ`).
     *
     * Speech has no punctuation to end a clause, and one segment can hold several clauses. With
     * [firstPersonOwnClause] a first-person singular subject therefore governs only up to the first
     * finite verb after it: in `मैले साथी गुमाएँ र मानिसहरू बसिरहेका थिए` the second verb has its own
     * subject and stays `थिए`. The price is a second verb that does share the subject
     * (`म घर गएँ र सुते`), which is then left as it was heard. Measured on recogniser output in
     * `benchmarks/reports/voice-benchmark-comparative.md`.
     * Returns `true` when a word changed.
     */
    fun agreeSpokenClause(
        words: MutableList<String>,
        lexicon: NepaliCoreLexicon,
        firstPersonOwnClause: Boolean = true,
    ): Boolean {
        if (words.size < 2) return false
        val segs = ArrayList<TokenSpan>(words.size)
        for (w in words) segs.add(TokenSpan(sourceRoman = "", output = w, isWord = true))
        applyAgreement(segs, lexicon, spoken = true, ownClauseOnly = firstPersonOwnClause)
        var changed = false
        for (i in words.indices) {
            if (segs[i].output != words[i]) {
                words[i] = segs[i].output
                changed = true
            }
        }
        return changed
    }

    private val SPOKEN_CONDITIONAL_NEXT: Set<String> = setOf(
        "भने", "पनि", "हुन्छ", "हुन्थ्यो", "हुँदैन", "त", "मात्र", "नै", "देखि", "सम्म", "पछि", "जस्तो", "झैँ", "कि",
        "अनुसार", "बमोजिम", "जति", "सरह", "बापत", "लगत्तै", "सँगै", "बराबर", "जस्तै", "भन्दा", "बाहेक",
    )

    /** `true` for a subject that takes the verb endings `छौँ` and `यौँ`. */
    internal fun isFirstPersonPlural(word: String?): Boolean = word != null && word in SUBJ_1P

    /** `true` for a verb with an ending of `तिमी` that differs from the one of `हामी` by its nasal only. */
    internal fun isSecondPersonVerb(word: String): Boolean =
        word.endsWith("छौ") || word.endsWith("यौ") || word.endsWith("ेनौ")

    private fun applyAgreement(
        segs: MutableList<TokenSpan>,
        lexicon: NepaliCoreLexicon,
        spoken: Boolean = false,
        ownClauseOnly: Boolean = false,
    ) {
        var subj: String? = null
        var teach = false
        var lastSubj = -9

        for (i in segs.indices) {
            if (!segs[i].isWord) {
                if (segs[i].output in CLAUSE_PUNCT || '\n' in segs[i].output) {
                    subj = null
                    teach = false
                }
                continue
            }
            val srcLower = segs[i].sourceRoman.lowercase()
            var t = segs[i].output

            // 1. Contextual `ma` (म vs मा)
            if (srcLower == "ma" && (t == "म" || t == "मा")) {
                val prev = prevOf(segs, i)
                val nx = nextOut(segs, i)
                val isPronoun = !(prev.endsWith("एको") && (nx == "धन्यवाद" || nx == "आभारी")) && (
                    nx in MA_NEXT ||
                        nx == "र" ||
                        prev.isEmpty() ||
                        prev in MA_PUNCT ||
                        prev in PARTICLES ||
                        prev in JOIN_POSTPOSITIONS ||
                        VERBISH.any { prev.endsWith(it) }
                    )
                t = if (isPronoun) "म" else "मा"
                segs[i] = segs[i].copy(output = t)
            }

            // 2. `khana` (खाना vs खान) before verbs like `man`, `jana`, `jam`
            if (srcLower == "khana" && (t == "खाना" || t == "खान")) {
                if (nextWordSrcLower(segs, i) in KHAN_NEXT) {
                    t = "खान"
                    segs[i] = segs[i].copy(output = t)
                }
            }

            // 3. `pani` (पनि vs पानी) in water/rain contexts (never override concessive `गए पनि`)
            if (srcLower == "pani" && (t == "पनि" || t == "पानी")) {
                val prev = prevOf(segs, i)
                val nxt = nextOut(segs, i)
                val isConcessiveVerb = prev.endsWith("ए") || prev.endsWith("ये") || prev.endsWith("े")
                if (!isConcessiveVerb && (
                    (prev in PANI_PREV && nxt in PANI_NEXT) ||
                        (prev in PANI_PREV2 && nxt in PANI_NEXT2)
                    )
                ) {
                    t = "पानी"
                    segs[i] = segs[i].copy(output = t)
                }
            }

            // 4. `शिक्षक`/`गुरु` + `पठाउ*` -> `पढाउ*`
            if (t.startsWith("शिक्षक") || t.startsWith("गुरु") || t.startsWith("मास्टर")) {
                teach = true
            }
            if (teach && !spoken && t.startsWith("पठाउ")) {
                t = "पढाउ" + t.removePrefix("पठाउ")
                segs[i] = segs[i].copy(output = t)
            }

            // 5. Subject tracking
            if (t == "र" && subj == "1s" && lastSubj == i - 2) {
                subj = "1p"
                continue
            }
            if (t in SUBJ_1P) {
                subj = "1p"
                lastSubj = i
                continue
            }
            if (t in SUBJ_1S) {
                subj = "1s"
                lastSubj = i
                continue
            }
            if (t in SUBJ_2) {
                subj = "2"
                lastSubj = i
                continue
            }
            if (t in RESET_SUBJ) {
                if (nextOut(segs, i) !in NOT_SUBJ_NEXT) {
                    subj = null
                }
                continue
            }

            // 6. Subject-verb agreement (guard against concessive `<verb-e> पनि` like `बत्ती गए पनि`)
            val nextTok = nextOut(segs, i)
            val beforeConcessivePani = nextTok == "पनि" ||
                (spoken && (nextTok.isEmpty() || nextTok in SPOKEN_CONDITIONAL_NEXT))
            if (spoken && subj == "1p" && (t.endsWith("उँला") || t.endsWith("ुँला"))) {
                // First-person probable: `म जाउँला`, `हामी जाऔँला`; `म पढुँला`, `हामी पढौँला`.
                val plural = if (t.endsWith("उँला")) t.dropLast(4) + "औँला" else t.dropLast(4) + "ौँला"
                segs[i] = segs[i].copy(output = plural)
            } else if (subj == "1p" && isSecondPersonVerb(t)) {
                segs[i] = segs[i].copy(output = t + "ँ")
            } else if (subj == "2" && (
                t.endsWith("छौं") || t.endsWith("यौं") || t.endsWith("ेनौं") ||
                    t.endsWith("छौँ") || t.endsWith("यौँ") || t.endsWith("ेनौँ")
                )
            ) {
                segs[i] = segs[i].copy(output = t.dropLast(1))
            } else if (subj == "1s" && !beforeConcessivePani && t.endsWith("ए") &&
                isAttestedSimplePastVerb(t, lexicon)
            ) {
                segs[i] = segs[i].copy(output = t + "ँ")
            } else if ((subj == "1s" || nextWordSrcLower(segs, i) == "ma") &&
                !beforeConcessivePani &&
                t.length >= 3 && t.endsWith("े") && t != "ले" &&
                NepaliMorphology.isRecognised(t + "ँ", lexicon)
            ) {
                val okNe = if (t.endsWith("ने")) {
                    t[t.length - 3] != DevanagariScript.VIRAMA && lexicon.frequencyOf(t) < 50
                } else {
                    true
                }
                if (okNe) {
                    segs[i] = segs[i].copy(output = t + "ँ")
                }
            } else if (subj == "1s" && t.length >= 3 && t.endsWith("थे") && !(spoken && beforeConcessivePani)) {
                segs[i] = segs[i].copy(output = t + "ँ")
            } else if (subj == "1s" && !beforeConcessivePani && t.endsWith("ये")) {
                val cand = t.removeSuffix("ये") + "एँ"
                if (NepaliMorphology.isRecognised(cand, lexicon)) {
                    segs[i] = segs[i].copy(output = cand)
                }
            }

            // The clause of a first-person singular subject ends at its finite verb (see
            // agreeSpokenClause): `ए` forms after it are ordinary third-person pasts.
            if (ownClauseOnly && subj == "1s" && NepaliVerbForms.isFinite(segs[i].output, lexicon)) subj = null

            // 7. `ki` conjunction (कि) vs feminine possessive (की)
            if (!spoken && (t == "की" || t == "कि")) {
                val prev = prevOf(segs, i)
                val nx = nextOut(segs, i)
                val isConj = KI_VERB.any { prev.endsWith(it) } ||
                    ((prev.isEmpty() || prev in CLAUSE_PUNCT) && nx in KI_SUBJ)
                segs[i] = segs[i].copy(output = if (isConj) "कि" else "की")
            }
        }
    }

    /**
     * `true` when [t] (ending in `ए`) is attested as a verb's simple-past 3rd-plural / 1st-singular
     * base: either the 1st-singular form `tँ` is in the lexicon (upstream rule), or the perfect
     * participle `tको` is (e.g. `पकाए` via `पकाएको`). This keeps agreement working on the compact
     * core lexicon without converting arbitrary `ए`-final nouns.
     */
    private fun isAttestedSimplePastVerb(t: String, lexicon: NepaliCoreLexicon): Boolean {
        if (t.length < 2) return false
        if (lexicon.isRecognized(t + "ँ")) return true
        return NepaliMorphology.recognise(t + "को", lexicon).weight >= MIN_PARTICIPLE_FREQ
    }

    private const val MIN_PARTICIPLE_FREQ: Int = 20

    private fun isDevaLetter(c: Char): Boolean = (c in '\u0900'..'\u0963') || (c in '\u0971'..'\u097F')

    /**
     * The guards of Padayog joining, shared by typed text ([postProcess]) and by
     * [NepaliPadayog]: `true` when the postposition [t] must stay a separate word after [prev]
     * although it could be written joined. [nxt] is the word after [t], or an empty string.
     */
    internal fun isPostpositionJoinBlocked(prev: String, t: String, nxt: String): Boolean =
        (t == "को" && prev in PRONOUNS && nxt in WHO_NEXT) ||
            (t == "सँग" && (prev == "राम्रो" || prev == "नराम्रो")) ||
            (t == "सँगै" && (SANGAI_NOT.any { prev.endsWith(it) } || prev in PARTICLES)) ||
            (t == "तिर" && prev in POSSESSIVES) ||
            (
                t == "प्रति" && (
                    prev in PRATI_NOT || prev.endsWith("एको") || prev.endsWith("एका") || prev.endsWith("एकी") ||
                        prev in PARTICLES
                    )
                ) ||
            (t == "भन्दा" && (prev in PARTICLES || prev in BHANDA_NOT || prev.endsWith("एर"))) ||
            (t == "मा" && (prev in PARTICLES || MA_JOIN_NOT.any { prev.endsWith(it) }))

    /** Words that never host a joined postposition (particles and conjunctions). */
    internal fun isParticle(word: String): Boolean = word in PARTICLES

    /** Words after which a separate `को` is the pronoun "who" (`को हो`, `को छ`). */
    internal fun isWhoPredicate(word: String): Boolean = word in WHO_NEXT

    private fun joinPadayog(segs: List<TokenSpan>): String {
        val res = ArrayList<String>(segs.size)
        for (i in segs.indices) {
            val g = segs[i]
            val n = res.size
            val t = g.output
            if (g.isWord &&
                t in HONORIFIC_AUX &&
                n >= 2 &&
                res[n - 1] == " " &&
                res[n - 2] !in JOIN_POSTPOSITIONS &&
                (res[n - 2].endsWith("नु") ||
                    (t in PAR_AUX && (res[n - 2].endsWith("्न") || res[n - 2].endsWith("ान") || res[n - 2].endsWith("उन"))))
            ) {
                res.removeAt(n - 1)
                val prev = res[n - 2]
                res[n - 2] = if (prev.endsWith("नु")) prev + t else prev + "ु" + t
            } else if (g.isWord &&
                t in JOIN_POSTPOSITIONS &&
                n >= 2 &&
                isWs(res[n - 1]) &&
                '\n' !in res[n - 1] &&
                res[n - 1].length == 1 &&
                res[n - 2].lastOrNull()?.let { isDevaLetter(it) } == true &&
                res[n - 2] !in JOIN_POSTPOSITIONS
            ) {
                val prev = res[n - 2]
                val nxt = nextOut(segs, i)
                val blocked = isPostpositionJoinBlocked(prev, t, nxt)
                if (blocked) {
                    res.add(t)
                } else {
                    res.removeAt(n - 1)
                    res[n - 2] = prev + t
                }
            } else {
                res.add(t)
            }
        }
        return res.joinToString(separator = "")
    }
}

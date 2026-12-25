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

import org.akshar.linguistics.DevanagariScript.ANUSVARA
import org.akshar.linguistics.DevanagariScript.CANDRABINDU
import org.akshar.linguistics.DevanagariScript.VIRAMA

/**
 * Lexicon-backed spelling repair for words a recogniser (or any other noisy source) produced.
 *
 * The corrector is deliberately timid:
 * - a word that is a headword, a personal word or a regular inflection is never changed;
 * - an unknown word is changed only by ONE edit of a kind such sources really make, and only when
 *   the lexicon leaves exactly one answer, or the neighbouring words single one answer out;
 * - everything else is returned unchanged, so names, loanwords and rare words survive.
 *
 * Edits come in two groups. *Same-sound* edits do not change the pronunciation (`ि`/`ी`, `ु`/`ू`,
 * `ँ`/`ं`, a nasal sign against a homorganic nasal consonant, `श`/`ष`/`स`, `ब`/`व`, `ण`/`न`, a final
 * halant, `ृ` against `्रि`, `ज्ञ` against `ग्य`, `ये` against `ए`). *Near-sound* edits are single
 * slips of a recogniser (one vowel sign missing or extra, `े`/`ै`, `ो`/`ौ`, one member of a conjunct
 * missing or extra, a missing or extra halant or nasal sign, dental against retroflex). Near-sound
 * edits are only tried on words of at least [MIN_NEAR_SOUND_LETTERS] letters.
 *
 * There is no table of word pairs here: every decision is an edit class plus a lexicon lookup.
 *
 * Which lexicon entries may be written is asked of [NepaliCoreLexicon.eligibilityOf] for
 * [LexiconFeature.AUTOCORRECTION]: an ordinary candidate is "ranked", a penalized one (rare,
 * regional) is accepted only when it is long, and an entry that may never be produced (unverified,
 * bound marker, fragment, misspelling, offensive by default) is never the answer. A word that the
 * correction alias table lists goes to its preferred form.
 */
object NepaliConservativeCorrector {

    /** How the accepted candidate relates to its neighbours. */
    enum class Compound { NONE, WITH_PREVIOUS, WITH_NEXT }

    class Correction(
        val word: String,
        /** Set when the choice was confirmed by a lexicon compound with a neighbour. */
        val compound: Compound,
    )

    const val MIN_NEAR_SOUND_LETTERS: Int = 4

    /** A near-sound edit must lead to a headword at least this long, unless a neighbour confirms it. */
    const val MIN_NEAR_SOUND_LEMMA_LETTERS: Int = 5
    private const val MIN_UNRANKED_HEADWORD_LETTERS: Int = 6
    private const val MIN_SAME_SOUND_LETTERS: Int = 3
    private const val MIN_CASE_STEM_LETTERS: Int = 3
    private const val MAX_WORD_LENGTH: Int = 32

    /**
     * Returns the correction for [word], or `null` when the word must stay as it is. [previous] and
     * [next] are the neighbouring words of the same clause (already normalised), used only to choose
     * between several lexicon answers.
     */
    fun correct(
        word: String,
        previous: String?,
        next: String?,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        allowOffensive: Boolean = false,
    ): Correction? {
        if (word.length > MAX_WORD_LENGTH || !NepaliWordForms.isDevanagariWord(word)) return null
        if (word.indexOf(DevanagariScript.NUKTA) >= 0) return null
        // An entry that is listed only so that it can be corrected is not a known word.
        val correctable = overlay?.isPersonalWord(word) != true &&
            lexicon.eligibilityOf(word, LexiconFeature.AUTOCORRECTION, allowOffensive = true)?.correctable == true
        if (!lexicon.aliases.isEmpty && (correctable || !lexicon.isRecognized(word, overlay))) {
            val preferred = lexicon.preferredFormOf(word, overlay)
            if (preferred != null && candidateUse(preferred, lexicon, overlay, allowOffensive) != CandidateUse.NEVER) {
                return Correction(preferred, Compound.NONE)
            }
        }
        val letters = NepaliWordForms.baseLetters(word)
        if (letters < MIN_SAME_SOUND_LETTERS) return null
        if (!correctable && NepaliWordForms.isKnown(word, lexicon, overlay)) return null

        val seen = HashSet<String>()
        seen.add(word)
        val same = ArrayList<String>()
        sameSoundEdits(word) { if (seen.add(it) && isAcceptable(it, lexicon, overlay, allowOffensive)) same.add(it) }
        // महान, अर्थात: a final halant was not written. Only a headword may be reached this way,
        // and never from a final conjunct.
        val n = word.length
        if (n >= 2 && DevanagariScript.isConsonant(word[n - 1]) && word[n - 2] != VIRAMA) {
            val halanta = word + VIRAMA
            val use = candidateUse(halanta, lexicon, overlay, allowOffensive)
            val ranked = use == CandidateUse.NORMAL ||
                (use == CandidateUse.PENALIZED && letters >= MIN_NEAR_SOUND_LETTERS)
            if (seen.add(halanta) && ranked) same.add(halanta)
        }
        if (same.isNotEmpty()) return choose(same, emptyList(), previous, next, lexicon, overlay, allowOffensive)

        if (letters < MIN_NEAR_SOUND_LETTERS) return null
        val strong = ArrayList<String>()
        val weak = ArrayList<String>()
        nearSoundEdits(word) {
            if (seen.add(it) && isAcceptable(it, lexicon, overlay, allowOffensive)) {
                if (isLongEnoughForNearSound(it, lexicon, overlay, allowOffensive)) strong.add(it) else weak.add(it)
            }
        }
        if (strong.isEmpty() && weak.isEmpty()) return null
        // A neighbour that makes a lexicon compound is stronger evidence than a lost case marker.
        val compound = compoundChoice(strong, weak, previous, next, lexicon, allowOffensive)
        if (compound != null) return if (compound === AMBIGUOUS) null else compound
        caseMarkerChoice(word, strong, weak, next, lexicon, overlay)?.let { return Correction(it, Compound.NONE) }
        return choose(strong, weak, previous, next, lexicon, overlay, allowOffensive)
    }

    /**
     * How [candidate] may be written as a correction: [CandidateUse.NORMAL] for an ordinary lexicon
     * candidate or a personal word, [CandidateUse.PENALIZED] for a rare or regional entry, and
     * [CandidateUse.NEVER] for anything else, including a word the lexicon does not list.
     */
    private fun candidateUse(
        candidate: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
    ): CandidateUse {
        if (overlay?.isPersonalWord(candidate) == true) return CandidateUse.NORMAL
        val use = lexicon.eligibilityOf(candidate, LexiconFeature.AUTOCORRECTION, allowOffensive)?.use
        return if (use == null || use < CandidateUse.PENALIZED) CandidateUse.NEVER else use
    }

    /** Marks "more than one candidate makes a compound": nothing may be chosen then. */
    private val AMBIGUOUS = Correction("", Compound.NONE)

    /**
     * The candidate that makes a listed lexicon compound with a neighbouring word, [AMBIGUOUS] when
     * several do, `null` when none does.
     */
    private fun compoundChoice(
        strong: List<String>,
        weak: List<String>,
        previous: String?,
        next: String?,
        lexicon: NepaliCoreLexicon,
        allowOffensive: Boolean,
    ): Correction? {
        var compound: Correction? = null
        var compounds = 0
        for (pass in 0..1) {
            for (c in if (pass == 0) strong else weak) {
                if (previous != null && isCompoundHeadword(previous + c, lexicon, allowOffensive)) {
                    compounds++
                    compound = Correction(c, Compound.WITH_PREVIOUS)
                } else if (next != null && isCompoundHeadword(c + next, lexicon, allowOffensive)) {
                    compounds++
                    compound = Correction(c, Compound.WITH_NEXT)
                }
            }
        }
        return if (compounds > 1) AMBIGUOUS else compound
    }

    /**
     * A candidate is acceptable when it is a headword or a personal word, or a regular inflection of
     * a headword of the ranked core vocabulary. Inflections of the unranked extended headword list
     * are not accepted: that list is large enough to make almost any string "one edit from a word".
     */
    private fun isAcceptable(
        candidate: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
    ): Boolean {
        if (candidate.isEmpty()) return false
        if (overlay != null && overlay.isBlocked(candidate)) return false
        if (overlay?.isPersonalWord(candidate) == true) return true
        val own = lexicon.eligibilityOf(candidate, LexiconFeature.AUTOCORRECTION, allowOffensive)
        if (own != null) {
            // A short word is too close to too many strings: only ranked headwords may replace it.
            return when (own.use) {
                CandidateUse.NORMAL -> true
                CandidateUse.PENALIZED -> NepaliWordForms.baseLetters(candidate) >= MIN_NEAR_SOUND_LETTERS
                else -> false
            }
        }
        val info = NepaliWordForms.describe(candidate, lexicon, overlay)
        val lemma = info.lemma ?: return false
        if (!info.isKnown) return false
        return candidateUse(lemma, lexicon, overlay, allowOffensive) == CandidateUse.NORMAL
    }

    /**
     * Short stems have too many one-edit neighbours (`मेट्रो` and `मेरो`, `मिलर` and `मिलेर`), so a
     * near-sound edit is trusted on its own only when the headword behind the candidate is long.
     */
    private fun isLongEnoughForNearSound(
        candidate: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
    ): Boolean {
        if (overlay?.isPersonalWord(candidate) == true) return true
        val letters = NepaliWordForms.baseLetters(candidate)
        val own = lexicon.eligibilityOf(candidate, LexiconFeature.AUTOCORRECTION, allowOffensive)
        if (own != null) {
            val ordinary = own.use == CandidateUse.NORMAL
            return letters >= if (ordinary) MIN_NEAR_SOUND_LEMMA_LETTERS else MIN_UNRANKED_HEADWORD_LETTERS
        }
        val lemma = NepaliWordForms.describe(candidate, lexicon, overlay).lemma ?: return false
        val stem = if (lemma.endsWith("नु")) lemma.substring(0, lemma.length - 2) else lemma
        return NepaliWordForms.baseLetters(stem) >= MIN_NEAR_SOUND_LEMMA_LETTERS
    }

    /**
     * [strong] candidates may be chosen on their own; [weak] ones only when a neighbouring word
     * makes a lexicon compound with them.
     */
    private fun choose(
        strong: List<String>,
        weak: List<String>,
        previous: String?,
        next: String?,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
        allowOffensive: Boolean,
    ): Correction? {
        // 1. A neighbour makes a lexicon compound with exactly one candidate.
        val compound = compoundChoice(strong, weak, previous, next, lexicon, allowOffensive)
        if (compound != null) return if (compound === AMBIGUOUS) null else compound
        if (strong.isEmpty()) return null

        if (strong.size == 1) return Correction(strong[0], Compound.NONE)

        // 2. Exactly one candidate has an attested word pair with a neighbour.
        var paired: String? = null
        var pairs = 0
        for (c in strong) {
            val weight = (if (previous != null) lexicon.bigramWeight(previous, c) else 0) +
                (if (next != null) lexicon.bigramWeight(c, next) else 0)
            if (weight > 0) {
                pairs++
                paired = c
            }
        }
        if (pairs == 1 && paired != null) return Correction(paired, Compound.NONE)
        if (pairs > 1) return null

        // 3. Exactly one candidate belongs to the ranked core vocabulary.
        var core: String? = null
        var cores = 0
        for (c in strong) {
            if (NepaliWordForms.isCoreWord(c, lexicon, overlay)) {
                cores++
                core = c
            }
        }
        return if (cores == 1 && core != null) Correction(core, Compound.NONE) else null
    }

    /** Words that take the oblique genitive `का` before them. */
    private val OBLIQUE_GENITIVE_NEXT: Set<String> = setOf(
        "लागि", "निम्ति", "बारे", "बारेमा", "साथ", "साथै", "कारण", "कारणले", "तर्फबाट", "अनुसार", "विषयमा",
        "सम्बन्धमा",
    )

    /**
     * The vowel sign of a case marker was lost: a ranked word followed by a bare `क`, `ल` or `म`
     * (`नेपालक`, `सरकारल`, `घरम`). The marker is restored to `को` (`का` before a postposition word
     * or a plural noun), `ले` or `मा`, provided no other long candidate competes. `को` needs a following
     * word that is not the finite verb.
     */
    private fun caseMarkerChoice(
        word: String,
        strong: List<String>,
        weak: List<String>,
        next: String?,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): String? {
        val last = word[word.length - 1]
        if (last != 'क' && last != 'ल' && last != 'म') return null
        val stem = word.substring(0, word.length - 1)
        if (NepaliWordForms.baseLetters(stem) < MIN_CASE_STEM_LETTERS) return null
        if (stem.endsWith(VIRAMA) || !NepaliWordForms.isCoreWord(stem, lexicon, overlay)) return null
        val wanted = when (last) {
            'क' -> {
                // A genitive stands before the noun it modifies, never last and never before the verb.
                if (next == null || NepaliVerbForms.isFinite(next, lexicon)) return null
                val oblique = next != null && (next in OBLIQUE_GENITIVE_NEXT || next.contains("हरू"))
                stem + if (oblique) "का" else "को"
            }
            'ल' -> stem + "ले"
            else -> stem + "मा"
        }
        if (wanted !in strong && wanted !in weak) return null
        for (c in strong) if (!c.startsWith(word)) return null
        return wanted
    }

    /**
     * The two words written as one are a listed word that may be a candidate at all. A rare compound
     * counts too: it only confirms a candidate that is acceptable on its own, and most compounds
     * of the lexicon are in the RARE tier.
     */
    private fun isCompoundHeadword(joined: String, lexicon: NepaliCoreLexicon, allowOffensive: Boolean): Boolean {
        val use = candidateUse(joined, lexicon, null, allowOffensive)
        return use == CandidateUse.NORMAL || use == CandidateUse.PENALIZED
    }

    // ---------------------------------------------------------------------------------------------
    // Edit generation
    // ---------------------------------------------------------------------------------------------

    private const val SIBILANTS = "शषस"
    private const val MATRAS = "ािीुूेैोौृ"
    private const val HALF_FIRST = "रनमसतकदपलषचजबगटशणधव"
    private const val SUBJOINED = "यरवलतथदधनमटठकषसपचछ"

    private fun isMatra(c: Char): Boolean = DevanagariScript.isDependentVowel(c)

    private fun replaceAt(word: String, index: Int, length: Int, replacement: String): String =
        word.substring(0, index) + replacement + word.substring(index + length)

    /** The nasal consonant of the class of [consonant], or `null` outside the five classes. */
    private fun homorganicNasal(consonant: Char): Char? = when (consonant) {
        in 'क'..'घ' -> 'ङ'
        in 'च'..'झ' -> 'ञ'
        in 'ट'..'ढ' -> 'ण'
        in 'त'..'ध' -> 'न'
        in 'प'..'भ' -> 'म'
        else -> null
    }

    private inline fun sameSoundEdits(word: String, emit: (String) -> Unit) {
        val n = word.length
        for (i in 0 until n) {
            val c = word[i]
            when (c) {
                'ि' -> emit(replaceAt(word, i, 1, "ी"))
                'ी' -> emit(replaceAt(word, i, 1, "ि"))
                'ु' -> emit(replaceAt(word, i, 1, "ू"))
                'ू' -> emit(replaceAt(word, i, 1, "ु"))
                'इ' -> emit(replaceAt(word, i, 1, "ई"))
                'ई' -> emit(replaceAt(word, i, 1, "इ"))
                'उ' -> emit(replaceAt(word, i, 1, "ऊ"))
                'ऊ' -> emit(replaceAt(word, i, 1, "उ"))
                CANDRABINDU -> emit(replaceAt(word, i, 1, ANUSVARA.toString()))
                ANUSVARA -> {
                    emit(replaceAt(word, i, 1, CANDRABINDU.toString()))
                    if (i + 1 < n) {
                        val nasal = homorganicNasal(word[i + 1])
                        if (nasal != null) emit(replaceAt(word, i, 1, nasal.toString() + VIRAMA))
                    }
                }
                'ब' -> emit(replaceAt(word, i, 1, "व"))
                'व' -> emit(replaceAt(word, i, 1, "ब"))
                'ण' -> emit(replaceAt(word, i, 1, "न"))
                'न' -> emit(replaceAt(word, i, 1, "ण"))
                'ृ' -> emit(replaceAt(word, i, 1, "्रि"))
                'ए' -> if (i > 0) emit(replaceAt(word, i, 1, "ये"))
                else -> Unit
            }
            if (SIBILANTS.indexOf(c) >= 0) {
                for (s in SIBILANTS) if (s != c) emit(replaceAt(word, i, 1, s.toString()))
            }
            // A nasal consonant before a consonant of its own class is also written as anusvara.
            if (i + 2 < n && word[i + 1] == VIRAMA && homorganicNasal(word[i + 2]) == c) {
                emit(replaceAt(word, i, 2, ANUSVARA.toString()))
            }
            if (word.startsWith("्रि", i)) emit(replaceAt(word, i, 3, "ृ"))
            if (word.startsWith("ज्ञ", i)) emit(replaceAt(word, i, 3, "ग्य"))
            if (word.startsWith("ग्य", i)) emit(replaceAt(word, i, 3, "ज्ञ"))
            if (i > 0 && word.startsWith("ये", i)) emit(replaceAt(word, i, 2, "ए"))
            if (word.startsWith("क्ष", i)) emit(replaceAt(word, i, 3, "छ"))
            if (c == 'छ') emit(replaceAt(word, i, 1, "क्ष"))
        }
        if (word.endsWith(VIRAMA)) emit(word.substring(0, n - 1))
    }

    private inline fun nearSoundEdits(word: String, emit: (String) -> Unit) {
        val n = word.length
        for (i in 0 until n) {
            val c = word[i]
            val next = if (i + 1 < n) word[i + 1] else ' '
            if (DevanagariScript.isConsonant(c)) {
                val bare = !isMatra(next) && next != VIRAMA && next != DevanagariScript.NUKTA
                if (bare) {
                    // A vowel sign was lost.
                    for (m in MATRAS) emit(replaceAt(word, i + 1, 0, m.toString()))
                    // The second member of a conjunct was lost.
                    if (i + 1 < n) for (s in SUBJOINED) emit(replaceAt(word, i + 1, 0, VIRAMA.toString() + s))
                    // Two consonants are really one conjunct.
                    if (DevanagariScript.isConsonant(next)) emit(replaceAt(word, i + 1, 0, VIRAMA.toString()))
                }
                // The first member of a conjunct was lost (most often a reph).
                if (i > 0) for (h in HALF_FIRST) emit(replaceAt(word, i, 0, h.toString() + VIRAMA))
                // An extra first member.
                if (next == VIRAMA && i + 2 < n && DevanagariScript.isConsonant(word[i + 2])) {
                    emit(replaceAt(word, i, 2, ""))
                    emit(replaceAt(word, i + 1, 1, ""))
                }
                val swapped = when (c) {
                    'त' -> 'ट'
                    'ट' -> 'त'
                    'थ' -> 'ठ'
                    'ठ' -> 'थ'
                    'द' -> 'ड'
                    'ड' -> 'द'
                    'ध' -> 'ढ'
                    'ढ' -> 'ध'
                    else -> null
                }
                if (swapped != null) emit(replaceAt(word, i, 1, swapped.toString()))
            }
            if (isMatra(c)) {
                emit(replaceAt(word, i, 1, ""))
                when (c) {
                    'े' -> emit(replaceAt(word, i, 1, "ै"))
                    'ै' -> emit(replaceAt(word, i, 1, "े"))
                    'ो' -> emit(replaceAt(word, i, 1, "ौ"))
                    'ौ' -> emit(replaceAt(word, i, 1, "ो"))
                    else -> Unit
                }
            }
            if (c == CANDRABINDU || c == ANUSVARA) {
                emit(replaceAt(word, i, 1, ""))
            } else if (next != CANDRABINDU && next != ANUSVARA && next != VIRAMA && !isMatra(next) &&
                (DevanagariScript.isConsonant(c) || isMatra(c) || DevanagariScript.isIndependentVowel(c))
            ) {
                emit(replaceAt(word, i + 1, 0, CANDRABINDU.toString()))
                emit(replaceAt(word, i + 1, 0, ANUSVARA.toString()))
            }
        }
    }
}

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

package org.akshar.linguistics.morph

import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.DevanagariTextNormalizer
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.morph.VerbParadigm.StemClass

/**
 * Makes the forms of a lemma from its word class alone. Unlike [NepaliMorphology.generate] it asks
 * no lexicon, so it also works for lemmas that are listed nowhere yet; in return the caller has to
 * know the word class. Lemmas it cannot inflect safely are refused with a reason.
 *
 * Forms go to a callback one at a time and nothing is kept, so a list of any length can be
 * streamed. The same form can come out of two cells (`गरे` is a past and a conditional).
 */
object NepaliFormGenerator {

    enum class LemmaClass {
        VERB,

        /** A verb in consonant + `नु` that the caller knows to keep its vowel: `दौडनु`, `दौडन्छ`. */
        VERB_KEEPS_VOWEL,
        NOUN,

        /** A name: cases and postpositions, no plural. */
        PROPER_NOUN,
        ADJECTIVE,
        PRONOUN,
        NUMERAL,

        /** Adverbs, conjunctions, postpositions, particles, interjections: the word itself. */
        INDECLINABLE,
    }

    enum class Refusal {
        /** Not one well-formed Devanagari word. */
        MALFORMED,

        /** A case marker, plural marker or particle, which nothing joins. */
        MARKER,

        /** Already a plural, so not a lemma. */
        INFLECTED,

        /** A noun with a halanta too many (`उस्`, `विकास्`); only a few consonants end a noun (`परिषद्`). */
        FINAL_HALANTA,

        /** Given as a verb, but not an infinitive in `नु` of a known shape. */
        NOT_AN_INFINITIVE,

        /**
         * A consonant without halanta before `नु` (`उघारनु`): either a spelling of `उघार्नु` or a verb
         * like `दौडनु`. See [LemmaClass.VERB_KEEPS_VOWEL].
         */
        AMBIGUOUS_STEM,

        /** A pronoun outside the closed list, or not in its direct form. */
        UNKNOWN_PRONOUN,
    }

    class Options(
        val maxRarity: Int = 2,
        /** Also accepted alternative spellings (`गर्छौं` beside `गर्छौँ`), marked in the cell. */
        val variants: Boolean = false,
        /**
         * Tells whether a word occurs in real text. When given, causatives, compounds and other
         * derived words are tried too and those that occur are made. Without it there are none,
         * because no rule says which nouns form `राष्ट्रवाद` and which do not.
         */
        val attested: ((String) -> Boolean)? = null,
        /**
         * Receives the forms of an [UnsureRule] when [attested] knows none of them for this lemma;
         * they are then not made. When `null`, unsure forms are made like all others.
         */
        val withheld: Sink? = null,
    )

    fun interface Sink {
        fun form(surface: String, cell: FormCell)
    }

    /** Sends the forms of [lemma] to [sink], the lemma itself included, or returns why it cannot. */
    fun forms(lemma: String, lemmaClass: LemmaClass, options: Options = Options(), sink: Sink): Refusal? {
        if (!isWellFormed(lemma)) return Refusal.MALFORMED
        if (lemma in NominalMorphology.BOUND_MARKERS && lemmaClass != LemmaClass.PRONOUN) return Refusal.MARKER
        when (lemmaClass) {
            LemmaClass.VERB -> return verb(lemma, false, options, sink)
            LemmaClass.VERB_KEEPS_VOWEL -> return verb(lemma, true, options, sink)
            LemmaClass.PRONOUN -> return pronoun(lemma, options, sink)
            LemmaClass.INDECLINABLE -> sink.form(lemma, LEMMA)
            LemmaClass.ADJECTIVE -> {
                sink.form(lemma, LEMMA)
                adjective(lemma, options, sink)
                derived(lemma, options, sink)
            }
            LemmaClass.NOUN, LemmaClass.PROPER_NOUN, LemmaClass.NUMERAL -> {
                if (NominalMorphology.isNeverABase(lemma) && lemmaClass != LemmaClass.NUMERAL) return Refusal.MARKER
                if (lemma.endsWith("हरू") || lemma.endsWith("हरु")) return Refusal.INFLECTED
                if (lemmaClass == LemmaClass.NOUN && lemma.last() == VIRAMA &&
                    !NominalMorphology.canEndInHalanta(lemma)
                ) {
                    return Refusal.FINAL_HALANTA
                }
                sink.form(lemma, LEMMA)
                when (lemmaClass) {
                    LemmaClass.NUMERAL -> numeral(lemma, options, sink)
                    LemmaClass.PROPER_NOUN -> name(lemma, options, sink)
                    else -> noun(lemma, options, sink)
                }
            }
        }
        return null
    }

    private val LEMMA = FormCells.single("", MorphTag.CASE, "LEMMA", 0)

    /** Sends every cell that applies to [stem]; all cells of one rule for a lemma must come in one call. */
    private fun emit(stem: String, cells: List<FormCell>, options: Options, sink: Sink) {
        val shown = if (options.withheld == null) null else rulesInUse(stem, cells, options)
        for (c in cells) {
            if (c.rarity > options.maxRarity || !c.fits(stem)) continue
            if (c.spelling != Spelling.STANDARD && !(options.variants && c.spelling == Spelling.VARIANT)) continue
            val surface = c.prefix + stem + c.tail
            if (shown == null || c.unsure == null || c.unsure in shown) {
                sink.form(surface, c)
            } else {
                options.withheld?.form(surface, c)
            }
        }
    }

    /** The unsure rules of which real text has a form of this stem. */
    private fun rulesInUse(stem: String, cells: List<FormCell>, options: Options): Set<UnsureRule> {
        val attested = options.attested ?: return emptySet()
        val found = HashSet<UnsureRule>()
        for (c in cells) {
            val rule = c.unsure ?: continue
            if (rule !in found && c.fits(stem) && attested(c.prefix + stem + c.tail)) found += rule
        }
        return found
    }

    // ---------------------------------------------------------------------------------------------
    // Verbs
    // ---------------------------------------------------------------------------------------------

    private fun verb(raw: String, keepsVowel: Boolean, options: Options, sink: Sink): Refusal? {
        if (!raw.endsWith("नु") || raw.length < 4) return Refusal.NOT_AN_INFINITIVE
        val lemma = withEyelash(raw)
        if (lemma == "लैजानु") {
            // लै + जानु in the present; the past belongs to लग्नु.
            val present = FormCells.ofIrregular("जानु")!!.filter { it.prefix.isEmpty() && it.tail.startsWith("जा") }
            emit("लै", present, options, sink)
            return null
        }
        irregularEnd(lemma)?.let { infinitive ->
            val before = lemma.substring(0, lemma.length - infinitive.length)
            if (before.isNotEmpty() && infinitive != "जानु") {
                emit(lemma.dropLast(2), sharedWithCompound(infinitive), options, sink)
                return null
            }
            // A compound verb (गरिदिनु) has no second auxiliary and no prefix before it.
            val own = vectorOf(infinitive)
            val cells = FormCells.ofIrregular(infinitive)!!
                .filter { it.vector == null || before.isEmpty() && it.vector != own }
            emit(before, cells, options, sink)
            return null
        }
        val cls = stemClass(lemma, keepsVowel) ?: return if (isAmbiguous(lemma)) {
            Refusal.AMBIGUOUS_STEM
        } else {
            Refusal.NOT_AN_INFINITIVE
        }
        val stem = lemma.substring(0, lemma.length - cls.infinitiveTail.length)
        val vector = vectorOf(lemma)
        val cells = FormCells.ofClass(cls)
        emit(stem, if (vector == null) cells else cells.filter { it.vector != vector }, options, sink)
        causative(stem, cls, options, sink)
        return null
    }

    /**
     * `ओइलिनु` is a stem in `इ` (`ओइलिएला`), `गरिलिनु` a compound with `लिनु` (`गरिलेला`), and the infinitive
     * does not show which. These are the forms both have.
     */
    private fun sharedWithCompound(infinitive: String): List<FormCell> {
        val stem = infinitive.dropLast(2)
        val compound = FormCells.ofIrregular(infinitive)!!.filter { it.vector == null }
            .mapTo(HashSet()) { it.prefix to it.tail }
        return FormCells.ofClass(StemClass.I_STEM)
            .filter { it.vector == null && (it.prefix to stem + it.tail) in compound }
    }

    private fun vectorOf(lemma: String): String? = when (lemma) {
        "रहनु" -> "रह"
        "सक्नु" -> "सक"
        "हाल्नु" -> "हाल"
        "दिनु" -> "दि"
        else -> null
    }

    /** `पुर्याउनु` is `पुर्‍याउनु`: a native verb has the eyelash; a subjoined `र` (`भित्र्याउनु`) stays. */
    internal fun withEyelash(lemma: String): String {
        val at = lemma.indexOf("र्य")
        if (at < 0 || at > 0 && lemma[at - 1] == VIRAMA) return lemma
        return lemma.substring(0, at + 2) + DevanagariScript.ZWJ + lemma.substring(at + 2)
    }

    /** The one-syllable verb [lemma] is, or ends in after an `इ` participle (`गरिदिनु`, `भइजानु`). */
    private fun irregularEnd(lemma: String): String? {
        if (FormCells.ofIrregular(lemma) != null) return lemma
        for (v in JOINING_IRREGULARS) {
            if (!lemma.endsWith(v)) continue
            val before = lemma[lemma.length - v.length - 1]
            if ((before == 'ि' || before == 'इ') && letters(lemma) >= 4) return v
        }
        return null
    }

    private val JOINING_IRREGULARS = listOf("दिनु", "लिनु", "जानु")

    /** The stem class the infinitive shows, or `null`. */
    internal fun stemClass(lemma: String, keepsVowel: Boolean = false): StemClass? {
        val n = lemma.length - 2
        val last = lemma[n - 1]
        if (last == VIRAMA) {
            // फर्क्नु and चाह्नु are misspellings: these stems keep their vowel.
            if (n < 3 || !DevanagariScript.isConsonant(lemma[n - 2]) || lemma[n - 2] == 'ह') return null
            return if (lemma[n - 3] == VIRAMA) null else StemClass.CONSONANT
        }
        if (last == 'उ') {
            if (n < 2) return null
            val vowel = lemma[n - 2]
            return if (vowel == 'ा' || vowel == 'आ' || vowel == 'ि') StemClass.U_STEM else null
        }
        if (last == 'ि' || last == 'इ') return if (letters(lemma) >= 3) StemClass.I_STEM else null
        if (!DevanagariScript.isConsonant(last) || n < 2) return null
        val cluster = last == 'ह' || n >= 3 && lemma[n - 2] == VIRAMA
        return if (cluster || keepsVowel) StemClass.CLUSTER else null
    }

    private fun isAmbiguous(lemma: String): Boolean =
        lemma.length >= 4 && DevanagariScript.isConsonant(lemma[lemma.length - 3])

    /** `गराउनु` from `गर्नु`, when real text has one of its everyday forms. */
    private fun causative(stem: String, cls: StemClass, options: Options, sink: Sink) {
        val attested = options.attested ?: return
        if (cls != StemClass.CONSONANT && cls != StemClass.CLUSTER) return
        if (stem.length > 1 && stem[stem.length - 2] == 'ा') return
        if (CAUSATIVE_PROBES.count { attested(stem + it) } < 2) return
        emit(stem, FormCells.CAUSATIVE, options, sink)
    }

    private val CAUSATIVE_PROBES = listOf("ाउनु", "ाउने", "ाउन", "ाउँछ", "ाएको", "ायो", "ाए", "ाएर")

    // ---------------------------------------------------------------------------------------------
    // Nouns, adjectives, numerals
    // ---------------------------------------------------------------------------------------------

    private fun noun(lemma: String, options: Options, sink: Sink) {
        when (lemma[lemma.length - 1]) {
            VIRAMA -> emit(lemma, FormCells.NOUN_AFTER_HALANTA, options, sink)
            'ो' -> {
                // केटाहरू and केटालाई, and बाटोमा beside बाटामा; the plural is made on the oblique only.
                emit(lemma, FormCells.NOUN_DIRECT, options, sink)
                emit(lemma.substring(0, lemma.length - 1), FormCells.NOUN_OBLIQUE, options, sink)
            }
            else -> emit(lemma, FormCells.NOUN, options, sink)
        }
        derived(lemma, options, sink)
    }

    private fun name(lemma: String, options: Options, sink: Sink) {
        val halanta = lemma[lemma.length - 1] == VIRAMA
        val cells = if (halanta) FormCells.NAME.filter { it.morphs[0].tag != MorphTag.POSTPOSITION } else FormCells.NAME
        emit(lemma, cells, options, sink)
    }

    private fun adjective(lemma: String, options: Options, sink: Sink) {
        if (lemma[lemma.length - 1] != 'ो') return
        emit(lemma.substring(0, lemma.length - 1), FormCells.ADJECTIVE_O, options, sink)
    }

    private fun numeral(lemma: String, options: Options, sink: Sink) {
        emit(lemma, FormCells.NUMERAL, options, sink)
        // एक, दुई, तीन, चार, छ and नौ have ordinals of their own (पहिलो, छैटौँ).
        if (lemma !in OWN_ORDINAL && DevanagariScript.isConsonant(lemma[lemma.length - 1])) {
            sink.form(lemma + "ौँ", FormCells.ORDINAL)
        }
    }

    private val OWN_ORDINAL = setOf("एक", "दुई", "तीन", "तिन", "चार", "छ", "नौ")

    /** Compounds and derivations of [lemma] that real text has (`राष्ट्रवाद`, `उपसमिति`, `सुन्दरता`). */
    private fun derived(lemma: String, options: Options, sink: Sink) {
        val attested = options.attested ?: return
        if (options.maxRarity < 1 || letters(lemma) < 3) return
        val last = lemma[lemma.length - 1]
        if (last == VIRAMA) return
        for (c in FormCells.DERIVED) if (attested(c.prefix + lemma + c.tail)) sink.form(c.prefix + lemma + c.tail, c)
        val stem = when {
            DevanagariScript.isConsonant(last) -> lemma
            last == 'ा' -> lemma.substring(0, lemma.length - 1)
            else -> return
        }
        for (c in FormCells.DERIVED_BY_SANDHI) if (attested(stem + c.tail)) sink.form(stem + c.tail, c)
    }

    // ---------------------------------------------------------------------------------------------
    // Pronouns
    // ---------------------------------------------------------------------------------------------

    /**
     * How a pronoun inflects. Case markers and postpositions join the oblique stem (`जसबाट`, never
     * `जोबाट`); [own] are the forms with a stem of their own, which replace the regular ones.
     */
    private class PronounForms(
        val oblique: String,
        val without: Set<String> = emptySet(),
        val own: List<String> = emptyList(),
        /** The stem of the plural in `हरू`, or `null` when there is none. */
        val plural: String? = null,
        /** The stem of what [without] leaves out, when it is regular on another stem. */
        val short: String? = null,
    )

    private val GENITIVE = setOf("को", "का", "की", "कै")
    private val SHORT_STEM = GENITIVE + setOf("ले", "लाई")

    private val PRONOUNS: Map<String, PronounForms> = HashMap<String, PronounForms>().apply {
        put("म", PronounForms("म", GENITIVE + "ले", listOf("मैले", "मेरो", "मेरा", "मेरी", "मेरै")))
        put("तँ", PronounForms("तँ", GENITIVE + "ले", listOf("तैँले", "तेरो", "तेरा", "तेरी", "तेरै")))
        put("हामी", PronounForms("हामी", GENITIVE, listOf("हाम्रो", "हाम्रा", "हाम्री", "हाम्रै"), "हामी"))
        put("तिमी", PronounForms("तिमी", GENITIVE, listOf("तिम्रो", "तिम्रा", "तिम्री", "तिम्रै"), "तिमी"))
        put("आफू", PronounForms("आफू", GENITIVE, listOf("आफ्नो", "आफ्ना", "आफ्नी", "आफ्नै"), "आफू"))
        for (word in listOf("तपाईं", "तपाईँ", "उहाँ", "अरू")) put(word, PronounForms(word, plural = word))
        put("ऊ", PronounForms("उस", own = listOf("ऊसँग")))
        put("यो", PronounForms("यस"))
        put("त्यो", PronounForms("त्यस"))
        put("को", PronounForms("कस"))
        put("जो", PronounForms("जस"))
        put("कोही", PronounForms("कसै"))
        for ((word, stem) in listOf("उनी" to "उन", "यिनी" to "यिन", "तिनी" to "तिन")) {
            put(word, PronounForms(word, SHORT_STEM, plural = word, short = stem))
        }
        for (word in listOf("के", "जे", "केही", "सबै")) put(word, PronounForms(word))
    }

    /** `true` for the direct form of a pronoun of the closed list. */
    internal fun isPronoun(word: String): Boolean = word in PRONOUNS

    private fun pronoun(lemma: String, options: Options, sink: Sink): Refusal? {
        val p = PRONOUNS[lemma] ?: return Refusal.UNKNOWN_PRONOUN
        sink.form(lemma, LEMMA)
        for (c in FormCells.PRONOUN) {
            val outer = c.morphs[0]
            if (outer.surface in p.without) {
                if (p.short != null) emit(p.short, listOf(c), options, sink)
            } else {
                emit(p.oblique, listOf(c), options, sink)
            }
        }
        for (form in p.own) sink.form(form, FormCells.OWN_PRONOUN)
        if (p.plural != null) emit(p.plural, FormCells.PRONOUN_PLURAL.filter { it.isPlural }, options, sink)
        return null
    }

    // ---------------------------------------------------------------------------------------------
    // Well-formedness
    // ---------------------------------------------------------------------------------------------

    private const val VIRAMA = DevanagariScript.VIRAMA

    private fun letters(word: String): Int = NominalMorphology.baseLetters(word)

    /**
     * `true` when [word] is one Devanagari word whose signs all have something to stand on: it
     * starts with a letter, a vowel sign or halanta follows a consonant, no sign is doubled, and
     * a joiner is written only in the eyelash `र्‍`. This is a check of the script, not of the language.
     */
    fun isWellFormed(word: String): Boolean {
        if (word.isEmpty() || !NepaliWordForms.isDevanagariWord(word)) return false
        var previous = '\u0000'
        for (i in word.indices) {
            val c = word[i]
            val ok = when {
                DevanagariScript.isConsonant(c) -> true
                // नैर्ऋत is the one shape with a vowel letter after a halanta.
                DevanagariScript.isIndependentVowel(c) -> previous != VIRAMA || c == 'ऋ' && word[i - 2] == 'र'
                DevanagariScript.isDependentVowel(c) || c == VIRAMA -> DevanagariScript.isConsonant(previous)
                c == DevanagariScript.ZWJ ->
                    previous == VIRAMA && i >= 2 && word[i - 2] == DevanagariScript.LETTER_RA && i + 1 < word.length
                c == 'ँ' || c == 'ं' || c == 'ः' ->
                    DevanagariScript.isConsonant(previous) || DevanagariScript.isIndependentVowel(previous) ||
                        DevanagariScript.isDependentVowel(previous)
                else -> false
            }
            if (!ok) return false
            previous = c
        }
        return DevanagariTextNormalizer.normalizeWord(word) == word
    }
}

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
 * Recognises inflected Nepali verb forms written in Devanagari and says whether a form can end a
 * sentence.
 *
 * The paradigm follows the conjugation tables of the project's Nepali grammar reference
 * (`docs/skills/nepali-byakaran/references/kriya-vakya.md`): simple, habitual and unknown past,
 * present, future, probable, imperative and optative forms with their negatives, the honorific
 * `नु` + `हुनु` and obligation `नु` + `पर्नु` compounds, passive `इ` stems, and compound verbs made of
 * an `इ` participle plus a vector verb (`गरिसक्यो`, `भनिदिनुहोस्`, `आइपुग्छ`).
 *
 * A form is accepted only when its stem leads to an infinitive that is in the lexicon, so the
 * analysis never invents verbs. It complements [NepaliMorphologyEngine], whose suffix list is tuned
 * for Romanized input; this object reads Devanagari only and adds the grammatical facts that
 * punctuation restoration, agreement checks and conservative correction need.
 */
object NepaliVerbForms {

    /** Whether a verb form can close a sentence. */
    enum class Finiteness {
        /** A finite form: `गर्छ`, `गयो`, `आउनुहोस्`, `छैन`. */
        FINITE,

        /**
         * A form that is finite in one reading and dependent in another: `गए` (they went, or "if
         * one goes"), `गर` (do!, or a noun), `गइन` (she did not go).
         */
        WEAK,

        /** Participles, infinitives and converbs: `गरेको`, `गर्न`, `गरेर`, `जाँदै`. */
        NON_FINITE,
    }

    enum class Person { FIRST_SINGULAR, FIRST_PLURAL, SECOND, THIRD, HONORIFIC, UNKNOWN }

    class Analysis(
        /** The dictionary form (`गर्नु`) the word belongs to. */
        val infinitive: String,
        val finiteness: Finiteness,
        val person: Person,
        val isImperative: Boolean,
        val isNegative: Boolean,
    )

    /** Analyses [word] (canonical Devanagari, one token) or returns `null` when it is not a verb form. */
    fun analyze(word: String, lexicon: NepaliCoreLexicon): Analysis? {
        if (word.isEmpty() || word.length > MAX_WORD_LENGTH) return null
        val analysis = analyzeInternal(word, lexicon, allowNegativePrefix = true, depth = 0) ?: return null
        if (word in CLOSED_FORMS) return analysis
        // A ranked headword is not re-read as a form of a verb that only the unranked extended
        // list knows: `माला`, `छाला` and `रेडियो` are nouns, not forms of `मानु`, `छानु`, `रेड्नु`.
        val own = lexicon.entry(word)
        if (own != null && !own.isExtendedVocabulary) {
            val infinitive = lexicon.entry(analysis.infinitive)
            if (infinitive == null || infinitive.isExtendedVocabulary) return null
        }
        return analysis
    }

    /** `true` when [word] is a finite verb form (strong reading only). */
    fun isFinite(word: String, lexicon: NepaliCoreLexicon): Boolean =
        analyze(word, lexicon)?.finiteness == Finiteness.FINITE

    /**
     * The infinitive in [lexicon] for a bare verb stem as it appears before a consonant-initial
     * ending (`गर्`, `खा`, `आउ`, `फर्क`), or `null`.
     */
    fun infinitiveOfStem(rawStem: String, lexicon: NepaliCoreLexicon): String? =
        infinitiveOf(rawStem, lexicon, droppedU = false, depth = 0)

    // ---------------------------------------------------------------------------------------------

    private const val MAX_WORD_LENGTH = 40
    private const val VIRAMA = DevanagariScript.VIRAMA
    private const val CANDRABINDU = DevanagariScript.CANDRABINDU
    private const val ZWJ = DevanagariScript.ZWJ

    private enum class Attach { CONSONANT, VOWEL_STEM_ONLY, E, I, II, Y, AU, U }

    private class Ending(
        val text: String,
        val attach: Attach,
        val finiteness: Finiteness,
        val person: Person,
        val imperative: Boolean = false,
        val negative: Boolean = false,
    ) {
        /** For vowel-initial endings: the same ending written with a dependent vowel sign. */
        val matraText: String = when (attach) {
            Attach.E, Attach.I, Attach.II, Attach.AU, Attach.U -> matraOf(text[0]).toString() + text.substring(1)
            else -> text
        }
    }

    private fun matraOf(vowel: Char): Char = when (vowel) {
        'ए' -> 'े'
        'इ' -> 'ि'
        'ई' -> 'ी'
        'औ' -> 'ौ'
        'ऊ' -> 'ू'
        'उ' -> 'ु'
        'ओ' -> 'ो'
        else -> vowel
    }

    private val F = Finiteness.FINITE
    private val W = Finiteness.WEAK
    private val N = Finiteness.NON_FINITE
    private val P1S = Person.FIRST_SINGULAR
    private val P1P = Person.FIRST_PLURAL
    private val P2 = Person.SECOND
    private val P3 = Person.THIRD
    private val HON = Person.HONORIFIC
    private val PX = Person.UNKNOWN

    private fun endings(
        attach: Attach,
        finiteness: Finiteness,
        person: Person,
        vararg texts: String,
        imperative: Boolean = false,
        negative: Boolean = false,
    ): List<Ending> = texts.map { Ending(it, attach, finiteness, person, imperative, negative) }

    /** All endings, longest first so that `नेछन्` is tried before `छन्` and `न्`. */
    private val ENDINGS: List<Ending> = (
        // Present.
        endings(Attach.CONSONANT, F, P3, "छ", "छन्", "छे", "छिन्", "दछ", "दछन्", "दछे", "दछिन्") +
            endings(Attach.CONSONANT, F, P1S, "छु", "दछु") +
            endings(Attach.CONSONANT, F, P1P, "छौँ", "छौं", "दछौँ", "दछौं") +
            endings(Attach.CONSONANT, F, P2, "छौ", "छस्", "छ्यौ", "छेस्", "दछौ", "दछस्") +
            // Present negative.
            endings(Attach.CONSONANT, F, P3, "दैन", "दैनन्", "दिन", "दिनन्", negative = true) +
            endings(Attach.CONSONANT, F, P1S, "दिनँ", "दिनं", negative = true) +
            endings(Attach.CONSONANT, F, P1P, "दैनौँ", "दैनौं", negative = true) +
            endings(Attach.CONSONANT, F, P2, "दैनौ", "दैनस्", negative = true) +
            endings(Attach.VOWEL_STEM_ONLY, F, P3, "न्न", "न्नन्", negative = true) +
            endings(Attach.VOWEL_STEM_ONLY, F, P1S, "न्नँ", "न्नं", negative = true) +
            endings(Attach.VOWEL_STEM_ONLY, F, P1P, "न्नौँ", "न्नौं", negative = true) +
            endings(Attach.VOWEL_STEM_ONLY, F, P2, "न्नौ", negative = true) +
            // Habitual past and its negative.
            endings(Attach.CONSONANT, F, P3, "थ्यो", "थे", "थी", "थिन्", "दथ्यो", "दथे") +
            endings(Attach.CONSONANT, F, P1S, "थेँ", "थें", "दथेँ") +
            endings(Attach.CONSONANT, F, P1P, "थ्यौँ", "थ्यौं") +
            endings(Attach.CONSONANT, F, P2, "थ्यौ", "थिस्") +
            endings(Attach.CONSONANT, F, P3, "दैनथ्यो", "दैनथे", "दिनथी", "दिनथिन्", negative = true) +
            endings(Attach.CONSONANT, F, P1S, "दैनथेँ", "दिनथेँ", negative = true) +
            endings(Attach.CONSONANT, F, P1P, "दैनथ्यौँ", "दैनथ्यौं", negative = true) +
            endings(Attach.CONSONANT, F, P2, "दैनथ्यौ", "दैनथिस्", negative = true) +
            // Future.
            endings(Attach.CONSONANT, F, P3, "नेछ", "नेछन्", "नेछे", "नेछिन्") +
            endings(Attach.CONSONANT, F, P1S, "नेछु") +
            endings(Attach.CONSONANT, F, P1P, "नेछौँ", "नेछौं") +
            endings(Attach.CONSONANT, F, P2, "नेछौ", "नेछस्") +
            endings(Attach.CONSONANT, F, P3, "नेछैन", "नेछैनन्", negative = true) +
            endings(Attach.CONSONANT, F, P1S, "नेछैनँ", negative = true) +
            endings(Attach.CONSONANT, F, P1P, "नेछैनौँ", "नेछैनौं", negative = true) +
            endings(Attach.CONSONANT, F, P2, "नेछैनौ", negative = true) +
            // Probable.
            endings(Attach.CONSONANT, F, P3, "ला", "लान्", "लिन्") +
            endings(Attach.CONSONANT, F, P2, "लास्") +
            // Requests that are single words.
            endings(Attach.CONSONANT, F, HON, "नुस्", "नोस्", "नुहोस", imperative = true) +
            // Infinitives, participles and converbs.
            endings(
                Attach.CONSONANT, N, PX,
                "नु", "नू", "न", "ने", "नाले", "नाको", "नाका", "नासाथ",
                "दै", "दा", "दो", "दी", "दाखेरि", "दासम्म", "दादेखि", "दैमा",
            ) +
            // Simple past and the forms built on the same stem.
            endings(Attach.E, W, P3, "ए") +
            endings(Attach.E, F, P1S, "एँ", "एं") +
            endings(Attach.E, F, P2, "एस्") +
            endings(Attach.E, F, P3, "एछ", "एछन्") +
            endings(Attach.E, F, P1S, "एछु") +
            endings(Attach.E, F, P1P, "एछौँ", "एछौं") +
            endings(Attach.E, F, P2, "एछौ", "एछस्") +
            endings(Attach.E, F, P3, "एन", "एनन्", "एनछ", "एनछन्", negative = true) +
            endings(Attach.E, F, P1P, "एनौँ", "एनौं", "एनछौँ", negative = true) +
            endings(Attach.E, F, P2, "एनौ", "एनछौ", negative = true) +
            endings(Attach.E, F, P1S, "एनछु", negative = true) +
            endings(
                Attach.E, N, PX,
                "एको", "एका", "एकी", "एकै", "एर", "एरै", "एपछि", "एसम्म", "एदेखि", "एमा", "एता",
                "एझैँ", "एजस्तो", "एजस्तै", "एजति", "एबापत", "एसँगै", "एलगत्तै",
            ) +
            endings(Attach.I, F, P3, "इन्", "इछ", "इछे", "इछिन्") +
            endings(Attach.I, F, P2, "इस्", "इछस्", "इछेस्", "इछ्यौ") +
            endings(Attach.I, F, P1S, "इनँ", "इनं", negative = true) +
            endings(Attach.I, W, P3, "इन", negative = true) +
            endings(Attach.I, F, P3, "इनन्", "इनछ", "इनछे", "इनछिन्", negative = true) +
            endings(Attach.I, F, P2, "इनस्", negative = true) +
            endings(Attach.I, N, PX, "इ", "इकन") +
            endings(Attach.II, N, PX, "ई", "ईकन") +
            endings(Attach.Y, F, P3, "यो", "योस्") +
            endings(Attach.Y, F, P2, "यौ") +
            endings(Attach.Y, F, P1P, "यौँ", "यौं") +
            // Hortative, optative and first-person probable.
            endings(Attach.AU, F, P1P, "औँ", "औं", "औँला", "औंला") +
            endings(Attach.AU, F, P2, "औला") +
            endings(Attach.U, F, P1S, "ऊँ", "ऊं", "उँला", "उंला") +
            endings(Attach.U, F, P3, "ऊन्", "उन्", "ओस्") +
            endings(Attach.U, F, P2, "ऊ", imperative = true)
        ).sortedByDescending { it.text.length }

    private class Closed(val finiteness: Finiteness, val person: Person, val negative: Boolean, val infinitive: String)

    private fun closed(
        infinitive: String,
        person: Person,
        negative: Boolean,
        vararg words: String,
        finiteness: Finiteness = F,
    ): List<Pair<String, Closed>> = words.map { it to Closed(finiteness, person, negative, infinitive) }

    /** The irregular existential, identificational and past copulas. */
    private val CLOSED_FORMS: Map<String, Closed> = (
        closed("हुनु", P3, false, "छ", "छन्", "छे", "छिन्", "हो", "हुन्", "थियो", "थिए", "थिई", "थिइन्") +
            closed("हुनु", P1S, false, "छु", "हुँ", "हुं", "थिएँ", "थिएं") +
            closed("हुनु", P1P, false, "छौँ", "छौं", "हौँ", "हौं", "थियौँ", "थियौं") +
            closed("हुनु", P2, false, "छौ", "छस्", "छ्यौ", "छेस्", "हौ", "होस्", "थियौ", "थिइस्") +
            closed("हुनु", P3, true, "छैन", "छैनन्", "होइन", "होइनन्", "हैन", "हैनन्", "थिएन", "थिएनन्", "थिइनन्") +
            closed("हुनु", P3, true, "थिइन", finiteness = W) +
            closed("हुनु", P1S, true, "छैनँ", "छुइनँ", "होइनँ", "थिइनँ") +
            closed("हुनु", P1P, true, "छैनौँ", "छैनौं", "होइनौँ", "थिएनौँ", "थिएनौं") +
            closed("हुनु", P2, true, "छैनौ", "छैनस्", "होइनौ", "थिएनौ", "थिइनस्")
        ).toMap()

    /** Stems that change before a vowel-initial or `य`-initial ending. */
    private val IRREGULAR_BEFORE_VOWEL: Map<String, String> = mapOf(
        "ग" to "जानु",
        "भ" to "हुनु",
        "रो" to "रुनु",
        "धो" to "धुनु",
    )

    /** Stems that change before `ला`, `ऊ` and `ओस्`. */
    private val IRREGULAR_BEFORE_L: Map<String, String> = mapOf(
        "हो" to "हुनु",
        "दे" to "दिनु",
        "ले" to "लिनु",
    )

    /**
     * Vector verbs of compound verbs, written without a final virama. The main verb stands before
     * them as an `इ` participle: `गरि` + `सक्`, `खाइ` + `दि`, `भनि` + `हाल्`.
     */
    private val VECTOR_STEMS: List<String> = listOf(
        "पठाउ", "पठा", "बक्सि", "बक्स", "सक", "हाल", "रह", "राख", "छाड", "छोड", "बस", "हेर", "पुग", "माग",
        "दि", "लि", "आउ", "जा", "आ", "ग",
    )

    /** Words ending in `नु` that are not infinitives although a verb-like stem can be cut from them. */
    private val NOT_INFINITIVES: Set<String> =
        setOf("भानु", "मनु", "तनु", "धनु", "सानु", "हनु", "जनु", "रेणु", "वेणु", "अनु")

    private val AUXILIARY_INFINITIVES: Set<String> = setOf("हुनु", "पर्नु")

    private fun analyzeInternal(
        word: String,
        lexicon: NepaliCoreLexicon,
        allowNegativePrefix: Boolean,
        depth: Int,
    ): Analysis? {
        val closedForm = CLOSED_FORMS[word]
        if (closedForm != null) {
            val imperative = word == "होस्"
            val c = closedForm
            return Analysis(c.infinitive, c.finiteness, c.person, imperative, c.negative)
        }

        for (ending in ENDINGS) {
            val infinitive = matchEnding(word, ending, lexicon) ?: continue
            return Analysis(infinitive, ending.finiteness, ending.person, ending.imperative, ending.negative)
        }

        // Honorific and obligation compounds: infinitive + a form of हुनु or पर्नु.
        if (depth == 0) {
            var nu = word.indexOf("नु", 1)
            while (nu >= 0) {
                val tail = word.substring(nu + 2)
                if (tail.length >= 2) {
                    val main = infinitiveOf(word.substring(0, nu), lexicon, droppedU = false, depth = 0)
                    if (main != null) {
                        val aux = analyzeInternal(tail, lexicon, allowNegativePrefix = false, depth = 1)
                            ?: analyzeInternal(withEyelash(tail), lexicon, allowNegativePrefix = false, depth = 1)
                        if (aux != null && aux.infinitive in AUXILIARY_INFINITIVES) {
                            val honorific = aux.infinitive == "हुनु"
                            return Analysis(
                                infinitive = main,
                                finiteness = aux.finiteness,
                                person = if (honorific) HON else aux.person,
                                isImperative = honorific && tail.startsWith("हो") && tail != "होला",
                                isNegative = aux.isNegative,
                            )
                        }
                    }
                }
                nu = word.indexOf("नु", nu + 1)
            }
        }

        // The bare stem is the plain imperative: गर, बस, गर्, बस्.
        if (depth == 0 && word.length >= 2) {
            val stem = if (word.endsWith(VIRAMA)) word else word + VIRAMA
            if (DevanagariScript.isConsonant(stem[stem.length - 2])) {
                val infinitive = stem + "नु"
                if (isInfinitive(infinitive, lexicon)) {
                    return Analysis(infinitive, W, P2, isImperative = true, isNegative = false)
                }
            }
        }

        // Negation by prefix: नगर्नु, नगरी, नजाऊ, नआओस्, नहोला.
        if (allowNegativePrefix && word.length >= 3 && word[0] == 'न' &&
            (DevanagariScript.isConsonant(word[1]) || DevanagariScript.isIndependentVowel(word[1]))
        ) {
            val positive = analyzeInternal(word.substring(1), lexicon, allowNegativePrefix = false, depth = depth)
            if (positive != null && !positive.isNegative) {
                return Analysis(positive.infinitive, positive.finiteness, positive.person, positive.isImperative, true)
            }
        }
        return null
    }

    /** `पर्यो` is also accepted with the eyelash spelling when the caller could not write the joiner. */
    private fun withEyelash(tail: String): String {
        val at = tail.indexOf("र्य")
        return if (at < 0) tail else tail.substring(0, at + 2) + ZWJ + tail.substring(at + 2)
    }

    private fun matchEnding(word: String, ending: Ending, lexicon: NepaliCoreLexicon): String? {
        when (ending.attach) {
            Attach.CONSONANT -> {
                if (!word.endsWith(ending.text) || word.length <= ending.text.length) return null
                val raw = word.substring(0, word.length - ending.text.length)
                val first = ending.text[0]
                val last = raw[raw.length - 1]
                if (last == VIRAMA) {
                    val direct = infinitiveOf(raw, lexicon, droppedU = false, depth = 0)
                    if (direct != null) return direct
                    // A vowel stem takes a linking न् before छ and थ: खान्छ, जान्थ्यो, फर्कन्छ.
                    if ((first == 'छ' || first == 'थ') && raw.endsWith("न्") && raw.length > 2) {
                        val vowelStem = raw.substring(0, raw.length - 2)
                        if (!vowelStem.endsWith(VIRAMA)) {
                            return infinitiveOf(vowelStem, lexicon, droppedU = false, depth = 0)
                        }
                    }
                    return null
                }
                if (last == CANDRABINDU) {
                    // आउँछ, खाँदै, दिँदैन, फर्कँदा: the nasal links a vowel stem to छ, थ and द.
                    if (first != 'छ' && first != 'थ' && first != 'द') return null
                    val vowelStem = raw.substring(0, raw.length - 1)
                    if (vowelStem.isEmpty() || vowelStem.endsWith(VIRAMA)) return null
                    if (first != 'द' && !vowelStem.endsWith('उ')) return null
                    return infinitiveOf(vowelStem, lexicon, droppedU = false, depth = 0)
                }
                // Endings in न and ल attach to every stem as it is: खाने, आउनु, फर्कन, होला.
                if (first != 'न' && first != 'ल') return null
                if (first == 'ल') {
                    val irregular = IRREGULAR_BEFORE_L[raw]
                    if (irregular != null && irregular in lexicon) return irregular
                }
                return infinitiveOf(raw, lexicon, droppedU = false, depth = 0)
            }

            Attach.VOWEL_STEM_ONLY -> {
                if (!word.endsWith(ending.text) || word.length <= ending.text.length) return null
                val raw = word.substring(0, word.length - ending.text.length)
                if (raw.endsWith(VIRAMA) || raw.endsWith(CANDRABINDU)) return null
                return infinitiveOf(raw, lexicon, droppedU = false, depth = 0)
            }

            Attach.Y -> {
                if (!word.endsWith(ending.text) || word.length <= ending.text.length) return null
                val raw = word.substring(0, word.length - ending.text.length)
                if (raw.endsWith(ZWJ)) {
                    val stem = raw.substring(0, raw.length - 1)
                    if (!stem.endsWith("र्")) return null
                    return infinitiveOf(stem, lexicon, droppedU = false, depth = 0)
                }
                if (raw.endsWith(VIRAMA)) return infinitiveOfConsonantBase(raw.substring(0, raw.length - 1), lexicon)
                return infinitiveOfVowelBase(raw, lexicon)
            }

            Attach.E, Attach.I, Attach.II, Attach.AU, Attach.U -> {
                // Consonant stem: the ending is written with a vowel sign on the last consonant.
                val matraText = ending.matraText
                val consonantStemAllowed = !(ending.attach == Attach.U && ending.text == "ऊ")
                if (consonantStemAllowed && word.endsWith(matraText) && word.length > matraText.length) {
                    val base = word.substring(0, word.length - matraText.length)
                    if (DevanagariScript.isConsonant(base[base.length - 1])) {
                        val found = infinitiveOfConsonantBase(base, lexicon)
                        if (found != null) return found
                    }
                }
                // Vowel stem: the ending keeps its independent vowel.
                if (word.endsWith(ending.text) && word.length > ending.text.length) {
                    val raw = word.substring(0, word.length - ending.text.length)
                    if (ending.attach == Attach.U) {
                        val irregular = IRREGULAR_BEFORE_L[raw]
                        if (irregular != null && irregular in lexicon) return irregular
                    }
                    return infinitiveOfVowelBase(raw, lexicon)
                }
                return null
            }
        }
    }

    /** [base] is a consonant stem written without its virama: `गर`, `बस`, `फर्क`, `गरिसक`. */
    private fun infinitiveOfConsonantBase(base: String, lexicon: NepaliCoreLexicon): String? {
        if (base.isEmpty() || !DevanagariScript.isConsonant(base[base.length - 1])) return null
        return infinitiveOf(base + VIRAMA, lexicon, droppedU = false, depth = 0)
            ?: infinitiveOf(base, lexicon, droppedU = false, depth = 0)
    }

    /** [raw] is what stands before a vowel-initial ending of a vowel stem: `खा`, `आ`, `दि`, `ग`, `भ`. */
    private fun infinitiveOfVowelBase(raw: String, lexicon: NepaliCoreLexicon): String? {
        if (raw.isEmpty()) return null
        val irregular = IRREGULAR_BEFORE_VOWEL[raw]
        if (irregular != null) return if (irregular in lexicon) irregular else null
        val last = raw[raw.length - 1]
        if (last == VIRAMA || last == CANDRABINDU || DevanagariScript.isConsonant(last)) return null
        return infinitiveOf(raw, lexicon, droppedU = true, depth = 0)
    }

    private fun infinitiveOf(rawStem: String, lexicon: NepaliCoreLexicon, droppedU: Boolean, depth: Int): String? {
        if (rawStem.isEmpty()) return null
        if (droppedU) {
            // आउनु and पिउनु lose their उ before a vowel: आयो, आएको, पिए.
            val withU = rawStem + "उनु"
            if (isInfinitive(withU, lexicon)) return withU
        }
        val direct = rawStem + "नु"
        if (isInfinitive(direct, lexicon)) return direct
        if (depth >= MAX_STEM_DEPTH) return null

        // Passive and participle stems in इ: गरि (गर्), खाइ (खा), बनाइ (बनाउ), गइ (जा).
        if (rawStem.length >= 2 && rawStem.endsWith('ि')) {
            val base = rawStem.substring(0, rawStem.length - 1)
            if (DevanagariScript.isConsonant(base[base.length - 1])) {
                val active = infinitiveOf(base + VIRAMA, lexicon, droppedU = false, depth = depth + 1)
                    ?: infinitiveOf(base, lexicon, droppedU = false, depth = depth + 1)
                if (active != null) return active
            }
        }
        if (rawStem.length >= 2 && rawStem.endsWith('इ')) {
            val base = rawStem.substring(0, rawStem.length - 1)
            val irregular = IRREGULAR_BEFORE_VOWEL[base]
            if (irregular != null && irregular in lexicon) return irregular
            val last = base[base.length - 1]
            if (last != VIRAMA && !DevanagariScript.isConsonant(last)) {
                val active = infinitiveOf(base, lexicon, droppedU = true, depth = depth + 1)
                if (active != null) return active
            }
        }

        // Compound verb: इ participle of the main verb + vector verb stem.
        val bare = if (rawStem.endsWith(VIRAMA)) rawStem.substring(0, rawStem.length - 1) else rawStem
        for (vector in VECTOR_STEMS) {
            if (bare.length <= vector.length + 1 || !bare.endsWith(vector)) continue
            val participle = bare.substring(0, bare.length - vector.length)
            if (!participle.endsWith('ि') && !participle.endsWith('इ')) continue
            val main = infinitiveOf(participle, lexicon, droppedU = false, depth = depth + 1)
            if (main != null) return main
        }

        // Obligation stem: गर्नुपर् (गर्नुपर्छ, गर्नुपर्‍यो, गर्नुपरेको).
        if (bare.length > 4 && bare.endsWith("नुपर")) {
            val main = infinitiveOf(bare.substring(0, bare.length - 4), lexicon, droppedU = false, depth = depth + 1)
            if (main != null) return main
        }
        return null
    }

    private const val MAX_STEM_DEPTH = 2

    /**
     * `true` when [word] is a verb infinitive in [lexicon]. Short vowel stems (`खानु`, `दिनु`) must
     * also have their `ने` participle in the lexicon, which keeps nouns such as `भानु` out.
     */
    private fun isInfinitive(word: String, lexicon: NepaliCoreLexicon): Boolean {
        if (word.length < 3 || word in NOT_INFINITIVES || word !in lexicon) return false
        val stem = word.substring(0, word.length - 2)
        val last = stem[stem.length - 1]
        if (last == VIRAMA || last == 'उ' || stem.length >= 4) return true
        return (stem + "ने") in lexicon || (stem + "न्छ") in lexicon
    }
}

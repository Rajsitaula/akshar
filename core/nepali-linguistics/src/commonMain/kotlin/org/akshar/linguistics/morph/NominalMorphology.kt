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
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliVerbForms.Finiteness
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.VerbParadigm.Host

/**
 * Reads a word as a noun, pronoun, numeral, adjective or participle with the suffixes that Nepali
 * writes joined to it:
 *
 * `base (classifier or honorific)? (plural हरू)? (postposition)? (case)?`
 *
 * The order is fixed and each slot is filled at most once, because the grammar reference allows
 * one joined postposition: a second one is a word of its own (`घरका अगाडि`, `मेरा लागि`). The
 * exceptions that people do write joined (`साथीसँगको`, `गाउँभित्रका`) are listed per postposition.
 */
internal object NominalMorphology {

    private enum class Slot { CLASSIFIER, PLURAL, POSTPOSITION, CASE }

    /** Which case markers may follow a postposition. */
    private enum class After { NOTHING, GENITIVE, PLACE }

    private class Suffix(
        val text: String,
        val slot: Slot,
        val after: After = After.NOTHING,
        val spelling: Spelling = Spelling.STANDARD,
        val tag: MorphTag = when (slot) {
            Slot.CLASSIFIER -> MorphTag.CLASSIFIER
            Slot.PLURAL -> MorphTag.PLURAL
            Slot.POSTPOSITION -> MorphTag.POSTPOSITION
            Slot.CASE -> MorphTag.CASE
        },
    )

    /** What a suffix chain can be attached to. */
    private class Base(
        val root: String,
        val rootClass: RootClass,
        val morphs: List<Morph>,
        val confidence: Double,
        val spelling: Spelling = Spelling.STANDARD,
        val participle: VerbFeatures? = null,
    )

    private val GENITIVE = setOf("को", "का", "की", "कै")
    private val PLACE = GENITIVE + setOf("मा", "मै", "बाट", "बाटै", "ले", "लाई")

    private fun case(vararg texts: String) = texts.map { Suffix(it, Slot.CASE) }

    private fun post(after: After, vararg texts: String) = texts.map { Suffix(it, Slot.POSTPOSITION, after) }

    private val SUFFIXES: List<Suffix> =
        case("ले", "लाई", "को", "का", "की", "कै", "मा", "मै", "बाट", "बाटै") +
            post(
                After.PLACE,
                "भित्र", "बाहिर", "माथि", "मुनि", "तल", "अघि", "अगाडि", "पछि", "पछाडि", "नजिक", "वरिपरि",
                "बीच", "बिच", "भर", "भरि", "तिर", "तर्फ", "पट्टि", "सम्म", "मध्ये", "लगायत", "विरुद्ध", "कहाँ",
                "अन्तर्गत",
            ) +
            post(
                After.GENITIVE,
                "सँग", "सित", "देखि", "प्रति", "सहित", "बाहेक", "अनुसार", "बमोजिम", "मार्फत", "द्वारा", "बारे",
                "उपर", "भन्दा", "बिना", "विना",
            ) +
            post(
                After.NOTHING,
                "सँगै", "सम्मै", "तिरै", "भित्रै", "भरै", "जस्तो", "जस्ता", "जस्ती", "जस्तै", "झैँ", "निम्ति",
                "सम्बन्धी", "सरह", "समेत", "मुताबिक", "बापत", "वापत", "जति", "पिच्छे",
            ) +
            Suffix("झैं", Slot.POSTPOSITION, spelling = Spelling.VARIANT) +
            Suffix("नै", Slot.CASE, spelling = Spelling.JOINED, tag = MorphTag.EMPHATIC) +
            Suffix("हरू", Slot.PLURAL) +
            Suffix("हरु", Slot.PLURAL, spelling = Spelling.ALTERNATIVE) +
            listOf("जी", "ज्यू", "वटा", "वटी", "वटै", "ओटा", "जना", "जनै", "पटक", "चोटि", "थरी", "गुना", "गुणा")
                .map { Suffix(it, Slot.CLASSIFIER) }

    /** Suffixes by last letter, longest first: a word is compared with a handful of them. */
    private val BY_LAST: Map<Char, Array<Suffix>> = SUFFIXES.groupBy { it.text.last() }
        .mapValues { (_, list) -> list.sortedByDescending { it.text.length }.toTypedArray() }

    private val NUMERAL_CLASSIFIERS =
        setOf("वटा", "वटी", "वटै", "ओटा", "जना", "जनै", "पटक", "चोटि", "थरी", "गुना", "गुणा")

    /** Case-like syllables that also end ordinary nouns (`भूमिका`, `प्रतिमा`, `गाउँले`). */
    private val HOST_PROBES = listOf("हरू", "को", "मा", "ले", "लाई")

    /** Direct forms of pronouns; their case forms use another stem (`यसको`, `उसले`, `कसलाई`). */
    private val DIRECT_PRONOUNS = setOf("यो", "त्यो", "ऊ", "जो", "को", "म", "तँ", "मैले", "तैँले")

    /** Particles, conjunctions, copulas and case markers: nothing can be joined to them. */
    private val NOT_A_BASE: Set<String> = setOf(
        "पनि", "अनि", "तर", "किन", "भने", "यदि", "कि", "वा", "र", "त", "न", "ल", "नि", "नै", "रे", "है", "क्यारे",
        "तथा", "एवं", "अथवा", "किनभने", "तापनि", "यद्यपि", "मात्र", "मात्रै", "लागि", "निम्ति", "चाहिँ", "भनेर",
        "को", "का", "की", "कै", "मा", "मै", "ले", "लाई", "बाट", "सँग", "सँगै", "हरू", "हरु", "द्वारा", "भन्दा",
        "मेरो", "मेरा", "मेरी", "मेरै", "तेरो", "तेरा", "तेरी", "हाम्रो", "हाम्रा", "हाम्री", "तिम्रो", "तिम्रा",
        "तिम्री", "मलाई", "तँलाई", "छ", "हो", "छन्", "हुन्", "छैन", "होइन", "थियो", "थिए", "माफ",
        "ज्यू", "जी",
    )

    /**
     * Case and plural markers and the postpositions that are never words of their own. Written
     * alone they are still these markers, separated from their noun, not forms of `लिनु` or `लाउनु`.
     */
    val BOUND_MARKERS: Map<String, MorphTag> = HashMap<String, MorphTag>().apply {
        for (m in listOf("को", "का", "की", "कै", "मा", "मै", "ले", "लाई", "बाट", "बाटै")) put(m, MorphTag.CASE)
        for (m in listOf("सँग", "सँगै", "सित", "द्वारा")) put(m, MorphTag.POSTPOSITION)
        for (m in listOf("हरू", "हरु")) put(m, MorphTag.PLURAL)
    }

    /**
     * The accepted alternatives among the markers ([Spelling.ALTERNATIVE]) and the standard
     * spelling of each. The plural marker with the short vowel is the first member.
     */
    val ALTERNATIVE_MARKERS: Map<String, String> = mapOf("हरु" to "हरू")

    /** `true` for words no suffix joins: particles, markers, copulas, possessives, direct pronouns. */
    fun isNeverABase(word: String): Boolean =
        word in NOT_A_BASE && word !in NUMERALS || word in DIRECT_PRONOUNS || word in BOUND_MARKERS

    /** `true` for the numerals and quantifiers the analyser reads as roots of [RootClass.NUMERAL]. */
    fun isNumeralRoot(word: String): Boolean = word in NUMERALS

    /** `true` for particles, conjunctions, copulas, markers and possessives: words nothing joins. */
    fun isParticleOrCopula(word: String): Boolean = word in NOT_A_BASE

    /**
     * Postpositions that need a noun before them (`सम्म`, `देखि`), unlike `बीच` or `माथि`, which are also
     * words of place and time with cases of their own.
     */
    fun isBoundPostposition(word: String): Boolean = SUFFIXES.any {
        it.text == word && it.slot == Slot.POSTPOSITION && (it.after != After.PLACE || word in BOUND_WITH_PLACE)
    }

    private val BOUND_WITH_PLACE = setOf("सम्म", "लगायत", "मध्ये", "भर", "भरि")

    /** `म` and `तँ` take these joined; `ले`, `को` and the plural have forms of their own. */
    private val PRONOUNS_OF_ONE_LETTER = setOf("म", "तँ")

    /** Oblique stems that are not always headwords. */
    private val OBLIQUE_PRONOUNS = setOf(
        "यस", "उस", "त्यस", "जस", "कस", "यिन", "उन", "तिन", "जुन", "कुन", "यिनी", "उनी", "तिनी", "यी", "ती",
        "के", "जे", "कसै",
        "हामी", "तिमी", "आफू", "उहाँ", "यहाँ", "तपाईँ", "तपाईं",
    )

    private val NUMERALS = setOf(
        "एक", "दुई", "तीन", "चार", "पाँच", "छ", "सात", "आठ", "नौ", "दस", "दश", "एघार", "बाह्र", "तेह्र", "चौध",
        "पन्ध्र", "सोह्र", "सत्र", "अठार", "उन्नाइस", "उन्नाईस", "बिस", "बीस", "तीस", "तिस", "चालीस", "चालिस", "पचास",
        "साठी", "सत्तरी", "असी", "नब्बे", "दर्जन", "सय", "हजार", "लाख", "करोड", "अर्ब", "पच्चीस", "पच्चिस",
        "कति", "यति",
        "त्यति", "उति", "जति", "केही", "धेरै", "थुप्रै", "अनेक", "प्रत्येक", "हरेक", "दोब्बर", "डेढ", "अढाई",
    )

    /**
     * Elements that join ranked words of three letters or more into adjectives and nouns, all of
     * them productive in the development corpus (`जिल्लास्थित`, `चुनौतीपूर्ण`, `विकासकर्ता`).
     */
    val FORMATIVE_LIST: List<String> = listOf(
        "स्थित", "युक्त", "पूर्ण", "वाद", "वादी", "कर्ता", "गत", "जन्य", "मूलक", "विहीन", "रहित", "पूर्व", "योग्य",
        "कालीन", "केन्द्रित", "मुखी", "बद्ध", "शील", "प्रेमी", "मय", "पूर्वक", "सम्मत", "व्यापी", "बहादुर",
        "प्रसाद", "कुमार", "कुमारी", "नारायण", "चन्द्र", "नाथ", "देवी", "पुर", "नगर", "गञ्ज", "गाउँ", "खोला",
    )

    private val FORMATIVES: Map<Char, List<String>> =
        FORMATIVE_LIST.sortedByDescending { it.length }.groupBy { it.last() }

    /** Prefixes that join ranked words (`उपमहानगर`, `गैरसैनिक`, `बहुजातीय`). */
    val PREFIXES = listOf("उप", "गैर", "बहु", "अन्तर", "सह", "नव", "पूर्व", "महा", "पुनः", "अर्ध", "अति")

    private const val MIN_PART_LETTERS = 3
    private const val MIN_UNRANKED_LETTERS = 3
    private const val VIRAMA = DevanagariScript.VIRAMA

    // ---------------------------------------------------------------------------------------------

    /** The reading of [word], or `null`. [word] itself may be a headword; its own entry is ignored. */
    fun read(word: String, lexicon: RootLexicon, overlay: UserLexiconOverlay?): MorphAnalysis? {
        val stripped = strip(word, null, null, null, lexicon, overlay)
        if (stripped != null && stripped.spelling <= Spelling.VARIANT) return stripped
        val own = derived(word, lexicon) ?: return stripped
        return analysis(own, emptyList(), Spelling.STANDARD)
    }

    private fun analysis(base: Base, suffixes: List<Suffix>, spelling: Spelling) = MorphAnalysis(
        root = base.root,
        rootClass = base.rootClass,
        morphs = base.morphs + suffixes.map { Morph(it.text, it.tag) },
        confidence = base.confidence,
        spelling = maxOf(spelling, base.spelling),
        verb = null,
        participle = base.participle,
    )

    /**
     * Takes one more suffix off the end of [word]. [inner] is the suffix taken off last (the one
     * that now stands right after [word]); [middle] and [outer] are those after it.
     */
    private fun strip(
        word: String,
        inner: Suffix?,
        middle: Suffix?,
        outer: Suffix?,
        lexicon: RootLexicon,
        overlay: UserLexiconOverlay?,
    ): MorphAnalysis? {
        if (word.isEmpty()) return null
        if (inner != null) {
            val base = base(word, inner, lexicon, overlay)
            if (base != null) {
                val chain = listOfNotNull(inner, middle, outer)
                return analysis(base, chain, chain.maxOf { it.spelling })
            }
            if (outer != null) return null
        }
        val candidates = BY_LAST[word[word.length - 1]] ?: return null
        for (s in candidates) {
            if (word.length <= s.text.length || !word.endsWith(s.text)) continue
            if (inner != null && !fits(s, inner)) continue
            val rest = word.substring(0, word.length - s.text.length)
            if (rest[rest.length - 1] == VIRAMA && s.slot != Slot.CASE && s.slot != Slot.PLURAL) continue
            val found = strip(rest, s, inner, middle, lexicon, overlay)
            if (found != null) return found
        }
        return null
    }

    /** Whether [left] may stand directly before [right]. */
    private fun fits(left: Suffix, right: Suffix): Boolean {
        if (right.tag == MorphTag.EMPHATIC) return left.slot != Slot.CASE || left.text.last() != 'ै'
        if (left.slot >= right.slot) return false
        if (left.slot != Slot.POSTPOSITION) return true
        return when (left.after) {
            After.NOTHING -> false
            After.GENITIVE -> right.text in GENITIVE
            After.PLACE -> right.text in PLACE
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Bases
    // ---------------------------------------------------------------------------------------------

    private fun base(
        word: String,
        next: Suffix,
        lexicon: RootLexicon,
        overlay: UserLexiconOverlay?,
    ): Base? {
        if (word in NOT_A_BASE && word !in NUMERALS) return null
        number(word, next)?.let { return it }
        if (word in PRONOUNS_OF_ONE_LETTER) {
            val slot = next.slot
            if (slot == Slot.PLURAL || slot == Slot.CLASSIFIER) return null
            if (next.text == "ले" || next.text in GENITIVE) return null
            return Base(word, RootClass.PRONOUN, emptyList(), 0.95)
        }
        // The reference has both ऊसँग and उससँग; every other marker needs the oblique उस.
        if (word == "ऊ" && next.text == "सँग") return Base(word, RootClass.PRONOUN, emptyList(), 0.95)
        if (word in DIRECT_PRONOUNS) return null
        // तीमध्ये, यीबाहेक, but तिनले and यिनको.
        if ((word == "ती" || word == "यी") && next.slot != Slot.POSTPOSITION) return null
        // उनको, never उनीको; the reference has उनले, and उनीले is in use; उनीसँग and उनीबाट are regular.
        if (word == "उनी" || word == "यिनी" || word == "तिनी") {
            val spelling = when (next.text) {
                in GENITIVE -> Spelling.MISSPELT
                "ले", "लाई" -> Spelling.VARIANT
                else -> Spelling.STANDARD
            }
            if (next.slot == Slot.CLASSIFIER) return null
            return Base(word, RootClass.PRONOUN, emptyList(), 0.95, spelling)
        }
        if (word in OBLIQUE_PRONOUNS) {
            // The genitive is हाम्रो, तिम्रो, आफ्नो: known as a mistake, so that it is not "corrected" into
            // some other word that is one letter away.
            val ownGenitive = word == "हामी" || word == "तिमी" || word == "आफू"
            if (ownGenitive && next.text in GENITIVE) {
                return Base(word, RootClass.PRONOUN, emptyList(), 0.95, Spelling.MISSPELT)
            }
            val singular = word == "के" || word == "जे" || word == "कसै"
            if (next.slot == Slot.CLASSIFIER || singular && next.slot == Slot.PLURAL) return null
            return Base(word, RootClass.PRONOUN, emptyList(), 0.95)
        }
        if (next.text in NUMERAL_CLASSIFIERS) return null
        val letters = baseLetters(word)
        if (letters < 2) return null
        if (overlay?.isPersonalWord(word) == true) return Base(word, RootClass.NOMINAL, emptyList(), 0.9)
        // The participle reading goes first: गरेका, जाने and गर्नु are listed words as well.
        val verb = VerbMorphology.read(word, lexicon)
        if (verb != null && verb.host != Host.NONE) {
            verbBase(verb, next)?.let { return it }
            val h = verb.host
            if (h == Host.PERFECT_O || h == Host.PERFECT_A || h == Host.PERFECT_I) return null
        }
        val entry = lexicon.entry(word)
        if (entry != null) {
            val own = listed(word, entry, verb, letters, lexicon)
            // A rare entry that is refused as a root may still be the agreeing form of a common word
            // (आगा of आगो): it hosts endings as that form, as it would if it were not listed.
            if (own != null || !entry.isExtendedVocabulary || word.length < 3) return own
            return agreement(word, lexicon)
        }
        // सानैदेखि is regular, but कलैमा is a slip for कलामा: otherwise the emphatic goes last.
        return derived(word, lexicon)?.takeIf { it.morphs.last().tag != MorphTag.EMPHATIC || next.text == "देखि" }
    }

    private fun number(word: String, next: Suffix): Base? {
        val first = word[0]
        if (first in '0'..'9' || DevanagariScript.isNepaliDigit(first)) {
            var digits = 0
            for (c in word) {
                if (c in '0'..'9' || DevanagariScript.isNepaliDigit(c)) digits++
                else if (c != '.' && c != ',' && c != ':' && c != '/' && c != '-') return null
            }
            if (digits == 0 || next.slot == Slot.PLURAL) return null
            return Base(word, RootClass.NUMERAL, emptyList(), 0.9)
        }
        if (next.text in NUMERAL_CLASSIFIERS && word in NUMERALS) {
            return Base(word, RootClass.NUMERAL, emptyList(), 0.95)
        }
        return null
    }

    private fun listed(
        word: String,
        entry: NepaliCoreLexicon.Entry,
        verb: VerbMorphology.Reading?,
        letters: Int,
        lexicon: RootLexicon,
    ): Base? {
        // A plural is never a root, also when the list has its case forms (अनुभवहरू, अनुभवहरूको).
        if (letters > 2 && (word.endsWith("हरू") || word.endsWith("हरु"))) return null
        val ranked = !entry.isExtendedVocabulary
        // The extended list has thousands of rare two-letter headwords; a slip of the finger on a
        // common word lands on them too often.
        val weak = !ranked && letters < MIN_UNRANKED_LETTERS && !isHost(word, lexicon)
        if (weak && !lexicon.weakRoots) return null
        if (word[word.length - 1] == VIRAMA) {
            // परिषद्, विद्वान् and जगत् take a case; बार् and विकास् are words with a halanta too many.
            if (!canEndInHalanta(word) || verb != null) return null
        }
        val suspicious = looksInflected(word, lexicon) || verb != null && verb.ranked && isVerbOnly(verb)
        if (suspicious && !isHost(word, lexicon)) return null
        val cls = when {
            word in NUMERALS -> RootClass.NUMERAL
            word.endsWith('ो') -> RootClass.NOMINAL_O
            else -> RootClass.NOMINAL
        }
        return Base(word, cls, emptyList(), if (ranked) 0.9 else if (weak) 0.3 else 0.6)
    }

    /** The consonants Sanskrit nouns end in without a vowel. */
    private const val FINAL_CONSONANTS = "तदनमक"

    fun canEndInHalanta(noun: String): Boolean = noun.length >= 3 && noun[noun.length - 2] in FINAL_CONSONANTS

    /** Verb forms that are nouns only by exception, unlike `पाला` (`पाल्नु`) and `चाल` (`चाल्नु`). */
    private fun isVerbOnly(verb: VerbMorphology.Reading): Boolean =
        verb.features.finiteness != Finiteness.WEAK && verb.features.tense != VerbTense.PROBABLE

    /** `true` when the lexicon itself lists [word] with a joined suffix, so it is a noun. */
    private fun isHost(word: String, lexicon: RootLexicon): Boolean {
        for (probe in HOST_PROBES) if ((word + probe) in lexicon) return true
        return false
    }

    /** `true` when the listed [word] is itself a case or plural form: `घरमा`, `मानिसहरू`. */
    private fun looksInflected(word: String, lexicon: RootLexicon): Boolean {
        val candidates = BY_LAST[word[word.length - 1]] ?: return false
        for (s in candidates) {
            if (s.slot == Slot.CLASSIFIER || word.length <= s.text.length + 1 || !word.endsWith(s.text)) continue
            val rest = word.substring(0, word.length - s.text.length)
            if (baseLetters(rest) < 2) {
                if (rest in PRONOUNS_OF_ONE_LETTER || rest in OBLIQUE_PRONOUNS) return true
                continue
            }
            if (rest in OBLIQUE_PRONOUNS) return true
            val entry = lexicon.entry(rest) ?: continue
            if (!entry.isExtendedVocabulary || s.slot == Slot.PLURAL) return true
        }
        return false
    }

    private fun verbBase(v: VerbMorphology.Reading, next: Suffix): Base? {
        if (!hosts(v.host, next)) return null
        return Base(v.verbInfinitive, v.rootClass, v.morphs, if (v.ranked) 0.9 else 0.6, v.spelling, v.features)
    }

    private val WHEN_SUFFIXES = setOf("को", "का", "सम्म", "देखि", "भन्दा", "मा")
    private val AFTER_SUFFIXES = setOf(
        "पछि", "सम्म", "देखि", "मा", "झैँ", "झैं", "जस्तो", "जस्तै", "जति", "बापत", "वापत", "सँगै", "बमोजिम", "अनुसार",
        "भर", "भरि",
    )
    private val PURPOSE_SUFFIXES = setOf("को", "का", "लाई", "बाट", "मा")
    private val PERFECT_O_SUFFIXES = setOf(
        "ले", "मा", "मै", "लाई", "भन्दा", "जस्तो", "जस्तै", "झैँ", "अनुसार", "प्रति", "बारे", "हरू", "देखि", "सम्म",
    )
    private val PERFECT_I_SUFFIXES = setOf("ले", "लाई", "को", "का", "सँग", "मा")

    private fun hosts(host: Host, next: Suffix): Boolean = when (host) {
        Host.NONE -> false
        Host.PERFECT_O -> next.text in PERFECT_O_SUFFIXES && next.slot != Slot.PLURAL
        Host.PERFECT_A, Host.AGENT -> next.slot != Slot.CLASSIFIER
        Host.PERFECT_I -> next.text in PERFECT_I_SUFFIXES
        Host.INFINITIVE -> next.slot == Slot.CASE || next.slot == Slot.POSTPOSITION
        Host.PURPOSE -> next.text in PURPOSE_SUFFIXES
        Host.WHEN -> next.text in WHEN_SUFFIXES
        Host.AFTER -> next.text in AFTER_SUFFIXES
    }

    // ---------------------------------------------------------------------------------------------
    // Agreement, emphasis and derivation
    // ---------------------------------------------------------------------------------------------

    private fun derived(word: String, lexicon: RootLexicon): Base? {
        if (word.length < 3) return null
        return agreement(word, lexicon) ?: ordinal(word, lexicon) ?: compound(word, lexicon)
            ?: sandhi(word, lexicon) ?: abstract(word, lexicon) ?: verbalNoun(word, lexicon)
    }

    /** `पढाइ` from `पढ्नु`, `बनाइ` from `बनाउनु`: the act of doing. */
    private fun verbalNoun(word: String, lexicon: RootLexicon): Base? {
        if (!word.endsWith("ाइ") || baseLetters(word) < 3) return null
        val stem = word.substring(0, word.length - 2)
        for ((infinitive, cls) in listOf(
            stem + "्नु" to RootClass.VERB_CONSONANT,
            stem + "ाउनु" to RootClass.VERB_U,
        )) {
            if (ranked(infinitive, lexicon)) {
                return Base(infinitive, cls, listOf(Morph("ाइ", MorphTag.DERIVATION_SUFFIX)), 0.6)
            }
        }
        return null
    }

    /**
     * Sanskrit formatives whose first vowel merges with the root: `पुस्तक` + `आलय` = `पुस्तकालय`,
     * `विद्या` + `आलय` = `विद्यालय`, `भावना` + `आत्मक` = `भावनात्मक`, `आधुनिक` + `ईकरण` = `आधुनिकीकरण`.
     */
    private fun sandhi(word: String, lexicon: RootLexicon): Base? {
        for (f in SANDHI_FORMATIVES) {
            if (word.length <= f.length + 2 || !word.endsWith(f)) continue
            val stem = word.substring(0, word.length - f.length)
            if (!DevanagariScript.isConsonant(stem[stem.length - 1])) return null
            for (root in listOf(stem, stem + "ा")) {
                if (!isCompoundPart(root, lexicon)) continue
                return Base(root, RootClass.NOMINAL, listOf(Morph(f, MorphTag.DERIVATION_SUFFIX)), 0.5)
            }
        }
        return null
    }

    val SANDHI_FORMATIVES = listOf("ालय", "ात्मक", "ीकरण")

    private fun ranked(word: String, lexicon: RootLexicon): Boolean {
        val entry = lexicon.entry(word) ?: return false
        return !entry.isExtendedVocabulary
    }

    /** `राम्रा`, `राम्री`, `राम्रै` from `राम्रो`; `घरै` from `घर`. */
    private fun agreement(word: String, lexicon: RootLexicon): Base? {
        val last = word[word.length - 1]
        if (last != 'ै' && last != 'ा' && last != 'ी') return null
        val stem = word.substring(0, word.length - 1)
        if (baseLetters(stem) < 2 || !DevanagariScript.isConsonant(stem[stem.length - 1])) return null
        val base = stem + "ो"
        val entry = lexicon.entry(base)
        if (entry != null && (!entry.isExtendedVocabulary || baseLetters(stem) >= MIN_UNRANKED_LETTERS) &&
            !looksInflected(base, lexicon) && VerbMorphology.read(base, lexicon) == null
        ) {
            // A noun in ो has an oblique stem in ा; only an adjective also agrees in ी, and the
            // lexicon must show that by listing the ा form.
            val listedA = last != 'ा' && (stem + "ा") in lexicon
            val fits = when (last) {
                'ा' -> true
                'ी' -> listedA && !entry.isExtendedVocabulary
                else -> listedA
            }
            if (fits) {
                val tag = if (last == 'ै') MorphTag.EMPHATIC else MorphTag.AGREEMENT
                val confidence = if (entry.isExtendedVocabulary) 0.5 else 0.85
                return Base(base, RootClass.NOMINAL_O, listOf(Morph(last.toString(), tag)), confidence)
            }
        }
        if (last == 'ै' && ranked(stem, lexicon) && !looksInflected(stem, lexicon)) {
            return Base(stem, RootClass.NOMINAL, listOf(Morph("ै", MorphTag.EMPHATIC)), 0.7)
        }
        return null
    }

    /** `पाँचौँ`, `सयौँ`, `दर्जनौँ`, `२५औँ`. */
    private fun ordinal(word: String, lexicon: RootLexicon): Base? {
        val spelling = when {
            word.endsWith("ौँ") || word.endsWith("औँ") -> Spelling.STANDARD
            word.endsWith("ौं") || word.endsWith("औं") -> Spelling.VARIANT
            else -> return null
        }
        val stem = word.substring(0, word.length - 2)
        val digits = stem.isNotEmpty() && stem.all { it in '0'..'9' || DevanagariScript.isNepaliDigit(it) }
        if (word[word.length - 2] == 'औ' != digits) return null
        if (!digits && (stem !in NUMERALS || stem !in lexicon)) return null
        val morph = Morph(word.substring(word.length - 2), MorphTag.ORDINAL)
        return Base(stem, RootClass.NUMERAL, listOf(morph), 0.9, spelling)
    }

    private fun compound(word: String, lexicon: RootLexicon): Base? {
        val formatives = FORMATIVES[word[word.length - 1]]
        if (formatives != null) {
            for (f in formatives) {
                if (word.length <= f.length + 2 || !word.endsWith(f)) continue
                val root = word.substring(0, word.length - f.length)
                if (!isCompoundPart(root, lexicon)) continue
                return Base(root, RootClass.NOMINAL, listOf(Morph(f, MorphTag.DERIVATION_SUFFIX)), 0.6)
            }
        }
        for (p in PREFIXES) {
            if (word.length <= p.length + 3 || !word.startsWith(p)) continue
            val root = word.substring(p.length)
            if (!DevanagariScript.isConsonant(root[0]) && !DevanagariScript.isIndependentVowel(root[0])) continue
            if (!isCompoundPart(root, lexicon)) continue
            return Base(root, RootClass.NOMINAL, listOf(Morph(p, MorphTag.DERIVATION_PREFIX)), 0.6)
        }
        return null
    }

    private fun isCompoundPart(root: String, lexicon: RootLexicon): Boolean =
        baseLetters(root) >= MIN_PART_LETTERS && root[root.length - 1] != VIRAMA && ranked(root, lexicon) &&
            !looksInflected(root, lexicon) && VerbMorphology.read(root, lexicon)?.ending == null

    /** `एकलोपन`, `उपयोगिता`: `ी` shortens before `ता`, and nothing abstract takes `ता` twice. */
    private fun abstract(word: String, lexicon: RootLexicon): Base? {
        val suffix = if (word.endsWith("पन")) "पन" else if (word.endsWith("ता")) "ता" else return null
        var root = word.substring(0, word.length - 2)
        if (baseLetters(root) < MIN_PART_LETTERS) return null
        val last = root[root.length - 1]
        if (suffix == "ता") {
            if (last == 'ि' && ranked(root.dropLast(1) + "ी", lexicon)) root = root.dropLast(1) + "ी"
            else if (!DevanagariScript.isConsonant(last) || root.endsWith("र्य") || root.endsWith("त्व")) return null
        }
        if (!ranked(root, lexicon) || looksInflected(root, lexicon)) return null
        if (VerbMorphology.read(root, lexicon) != null) return null
        return Base(root, RootClass.NOMINAL, listOf(Morph(suffix, MorphTag.DERIVATION_SUFFIX)), 0.5)
    }

    fun baseLetters(text: String): Int {
        var n = 0
        for (c in text) if (DevanagariScript.isConsonant(c) || DevanagariScript.isIndependentVowel(c)) n++
        return n
    }
}

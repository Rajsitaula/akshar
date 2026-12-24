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
import org.akshar.linguistics.NepaliVerbForms.Person
import org.akshar.linguistics.morph.VerbParadigm.Host
import org.akshar.linguistics.morph.VerbParadigm.Match
import org.akshar.linguistics.morph.VerbParadigm.StemClass

/**
 * Rules whose forms are right for some lemmas and wrong for others, where the word class does not
 * tell which. [NepaliFormGenerator] can hold these back until real text shows the lemma using them.
 */
enum class UnsureRule(val question: String) {
    PASSIVE("Does this verb have a passive? Transitivity is not known; intransitives have only an impersonal one."),
    AUXILIARY_GIVE("Does this verb take the auxiliary दिनु (गरिदियो)?"),
    AUXILIARY_HASTE("Does this verb take the auxiliary हाल्नु (गरिहाल्यो)?"),
    NEGATED_PAST("Is a finite past negated with न (नगर्‍यो) outside a clause with भने? The reference has गरेन."),
    PLURAL("Does this noun have a plural? Mass nouns, abstract nouns and unique things often have none."),
    OBLIQUE_SINGULAR("Do case markers join the oblique of this noun in ो (केटालाई)?"),
    DIRECT_SINGULAR("Do case markers join the direct form of this noun in ो (बाटोमा)?"),
    FEMININE_ADJECTIVE("Does this adjective in ो have a feminine in ी?"),
}

/**
 * One cell of a paradigm: everything about a form except its stem. The surface is
 * `prefix + stem + tail`, so a table of cells is built once and used for every lemma.
 */
class FormCell internal constructor(
    val prefix: String,
    val tail: String,
    val morphs: List<Morph>,
    /** The paradigm cell or suffix chain without its letters: `VERB.PAST.FIRST_PLURAL`, `NOUN.PLURAL+CASE`. */
    val category: String,
    /** 0 for everyday forms; higher is rarer (see `docs/linguistics/MORPHOLOGY.md`). */
    val rarity: Int,
    val spelling: Spelling,
    internal val condition: Condition,
    /** The auxiliary of a compound verb form, which does not join itself (`सकिसक्यो`). */
    internal val vector: String?,
    /** Set when the grammar alone does not say whether the lemma has this form. */
    val unsure: UnsureRule? = null,
) {
    internal enum class Condition { NONE, AFTER_RA, NOT_AFTER_RA, LONG_STEM }

    /** `VERB.PRESENT.THIRD:्छ`, `NOUN.PLURAL+CASE:हरू+को`. */
    val label: String = category + ":" + morphs.joinToString("+") { it.surface }

    internal val isPlural: Boolean = morphs.any { it.tag == MorphTag.PLURAL }

    internal fun fits(stem: String): Boolean = when (condition) {
        Condition.NONE -> true
        Condition.AFTER_RA -> stem.endsWith(DevanagariScript.LETTER_RA)
        // आइन्छ is said of people in general only, like गइन्छ and भइन्छ, which are not made either.
        Condition.LONG_STEM -> stem.length >= 2
        Condition.NOT_AFTER_RA -> !stem.endsWith(DevanagariScript.LETTER_RA)
    }
}

/** The cells of every stem class, made from [VerbParadigm] and the suffix lists below. */
internal object FormCells {

    private class Builder {
        val cells = ArrayList<FormCell>()

        fun add(
            tail: String,
            morphs: List<Morph>,
            category: String,
            rarity: Int,
            prefix: String = "",
            spelling: Spelling = Spelling.STANDARD,
            condition: FormCell.Condition = FormCell.Condition.NONE,
            vector: String? = null,
            unsure: UnsureRule? = null,
        ) {
            cells += FormCell(prefix, tail, morphs, category, rarity, spelling, condition, vector, unsure)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Verbs
    // ---------------------------------------------------------------------------------------------

    private val NEGATIVE = Morph("न", MorphTag.NEGATIVE)

    // Lazy because these tables use the lists declared further down.
    private val byClass: Map<StemClass, List<FormCell>> by lazy {
        StemClass.entries.filter { it != StemClass.IRREGULAR }.associateWith { cls ->
            val participle = when (cls) {
                StemClass.CONSONANT, StemClass.CLUSTER -> "ि"
                StemClass.U_STEM -> "इ"
                else -> ""
            }
            verb(VerbParadigm.matchesOf(cls), cls, cls.infinitiveTail, participle, cls != StemClass.I_STEM)
        }
    }

    private val byIrregular: Map<String, List<FormCell>> by lazy {
        VerbParadigm.IRREGULARS.associate { v ->
            // गइन्छ and भइन्छ are said only of people in general; they are left to the lexicon.
            val passive = v.participle.length > 2
            val matches = VerbParadigm.matchesOf(v)
            v.infinitive to verb(matches, StemClass.IRREGULAR, v.infinitive, v.participle, passive)
        }
    }

    fun ofClass(cls: StemClass): List<FormCell> = byClass.getValue(cls)

    fun ofIrregular(infinitive: String): List<FormCell>? = byIrregular[infinitive]

    private fun category(f: VerbFeatures): String = buildString {
        append(f.tense.name)
        if (f.person != Person.UNKNOWN) append('.').append(f.person.name)
        if (f.isNegative) append(".NEGATIVE")
        if (f.isFeminine) append(".FEMININE")
    }

    /**
     * The joints of `पर्‍यो`: after `र` the past in `यो` takes the eyelash, after any other
     * consonant it never does. In a cluster stem the `र` is subjoined and stays (`उत्र्यो`).
     */
    private fun condition(m: Match): FormCell.Condition = when {
        m.cls != StemClass.CONSONANT || m.tail.length < 3 || m.tail[0] != DevanagariScript.VIRAMA ->
            FormCell.Condition.NONE
        m.tail[1] == DevanagariScript.ZWJ -> FormCell.Condition.AFTER_RA
        m.tail[1] == 'य' -> FormCell.Condition.NOT_AFTER_RA
        else -> FormCell.Condition.NONE
    }

    private fun verb(
        matches: List<Match>,
        cls: StemClass,
        infinitive: String,
        participle: String,
        passive: Boolean,
    ): List<FormCell> {
        val b = Builder()
        for (m in matches) {
            val e = m.ending
            val own = listOf(Morph(m.tail, MorphTag.VERB_ENDING))
            val cat = "VERB." + category(e.features)
            b.add(m.tail, own, cat, e.rarity, spelling = e.spelling, condition = condition(m))
            if (e.takesNegativePrefix) {
                val rarity = maxOf(1, e.rarity)
                val name = "VERB." + category(e.features) + ".NEGATIVE_PREFIX"
                // नगरे is a conditional as well, and that is how it is used.
                val past = e.features.tense == VerbTense.SIMPLE_PAST && e.host != Host.AFTER
                val unsure = if (past) UnsureRule.NEGATED_PAST else null
                b.add(m.tail, listOf(NEGATIVE) + own, name, rarity, "न", e.spelling, condition(m), unsure = unsure)
            }
            if (e.spelling == Spelling.STANDARD) participleAsNoun(b, m)
        }
        bareImperative(b, cls)
        honorific(b, infinitive)
        obligation(b, infinitive)
        if (participle.isNotEmpty() || cls == StemClass.I_STEM) compound(b, participle)
        if (passive && participle.isNotEmpty()) passive(b, participle)
        return b.cells
    }

    /** `बस्` (तँ) and `बस` (तिमी); a stem that keeps its vowel has one form for both (`फर्क`). */
    private fun bareImperative(b: Builder, cls: StemClass) {
        val tails = when (cls) {
            StemClass.CONSONANT -> listOf("", "्")
            StemClass.CLUSTER -> listOf("")
            else -> return
        }
        for (tail in tails) {
            val morph = Morph(tail, MorphTag.VERB_ENDING)
            b.add(tail, listOf(morph), "VERB.IMPERATIVE.SECOND", 1)
            b.add(tail, listOf(NEGATIVE, morph), "VERB.IMPERATIVE.SECOND.NEGATIVE_PREFIX", 1, "न")
        }
    }

    private fun honorific(b: Builder, infinitive: String) {
        val nu = Morph(infinitive, MorphTag.HONORIFIC)
        for ((aux, rarity) in HONORIFIC_FORMS) {
            val morphs = listOf(nu, Morph(aux, MorphTag.VERB_ENDING))
            b.add(infinitive + aux, morphs, "VERB.HONORIFIC", rarity)
            if (aux in NEGATABLE_HONORIFICS) {
                b.add(infinitive + aux, listOf(NEGATIVE) + morphs, "VERB.HONORIFIC.NEGATIVE_PREFIX", 1, "न")
            }
        }
    }

    private fun obligation(b: Builder, infinitive: String) {
        val nu = Morph(infinitive, MorphTag.VERB_ENDING)
        for ((aux, rarity) in OBLIGATION_FORMS) {
            val morphs = listOf(nu, Morph("पर्", MorphTag.OBLIGATION), Morph(aux.substring(2), MorphTag.VERB_ENDING))
            b.add(infinitive + aux, morphs, "VERB.OBLIGATION", rarity)
        }
    }

    private val HONORIFIC_FORMS = listOf(
        "हुन्छ" to 0, "भयो" to 0, "भएको" to 0, "होस्" to 0, "हुने" to 1, "भएका" to 1, "हुँदै" to 1, "हुन्न" to 1,
        "हुँदैन" to 1, "हुन्थ्यो" to 1, "हुनेछ" to 1, "भएर" to 1, "भएन" to 1, "होला" to 1, "भए" to 1, "भई" to 2,
        "हुनेछैन" to 2, "हुन्नथ्यो" to 2, "भएछ" to 2, "भएनछ" to 2,
    )
    private val NEGATABLE_HONORIFICS = setOf("होस्", "भएको", "भएका", "हुने", "भए", "भई", "होला")
    private val OBLIGATION_FORMS = listOf(
        "पर्छ" to 0, "पर्ने" to 0, "पर्‍यो" to 1, "पर्दैन" to 1, "पर्थ्यो" to 1, "पर्दछ" to 1, "पर्नेछ" to 1,
        "परेको" to 1, "पर्दा" to 1, "परे" to 1,
    )

    /** `गरेकाहरूले`, `गर्नेलाई`, `गर्नुअघि`, `गरेपछि`: what joins a participle in everyday text. */
    private fun participleAsNoun(b: Builder, m: Match) {
        val suffixes = NOUN_USES[m.ending.host] ?: return
        val own = Morph(m.tail, MorphTag.VERB_ENDING)
        val cat = "VERB." + category(m.ending.features)
        for (s in suffixes) {
            val text = s.morphs.joinToString("") { it.surface }
            b.add(m.tail + text, listOf(own) + s.morphs, cat + "+" + s.name, maxOf(s.rarity, m.ending.rarity))
        }
    }

    private class Chain(val morphs: List<Morph>, val rarity: Int) {
        val text: String = morphs.joinToString("") { it.surface }
        val name: String = morphs.joinToString("+") { it.tag.name }
    }

    private val PLURAL = Morph("हरू", MorphTag.PLURAL)

    private fun cases(rarity: Int, vararg texts: String) =
        texts.map { Chain(listOf(Morph(it, MorphTag.CASE)), rarity) }

    private fun posts(rarity: Int, vararg texts: String) =
        texts.map { Chain(listOf(Morph(it, MorphTag.POSTPOSITION)), rarity) }

    private fun plural(chains: List<Chain>, rarity: (Chain) -> Int) =
        chains.map { Chain(listOf(PLURAL) + it.morphs, rarity(it)) }

    private val PEOPLE = cases(2, "ले", "लाई", "को", "का", "मा")
    private val NOUN_USES: Map<Host, List<Chain>> = mapOf(
        Host.AGENT to PEOPLE + Chain(listOf(PLURAL), 1) + plural(PEOPLE) { 2 },
        Host.PERFECT_A to cases(2, "ले", "लाई", "को", "मा") + Chain(listOf(PLURAL), 1) + plural(PEOPLE) { 2 },
        Host.PERFECT_O to cases(2, "ले", "मा") + posts(2, "भन्दा", "जस्तो"),
        Host.INFINITIVE to posts(1, "अघि") + cases(2, "को", "मा") + posts(2, "भन्दा", "सँगै"),
        Host.PURPOSE to cases(1, "का") + cases(2, "को", "लाई", "बाट"),
        Host.WHEN to posts(2, "सम्म") + cases(2, "को", "का"),
        Host.AFTER to posts(1, "पछि") + posts(2, "सम्म", "जस्तो", "झैँ", "जति") + cases(2, "मा"),
    )

    /**
     * `गरिरहेको`, `गरिसक्यो`, `गरिदियो`, `गरिहाल्यो`: the participle in `इ` with the auxiliaries of
     * duration, completion, benefit and haste, which any verb takes.
     */
    private fun compound(b: Builder, participle: String) {
        val open = listOf("रह" to StemClass.CLUSTER, "सक" to StemClass.CONSONANT, "हाल" to StemClass.CONSONANT)
        for ((base, cls) in open) {
            for (m in VerbParadigm.matchesOf(cls)) {
                if (condition(m) != FormCell.Condition.AFTER_RA) compoundCell(b, participle, base, base + m.tail, m)
            }
        }
        val give = VerbParadigm.IRREGULARS.first { it.infinitive == "दिनु" }
        for (m in VerbParadigm.matchesOf(give)) compoundCell(b, participle, "दि", m.tail, m)
    }

    private fun compoundCell(b: Builder, participle: String, vector: String, text: String, m: Match) {
        val e = m.ending
        if (e.spelling != Spelling.STANDARD || e.rarity > 1) return
        if (vector == "दि" && text.length <= 2) return // गरि देऊ, not गरिदे
        // The continuous perfect is an everyday form (गरिरहेको छ); the rest of the paradigm is not.
        val everyday = vector == "रह" && e.features.tense == VerbTense.PERFECT_PARTICIPLE
        val morphs = listOf(
            Morph(participle, MorphTag.VERB_ENDING), Morph(vector, MorphTag.VECTOR_VERB),
            Morph(if (vector == "दि") text else text.substring(vector.length), MorphTag.VERB_ENDING),
        )
        val cat = "VERB.COMPOUND_" + VECTOR_NAMES.getValue(vector) + "." + category(e.features)
        val unsure = when (vector) {
            "दि" -> UnsureRule.AUXILIARY_GIVE
            "हाल" -> UnsureRule.AUXILIARY_HASTE
            else -> null
        }
        b.add(participle + text, morphs, cat, if (everyday) 1 else 2, vector = vector, unsure = unsure)
    }

    private val VECTOR_NAMES =
        mapOf("रह" to "CONTINUOUS", "सक" to "COMPLETIVE", "हाल" to "SUDDEN", "दि" to "BENEFACTIVE")

    /**
     * `गरिन्छ`, `गरियो`, `गरिएको`. Whether a verb is transitive is not known, so only the forms that
     * an impersonal passive has as well (`बसिन्छ`): third person singular and the participles.
     */
    private fun passive(b: Builder, participle: String) {
        for (m in VerbParadigm.matchesOf(StemClass.I_STEM)) {
            val e = m.ending
            val f = e.features
            if (e.spelling != Spelling.STANDARD || e.rarity > 1 || f.isFeminine || f.isImperative) continue
            if (f.person != Person.THIRD && f.person != Person.UNKNOWN) continue
            if (m.tail in PLURAL_PASSIVES) continue
            val morphs = listOf(Morph(participle, MorphTag.PASSIVE), Morph(m.tail, MorphTag.VERB_ENDING))
            val long = if (participle.length == 1) FormCell.Condition.LONG_STEM else FormCell.Condition.NONE
            val rarity = if (e.rarity == 0) 1 else 2
            val name = "VERB.PASSIVE." + category(f)
            b.add(participle + m.tail, morphs, name, rarity, condition = long, unsure = UnsureRule.PASSIVE)
        }
    }

    private val PLURAL_PASSIVES = setOf(
        "न्छन्", "ँदछन्", "ँदैनन्", "न्नन्", "न्थे", "ँदैनथे", "नेछन्", "नेछैनन्", "एलान्", "लान्", "एनन्",
        "एछन्", "यून्",
    )

    // ---------------------------------------------------------------------------------------------
    // Nouns, pronouns, numerals
    // ---------------------------------------------------------------------------------------------

    private val SINGULAR: List<Chain> =
        cases(0, "को", "का", "मा", "ले", "लाई", "बाट") + posts(0, "सँग") + cases(1, "की", "कै", "मै") +
            posts(1, "देखि", "सम्म", "द्वारा", "तिर", "भन्दा", "प्रति", "माथि") + cases(2, "बाटै") +
            posts(
                2, "भित्र", "पछि", "सहित", "सँगै", "बाहिर", "मुनि", "अघि", "नजिक", "बीच", "भर", "भरि", "मध्ये",
                "लगायत", "विरुद्ध", "अन्तर्गत", "बाहेक", "अनुसार", "मार्फत", "बारे", "बिना", "सम्बन्धी", "समेत",
                "जस्तो", "जस्ता", "जस्तै", "झैँ",
            ) +
            listOf("सँग", "देखि", "सम्म", "प्रति", "माथि", "भित्र", "बीच", "पछि").flatMap { post ->
                listOf("को", "का").map {
                    Chain(listOf(Morph(post, MorphTag.POSTPOSITION), Morph(it, MorphTag.CASE)), 2)
                }
            }

    private fun nominal(
        word: String,
        chains: List<Chain>,
        before: List<Morph> = emptyList(),
        atLeast: Int = 0,
        unsure: UnsureRule? = null,
    ) =
        chains.map { c ->
            val lead = if (before.isEmpty()) "" else before.joinToString("") { it.surface }
            val name = "$word." + (before + c.morphs).joinToString("+") { it.tag.name }
            FormCell(
                "", lead + c.text, before + c.morphs, name, maxOf(c.rarity, atLeast), Spelling.STANDARD,
                FormCell.Condition.NONE, null, unsure,
            )
        }

    private val PLURALS: List<Chain> =
        listOf(Chain(listOf(PLURAL), 0)) + plural(SINGULAR) { if (it.rarity == 0) 0 else 2 }

    private val OBLIQUE = listOf(Morph("ा", MorphTag.OBLIQUE))

    val NOUN: List<FormCell> = 
        nominal("NOUN", PLURALS, unsure = UnsureRule.PLURAL) + nominal("NOUN", SINGULAR)
    val NAME: List<FormCell> = nominal("NAME", SINGULAR)

    /** The singular of a noun in `ो` on its direct form: `बाटोमा`, `धुलोलाई`. */
    val NOUN_DIRECT: List<FormCell> = 
        nominal("NOUN_DIRECT", SINGULAR, atLeast = 1, unsure = UnsureRule.DIRECT_SINGULAR)

    /** Nouns in `ो`: `केटाहरू`, `केटालाई`; the tail starts at the last vowel sign. */
    val NOUN_OBLIQUE: List<FormCell> =
        nominal("NOUN", PLURALS, OBLIQUE, 1, UnsureRule.PLURAL) +
            nominal("NOUN", SINGULAR, OBLIQUE, 1, UnsureRule.OBLIQUE_SINGULAR) +
            FormCell(
                "", "ा", listOf(Morph("ा", MorphTag.OBLIQUE)), "NOUN.OBLIQUE", 0, Spelling.STANDARD,
                FormCell.Condition.NONE, null, UnsureRule.OBLIQUE_SINGULAR,
            )

    /** A noun that ends in a halanta (`परिषद्`) takes cases and the plural, but postpositions apart. */
    val NOUN_AFTER_HALANTA: List<FormCell> = NOUN.filter { cell ->
        cell.morphs[0].tag != MorphTag.POSTPOSITION
    }

    val PRONOUN: List<FormCell> = nominal("PRONOUN", SINGULAR)
    val PRONOUN_PLURAL: List<FormCell> = nominal("PRONOUN", PLURALS)

    val NUMERAL: List<FormCell> = nominal("NUMERAL", SINGULAR.filter { it.rarity < 2 }, atLeast = 1) +
        listOf("वटा", "जना", "पटक").map {
            FormCell(
                "", it, listOf(Morph(it, MorphTag.CLASSIFIER)), "NUMERAL.CLASSIFIER", 0, Spelling.STANDARD,
                FormCell.Condition.NONE, null,
            )
        }

    // ---------------------------------------------------------------------------------------------
    // Closed classes and derivation
    // ---------------------------------------------------------------------------------------------

    fun single(surface: String, tag: MorphTag, category: String, rarity: Int, prefix: Boolean = false) =
        FormCell(
            if (prefix) surface else "", if (prefix) "" else surface, listOf(Morph(surface, tag)), category, rarity,
            Spelling.STANDARD, FormCell.Condition.NONE, null,
        )

    val ORDINAL = single("ौँ", MorphTag.ORDINAL, "NUMERAL.ORDINAL", 1)

    /** `मैले`, `मेरो`, `ऊसँग`: forms with a stem of their own. */
    val OWN_PRONOUN = single("", MorphTag.CASE, "PRONOUN.OWN_STEM", 0)

    /** `राम्रा`, `राम्री`, `राम्रै` after `राम्र`. */
    val ADJECTIVE_O: List<FormCell> = listOf(
        single("ा", MorphTag.AGREEMENT, "ADJECTIVE.PLURAL", 0),
        FormCell(
            "", "ी", listOf(Morph("ी", MorphTag.AGREEMENT)), "ADJECTIVE.FEMININE", 1, Spelling.STANDARD,
            FormCell.Condition.NONE, null, UnsureRule.FEMININE_ADJECTIVE,
        ),
        single("ै", MorphTag.EMPHATIC, "ADJECTIVE.EMPHATIC", 1),
    )

    val DERIVED: List<FormCell> =
        (NominalMorphology.FORMATIVE_LIST + listOf("ता", "पन")).map {
            single(it, MorphTag.DERIVATION_SUFFIX, "DERIVED.SUFFIX", 1)
        } + NominalMorphology.PREFIXES.map { single(it, MorphTag.DERIVATION_PREFIX, "DERIVED.PREFIX", 1, true) }

    /** `पुस्तकालय`, `भावनात्मक`: joined to a final consonant, whose vowel merges. */
    val DERIVED_BY_SANDHI: List<FormCell> = NominalMorphology.SANDHI_FORMATIVES.map {
        single(it, MorphTag.DERIVATION_SUFFIX, "DERIVED.SANDHI", 1)
    }

    /** The paradigm of `गराउनु` on the stem of `गर्नु`. */
    val CAUSATIVE: List<FormCell> = ofClass(StemClass.U_STEM)
        .filter { it.vector == null && it.spelling == Spelling.STANDARD }
        .map {
            val lead = if (it.prefix.isEmpty()) 0 else 1
            val sign = listOf(Morph("ा", MorphTag.CAUSATIVE))
            FormCell(
                it.prefix, "ा" + it.tail, it.morphs.take(lead) + sign + it.morphs.drop(lead),
                "VERB.CAUSATIVE." + it.category.removePrefix("VERB."), maxOf(1, it.rarity), it.spelling,
                it.condition, null, it.unsure,
            )
        }
}

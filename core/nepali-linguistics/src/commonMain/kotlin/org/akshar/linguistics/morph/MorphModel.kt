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

import org.akshar.linguistics.NepaliVerbForms

/** What kind of root an analysis leads to, and for verbs which joining rules the stem follows. */
enum class RootClass {
    /** Nouns, names and invariable adjectives: `घर`, `विद्यार्थी`, `सुन्दर`. */
    NOMINAL,

    /** Words in `ो` that agree in number and gender or have an oblique stem: `राम्रो`, `केटो`. */
    NOMINAL_O,

    PRONOUN,

    /** Case markers, the plural marker and bound postpositions standing alone: `को`, `मा`, `ले`. */
    MARKER,

    /** Numerals, quantifiers and digits. */
    NUMERAL,

    /** Consonant stems: `गर्नु`, `बस्नु`. */
    VERB_CONSONANT,

    /** Stems that keep the inherent vowel, after a cluster or in `ह`: `फर्कनु`, `सम्झनु`, `रहनु`. */
    VERB_CLUSTER,

    /** Stems in `ि`/`इ`: passives (`गरिनु`, `खाइनु`) and intransitives (`उम्लिनु`). */
    VERB_I,

    /** Stems in `उ` after a vowel, which drop it before a vowel: `आउनु`, `बनाउनु`, `पिउनु`. */
    VERB_U,

    /** The one-syllable verbs, each with its own paradigm: `जानु`, `हुनु`, `दिनु`, `खानु`, `रुनु`. */
    VERB_IRREGULAR,
}

/** One step of a suffix (or prefix) chain. */
enum class MorphTag {
    NEGATIVE, PASSIVE, CAUSATIVE, VECTOR_VERB, HONORIFIC, OBLIGATION, VERB_ENDING, AUXILIARY,
    CLASSIFIER, PLURAL, POSTPOSITION, CASE, EMPHATIC, AGREEMENT, OBLIQUE, ORDINAL,
    DERIVATION_PREFIX, DERIVATION_SUFFIX,
}

enum class VerbTense {
    PRESENT, HABITUAL_PAST, FUTURE, PROBABLE, SIMPLE_PAST, UNKNOWN_PAST, IMPERATIVE, OPTATIVE,
    INFINITIVE, PERFECT_PARTICIPLE, PROSPECTIVE_PARTICIPLE, IMPERFECTIVE_PARTICIPLE, CONVERB, COPULA,
}

/**
 * How a form relates to standard spelling. The order matters: a caller accepts everything up to a
 * level it chooses.
 */
enum class Spelling {
    /** The form the grammar reference teaches; the only level the generator emits. */
    STANDARD,

    /** A second spelling the reference itself gives: `छौं` beside `छौँ`, `गरुन्` beside `गरून्`. */
    VARIANT,

    /** Two words written as one that the grammar keeps apart: `गर्दैछ`, `गरेकोछ`, `घरनै`. */
    JOINED,

    /**
     * An accepted alternative: a spelling in common use that the standard does not teach, `हरु`
     * for `हरू`. Typed, it is a word and is never replaced unasked. No feature produces it, so
     * suggestions and completions give the standard form, and a correction that was asked for may
     * recommend the standard form ([NepaliMorphology.standardForm]).
     */
    ALTERNATIVE,

    /** A confirmed mistake whose correct form is certain: `र्यो` for `र्‍यो`, `उनीको` for `उनको`. */
    MISSPELT,
}

/** Grammatical facts of a verb form. */
class VerbFeatures(
    val tense: VerbTense,
    val person: NepaliVerbForms.Person,
    val finiteness: NepaliVerbForms.Finiteness,
    val isNegative: Boolean = false,
    val isImperative: Boolean = false,
    val isFeminine: Boolean = false,
)

class Morph(
    /** The letters this step adds on the surface; vowel signs and halanta belong to the suffix. */
    val surface: String,
    val tag: MorphTag,
)

class MorphAnalysis(
    /** The dictionary form behind the word: a noun, an `ो` adjective, or an infinitive in `नु`. */
    val root: String,
    val rootClass: RootClass,
    /** The chain from the root outwards. A negative or derivational prefix comes first. */
    val morphs: List<Morph>,
    /** Between 0 and 1: how far the root and the rules used can be trusted. Not a probability. */
    val confidence: Double,
    val spelling: Spelling,
    /** Set when the word itself is a verb form (not a noun form of a participle). */
    val verb: VerbFeatures?,
    /** For a noun form of a participle (`गरेकाहरूले`): the facts of the participle under the suffixes. */
    internal val participle: VerbFeatures? = null,
) {
    /** `true` when a compounding or derivational step is part of the word. */
    val isDerived: Boolean
        get() = morphs.any { it.tag == MorphTag.DERIVATION_PREFIX || it.tag == MorphTag.DERIVATION_SUFFIX }

    /**
     * The rule behind the form, in the notation of [FormCell.label]: `NOUN.PLURAL+CASE:हरू+को`. A form
     * that several cells share gets one of them. The analyser cannot tell a name from a noun, so
     * the forms of names have `NOUN` here.
     */
    val label: String
        get() = RuleLabels.category(this) + ":" + morphs.joinToString("+") { it.surface }

    /** The chain as text, for logs of tests and evaluation: `गर्नु +VERB_ENDING:्छु`. */
    override fun toString(): String =
        root + morphs.joinToString("") { " +${it.tag}:${it.surface}" } + " ($spelling)"
}

/** A form made by [NepaliMorphology.generate]. */
class GeneratedForm(
    val surface: String,
    val morphs: List<Morph>,
    /** 0 for everyday forms; higher is rarer (see `docs/linguistics/MORPHOLOGY.md`). */
    val rarity: Int,
)

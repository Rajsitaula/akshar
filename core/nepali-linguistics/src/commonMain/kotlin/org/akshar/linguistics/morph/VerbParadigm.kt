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
import org.akshar.linguistics.NepaliVerbForms.Finiteness
import org.akshar.linguistics.NepaliVerbForms.Person

/**
 * The Nepali verb paradigm as one table that is read in both directions: forwards by the generator
 * and backwards, through a trie over reversed endings, by the analyser. A form can therefore only
 * be recognised if it can also be generated (or is marked as a variant of one that can).
 *
 * Every ending is written once, with the kind of joint it needs. [StemClass] says what each joint
 * looks like on a stem, following `docs/skills/nepali-byakaran/references/kriya-vakya.md`:
 * `गर् + छ = गर्छ`, `फर्क + छ = फर्कन्छ`, `खा + छ = खान्छ`, `आउ + छ = आउँछ`, `गर् + एको = गरेको`,
 * `आउ + एको = आएको`, `रु + एको = रोएको`, `पर् + यो = पर्‍यो`.
 */
internal object VerbParadigm {

    /** What may be written after a verb form when it is used as a noun or before a postposition. */
    enum class Host { NONE, PERFECT_O, PERFECT_A, PERFECT_I, AGENT, INFINITIVE, PURPOSE, WHEN, AFTER }

    private enum class Joint { CH, D, N, L, NN, PAST, PAST_Y, OPT, OPT_O, IMP_U }

    class Ending(
        val features: VerbFeatures,
        val spelling: Spelling,
        val rarity: Int,
        val host: Host,
        /** `true` for the plain infinitive in `नु`, the first half of `गर्नुहुन्छ` and `गर्नुपर्छ`. */
        val isInfinitive: Boolean,
        /** `true` when a prefixed `न` negates this form (`नगरे`, `नगर्ने`, but not `नगर्छ`). */
        val takesNegativePrefix: Boolean,
    )

    private class Row(val text: String, val joint: Joint, val ending: Ending)

    /**
     * The open verb classes. [infinitiveTail] is what turns the truncated base into the infinitive:
     * `गर` + `्नु`, `फर्क` + `नु`, `बना` + `उनु`.
     */
    enum class StemClass(val infinitiveTail: String, val rootClass: RootClass) {
        CONSONANT("्नु", RootClass.VERB_CONSONANT),
        CLUSTER("नु", RootClass.VERB_CLUSTER),
        I_STEM("नु", RootClass.VERB_I),
        U_STEM("उनु", RootClass.VERB_U),
        IRREGULAR("", RootClass.VERB_IRREGULAR),
    }

    /**
     * One-syllable verbs. Their stems change (`जा`/`ग`, `हु`/`भ`/`हो`, `दि`/`दे`, `रु`/`रो`), and as
     * open classes they would match far too much, so each is spelled out as a closed paradigm.
     */
    class Irregular(
        val infinitive: String,
        val present: String,
        /** Before past endings; empty when the past belongs to another verb (`लानु`: `लग्यो`). */
        val past: String,
        /** Before `ऊँ`, `औँ`, `ऊन्`. */
        val optative: String,
        /** Before `ला`, `ओस्`, `ऊ`. */
        val probable: String,
        /** The `इ` participle used in compound verbs: `खाइ`, `गइ`, `भइ`. */
        val participle: String,
    )

    val IRREGULARS: List<Irregular> = listOf(
        Irregular("हुनु", "हु", "भ", "हो", "हो", "भइ"),
        Irregular("जानु", "जा", "ग", "जा", "जा", "गइ"),
        Irregular("दिनु", "दि", "दि", "दि", "दे", "दिइ"),
        Irregular("लिनु", "लि", "लि", "लि", "ले", "लिइ"),
        Irregular("खानु", "खा", "खा", "खा", "खा", "खाइ"),
        Irregular("लानु", "ला", "", "ला", "ला", ""),
        Irregular("रुनु", "रु", "रो", "रो", "रो", "रोइ"),
        Irregular("धुनु", "धु", "धो", "धो", "धो", "धोइ"),
        Irregular("छुनु", "छु", "छो", "छो", "छो", "छोइ"),
    )

    private const val VIRAMA = DevanagariScript.VIRAMA
    private const val ZWJ = DevanagariScript.ZWJ

    private val F = Finiteness.FINITE
    private val W = Finiteness.WEAK
    private val N = Finiteness.NON_FINITE
    private val P1S = Person.FIRST_SINGULAR
    private val P1P = Person.FIRST_PLURAL
    private val P2 = Person.SECOND
    private val P3 = Person.THIRD
    private val PX = Person.UNKNOWN

    private val rows = ArrayList<Row>()

    /** Feminine forms carry a trailing `*` in the tables below, variants a leading `~`. */
    private fun add(
        joint: Joint,
        tense: VerbTense,
        person: Person,
        vararg texts: String,
        finiteness: Finiteness = F,
        negative: Boolean = false,
        imperative: Boolean = false,
        rarity: Int = 1,
        host: Host = Host.NONE,
        negatable: Boolean = false,
    ) {
        for (raw in texts) {
            val feminine = raw.endsWith('*')
            val variant = raw.startsWith('~')
            val text = raw.removePrefix("~").removeSuffix("*")
            rows += Row(
                text,
                joint,
                Ending(
                    features = VerbFeatures(tense, person, finiteness, negative, imperative, feminine),
                    spelling = if (variant) Spelling.VARIANT else Spelling.STANDARD,
                    rarity = if (feminine) maxOf(rarity, 1) else rarity,
                    host = host,
                    isInfinitive = tense == VerbTense.INFINITIVE && text == "नु",
                    takesNegativePrefix = negatable,
                ),
            )
        }
    }

    private fun buildRows() {
        present()
        habitual()
        futureAndProbable()
        past()
        imperativeAndOptative()
        nonFinite()
    }

    private fun present() {
        val t = VerbTense.PRESENT
        add(Joint.CH, t, P3, "छ", "छन्", rarity = 0)
        add(Joint.CH, t, P3, "छे*", "छिन्*")
        add(Joint.CH, t, P1S, "छु", rarity = 0)
        add(Joint.CH, t, P1P, "छौँ", "~छौं", rarity = 0)
        add(Joint.CH, t, P2, "छौ", "छस्")
        add(Joint.CH, t, P2, "~छेस्*", "~छ्यौ*")
        add(Joint.D, t, P3, "दछ", "दछन्")
        add(Joint.D, t, P3, "दछे*", "दछिन्*", rarity = 2)
        add(Joint.D, t, P1S, "दछु", rarity = 2)
        add(Joint.D, t, P1P, "दछौँ", "~दछौं", rarity = 2)
        add(Joint.D, t, P2, "दछौ", "दछस्", rarity = 2)
        add(Joint.D, t, P3, "दैन", "दैनन्", negative = true, rarity = 0)
        add(Joint.D, t, P3, "दिन*", "दिनन्*", negative = true)
        add(Joint.D, t, P1S, "दिनँ", "~दिनं", negative = true)
        add(Joint.D, t, P1P, "दैनौँ", "~दैनौं", negative = true)
        add(Joint.D, t, P2, "दैनौ", "दैनस्", negative = true)
        add(Joint.D, t, P2, "दिनस्*", negative = true, rarity = 2)
        add(Joint.NN, t, P3, "न्न", "न्नन्", negative = true)
        add(Joint.NN, t, P1S, "न्नँ", "~न्नं", negative = true, rarity = 2)
        add(Joint.NN, t, P1P, "न्नौँ", "~न्नौं", negative = true, rarity = 2)
        add(Joint.NN, t, P2, "न्नौ", "न्नस्", negative = true, rarity = 2)
    }

    private fun habitual() {
        val t = VerbTense.HABITUAL_PAST
        add(Joint.CH, t, P3, "थ्यो", "थे", rarity = 0)
        add(Joint.CH, t, P3, "थी*", "थिन्*")
        add(Joint.CH, t, P1S, "थेँ", "~थें")
        add(Joint.CH, t, P1P, "थ्यौँ", "~थ्यौं")
        add(Joint.CH, t, P2, "थ्यौ", "थिस्")
        add(Joint.D, t, P3, "दथ्यो", "दथे", rarity = 2)
        add(Joint.D, t, P3, "दथी*", "दथिन्*", rarity = 2)
        add(Joint.D, t, P1S, "दथेँ", "~दथें", rarity = 2)
        add(Joint.D, t, P1P, "दथ्यौँ", "~दथ्यौं", rarity = 2)
        add(Joint.D, t, P2, "दथ्यौ", "दथिस्", rarity = 2)
        add(Joint.D, t, P3, "दैनथ्यो", "दैनथे", negative = true)
        add(Joint.D, t, P3, "दिनथी*", "दिनथिन्*", "~दैनथी*", "~दैनथिन्*", negative = true, rarity = 2)
        add(Joint.D, t, P1S, "दिनथेँ", "~दैनथेँ", "~दिनथें", "~दैनथें", negative = true, rarity = 2)
        add(Joint.D, t, P1P, "दैनथ्यौँ", "~दैनथ्यौं", negative = true, rarity = 2)
        add(Joint.D, t, P2, "दैनथ्यौ", "दैनथिस्", negative = true, rarity = 2)
        add(Joint.NN, t, P3, "न्नथ्यो", "न्नथे", negative = true, rarity = 2)
    }

    private fun futureAndProbable() {
        val t = VerbTense.FUTURE
        add(Joint.N, t, P3, "नेछ", "नेछन्", rarity = 0)
        add(Joint.N, t, P3, "नेछे*", "नेछिन्*")
        add(Joint.N, t, P1S, "नेछु")
        add(Joint.N, t, P1P, "नेछौँ", "~नेछौं")
        add(Joint.N, t, P2, "नेछौ", "नेछस्")
        add(Joint.N, t, P3, "नेछैन", "नेछैनन्", negative = true)
        add(Joint.N, t, P1S, "नेछैनँ", "~नेछैनं", negative = true, rarity = 2)
        add(Joint.N, t, P1P, "नेछैनौँ", "~नेछैनौं", negative = true, rarity = 2)
        add(Joint.N, t, P2, "नेछैनौ", "नेछैनस्", negative = true, rarity = 2)
        val p = VerbTense.PROBABLE
        add(Joint.L, p, P3, "ला", "लान्", negatable = true)
        add(Joint.L, p, P3, "ली*", "लिन्*", rarity = 2, negatable = true)
        add(Joint.L, p, P2, "लास्", rarity = 2, negatable = true)
        add(Joint.OPT, p, P1S, "उँला", "~उंला", "~ऊँला", negatable = true)
        add(Joint.OPT, p, P1P, "औँला", "~औंला", negatable = true)
        add(Joint.OPT, p, P2, "औला", negatable = true)
    }

    private fun past() {
        val t = VerbTense.SIMPLE_PAST
        add(Joint.PAST_Y, t, P3, "यो", rarity = 0, negatable = true)
        add(Joint.PAST_Y, t, P1P, "यौँ", "~यौं", negatable = true)
        add(Joint.PAST_Y, t, P2, "यौ", negatable = true)
        add(Joint.PAST, t, P3, "ए", finiteness = W, rarity = 0, host = Host.AFTER, negatable = true)
        add(Joint.PAST, t, P1S, "एँ", "~एं", negatable = true)
        add(Joint.PAST, t, P3, "इन्*", negatable = true)
        add(Joint.PAST, t, P2, "इस्", negatable = true)
        add(Joint.PAST, t, P3, "एन", "एनन्", negative = true, rarity = 0)
        add(Joint.PAST, t, P1P, "एनौँ", "~एनौं", negative = true)
        add(Joint.PAST, t, P2, "एनौ", negative = true)
        add(Joint.PAST, t, P1S, "इनँ", "~इनं", negative = true)
        add(Joint.PAST, t, P3, "इन*", finiteness = W, negative = true)
        add(Joint.PAST, t, P3, "इनन्*", negative = true)
        add(Joint.PAST, t, P2, "इनस्", negative = true, rarity = 2)
        val u = VerbTense.UNKNOWN_PAST
        add(Joint.PAST, u, P3, "एछ", "एछन्")
        add(Joint.PAST, u, P3, "इछ*", "~इछे*", "इछिन्*", rarity = 2)
        add(Joint.PAST, u, P1S, "एछु", rarity = 2)
        add(Joint.PAST, u, P1P, "एछौँ", "~एछौं", rarity = 2)
        add(Joint.PAST, u, P2, "एछौ", "एछस्", rarity = 2)
        add(Joint.PAST, u, P2, "~इछस्*", "~इछेस्*", "~इछ्यौ*", rarity = 2)
        add(Joint.PAST, u, P3, "एनछ", "एनछन्", negative = true, rarity = 2)
        // Not "इनछ": what is written that way is almost always a present that lost its halanta
        // (सुनिनछ for सुनिन्छ).
        add(Joint.PAST, u, P3, "इनछिन्*", negative = true, rarity = 2)
        add(Joint.PAST, u, P1S, "एनछु", negative = true, rarity = 2)
        add(Joint.PAST, u, P1P, "एनछौँ", "~एनछौं", negative = true, rarity = 2)
        add(Joint.PAST, u, P2, "एनछौ", "एनछस्", negative = true, rarity = 2)
    }

    private fun imperativeAndOptative() {
        val i = VerbTense.IMPERATIVE
        add(Joint.IMP_U, i, P2, "ऊ", imperative = true, negatable = true)
        add(Joint.N, i, Person.HONORIFIC, "नुस्", imperative = true, negatable = true)
        add(Joint.N, i, Person.HONORIFIC, "~नोस्", "~नुहोस", imperative = true, rarity = 2, negatable = true)
        val o = VerbTense.OPTATIVE
        add(Joint.OPT, o, P1S, "ऊँ", "~ऊं", "~उँ", negatable = true)
        add(Joint.OPT, o, P1P, "औँ", "~औं", negatable = true)
        add(Joint.OPT, o, P3, "ऊन्", "~उन्", negatable = true)
        add(Joint.OPT_O, o, P3, "ओस्", negatable = true)
        add(Joint.PAST, o, P2, "एस्", rarity = 2, negatable = true)
    }

    private fun nonFinite() {
        val inf = VerbTense.INFINITIVE
        add(Joint.N, inf, PX, "नु", finiteness = N, rarity = 0, host = Host.INFINITIVE, negatable = true)
        add(Joint.N, inf, PX, "न", finiteness = N, rarity = 0, host = Host.PURPOSE, negatable = true)
        add(Joint.N, inf, PX, "नै", finiteness = N, negatable = true)
        add(Joint.N, inf, PX, "~नू", finiteness = N, negatable = true)
        add(Joint.N, inf, PX, "नाले", "नाका", "नाको", "नासाथ", finiteness = N, rarity = 2, negatable = true)
        val ne = VerbTense.PROSPECTIVE_PARTICIPLE
        add(Joint.N, ne, PX, "ने", finiteness = N, rarity = 0, host = Host.AGENT, negatable = true)
        val d = VerbTense.IMPERFECTIVE_PARTICIPLE
        add(Joint.D, d, PX, "दै", finiteness = N, rarity = 0, negatable = true)
        add(Joint.D, d, PX, "दा", finiteness = N, rarity = 0, host = Host.WHEN, negatable = true)
        add(Joint.D, d, PX, "दो", "दी*", "दाखेरि", "दैमा", finiteness = N, rarity = 2, negatable = true)
        val e = VerbTense.PERFECT_PARTICIPLE
        add(Joint.PAST, e, PX, "एको", finiteness = N, rarity = 0, host = Host.PERFECT_O, negatable = true)
        add(Joint.PAST, e, PX, "एका", finiteness = N, rarity = 0, host = Host.PERFECT_A, negatable = true)
        add(Joint.PAST, e, PX, "एकी*", finiteness = N, host = Host.PERFECT_I, negatable = true)
        add(Joint.PAST, e, PX, "एकै", finiteness = N, rarity = 2, negatable = true)
        val c = VerbTense.CONVERB
        add(Joint.PAST, c, PX, "एर", finiteness = N, rarity = 0, negatable = true)
        add(Joint.PAST, c, PX, "एरै", "ईकन", finiteness = N, rarity = 2, negatable = true)
        add(Joint.PAST, c, PX, "ई", finiteness = N, negatable = true)
        add(Joint.PAST, c, PX, "~इ", "~इकन", finiteness = N, rarity = 2, negatable = true)
    }

    // ---------------------------------------------------------------------------------------------
    // Joints
    // ---------------------------------------------------------------------------------------------

    private fun withVowelSign(text: String): String = when (text[0]) {
        'ए' -> 'े'
        'इ' -> 'ि'
        'ई' -> 'ी'
        'औ' -> 'ौ'
        'ऊ' -> 'ू'
        'उ' -> 'ु'
        'ओ' -> 'ो'
        else -> error("not a vowel: $text")
    } + text.substring(1)

    /** The surface of [row] after the truncated base of an open class, or `null` if it has none. */
    private fun tail(row: Row, cls: StemClass): String? = when (cls) {
        StemClass.CONSONANT -> when (row.joint) {
            Joint.CH, Joint.D, Joint.N, Joint.L, Joint.PAST_Y -> VIRAMA + row.text
            Joint.NN, Joint.IMP_U -> null
            Joint.PAST, Joint.OPT, Joint.OPT_O -> withVowelSign(row.text)
        }
        StemClass.CLUSTER -> when (row.joint) {
            Joint.CH -> "न्" + row.text
            Joint.D -> "ँ" + row.text
            Joint.N, Joint.L, Joint.NN -> row.text
            Joint.PAST_Y -> VIRAMA + row.text
            Joint.IMP_U -> null
            Joint.PAST, Joint.OPT, Joint.OPT_O -> withVowelSign(row.text)
        }
        StemClass.I_STEM -> when (row.joint) {
            Joint.CH -> "न्" + row.text
            Joint.D -> "ँ" + row.text
            Joint.IMP_U -> null
            else -> row.text
        }
        StemClass.U_STEM -> when (row.joint) {
            Joint.CH, Joint.D -> "उँ" + row.text
            Joint.N, Joint.L, Joint.NN -> "उ" + row.text
            else -> row.text
        }
        StemClass.IRREGULAR -> null
    }

    private fun irregularSurface(row: Row, v: Irregular): String? = when (row.joint) {
        Joint.CH -> v.present + "न्" + row.text
        Joint.D -> v.present + "ँ" + row.text
        Joint.N, Joint.NN -> v.present + row.text
        Joint.L, Joint.OPT_O, Joint.IMP_U -> v.probable + row.text
        Joint.OPT -> v.optative + row.text
        Joint.PAST, Joint.PAST_Y -> if (v.past.isEmpty()) null else v.past + row.text
    }

    /** One way to read an ending: strip it, add [infinitiveTail] of [cls], and there is the verb. */
    class Match(
        val tail: String,
        val cls: StemClass,
        val ending: Ending,
        /** Set for [StemClass.IRREGULAR]: the tail then holds the whole form of this verb. */
        val irregular: Irregular?,
    )

    private val matches = ArrayList<Match>()

    /** Extra forms that no joint produces: `होला` is regular, `गरिएला`, `देओ`, `दिओस्` are not. */
    private fun buildMatches() {
        for (row in rows) {
            for (cls in StemClass.entries) {
                val tail = tail(row, cls) ?: continue
                // `गरिला` is heard, `गरिएला` is written.
                val variant = cls == StemClass.I_STEM && row.joint == Joint.L
                val ending = if (variant) row.ending.with(Spelling.VARIANT) else row.ending
                matches += Match(tail, cls, ending, null)
                if (cls == StemClass.I_STEM && row.joint == Joint.L) {
                    matches += Match("ए" + row.text, cls, row.ending, null)
                }
                if (cls == StemClass.CONSONANT && row.joint == Joint.PAST_Y) {
                    matches += Match("" + VIRAMA + ZWJ + row.text, cls, row.ending, null)
                }
            }
            for (v in IRREGULARS) {
                val surface = irregularSurface(row, v) ?: continue
                matches += Match(surface, StemClass.IRREGULAR, row.ending, v)
            }
        }
        val opt = VerbFeatures(VerbTense.OPTATIVE, P3, F)
        for (text in listOf("योस्", "यून्")) {
            matches += Match(text, StemClass.I_STEM, simple(opt, Spelling.STANDARD, 1), null)
        }
        val imp = VerbFeatures(VerbTense.IMPERATIVE, P2, F, isImperative = true)
        irregularForm("दिनु", imp, Spelling.STANDARD, "देओ", "दे")
        irregularForm("लिनु", imp, Spelling.STANDARD, "लेओ", "ले")
        irregularForm("दिनु", opt, Spelling.VARIANT, "दिओस्", "देऊन्", "देउन्")
        irregularForm("लिनु", opt, Spelling.VARIANT, "लिओस्", "लेऊन्", "लेउन्")
        irregularForm("हुनु", opt, Spelling.STANDARD, "होस्", "हुन्")
        irregularForm("हुनु", VerbFeatures(VerbTense.PROBABLE, P1S, F), Spelling.STANDARD, "हुँला")
        irregularForm("जानु", imp, Spelling.STANDARD, "जा")
        irregularForm("खानु", imp, Spelling.STANDARD, "खा")
        irregularForm("आउनु", imp, Spelling.STANDARD, "आइज")
    }

    private fun irregularForm(infinitive: String, f: VerbFeatures, spelling: Spelling, vararg forms: String) {
        val v = IRREGULARS.firstOrNull { it.infinitive == infinitive }
            ?: Irregular(infinitive, "", "", "", "", "")
        for (form in forms) matches += Match(form, StemClass.IRREGULAR, simple(f, spelling, 1), v)
    }

    private fun simple(f: VerbFeatures, spelling: Spelling, rarity: Int) =
        Ending(f, spelling, rarity, Host.NONE, isInfinitive = false, takesNegativePrefix = true)

    private fun Ending.with(spelling: Spelling) =
        Ending(features, spelling, rarity, host, isInfinitive, takesNegativePrefix)

    // ---------------------------------------------------------------------------------------------
    // The trie over reversed tails, kept in flat arrays
    // ---------------------------------------------------------------------------------------------

    private class Node(val letter: Char) {
        val children = ArrayList<Node>()
        val matches = ArrayList<Match>()
    }

    private val letters: CharArray
    private val firstChild: IntArray
    private val nextSibling: IntArray
    private val nodeMatches: Array<Array<Match>?>

    init {
        buildRows()
        buildMatches()
        val root = Node('\u0000')
        for (m in matches) {
            var node = root
            for (i in m.tail.indices.reversed()) {
                val c = m.tail[i]
                node = node.children.firstOrNull { it.letter == c } ?: Node(c).also { node.children += it }
            }
            node.matches += m
        }
        val order = ArrayList<Node>()
        order += root
        val first = ArrayList<Int>()
        val next = arrayListOf(-1)
        var i = 0
        while (i < order.size) {
            val children = order[i].children
            first += if (children.isEmpty()) -1 else order.size
            for ((k, child) in children.withIndex()) {
                next += if (k == children.size - 1) -1 else order.size + 1
                order += child
            }
            i++
        }
        letters = CharArray(order.size) { order[it].letter }
        firstChild = first.toIntArray()
        nextSibling = next.toIntArray()
        nodeMatches = Array(order.size) { n -> order[n].matches.takeIf { it.isNotEmpty() }?.toTypedArray() }
    }

    val nodeCount: Int get() = letters.size

    /** The child of [node] for [letter], or -1. Start at 0 and walk the word from its end. */
    fun step(node: Int, letter: Char): Int {
        var child = firstChild[node]
        while (child >= 0) {
            if (letters[child] == letter) return child
            child = nextSibling[child]
        }
        return -1
    }

    fun matchesAt(node: Int): Array<Match>? = nodeMatches[node]

    /** All forms of an open class, for the generator. */
    fun matchesOf(cls: StemClass): List<Match> = matches.filter { it.cls == cls }

    fun matchesOf(irregular: Irregular): List<Match> = matches.filter { it.irregular === irregular }

    /** The irregular existential, identificational and past copulas; they stand alone. */
    val COPULAS: Map<String, VerbFeatures> = HashMap<String, VerbFeatures>().apply {
        fun put(person: Person, negative: Boolean, vararg words: String, finiteness: Finiteness = F) {
            for (w in words) {
                this[w] = VerbFeatures(VerbTense.COPULA, person, finiteness, negative, isImperative = w == "होस्")
            }
        }
        put(P3, false, "छ", "छन्", "छे", "छिन्", "हो", "हुन्", "थियो", "थिए", "थिई", "थिइन्")
        put(P1S, false, "छु", "हुँ", "हुं", "थिएँ", "थिएं")
        put(P1P, false, "छौँ", "छौं", "हौँ", "हौं", "थियौँ", "थियौं")
        put(P2, false, "छौ", "छस्", "छ्यौ", "छेस्", "हौ", "होस्", "थियौ", "थिइस्")
        put(P3, true, "छैन", "छैनन्", "होइन", "होइनन्", "हैन", "हैनन्", "थिएन", "थिएनन्", "थिइनन्")
        put(P3, true, "थिइन", finiteness = W)
        put(P1S, true, "छैनँ", "छुइनँ", "होइनँ", "थिइनँ")
        put(P1P, true, "छैनौँ", "छैनौं", "होइनौँ", "थिएनौँ", "थिएनौं")
        put(P2, true, "छैनौ", "छैनस्", "होइनौ", "थिएनौ", "थिइनस्")
    }
}

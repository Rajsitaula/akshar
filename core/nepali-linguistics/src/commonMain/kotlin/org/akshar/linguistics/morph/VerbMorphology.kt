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
import org.akshar.linguistics.NepaliVerbForms.Person
import org.akshar.linguistics.morph.VerbParadigm.Host
import org.akshar.linguistics.morph.VerbParadigm.Match
import org.akshar.linguistics.morph.VerbParadigm.StemClass

/**
 * Reads a word as a form of a verb in the lexicon: ending ([VerbParadigm]), then stem.
 *
 * A stem is either the stem of a listed infinitive, or is built from one by these steps, each of
 * which the grammar reference writes as part of the word: passive `इ` (`गरिन्छ`), causative `आउ`
 * (`गराउँछ`), an `इ` participle with a vector verb (`गरिसक्यो`, `भनिदिनुहोस्`), the honorific
 * `नु` + `हुनु` (`गर्नुहुन्छ`), the obligation `नु` + `पर्नु` (`गर्नुपर्छ`), and prefixed `न`.
 */
internal object VerbMorphology {

    /** A verb reading. [verbInfinitive] is the listed infinitive everything was built from. */
    class Reading(
        val verbInfinitive: String,
        val rootClass: RootClass,
        val ranked: Boolean,
        val ending: VerbParadigm.Ending?,
        val features: VerbFeatures,
        val host: Host,
        val spelling: Spelling,
        /** Steps between the root and the ending, innermost first, then the ending. */
        val morphs: List<Morph>,
    )

    /** A stem that leads to a listed verb. */
    private class Stem(
        val infinitive: String,
        val rootClass: RootClass,
        val ranked: Boolean,
        val steps: List<Morph>,
        val honorific: Boolean = false,
    )

    private const val VIRAMA = DevanagariScript.VIRAMA
    private const val ZWJ = DevanagariScript.ZWJ
    private const val MAX_WORD_LENGTH = 40
    private const val MAX_TAIL = 24
    private const val MAX_DEPTH = 3

    /** Reads [word], or returns `null`. The longest ending that leads to a listed verb wins. */
    fun read(word: String, lexicon: RootLexicon): Reading? {
        if (word.isEmpty() || word.length > MAX_WORD_LENGTH) return null
        val copula = VerbParadigm.COPULAS[word]
        if (copula != null) {
            return Reading(
                "हुनु", RootClass.VERB_IRREGULAR, true, null, copula, Host.NONE, Spelling.STANDARD,
                listOf(Morph(word, MorphTag.VERB_ENDING)),
            )
        }
        return readPositive(word, lexicon, 0, false)
            ?: readJoinedAuxiliary(word, lexicon)
            ?: bareImperative(word, lexicon)
            ?: readNegative(word, lexicon)
    }

    private fun readNegative(word: String, lexicon: RootLexicon): Reading? {
        if (word.length < 3 || word[0] != 'न') return null
        val c = word[1]
        if (!DevanagariScript.isConsonant(c) && !DevanagariScript.isIndependentVowel(c)) return null
        val rest = word.substring(1)
        val positive = readPositive(rest, lexicon, 0, true) ?: bareImperative(rest, lexicon) ?: return null
        val f = positive.features
        return Reading(
            positive.verbInfinitive, positive.rootClass, positive.ranked, positive.ending,
            VerbFeatures(f.tense, f.person, f.finiteness, true, f.isImperative, f.isFeminine),
            positive.host, positive.spelling,
            listOf(Morph("न", MorphTag.NEGATIVE)) + positive.morphs,
        )
    }

    private fun readPositive(word: String, lexicon: RootLexicon, depth: Int, negatable: Boolean): Reading? {
        var best: Reading? = null
        var node = 0
        var at = word.length
        val stop = maxOf(0, word.length - MAX_TAIL)
        while (at > stop) {
            at--
            node = VerbParadigm.step(node, word[at])
            if (node < 0) break
            val matches = VerbParadigm.matchesAt(node) ?: continue
            for (m in matches) {
                if (negatable && !m.ending.takesNegativePrefix) continue
                val reading = readMatch(word, at, m, lexicon, depth) ?: continue
                // A longer ending beats a shorter one; between equal ones the standard spelling
                // and the ranked verb win.
                val old = best
                if (old == null || at < word.length - old.morphs.last().surface.length ||
                    (reading.ranked && !old.ranked) || reading.spelling < old.spelling
                ) {
                    best = reading
                }
            }
        }
        return best
    }

    private fun readMatch(word: String, at: Int, m: Match, lexicon: RootLexicon, depth: Int): Reading? {
        if (!baseFits(word, at, m)) return null
        val base = word.substring(0, at)
        // The imperatives जा, दे, ले, खा stand alone: गिरिजा is a name, not गिर्नु + जा. लैजा is लैजानु.
        val bareImperative = m.irregular != null && m.tail.length <= 2 && m.ending.features.isImperative
        if (at > 0 && bareImperative && base != "लै") return null
        val past = m.irregular != null && m.irregular.past.isNotEmpty() && !m.tail.startsWith(m.irregular.probable) &&
            m.tail.startsWith(m.irregular.past)
        val stem = resolve(base, m.cls, m.irregular, lexicon, depth, past) ?: return null
        // Rare endings and spelling variants on rare verbs are far more often slips of common words.
        val rare = m.ending.spelling != Spelling.STANDARD || m.ending.rarity > 1
        if (!stem.ranked && !lexicon.weakRoots && rare) return null
        if (stem.honorific && m.tail == "हुन्") return null
        val e = m.ending
        var f = e.features
        if (stem.honorific) {
            val imperative = m.tail == "होस्" || m.tail == "होला" || m.tail == "होऊ"
            f = VerbFeatures(
                f.tense, Person.HONORIFIC, f.finiteness, f.isNegative,
                isImperative = imperative && m.tail != "होला", isFeminine = f.isFeminine,
            )
        }
        var spelling = e.spelling
        // पर्यो without the joiner shows a reph in the wrong place; the reference writes पर्‍यो.
        if (m.cls == StemClass.CONSONANT && at > 0 && word[at - 1] == 'र' && m.tail[0] == VIRAMA &&
            m.tail.length > 1 && m.tail[1] == 'य'
        ) {
            spelling = Spelling.MISSPELT
        }
        return Reading(
            stem.infinitive, stem.rootClass, stem.ranked, e, f, e.host, spelling,
            stem.steps + Morph(m.tail, MorphTag.VERB_ENDING),
        )
    }

    /** Cheap checks on the letter before the ending, before any string is built or looked up. */
    private fun baseFits(word: String, at: Int, m: Match): Boolean {
        if (m.cls == StemClass.IRREGULAR) return true
        if (at == 0) return false
        val last = word[at - 1]
        return when (m.cls) {
            StemClass.CONSONANT ->
                DevanagariScript.isConsonant(last) && (m.tail.length < 2 || m.tail[1] != ZWJ || last == 'र')
            StemClass.CLUSTER -> at >= 2 && DevanagariScript.isConsonant(last)
            StemClass.I_STEM -> last == 'ि' || last == 'इ'
            StemClass.U_STEM -> last == 'ा' || last == 'आ' || last == 'ि'
            StemClass.IRREGULAR -> true
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Stems
    // ---------------------------------------------------------------------------------------------

    private fun resolve(
        base: String,
        cls: StemClass,
        irregular: VerbParadigm.Irregular?,
        lexicon: RootLexicon,
        depth: Int,
        past: Boolean = false,
    ): Stem? {
        if (cls == StemClass.IRREGULAR) return resolveIrregular(base, irregular!!, past, lexicon, depth)
        val infinitive = base + cls.infinitiveTail
        val entry = verbEntry(infinitive, cls, base, lexicon)
        if (entry != null) return Stem(infinitive, cls.rootClass, !entry.isExtendedVocabulary, emptyList())
        if (depth >= MAX_DEPTH || base.length < 3) return null
        return when (cls) {
            StemClass.CONSONANT -> obligation(base, lexicon, depth) ?: vector(base, CONSONANT_VECTORS, lexicon, depth)
            StemClass.CLUSTER -> vector(base, CLUSTER_VECTORS, lexicon, depth)
            StemClass.U_STEM -> vector(base, U_VECTORS, lexicon, depth) ?: causative(base, lexicon)
            StemClass.I_STEM -> passive(base, lexicon, depth)
            StemClass.IRREGULAR -> null
        }
    }

    private fun resolveIrregular(
        base: String,
        verb: VerbParadigm.Irregular,
        past: Boolean,
        lexicon: RootLexicon,
        depth: Int,
    ): Stem? {
        if (base.isEmpty()) {
            val entry = lexicon.entry(verb.infinitive) ?: return null
            val cls = if (verb.infinitive == "आउनु") RootClass.VERB_U else RootClass.VERB_IRREGULAR
            return Stem(verb.infinitive, cls, !entry.isExtendedVocabulary, emptyList())
        }
        if (depth >= MAX_DEPTH || base.length < 2) return null
        return when (verb.infinitive) {
            "हुनु" -> {
                if (!base.endsWith("नु")) return null
                val main = readInfinitive(base, lexicon, depth) ?: return null
                val steps = main.morphs.dropLast(1) + Morph(main.morphs.last().surface, MorphTag.HONORIFIC)
                Stem(main.verbInfinitive, main.rootClass, main.ranked, steps, honorific = true)
            }
            "दिनु", "लिनु", "जानु" -> {
                // लैजानु is लै + जानु in the present; its past belongs to लग्नु.
                if (base == "लै" && verb.infinitive == "जानु" && !past) {
                    val entry = lexicon.entry("लैजानु") ?: return null
                    return Stem("लैजानु", RootClass.VERB_IRREGULAR, !entry.isExtendedVocabulary, emptyList())
                }
                val main = participle(base, lexicon, depth + 1) ?: return null
                val steps = main.steps + participleStep(base, main, MorphTag.VERB_ENDING)
                Stem(main.infinitive, main.rootClass, main.ranked, steps + vectorStep(verb.infinitive))
            }
            else -> null
        }
    }

    private fun vectorStep(infinitive: String) = Morph(infinitive.removeSuffix("नु"), MorphTag.VECTOR_VERB)

    private fun readInfinitive(word: String, lexicon: RootLexicon, depth: Int): Reading? =
        readPositive(word, lexicon, depth + 1, false)?.takeIf { it.ending?.isInfinitive == true }

    /** `गर्नुपर` + `्छ`. */
    private fun obligation(base: String, lexicon: RootLexicon, depth: Int): Stem? {
        if (base.length < 5 || !base.endsWith("नुपर")) return null
        val main = readInfinitive(base.substring(0, base.length - 2), lexicon, depth) ?: return null
        return Stem(
            main.verbInfinitive, main.rootClass, main.ranked,
            main.morphs + Morph("पर्", MorphTag.OBLIGATION),
        )
    }

    /**
     * Vector verbs as truncated bases. The list is closed: these are the auxiliaries that the
     * reference and the project's corpora write joined to the participle.
     */
    private val CONSONANT_VECTORS = listOf(
        "सक", "हाल", "राख", "छाड", "छोड", "बस", "हेर", "पुग", "माग", "बक्स", "टोपल", "लाग", "पर",
    )
    private val CLUSTER_VECTORS = listOf("रह", "निस्क")
    private val U_VECTORS = listOf("पठा", "ल्या", "आ")

    private fun vector(base: String, vectors: List<String>, lexicon: RootLexicon, depth: Int): Stem? {
        for (v in vectors) {
            if (base.length < v.length + 2 || !base.endsWith(v)) continue
            var left = base.substring(0, base.length - v.length)
            // भइनसकेको, गरिनसक्दै: न before the vector सक्नु.
            val negated = v == "सक" && left.length > 2 && left.endsWith('न')
            if (negated) left = left.substring(0, left.length - 1)
            // पर्नु and लाग्नु join only participles in इ (`आइपर्छ`, `आइलाग्छ`).
            if ((v == "पर" || v == "लाग") && !left.endsWith('इ')) continue
            val main = participle(left, lexicon, depth + 1) ?: continue
            var steps = main.steps + participleStep(left, main, MorphTag.VERB_ENDING)
            if (negated) steps = steps + Morph("न", MorphTag.NEGATIVE)
            return Stem(main.infinitive, main.rootClass, main.ranked, steps + Morph(v, MorphTag.VECTOR_VERB))
        }
        return null
    }

    /** What makes [participle] out of the stem: `ि` in `गरि`, all of `गइ`, nothing in `उम्लि` of `उम्लिनु`. */
    private fun participleStep(participle: String, verb: Stem, tag: MorphTag): List<Morph> = when {
        verb.infinitive.length == participle.length + 2 && verb.infinitive.startsWith(participle) -> emptyList()
        VerbParadigm.IRREGULARS.any { it.participle == participle } -> listOf(Morph(participle, tag))
        else -> listOf(Morph(participle.substring(participle.length - 1), tag))
    }

    /** The `इ` participle before a vector verb: `गरि`, `फर्कि`, `बनाइ`, `खाइ`, `गइ`, `उम्लि`. */
    private fun participle(word: String, lexicon: RootLexicon, depth: Int): Stem? {
        if (word.length < 2) return null
        val last = word[word.length - 1]
        if (last != 'ि' && last != 'इ') return null
        val own = word + "नु"
        val entry = verbEntry(own, StemClass.I_STEM, word, lexicon)
        val active = activeOf(word, lexicon, depth)
        if (active != null && (active.ranked || entry == null || entry.isExtendedVocabulary)) return active
        if (entry != null) return Stem(own, RootClass.VERB_I, !entry.isExtendedVocabulary, emptyList())
        return null
    }

    /** `गरि` as a passive stem: the active verb plus a passive step. */
    private fun passive(base: String, lexicon: RootLexicon, depth: Int): Stem? {
        val active = activeOf(base, lexicon, depth + 1) ?: return null
        return Stem(
            active.infinitive, active.rootClass, active.ranked,
            active.steps + participleStep(base, active, MorphTag.PASSIVE),
        )
    }

    /** The verb whose participle or passive stem [word] is, taking off the final `ि` or `इ`. */
    private fun activeOf(word: String, lexicon: RootLexicon, depth: Int): Stem? {
        val base = word.substring(0, word.length - 1)
        if (base.isEmpty()) return null
        if (word.endsWith('ि')) {
            if (!DevanagariScript.isConsonant(base[base.length - 1])) return null
            if (base.length < 2) return null
            val consonant = resolve(base, StemClass.CONSONANT, null, lexicon, depth)
            if (consonant != null) return consonant
            return resolve(base, StemClass.CLUSTER, null, lexicon, depth)
        }
        for (v in VerbParadigm.IRREGULARS) {
            if (v.participle != word) continue
            val entry = lexicon.entry(v.infinitive) ?: return null
            return Stem(v.infinitive, RootClass.VERB_IRREGULAR, !entry.isExtendedVocabulary, emptyList())
        }
        // गरिदिइन्छ, बोकिलगिन्छ: the passive of a compound with दिनु or लिनु.
        if (base.endsWith("दि") || base.endsWith("लि")) {
            val verb = VerbParadigm.IRREGULARS.first { it.present == base.substring(base.length - 2) }
            return resolveIrregular(base.substring(0, base.length - 2), verb, false, lexicon, depth)
        }
        val last = base[base.length - 1]
        if (last != 'ा' && last != 'आ' && last != 'ि') return null
        return resolve(base, StemClass.U_STEM, null, lexicon, depth)
    }

    /** `गरा` + `उनु` from `गर्नु`. Only ranked consonant and cluster stems form causatives by rule. */
    private fun causative(base: String, lexicon: RootLexicon): Stem? {
        if (!base.endsWith('ा') || base.length < 3) return null
        val root = base.substring(0, base.length - 1)
        val last = root[root.length - 1]
        if (!DevanagariScript.isConsonant(last)) return null
        // A long ा shortens in the causative (मान्नु: मनाउनु), and those verbs are listed.
        if (root.length > 1 && root[root.length - 2] == 'ा') return null
        val cls = if (keepsInherentVowel(root)) StemClass.CLUSTER else StemClass.CONSONANT
        val infinitive = root + cls.infinitiveTail
        val entry = verbEntry(infinitive, cls, root, lexicon) ?: return null
        if (entry.isExtendedVocabulary) return null
        return Stem(infinitive, cls.rootClass, true, listOf(Morph("ाउ", MorphTag.CAUSATIVE)))
    }

    /**
     * The lexicon entry of [infinitive] if it really is a verb of class [cls]. The lexicon has no
     * parts of speech and lists nouns in `नु` and rare verbs of a few letters that match by
     * accident, so a short unranked verb must have at least one other form listed.
     */
    private fun verbEntry(
        infinitive: String,
        cls: StemClass,
        base: String,
        lexicon: RootLexicon,
    ): NepaliCoreLexicon.Entry? {
        val letters = baseLetters(base)
        if (cls == StemClass.I_STEM && letters < 2) return null
        // Word lists often cannot write the eyelash and have ओइर्याउनु for ओइर्‍याउनु.
        val plain = if (infinitive.indexOf(ZWJ) > 0) infinitive.replace(ZWJ.toString(), "") else infinitive
        val entry = lexicon.entry(infinitive) ?: (if (plain != infinitive) lexicon.entry(plain) else null)
            ?: return if (cls == StemClass.U_STEM && letters >= 3) purposive(base, lexicon) else null
        // उघारनु and खाँचनु are listed beside उघार्नु and खाँच्नु without a paradigm of their own;
        // दौडनु and तैरनु do conjugate this way, and the lexicon shows it (दौडन्छ).
        if (cls == StemClass.CLUSTER && !keepsInherentVowel(base) && (base + "न्छ") !in lexicon) return null
        // The lexicon has negated infinitives (नगर्नु, नपाउनु); the root is the verb without न.
        if (infinitive[0] == 'न' && infinitive.length > 4) {
            val positive = lexicon.entry(infinitive.substring(1))
            if (positive != null && (entry.isExtendedVocabulary || !positive.isExtendedVocabulary)) return null
        }
        if (!entry.isExtendedVocabulary) return entry
        if (letters >= MIN_UNRANKED_LETTERS || lexicon.weakRoots) return entry
        return if (hasListedForm(base, cls, lexicon)) entry else null
    }

    /**
     * Small lexicons list `पुर्‍याउन` without `पुर्‍याउनु`. Only long stems: `साउन` is a month.
     */
    private fun purposive(base: String, lexicon: RootLexicon): NepaliCoreLexicon.Entry? =
        lexicon.entry(base + "उन")?.takeUnless { it.isExtendedVocabulary }

    private fun hasListedForm(base: String, cls: StemClass, lexicon: RootLexicon): Boolean = when (cls) {
        StemClass.CONSONANT ->
            (base + "्ने") in lexicon || (base + "ेको") in lexicon || (base + "्न") in lexicon ||
                (base + "्छ") in lexicon
        StemClass.CLUSTER -> (base + "ने") in lexicon || (base + "ेको") in lexicon || (base + "न्छ") in lexicon
        StemClass.U_STEM -> (base + "उने") in lexicon || (base + "एको") in lexicon || (base + "उन") in lexicon ||
            (base + "उँछ") in lexicon
        StemClass.I_STEM -> (base + "ने") in lexicon || (base + "एको") in lexicon || (base + "न्छ") in lexicon
        StemClass.IRREGULAR -> true
    }

    /** Stems after a cluster (`फर्क`) and in `ह` (`रह`, `चाह`, `सह`) never take a halanta. */
    private fun keepsInherentVowel(base: String): Boolean =
        base.endsWith('ह') || base.length >= 3 && base[base.length - 2] == VIRAMA

    private const val MIN_UNRANKED_LETTERS = 4

    private fun baseLetters(text: String): Int {
        var n = 0
        for (c in text) if (DevanagariScript.isConsonant(c) || DevanagariScript.isIndependentVowel(c)) n++
        return n
    }

    // ---------------------------------------------------------------------------------------------
    // Forms without an ending, and words that should be two
    // ---------------------------------------------------------------------------------------------

    /** The plain imperative is the bare stem: `गर`, `बस्`, `सम्झ`. Ranked verbs only. */
    private fun bareImperative(word: String, lexicon: RootLexicon): Reading? {
        if (word.length < 2) return null
        val base = if (word[word.length - 1] == VIRAMA) word.substring(0, word.length - 1) else word
        if (base.isEmpty() || !DevanagariScript.isConsonant(base[base.length - 1])) return null
        for (cls in BARE_CLASSES) {
            if (cls == StemClass.CLUSTER && word !== base) continue
            val infinitive = base + cls.infinitiveTail
            val entry = verbEntry(infinitive, cls, base, lexicon) ?: continue
            if (entry.isExtendedVocabulary) continue
            val f = VerbFeatures(VerbTense.IMPERATIVE, Person.SECOND, Finiteness.WEAK, isImperative = true)
            return Reading(
                infinitive, cls.rootClass, true, null, f, Host.NONE, Spelling.STANDARD,
                listOf(Morph(word.substring(base.length), MorphTag.VERB_ENDING)),
            )
        }
        return null
    }

    private val BARE_CLASSES = listOf(StemClass.CONSONANT, StemClass.CLUSTER)

    /**
     * `गर्दैछ`, `गरेकोछ`, `गरेकोथियो`: the auxiliary belongs apart (`गर्दै छ`). Recognised so that a
     * typed word is not "corrected" into another one, and marked [Spelling.JOINED].
     */
    private fun readJoinedAuxiliary(word: String, lexicon: RootLexicon): Reading? {
        for (i in word.length - 1 downTo maxOf(3, word.length - MAX_AUXILIARY)) {
            val first = word[i]
            if (first != 'छ' && first != 'थ' && first != 'ह') continue
            if (i + 1 < word.length && word[i - 1] == VIRAMA) continue
            val aux = VerbParadigm.COPULAS[word.substring(i)] ?: continue
            val main = readPositive(word.substring(0, i), lexicon, 0, false) ?: continue
            val tense = main.features.tense
            if (tense != VerbTense.PERFECT_PARTICIPLE && !(main.morphs.last().surface.endsWith("दै"))) continue
            val f = VerbFeatures(main.features.tense, aux.person, aux.finiteness, aux.isNegative)
            return Reading(
                main.verbInfinitive, main.rootClass, main.ranked, null, f, Host.NONE, Spelling.JOINED,
                main.morphs + Morph(word.substring(i), MorphTag.AUXILIARY),
            )
        }
        return null
    }

    private const val MAX_AUXILIARY = 7
}

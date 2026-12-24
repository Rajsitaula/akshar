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
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.VerbParadigm.StemClass

/**
 * Nepali word structure in both directions, shared by typing, prediction, transliteration, glide
 * input and voice: [analyze] takes a word apart, [generate] builds the forms of a root, and
 * [isRecognised] answers the hot-path question whether a word is a headword or a regular form of
 * one.
 *
 * Nothing here is a list of inflected words. A form is accepted when the rules of
 * `docs/skills/nepali-byakaran` lead from it to a root in the lexicon. See
 * `docs/linguistics/MORPHOLOGY.md` for the model, its limits and its measurements.
 *
 * Words are expected in canonical Devanagari (NFC, the eyelash joiner kept): use
 * `NepaliWordForms.lookupKey` or `DevanagariUnicodeComposer.normalizeDevanagari` first.
 *
 * All functions are pure and safe to call from any thread; nothing is cached between calls, so a
 * caller that asks about the same words again and again should remember the answers.
 */
object NepaliMorphology {

    /**
     * The best reading of [word] as an inflected or derived form, or `null`. A headword that is
     * also a regular form of another (`गरेको`, `घरमा`) is analysed; one that is not gives `null`.
     *
     * [weakRoots] also believes rare roots of one or two syllables that a slip of the finger reaches
     * easily. Use it to decide that a word is to be left alone, not to prefer it over another.
     */
    fun analyze(
        word: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        upTo: Spelling = Spelling.MISSPELT,
        weakRoots: Boolean = false,
    ): MorphAnalysis? {
        val roots = RootLexicon(lexicon, weakRoots)
        if (word.length < 2 || word.length > MAX_LENGTH) return null
        if (overlay != null && overlay.isBlocked(word)) return null
        val verb = VerbMorphology.read(word, roots)
        if (verb != null && verb.spelling <= Spelling.VARIANT && verb.spelling <= upTo) return verb.toAnalysis()
        val nominal = NominalMorphology.read(word, roots, overlay)
        if (nominal != null && nominal.spelling <= upTo && (verb == null || nominal.spelling <= verb.spelling)) {
            return nominal
        }
        return if (verb != null && verb.spelling <= upTo) verb.toAnalysis() else null
    }

    /**
     * `true` when [word] is a headword, a personal word or a regular form of one, spelled no worse
     * than [upTo]. This is the call for hot loops; it stops at the first reading.
     */
    fun isRecognised(
        word: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        upTo: Spelling = Spelling.VARIANT,
    ): Boolean {
        if (overlay != null && overlay.isBlocked(word)) return false
        if (word in lexicon || overlay?.isPersonalWord(word) == true) return true
        return analyze(word, lexicon, overlay, upTo) != null
    }

    private fun VerbMorphology.Reading.toAnalysis() = MorphAnalysis(
        root = verbInfinitive,
        rootClass = rootClass,
        morphs = morphs,
        confidence = if (ranked) 0.95 else if (NominalMorphology.baseLetters(verbInfinitive) > 4) 0.6 else 0.4,
        spelling = spelling,
        verb = features,
    )

    private const val MAX_LENGTH = 40

    // ---------------------------------------------------------------------------------------------
    // Generation
    // ---------------------------------------------------------------------------------------------

    /**
     * The class of [root] as the generator sees it, or `null` when it is not a listed root:
     * infinitives in `नु` that behave as verbs, words in `ो` with a listed `ा` form, other nominals.
     */
    fun classOf(root: String, lexicon: NepaliCoreLexicon): RootClass? {
        if (root !in lexicon) return null
        val verb = if (root.endsWith("नु")) VerbMorphology.read(root, RootLexicon(lexicon, false)) else null
        if (verb != null && verb.verbInfinitive == root && verb.ending?.isInfinitive == true) return verb.rootClass
        if (root.endsWith('ो') && (root.dropLast(1) + "ा") in lexicon) return RootClass.NOMINAL_O
        return RootClass.NOMINAL
    }

    /**
     * The regular forms of [root], everyday forms first. Only standard spellings are made, and
     * only forms the analyser reads back. [maxRarity] 0 gives the everyday forms, 1 adds the rest
     * of the common paradigm, 2 the rare persons and tenses.
     */
    fun generate(root: String, lexicon: NepaliCoreLexicon, maxRarity: Int = 1): List<GeneratedForm> {
        val forms = when (val cls = classOf(root, lexicon)) {
            null -> return emptyList()
            RootClass.VERB_CONSONANT, RootClass.VERB_CLUSTER, RootClass.VERB_I, RootClass.VERB_U,
            RootClass.VERB_IRREGULAR,
            -> verbForms(root, cls)
            RootClass.NOMINAL_O -> {
                val oblique = root.dropLast(1) + "ा"
                agreementForms(root, (root.dropLast(1) + "ी") in lexicon) +
                    if (takesCase(oblique, lexicon)) {
                        nominalForms(oblique, 1, listOf(Morph("ा", MorphTag.OBLIQUE)))
                    } else {
                        emptyList()
                    }
            }
            else -> if (takesCase(root, lexicon)) nominalForms(root, 0, emptyList()) else emptyList()
        }
        return forms.filter { it.rarity <= maxRarity && it.surface != root }
            .distinctBy { it.surface }
            .sortedBy { it.rarity }
    }

    /** Particles, direct pronouns and possessives are headwords, but nothing joins them. */
    private fun takesCase(word: String, lexicon: NepaliCoreLexicon): Boolean =
        NominalMorphology.read(word + "को", RootLexicon(lexicon, false), null) != null

    private fun verbForms(root: String, cls: RootClass): List<GeneratedForm> {
        if (root == "लैजानु") return presentOfCarry()
        val irregular = VerbParadigm.IRREGULARS.firstOrNull { it.infinitive == root }
        val stemClass = StemClass.entries.first { it.rootClass == cls }
        val base = if (irregular != null) "" else root.removeSuffix(stemClass.infinitiveTail)
        val matches = if (irregular != null) VerbParadigm.matchesOf(irregular) else VerbParadigm.matchesOf(stemClass)
        val out = ArrayList<GeneratedForm>()
        for (m in matches) {
            if (m.ending.spelling != Spelling.STANDARD) continue
            // पर्‍यो needs the joiner after र and no other consonant takes it.
            val eyelash = m.tail.length > 2 && m.tail[1] == DevanagariScript.ZWJ
            val yoAfterVirama = m.tail.length > 1 && m.tail[0] == DevanagariScript.VIRAMA && m.tail[1] == 'य'
            if (eyelash && !base.endsWith('र') || yoAfterVirama && base.endsWith('र')) continue
            out += GeneratedForm(base + m.tail, listOf(Morph(m.tail, MorphTag.VERB_ENDING)), m.ending.rarity)
        }
        val honorificNu = Morph("नु", MorphTag.HONORIFIC)
        for ((aux, rarity) in HONORIFIC_FORMS) {
            out += GeneratedForm(root + aux, listOf(honorificNu, Morph(aux, MorphTag.VERB_ENDING)), rarity)
        }
        for ((aux, rarity) in OBLIGATION_FORMS) {
            val tail = aux.removePrefix("पर")
            val steps = listOf(Morph("नुपर्", MorphTag.OBLIGATION), Morph(tail, MorphTag.VERB_ENDING))
            out += GeneratedForm(root + aux, steps, rarity)
        }
        return out
    }

    /** `लैजानु` is `लै` + `जानु`; its past is that of `लग्नु`. */
    private fun presentOfCarry(): List<GeneratedForm> =
        verbForms("जानु", RootClass.VERB_IRREGULAR).filter { it.surface.startsWith("जा") }
            .map { GeneratedForm("लै" + it.surface, it.morphs, it.rarity) }

    private val HONORIFIC_FORMS = listOf(
        "हुन्छ" to 0, "भयो" to 0, "भएको" to 0, "होस्" to 0, "हुने" to 1, "भएका" to 1, "हुँदै" to 1, "हुन्न" to 1,
        "हुँदैन" to 1, "हुन्थ्यो" to 1, "हुनेछ" to 1, "भएर" to 1, "भएन" to 1, "होला" to 1, "भए" to 1, "भई" to 2,
    )
    private val OBLIGATION_FORMS = listOf(
        "पर्छ" to 0, "पर्ने" to 0, "पर्‍यो" to 1, "पर्दैन" to 1, "पर्थ्यो" to 1, "पर्दछ" to 1, "पर्नेछ" to 1,
        "परेको" to 1, "पर्दा" to 1, "परे" to 1,
    )

    private fun agreementForms(root: String, feminine: Boolean): List<GeneratedForm> {
        val stem = root.dropLast(1)
        return listOf(
            GeneratedForm(stem + "ा", listOf(Morph("ा", MorphTag.AGREEMENT)), 0),
            // Only an adjective has it; the lexicon has to show that (राम्री, but no बाटी from बाटो).
            GeneratedForm(stem + "ी", listOf(Morph("ी", MorphTag.AGREEMENT)), if (feminine) 1 else 2),
            GeneratedForm(stem + "ै", listOf(Morph("ै", MorphTag.EMPHATIC)), 1),
        )
    }

    private fun nominalForms(base: String, atLeast: Int, before: List<Morph>): List<GeneratedForm> {
        val out = ArrayList<GeneratedForm>()
        val plural = Morph("हरू", MorphTag.PLURAL)
        out += GeneratedForm(base + "हरू", before + plural, atLeast)
        for ((suffix, tag, rarity) in NOMINAL_FORMS) {
            val morph = Morph(suffix, tag)
            out += GeneratedForm(base + suffix, before + morph, maxOf(rarity, atLeast))
            // Plural and a second suffix is regular but rare outside the seven main cases.
            val pluralRarity = if (rarity == 0) atLeast else 2
            out += GeneratedForm(base + "हरू" + suffix, before + plural + morph, pluralRarity)
        }
        return out
    }

    private val NOMINAL_FORMS = listOf(
        Triple("को", MorphTag.CASE, 0), Triple("का", MorphTag.CASE, 0), Triple("मा", MorphTag.CASE, 0),
        Triple("ले", MorphTag.CASE, 0), Triple("लाई", MorphTag.CASE, 0), Triple("बाट", MorphTag.CASE, 0),
        Triple("सँग", MorphTag.POSTPOSITION, 0), Triple("की", MorphTag.CASE, 1), Triple("कै", MorphTag.CASE, 1),
        Triple("मै", MorphTag.CASE, 1), Triple("देखि", MorphTag.POSTPOSITION, 1),
        Triple("सम्म", MorphTag.POSTPOSITION, 1), Triple("द्वारा", MorphTag.POSTPOSITION, 1),
        Triple("तिर", MorphTag.POSTPOSITION, 1), Triple("भन्दा", MorphTag.POSTPOSITION, 1),
        Triple("प्रति", MorphTag.POSTPOSITION, 1), Triple("माथि", MorphTag.POSTPOSITION, 1),
        Triple("भित्र", MorphTag.POSTPOSITION, 2), Triple("पछि", MorphTag.POSTPOSITION, 2),
        Triple("सहित", MorphTag.POSTPOSITION, 2), Triple("सँगै", MorphTag.POSTPOSITION, 2),
    )
}

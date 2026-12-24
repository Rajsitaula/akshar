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

import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliFormGenerator.LemmaClass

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
        val marker = NominalMorphology.BOUND_MARKERS[word]
        if (marker != null) {
            val spelling = if (word == "हरु") Spelling.MISSPELT else Spelling.STANDARD
            if (spelling > upTo) return null
            return MorphAnalysis(word, RootClass.MARKER, listOf(Morph(word, marker)), 0.95, spelling, null)
        }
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

    /**
     * The root [word] would have if it is a regular form of a root that is not listed, or `null`:
     * `टिकटक` for `टिकटकहरूमा`. A hypothesis for collecting vocabulary, not a statement that the word or
     * the root is correct; typing, correction and voice must not call it. Only suffixes that rarely
     * end a root by chance count, unless [anySuffix] is set.
     */
    fun guessRoot(word: String, lexicon: NepaliCoreLexicon, anySuffix: Boolean = false): MorphAnalysis? =
        if (word.length !in 4..MAX_LENGTH) null else RootGuess.read(word, lexicon, anySuffix)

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
        if (root in NominalMorphology.BOUND_MARKERS && root != "को") return RootClass.MARKER
        if (NepaliFormGenerator.isPronoun(root)) return RootClass.PRONOUN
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
        val cls = classOf(root, lexicon) ?: return emptyList()
        val forms = ArrayList<GeneratedForm>()
        val sink = NepaliFormGenerator.Sink { surface, cell ->
            if (surface != root) forms += GeneratedForm(surface, cell.morphs, cell.rarity)
        }
        val options = NepaliFormGenerator.Options(maxRarity)
        when (cls) {
            RootClass.VERB_CONSONANT, RootClass.VERB_CLUSTER, RootClass.VERB_I, RootClass.VERB_U,
            RootClass.VERB_IRREGULAR,
            -> {
                val keepsVowel = cls == RootClass.VERB_CLUSTER
                val kind = if (keepsVowel) LemmaClass.VERB_KEEPS_VOWEL else LemmaClass.VERB
                NepaliFormGenerator.forms(root, kind, options, sink)
            }
            RootClass.NOMINAL_O -> {
                val stem = root.dropLast(1)
                NepaliFormGenerator.forms(root, LemmaClass.ADJECTIVE, options, sink)
                // Only an adjective has the feminine; the lexicon has to show it (राम्री, no बाटी).
                if ((stem + "ी") !in lexicon) forms.removeAll { it.surface == stem + "ी" }
                if (takesCase(stem + "ा", lexicon)) {
                    NepaliFormGenerator.forms(root, LemmaClass.NOUN, options, sink)
                }
            }
            RootClass.NOMINAL, RootClass.NUMERAL ->
                if (takesCase(root, lexicon)) NepaliFormGenerator.forms(root, LemmaClass.NOUN, options, sink)
            RootClass.PRONOUN -> NepaliFormGenerator.forms(root, LemmaClass.PRONOUN, options, sink)
            RootClass.MARKER -> Unit
        }
        return forms.distinctBy { it.surface }.sortedBy { it.rarity }
    }

    /**
     * Particles, possessives and finite verbs are headwords, but nothing joins them; a listed
     * participle or purposive (`पुर्‍याउन`) inflects as a form of its verb.
     */
    private fun takesCase(word: String, lexicon: NepaliCoreLexicon): Boolean {
        val read = NominalMorphology.read(word + "को", RootLexicon(lexicon, false), null)
        return read != null && !read.rootClass.name.startsWith("VERB")
    }
}

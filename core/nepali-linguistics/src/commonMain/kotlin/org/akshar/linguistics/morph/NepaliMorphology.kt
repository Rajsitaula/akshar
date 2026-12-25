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

import org.akshar.linguistics.LexiconEligibilityConfig
import org.akshar.linguistics.LexiconTier
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordForms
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
 * All functions are safe to call from any thread. [analyze] and [generate] are pure and remember
 * nothing; [recognise] and [isRecognised] answer from a bounded table that belongs to the lexicon
 * and is shared by every feature, so no caller needs a cache of its own.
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
            val alternative = word in NominalMorphology.ALTERNATIVE_MARKERS
            val spelling = if (alternative) Spelling.ALTERNATIVE else Spelling.STANDARD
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
     * `true` when [word] is a known word: a personal word, a listed word of a tier that is a word
     * (not a fragment, not a confirmed misspelling) or a regular form of one, spelled no worse than
     * [upTo]. This is the one answer to "is this a word" for every feature; it is the boolean of
     * [recognise] and is answered from the lexicon's shared cache.
     */
    fun isRecognised(
        word: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        upTo: Spelling = Spelling.VARIANT,
    ): Boolean = recognise(word, lexicon, overlay).isKnown(upTo)

    /**
     * The standard spelling of [word] when the word is an accepted alternative
     * ([Spelling.ALTERNATIVE]): the same root in the same form with the standard marker, `घरहरूको`
     * for `घरहरुको`. `null` for every other word, a standard one included. This is what a
     * correction that was asked for recommends; nothing puts it in place of the typed word unasked.
     */
    fun standardForm(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): String? {
        NominalMorphology.ALTERNATIVE_MARKERS[word]?.let { return it }
        val reading = analyze(word, lexicon, overlay, Spelling.ALTERNATIVE) ?: return null
        if (reading.spelling != Spelling.ALTERNATIVE) return null
        for ((alternative, standard) in NominalMorphology.ALTERNATIVE_MARKERS) {
            var at = word.indexOf(alternative)
            while (at >= 0) {
                val candidate = word.substring(0, at) + standard + word.substring(at + alternative.length)
                val other = analyze(candidate, lexicon, overlay, Spelling.JOINED)
                if (other != null && other.root == reading.root) return candidate
                at = word.indexOf(alternative, at + 1)
            }
        }
        return null
    }

    /**
     * Everything the keyboard knows about [text]: listed or not, personal or not, its reading as a
     * form, its tier, its weight, and through [WordRecognition.eligibility] what each feature may
     * do with it. Answers are remembered in a bounded table that belongs to [lexicon], so asking
     * again is cheap and every feature sees the same answer.
     *
     * @param weakRoots also look for a reading that needs a rare short root, when there is no
     *   other ([WordRecognition.weakAnalysis]). For "leave this word alone" only.
     * @param analyseListed also analyse a listed word, to learn the root of a stored form.
     */
    fun recognise(
        text: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        weakRoots: Boolean = false,
        analyseListed: Boolean = false,
    ): WordRecognition {
        val config = lexicon.eligibility
        // The lexicon stores every word under its lookup key (no shaping joiners). The user's own
        // words keep the joiners they were saved with, so those are asked with the text as given.
        val word = NepaliWordForms.lookupKey(text)
        if (overlay != null) {
            if (overlay.isBlocked(text)) return unknown(word, config)
            if (overlay.isPersonalWord(text)) {
                val own = lexicon.entry(word)
                val weight = maxOf(own?.frequency ?: 0, overlay.personalWord(text)?.frequency ?: 1)
                val flags = own?.flags ?: 0
                return WordRecognition(word, own != null, true, flags, weight, null, null, false, false, config)
            }
        }
        val cache = lexicon.recognitionCache
        var found = cache.get(word)
        if (found == null) {
            val own = lexicon.entry(word)
            found = if (own != null) {
                WordRecognition(word, true, false, own.flags, own.frequency, null, null, false, false, config)
            } else {
                analysed(unknown(word, config, done = false), lexicon)
            }
            cache.put(found)
        }
        if (analyseListed && !found.analysisDone) {
            found = analysed(found, lexicon)
            cache.put(found)
        }
        if (weakRoots && !found.weakDone && found.analysisDone && found.analysis == null) {
            found = found.withWeak(analyze(word, lexicon, null, Spelling.MISSPELT, weakRoots = true))
            cache.put(found)
        }
        if (overlay == null || found.isListed || found.analysis != null || !overlay.hasPersonalWords) return found
        // A form of a word the user taught the keyboard: not remembered, the user's words change.
        val personal = analyze(word, lexicon, overlay, Spelling.MISSPELT, weakRoots) ?: return found
        return formOf(unknown(word, config), personal, lexicon)
    }

    private fun analysed(base: WordRecognition, lexicon: NepaliCoreLexicon): WordRecognition {
        val analysis = analyze(base.word, lexicon, null, Spelling.MISSPELT, weakRoots = false)
        if (base.isListed || analysis == null) return base.with(analysis, base.flags, base.weight)
        return formOf(base, analysis, lexicon)
    }

    private fun formOf(base: WordRecognition, analysis: MorphAnalysis, lexicon: NepaliCoreLexicon): WordRecognition {
        val root = lexicon.entry(analysis.root)
        val weight = MorphWeights.derive(root?.frequency ?: 0, analysis)
        val own = WordRecognition.formFlags(root?.flags ?: -1, analysis.isDerived, lexicon.eligibility)
        val weak = weight <= lexicon.eligibility.weakFormMaxWeight
        val flags = if (weak) LexiconTier.withTier(own, LexiconTier.UNVERIFIED) else own
        return base.with(analysis, flags, weight)
    }

    private fun unknown(word: String, config: LexiconEligibilityConfig, done: Boolean = true) =
        WordRecognition(word, false, false, 0, 0, null, null, done, done, config)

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

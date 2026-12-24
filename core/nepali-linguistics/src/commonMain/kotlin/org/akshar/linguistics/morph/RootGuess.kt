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

/**
 * Reads a word whose root is in no lexicon, as if the root were listed: `टिकटकमा` gives `टिकटक` + `मा`.
 * The result is a hypothesis for collecting new roots. It never says that the word is correct, so
 * nothing that accepts, corrects or ranks words may use it.
 */
internal object RootGuess {

    /** The lexicon plus one assumed noun. */
    private class WithNoun(private val base: NepaliCoreLexicon, var noun: String) : RootLexicon(base, false) {
        override operator fun contains(word: String) = word == noun || word in base
        override fun entry(word: String) = if (word == noun) assumed(word) else base.entry(word)
    }

    /** The lexicon plus every infinitive. */
    private class WithVerbs(private val base: NepaliCoreLexicon) : RootLexicon(base, false) {
        override fun entry(word: String) =
            base.entry(word) ?: if (word.length > 4 && word.endsWith("नु") && !isCompound(word)) assumed(word) else null

        /** `गरिरहनु` is a form of `गर्नु`, not a verb to collect. */
        private fun isCompound(infinitive: String): Boolean = COMPOUND_ENDS.any {
            infinitive.endsWith("ि$it") || infinitive.endsWith("इ$it")
        }
    }

    private val ROOT_FOLLOWERS = setOf(MorphTag.PLURAL, MorphTag.CASE, MorphTag.POSTPOSITION)
    private val COMPOUND_ENDS = listOf("रहनु", "रह्नु", "सक्नु", "हाल्नु", "दिनु")

    private fun assumed(word: String) = NepaliCoreLexicon.Entry(word, 500, emptyList())

    fun read(word: String, lexicon: NepaliCoreLexicon, all: Boolean = false): MorphAnalysis? =
        // Participles first: खाएको is खानु, not खाए + को.
        verb(word, lexicon, false) ?: nominal(word, lexicon, all) ?: if (all) verb(word, lexicon, true) else null

    /** The longest chain wins, so that the plural in `टिकटकहरूमा` is not taken for a part of the root. */
    private fun nominal(word: String, lexicon: NepaliCoreLexicon, all: Boolean): MorphAnalysis? {
        val roots = WithNoun(lexicon, "")
        for (at in 2 until word.length - 1) {
            val root = word.substring(0, at)
            if (NominalMorphology.baseLetters(root) < 2 || NominalMorphology.isNeverABase(root)) continue
            roots.noun = root
            val a = NominalMorphology.read(word, roots, null) ?: continue
            if (a.root != root || a.isDerived || a.spelling > Spelling.VARIANT) continue
            // फौजीलाई is फौजी + लाई, not फौ + जी + लाई.
            if (a.morphs[0].tag !in ROOT_FOLLOWERS) continue
            if (all || a.morphs.any { it.surface in TELLING_SUFFIXES }) return a
        }
        return null
    }

    private fun verb(word: String, lexicon: NepaliCoreLexicon, all: Boolean): MorphAnalysis? {
        val v = VerbMorphology.read(word, WithVerbs(lexicon)) ?: return null
        if (v.spelling > Spelling.VARIANT || v.verbInfinitive in lexicon) return null
        if (!all && v.morphs.last().surface !in TELLING_ENDINGS) return null
        return MorphAnalysis(v.verbInfinitive, v.rootClass, v.morphs, 0.2, v.spelling, v.features)
    }

    /**
     * Suffixes and endings that rarely lead to a wrong root, chosen on listed words whose roots were
     * hidden (`docs/linguistics/MORPHOLOGY.md`, section 6). `मा`, `ले` and `का` are not among them: too many
     * roots end that way (`आत्मा`, `पहिले`, `बेलुका`).
     */
    private val TELLING_SUFFIXES = setOf("हरू", "को", "लाई", "बाट", "सँग", "सँगै")
    private val TELLING_ENDINGS = setOf(
        "्नु", "उनु", "नु", "्न", "्ने", "उने", "ने", "्छ", "्छु", "्छन्", "्छौँ", "्दै", "्दैन", "्थ्यो", "्थे", "्यो",
        "ेर", "ेको", "ेका", "ेकी", "एको", "एका", "एकी",
    )
}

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

import org.akshar.linguistics.NepaliVerbForms.Person

/** Names the paradigm cell of an analysis the way [FormCells] names the cells it generates. */
internal object RuleLabels {

    fun category(f: VerbFeatures, isNegative: Boolean = f.isNegative): String = buildString {
        append(f.tense.name)
        if (f.person != Person.UNKNOWN) append('.').append(f.person.name)
        if (isNegative) append(".NEGATIVE")
        if (f.isFeminine) append(".FEMININE")
    }

    fun category(a: MorphAnalysis): String {
        val own = a.verb ?: a.participle
        if (own != null) return verb(a, own)
        val tags = a.morphs.map { it.tag }
        val first = tags.first()
        return when {
            a.rootClass == RootClass.MARKER -> "MARKER.$first"
            MorphTag.DERIVATION_PREFIX in tags || MorphTag.DERIVATION_SUFFIX in tags -> derived(a)
            a.rootClass == RootClass.PRONOUN -> "PRONOUN." + tags.joinToString("+")
            a.rootClass == RootClass.NUMERAL -> "NUMERAL." + tags.joinToString("+")
            a.rootClass == RootClass.NOMINAL_O -> oWord(a.morphs)
            else -> "NOUN." + tags.joinToString("+")
        }
    }

    /** `केटालाई` is an oblique stem with a case, `बाटोमा` the direct form with one, `राम्री` agreement. */
    private fun oWord(morphs: List<Morph>): String {
        val first = morphs[0]
        val rest = morphs.drop(1).joinToString("") { "+${it.tag}" }
        return when {
            first.tag == MorphTag.EMPHATIC -> "ADJECTIVE.EMPHATIC$rest"
            first.tag != MorphTag.AGREEMENT -> "NOUN_DIRECT." + morphs.joinToString("+") { it.tag.name }
            first.surface == "ी" -> "ADJECTIVE.FEMININE$rest"
            morphs.size == 1 -> "ADJECTIVE.PLURAL"
            else -> "NOUN.OBLIQUE$rest"
        }
    }

    private fun derived(a: MorphAnalysis): String {
        val inflection = a.morphs.filterNot {
            it.tag == MorphTag.DERIVATION_PREFIX || it.tag == MorphTag.DERIVATION_SUFFIX
        }
        val step = a.morphs.first { it.tag == MorphTag.DERIVATION_PREFIX || it.tag == MorphTag.DERIVATION_SUFFIX }
        val name = when {
            step.tag == MorphTag.DERIVATION_PREFIX -> "DERIVED.PREFIX"
            step.surface in NominalMorphology.SANDHI_FORMATIVES -> "DERIVED.SANDHI"
            step.surface == "ाइ" -> "DERIVED.VERBAL_NOUN"
            else -> "DERIVED.SUFFIX"
        }
        return name + inflection.joinToString("") { "+${it.tag}" }
    }

    private fun verb(a: MorphAnalysis, f: VerbFeatures): String = buildString {
        val prefixed = a.morphs[0].tag == MorphTag.NEGATIVE
        // In the paradigm come first the steps that make a new verb, then its own ending.
        var honorific = false
        var obligation = false
        append("VERB.")
        for (m in a.morphs) when (m.tag) {
            MorphTag.CAUSATIVE -> append("CAUSATIVE.")
            MorphTag.PASSIVE -> append("PASSIVE.")
            MorphTag.VECTOR_VERB -> append("COMPOUND_").append(VECTORS[m.surface] ?: "OTHER").append('.')
            MorphTag.HONORIFIC -> honorific = true
            MorphTag.OBLIGATION -> obligation = true
            else -> Unit
        }
        when {
            obligation -> append("OBLIGATION")
            honorific -> append("HONORIFIC")
            else -> append(category(f, f.isNegative && !prefixed))
        }
        if (prefixed) append(".NEGATIVE_PREFIX")
        if (a.verb == null) {
            // Everything after the last verb step is what joined the participle.
            val end = a.morphs.indexOfLast { it.tag == MorphTag.VERB_ENDING }
            for (m in a.morphs.drop(end + 1)) append('+').append(m.tag)
        }
        if (a.morphs.any { it.tag == MorphTag.AUXILIARY }) append("+AUXILIARY")
    }

    val VECTORS = mapOf("रह" to "CONTINUOUS", "सक" to "COMPLETIVE", "हाल" to "SUDDEN", "दि" to "BENEFACTIVE")
}

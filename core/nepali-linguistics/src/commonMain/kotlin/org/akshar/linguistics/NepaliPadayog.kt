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

package org.akshar.linguistics

/**
 * पदयोग and पदवियोग on a list of Devanagari words: which words are written joined and which apart.
 *
 * The rules are the ones of the project's grammar reference (`docs/skills/nepali-byakaran`,
 * section "पदयोग र पदवियोग"), applied only where the lexicon and the verb paradigm leave no doubt:
 *
 * - case markers and bound postpositions are joined to the word before them (`घर मा` to `घरमा`),
 *   with the guards [NepaliGrammarPostProcessor] already uses for typed text;
 * - the plural suffix is joined and spelled `हरू`;
 * - compound verbs are joined: `नु` + a form of `पर्नु` or of honorific `हुनु`, and `ने` + `छ`
 *   (`जानु पर्छ` to `जानुपर्छ`, `आउने छ` to `आउनेछ`);
 * - auxiliaries are separated from a `दै` or `एको` participle (`गर्दैछ` to `गर्दै छ`, `गएकोछ` to
 *   `गएको छ`), and a particle glued to a word is separated (`मपनि` to `म पनि`);
 * - two fragments are joined when one of them is not a word and together they are one.
 *
 * Two words that are both valid are never joined just because the lexicon also has the compound
 * (`गरे र` is not `गरेर`), and `सँगै` is left as it came, because it is both a joined postposition
 * and a free adverb.
 */
object NepaliPadayog {

    /** Case markers that never stand alone: they are joined after any Devanagari word. */
    private val ALWAYS_BOUND: Set<String> = setOf("ले", "लाई", "बाट", "द्वारा", "सित", "मा", "सँग")

    /** Postpositions joined after a word the lexicon knows as a non-verb. */
    private val BOUND_AFTER_KNOWN: Set<String> = setOf("देखि", "सम्म", "तिर", "भन्दा")

    /** Genitive markers: joined unless the reading "who" is possible. */
    private val GENITIVE: Set<String> = setOf("को", "का")

    /** Forms of `हुनु` after `नु` that also mean "it is acceptable to", so they need honorific evidence. */
    private val PERMISSION_FORMS: Set<String> = setOf("हुन्छ", "हुँदैन", "हुन्न", "हुन्थ्यो")

    private val HONORIFIC_HO_FORMS: Set<String> = setOf("होस्", "होला", "होलान्", "होस")

    private val HONORIFIC_SUBJECTS: List<String> = listOf("तपाईं", "तपाईँ", "तपाई", "हजुर", "उहाँ", "वहाँ", "यहाँहरू")

    /** Auxiliaries that are written apart from a `दै` or `एको` participle, longest first. */
    private val SEPARATE_AUXILIARIES: List<String> = listOf(
        "हुनुहुन्थ्यो", "हुनुहुन्छ", "हुनुहुन्न", "थिइनन्", "थिएनन्", "थिइन्", "थिएन", "थियौँ", "थियौं", "थियो",
        "थिएँ", "थिए",
        "थिई", "छैनन्", "छैनौँ", "छैनौ", "छैनँ", "छैन", "छिन्", "छन्", "छौँ", "छौं", "छस्", "छौ", "छु", "छे", "छ",
    ).sortedByDescending { it.length }

    private val PARTICIPLE_TAILS: List<String> = listOf("दै", "एको", "एका", "एकी", "ेको", "ेका", "ेकी")

    /** Particles that are written apart; a merged one is split off when the rest is a word. */
    private val SEPARATE_PARTICLES: List<String> = listOf("चाहिँ", "मात्र", "पनि", "नै")

    private val FUTURE_AUXILIARIES: Set<String> = setOf(
        "छ", "छन्", "छु", "छौँ", "छौं", "छौ", "छस्", "छे", "छिन्", "छैन", "छैनन्", "छैनँ", "छैनौँ", "छैनौं", "छैनौ",
    )

    /**
     * Applies splitting and then joining to [words] in place. [context] holds the words of the same
     * sentence that came before (already final); it is read for honorific evidence only.
     * Returns `true` when anything changed.
     */
    fun apply(
        words: MutableList<String>,
        context: List<String>,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
    ): Boolean {
        var changed = false
        var i = 0
        while (i < words.size) {
            val parts = split(words[i], lexicon, overlay)
            if (parts != null) {
                words[i] = parts.first
                words.add(i + 1, parts.second)
                changed = true
                i++
            }
            i++
        }
        i = 0
        while (i + 1 < words.size) {
            val joined = join(words, i, context, lexicon, overlay)
            if (joined != null) {
                words[i] = joined
                words.removeAt(i + 1)
                changed = true
                // Stay on the same index: another suffix may follow (`घर हरू को`).
            } else {
                i++
            }
        }
        return changed
    }

    /**
     * Returns the two words [word] must be written as, or `null` when it is one word.
     */
    fun split(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): Pair<String, String>? {
        if (word.length < 4 || !NepaliWordForms.isDevanagariWord(word)) return null

        // गर्दैछ, गएकोथियो: participle + auxiliary.
        for (aux in SEPARATE_AUXILIARIES) {
            if (word.length <= aux.length + 1 || !word.endsWith(aux)) continue
            val head = word.substring(0, word.length - aux.length)
            if (PARTICIPLE_TAILS.none { head.endsWith(it) }) continue
            val verb = NepaliVerbForms.analyze(head, lexicon) ?: continue
            if (verb.finiteness == NepaliVerbForms.Finiteness.NON_FINITE) return head to aux
        }

        // घरकोलागि: the postposition लागि is a separate word after the genitive.
        if (word.endsWith("कोलागि") || word.endsWith("कालागि")) {
            val head = word.substring(0, word.length - 4)
            if (NepaliWordForms.isKnown(head, lexicon, overlay)) return head to "लागि"
        }

        // मपनि, घरनै: a particle glued to a word. Check particle endings before full recognition.
        var hasParticleEnding = false
        for (particle in SEPARATE_PARTICLES) {
            if (word.length > particle.length && word.endsWith(particle)) {
                hasParticleEnding = true
                break
            }
        }
        if (hasParticleEnding && !NepaliWordForms.isKnown(word, lexicon, overlay)) {
            for (particle in SEPARATE_PARTICLES) {
                if (word.length <= particle.length || !word.endsWith(particle)) continue
                val head = word.substring(0, word.length - particle.length)
                if (NepaliWordForms.baseLetters(head) >= 1 && isSolidWord(head, lexicon, overlay)) {
                    return head to particle
                }
            }
        }
        return null
    }

    /** A headword, or an inflection of a core headword: strong enough to justify cutting a token. */
    private fun isSolidWord(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay?): Boolean {
        if (lexicon.isRecognized(word, overlay)) return true
        return NepaliWordForms.isCoreWord(word, lexicon, overlay)
    }

    /** Returns `words[i]` and `words[i + 1]` written as one word, or `null` when they stay apart. */
    private fun join(
        words: List<String>,
        i: Int,
        context: List<String>,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): String? {
        val a = words[i]
        var b = words[i + 1]
        if (!NepaliWordForms.isDevanagariWord(a) || !NepaliWordForms.isDevanagariWord(b)) return null
        val next = if (i + 2 < words.size) words[i + 2] else ""

        // Plural suffix, alone or with case markers: हरू, हरूले, हरूको.
        if (b.startsWith("हरु")) b = "हरू" + b.substring(3)
        if (b.startsWith("हरू")) {
            val rest = b.substring(3)
            val chain = rest.isEmpty() || NepaliOrthography.isPostpositionChain(rest)
            return if (chain && canHostSuffix(a)) a + b else null
        }

        if (b in ALWAYS_BOUND || b in BOUND_AFTER_KNOWN || b in GENITIVE) {
            // A marker said twice (`क्षेत्रमा मा`) is a slip of the speaker, not one word.
            if (a.endsWith(b) || !canHostSuffix(a)) return null
            if (NepaliGrammarPostProcessor.isPostpositionJoinBlocked(a, b, next)) return null
            // These markers never stand alone, so the word before them is their host even when it
            // could also be read as a verb form (`मान्छे` is "person" and "she obeys").
            if (b in ALWAYS_BOUND) return a + b
            val info = NepaliWordForms.describe(a, lexicon, overlay)
            val joinedIsHeadword = lexicon.isRecognized(a + b)
            if (b in GENITIVE) {
                // `को` alone is also "who": `यो को हो`, `त्यहाँ को छ`, `आयो को`. Join only inside a phrase.
                if (next.isEmpty() || NepaliGrammarPostProcessor.isWhoPredicate(next)) return null
                if (NepaliVerbForms.isFinite(next, lexicon)) return null
                val finite = info.verb?.finiteness == NepaliVerbForms.Finiteness.FINITE
                return if (finite && !joinedIsHeadword) null else a + b
            }
            // देखि, सम्म, तिर, भन्दा: only after a known nominal.
            if (!info.isKnown || (info.verb != null && !joinedIsHeadword)) return null
            if (b == "भन्दा" && (a.endsWith("ले") || a.endsWith("लाई"))) return null
            return a + b
        }

        joinCompoundVerb(a, b, words, i, context, lexicon)?.let { return it }

        // Two fragments of one word: at least one of them is not a word on its own.
        val aKnown = NepaliWordForms.isKnown(a, lexicon, overlay)
        val bKnown = NepaliWordForms.isKnown(b, lexicon, overlay)
        if (!aKnown || !bKnown) {
            val joined = a + b
            if (lexicon.isRecognized(joined, overlay)) return joined
            if (!aKnown && !bKnown && NepaliWordForms.isCoreWord(joined, lexicon, overlay)) return joined
        }
        return null
    }

    /** A word that can carry a joined suffix: Devanagari, and not a particle or a conjunction. */
    private fun canHostSuffix(word: String): Boolean {
        if (NepaliGrammarPostProcessor.isParticle(word)) return false
        if (word in NON_HOSTS) return false
        val last = word[word.length - 1]
        return (last in '\u0900'..'\u0963') || (last in '\u0971'..'\u097F')
    }

    private val NON_HOSTS: Set<String> = setOf(
        "वा", "या", "तथा", "एवं", "यदि", "है", "रे", "पो", "ल", "खै", "नै", "मात्र", "झन्", "अझ", "नत्र", "बरु",
    )

    private fun joinCompoundVerb(
        a: String,
        b: String,
        words: List<String>,
        i: Int,
        context: List<String>,
        lexicon: NepaliCoreLexicon,
    ): String? {
        if (a.length < 3) return null
        if (a.endsWith("नु")) {
            val main = NepaliVerbForms.analyze(a, lexicon) ?: return null
            if (main.finiteness != NepaliVerbForms.Finiteness.NON_FINITE) return null
            val aux = NepaliVerbForms.analyze(b, lexicon)
                ?: NepaliVerbForms.analyze(NepaliOrthography.normalizeEyelashRa(b, lexicon), lexicon)
                ?: return null
            val joined = NepaliOrthography.normalizeEyelashRa(a + b, lexicon)
            if (NepaliVerbForms.analyze(joined, lexicon) == null) return null
            if (aux.infinitive == "पर्नु") return joined
            // Honorific forms only: `गर्नु भयो`, `गर्नु हुन्छ`, `गर्नु होस्`. `गर्नु हो` is "is to do".
            val honorific = b[0] == 'भ' || b.startsWith("हु") || b in HONORIFIC_HO_FORMS
            if (aux.infinitive == "हुनु" && honorific) {
                if (b !in PERMISSION_FORMS) return joined
                return if (hasHonorificSubject(words, i, context)) joined else null
            }
            return null
        }
        if (a.endsWith("ने") && b in FUTURE_AUXILIARIES) {
            val main = NepaliVerbForms.analyze(a, lexicon) ?: return null
            if (main.finiteness != NepaliVerbForms.Finiteness.NON_FINITE) return null
            val joined = a + b
            return if (NepaliVerbForms.isFinite(joined, lexicon)) joined else null
        }
        return null
    }

    private fun hasHonorificSubject(words: List<String>, before: Int, context: List<String>): Boolean {
        for (j in 0 until before) if (isHonorificWord(words[j])) return true
        for (w in context) if (isHonorificWord(w)) return true
        return false
    }

    private fun isHonorificWord(word: String): Boolean {
        for (subject in HONORIFIC_SUBJECTS) if (word.startsWith(subject)) return true
        return word.endsWith("ज्यू") || word.endsWith("ज्यूले") || word.endsWith("जीले")
    }
}

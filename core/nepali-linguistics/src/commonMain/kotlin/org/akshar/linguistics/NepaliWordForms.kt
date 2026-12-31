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

import org.akshar.linguistics.morph.NepaliMorphology

/**
 * Answers one question for every consumer that wants to leave correct Nepali alone: is this
 * Devanagari token a word of the lexicon or a regular inflection of one?
 *
 * Lexicon headwords and the user's personal words are known as they are; everything else is decided
 * by [NepaliMorphology]. This object is tolerant on purpose: it also knows spellings that a later
 * stage repairs (`हरु`, `र्यो`) and words written together that [NepaliPadayog] separates, so that
 * no correction mistakes them for a different word.
 */
object NepaliWordForms {

    /** How well a token is supported by the lexicon and the grammar. */
    enum class Support {
        /** Neither a headword nor an analysable inflection. */
        NONE,

        /** A regular inflection or derivation of a headword. */
        INFLECTED,

        /** A lexicon headword or a personal word. */
        HEADWORD,
    }

    class Info(
        val support: Support,
        /**
         * The headword behind the token: itself, the noun stem, or the verb infinitive. `null` for
         * compounds and derivations made by rule (`महाविहार`): they are words to leave alone, but no
         * evidence that an unknown word should be corrected into one.
         */
        val lemma: String?,
        /** The analysis as a verb form, when there is one. */
        val verb: NepaliVerbForms.Analysis?,
    ) {
        val isKnown: Boolean get() = support != Support.NONE
    }

    private val UNKNOWN = Info(Support.NONE, null, null)

    /** Describes [word], which must be one canonical Devanagari token. */
    fun describe(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): Info {
        if (word.isEmpty()) return UNKNOWN
        val key = lookupKey(word)
        if (overlay != null && overlay.isBlocked(key)) return UNKNOWN
        val known = NepaliMorphology.recognise(key, lexicon, overlay, weakRoots = true)
        // A listed fragment or confirmed misspelling is not a word, and its record wins over any
        // reading the rules could give it.
        if (known.isListed && !known.isPersonal && !known.isKnown()) return UNKNOWN
        val verb = NepaliVerbForms.analyze(key, lexicon)
        if (known.isListed || known.isPersonal) return Info(Support.HEADWORD, key, verb)
        if (verb != null) return Info(Support.INFLECTED, verb.infinitive, verb)
        val form = known.analysis ?: known.weakAnalysis ?: return UNKNOWN
        return Info(Support.INFLECTED, form.root.takeUnless { form.isDerived }, null)
    }

    /** `true` when [word] is a headword, a personal word or a regular inflection. */
    fun isKnown(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): Boolean {
        if (word.isEmpty()) return false
        val key = lookupKey(word)
        if (overlay != null && overlay.isBlocked(key)) return false
        val known = NepaliMorphology.recognise(key, lexicon, overlay, weakRoots = true)
        if (known.isListed && !known.isPersonal && !known.isKnown()) return false
        if (known.isListed || known.isPersonal) return true
        if (known.analysis != null || known.weakAnalysis != null) return true
        return NepaliVerbForms.analyze(key, lexicon) != null
    }

    /**
     * `true` when [word] is known and the headword behind it belongs to the ranked core vocabulary
     * (not only to the unranked extended headword list) or to the user's personal words.
     */
    fun isCoreWord(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): Boolean {
        val info = describe(word, lexicon, overlay)
        val lemma = info.lemma ?: return false
        if (overlay?.isPersonalWord(lemma) == true) return true
        val entry = lexicon.entry(lemma)
        if (entry != null && !entry.isExtendedVocabulary) return true
        // An inflected form that is itself listed only in the extended list still belongs to the
        // core vocabulary when its verb or noun stem does (`वर्षभन्दा`, `गर्नुपर्‍यो`).
        val verbEntry = info.verb?.let { lexicon.entry(it.infinitive) }
        if (verbEntry != null && !verbEntry.isExtendedVocabulary) return true
        if (info.support != Support.HEADWORD) return false
        val stem = NepaliMorphology.analyze(lookupKey(word), lexicon, overlay)
            ?.takeUnless { it.isDerived }?.root ?: return false
        val stemEntry = lexicon.entry(stem)
        return stemEntry != null && !stemEntry.isExtendedVocabulary
    }

    /**
     * The token as it is looked up: joiners that only change the shape of a conjunct are removed,
     * the eyelash joiner (after `र्`) is kept because it distinguishes `गर्‍यो` from a reph.
     */
    fun lookupKey(word: String): String {
        var needsCopy = false
        for (i in word.indices) {
            val c = word[i]
            if ((c == DevanagariScript.ZWJ || c == DevanagariScript.ZWNJ) && !isEyelashJoiner(word, i)) {
                needsCopy = true
                break
            }
        }
        if (!needsCopy) return word
        val sb = StringBuilder(word.length)
        for (i in word.indices) {
            val c = word[i]
            if ((c == DevanagariScript.ZWJ || c == DevanagariScript.ZWNJ) && !isEyelashJoiner(word, i)) continue
            sb.append(c)
        }
        return sb.toString()
    }

    private fun isEyelashJoiner(word: String, index: Int): Boolean =
        word[index] == DevanagariScript.ZWJ && index >= 2 &&
            word[index - 1] == DevanagariScript.VIRAMA && word[index - 2] == DevanagariScript.LETTER_RA

    /** Case markers and postpositions that are written joined to the word before them. */
    val POSTPOSITIONS: List<String> = listOf(
        "ले", "लाई", "को", "का", "की", "कै", "मा", "मै", "बाट", "बाटै", "देखि", "सँग", "सँगै", "सित", "सम्म", "सम्मै",
        "तिर", "तिरै", "तर्फ", "पट्टि", "भित्र", "भित्रै", "बाहिर", "माथि", "मुनि", "तल", "अघि", "अगाडि", "पछि",
        "पछाडि",
        "नजिक", "वरिपरि", "भरि", "भर", "बिना", "विना", "सहित", "समेत", "बाहेक", "जस्तो", "जस्तै", "जस्ता", "जस्ती",
        "झैँ", "भन्दा", "प्रति", "द्वारा", "लागि", "निम्ति", "अनुसार", "अन्तर्गत", "बमोजिम", "सम्बन्धी", "विरुद्ध",
        "बारे", "बीच", "बिच", "मध्ये", "मार्फत", "लगायत", "सरह", "उपर",
    ).sortedByDescending { it.length }

    /** `true` for a token made of digits (Devanagari or ASCII) with optional separators. */
    fun isNumber(word: String): Boolean {
        if (word.isEmpty()) return false
        var digits = 0
        for (c in word) {
            when {
                c in '0'..'9' || DevanagariScript.isNepaliDigit(c) -> digits++
                c == '.' || c == ',' || c == ':' || c == '/' || c == '-' -> Unit
                else -> return false
            }
        }
        return digits > 0
    }

    /** Number of consonants and independent vowels in [word]. */
    fun baseLetters(word: String): Int {
        var n = 0
        for (c in word) if (DevanagariScript.isConsonant(c) || DevanagariScript.isIndependentVowel(c)) n++
        return n
    }

    /** `true` when every character of [word] is Devanagari (letters, signs, joiners). */
    fun isDevanagariWord(word: String): Boolean {
        if (word.isEmpty()) return false
        for (c in word) {
            val ok = (c in '\u0900'..'\u0963') || (c in '\u0971'..'\u097F') || DevanagariScript.isJoiner(c)
            if (!ok) return false
        }
        return true
    }
}

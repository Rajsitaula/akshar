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
 * Answers one question for every consumer that wants to leave correct Nepali alone: is this
 * Devanagari token a word of the lexicon or a regular inflection of one?
 *
 * Three sources are combined: lexicon headwords (and the user's personal words), the verb
 * paradigm of [NepaliVerbForms], and nominal morphology (plural, case markers, postpositions and
 * their chains, the emphatic `ै`, gender and number of `ो` adjectives, a few productive
 * derivations). The existing [NepaliMorphologyEngine] decomposition is consulted as well, so a
 * form it accepts is never rejected here.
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
        /** The headword behind the token: itself, the noun stem, or the verb infinitive. */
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
        val verb = NepaliVerbForms.analyze(key, lexicon)
        if (key in lexicon || overlay?.isPersonalWord(key) == true) return Info(Support.HEADWORD, key, verb)
        if (verb != null) return Info(Support.INFLECTED, verb.infinitive, verb)
        val stem = nominalStem(key, lexicon, overlay, depth = 0)
        if (stem != null) return Info(Support.INFLECTED, stem, null)
        val legacy = NepaliMorphologyEngine.decomposeDevanagari(key, lexicon)
        if (legacy != null) return Info(Support.INFLECTED, legacy.first.takeIf { it in lexicon }, null)
        return UNKNOWN
    }

    /** `true` when [word] is a headword, a personal word or a regular inflection. */
    fun isKnown(word: String, lexicon: NepaliCoreLexicon, overlay: UserLexiconOverlay? = null): Boolean =
        describe(word, lexicon, overlay).isKnown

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
        val stem = nominalStem(lookupKey(word), lexicon, overlay, depth = 0) ?: return false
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

    private val OTHER_SUFFIXES: List<String> = listOf(
        "हरू", "हरु", "जी", "ज्यू", "वटा", "वटी", "ओटा", "जना", "पटक", "चोटि", "थरी",
    )

    private val NOMINAL_SUFFIXES: List<String> = (POSTPOSITIONS + OTHER_SUFFIXES).sortedByDescending { it.length }

    private val DERIVATIONAL_SUFFIXES: List<String> = listOf("ता", "पन")

    private const val MAX_SUFFIX_LAYERS = 3

    /**
     * Strips up to [MAX_SUFFIX_LAYERS] nominal suffixes from the right and returns the headword that
     * remains, or `null`. Participles and infinitives count as stems (`गरेकोमा`, `जानेहरूलाई`).
     */
    private fun nominalStem(
        word: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
        depth: Int,
    ): String? {
        if (depth > 0) {
            if (word in lexicon || overlay?.isPersonalWord(word) == true) return word
            if (isNumber(word)) return word
            val verb = NepaliVerbForms.analyze(word, lexicon)
            if (verb != null && verb.finiteness != NepaliVerbForms.Finiteness.FINITE) return verb.infinitive
        }
        if (baseLetters(word) < 2 && !isNumber(word)) return null
        if (depth < MAX_SUFFIX_LAYERS) {
            for (suffix in NOMINAL_SUFFIXES) {
                if (word.length <= suffix.length || !word.endsWith(suffix)) continue
                val rest = word.substring(0, word.length - suffix.length)
                val stem = nominalStem(rest, lexicon, overlay, depth + 1)
                if (stem != null) return stem
            }
        }
        // The emphatic ै and the number and gender forms of ो words: घरै, आफ्नै, राम्रा, सानी.
        val last = word[word.length - 1]
        if (word.length >= 3 && (last == 'ै' || last == 'ा' || last == 'ी')) {
            val base = word.substring(0, word.length - 1)
            if ((base + "ो") in lexicon) return base + "ो"
            if (last == 'ै' && DevanagariScript.isConsonant(base[base.length - 1]) && base in lexicon) return base
        }
        if (depth == 0) {
            for (suffix in DERIVATIONAL_SUFFIXES) {
                if (word.length <= suffix.length + 2 || !word.endsWith(suffix)) continue
                val rest = word.substring(0, word.length - suffix.length)
                if (baseLetters(rest) >= 3 && rest in lexicon) return rest
            }
            // Ordinals and "many" forms of numerals: पाँचौँ, सयौँ, हजारौं.
            if (word.length >= 4 && (word.endsWith("ौँ") || word.endsWith("ौं"))) {
                val rest = word.substring(0, word.length - 2)
                if (rest in lexicon && NepaliVerbForms.analyze(word, lexicon) == null) return rest
            }
        }
        return null
    }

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

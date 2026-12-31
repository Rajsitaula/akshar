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
import org.akshar.linguistics.morph.Spelling

/**
 * Rule-driven Nepali morphological decomposition and inflection engine for both Devanagari and
 * Romanized input.
 *
 * Handles:
 * - Single and chained nominal postpositions (vibhakti: `-ko`, `-le`, `-lai`, `-ma`, `-bata`,
 *   `-sanga`, `-haru`, `-harulai`, `-haruko`, `-harule`, `-haruma`, `-harubata`, `-harusanga`,
 *   `-samma`, `-tira`, `-pachhi`/`-paxi`, `-aghi`, `-mathi`, `-tala`, `-bhitra`, `-bahira`,
 *   `-jasto`/`-jastai`, `-bhanda`, `-lagi`, `-dwara`, `-prati`, `-nai`, etc.).
 * - Productive Nepali verb stem + inflectional suffixes (`-nuhunchha`/`-nuhunxa`, `-nuhos`,
 *   `-nubhayo`, `-nuparxa`, `-chhu`/`-xu`, `-chha`/`-xa`, `-chhan`/`-xan`, `-chhau`/`-xau`,
 *   `-chhin`/`-xin`, `-dai`, `-eko`/`-eki`/`-eka`, `-era`, `-epachhi`/`-epaxi`, `-daina`,
 *   `-dainan`, `-thyo`/`-thiyo`, `-yo`, `-en`, `-nu`, `-ne`, etc.) with proper Nepali orthography
 *   (halanta attachment, vowel-sign fusion, nasalization, and eyelash-ra on `र्`-stems).
 */
object NepaliMorphologyEngine {

    private enum class VerbKind {
        NU_FAMILY,
        CONSONANT_ATTACH,
        E_VOWEL,
        I_COMPOUND,
        AU_VOWEL,
        PAST_Y,
    }

    private class NominalSuffix(
        val devanagari: String,
        val romanVariants: List<String>,
        val allowedOnMa: Boolean = false,
    )

    private class VerbSuffix(
        val devanagari: String,
        val kind: VerbKind,
        val romanVariants: List<String>,
        val minStemLength: Int = 2,
        val requireExactStem: Boolean = false,
    )

    private const val VIRAMA: Char = DevanagariScript.VIRAMA
    private const val CANDRABINDU: Char = DevanagariScript.CANDRABINDU
    private const val ZWJ: Char = DevanagariScript.ZWJ
    private const val MATRA_E: Char = DevanagariScript.VOWEL_SIGN_E
    private const val MATRA_I: Char = DevanagariScript.VOWEL_SIGN_I
    private const val MATRA_AU: Char = DevanagariScript.VOWEL_SIGN_AU

    /**
     * Common English loanword stems in Nepali-English typing when directly suffixed with a
     * Nepali nominal postposition (e.g. `schoolbata` -> `स्कुलबाट`, `officema` -> `अफिसमा`).
     * Never used for standalone English tokens.
     */
    private val LOANWORD_NOMINAL_STEMS: Map<String, String> = mapOf(
        "school" to "स्कुल",
        "college" to "कलेज",
        "office" to "अफिस",
        "hospital" to "अस्पताल",
        "hotel" to "होटल",
        "bank" to "बैंक",
        "phone" to "फोन",
        "mobile" to "मोबाइल",
        "computer" to "कम्प्युटर",
        "ticket" to "टिकट",
        "bus" to "बस",
    )

    /** Ordered longest Devanagari suffix first so chained vibhakti match before simple ones. */
    private val NOMINAL_SUFFIXES: List<NominalSuffix> = listOf(
        NominalSuffix("हरूबाट", listOf("harubaata", "harubata")),
        NominalSuffix("हरूसँग", listOf("harusanga", "harusang")),
        NominalSuffix("हरूसित", listOf("harusita")),
        NominalSuffix("हरूसम्म", listOf("harusamma")),
        NominalSuffix("हरूलाई", listOf("harulaai", "harulai")),
        NominalSuffix("हरूको", listOf("haruko")),
        NominalSuffix("हरूकी", listOf("harukii", "haruki")),
        NominalSuffix("हरूका", listOf("harukaa", "haruka")),
        NominalSuffix("हरूले", listOf("harule")),
        NominalSuffix("हरूमा", listOf("harumaa", "haruma")),
        NominalSuffix("हरू", listOf("haru")),
        NominalSuffix("जस्तै", listOf("jastai"), allowedOnMa = true),
        NominalSuffix("जस्तो", listOf("jasto"), allowedOnMa = true),
        NominalSuffix("भन्दा", listOf("bhanda", "vanda"), allowedOnMa = true),
        NominalSuffix("द्वारा", listOf("dwaara", "dwara")),
        NominalSuffix("बाहिर", listOf("baahira", "bahira")),
        NominalSuffix("भित्र", listOf("bhitra", "vitra")),
        NominalSuffix("माथि", listOf("maathi", "mathi"), allowedOnMa = true),
        NominalSuffix("पछि", listOf("pachhi", "pachi", "paxi"), allowedOnMa = true),
        NominalSuffix("अघि", listOf("aghi"), allowedOnMa = true),
        NominalSuffix("बाट", listOf("baata", "bata"), allowedOnMa = true),
        NominalSuffix("सँग", listOf("sanga", "sang"), allowedOnMa = true),
        NominalSuffix("सित", listOf("sita"), allowedOnMa = true),
        NominalSuffix("सम्म", listOf("samma")),
        NominalSuffix("तिर", listOf("tira"), allowedOnMa = true),
        NominalSuffix("तल", listOf("tala")),
        NominalSuffix("लागि", listOf("laagi", "lagi")),
        NominalSuffix("प्रति", listOf("prati"), allowedOnMa = true),
        NominalSuffix("लाई", listOf("laai", "lai")),
        NominalSuffix("को", listOf("ko")),
        NominalSuffix("की", listOf("kii", "ki")),
        NominalSuffix("का", listOf("kaa", "ka")),
        NominalSuffix("ले", listOf("le")),
        NominalSuffix("मा", listOf("maa", "ma"), allowedOnMa = true),
        NominalSuffix("नै", listOf("nai"), allowedOnMa = true),
    )

    private val ROMAN_NOMINAL_SUFFIXES: List<Pair<String, NominalSuffix>> = NOMINAL_SUFFIXES
        .flatMap { suf -> suf.romanVariants.map { it to suf } }
        .sortedByDescending { it.first.length }

    /** Ordered longest Devanagari suffix first. */
    private val VERB_SUFFIXES: List<VerbSuffix> = listOf(
        VerbSuffix("इदिनुहोस्", VerbKind.I_COMPOUND, listOf("idinuhosh", "idinuhos")),
        VerbSuffix("इदिन्छु", VerbKind.I_COMPOUND, listOf("idinchhu", "idinchu", "idinxu")),
        VerbSuffix("इदिन्छ", VerbKind.I_COMPOUND, listOf("idinchha", "idincha", "idinxa")),
        VerbSuffix("इदिनुस्", VerbKind.I_COMPOUND, listOf("idinus")),
        VerbSuffix("इदिनु", VerbKind.I_COMPOUND, listOf("idinu")),
        VerbSuffix("इदेऊ", VerbKind.I_COMPOUND, listOf("ideu")),
        VerbSuffix("इदियो", VerbKind.I_COMPOUND, listOf("idiyo")),
        VerbSuffix("इरहन्छु", VerbKind.I_COMPOUND, listOf("irahanchhu", "irahanchu", "irahanxu")),
        VerbSuffix("इरहन्छ", VerbKind.I_COMPOUND, listOf("irahanchha", "irahancha", "irahanxa")),
        VerbSuffix("इरहेको", VerbKind.I_COMPOUND, listOf("iraheko")),
        VerbSuffix("इरहेकी", VerbKind.I_COMPOUND, listOf("iraheki")),
        VerbSuffix("इरहेका", VerbKind.I_COMPOUND, listOf("iraheka")),
        VerbSuffix("औंला", VerbKind.AU_VOWEL, listOf("aunla", "aula", "amla")),
        VerbSuffix("नुहुन्छ", VerbKind.NU_FAMILY, listOf("nuhunchha", "nuhuncha", "nuhunxa")),
        VerbSuffix("नुपर्छ", VerbKind.NU_FAMILY, listOf("nuparchha", "nuparcha", "nuparxa")),
        VerbSuffix("नुपर्ने", VerbKind.NU_FAMILY, listOf("nuparne")),
        VerbSuffix("नुभयो", VerbKind.NU_FAMILY, listOf("nubhayo", "nuvayo")),
        VerbSuffix("नुहोस्", VerbKind.NU_FAMILY, listOf("nuhosh", "nuhos")),
        VerbSuffix("नुस्", VerbKind.NU_FAMILY, listOf("nus")),
        VerbSuffix("नेछौं", VerbKind.NU_FAMILY, listOf("nechhaun", "nechaun", "nexaun")),
        VerbSuffix("नेछन्", VerbKind.NU_FAMILY, listOf("nechhan", "nechan", "nexan")),
        VerbSuffix("नेछु", VerbKind.NU_FAMILY, listOf("nechhu", "nechu", "nexu")),
        VerbSuffix("नेछ", VerbKind.NU_FAMILY, listOf("nechha", "necha", "nexa")),
        VerbSuffix("दैछन्", VerbKind.CONSONANT_ATTACH, listOf("daichhan", "daichan", "daixan")),
        VerbSuffix("दैछु", VerbKind.CONSONANT_ATTACH, listOf("daichhu", "daichu", "daixu")),
        VerbSuffix("दैछ", VerbKind.CONSONANT_ATTACH, listOf("daichha", "daicha", "daixa")),
        VerbSuffix("दैनन्", VerbKind.CONSONANT_ATTACH, listOf("dainan")),
        VerbSuffix("दैन", VerbKind.CONSONANT_ATTACH, listOf("daina")),
        VerbSuffix("दिनँ", VerbKind.CONSONANT_ATTACH, listOf("dina")),
        VerbSuffix("थियो", VerbKind.CONSONANT_ATTACH, listOf("thiyo")),
        VerbSuffix("थ्यो", VerbKind.CONSONANT_ATTACH, listOf("thyo")),
        VerbSuffix("छौं", VerbKind.CONSONANT_ATTACH, listOf("chhaun", "chaun", "xaun")),
        VerbSuffix("छन्", VerbKind.CONSONANT_ATTACH, listOf("chhan", "chan", "xan")),
        VerbSuffix("छौ", VerbKind.CONSONANT_ATTACH, listOf("chhau", "chau", "xau")),
        VerbSuffix("छिन्", VerbKind.CONSONANT_ATTACH, listOf("chhin", "chin", "xin")),
        VerbSuffix("छु", VerbKind.CONSONANT_ATTACH, listOf("chhu", "chu", "xu")),
        VerbSuffix("छ", VerbKind.CONSONANT_ATTACH, listOf("chha", "cha", "xa")),
        VerbSuffix("दै", VerbKind.CONSONANT_ATTACH, listOf("dai")),
        VerbSuffix("दा", VerbKind.CONSONANT_ATTACH, listOf("daa", "da"), minStemLength = 3),
        VerbSuffix("एपछि", VerbKind.E_VOWEL, listOf("yepachhi", "epachhi", "yepachi", "epachi", "yepaxi", "epaxi")),
        VerbSuffix("एकाले", VerbKind.E_VOWEL, listOf("yekale", "ekale")),
        VerbSuffix("एको", VerbKind.E_VOWEL, listOf("yeko", "eko")),
        VerbSuffix("एकी", VerbKind.E_VOWEL, listOf("yeki", "eki")),
        VerbSuffix("एका", VerbKind.E_VOWEL, listOf("yeka", "eka")),
        VerbSuffix("एर", VerbKind.E_VOWEL, listOf("yera", "era")),
        VerbSuffix("एन", VerbKind.E_VOWEL, listOf("yena", "ena")),
        VerbSuffix("एँ", VerbKind.E_VOWEL, listOf("yen", "en")),
        VerbSuffix("ए", VerbKind.E_VOWEL, listOf("ye", "e"), minStemLength = 3, requireExactStem = true),
        VerbSuffix("यौं", VerbKind.PAST_Y, listOf("yaun")),
        VerbSuffix("यौ", VerbKind.PAST_Y, listOf("yau")),
        VerbSuffix("यो", VerbKind.PAST_Y, listOf("yo")),
        VerbSuffix("नु", VerbKind.NU_FAMILY, listOf("nu"), minStemLength = 3),
        VerbSuffix("ने", VerbKind.NU_FAMILY, listOf("ne"), minStemLength = 3),
    )

    private val ROMAN_VERB_SUFFIXES: List<Pair<String, VerbSuffix>> = VERB_SUFFIXES
        .flatMap { suf -> suf.romanVariants.map { it to suf } }
        .sortedByDescending { it.first.length }

    /** Function words / postpositions / copulas that should never act as inflected noun stems. */
    private val NON_NOMINAL_STEMS: Set<String> = setOf(
        "पनि", "अनि", "तर", "किन", "भने", "यदि", "कि", "वा", "र", "त", "न", "ल", "नि", "नै",
        "छ", "छन्", "छु", "छौ", "छौं", "छिन्", "छैन", "हुन्छ", "थियो", "थिए", "भयो", "हो", "होइन", "हैन",
        "पर्छ", "को", "का", "की", "मा", "ले", "लाई", "बाट", "सँग", "हरु", "हरू", "माफ",
    )

    /** Nouns/adjectives ending in `्न` or `उन` that are not Nepali verb infinitives. */
    private val NON_VERB_INFINITIVES: Set<String> = setOf(
        "प्रश्न", "साउन", "रत्न", "यत्न", "प्रयत्न", "विघ्न", "मग्न", "लग्न",
    )

    /**
     * Returns `true` when [word] is a valid morphologically inflected Devanagari form (noun/proper
     * noun + vibhakti or known verb stem + inflectional suffix) backed by [lexicon] or [overlay], or
     * a ranked headword.
     */
    fun isValidInflectedDevanagari(
        word: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
    ): Boolean {
        val w = DevanagariUnicodeComposer.normalizeDevanagari(word.trim())
        if (w.isEmpty() || !DevanagariUnicodeComposer.containsDevanagari(w)) return false
        val known = NepaliMorphology.recognise(w, lexicon, overlay, weakRoots = true, analyseListed = true)
        if (known.isPersonal) return true
        if (known.isListed) {
            // A fragment or a confirmed misspelling is not valid, whatever it looks like.
            if (!known.isKnown()) return false
            // A ranked headword needs no root: भेटौंला is valid even in a lexicon without भेट्नु. Words
            // of the extended list still have to be regular forms, which is what callers use this for.
            if ((known.flags and DictionaryRow.FLAG_EXTENDED_VOCABULARY) == 0) return true
        }
        // Two words written as one (गर्दैछ) are accepted: this answer keeps callers from "correcting"
        // what was typed into some other word. Confirmed mistakes (गर्यो) and accepted alternatives
        // (हरु) are not: the speech decoder asks this, and what it writes is the standard form. The
        // corrector asks NepaliAutocorrectEngine.isValidWord, which leaves हरु alone. A caller that wants
        // to reward good words rather than spare them should use NepaliMorphology.isRecognised.
        val reading = known.analysis ?: known.weakAnalysis
        return reading != null && reading.spelling <= Spelling.JOINED
    }

    /**
     * Splits a Devanagari inflected word into `(stem, suffix)` backed by [lexicon], or `null` when
     * no valid morphological split exists.
     */
    fun decomposeDevanagari(word: String, lexicon: NepaliCoreLexicon): Pair<String, String>? {
        val w = DevanagariUnicodeComposer.normalizeDevanagari(word.trim())
        if (w.isEmpty() || !DevanagariUnicodeComposer.containsDevanagari(w)) return null
        return decomposeDevanagariInternal(w, lexicon, overlay = null)
    }

    /**
     * Decomposes a lowercase Romanized Nepali token into `(inflectedDevanagari, score)` candidates
     * with scores in `(0.0, 1.0]`, best first.
     */
    fun decomposeRomanizedInflection(
        lowerLatin: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
    ): List<Pair<String, Double>> {
        val lower = lowerLatin.trim().lowercase()
        val direct = decomposeRomanized(lower, lexicon, overlay)
        if (direct.isNotEmpty()) return direct
        // Endings typed with every long vowel doubled (`gharaharuulaaii`): the endings are listed
        // with single vowels, and the stem is found through the Romanized index either way.
        val single = NepaliPhonetics.singleVowelRoman(lower)
        return if (single == lower) direct else decomposeRomanized(single, lexicon, overlay)
    }

    private fun decomposeRomanized(
        lower: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): List<Pair<String, Double>> {
        if (lower.length < 4) return emptyList()

        val best = LinkedHashMap<String, Double>()
        fun offer(word: String, score: Double) {
            val normalized = DevanagariUnicodeComposer.normalizeDevanagari(word)
            val old = best[normalized]
            if (old == null || score > old) best[normalized] = score
        }

        // 1. Nominal stem + postposition (vibhakti) decomposition.
        for ((romanSuf, suf) in ROMAN_NOMINAL_SUFFIXES) {
            if (!lower.endsWith(romanSuf)) continue
            val stemLatin = lower.substring(0, lower.length - romanSuf.length)
            val minLen = if (stemLatin == "ma" && suf.allowedOnMa) 2 else 3
            if (stemLatin.length < minLen) continue

            val loanStem = LOANWORD_NOMINAL_STEMS[stemLatin]
            if (loanStem != null && lexicon.isRecognized(loanStem)) {
                val freq = lexicon.frequencyOf(loanStem).coerceAtLeast(350)
                offer(loanStem + suf.devanagari, scoreCandidate(1.0, freq, exactStem = true, romanSuf.length))
            }
            for (m in lexicon.lookupRomanized(stemLatin)) {
                if (m.quality < MIN_STEM_QUALITY) continue
                val stemDeva = m.entry.word
                if (!isValidNominalStem(stemDeva, suf)) continue
                val exact = m.isExact
                val score = scoreCandidate(m.quality, m.entry.frequency, exact, romanSuf.length)
                offer(stemDeva + suf.devanagari, score)
            }
            if (overlay != null) {
                for ((p, q) in overlay.personalWordsMatchingRoman(stemLatin)) {
                    if (q < MIN_STEM_QUALITY) continue
                    if (!isValidNominalStem(p.word, suf)) continue
                    val score = scoreCandidate(q, p.frequency, q >= 1.0, romanSuf.length)
                    offer(p.word + suf.devanagari, score)
                }
            }
        }

        // 2. Verb stem + inflectional suffix decomposition.
        for ((romanSuf, suf) in ROMAN_VERB_SUFFIXES) {
            if (!lower.endsWith(romanSuf)) continue
            val stemLatin = lower.substring(0, lower.length - romanSuf.length)
            if (stemLatin.length < suf.minStemLength) continue

            val probes = verbInfinitiveProbes(stemLatin, suf)
            for (probe in probes) {
                for (m in lexicon.lookupRomanized(probe)) {
                    val minQ = if (suf.requireExactStem) 1.0 else MIN_STEM_QUALITY
                    if (m.quality < minQ) continue
                    if (!isVerbInfinitive(m.entry.word)) continue
                    val fidelity = stemPhoneticFidelity(probe, m)
                    if (probe.length >= 4 && fidelity < MIN_STEM_FIDELITY && !dropsOnlyAspiration(probe, m)) continue
                    val fused = fuseVerbInflection(m.entry.word, suf) ?: continue
                    val exact = m.isExact
                    val effectiveQuality = minOf(m.quality, fidelity)
                    val score = scoreCandidate(effectiveQuality, m.entry.frequency, exact, romanSuf.length)
                    offer(fused, score)
                }
            }
        }

        if (best.isEmpty()) return emptyList()
        return best.entries
            .sortedWith(
                Comparator { a, b ->
                    val vCmp = b.value.compareTo(a.value)
                    if (vCmp != 0) vCmp else a.key.compareTo(b.key)
                },
            )
            .take(MAX_DECOMPOSITIONS)
            .map { it.key to it.value }
    }

    /**
     * Architecture A opt-in extended morphological decomposition adding:
     * - Additional chained nominal postpositions (`-harumadhye`, `-harumadhyeka`, `-harumathi`,
     *   `-harudwara`, `-madhye`, `-dekhi`, `-bare`, `-barema`, `-pachhika`, `-pachhiko`)
     * - Negative verb prefix `na-` (`nagarne` -> `नगर्ने`, `nabhaeko` -> `नभएको`,
     *   `nakhanele` -> `नखानेले`, `nalagesamma` -> `नलागेसम्म`)
     * - Missing honorific/negative/participle verb endings (`-dainau`, `-nubhaeko`/`-nubhayeko`,
     *   `-nupareko`, `-nuparekoma`, `-ekoma`, `-ekole`, `-ekale`)
     * - Common Nepali demonym suffix `-eli` (`pokhareli` -> `पोखरेली`)
     */
    internal fun decomposeEnhancedRomanizedInflection(
        lowerLatin: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay? = null,
        curatedStems: ((String) -> List<String>?)? = null,
    ): List<Pair<String, Double>> {
        val lower = lowerLatin.trim().lowercase()
        if (lower.length < 5) return emptyList()
        val best = LinkedHashMap<String, Double>()
        fun offer(word: String, score: Double) {
            val normalized = DevanagariUnicodeComposer.normalizeDevanagari(word)
            val old = best[normalized]
            if (old == null || score > old) best[normalized] = score
        }

        // 1. Extended chained nominal postpositions
        for ((romanSuf, devSuf) in ENHANCED_NOMINAL_SUFFIXES) {
            if (!lower.endsWith(romanSuf)) continue
            val stemLatin = lower.substring(0, lower.length - romanSuf.length)
            if (stemLatin.length < 3) continue
            for (m in lexicon.lookupRomanized(stemLatin)) {
                if (m.quality < MIN_STEM_QUALITY) continue
                val stemDeva = m.entry.word
                if (stemDeva in NON_NOMINAL_STEMS || baseLetterCount(stemDeva) < 2) continue
                val exact = m.isExact
                val score = scoreCandidate(m.quality, m.entry.frequency, exact, romanSuf.length)
                offer(stemDeva + devSuf, score)
            }
            if (overlay != null) {
                for ((p, q) in overlay.personalWordsMatchingRoman(stemLatin)) {
                    if (q < MIN_STEM_QUALITY || baseLetterCount(p.word) < 2) continue
                    offer(p.word + devSuf, scoreCandidate(q, p.frequency, q >= 1.0, romanSuf.length))
                }
            }
        }

        // 2. Extended verb suffixes (-dainau, -nubhaeko, -nuparekoma, -ekoma, -ekole, ...)
        for ((romanSuf, suf) in ENHANCED_ROMAN_VERB_SUFFIXES) {
            if (!lower.endsWith(romanSuf)) continue
            val stemLatin = lower.substring(0, lower.length - romanSuf.length)
            if (stemLatin.length < suf.minStemLength) continue
            for (probe in verbInfinitiveProbes(stemLatin, suf)) {
                for (m in lexicon.lookupRomanized(probe)) {
                    if (m.quality < MIN_STEM_QUALITY || !isVerbInfinitive(m.entry.word)) continue
                    val fidelity = stemPhoneticFidelity(probe, m)
                    if (probe.length >= 4 && fidelity < MIN_STEM_FIDELITY && !dropsOnlyAspiration(probe, m)) continue
                    val fused = fuseVerbInflection(m.entry.word, suf) ?: continue
                    val exact = m.isExact
                    val effectiveQuality = minOf(m.quality, fidelity)
                    offer(fused, scoreCandidate(effectiveQuality, m.entry.frequency, exact, romanSuf.length))
                }
            }
        }

        // 3. Negative verb prefix `na-` + verb inflection (optionally followed by a postposition)
        // e.g. `nagarne` -> `नगर्ने`, `nabhaeko` -> `नभएको`, `nakhanele` -> `नखानेले`, `nalagesamma` -> `नलागेसम्म`
        if (lower.startsWith("na") && lower.length >= 6) {
            val rest = lower.substring(2)
            // Direct lookup of positive verb form (e.g. `garne` -> `गर्ने`, `bhaeko` -> `भएको`)
            for (m in lexicon.lookupRomanized(rest)) {
                if (m.quality < 0.94) continue
                val posWord = m.entry.word
                if (looksLikeNepaliVerbForm(posWord)) {
                    val exact = m.isExact
                    val score = scoreCandidate(m.quality, m.entry.frequency, exact, 3)
                    offer("न" + posWord, score)
                }
            }
            // Morphological positive verb decomposition (e.g. `khane` -> `खाने`, `lage` -> `लागे`)
            for ((posVerb, q) in decomposeRomanizedInflection(rest, lexicon, overlay)) {
                if (looksLikeNepaliVerbForm(posVerb)) {
                    offer("न" + posVerb, (q - 0.04).coerceAtLeast(0.05))
                }
            }
            // Negative verb + nominal postposition (e.g. `na` + `khane` + `le` -> `नखानेले`, `na` + `lage` + `samma` -> `नलागेसम्म`)
            for ((romanSuf, suf) in ROMAN_NOMINAL_SUFFIXES) {
                if (!rest.endsWith(romanSuf)) continue
                val innerVerb = rest.substring(0, rest.length - romanSuf.length)
                if (innerVerb.length < 3) continue
                for (m in lexicon.lookupRomanized(innerVerb)) {
                    if (m.quality < 0.95) continue
                    if (looksLikeNepaliVerbForm(m.entry.word)) {
                        val exact = m.isExact
                        offer("न" + m.entry.word + suf.devanagari, scoreCandidate(m.quality, m.entry.frequency, exact, romanSuf.length + 2))
                    }
                }
                for ((posVerb, q) in decomposeRomanizedInflection(innerVerb, lexicon, overlay)) {
                    if (looksLikeNepaliVerbForm(posVerb)) {
                        offer("न" + posVerb + suf.devanagari, (q - 0.03).coerceAtLeast(0.05))
                    }
                }
            }
        }

        // 4. Demonym / adjectival `-eli` on place stems ending in `a`/`ara` (e.g. `pokhareli` -> `पोखरेली`)
        if (lower.endsWith("eli") && lower.length >= 6) {
            val baseStem = lower.substring(0, lower.length - 3)
            for (probe in listOf(baseStem + "a", baseStem)) {
                for (m in lexicon.lookupRomanized(probe)) {
                    if (m.quality < 0.94 || m.entry.word.length < 3) continue
                    val w = m.entry.word
                    val stripped = if (w.endsWith("ा")) w.dropLast(1) else w
                    if (DevanagariScript.isConsonant(stripped.last())) {
                        offer(stripped + "ेली", scoreCandidate(m.quality, m.entry.frequency, m.autoExact, 3))
                    }
                }
            }
        }

        // 5. Curated direct-alias noun stems + nominal postposition (e.g. `rajniti` + `le` -> `राजनीतिले`)
        //    so curated vocabulary missing from the core lexicon still inflects like lexicon nouns.
        if (curatedStems != null) {
            for ((romanSuf, suf) in ROMAN_NOMINAL_SUFFIXES) {
                if (!lower.endsWith(romanSuf)) continue
                val stemLatin = lower.substring(0, lower.length - romanSuf.length)
                if (stemLatin.length < 3) continue
                val stems = curatedStems(stemLatin) ?: continue
                stems.forEachIndexed { idx, stemDeva ->
                    if (stemDeva in NON_NOMINAL_STEMS || baseLetterCount(stemDeva) < 2) return@forEachIndexed
                    if (stemDeva.endsWith(VIRAMA)) return@forEachIndexed
                    val score = scoreCandidate(1.0, CURATED_STEM_FREQUENCY, idx == 0, romanSuf.length) - 0.05 * idx
                    offer(stemDeva + suf.devanagari, score)
                }
            }
        }

        if (best.isEmpty()) return emptyList()
        return best.entries
            .sortedWith(
                Comparator { a, b ->
                    val vCmp = b.value.compareTo(a.value)
                    if (vCmp != 0) vCmp else a.key.compareTo(b.key)
                },
            )
            .take(MAX_DECOMPOSITIONS)
            .map { it.key to it.value }
    }

    /** Nominal frequency assumed for curated direct-alias stems (no corpus count available). */
    private const val CURATED_STEM_FREQUENCY: Int = 200

    private fun looksLikeNepaliVerbForm(word: String): Boolean {
        if (word.length < 3) return false
        return VERB_FORM_ENDINGS.any { word.endsWith(it) }
    }

    private val VERB_FORM_ENDINGS: List<String> = listOf(
        "ने", "नु", "एको", "एकी", "एका", "ेर", "े", "ेको", "ेकी", "ेका", "ेपछि", "ेकाले",
        "छ", "छु", "छौ", "छौं", "छौँ", "छन्", "छिन्", "यो", "दै", "दा", "दिए", "दियो",
        "हुने", "भएको", "भएकी", "भएका", "लागे", "गरे", "खाने", "जाने", "आउने", "पाउने", "हुनु", "नुस्",
    )

    private val ENHANCED_NOMINAL_SUFFIXES: List<Pair<String, String>> = listOf(
        "harumadhyeka" to "हरूमध्येका",
        "harumadhyeko" to "हरूमध्येको",
        "harumadhye" to "हरूमध्ये",
        "harudwaara" to "हरूद्वारा",
        "harudwara" to "हरूद्वारा",
        "harumaathi" to "हरूमाथि",
        "harumathi" to "हरूमाथि",
        "harudekhi" to "हरूदेखि",
        "harubhitra" to "हरूभित्र",
        "harupachhi" to "हरूपछि",
        "harupaxi" to "हरूपछि",
        "madhyeka" to "मध्येका",
        "madhyeko" to "मध्येको",
        "madhye" to "मध्ये",
        "pachhika" to "पछिका",
        "pachhiko" to "पछिको",
        "pachhiki" to "पछिकी",
        "paxiko" to "पछिको",
        "barema" to "बारेमा",
        "baarema" to "बारेमा",
        "baare" to "बारे",
        "bare" to "बारे",
        "dekhi" to "देखि",
        "samma" to "सम्म",
        "bhitrako" to "भित्रको",
        "mathiko" to "माथिको",
    ).sortedByDescending { it.first.length }

    private val ENHANCED_VERB_SUFFIXES: List<VerbSuffix> = listOf(
        VerbSuffix("नुपरेकोमा", VerbKind.NU_FAMILY, listOf("nuparekoma", "nuparekomaa")),
        VerbSuffix("नुपरेको", VerbKind.NU_FAMILY, listOf("nupareko")),
        VerbSuffix("नुपरेका", VerbKind.NU_FAMILY, listOf("nupareka")),
        VerbSuffix("नुभएकोमा", VerbKind.NU_FAMILY, listOf("nubhayekoma", "nubhaekoma")),
        VerbSuffix("नुभएको", VerbKind.NU_FAMILY, listOf("nubhayeko", "nubhaeko", "nuvayeko", "nuvaeko")),
        VerbSuffix("नुभएकी", VerbKind.NU_FAMILY, listOf("nubhayeki", "nubhaeki")),
        VerbSuffix("नुभएका", VerbKind.NU_FAMILY, listOf("nubhayeka", "nubhaeka")),
        VerbSuffix("दैनौ", VerbKind.CONSONANT_ATTACH, listOf("dainau")),
        VerbSuffix("दैनौं", VerbKind.CONSONANT_ATTACH, listOf("dainaun")),
        VerbSuffix("एकोमा", VerbKind.E_VOWEL, listOf("yekoma", "ekoma", "yekomaa", "ekomaa")),
        VerbSuffix("एकोले", VerbKind.E_VOWEL, listOf("yekole", "ekole")),
        VerbSuffix("एकाले", VerbKind.E_VOWEL, listOf("yekale", "ekale")),
        VerbSuffix("एकै", VerbKind.E_VOWEL, listOf("yekai", "ekai")),
    )

    private val ENHANCED_ROMAN_VERB_SUFFIXES: List<Pair<String, VerbSuffix>> = ENHANCED_VERB_SUFFIXES
        .flatMap { suf -> suf.romanVariants.map { it to suf } }
        .sortedByDescending { it.first.length }

    // ---------------------------------------------------------------------------------------------
    // Devanagari decomposition internals

    private fun decomposeDevanagariInternal(
        w: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): Pair<String, String>? {
        val nominal = matchDevanagariNominalSuffix(w, lexicon, overlay)
        val verb = matchDevanagariVerbSuffixes(w, lexicon)
        return when {
            nominal == null -> verb
            verb == null -> nominal
            // Prefer the more specific (longer) suffix so verb participles like खाएको (खा + एको),
            // खाएपछि (खा + एपछि), गरेका (गर् + एका) and भएकाले (भ + एकाले) are not mis-split as
            // a finite verb form plus a shorter nominal postposition (e.g. खाए + को).
            verb.second.length > nominal.second.length -> verb
            else -> nominal
        }
    }

    private fun matchDevanagariNominalSuffix(
        w: String,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): Pair<String, String>? {
        // 1. Nominal postpositions (longest first); check chained `<postposition> + नै` before bare `नै`
        // so words like नेपालमानै decompose consistently to (नेपाल, मानै) even if नेपालमा is cached.
        for (suf in NOMINAL_SUFFIXES) {
            if (!w.endsWith(suf.devanagari) || w.length <= suf.devanagari.length) continue
            if (suf.devanagari == "नै") {
                val withoutNai = w.removeSuffix("नै")
                for (inner in NOMINAL_SUFFIXES) {
                    if (inner.devanagari == "नै") continue
                    if (!withoutNai.endsWith(inner.devanagari) || withoutNai.length <= inner.devanagari.length) continue
                    val stem = withoutNai.removeSuffix(inner.devanagari)
                    if (isKnownNominalStem(stem, inner, lexicon, overlay)) {
                        return stem to (inner.devanagari + "नै")
                    }
                }
            }
            val stem = w.removeSuffix(suf.devanagari)
            if (isKnownNominalStem(stem, suf, lexicon, overlay)) {
                return stem to suf.devanagari
            }
            val withVirama = stem + VIRAMA
            if (isKnownNominalStem(withVirama, suf, lexicon, overlay)) {
                return withVirama to suf.devanagari
            }
        }
        return null
    }

    private fun matchDevanagariVerbSuffixes(
        w: String,
        lexicon: NepaliCoreLexicon,
    ): Pair<String, String>? {
        // 2. Verb inflections (longest first).
        for (suf in VERB_SUFFIXES) {
            val matched = matchDevanagariVerbSuffix(w, suf, lexicon)
            if (matched != null) return matched
        }
        return null
    }

    private fun isKnownNominalStem(
        stem: String,
        suf: NominalSuffix,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay?,
    ): Boolean {
        if (!isValidNominalStem(stem, suf)) return false
        if (overlay != null && overlay.isBlocked(stem)) return false
        if (!lexicon.isRecognized(stem, overlay)) return false
        return overlay?.isPersonalWord(stem) == true || lexicon.mayBeRoot(stem, lexicon.flagsOf(stem))
    }

    private fun isValidNominalStem(stem: String, suf: NominalSuffix): Boolean {
        if (stem.isEmpty()) return false
        if (stem == "म") return suf.allowedOnMa
        if (stem in NON_NOMINAL_STEMS) return false
        return baseLetterCount(stem) >= 2
    }

    private fun matchDevanagariVerbSuffix(
        w: String,
        suf: VerbSuffix,
        lexicon: NepaliCoreLexicon,
    ): Pair<String, String>? {
        return when (suf.kind) {
            VerbKind.NU_FAMILY -> {
                if (!w.endsWith(suf.devanagari) || w.length <= suf.devanagari.length) return null
                val rawStem = w.removeSuffix(suf.devanagari)
                if (hasVerbInfinitiveForRawStem(rawStem, lexicon)) rawStem to suf.devanagari else null
            }

            VerbKind.CONSONANT_ATTACH -> {
                if (!w.endsWith(suf.devanagari) || w.length <= suf.devanagari.length) return null
                val rawStem = w.removeSuffix(suf.devanagari)
                if (hasVerbInfinitiveForRawStem(rawStem, lexicon)) return rawStem to suf.devanagari
                if (rawStem.endsWith(CANDRABINDU)) {
                    val base = rawStem.dropLast(1)
                    if (hasVerbInfinitiveForRawStem(base, lexicon)) return base to suf.devanagari
                }
                if (rawStem.endsWith("\u0928\u094D")) {
                    val base = rawStem.dropLast(2)
                    if (hasVerbInfinitiveForRawStem(base, lexicon)) return base to suf.devanagari
                }
                null
            }

            VerbKind.E_VOWEL -> {
                val tail = suf.devanagari.removePrefix("ए")
                val matraSuf = MATRA_E.toString() + tail
                // Consonant-final verb stem taking matra े (e.g. पढेको -> पढ् + एको).
                if (w.endsWith(matraSuf) && w.length > matraSuf.length) {
                    val base = w.removeSuffix(matraSuf)
                    if (suf.devanagari != "ए" || baseLetterCount(base) >= 2) {
                        val viramaStem = base + VIRAMA
                        if (hasVerbInfinitiveForRawStem(viramaStem, lexicon)) return viramaStem to suf.devanagari
                        if (hasVerbInfinitiveForRawStem(base, lexicon)) return base to suf.devanagari
                    }
                }
                // Vowel-final verb stem taking independent ए (e.g. खाएको -> खा + एको, आएको -> आ + एको).
                if (w.endsWith(suf.devanagari) && w.length > suf.devanagari.length) {
                    val rawStem = w.removeSuffix(suf.devanagari)
                    if (rawStem == "ग" && "जानु" in lexicon) return "ग" to suf.devanagari
                    if (rawStem == "भ" && "हुनु" in lexicon) return "भ" to suf.devanagari
                    if (hasVerbInfinitiveForRawStem(rawStem, lexicon) ||
                        hasVerbInfinitiveForRawStem(rawStem + "उ", lexicon)
                    ) {
                        return rawStem to suf.devanagari
                    }
                }
                null
            }

            VerbKind.I_COMPOUND -> {
                val tail = suf.devanagari.removePrefix("इ")
                val matraSuf = MATRA_I.toString() + tail
                if (w.endsWith(matraSuf) && w.length > matraSuf.length) {
                    val base = w.removeSuffix(matraSuf)
                    val viramaStem = base + VIRAMA
                    if (hasVerbInfinitiveForRawStem(viramaStem, lexicon)) return viramaStem to suf.devanagari
                    if (hasVerbInfinitiveForRawStem(base, lexicon)) return base to suf.devanagari
                }
                if (w.endsWith(suf.devanagari) && w.length > suf.devanagari.length) {
                    val rawStem = w.removeSuffix(suf.devanagari)
                    if (rawStem == "ग" && "जानु" in lexicon) return "ग" to suf.devanagari
                    if (rawStem == "भ" && "हुनु" in lexicon) return "भ" to suf.devanagari
                    if (hasVerbInfinitiveForRawStem(rawStem, lexicon) ||
                        hasVerbInfinitiveForRawStem(rawStem + "उ", lexicon)
                    ) {
                        return rawStem to suf.devanagari
                    }
                }
                null
            }

            VerbKind.AU_VOWEL -> {
                val tail = suf.devanagari.removePrefix("औ")
                val matraSuf = MATRA_AU.toString() + tail
                if (w.endsWith(matraSuf) && w.length > matraSuf.length) {
                    val base = w.removeSuffix(matraSuf)
                    val viramaStem = base + VIRAMA
                    if (hasVerbInfinitiveForRawStem(viramaStem, lexicon)) return viramaStem to suf.devanagari
                    if (hasVerbInfinitiveForRawStem(base, lexicon)) return base to suf.devanagari
                }
                if (w.endsWith(suf.devanagari) && w.length > suf.devanagari.length) {
                    val rawStem = w.removeSuffix(suf.devanagari)
                    if (hasVerbInfinitiveForRawStem(rawStem, lexicon) ||
                        hasVerbInfinitiveForRawStem(rawStem + "उ", lexicon)
                    ) {
                        return rawStem to suf.devanagari
                    }
                }
                null
            }

            VerbKind.PAST_Y -> {
                if (!w.endsWith(suf.devanagari) || w.length <= suf.devanagari.length) return null
                val rawStem = w.removeSuffix(suf.devanagari)
                val cleaned = if (rawStem.endsWith(ZWJ)) rawStem.dropLast(1) else rawStem
                if (cleaned == "ग" && "जानु" in lexicon) return "ग" to suf.devanagari
                if (cleaned == "भ" && "हुनु" in lexicon) return "भ" to suf.devanagari
                if (hasVerbInfinitiveForRawStem(cleaned, lexicon) ||
                    hasVerbInfinitiveForRawStem(cleaned + "उ", lexicon)
                ) {
                    return cleaned to suf.devanagari
                }
                null
            }
        }
    }

    private fun hasVerbInfinitiveForRawStem(rawStem: String, lexicon: NepaliCoreLexicon): Boolean {
        if (rawStem.isEmpty()) return false
        val nuForm = rawStem + "नु"
        if (nuForm in lexicon && isVerbInfinitive(nuForm)) return true
        val naForm = rawStem + "न"
        return naForm in lexicon && isVerbInfinitive(naForm)
    }

    private fun isVerbInfinitive(word: String): Boolean {
        if (word in NON_VERB_INFINITIVES || word.length < 3) return false
        return word.endsWith("नु") || word.endsWith("\u094D\u0928") || word.endsWith("\u0909\u0928")
    }

    // ---------------------------------------------------------------------------------------------
    // Romanized verb stem probing and Devanagari orthography fusion

    private fun verbInfinitiveProbes(stemLatin: String, suf: VerbSuffix): List<String> {
        val probes = ArrayList<String>(6)
        probes.add(stemLatin + "nu")
        probes.add(stemLatin + "na")
        val endsWithConsonant = stemLatin.isNotEmpty() && stemLatin.last() !in "aeiou"
        if (endsWithConsonant && stemLatin.length >= 2) {
            // Nepali consonant-cluster infinitives spell inherent schwa without virama before नु
            // (e.g. फर्कनु -> pharkanu, पर्खनु -> parkhanu, सम्झनु -> samjhanu, बिर्सनु -> birsanu).
            probes.add(stemLatin + "anu")
            probes.add(stemLatin + "ana")
        }
        when (suf.kind) {
            VerbKind.CONSONANT_ATTACH -> {
                if (stemLatin.endsWith("n") && stemLatin.length >= 3) {
                    probes.add(stemLatin.dropLast(1) + "nu")
                }
            }

            VerbKind.E_VOWEL, VerbKind.I_COMPOUND, VerbKind.PAST_Y -> {
                probes.add(stemLatin + "unu")
                if (stemLatin == "ga") probes.add("janu")
                if (stemLatin == "bha") probes.add("hunu")
            }

            VerbKind.AU_VOWEL -> {
                probes.add(stemLatin + "unu")
            }

            VerbKind.NU_FAMILY -> Unit
        }
        return probes
    }

    private fun stemPhoneticFidelity(probe: String, match: NepaliCoreLexicon.RomanMatch): Double {
        if (match.explicitAlias || match.listedSpelling) return 1.0
        val roman = match.romanization.ifEmpty { NepaliPhonetics.romanize(match.entry.word) }
        return NepaliPhonetics.phoneticFidelity(
            lowerLatin = probe,
            devanagariWord = match.entry.word,
            romanizedWord = roman,
            strictAspiration = true,
        )
    }

    /**
     * True when [probe] spells the romanization of [match] with the `h` of one or more aspirates
     * left out, such as `padnu` for पढ्नु (`padhnu`) or `bujnu` for बुझ्नु (`bujhnu`). Casual
     * Romanized Nepali drops that `h` all the time, so such stems stay as candidates instead of
     * failing [MIN_STEM_FIDELITY]. They still rank below exact spellings, because the score uses
     * the strict fidelity. The spellings are compared as typed, because the fine keys read `jn`
     * as ज्ञ.
     */
    private fun dropsOnlyAspiration(probe: String, match: NepaliCoreLexicon.RomanMatch): Boolean {
        val roman = match.romanization.ifEmpty { NepaliPhonetics.romanize(match.entry.word) }
        val typed = NepaliPhonetics.singleVowelRoman(probe)
        val target = NepaliPhonetics.singleVowelRoman(roman)
        var t = 0
        var dropped = false
        for (i in target.indices) {
            val c = target[i]
            if (t < typed.length && typed[t] == c) {
                t++
            } else if (c == 'h' && i > 0 && target[i - 1] in ASPIRATE_BASES) {
                dropped = true
            } else {
                return false
            }
        }
        return dropped && t == typed.length
    }

    private fun fuseVerbInflection(infinitive: String, suf: VerbSuffix): String? {
        val stem = when {
            infinitive.endsWith("नु") -> infinitive.removeSuffix("नु")
            infinitive.endsWith("न") -> infinitive.removeSuffix("न")
            else -> return null
        }
        if (stem.isEmpty()) return null
        return when (suf.kind) {
            VerbKind.NU_FAMILY -> stem + suf.devanagari

            VerbKind.CONSONANT_ATTACH -> when {
                stem.endsWith(VIRAMA) -> stem + suf.devanagari
                stem.endsWith('\u0909') -> stem + CANDRABINDU + suf.devanagari
                else -> if (suf.devanagari.startsWith("द")) {
                    stem + CANDRABINDU + suf.devanagari
                } else {
                    stem + "\u0928\u094D" + suf.devanagari
                }
            }

            VerbKind.E_VOWEL -> {
                val tail = suf.devanagari.removePrefix("ए")
                when {
                    stem == "जा" -> "ग" + suf.devanagari
                    stem == "हु" -> "भ" + suf.devanagari
                    stem.endsWith(VIRAMA) -> stem.dropLast(1) + MATRA_E + tail
                    stem.endsWith('\u0909') -> stem.dropLast(1) + suf.devanagari
                    DevanagariScript.isConsonant(stem.last()) -> stem + MATRA_E + tail
                    else -> stem + suf.devanagari
                }
            }

            VerbKind.I_COMPOUND -> {
                val tail = suf.devanagari.removePrefix("इ")
                when {
                    stem == "जा" -> "ग" + suf.devanagari
                    stem == "हु" -> "भ" + suf.devanagari
                    stem.endsWith(VIRAMA) -> stem.dropLast(1) + MATRA_I + tail
                    stem.endsWith('\u0909') -> stem.dropLast(1) + suf.devanagari
                    DevanagariScript.isConsonant(stem.last()) -> stem + MATRA_I + tail
                    else -> stem + suf.devanagari
                }
            }

            VerbKind.AU_VOWEL -> {
                val tail = suf.devanagari.removePrefix("औ")
                when {
                    stem.endsWith(VIRAMA) -> stem.dropLast(1) + MATRA_AU + tail
                    stem.endsWith('\u0909') -> stem.dropLast(1) + suf.devanagari
                    DevanagariScript.isConsonant(stem.last()) -> stem + MATRA_AU + tail
                    else -> stem + suf.devanagari
                }
            }

            VerbKind.PAST_Y -> when {
                stem == "जा" -> "ग" + suf.devanagari
                stem == "हु" -> "भ" + suf.devanagari
                stem.endsWith("\u0930\u094D") -> stem + ZWJ + suf.devanagari
                stem.endsWith(VIRAMA) -> stem + suf.devanagari
                stem.endsWith('\u0909') -> stem.dropLast(1) + suf.devanagari
                DevanagariScript.isConsonant(stem.last()) -> stem + VIRAMA + suf.devanagari
                else -> stem + suf.devanagari
            }
        }
    }

    private fun scoreCandidate(quality: Double, frequency: Int, exactStem: Boolean, suffixLen: Int): Double {
        val base = 0.52 * quality * quality + 0.24 * frequencyNorm(frequency)
        val exactBonus = if (exactStem) 0.14 else 0.0
        val suffixBonus = minOf(0.08, suffixLen * 0.012)
        return (base + exactBonus + suffixBonus).coerceIn(0.01, 0.98)
    }

    private fun baseLetterCount(word: String): Int =
        word.count { DevanagariScript.isConsonant(it) || DevanagariScript.isIndependentVowel(it) }

    private const val MIN_STEM_QUALITY = 0.9
    private const val MIN_STEM_FIDELITY = 0.78

    /** Letters whose aspirate spelling adds an `h` (`kh`, `gh`, `jh`, `th`, `dh`, `ph`, `bh`). */
    private const val ASPIRATE_BASES = "kgjtdpb"
    private const val MAX_DECOMPOSITIONS = 6
}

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

package org.akshar.linguistics.numbers

/**
 * The Nepali number words: the irregular cardinals 0 to 99, the scale words, the ordinals and the words for
 * fractions. This object is the only copy of these tables in the keyboard.
 *
 * Each row of [CARDINALS] lists the spelling the engine writes first and the spellings it also reads after
 * it. Reading is more tolerant still: [fold] removes the differences that never separate two number words
 * (short and long i and u, candrabindu, `ब` and `व`, `श` and `स`, `ठ्ठ` and `ट्ठ`), so `बिस`, `वीस` and
 * `बीस` are one word. The fold is used for number words only and is never applied to other text.
 *
 * A further spelling is added to a row only when it is attested in at least three independent source groups
 * of the vocabulary evidence and can be nothing but that number. `एक्कासी` (suddenly) and `सुन्न` (to hear) are
 * common words and are never read as 81 and 0. The table of candidates and their evidence is section 8 of
 * `docs/linguistics/NUMBERS.md`.
 */
object NepaliNumberWords {

    /** The words for 0 to 99. Index is the value; the first spelling of a row is the one written. */
    private val CARDINALS: Array<String> = arrayOf(
        "शून्य|सुन्ना|जिरो", "एक", "दुई", "तीन", "चार", "पाँच|पांच", "छ", "सात", "आठ", "नौ",
        "दश", "एघार|एघाह्र|एघार्ह", "बाह्र|बार्ह", "तेह्र|तेर्ह", "चौध", "पन्ध्र|पन्द्र", "सोह्र|सोर्ह",
        "सत्र|सत्ह्र|सत्र्ह", "अठार|अठाह्र|अठार्ह", "उन्नाइस",
        "बीस", "एक्काइस", "बाइस", "तेइस", "चौबीस", "पच्चीस", "छब्बीस", "सत्ताइस", "अट्ठाइस|अठाइस", "उनन्तीस|उनान्तीस",
        "तीस", "एकतीस|एकत्तीस", "बत्तीस", "तेत्तीस|तेतीस", "चौँतीस", "पैँतीस", "छत्तीस", "सैँतीस|सड्तीस",
        "अठतीस|अड्तीस|अठ्तीस|अठत्तीस", "उनन्चालीस|उनान्चालीस",
        "चालीस", "एकचालीस", "बयालीस|बैयालीस", "त्रिचालीस|तिरचालीस", "चवालीस|चौवालीस", "पैँतालीस", "छयालीस|छैयालीस",
        "सतचालीस|सड्चालीस", "अठचालीस|अड्चालीस", "उनन्चास|उनन्पचास|उनान्चास",
        "पचास", "एकाउन्न|एकाउन", "बाउन्न|बाउन", "त्रिपन्न|तिरपन्न|त्रिपन", "चवन्न|चौवन्न|चवन", "पचपन्न|पचपन",
        "छपन्न|छपन", "सन्ताउन्न|सन्ताउन", "अन्ठाउन्न|अन्ठाउन", "उनन्साठी|उनान्साठी",
        "साठी", "एकसट्ठी|एकसठी", "बैसट्ठी|बयसट्ठी|बैसठी|बासट्ठी", "त्रिसट्ठी|त्रिसठी|तिरसट्ठी", "चौसट्ठी|चौसठी",
        "पैँसट्ठी|पैँसठी", "छैसट्ठी|छयसट्ठी|छैसठी", "सतसट्ठी|सतसठी|सड्सट्ठी", "अठसट्ठी|अठसठी|अड्सट्ठी",
        "उनन्सत्तरी|उनान्सत्तरी",
        "सत्तरी", "एकहत्तर|एकत्तर", "बहत्तर", "त्रिहत्तर|तिरहत्तर", "चौहत्तर", "पचहत्तर", "छयहत्तर|छैहत्तर",
        "सतहत्तर", "अठहत्तर", "उनासी|उनान्असी",
        "असी|अस्सी", "एकासी", "बयासी", "त्रियासी", "चौरासी", "पचासी", "छयासी", "सतासी", "अठासी",
        "उनानब्बे|उनान्नब्बे",
        "नब्बे", "एकानब्बे|एकान्नब्बे", "बयानब्बे|बयान्नब्बे", "त्रियानब्बे|त्रियान्नब्बे", "चौरानब्बे|चौरान्नब्बे",
        "पन्चानब्बे|पञ्चानब्बे|पन्चान्नब्बे", "छयानब्बे|छयान्नब्बे|छ्यानब्बे", "सन्तानब्बे|सन्तान्नब्बे",
        "अन्ठानब्बे|अन्ठान्नब्बे", "उनान्सय|उनान्सै|उनन्सय",
    )

    /** A scale word: its value and the spellings read for it (the first is written). */
    class Scale internal constructor(val value: Long, internal val spellings: String) {
        val word: String = spellings.substringBefore('|')

        /** नील, पद्म and शङ्ख are also ordinary words, so only the strict parser reads them as numbers. */
        val rare: Boolean get() = value >= NEEL
    }

    const val HUNDRED: Long = 100L
    const val THOUSAND: Long = 1_000L
    const val LAKH: Long = 100_000L
    const val CRORE: Long = 10_000_000L
    const val ARAB: Long = 1_000_000_000L
    const val KHARAB: Long = 100_000_000_000L
    const val NEEL: Long = 10_000_000_000_000L
    const val PADMA: Long = 1_000_000_000_000_000L
    const val SHANKHA: Long = 100_000_000_000_000_000L

    /** Largest first. */
    val SCALES: List<Scale> = listOf(
        Scale(SHANKHA, "शङ्ख|शंख"),
        Scale(PADMA, "पद्म"),
        Scale(NEEL, "नील"),
        Scale(KHARAB, "खर्ब|खरब"),
        Scale(ARAB, "अर्ब|अरब"),
        Scale(CRORE, "करोड|करोड़"),
        Scale(LAKH, "लाख"),
        Scale(THOUSAND, "हजार|हज़ार"),
        Scale(HUNDRED, "सय|सै"),
    )

    /** पहिलो to चौथो, छैटौँ and नवौँ do not follow the `औँ` pattern. Other forms of a row are read, not written. */
    private val IRREGULAR_ORDINALS: Array<Pair<Int, String>> = arrayOf(
        1 to "पहिलो|पहिली|पहिला|प्रथम",
        2 to "दोस्रो|दोस्री|दोस्रा|दोश्रो|द्वितीय",
        3 to "तेस्रो|तेस्री|तेस्रा|तेश्रो|तृतीय",
        4 to "चौथो|चौथी|चौथा",
        6 to "छैटौँ|छैठौँ|छैटौ",
        9 to "नवौँ",
    )

    /** The word classes the parser distinguishes. */
    internal const val KIND_UNIT = 1
    internal const val KIND_SCALE = 2
    internal const val KIND_HALF_PREFIX = 3
    internal const val KIND_FRACTION = 4
    internal const val KIND_DENOMINATOR = 5
    internal const val KIND_POINT = 6
    internal const val KIND_NEGATIVE = 7
    internal const val KIND_ORDINAL = 8
    internal const val KIND_REPEAT = 9
    internal const val KIND_PLURAL = 10

    /**
     * One number word. [value] is the number for a unit, a scale, an ordinal and a repeat word, the quarters
     * added for साढे (2), सवा (1) and पौने (-1), the quarters for आधा (2), डेढ (6) and अढाई (10), and the
     * denominator for तिहाइ (3) and चौथाइ (4).
     */
    class Word internal constructor(val kind: Int, val value: Long, val canonical: String)

    private val words: HashMap<String, Word> = HashMap(1024)

    private fun put(spellings: String, kind: Int, value: Long) {
        val canonical = spellings.substringBefore('|')
        val word = Word(kind, value, canonical)
        for (spelling in spellings.split('|')) {
            val key = fold(spelling)
            val existing = words[key]
            check(existing == null || (existing.kind == kind && existing.value == value)) {
                "number word $spelling collides with ${existing?.canonical}"
            }
            if (existing == null) words[key] = word
        }
    }

    init {
        for (value in CARDINALS.indices) put(CARDINALS[value], KIND_UNIT, value.toLong())
        put("दस", KIND_UNIT, 10)
        for (scale in SCALES) put(scale.spellings, KIND_SCALE, scale.value)
        put("साढे|साँढे", KIND_HALF_PREFIX, 2)
        put("सवा", KIND_HALF_PREFIX, 1)
        put("पौने", KIND_HALF_PREFIX, -1)
        put("आधा", KIND_FRACTION, 2)
        put("डेढ|डेढ़", KIND_FRACTION, 6)
        put("अढाई", KIND_FRACTION, 10)
        put("तिहाइ", KIND_DENOMINATOR, 3)
        put("चौथाइ", KIND_DENOMINATOR, 4)
        put("दशमलव|दसमलव|पोइन्ट", KIND_POINT, 0)
        put("माइनस|ऋणात्मक", KIND_NEGATIVE, 0)
        put("डबल", KIND_REPEAT, 2)
        put("ट्रिपल", KIND_REPEAT, 3)
        for ((rank, spellings) in IRREGULAR_ORDINALS) put(spellings, KIND_ORDINAL, rank.toLong())
        // Regular ordinals: the cardinal plus औँ. सयौँ, हजारौँ ... are indefinite plurals, not ordinals.
        // एकौँ to चारौँ are read only as the last word of a longer ordinal: `एक सय एकौँ`.
        for (value in 1..99) {
            if (value == 6 || value == 9) continue
            for (spelling in CARDINALS[value].split('|')) {
                val key = fold(ordinalOf(spelling))
                if (key !in words) words[key] = Word(KIND_ORDINAL, value.toLong(), ordinalOf(cardinal(value)))
            }
        }
        words[fold("दसौँ")] = Word(KIND_ORDINAL, 10, ordinalOf(cardinal(10)))
        for (scale in SCALES) {
            if (scale.rare) continue
            for (spelling in scale.spellings.split('|')) {
                words[fold(ordinalOf(spelling))] = Word(KIND_PLURAL, scale.value, ordinalOf(scale.word))
            }
        }
    }

    /** The written word for [value] in 0..99. */
    fun cardinal(value: Int): String {
        require(value in 0..99) { "0..99 expected: $value" }
        return CARDINALS[value].substringBefore('|')
    }

    /** Every spelling read for [value] in 0..99, the written one first. */
    fun spellings(value: Int): List<String> {
        require(value in 0..99) { "0..99 expected: $value" }
        return if (value == 10) CARDINALS[value].split('|') + "दस" else CARDINALS[value].split('|')
    }

    /** The scale word for an exact scale value such as [LAKH], or `null`. */
    fun scaleWord(value: Long): String? = SCALES.firstOrNull { it.value == value }?.word

    /** The entry of a number word in any accepted spelling, or `null` when [word] is not a number word. */
    fun lookup(word: String): Word? {
        if (word.isEmpty() || word.length > MAX_WORD_LENGTH) return null
        return words[fold(word)]
    }

    /**
     * The value of a single cardinal word (0 to 99, or a scale word up to खर्ब), or `null`. नील, पद्म and
     * शङ्ख are everyday words too and are numbers only inside a longer number.
     */
    fun valueOfWord(word: String): Long? {
        val entry = lookup(word) ?: return null
        if (entry.kind == KIND_SCALE && entry.value >= NEEL) return null
        return if (entry.kind == KIND_UNIT || entry.kind == KIND_SCALE) entry.value else null
    }

    /** `true` for every word the engine reads as part of a number, in any accepted spelling. */
    fun isNumberWord(word: String): Boolean = lookup(word) != null

    /**
     * The words of a non-negative whole number with Nepali scales: 12345678 is
     * `एक करोड तेइस लाख पैँतालीस हजार छ सय अठहत्तर`. Every non-negative `Long` has words.
     */
    fun cardinalWords(value: Long): String {
        require(value >= 0) { "non-negative expected: $value" }
        if (value < 100) return cardinal(value.toInt())
        val out = StringBuilder()
        var rest = value
        for (scale in SCALES) {
            val count = rest / scale.value
            if (count == 0L) continue
            rest %= scale.value
            if (out.isNotEmpty()) out.append(' ')
            out.append(cardinal(count.toInt())).append(' ').append(scale.word)
        }
        if (rest > 0) out.append(' ').append(cardinal(rest.toInt()))
        return out.toString()
    }

    /** The ordinal word: पहिलो, दोस्रो, तेस्रो, चौथो, पाँचौँ, छैटौँ ... `एक सय एकौँ`. */
    fun ordinalWords(rank: Long): String {
        require(rank >= 1) { "rank from 1: $rank" }
        for ((irregular, spellings) in IRREGULAR_ORDINALS) {
            if (irregular.toLong() == rank) return spellings.substringBefore('|')
        }
        val cardinal = cardinalWords(rank)
        val cut = cardinal.lastIndexOf(' ') + 1
        val last = cardinal.substring(cut)
        val lastRank = rank % 100
        val ordinalLast = if (lastRank == 6L || lastRank == 9L) ordinalWords(lastRank) else ordinalOf(last)
        return cardinal.substring(0, cut) + ordinalLast
    }

    /** `बीस` to `बीसौँ`, `साठी` to `साठीऔँ`: the vowel sign after a consonant, the letter after a vowel sign. */
    private fun ordinalOf(cardinal: String): String {
        val last = cardinal[cardinal.length - 1]
        val consonant = last in '\u0915'..'\u0939'
        return if (consonant) "$cardinal\u094C\u0901" else "$cardinal\u0914\u0901"
    }

    /**
     * The spelling-insensitive key of a number word. Applied to number words only.
     *
     * Long i and u become short, candrabindu, visarga and joiners are dropped, an anusvara after a vowel sign
     * with an upper stroke is dropped (it stands for candrabindu there) and becomes `न्` elsewhere, `ञ्`, `ङ्`
     * and `ण्` become `न्`, `व` becomes `ब`, `श` becomes `स`, `ठ्ठ` becomes `ट्ठ`, and nukta is dropped.
     * With [mergeBaVa] off, `व` and `ब` stay apart; the marker tables need that.
     */
    fun fold(word: String, mergeBaVa: Boolean = true): String {
        var out: StringBuilder? = null
        var i = 0
        val n = word.length
        while (i < n) {
            val c = word[i]
            var replacement: String? = null
            var skip = 0
            when (c) {
                '\u0940' -> replacement = "\u093F" // ii sign to i sign
                '\u0942' -> replacement = "\u0941" // uu sign to u sign
                '\u0908' -> replacement = "\u0907" // letter ii to i
                '\u090A' -> replacement = "\u0909" // letter uu to u
                '\u0901', '\u0903', '\u200D', '\u200C', '\u093C' -> replacement = ""
                '\u0902' -> {
                    val before = if (i > 0) word[i - 1] else ' '
                    val upper = before == '\u093F' || before == '\u0940' || before in '\u0947'..'\u094C'
                    replacement = if (upper || i + 1 >= n) "" else "\u0928\u094D"
                }
                '\u091E', '\u0919', '\u0923' -> if (i + 1 < n && word[i + 1] == '\u094D') replacement = "\u0928"
                '\u0935' -> if (mergeBaVa) replacement = "\u092C"
                '\u0936' -> replacement = "\u0938"
                '\u0920' -> if (i + 2 < n && word[i + 1] == '\u094D' && word[i + 2] == '\u0920') {
                    replacement = "\u091F\u094D\u0920"
                    skip = 2
                }
            }
            if (replacement != null) {
                if (out == null) out = StringBuilder(n).appendRange(word, 0, i)
                out.append(replacement)
                i += skip
            } else {
                out?.append(c)
            }
            i++
        }
        return out?.toString() ?: word
    }

    /** No number word is longer than this; longer words are not looked up at all. */
    private const val MAX_WORD_LENGTH = 16
}

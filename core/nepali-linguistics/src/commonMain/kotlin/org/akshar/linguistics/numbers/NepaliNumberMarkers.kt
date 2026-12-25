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

import org.akshar.linguistics.BikramSambatCalendar

/**
 * The words that stand next to a number and say what it counts: currencies, units, the percent word, clock and
 * calendar words, classifiers. Also the postpositions that attach to a number or to one of these words, and
 * the fixed expressions in which a number word is not a quantity.
 *
 * Words are matched through [NepaliNumberWords.fold], so `रुपैयाँ`, `रुपैंया` and `रूपैयाँ` are one entry.
 */
object NepaliNumberMarkers {

    internal const val CURRENCY = 1
    internal const val CURRENCY_MINOR = 2
    internal const val PERCENT = 3
    internal const val UNIT = 4
    internal const val CLOCK = 5
    internal const val CLOCK_PAST = 6
    internal const val MINUTE = 7
    internal const val DAY_OF_MONTH = 8
    internal const val MONTH_BS = 9
    internal const val MONTH_AD = 10
    internal const val YEAR_WORD = 11
    internal const val ERA = 12
    internal const val PERIOD = 13
    internal const val CLASSIFIER = 14
    internal const val UNIT_PREFIX = 15

    /** One marker word. [index] is the month (1 to 12) or the ordinal of an enum; [unit] is set for units. */
    class Marker internal constructor(
        val kind: Int,
        val canonical: String,
        val index: Int = 0,
        val unit: MeasureUnit? = null,
        val currency: CurrencyUnit? = null,
        /** Gregorian era or day word (`सन्`, `तारिख`) as opposed to Bikram Sambat (`वि.सं.`, `गते`). */
        val gregorian: Boolean = false,
        /** A month name that is also an everyday word (`जुन`): it marks a date only with `तारिख` or `गते`. */
        val ambiguous: Boolean = false,
    )

    private val markers: HashMap<String, Marker> = HashMap(512)
    private val unitList: ArrayList<MeasureUnit> = ArrayList()

    /** The fold of [NepaliNumberWords] without merging `व` into `ब`: `वाट` is a unit, `बाट` a postposition. */
    internal fun fold(word: String): String = NepaliNumberWords.fold(word, mergeBaVa = false)

    private fun put(spellings: String, marker: Marker) {
        for (spelling in spellings.split('|')) markers[fold(spelling)] = marker
    }

    private fun unit(spellings: String, kind: MeasureKind, traditional: Boolean = false, soft: Boolean = false) {
        val canonical = spellings.substringBefore('|')
        val unit = MeasureUnit(canonical, kind, traditional, soft)
        unitList.add(unit)
        put(spellings, Marker(UNIT, canonical, unit = unit))
    }

    /** Month names read for each Bikram Sambat month; the written name comes from [BikramSambatCalendar]. */
    private val BS_MONTH_SPELLINGS: Array<String> = arrayOf(
        "वैशाख|बैसाख", "जेठ|जेष्ठ|ज्येष्ठ", "असार|आषाढ|असाढ", "साउन|श्रावण|सावन", "भदौ|भाद्र",
        "असोज|आश्विन|असौज", "कात्तिक|कार्तिक|कार्त्तिक", "मंसिर|मङ्सिर|मङ्गसिर", "पुस|पौष|पुष", "माघ",
        "फागुन|फाल्गुन|फाल्गुण", "चैत|चैत्र",
    )

    /** Gregorian month names as written in Nepali, January first. */
    val GREGORIAN_MONTHS: List<String> = listOf(
        "जनवरी", "फेब्रुअरी", "मार्च", "अप्रिल", "मे", "जुन", "जुलाई", "अगस्ट", "सेप्टेम्बर", "अक्टोबर",
        "नोभेम्बर", "डिसेम्बर",
    )

    private val GREGORIAN_MONTH_SPELLINGS: Array<String> = arrayOf(
        "", "फेब्रुवरी|फेब्रुअरि", "", "एप्रिल", "", "जून", "जुलाइ", "अगस्त|अगष्ट", "सेप्टेम्वर|सेप्टेम्बेर",
        "अक्टुबर|अक्टोवर", "नोभेम्वर|नवम्बर", "डिसेम्वर|दिसम्बर",
    )

    /** Every unit of measurement the engine knows. */
    val units: List<MeasureUnit> get() = unitList

    /** The marker for [word] in any accepted spelling, without postposition handling, or `null`. */
    fun lookup(word: String): Marker? {
        if (word.isEmpty() || word.length > MAX_MARKER_LENGTH) return null
        return markers[fold(word)] ?: markers[word.lowercase()]
    }

    /** The unit named by [word], or `null`. */
    fun unitOf(word: String): MeasureUnit? = lookup(word)?.unit

    /**
     * Postpositions and particles that attach to a number word or to a marker without a space:
     * `सयमा`, `रुपैयाँको`, `बजेतिर`, `प्रतिशतले`. Longest first.
     */
    internal val SUFFIXES: Array<String> = arrayOf(
        "सम्मको", "सम्ममा", "भन्दा", "देखि", "सम्म", "लाई", "बाट", "तिर", "भित्र", "सँग", "पछि", "अघि", "जति",
        "मात्र", "समेत", "सहित", "भरि", "पनि", "कै", "को", "का", "की", "मा", "ले", "नै",
    )

    /**
     * Words that a postposition would make out of a number word by accident and that mean something else:
     * `नौका` is a boat, not "of nine".
     */
    internal val SUFFIX_COLLISIONS: Set<String> = setOf("नौका")

    /** Classifiers and count words. They follow a number without turning it into digits. */
    internal val CLASSIFIERS: List<String> = listOf("जना", "वटा", "थान", "जोर", "जोडी", "पटक", "चोटि", "थरी", "गुणा")

    /**
     * Fixed expressions: a number word and the word after it (folded, postposition removed) in which the
     * number word is not a quantity to be written in digits.
     */
    internal val FIXED_EXPRESSIONS: Set<String> = HashSet<String>().apply {
        val pairs = "एक आपस|एक अर्का|एक अर्को|एक से|एक न|एक मात्र|एक साथ|एक ठाउँ|एक किसिम|एक प्रकार|एक हिसाब|" +
            "एक समय|एक बेला|एक मन|एक छिन|एक दम|एक नास|एक चित्त|एक स्वर|एक मुख|एक मत|एक ढिक्का|एक जुट|" +
            "दुई चार|दुई जिब्रे|दुई मन|तीन लोक|तीन तेह्र|चार दिशा|चार धाम|चार वेद|चार आँखा|चार किल्ला|" +
            "पाँच तत्व|पञ्च तत्व|सात समुद्र|सात जन्म|सात पुस्ता|सात सुर|सात रङ|सात फेरा|आठ प्रहर|" +
            "नौ डाँडा|नौ रत्न|नौ दुई|नौ ग्रह|दश दिशा|दश धारा|बाह्र बज|चौध भुवन|सोह्र शृङ्गार|सोह्र श्राद्ध|" +
            "अठार पुराण|बत्तीस लक्षण|छत्तीस जात|चौरासी व्यञ्जन|सय थुङ्गा|लाख कोसिस|लाख बत्ती|लाख धन्यवाद|" +
            "हजार जुनी|करोड धन्यवाद"
        for (pair in pairs.split('|')) add(fold(pair))
    }

    /** Place names and titles written with a number word and a space: `सात दोबाटो`, `पचपन्न झ्याले दरबार`. */
    internal val NAMES: Set<String> = HashSet<String>().apply {
        val pairs = "सात दोबाटो|तीन धारा|तीन कुने|चार कोसे|चार खाल|पाँच खाल|पाँच पोखरी|पाँच थर|नौ बिसे|" +
            "बाह्र बिसे|नौ तले|सात तले|पचपन्न झ्याले|बाइसे चौबिसे|बाइस धारा|एक सय आठ|चार भन्ज्याङ"
        for (pair in pairs.split('|')) add(fold(pair))
    }

    /** Nouns after `एक` that make it "a, some, one day" and not the number one. */
    internal val INDEFINITE_NOUNS: Set<String> = HashSet<String>().apply {
        val nouns = "दिन|पटक|चोटि|जना|समय|बेला|रात|साँझ|बिहान|छिन|ठाउँ|किसिम|प्रकार|हिसाब|कुरा|मान्छे|मानिस|" +
            "व्यक्ति|साथी|गाउँ|देश|घर|केटा|केटी|राजा|जमाना|वर्ष|महिना|हप्ता|घण्टा|दर्जन|जोर|जोडी|थान|गुणा"
        for (noun in nouns.split('|')) add(fold(noun))
    }

    private const val MAX_MARKER_LENGTH = 16

    init {
        put("रुपैयाँ|रुपियाँ|रुपया|रुपये|रुपैया", Marker(CURRENCY, "रुपैयाँ", currency = CurrencyUnit.NPR))
        put("रु|रू|rs|npr|नेरु", Marker(CURRENCY, "रु.", currency = CurrencyUnit.NPR))
        put("भारु|inr", Marker(CURRENCY, "भारु", currency = CurrencyUnit.INR))
        put("डलर|usd", Marker(CURRENCY, "डलर", currency = CurrencyUnit.USD))
        put("युरो|eur", Marker(CURRENCY, "युरो", currency = CurrencyUnit.EUR))
        put("पाउन्ड|gbp", Marker(CURRENCY, "पाउन्ड", currency = CurrencyUnit.GBP))
        put("पैसा", Marker(CURRENCY_MINOR, "पैसा", currency = CurrencyUnit.NPR))
        put("सेन्ट", Marker(CURRENCY_MINOR, "सेन्ट", currency = CurrencyUnit.USD))
        put("प्रतिशत|प्रतिसत|परसेन्ट|पर्सेन्ट", Marker(PERCENT, "प्रतिशत"))

        unit("किलो|किलोग्राम|केजी", MeasureKind.WEIGHT)
        unit("ग्राम", MeasureKind.WEIGHT)
        unit("मिलिग्राम", MeasureKind.WEIGHT)
        unit("क्विन्टल", MeasureKind.WEIGHT)
        unit("टन", MeasureKind.WEIGHT)
        unit("तोला", MeasureKind.WEIGHT, traditional = true)
        unit("धार्नी", MeasureKind.WEIGHT, traditional = true)
        unit("मिटर", MeasureKind.LENGTH)
        unit("किलोमिटर", MeasureKind.LENGTH)
        unit("सेन्टिमिटर", MeasureKind.LENGTH)
        unit("मिलिमिटर", MeasureKind.LENGTH)
        unit("फिट|फुट", MeasureKind.LENGTH)
        unit("इन्च|इन्ची", MeasureKind.LENGTH)
        unit("माइल", MeasureKind.LENGTH)
        unit("कोस", MeasureKind.LENGTH, traditional = true)
        unit("रोपनी", MeasureKind.AREA, traditional = true)
        unit("आना", MeasureKind.AREA, traditional = true)
        unit("बिघा", MeasureKind.AREA, traditional = true)
        unit("कट्ठा", MeasureKind.AREA, traditional = true)
        unit("धुर", MeasureKind.AREA, traditional = true)
        unit("हेक्टर", MeasureKind.AREA)
        unit("लिटर", MeasureKind.VOLUME)
        unit("मिलिलिटर", MeasureKind.VOLUME)
        unit("पाथी", MeasureKind.VOLUME, traditional = true)
        unit("माना", MeasureKind.VOLUME, traditional = true)
        unit("मुरी", MeasureKind.VOLUME, traditional = true)
        unit("डिग्री", MeasureKind.TEMPERATURE)
        unit("वाट", MeasureKind.POWER)
        unit("किलोवाट", MeasureKind.POWER)
        unit("मेगावाट", MeasureKind.POWER)
        unit("युनिट", MeasureKind.POWER)
        unit("एमबी", MeasureKind.DATA)
        unit("जीबी", MeasureKind.DATA)
        unit("घण्टा|घन्टा", MeasureKind.DURATION, soft = true)
        unit("मिनेट", MeasureKind.DURATION, soft = true)
        unit("सेकेन्ड", MeasureKind.DURATION, soft = true)
        unit("दिन", MeasureKind.DURATION, soft = true)
        unit("हप्ता|साता", MeasureKind.DURATION, soft = true)
        unit("महिना", MeasureKind.DURATION, soft = true)
        unit("वर्ष", MeasureKind.DURATION, soft = true)
        unit("दर्जन", MeasureKind.COUNT, soft = true)
        put("वर्ग|घन", Marker(UNIT_PREFIX, "वर्ग"))

        put("बजे|बज्यो|बज्न|बजेको|बजी", Marker(CLOCK, "बजे"))
        put("बजेर", Marker(CLOCK_PAST, "बजेर"))
        put("मिनेट", Marker(MINUTE, "मिनेट", unit = markers[fold("मिनेट")]!!.unit))
        put("गते", Marker(DAY_OF_MONTH, "गते"))
        put("तारिख|तारीख", Marker(DAY_OF_MONTH, "तारिख", gregorian = true))
        put("साल", Marker(YEAR_WORD, "साल"))
        put("सन्|सन|ईस्वी|इस्वी", Marker(ERA, "सन्", gregorian = true))
        put("संवत्|संवत|सम्वत्|सम्वत|विसं|बिसं", Marker(ERA, "वि.सं."))
        for (month in 1..12) {
            val written = BikramSambatCalendar.MONTH_NAMES_NEPALI[month - 1]
            put(written + "|" + BS_MONTH_SPELLINGS[month - 1], Marker(MONTH_BS, written, month))
            val gregorian = GREGORIAN_MONTHS[month - 1]
            val more = GREGORIAN_MONTH_SPELLINGS[month - 1]
            val all = if (more.isEmpty()) gregorian else "$gregorian|$more"
            put(all, Marker(MONTH_AD, gregorian, month, gregorian = true, ambiguous = month == 6))
        }
        put("बिहान|बिहानको|बिहानी", Marker(PERIOD, "बिहान", DayPeriod.MORNING.ordinal))
        put("दिउँसो|दिउँसोको|मध्याह्न", Marker(PERIOD, "दिउँसो", DayPeriod.DAY.ordinal))
        put("बेलुका|बेलुकी|बेलुकाको|साँझ|साँझको", Marker(PERIOD, "बेलुका", DayPeriod.EVENING.ordinal))
        put("राति|रातिको|मध्यरात", Marker(PERIOD, "राति", DayPeriod.NIGHT.ordinal))
        for (word in CLASSIFIERS) put(word, Marker(CLASSIFIER, word))
        put("ओटा|गोटा|वटै", Marker(CLASSIFIER, "वटा"))
    }
}

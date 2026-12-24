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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The normalizer: every rule that writes digits and every rule that keeps words, each with a counter-example,
 * the three styles, both digit systems, idempotence, and text without numbers. The sentences were written for
 * this test from the grammar; none comes from a benchmark.
 */
class NumberNormalizerTest {

    private val engine = NepaliNumberEngine
    private val default = NumberOptions.DEFAULT
    private val always = NumberOptions.ALWAYS_DIGITS
    private val keepWords = NumberOptions.KEEP_WORDS
    private val symbols = NumberOptions(
        currency = CurrencyForm.SYMBOL, percent = PercentForm.SYMBOL, time = TimeForm.CLOCK,
    )

    private fun check(input: String, expected: String, options: NumberOptions = default) =
        assertEquals(expected, engine.normalize(input, options), input)

    private fun unchanged(input: String, options: NumberOptions = default) = check(input, input, options)

    /** The rule of the single decision taken for [input]. */
    private fun rule(input: String, options: NumberOptions = default): NumberRule {
        val decisions = engine.analyze(input, options).decisions
        assertEquals(1, decisions.size, "$input: $decisions")
        return decisions[0].rule
    }

    // ---- rules that write digits -------------------------------------------------------------------------

    @Test
    fun compoundNumbers() {
        check("एक हजार पाँच सय", "१५००")
        check("हामीले एक सय बीस जना बोलायौँ", "हामीले १२० जना बोलायौँ")
        check("बाह्र हजार तीन सय पैँतालीस मत आयो", "१२,३४५ मत आयो")
        check("दुई हजार एकासीमा काम सुरु भयो", "२०८१मा काम सुरु भयो")
        check("पन्ध्र सय वटा किताब", "१५०० वटा किताब")
        check("डेढ सय जना", "१५० जना")
        assertEquals(NumberRule.COMPOUND_NUMBER, rule("एक हजार पाँच सय"))
        // Counter-example: one number word is not a compound.
        unchanged("बीस जना आए")
        assertEquals(NumberRule.SINGLE_WORD_NUMBER, rule("बीस जना आए"))
    }

    @Test
    fun largeRoundNumbersKeepTheirScaleWord() {
        check("दुई लाख", "२ लाख")
        check("बाह्र करोड जनता", "१२ करोड जनता")
        check("साढे तीन लाख", "३.५ लाख")
        check("डेढ अर्बको बजेट", "१.५ अर्बको बजेट")
        check("पाँच सय करोड", "५ अर्ब")
        check("दुई लाख पचास हजार", "२,५०,०००")
        check("एक करोड बीस लाख", "१,२०,००,०००")
        val digits = default.copy(large = LargeNumberForm.DIGITS)
        check("दुई लाख", "२,००,०००", digits)
        check("साढे तीन लाख", "३,५०,०००", digits)
        check("दुई लाख", "२०००००", digits.copy(grouping = false))
    }

    @Test
    fun currencyAmounts() {
        check("पाँच सय रुपैयाँ", "५०० रुपैयाँ")
        check("पाँच सय रुपैयाँ", "रु. ५००", symbols)
        check("मैले पाँच रुपैयाँ दिएँ", "मैले ५ रुपैयाँ दिएँ")
        check("बीस रुपैयाँको चिया", "२० रुपैयाँको चिया")
        check("बीस रुपैयाँको चिया", "रु. २०को चिया", symbols)
        check("पाँच सय रुपैयाँ पचास पैसा", "५०० रुपैयाँ ५० पैसा")
        check("पाँच सय रुपैयाँ पचास पैसा", "रु. ५००.५०", symbols)
        check("एक लाख पच्चीस हजार रुपैयाँ तिर्नुपर्छ", "रु. १,२५,००० तिर्नुपर्छ", symbols)
        check("दश डलर", "१० डलर")
        check("दश डलर", "$१०", symbols)
        assertEquals(NumberRule.CURRENCY_AMOUNT, rule("पाँच रुपैयाँ"))
        assertEquals(NumberCategory.CURRENCY, engine.analyze("पाँच रुपैयाँ").decisions[0].category)
        // Counter-example: the same number without a currency stays a word.
        unchanged("मैले पाँच पटक भनेँ")
    }

    @Test
    fun percentages() {
        check("पचास प्रतिशत", "५० प्रतिशत")
        check("पचास प्रतिशत", "५०%", symbols)
        check("सात दशमलव पाँच प्रतिशतले बढ्यो", "७.५ प्रतिशतले बढ्यो")
        check("सात दशमलव पाँच प्रतिशतले बढ्यो", "७.५%ले बढ्यो", symbols)
        check("सय प्रतिशत", "१०० प्रतिशत")
        assertEquals(NumberRule.PERCENTAGE, rule("पचास प्रतिशत"))
        unchanged("पचास जनाले भने")
    }

    @Test
    fun measurements() {
        check("पाँच किलो चामल", "५ किलो चामल")
        check("एक किलो चिनी", "१ किलो चिनी")
        check("साढे पाँच किलो", "५.५ किलो")
        check("डेढ किलो", "१.५ किलो")
        check("अढाई लिटर", "२.५ लिटर")
        check("तीन रोपनी दुई आना जग्गा", "३ रोपनी २ आना जग्गा")
        check("दश तोला सुन", "१० तोला सुन")
        check("चार कट्ठा पाँच धुर", "४ कट्ठा ५ धुर")
        check("दुई बिघा", "२ बिघा")
        check("एक पाथी दुई माना", "१ पाथी २ माना")
        check("बीस किलोमिटर टाढा", "२० किलोमिटर टाढा")
        check("पाँच सय वर्ग फिट", "५०० वर्ग फिट")
        check("दश मिटरको डोरी", "१० मिटरको डोरी")
        assertEquals(NumberRule.MEASUREMENT, rule("पाँच किलो"))
        // Counter-examples: units of time and count words do not ask for digits by themselves.
        unchanged("दुई घण्टा लाग्यो")
        unchanged("सात दिन पछि")
        unchanged("तीन महिना भयो")
        unchanged("बीस वर्ष")
        // आधा stays a word even in front of a unit.
        unchanged("आधा किलो")
        assertEquals(NumberRule.FRACTION_WORD, rule("आधा किलो"))
        // बाट is "from", not the unit वाट.
        unchanged("पाँच बाट सुरु गर")
    }

    @Test
    fun clockTimes() {
        check("पाँच बजे", "५ बजे")
        check("बिहान सात बजे भेटौँला", "बिहान ७ बजे भेटौँला")
        check("एक बजेतिर", "१ बजेतिर")
        check("साढे पाँच बजे", "साढे ५ बजे")
        check("साढे पाँच बजे", "५:३० बजे", symbols)
        check("सवा पाँच बजे", "५:१५ बजे", symbols)
        check("पौने छ बजे", "५:४५ बजे", symbols)
        check("पौने छ बजे", "पौने ६ बजे")
        check("डेढ बजे", "१:३० बजे", symbols)
        check("पाँच बजेर तीस मिनेट", "५ बजेर ३० मिनेट")
        check("पाँच बजेर तीस मिनेटमा", "५:३०मा", symbols)
        check("दश बज्यो", "१० बज्यो")
        assertEquals(NumberRule.CLOCK_TIME, rule("पाँच बजे"))
        // Counter-examples: not an hour, and डेढ बजे keeps its word in the word form.
        unchanged("पच्चीस बजे")
        assertEquals(NumberRule.UNSURE, rule("पच्चीस बजे"))
        unchanged("डेढ बजे")
    }

    @Test
    fun dates() {
        check("वैशाख पन्ध्र गते", "वैशाख १५ गते")
        check("पन्ध्र गतेदेखि", "१५ गतेदेखि")
        check("दुई हजार एकासी साल वैशाख एक गते", "२०८१ साल वैशाख १ गते")
        check("असार पन्ध्र", "असार १५")
        check("जनवरी एक", "जनवरी १")
        check("पन्ध्र जनवरी", "१५ जनवरी")
        check("सन् दुई हजार चौबीस", "सन् २०२४")
        check("वि.सं. दुई हजार असी", "वि.सं. २०८०")
        check("बीस तारिख", "२० तारिख")
        assertEquals(NumberRule.DATE, rule("पन्ध्र गते"))
        assertEquals(NumberRule.DATE, engine.analyze("असार पन्ध्र").decisions.single().rule)
        // Counter-examples: no day that large, and जुन is also "which".
        unchanged("चालीस गते")
        unchanged("जुन दुई जना आए")
        unchanged("जेठ महिनामा दुई जना आए")
        // A year is never grouped.
        check("दुई हजार एकासी साल", "२०८१ साल")
    }

    @Test
    fun decimalsAndNegativeNumbers() {
        check("तीन दशमलव एक चार", "३.१४")
        check("शून्य दशमलव पाँच", "०.५")
        check("पाँच दशमलव छ", "५.६")
        check("तीन दशमलव पच्चीस", "३.२५")
        check("माइनस पाँच डिग्री", "-५ डिग्री")
        check("माइनस बीस", "-२०")
        assertEquals(NumberRule.DECIMAL, rule("तीन दशमलव एक चार"))
        assertEquals(NumberRule.NEGATIVE_NUMBER, rule("माइनस बीस"))
        // Counter-examples: दशमलव without digits, and ऋण is a loan.
        unchanged("तीन दशमलव")
        unchanged("ऋण पाँच पटक लिएँ")
    }

    @Test
    fun phoneNumbersAndDigitSequences() {
        check("नौ आठ चार एक दुई तीन चार पाँच छ सात", "९८४१२३४५६७")
        check("मेरो नम्बर नौ आठ चार एक दुई तीन चार पाँच छ सात हो", "मेरो नम्बर ९८४१२३४५६७ हो")
        check("शून्य एक चार चार एक दुई तीन चार पाँच", "०१४४१२३४५")
        check("नौ आठ डबल शून्य एक दुई तीन चार पाँच छ", "९८००१२३४५६")
        check("एक दुई तीन चार पाँच छ", "१२३४५६")
        assertEquals(NumberRule.PHONE_NUMBER, rule("नौ आठ चार एक दुई तीन चार पाँच छ सात"))
        assertEquals(NumberRule.DIGIT_SEQUENCE, rule("एक दुई तीन चार पाँच छ"))
        // A phone number is never grouped as an amount, whatever the options say.
        val grouped = engine.normalize("नौ आठ चार एक दुई तीन चार पाँच छ सात", default.copy(grouping = true))
        assertFalse(',' in grouped)
        // Counter-example: a few digits in a row may be "two or four" and stay words.
        unchanged("एक दुई तीन चार")
    }

    // ---- rules that keep words ---------------------------------------------------------------------------

    @Test
    fun ekAsIndefinite() {
        for (sentence in listOf(
            "एक दिन म आउनेछु", "एक जना मान्छे आयो", "एक पटक भन त", "एक समय यस्तो थियो", "मलाई एक कप चिया",
        )) {
            unchanged(sentence)
            unchanged(sentence, always)
        }
        assertEquals(NumberRule.EK_INDEFINITE, rule("एक दिन"))
        assertEquals(NumberRule.EK_INDEFINITE, rule("एक दिन", always))
        // Counter-examples: एक in a compound, with a currency, a unit, an hour or a percent is the number one.
        check("एक सय दिन", "१०० दिन")
        check("एक रुपैयाँ", "१ रुपैयाँ")
        check("एक किलो", "१ किलो")
        check("एक बजे", "१ बजे")
        check("एक प्रतिशत", "१ प्रतिशत")
    }

    @Test
    fun fixedExpressionsAndIdioms() {
        val idioms = listOf(
            "एक आपसमा मिलेर बस", "एक अर्कालाई सघाउनू", "सात समुद्र पारि", "दुई चार कुरा भन्छु", "नौ दुई एघार भयो",
            "चार दिशामा", "एक मात्र छोरा", "सात जन्मको साथ", "लाख कोसिस गरेँ", "तीन लोकका नाथ",
        )
        for (idiom in idioms) {
            unchanged(idiom)
            unchanged(idiom, always)
        }
        assertEquals(NumberRule.FIXED_EXPRESSION, rule("सात समुद्र पारि", always))
        assertEquals(NumberRule.FIXED_EXPRESSION, rule("एक आपसमा"))
        // Counter-example: the same number word with a different noun is a quantity.
        check("सात किलो", "७ किलो")
        check("सात गाउँ घुमेँ", "७ गाउँ घुमेँ", always)
    }

    @Test
    fun approximatePairsAndReduplication() {
        for (sentence in listOf(
            "दुई चार दिनमा आउँछु", "चार पाँच जना", "दस बाह्र वटा", "दुई तीन सय जना", "एक एक गरेर", "दुई दुई वटा",
        )) {
            unchanged(sentence)
        }
        assertEquals(NumberRule.APPROXIMATE_PAIR, rule("चार पाँच जना"))
        assertEquals(NumberRule.APPROXIMATE_PAIR, rule("दस बाह्र वटा"))
        // With "always digits" a rising pair becomes a range; the idiom and the reduplication stay.
        check("चार पाँच जना", "४-५ जना", always)
        check("दस बाह्र वटा", "१०-१२ वटा", always)
        unchanged("दुई चार कुरा", always)
        unchanged("एक एक गरेर", always)
        // Counter-example: a well-formed compound is one number.
        check("चार सय पाँच जना", "४०५ जना")
    }

    @Test
    fun approximatePlurals() {
        for (sentence in listOf("सयौँ मानिस आए", "हजारौँ वर्ष पहिले", "लाखौँ रुपैयाँ खर्च भयो", "करोडौँ जनता")) {
            unchanged(sentence)
            unchanged(sentence, always)
        }
        assertEquals(NumberRule.APPROXIMATE_PLURAL, rule("सयौँ मानिस"))
        check("एक सय मानिस", "१०० मानिस")
    }

    @Test
    fun ordinalsInProse() {
        for (sentence in listOf(
            "पहिलो पटक", "दोस्रो दिन", "तेस्रो कक्षा", "पाँचौँ तला", "बीसौँ शताब्दी", "सातौँ पटक",
        )) {
            unchanged(sentence)
        }
        assertEquals(NumberRule.ORDINAL_IN_PROSE, rule("पाँचौँ तला"))
        // "Always digits" writes the regular ordinals with digits; पहिलो to चौथो have no digit form.
        check("बीसौँ शताब्दी", "२०औँ शताब्दी", always)
        check("पाँचौँ तला", "५औँ तला", always)
        unchanged("पहिलो पटक", always)
        unchanged("चौथो दिन", always)
    }

    @Test
    fun namesAndTitles() {
        for (name in listOf("सात दोबाटो", "तीन धारा पाठशाला", "पाँच पोखरी", "बाह्र बिसे", "चार कोसे झाडी")) {
            unchanged(name)
            unchanged(name, always)
        }
        assertEquals(NumberRule.NAME_OR_TITLE, rule("सात दोबाटो", always))
        check("सात बाटो", "७ बाटो", always)
    }

    @Test
    fun chaIsTheVerbUnlessItCounts() {
        check("मसँग पाँच सय छ", "मसँग ५०० छ")
        unchanged("यो राम्रो छ")
        unchanged("यो राम्रो छ", always)
        unchanged("त्यहाँ पानी छ र खाना पनि छ")
        check("घरमा दुई सय रुपैयाँ छ", "घरमा २०० रुपैयाँ छ")
        // Counter-examples: छ before a scale word, a unit, an hour, a count word, and inside a phone number.
        check("छ सय", "६००")
        check("एक सय छ जना", "१०६ जना")
        check("छ किलो", "६ किलो")
        check("छ बजे", "६ बजे")
        check("छ जना आए", "६ जना आए", always)
        unchanged("छ जना आए")
        check("नौ आठ छ एक दुई तीन चार पाँच छ छ", "९८६१२३४५६६")
        check("छः सय", "६००")
    }

    @Test
    fun fractionWords() {
        for (sentence in listOf(
            "आधा घण्टा", "डेढ घण्टा", "साढे तीन वर्ष", "अढाई दिन", "दुई तिहाइ बहुमत", "तीन चौथाइ", "आधा बाटो",
        )) {
            unchanged(sentence)
        }
        assertEquals(NumberRule.FRACTION_WORD, rule("साढे तीन वर्ष"))
        check("साढे तीन वर्ष", "३.५ वर्ष", always)
        check("डेढ घण्टा", "१.५ घण्टा", always)
        unchanged("आधा घण्टा", always)
        unchanged("दुई तिहाइ बहुमत", always)
    }

    @Test
    fun whatIsNotOneWellFormedNumberIsLeftAlone() {
        for (sentence in listOf("पाँच सय दुई सय गरेर", "दुई हजार बीस एक्काइस", "साढे", "एक सय शून्य", "हजार लाख")) {
            unchanged(sentence)
            unchanged(sentence, always)
        }
        assertEquals(NumberRule.UNSURE, rule("पाँच सय दुई सय"))
    }

    @Test
    fun postpositionsStayAttached() {
        check("दुई सयमा किनेँ", "२००मा किनेँ")
        check("एक हजारभन्दा बढी", "१०००भन्दा बढी")
        check("दुई लाखको गाडी", "२ लाखको गाडी")
        // One number word with a postposition is never converted: तिनको is "their", नौका is a boat.
        for (sentence in listOf("तिनको घर", "नौका चढेर", "पाँचमा आउनू", "एकले अर्कालाई")) {
            unchanged(sentence)
            unchanged(sentence, always)
        }
    }

    // ---- styles, digit systems, invariants ---------------------------------------------------------------

    @Test
    fun keepWordsStyleChangesNothing() {
        for (sentence in sentences) unchanged(sentence, keepWords)
        assertEquals(NumberRule.KEEP_WORDS_STYLE, rule("पाँच सय रुपैयाँ", keepWords))
    }

    @Test
    fun alwaysDigitsStyle() {
        check("बीस जना आए", "२० जना आए", always)
        check("सात दिन पछि", "७ दिन पछि", always)
        check("मेरो उमेर पच्चीस वर्ष हो", "मेरो उमेर २५ वर्ष हो", always)
        check("दुई घण्टा लाग्यो", "२ घण्टा लाग्यो", always)
        check("हजार पटक", "१००० पटक", always)
        assertEquals(NumberRule.ALWAYS_DIGITS_STYLE, rule("बीस जना", always))
    }

    @Test
    fun bothDigitSystems() {
        val international = default.copy(digits = DigitSystem.INTERNATIONAL)
        val devanagari = default.copy(digits = DigitSystem.DEVANAGARI)
        check("पाँच सय रुपैयाँ", "500 रुपैयाँ", international)
        check("एक लाख पच्चीस हजार", "1,25,000", international)
        check("साढे पाँच बजे", "5:30 बजे", international.copy(time = TimeForm.CLOCK))
        check("नौ आठ चार एक दुई तीन चार पाँच छ सात", "9841234567", international)
        check("पाँच सय रुपैयाँ", "५०० रुपैयाँ", devanagari)
        // Follow the text: the digits already there decide.
        check("कोठा 12 मा पाँच सय रुपैयाँ छ", "कोठा 12 मा 500 रुपैयाँ छ")
        check("कोठा १२ मा पाँच सय रुपैयाँ छ", "कोठा १२ मा ५०० रुपैयाँ छ")
        check("पाँच सय रुपैयाँ र 20 डलर", "500 रुपैयाँ र 20 डलर")
        check("पाँच सय रुपैयाँ", "५०० रुपैयाँ")
        // Existing digits are touched only on request.
        unchanged("कोठा 12 मा", devanagari)
        check("कोठा 12 मा", "कोठा १२ मा", devanagari.copy(convertExistingDigits = true))
        check("मिति २०८१/०१/१५", "मिति 2081/01/15", international.copy(convertExistingDigits = true))
        assertEquals(NumberRule.DIGIT_SYSTEM, rule("कोठा 12 मा", devanagari.copy(convertExistingDigits = true)))
        // No output number mixes the two systems.
        for (sentence in sentences) {
            for (options in listOf(international, devanagari)) {
                for (decision in engine.analyze(sentence, options.copy(style = NumberStyle.ALWAYS_DIGITS)).decisions) {
                    val written = decision.replacement ?: continue
                    val mixed = written.any { NepaliDigits.isDevanagariDigit(it) } &&
                        written.any { NepaliDigits.isInternationalDigit(it) }
                    assertFalse(mixed, "$sentence: $written")
                }
            }
        }
    }

    @Test
    fun whatIsAlreadyWrittenWithDigitsStays() {
        for (sentence in listOf(
            "२ लाख", "५ सय रुपैयाँ", "साढे ५ बजे", "५ बजेर ३० मिनेट", "रु. ५००", "५०%", "२-४ दिन", "३.५ लाख",
            "९८४१२३४५६७ मा फोन गर", "२०८१ साल वैशाख १५ गते", "१,२५,००० रुपैयाँ", "५औँ तला", "-५ डिग्री",
        )) {
            for (options in optionSets) if (!options.convertExistingDigits) unchanged(sentence, options)
        }
        assertEquals(NumberRule.WRITTEN_WITH_DIGITS, rule("२ लाख"))
    }

    @Test
    fun idempotent() {
        for (sentence in sentences) {
            for (options in optionSets) {
                val once = engine.normalize(sentence, options)
                assertEquals(once, engine.normalize(once, options), "$sentence with $options")
            }
        }
    }

    @Test
    fun deterministic() {
        for (sentence in sentences) {
            val first = engine.analyze(sentence, always)
            repeat(3) { assertEquals(first, engine.analyze(sentence, always)) }
        }
    }

    @Test
    fun textWithoutNumbersIsReturnedUntouched() {
        val texts = listOf(
            "", " ", "नमस्ते, तपाईंलाई कस्तो छ?", "म भोलि काठमाडौँ जान्छु।", "Hello world", "यो किताब राम्रो छ।",
            "उनीहरू घर गए तर म बसेँ।", "साथी, बाटो कता हो?", "\n\t", "तिनी छन् कि छैनन्", "राम्रो! धेरै राम्रो...",
            "email@example.com", "नेपाल सुन्दर देश हो",
        )
        for (text in texts) {
            for (options in optionSets) {
                val result = engine.analyze(text, options)
                assertSame(text, result.text, text)
                assertFalse(result.changed)
            }
        }
    }

    @Test
    fun everythingOutsideTheNumberIsPreserved() {
        check("  पाँच सय   रुपैयाँ ,ठीक छ?  ", "  ५००   रुपैयाँ ,ठीक छ?  ")
        check("पहिले: एक हजार पाँच सय।\nपछि: दुई हजार।", "पहिले: १५००।\nपछि: २०००।")
        check("(पाँच सय)", "(५००)")
        // Punctuation separates numbers: these are two numbers, not one.
        unchanged("पाँच, छ र सात")
        unchanged("दुई-चार दिन")
        check("एक सय, दुई सय", "१००, २००")
    }

    @Test
    fun decisionsDescribeTheirSpans() {
        val input = "उसले पाँच सय रुपैयाँ र बीस जना ल्यायो"
        val result = engine.analyze(input)
        assertEquals("उसले ५०० रुपैयाँ र बीस जना ल्यायो", result.text)
        assertTrue(result.changed)
        assertEquals(2, result.decisions.size)
        val money = result.decisions[0]
        assertEquals("पाँच सय", input.substring(money.start, money.end))
        assertEquals("५००", money.replacement)
        assertEquals(NumberRule.CURRENCY_AMOUNT, money.rule)
        val people = result.decisions[1]
        assertEquals("बीस", input.substring(people.start, people.end))
        assertEquals(null, people.replacement)
        assertEquals(NumberRule.SINGLE_WORD_NUMBER, people.rule)
        // Every rule name is either a rule that writes digits or one that keeps words.
        for (rule in NumberRule.entries) {
            val sample = result.decisions.firstOrNull { it.rule == rule } ?: continue
            assertEquals(rule.converts, sample.replacement != null)
        }
    }

    @Test
    fun longInputStaysLinear() {
        val sentence = "उसले एक हजार पाँच सय रुपैयाँ तिर्‍यो र दुई चार कुरा भन्यो। "
        val long = buildString { repeat(2_000) { append(sentence) } }
        val result = engine.normalize(long)
        assertEquals(2_000, Regex("१५०० रुपैयाँ").findAll(result).count())
        assertEquals(result, engine.normalize(result))
    }

    private val optionSets: List<NumberOptions> = listOf(
        default, always, keepWords, symbols, symbols.copy(style = NumberStyle.ALWAYS_DIGITS),
        default.copy(digits = DigitSystem.INTERNATIONAL), always.copy(
            digits = DigitSystem.INTERNATIONAL, grouping = false,
        ),
        default.copy(large = LargeNumberForm.DIGITS), always.copy(
            digits = DigitSystem.DEVANAGARI, convertExistingDigits = true,
        ),
        symbols.copy(digits = DigitSystem.INTERNATIONAL, convertExistingDigits = true),
    )

    /** Sentences that exercise every rule; used for the invariants above. */
    private val sentences: List<String> = listOf(
        "एक हजार पाँच सय", "हामीले एक सय बीस जना बोलायौँ", "पाँच सय रुपैयाँ पचास पैसा", "पचास प्रतिशतले बढ्यो",
        "पाँच किलो चामल र डेढ लिटर तेल", "साढे पाँच बजे आउनू", "पाँच बजेर तीस मिनेट जाँदा",
        "वैशाख पन्ध्र गते बिहान सात बजे",
        "दुई हजार एकासी साल वैशाख एक गते", "तीन दशमलव एक चार", "माइनस पाँच डिग्री",
        "नौ आठ चार एक दुई तीन चार पाँच छ सात",
        "एक दिन म आउनेछु", "एक आपसमा मिलेर बस", "दुई चार कुरा भन्छु", "चार पाँच जना आए", "सयौँ मानिस आए",
        "पाँचौँ तलामा बस्छु", "सात दोबाटो जाने बस", "मसँग पाँच सय छ", "आधा घण्टा पर्ख", "पाँच सय दुई सय गरेर",
        "दुई सयमा किनेँ", "दुई लाख रुपैयाँ ऋण", "साढे तीन लाख", "बीस जना आए", "कोठा 12 मा पाँच सय रुपैयाँ छ",
        "रु. ५०० र पाँच सय रुपैयाँ", "तीन रोपनी दुई आना जग्गा", "छ जना र छ सय रुपैयाँ", "पौने छ बजे", "सवा लाख",
        "एक करोड बीस लाख पैँतालीस हजार", "पन्ध्र जनवरी दुई हजार चौबीस", "सन् दुई हजार चौबीस", "दस बाह्र वटा",
        "पहिलो पटक बीसौँ शताब्दीमा", "शून्य दशमलव पाँच प्रतिशत", "डेढ सय जना", "नमस्ते, तपाईंलाई कस्तो छ?",
        "एक सय छ", "दुई हजार बीस एक्काइस", "पाँच बजेर तीस", "तिनको घरमा नौका छ", "५ सय र पाँच सय",
    )
}

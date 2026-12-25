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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SensitiveTokenFilterTest {

    @Test
    fun acceptsOrdinaryNepaliWordsWithMatrasConjunctsNuktaAndEyelashRa() {
        val validNepali = listOf(
            "साहित्यपोको",
            "काठमाडौँ",
            "क्षेत्र",
            "गर्\u200Dयो", // eyelash ra (RA + VIRAMA + ZWJ) inside word
            "पर्\u200Dयो",
            "र्\u200Dयाली", // initial eyelash ra with medial ZWJ
            "गऱ्यो", // alternate eyelash ra (RRA + VIRAMA)
            "उद्\u200Cगम", // medial ZWNJ
            "क़लम", // precomposed nukta
            "क\u093Cलम", // decomposed nukta
            "घर", // exact minimum: 2 Devanagari letters
            "नाम",
            "आमा",
            "नमस्ते",
            "धन्यवाद",
            "म्वाऽऽ", // avagraha
        )
        for (word in validNepali) {
            assertTrue(
                SensitiveTokenFilter.isLearnable(word),
                "Expected Nepali word '$word' to be learnable",
            )
        }
    }

    @Test
    fun acceptsOrdinaryEnglishAndRomanizedWordsWithInternalApostropheAndHyphen() {
        val validLatin = listOf(
            "cat", // exact minimum: 3 Latin letters
            "Nepal",
            "Kathmandu",
            "don't",
            "don\u2019t",
            "Nepal's",
            "mother-in-law",
            "well-known",
            "co-op",
            "o'clock",
            "NEPAL", // all-caps <= 6
            "UNESCO", // all-caps exact boundary 6
            "KTM", // short 3-letter acronym
            "NPR",
            "cafe", // short lowercase English word made of a-f
            "decade", // 6-letter lowercase English word made of a-f
            "kathmandunepalkathmandunepalnepa", // exact maximum length 32
        )
        for (word in validLatin) {
            assertTrue(
                SensitiveTokenFilter.isLearnable(word),
                "Expected Latin word '$word' to be learnable",
            )
        }
    }

    @Test
    fun rejectsDigitsOtpsPhoneNumbersAndAlphanumericCodes() {
        val digitTokens = listOf(
            "482910",
            "9841000000",
            "Pass@123",
            "a1b2c3",
            "nepal2026",
            "123",
            "२०८२",
            "४८२९१०",
            "नेपाल१२३",
            "नेपाल123",
        )
        for (token in digitTokens) {
            assertFalse(
                SensitiveTokenFilter.isLearnable(token),
                "Expected digit-bearing token '$token' to be rejected",
            )
        }
    }

    @Test
    fun rejectsEmailsUrlsDomainsAndStructuredSymbols() {
        val structuredTokens = listOf(
            "user@bank.com",
            "@akshar",
            "https://x.y",
            "http://example.com",
            "ftp://host",
            "www.akshar.org",
            "www.",
            "x.y",
            "bank.com",
            "foo/bar",
            "foo\\bar",
            "foo_bar",
            "#nepal",
            "\$secret",
            "foo%bar",
            "a&b",
            "key=val",
            "a+b",
            "why?",
            "नमस्ते।",
            "श्लोक॥",
            "hello world",
            "-flag",
            "flag-",
            "'quoted'",
            "foo--bar",
            "foo''bar",
            "foo'-bar",
        )
        for (token in structuredTokens) {
            assertFalse(
                SensitiveTokenFilter.isLearnable(token),
                "Expected structured token '$token' to be rejected",
            )
        }
    }

    @Test
    fun rejectsMixedScriptTokens() {
        val mixed = listOf(
            "nepalनेपाल",
            "नेपालnepal",
            "नेपालa",
            "aनेपाल",
            "घर-home",
        )
        for (token in mixed) {
            assertFalse(
                SensitiveTokenFilter.isLearnable(token),
                "Expected mixed-script token '$token' to be rejected",
            )
        }
    }

    @Test
    fun rejectsCamelCaseLongAllCapsHexAndBase64LikeTokens() {
        val secretLike = listOf(
            "abcDef",
            "mySecret",
            "iPhone",
            "PASSword",
            "ABCDEFG", // all-caps length 7 (> 6)
            "PASSWORD", // all-caps length 8 (> 6)
            "KATHMANDU", // all-caps length 9 (> 6)
            "deadbeef", // 8-char pure hex
            "cafebabe", // 8-char pure hex
            "abcdefab", // 8-char pure hex
            "ABCDEF", // 6-char uppercase pure hex
            "SGVsbG8", // mixed-case base64
            "SGVsbG8=", // padded base64
            "dGVzdA", // mixed-case base64
            "eyJhbGci", // JWT header base64
            "bcdfgh", // 6-letter vowel-less Latin string
            "xkcdmqwzpfltrv", // high-entropy consonant string
            "zxqvbnmlkjha", // 12-letter low-vowel consonant-heavy string
        )
        for (token in secretLike) {
            assertFalse(
                SensitiveTokenFilter.isLearnable(token),
                "Expected secret-like token '$token' to be rejected",
            )
        }
    }

    @Test
    fun rejectsTooShortTooLongAndMalformedDevanagariTokens() {
        val invalidLengthOrShape = listOf(
            "",
            "   ",
            "a",
            "ab",
            "hi",
            "क", // 1 Devanagari letter (< 2)
            "को", // 1 Devanagari letter + 1 matra (< 2)
            "र्\u200D", // standalone eyelash ra fragment (1 letter + trailing ZWJ)
            "\u200Dनेपाल", // leading ZWJ
            "नेपाल\u200D", // trailing ZWJ
            "नेपाल\u200C", // trailing ZWNJ
            "गर्\u200D\u200Dयो", // consecutive joiners
            "ाक", // leading combining mark
            "kathmandunepalkathmandunepalnepal", // 33 Latin chars (> 32)
            "नेपालनेपालनेपालनेपालनेपालनेपालनेपा", // 34 Devanagari chars (> 32)
        )
        for (token in invalidLengthOrShape) {
            assertFalse(
                SensitiveTokenFilter.isLearnable(token),
                "Expected invalid token '$token' (len=${token.length}) to be rejected",
            )
        }
    }
}

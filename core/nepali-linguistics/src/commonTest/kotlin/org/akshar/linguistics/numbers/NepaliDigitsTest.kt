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
import kotlin.test.assertNull
import kotlin.test.assertSame

class NepaliDigitsTest {

    @Test
    fun bothDigitSystemsConvertEitherWay() {
        assertEquals("१२३४५६७८९०", NepaliDigits.convert("1234567890", DigitSystem.DEVANAGARI))
        assertEquals("1234567890", NepaliDigits.convert("१२३४५६७८९०", DigitSystem.INTERNATIONAL))
        assertEquals("रु. ५०० (500)", NepaliDigits.convert("रु. ५०० (500)", DigitSystem.FOLLOW_TEXT))
        assertEquals("कोठा 12 र 12", NepaliDigits.convert("कोठा १२ र 12", DigitSystem.INTERNATIONAL))
        assertEquals("कोठा १२ र १२", NepaliDigits.convert("कोठा १२ र 12", DigitSystem.DEVANAGARI))
        val untouched = "कुनै अङ्क छैन"
        assertSame(untouched, NepaliDigits.convert(untouched, DigitSystem.DEVANAGARI))
    }

    @Test
    fun nepaliGrouping() {
        val cases = mapOf(
            0L to "0", 999L to "999", 1_000L to "1000", 9_999L to "9999", 10_000L to "10,000", 123_456L to "1,23,456",
            1_234_567L to "12,34,567", 12_345_678L to "1,23,45,678", 1_000_000_000L to "1,00,00,00,000",
        )
        for ((value, grouped) in cases) {
            assertEquals(grouped, NepaliDigits.format(value, DigitSystem.INTERNATIONAL, grouping = true))
            assertEquals(value.toString(), NepaliDigits.format(value, DigitSystem.INTERNATIONAL, grouping = false))
        }
        assertEquals("१,२३,४५,६७८", NepaliDigits.format(12_345_678L, DigitSystem.DEVANAGARI, grouping = true))
        assertEquals(
            "-१,२३,४५६.७५", NepaliDigits.format(NepaliDecimal(123_456, "75", true), DigitSystem.DEVANAGARI, true),
        )
    }

    @Test
    fun aNumberNeverMixesTheTwoSystems() {
        for (system in listOf(DigitSystem.DEVANAGARI, DigitSystem.INTERNATIONAL)) {
            val written = NepaliDigits.format(NepaliDecimal(9_876_543, "21"), system, grouping = true)
            val devanagari = written.count { NepaliDigits.isDevanagariDigit(it) }
            val international = written.count { NepaliDigits.isInternationalDigit(it) }
            assertEquals(0, if (system == DigitSystem.DEVANAGARI) international else devanagari, written)
        }
        assertNull(NepaliDigits.parse("१2३"))
    }

    @Test
    fun readingWrittenNumbers() {
        assertEquals(NepaliDecimal(12_345_678), NepaliDigits.parse("१,२३,४५,६७८"))
        assertEquals(NepaliDecimal(12_345_678), NepaliDigits.parse("12,345,678"))
        assertEquals(NepaliDecimal(3, "14"), NepaliDigits.parse("३.१४"))
        assertEquals(NepaliDecimal(3, "50"), NepaliDigits.parse("3.50"))
        assertEquals(NepaliDecimal(5, "", true), NepaliDigits.parse("-५"))
        for (bad in listOf(
            "", ",५", "५,", "५..५", "५.", "५a", "९९९९९९९९९९९९९९९९९९९९९",
        )) assertNull(NepaliDigits.parse(bad), bad)
        assertEquals("9841234567", NepaliDigits.digitsOnly("+९७७ ९८४१-२३४५६७").removePrefix("977"))
    }

    @Test
    fun sameValue() {
        assertEquals(true, NepaliDecimal(3, "5").sameValue(NepaliDecimal(3, "50")))
        assertEquals(false, NepaliDecimal(3, "5").sameValue(NepaliDecimal(3, "05")))
        assertEquals(true, NepaliDecimal(0, "", true).sameValue(NepaliDecimal(0)))
        assertEquals(NepaliDecimal(5, "5"), NepaliDecimal.ofQuarters(22))
        assertEquals(NepaliDecimal(1, "75"), NepaliDecimal.ofQuarters(7))
        assertEquals("-3.14", NepaliDecimal(3, "14", true).toPlainString())
    }

    @Test
    fun nepaliPhonePatterns() {
        assertEquals(PhoneKind.MOBILE, NepaliDigits.phoneKind("9841234567"))
        assertEquals(PhoneKind.MOBILE, NepaliDigits.phoneKind("9701234567"))
        assertEquals(PhoneKind.MOBILE, NepaliDigits.phoneKind("9612345678"))
        assertEquals(PhoneKind.LANDLINE, NepaliDigits.phoneKind("014412345"))
        assertEquals(PhoneKind.LANDLINE, NepaliDigits.phoneKind("061523456"))
        for (other in listOf("9541234567", "984123456", "98412345678", "1234567890", "004412345", "12345")) {
            assertNull(NepaliDigits.phoneKind(other), other)
        }
    }
}

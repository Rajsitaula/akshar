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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MixedCaseNamesTest {
    private val list = listOf("DishHome", "McDonald", "WorldLink", "YouTube", "connectIPS", "eSewa", "iPhone")
    private val names = MixedCaseNames.fromText("# header\n# second\n" + list.joinToString("\n", postfix = "\n"))
    private val english = EnglishWordEngine(names = names)
    private val engine = RomanizedNepaliTransliterator(NepaliCoreLexicon.default(), english)

    @Test
    fun findsEveryNameAndNothingElse() {
        for (name in list) assertTrue(name in names, name)
        for (other in listOf("", "e", "esewa", "ESEWA", "eSewaa", "eSew", "YouTub", "Youtube", "zZz", "aAa", "header", "e-Sewa")) {
            assertFalse(other in names, other)
        }
        assertFalse("eSewa" in MixedCaseNames.EMPTY)
        assertTrue("eSewa" in MixedCaseNames.fromText("eSewa"))
        assertFalse("eSewa" in MixedCaseNames.fromText("# only a header"))
    }

    @Test
    fun readsTheCapitalAtTheStartOfASentence() {
        assertTrue("ESewa" in names)
        assertTrue("IPhone" in names)
        assertFalse("WORLDLink" in names)
    }

    @Test
    fun aListedNameStaysAsTyped() {
        for (typed in list + "ESewa") {
            val row = engine.transliterate(typed)
            assertEquals(typed, row.first().text)
            assertTrue(row.none { it.isAutoCommit }, typed)
        }
    }

    @Test
    fun whatWasLearnedForTheSmallLettersDoesNotReplaceTheName() {
        val overlay = UserLexiconOverlay()
        repeat(5) { overlay.recordRomanizedPreference("esewa", "ईसेवा", isVerbatim = false, epochDay = 1) }
        assertEquals("ईसेवा", engine.transliterate("esewa", overlay = overlay).first().text)
        val row = engine.transliterate("eSewa", overlay = overlay)
        assertEquals("eSewa", row.first().text)
        assertTrue(row.none { it.isAutoCommit })
    }
}

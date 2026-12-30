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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SortedLinesTest {
    private val lines = SortedLines.of("# header\nab\tx\nabc\ty z\nb\nbcd\tw")

    @Test
    fun findsWholeKeysOnly() {
        for (key in listOf("ab", "abc", "b", "bcd")) assertTrue(key in lines, key)
        for (key in listOf("", "a", "abcd", "bc", "c", "# header", "header", "x")) assertFalse(key in lines, key)
        assertEquals("x", lines.valueOf("ab"))
        assertEquals("y z", lines.valueOf("abc"))
        assertEquals("w", lines.valueOf("bcd"))
        assertNull(lines.valueOf("a"))
    }

    @Test
    fun anEmptyFileHoldsNothing() {
        for (content in listOf("", "# header", "# header\n")) {
            assertTrue(SortedLines.of(content).isEmpty)
            assertFalse("a" in SortedLines.of(content))
        }
    }
}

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
 * Names that are written with a capital inside (`eSewa`, `YouTube`, `McDonald`), as the bundled
 * `akshar_names_v1.txt` lists them.
 *
 * Only the exact capitals match: a stray Shift in a Nepali word is no name. A word without such a
 * capital is not looked up at all.
 */
class MixedCaseNames private constructor(private val lines: SortedLines) {

    /**
     * `true` when [token] is a listed name. A first letter that the start of a sentence made a
     * capital is read as small when a capital follows it: `ESewa` is `eSewa`.
     */
    operator fun contains(token: String): Boolean {
        var hasInner = false
        for (i in token.indices) {
            val c = token[i]
            if (c !in 'a'..'z' && c !in 'A'..'Z') return false
            if (i > 0 && c in 'A'..'Z') hasInner = true
        }
        if (!hasInner) return false
        if (token in lines) return true
        return token[0] in 'A'..'Z' && token[1] in 'A'..'Z' &&
            token.replaceFirstChar { it.lowercaseChar() } in lines
    }

    companion object {
        val EMPTY = MixedCaseNames(SortedLines.EMPTY)

        /** Reads `akshar_names_v1.txt`: comment lines that start with `#`, then one name a line in ASCII order. */
        fun fromText(text: String): MixedCaseNames = MixedCaseNames(SortedLines.of(text))
    }
}

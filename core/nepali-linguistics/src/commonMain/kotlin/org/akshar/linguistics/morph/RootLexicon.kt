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

package org.akshar.linguistics.morph

import org.akshar.linguistics.NepaliCoreLexicon

/**
 * The lexicon as the analysers see it. With [weakRoots] they also believe rare, very short roots of
 * the unranked list (`घास`, `बाउ`, but also `डिटी`), which a damaged common word often lands on:
 * right for "leave this word alone", wrong for "this word deserves a bonus".
 *
 * Only an entry that is a word can be a root or count as evidence for one: a fragment or a
 * confirmed misspelling ([NepaliCoreLexicon.isRecognized] is false for it) is not seen here, so
 * no form is built on it. A word of the recognition tail is seen only when the lexicon's
 * configuration says so ([NepaliCoreLexicon.mayBeRoot]).
 */
internal open class RootLexicon(private val lexicon: NepaliCoreLexicon, val weakRoots: Boolean) {
    open operator fun contains(word: String): Boolean {
        val flags = lexicon.flagsOf(word)
        return flags >= 0 && lexicon.eligibility.isWord(flags) && lexicon.mayBeRoot(word, flags)
    }

    open fun entry(word: String): NepaliCoreLexicon.Entry? {
        val found = lexicon.entry(word) ?: return null
        return if (lexicon.eligibility.isWord(found.flags) && lexicon.mayBeRoot(word, found.flags)) found else null
    }
}

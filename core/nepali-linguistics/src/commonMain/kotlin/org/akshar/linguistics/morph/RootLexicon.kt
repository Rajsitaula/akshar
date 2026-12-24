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
 */
internal open class RootLexicon(private val lexicon: NepaliCoreLexicon, val weakRoots: Boolean) {
    open operator fun contains(word: String): Boolean = word in lexicon

    open fun entry(word: String): NepaliCoreLexicon.Entry? = lexicon.entry(word)
}

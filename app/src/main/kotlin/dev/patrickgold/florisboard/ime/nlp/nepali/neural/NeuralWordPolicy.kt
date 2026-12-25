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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

/**
 * Which typed words are given to the neural transliteration model.
 *
 * The model was trained on lowercase Latin letters and nothing else, so a token with a digit, a
 * symbol or a letter outside `a` to `z` is never sent to it: such a token keeps its rule-based
 * candidates. One letter alone is left to the rules as well. The upper bound keeps the word and its
 * language tag inside the 34 symbols the default model reads.
 */
object NeuralWordPolicy {
    const val MIN_LETTERS = 2
    const val MAX_LETTERS = 32

    /** `true` when [query], already lowercased, is something the model was trained to read. */
    fun isModelInput(query: String): Boolean =
        query.length in MIN_LETTERS..MAX_LETTERS && query.all { it in 'a'..'z' }
}

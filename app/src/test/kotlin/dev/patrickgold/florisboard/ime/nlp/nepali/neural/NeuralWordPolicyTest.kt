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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which typed tokens are given to the neural model at all. */
class NeuralWordPolicyTest {
    @Test
    fun `plain lowercase words are model input`() {
        for (word in listOf("ma", "namaste", "kathmandu", "a".repeat(NeuralWordPolicy.MAX_LETTERS))) {
            assertTrue(NeuralWordPolicy.isModelInput(word), word)
        }
    }

    @Test
    fun `numbers, addresses, symbols, capitals and other scripts are never model input`() {
        val refused = listOf(
            "", "a", "2081", "ram123", "name@example.com", "a.b", "ghar-ma", "it's", "Ram", "नमस्ते", "na ma",
            "a".repeat(NeuralWordPolicy.MAX_LETTERS + 1),
        )
        for (token in refused) assertFalse(NeuralWordPolicy.isModelInput(token), token)
    }
}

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

package dev.patrickgold.florisboard.ime.nlp

import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** In which fields typing may ask the word language model. No model is loaded in these tests. */
class AksharLanguageModelsTest {
    @Test
    fun `a password field of any kind never asks the model`() {
        val passwords = listOf(
            InputAttributes.Variation.PASSWORD,
            InputAttributes.Variation.VISIBLE_PASSWORD,
            InputAttributes.Variation.WEB_PASSWORD,
        )
        for (variation in passwords) {
            assertFalse(
                AksharLanguageModels.isAllowedForField(KeyVariation.NORMAL, variation, InputAttributes.Type.TEXT),
                "$variation",
            )
        }
        assertFalse(
            AksharLanguageModels.isAllowedForField(
                KeyVariation.PASSWORD,
                InputAttributes.Variation.NORMAL,
                InputAttributes.Type.TEXT,
            ),
        )
    }

    @Test
    fun `number, phone and date fields and email address fields do not ask the model`() {
        for (type in listOf(InputAttributes.Type.NUMBER, InputAttributes.Type.PHONE, InputAttributes.Type.DATETIME)) {
            assertFalse(
                AksharLanguageModels.isAllowedForField(KeyVariation.NORMAL, InputAttributes.Variation.NORMAL, type),
                "$type",
            )
        }
        assertFalse(
            AksharLanguageModels.isAllowedForField(
                KeyVariation.NORMAL,
                InputAttributes.Variation.EMAIL_ADDRESS,
                InputAttributes.Type.TEXT,
            ),
        )
    }

    @Test
    fun `an ordinary text field may ask the model`() {
        assertTrue(
            AksharLanguageModels.isAllowedForField(
                KeyVariation.NORMAL,
                InputAttributes.Variation.NORMAL,
                InputAttributes.Type.TEXT,
            ),
        )
    }

    @Test
    fun `without an installed pack there is no model for any field`() {
        assertNull(AksharLanguageModels.current)
        assertNull(
            AksharLanguageModels.typingModelFor(
                KeyVariation.NORMAL,
                InputAttributes.Variation.NORMAL,
                InputAttributes.Type.TEXT,
            ),
        )
        assertTrue(AksharLanguageModels.packs.isEmpty())
        // Releasing when nothing was loaded is safe.
        AksharLanguageModels.release()
        assertNull(AksharLanguageModels.current)
    }
}

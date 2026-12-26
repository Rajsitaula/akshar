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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.akshar.linguistics.NepaliFullStopSession
import org.junit.jupiter.api.Test

/**
 * The Android side of the full stop key: which editor fields count as prose. The rules themselves
 * are tested in `:core:nepali-linguistics` (`NepaliFullStopSessionTest`).
 */
class NepaliFullStopFieldPolicyTest {

    private fun after(textBefore: String, isProseField: Boolean): String = NepaliFullStopSession()
        .onFullStopTap(textBefore, textBefore.length, isProseField, isConsecutiveTap = false).insert

    @Test
    fun `password, email, URI, number, phone and date fields keep a literal period`() {
        fun prose(
            key: KeyVariation = KeyVariation.NORMAL,
            input: InputAttributes.Variation = InputAttributes.Variation.NORMAL,
            type: InputAttributes.Type = InputAttributes.Type.TEXT,
        ) = AksharInputPolicy.isAutoCommitAllowedForField(key, input, type)

        val technical = listOf(
            prose(key = KeyVariation.URI, input = InputAttributes.Variation.URI),
            prose(key = KeyVariation.EMAIL_ADDRESS, input = InputAttributes.Variation.EMAIL_ADDRESS),
            prose(key = KeyVariation.PASSWORD, input = InputAttributes.Variation.PASSWORD),
            prose(type = InputAttributes.Type.NUMBER),
            prose(type = InputAttributes.Type.PHONE),
            prose(type = InputAttributes.Type.DATETIME),
        )
        for (isProse in technical) {
            assertFalse(isProse)
            assertEquals(".", after("", isProse))
            assertEquals(".", after("ghar", isProse))
        }
        assertTrue(prose())
    }
}

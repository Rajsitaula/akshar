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

/** Rules found with the first Akshar Lab snapshot (its training entries only). */
class ChatSpellingAndAgreementTest {
    private val words = RomanizedNepaliTransliterator(
        NepaliCoreLexicon.default(),
        EnglishWordEngine.builtIn(),
        TransliterationEnhancementConfig.ARCHITECTURE_A,
    )
    private val sentences = RomanizedSentenceTransliterator(words)

    private fun first(roman: String): String = words.transliterate(roman).first().text

    private fun sentence(roman: String): String = sentences.transliterate(roman).output

    @Test
    fun xhIsChhInChatSpelling() {
        assertEquals("हुन्छ", first("hunxha"))
        assertEquals("छ", first("xha"))
        assertEquals("के छ", sentence("k xha"))
        assertEquals("exhibition", NepaliPhonetics.chatXhAsChh("exhibition"))
        assertEquals("hunxa", NepaliPhonetics.chatXhAsChh("hunxa"))
    }

    @Test
    fun politeRequestsOfAnyKnownVerb() {
        assertEquals("खानुस्", first("khanus"))
        assertEquals("पिउनुस्", first("piunus"))
        assertEquals("जानुस्", first("janus"))
        assertEquals("नखानुस्", first("nakhanus"))
        assertEquals("गर्नुस्", first("garnus"))
    }

    @Test
    fun hamiTakesTheFirstPersonEnding() {
        assertEquals("हामी जान्छौँ", sentence("hami janchhau"))
        assertEquals("हामी आएका छौँ", sentence("hami aayeka chhau"))
        assertEquals("तिमी जान्छौ", sentence("timi janchhau"))
        assertEquals("तिमी आएका छौ", sentence("timi aayeka chhau"))
    }

    @Test
    fun rainIsOfferedNextToYear() {
        // A word is committed before the next one is typed, so `barsha` alone cannot know that `yaam`
        // follows: the year stays first and the rain is one tap away.
        assertEquals(listOf("वर्ष", "वर्षा"), words.transliterate("barsha").take(2).map { it.text })
        assertEquals("नयाँ वर्ष", sentence("naya barsha"))
    }
}

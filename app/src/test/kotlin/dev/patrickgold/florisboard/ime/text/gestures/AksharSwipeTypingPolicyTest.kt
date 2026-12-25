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

package dev.patrickgold.florisboard.ime.text.gestures

import dev.patrickgold.florisboard.ime.core.AksharDefaultSubtypes
import dev.patrickgold.florisboard.ime.keyboard.KeyboardMode
import dev.patrickgold.florisboard.ime.keyboard.extCoreLayout
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliDevanagariProvider
import dev.patrickgold.florisboard.ime.nlp.nepali.NepaliRomanizedProvider
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import org.akshar.linguistics.AksharBinaryLexicon
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DictionaryRow
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.LexiconTier
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AksharSwipeTypingPolicyTest {

    private val lexicon = NepaliCoreLexicon.default()
    private val englishEngine = EnglishWordEngine.builtIn()
    private val transliterator = RomanizedNepaliTransliterator(
        lexicon = lexicon,
        englishEngine = englishEngine,
        enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
    )

    @Test
    fun `routingMode enables English QWERTY and Romanized Nepali and suppresses Bakaman and Alphabet`() {
        assertEquals(
            GlideRoutingMode.LATIN_DIRECT,
            AksharSwipeTypingPolicy.routingModeFor(AksharDefaultSubtypes.ENGLISH_QWERTY),
        )
        assertEquals(
            GlideRoutingMode.ROMANIZED_NEPALI,
            AksharSwipeTypingPolicy.routingModeFor(AksharDefaultSubtypes.ROMANIZED_NEPALI),
        )
        assertEquals(
            GlideRoutingMode.DISABLED,
            AksharSwipeTypingPolicy.routingModeFor(AksharDefaultSubtypes.TRADITIONAL_BAKAMAN),
        )
        assertEquals(
            GlideRoutingMode.DISABLED,
            AksharSwipeTypingPolicy.routingModeFor(AksharDefaultSubtypes.DIRECT_NEPALI_ALPHABET),
        )
        assertEquals(
            GlideRoutingMode.DISABLED,
            AksharSwipeTypingPolicy.routingModeFor(AksharDefaultSubtypes.UNICODE_PHONETIC),
        )
        assertEquals(
            GlideRoutingMode.DISABLED,
            AksharSwipeTypingPolicy.routingModeForLayout("nepali_unicode_phonetic"),
        )
        assertTrue("nepali_unicode_phonetic" in AksharSwipeTypingPolicy.SUPPRESSED_LAYOUT_IDS)
        assertEquals(
            GlideRoutingMode.DISABLED,
            AksharSwipeTypingPolicy.routingModeForLayout("nepali_bakaman_preeti"),
        )
        assertEquals(
            GlideRoutingMode.DISABLED,
            AksharSwipeTypingPolicy.routingModeForLayout("custom_layout", NepaliDevanagariProvider.ProviderId),
        )
        assertEquals(
            GlideRoutingMode.ROMANIZED_NEPALI,
            AksharSwipeTypingPolicy.routingModeForLayout("qwerty", NepaliRomanizedProvider.ProviderId),
        )
    }

    @Test
    fun `isGlideAllowed suppresses Bakaman, Preeti, Alphabet, password fields, and non-character modes`() {
        val preetiSubtype = AksharDefaultSubtypes.TRADITIONAL_BAKAMAN.copy(
            layoutMap = AksharDefaultSubtypes.TRADITIONAL_BAKAMAN.layoutMap.copy(
                characters = extCoreLayout("nepali_bakaman_preeti"),
            ),
        )

        // Allowed for English QWERTY and Romanized Nepali when user enables glide typing
        assertTrue(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.ENGLISH_QWERTY,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertTrue(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.ROMANIZED_NEPALI,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )

        // Automatically suppressed on Bakaman, Preeti Half-Shift, and Direct Alphabet even if enabled
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.TRADITIONAL_BAKAMAN,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = preetiSubtype,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.DIRECT_NEPALI_ALPHABET,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.UNICODE_PHONETIC,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )

        // Suppressed when preference disabled, password field, raw editor, or symbol/numeric mode
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.ROMANIZED_NEPALI,
                userGlideEnabled = false,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.ENGLISH_QWERTY,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.PASSWORD,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.ENGLISH_QWERTY,
                userGlideEnabled = true,
                isRichInputEditor = false,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.CHARACTERS,
            )
        )
        assertFalse(
            AksharSwipeTypingPolicy.isGlideAllowed(
                subtype = AksharDefaultSubtypes.ROMANIZED_NEPALI,
                userGlideEnabled = true,
                isRichInputEditor = true,
                keyVariation = KeyVariation.NORMAL,
                keyboardMode = KeyboardMode.SYMBOLS,
            )
        )
    }

    @Test
    fun `buildRomanizedGlideVocabulary populates common Romanized Nepali and code-switch words`() {
        val vocab = AksharSwipeTypingPolicy.buildRomanizedGlideVocabulary(lexicon)
        assertTrue(vocab.size >= 500, "Expected rich Romanized glide vocabulary, got ${vocab.size}")
        assertTrue("namaste" in vocab, "Expected 'namaste' in Romanized glide vocabulary")
        assertTrue("nepal" in vocab, "Expected 'nepal' in Romanized glide vocabulary")
        assertTrue("dhanyabad" in vocab, "Expected 'dhanyabad' in Romanized glide vocabulary")
        assertTrue("office" in vocab, "Expected bilingual code-switch word 'office'")
        assertTrue(vocab.keys.all { token -> token.length in 2..20 && token.all { it in 'a'..'z' } })
        assertTrue(vocab.values.all { weight -> weight in 0.05..1.0 })
    }

    @Test
    fun `resolveGlideSuggestions pipes Romanized Nepali swipe outputs into ranked Devanagari candidates`() {
        val namasteResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = listOf("namaste", "namaskar", "name"),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
        )
        assertEquals("नमस्ते", namasteResult.primaryCommitText)
        assertEquals("namaste", namasteResult.rawSourceText)
        assertTrue(namasteResult.candidates.any { it.text == "नमस्ते" && !it.isVerbatim })
        assertTrue(namasteResult.candidates.any { it.text == "namaste" && it.isVerbatim })

        val nepalResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = listOf("nepal"),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
        )
        assertEquals("नेपाल", nepalResult.primaryCommitText)

        // Contextual bigram boost: "मेरो" + swiped "naam" -> "नाम"
        val contextResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = listOf("naam"),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            previousNepaliWord = "मेरो",
            englishEngine = englishEngine,
        )
        assertEquals("नाम", contextResult.primaryCommitText)
    }

    @Test
    fun `resolveGlideSuggestions preserves English code-switching, direct Latin, and blocks disabled layouts`() {
        val codeSwitchResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = listOf("office"),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
        )
        assertEquals("office", codeSwitchResult.primaryCommitText)

        val latinResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = listOf("hello", "help", "hello"),
            routingMode = GlideRoutingMode.LATIN_DIRECT,
            transliterator = transliterator,
        )
        assertEquals("hello", latinResult.primaryCommitText)
        assertEquals(listOf("hello", "help"), latinResult.candidates.map { it.text })

        val disabledResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = listOf("namaste"),
            routingMode = GlideRoutingMode.DISABLED,
            transliterator = transliterator,
        )
        assertNull(disabledResult.primaryCommitText)
        assertTrue(disabledResult.candidates.isEmpty())

        val emptyResult = AksharSwipeTypingPolicy.resolveGlideSuggestions(
            rawGlideWords = emptyList(),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
        )
        assertNull(emptyResult.primaryCommitText)
        assertNotNull(emptyResult.candidates)
        assertTrue(emptyResult.candidates.isEmpty())
    }

    @Test
    fun `transliteration-aided multi-hypothesis fusion rescues grazed Nepali swipes and OOV paths`() {
        // Slightly grazed geometric top hypothesis ("ramto", OOV) vs close runner-up ("ramro", attested)
        val rescued = AksharSwipeTypingPolicy.resolveScoredGlideSuggestions(
            hypotheses = listOf(
                ScoredGlideHypothesis("ramto", 0.94),
                ScoredGlideHypothesis("ramro", 0.90),
            ),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
        )
        assertEquals("राम्रो", rescued.primaryCommitText)
        assertEquals("ramro", rescued.rawSourceText)

        // Architecture A informal chat words swipe directly into accurate Devanagari
        val chatSwipe = AksharSwipeTypingPolicy.resolveScoredGlideSuggestions(
            hypotheses = listOf(ScoredGlideHypothesis("testo", 1.0)),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
        )
        assertEquals("त्यस्तो", chatSwipe.primaryCommitText)

        // OOV proper noun outside swipe vocabulary recovered via direct key-path fallback
        val oovFallback = AksharSwipeTypingPolicy.resolveScoredGlideSuggestions(
            hypotheses = emptyList(),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
            keyPathFallback = "sankhuwasabha",
        )
        assertNotNull(oovFallback.primaryCommitText)
        assertTrue(oovFallback.primaryCommitText!!.any { it in '\u0900'..'\u097F' })
    }

    @Test
    fun `English swipe typing reranks close geometric hypotheses with bigram context and enriches Romanized vocab`() {
        // "good" + close geometric tie between "mowing" and "morning" -> "morning" wins via bigram
        val contextualEnglish = AksharSwipeTypingPolicy.resolveScoredGlideSuggestions(
            hypotheses = listOf(
                ScoredGlideHypothesis("mowing", 0.93),
                ScoredGlideHypothesis("morning", 0.90),
            ),
            routingMode = GlideRoutingMode.LATIN_DIRECT,
            transliterator = transliterator,
            previousWord = "good",
            englishEngine = englishEngine,
        )
        assertEquals("morning", contextualEnglish.primaryCommitText)

        // Romanized vocabulary includes Architecture A chat aliases, English words, and personal overlay
        val overlay = UserLexiconOverlay().apply {
            addWord("मेरोनाम", frequency = 900, localeTag = "ne")
            addShortcut("gm", "शुभ प्रभात")
        }
        val vocab = AksharSwipeTypingPolicy.buildRomanizedGlideVocabulary(
            lexicon = lexicon,
            englishEngine = englishEngine,
            overlay = overlay,
        )
        assertTrue("testo" in vocab, "Expected Architecture A alias 'testo'")
        assertTrue("vayo" in vocab, "Expected Architecture A alias 'vayo'")
        assertTrue("xaina" in vocab, "Expected Architecture A alias 'xaina'")
        assertTrue("gm" in vocab, "Expected user shortcut 'gm'")
        assertTrue("morning" in vocab, "Expected English code-switch word 'morning'")
        assertTrue("farkera" in vocab, "Expected productive verb inflection 'farkera'")
        assertTrue("sarkar" in vocab, "Expected schwa-deleted form 'sarkar'")
        assertTrue("ghatna" in vocab, "Expected schwa-deleted form 'ghatna'")
    }

    @Test
    fun `evaluateScoredGlideSuggestions exposes separate trace stages and avoids softmax bias`() {
        // Everyday words with multiple valid Devanagari readings (ghar -> घर/घार/घर्र) must
        // never lose to an attested runner-up stem with a single reading (ghasr -> घस्र).
        val competingLexicon = NepaliCoreLexicon.fromText(
            """
            घर 933 ghar
            घार 596
            घर्र 596
            घस्र 596
            """.trimIndent(),
        )
        val competingTransliterator = RomanizedNepaliTransliterator(
            lexicon = competingLexicon,
            englishEngine = englishEngine,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val trace = AksharSwipeTypingPolicy.evaluateScoredGlideSuggestions(
            hypotheses = listOf(
                ScoredGlideHypothesis("ghar", 1.0),
                ScoredGlideHypothesis("ghasr", 0.90),
            ),
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = competingTransliterator,
            englishEngine = englishEngine,
            keyPathFallback = "ghar",
            lexicon = competingLexicon,
        )
        assertEquals(GlideRoutingMode.ROMANIZED_NEPALI, trace.routingMode)
        assertEquals("ghar", trace.capturedKeyPath)
        assertEquals(listOf("ghar", "ghasr"), trace.classifierHypotheses.map { it.word })
        assertEquals("ghar", trace.chosenRomanToken)
        assertEquals("घर", trace.finalOutput)
        assertEquals("घर", trace.resolvedResult.primaryCommitText)
    }

    /** A dictionary in which two everyday-looking words are stored as rare, as rates sometimes say. */
    private fun tieredLexicon(): NepaliCoreLexicon {
        fun row(word: String, frequency: Int, tier: LexiconTier) =
            DictionaryRow(word, frequency = frequency, flags = LexiconTier.withTier(0, tier))
        val rows = listOf(
            row("झोल", 255, LexiconTier.RARE),
            row("झोला", 365, LexiconTier.COMMON),
            row("पानी", 300, LexiconTier.RARE),
            row("पनि", 900, LexiconTier.COMMON),
        )
        return AksharDictionaryLoader.loadNepaliBinaryLexicon(AksharBinaryLexicon.encode(rows))
    }

    @Test
    fun `swipeSpellings lists the spellings the vocabulary builder gives an entry`() {
        val tiered = tieredLexicon()
        // A final inherent a may be left out; a final aa may not.
        val policy = AksharSwipeTypingPolicy
        assertEquals(setOf("jhola", "jhol"), policy.swipeSpellings("झोल", tiered, richVariants = false))
        assertEquals(setOf("jhola"), policy.swipeSpellings("झोला", tiered, richVariants = true))
        val vocab = AksharSwipeTypingPolicy.buildRomanizedGlideVocabulary(lexicon = tiered)
        for (word in listOf("झोल", "झोला", "पानी", "पनि")) {
            val spellings = AksharSwipeTypingPolicy.swipeSpellings(word, tiered, richVariants = false)
            assertTrue(spellings.isNotEmpty() && vocab.keys.containsAll(spellings), "$word: $spellings")
        }
    }

    @Test
    fun `a token only a penalized entry spells resolves to that entry`() {
        val tiered = tieredLexicon()
        val tieredTransliterator = RomanizedNepaliTransliterator(
            lexicon = tiered,
            englishEngine = englishEngine,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        fun resolve(vararg hypotheses: Pair<String, Double>) = AksharSwipeTypingPolicy.resolveScoredGlideSuggestions(
            hypotheses = hypotheses.map { ScoredGlideHypothesis(it.first, it.second) },
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = tieredTransliterator,
            englishEngine = englishEngine,
            lexicon = tiered,
        )
        // The path that ends on l is the rare word's own spelling; no ordinary word is spelled so.
        assertEquals("झोल", resolve("jhol" to 1.0, "jhola" to 0.8).primaryCommitText)
        // The path that goes on to a is the ordinary word, as before.
        assertEquals("झोला", resolve("jhola" to 1.0, "jhol" to 0.8).primaryCommitText)
        // An ordinary word that spells the token keeps its place before a rare one that also does.
        assertEquals("पनि", resolve("pani" to 1.0).primaryCommitText)
    }
}

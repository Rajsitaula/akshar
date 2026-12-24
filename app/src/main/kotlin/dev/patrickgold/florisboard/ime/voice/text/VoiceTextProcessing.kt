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

package dev.patrickgold.florisboard.ime.voice.text

import dev.patrickgold.florisboard.ime.nlp.nepali.AksharLinguisticsStore
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.numbers.NumberOptions

/**
 * Connects the voice text stage to the lexicon the keyboard already holds.
 *
 * Nothing is loaded here. [AksharLinguisticsStore.nepaliLexicon] is the same instance suggestions
 * and autocorrect use, and [AksharLinguisticsStore.userOverlay] carries the user's personal and
 * blocked words, so a word the user taught the keyboard is never "corrected" by dictation.
 *
 * The store starts with a small built-in lexicon and swaps in the full one after
 * `AksharLinguisticsStore.ensureLoaded(context)`. The processor is therefore rebuilt whenever the
 * store's lexicon instance changes; callers should ask for a composer at the start of each
 * dictation session and not keep one across sessions.
 */
object VoiceTextProcessing {

    @Volatile
    private var cachedLexicon: NepaliCoreLexicon? = null

    @Volatile
    private var cachedNumbers: NumberOptions? = null

    @Volatile
    private var cachedProcessor: NepaliSpeechPostProcessor? = null

    /**
     * The processor bound to the keyboard's current Nepali lexicon and user overlay. [numbers] is how
     * dictated numbers are written ([VoiceNumberStyle.options]); `null` leaves them as spoken.
     */
    fun processor(numbers: NumberOptions? = null): NepaliSpeechPostProcessor {
        val lexicon = AksharLinguisticsStore.nepaliLexicon
        val current = cachedProcessor
        if (current != null && cachedLexicon === lexicon && cachedNumbers == numbers) return current
        val created = NepaliSpeechPostProcessor(lexicon, AksharLinguisticsStore.userOverlay, numbers = numbers)
        cachedLexicon = lexicon
        cachedNumbers = numbers
        cachedProcessor = created
        return created
    }

    /** A composer for one dictation session that starts with [textBeforeCursor] in front of the cursor. */
    fun newComposer(textBeforeCursor: String, numbers: NumberOptions? = null): VoiceCommitComposer =
        VoiceCommitComposer(processor(numbers), textBeforeCursor)
}

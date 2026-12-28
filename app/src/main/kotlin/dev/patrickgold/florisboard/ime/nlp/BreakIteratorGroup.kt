/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

import android.icu.text.BreakIterator
import dev.patrickgold.florisboard.lib.FlorisLocale
import java.util.concurrent.ConcurrentHashMap

open class BreakIteratorGroup {
    private class SyncBreakIterator(val iterator: BreakIterator)

    private val charInstances = ConcurrentHashMap<FlorisLocale, SyncBreakIterator>()

    private val wordInstances = ConcurrentHashMap<FlorisLocale, SyncBreakIterator>()

    private val sentenceInstances = ConcurrentHashMap<FlorisLocale, SyncBreakIterator>()

    fun <R> characterSync(locale: FlorisLocale, action: (BreakIterator) -> R): R {
        val instance = charInstances.computeIfAbsent(locale) {
            SyncBreakIterator(BreakIterator.getCharacterInstance(locale.base))
        }
        return synchronized(instance) { action(instance.iterator) }
    }

    fun <R> wordSync(locale: FlorisLocale, action: (BreakIterator) -> R): R {
        val instance = wordInstances.computeIfAbsent(locale) {
            SyncBreakIterator(BreakIterator.getWordInstance(locale.base))
        }
        return synchronized(instance) { action(instance.iterator) }
    }

    fun <R> sentenceSync(locale: FlorisLocale, action: (BreakIterator) -> R): R {
        val instance = sentenceInstances.computeIfAbsent(locale) {
            SyncBreakIterator(BreakIterator.getSentenceInstance(locale.base))
        }
        return synchronized(instance) { action(instance.iterator) }
    }

    suspend fun <R> character(locale: FlorisLocale, action: (BreakIterator) -> R): R =
        characterSync(locale, action)

    suspend fun <R> word(locale: FlorisLocale, action: (BreakIterator) -> R): R =
        wordSync(locale, action)

    suspend fun <R> sentence(locale: FlorisLocale, action: (BreakIterator) -> R): R =
        sentenceSync(locale, action)

    /** Non-blocking synchronous grapheme count from the start of [text], with printable ASCII fast-path. */
    fun measureUCharsSync(
        text: String,
        numUnicodeChars: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int {
        if (text.isEmpty() || numUnicodeChars <= 0) return 0
        if (text.length == 1 && !text[0].isSurrogate()) return 1
        val limit = minOf(numUnicodeChars, text.length)
        var allSimpleAscii = true
        for (i in 0 until limit) {
            val c = text[i].code
            if (c < 0x20 || c > 0x7E) {
                allSimpleAscii = false
                break
            }
        }
        if (allSimpleAscii && (limit == text.length || text[limit].code in 0x20..0x7E)) {
            return limit
        }
        return characterSync(locale) {
            it.setText(text)
            val start = it.first()
            var end: Int
            var n = 0
            do {
                end = it.next()
            } while (end != BreakIterator.DONE && ++n < numUnicodeChars)
            (if (end == BreakIterator.DONE) text.length else end) - start
        }.coerceIn(0, text.length)
    }

    /** Non-blocking synchronous grapheme count from the end of [text], with printable ASCII fast-path. */
    fun measureLastUCharsSync(
        text: String,
        numUnicodeChars: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int {
        if (text.isEmpty() || numUnicodeChars <= 0) return 0
        if (text.length == 1 && !text[0].isSurrogate()) return 1
        val limit = minOf(numUnicodeChars, text.length)
        val startIdx = text.length - limit
        var allSimpleAscii = true
        for (i in startIdx until text.length) {
            val c = text[i].code
            if (c < 0x20 || c > 0x7E) {
                allSimpleAscii = false
                break
            }
        }
        if (allSimpleAscii && (startIdx == 0 || text[startIdx - 1].code in 0x20..0x7E)) {
            return limit
        }
        return characterSync(locale) {
            it.setText(text)
            val end = it.last()
            var start: Int
            var n = 0
            do {
                start = it.previous()
            } while (start != BreakIterator.DONE && ++n < numUnicodeChars)
            end - (if (start == BreakIterator.DONE) 0 else start)
        }.coerceIn(0, text.length)
    }

    suspend fun measureUChars(
        text: String,
        numUnicodeChars: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int = measureUCharsSync(text, numUnicodeChars, locale)

    suspend fun measureLastUChars(
        text: String,
        numUnicodeChars: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int = measureLastUCharsSync(text, numUnicodeChars, locale)

    fun measureUWordsSync(
        text: String,
        numUnicodeWords: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int {
        return wordSync(locale) {
            it.setText(text)
            val start = it.first()
            var end: Int
            var n = 0
            do {
                end = it.next()
                if (it.ruleStatus != BreakIterator.WORD_NONE) n++
            } while (end != BreakIterator.DONE && n < numUnicodeWords)
            (if (end == BreakIterator.DONE) text.length else end) - start
        }.coerceIn(0, text.length)
    }

    fun measureLastUWordsSync(
        text: String,
        numUnicodeWords: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int {
        return wordSync(locale) {
            it.setText(text)
            val end = it.last()
            var start: Int
            var n = 0
            do {
                if (it.ruleStatus != BreakIterator.WORD_NONE) n++
                start = it.previous()
            } while (start != BreakIterator.DONE && n < numUnicodeWords)
            end - (if (start == BreakIterator.DONE) 0 else start)
        }.coerceIn(0, text.length)
    }

    suspend fun measureUWords(
        text: String,
        numUnicodeWords: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int = measureUWordsSync(text, numUnicodeWords, locale)

    suspend fun measureLastUWords(
        text: String,
        numUnicodeWords: Int,
        locale: FlorisLocale = FlorisLocale.default(),
    ): Int = measureLastUWordsSync(text, numUnicodeWords, locale)
}

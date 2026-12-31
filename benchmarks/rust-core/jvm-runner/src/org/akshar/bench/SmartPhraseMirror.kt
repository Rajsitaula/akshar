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

package org.akshar.bench

import java.text.Normalizer
import java.util.Locale

/**
 * Pure-Kotlin mirror of Smart Phrase matching from branch `feat/smart-phrase` (commit 32bce54f4,
 * `app/src/main/kotlin/dev/patrickgold/florisboard/ime/smartphrase/SmartPhrase.kt` and
 * `SmartPhraseIndex.kt`). Kept in the standalone benchmark runner because `experiment/rust-core`
 * does not merge `feat/smart-phrase` yet and `-Pakshar.kmpOnly=true` excludes `:app`.
 */
data class BenchSmartPhrase(
    val id: Long,
    val text: String,
    val nepaliShortcut: String? = null,
    val romanShortcut: String? = null,
) {
    val shortcuts: List<String> get() = listOfNotNull(nepaliShortcut, romanShortcut)
}

data class BenchSmartPhraseMatch(val phrase: BenchSmartPhrase, val typed: String)

object BenchSmartPhraseRules {
    const val MAX_TEXT_CHARS: Int = 10_000
    const val MAX_SHORTCUT_CHARS: Int = 32
    const val MAX_PHRASES: Int = 2_000

    fun shortcutKey(shortcut: String): String {
        val visible = if (shortcut.any(::isJoiner)) shortcut.filterNot(::isJoiner) else shortcut
        return Normalizer.normalize(visible, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }

    private fun isJoiner(ch: Char): Boolean = ch == '\u200C' || ch == '\u200D'
}

class BenchSmartPhraseIndex(val phrases: List<BenchSmartPhrase>) {
    private val byKey = HashMap<String, BenchSmartPhrase>(phrases.size * 2).apply {
        for (phrase in phrases) {
            for (shortcut in phrase.shortcuts) {
                putIfAbsent(BenchSmartPhraseRules.shortcutKey(shortcut), phrase)
            }
        }
    }

    fun match(textBefore: CharSequence, textAfter: CharSequence, composing: String): BenchSmartPhraseMatch? {
        if (byKey.isEmpty() || textBefore.isEmpty()) return null
        if (textAfter.isNotEmpty() && isWordChar(textAfter[0])) return null
        var start = textBefore.length
        val limit = textBefore.length - MAX_TYPED_CHARS
        while (start > 0 && start >= limit && !textBefore[start - 1].isWhitespace()) start--
        if (start >= limit) lookUp(textBefore.substring(start))?.let { return it }
        if (composing.isEmpty() || composing.length > MAX_TYPED_CHARS || !textBefore.endsWith(composing)) {
            return null
        }
        return lookUp(composing)
    }

    private fun lookUp(typed: String): BenchSmartPhraseMatch? {
        if (typed.isEmpty()) return null
        return byKey[BenchSmartPhraseRules.shortcutKey(typed)]?.let { BenchSmartPhraseMatch(it, typed) }
    }

    fun search(query: String): List<BenchSmartPhrase> {
        val key = BenchSmartPhraseRules.shortcutKey(query.trim())
        if (key.isEmpty()) return phrases
        val (first, others) = phrases.partition { phrase ->
            phrase.shortcuts.any { BenchSmartPhraseRules.shortcutKey(it).startsWith(key) }
        }
        return first + others.filter { phrase ->
            BenchSmartPhraseRules.shortcutKey(phrase.text).contains(key) ||
                phrase.shortcuts.any { BenchSmartPhraseRules.shortcutKey(it).contains(key) }
        }
    }

    companion object {
        val EMPTY = BenchSmartPhraseIndex(emptyList())
        private const val MAX_TYPED_CHARS = BenchSmartPhraseRules.MAX_SHORTCUT_CHARS * 2

        private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || when (ch.category) {
            CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK -> true
            else -> ch == '\u200C' || ch == '\u200D'
        }
    }
}

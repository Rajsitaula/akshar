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
package dev.patrickgold.florisboard.ime.smartphrase

/** [typed] is the text before the cursor that [phrase] replaces, exactly as it stands in the editor. */
data class SmartPhraseMatch(val phrase: SmartPhrase, val typed: String)

/**
 * All saved phrases with a hash lookup of their shortcuts. Immutable, so the typing thread reads it
 * without a lock and without touching the disk.
 */
class SmartPhraseIndex(val phrases: List<SmartPhrase>) {
    private val byKey = HashMap<String, SmartPhrase>(phrases.size * 2).apply {
        for (phrase in phrases) for (shortcut in phrase.shortcuts) {
            putIfAbsent(SmartPhraseRules.shortcutKey(shortcut), phrase)
        }
    }

    fun byId(id: Long): SmartPhrase? = phrases.firstOrNull { it.id == id }

    fun byShortcut(shortcut: String): SmartPhrase? = byKey[SmartPhraseRules.shortcutKey(shortcut)]

    /**
     * The phrase whose shortcut stands directly before the cursor. The whole run of characters up to
     * the last white space is tried first, so `/home` works as a shortcut, then the [composing] word,
     * so `(ias` offers the phrase of `ias` and keeps the bracket.
     *
     * Nothing matches while the cursor is inside a word.
     */
    fun match(textBefore: CharSequence, textAfter: CharSequence, composing: String): SmartPhraseMatch? {
        if (byKey.isEmpty() || textBefore.isEmpty()) return null
        if (textAfter.isNotEmpty() && isWordChar(textAfter[0])) return null
        var start = textBefore.length
        val limit = textBefore.length - MAX_TYPED_CHARS
        while (start > 0 && start >= limit && !textBefore[start - 1].isWhitespace()) start--
        if (start >= limit) lookUp(textBefore.substring(start))?.let { return it }
        if (composing.isEmpty() || composing.length > MAX_TYPED_CHARS || !textBefore.endsWith(composing)) return null
        return lookUp(composing)
    }

    private fun lookUp(typed: String): SmartPhraseMatch? {
        if (typed.isEmpty()) return null
        return byKey[SmartPhraseRules.shortcutKey(typed)]?.let { SmartPhraseMatch(it, typed) }
    }

    /** Phrases whose text or shortcut contains [query]. Shortcuts that start with it come first. */
    fun search(query: String): List<SmartPhrase> {
        val key = SmartPhraseRules.shortcutKey(query.trim())
        if (key.isEmpty()) return phrases
        val (first, others) = phrases.partition { phrase ->
            phrase.shortcuts.any { SmartPhraseRules.shortcutKey(it).startsWith(key) }
        }
        return first + others.filter { phrase ->
            SmartPhraseRules.shortcutKey(phrase.text).contains(key) ||
                phrase.shortcuts.any { SmartPhraseRules.shortcutKey(it).contains(key) }
        }
    }

    companion object {
        val Empty = SmartPhraseIndex(emptyList())

        /** A typed shortcut may hold joiners that its key does not count. */
        private const val MAX_TYPED_CHARS = SmartPhraseRules.MAX_SHORTCUT_CHARS * 2

        private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || when (ch.category) {
            CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK -> true
            else -> ch == '\u200C' || ch == '\u200D'
        }
    }
}

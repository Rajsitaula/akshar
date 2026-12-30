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

/** Why an alias input is not the preferred written form. The label is the third TSV column. */
enum class LexiconAliasKind(val label: String) {
    /** A confirmed incorrect spelling. */
    MISSPELLING("misspelling"),

    /** The same word with a missing or an extra invisible joiner. */
    JOINER("joiner"),

    /** The members of a conjunct typed in the wrong order. */
    CONJUNCT_ORDER("conjunct-order"),

    /** The eyelash form of `र` written without its joiner, or the reverse. */
    EYELASH("eyelash"),

    /** An accepted spelling that is not the leading one. It is valid and is never corrected away. */
    VARIANT("variant"),

    /** A kind this version does not know. Treated like [VARIANT]: reported, never corrected. */
    OTHER("other");

    /** True when text that equals the input should be replaced by the preferred form. */
    val isCorrection: Boolean get() = this != VARIANT && this != OTHER

    companion object {
        fun ofLabel(label: String): LexiconAliasKind {
            val wanted = label.trim().lowercase()
            for (kind in entries) if (kind.label == wanted) return kind
            return OTHER
        }
    }
}

/** One row of the alias table: [input] is written [preferred]. */
data class LexiconAlias(val input: String, val preferred: String, val kind: LexiconAliasKind)

/**
 * The correction alias table that ships next to the lexicon (`akshar_ne_aliases_v1.tsv`).
 *
 * Format: UTF-8, a first line `# akshar-aliases-v1`, then `input<TAB>preferred<TAB>kind` rows.
 * `input` is what a person may type or what an old source contained, `preferred` is a lexicon
 * entry. An input is never offered as output; it only leads to its preferred form.
 *
 * The table is a small pair of parallel sorted arrays. It holds no copy of the dictionary: the
 * preferred forms are looked up in the lexicon when they are needed. A missing or empty file
 * gives [EMPTY], and every lookup then answers `null`.
 */
class LexiconAliasTable private constructor(
    private val inputs: Array<String>,
    private val preferred: Array<String>,
    private val kinds: ByteArray,
    /** Number of rows read from the file, before inputs were also indexed in normalized form. */
    val size: Int,
    private val roman: SortedLines = SortedLines.EMPTY,
) {
    val isEmpty: Boolean get() = inputs.isEmpty() && roman.isEmpty

    /**
     * This table with the Roman spellings of `akshar_ne_roman_v1.tsv`: `roman<TAB>word[ word ...]`,
     * sorted by the lower-case Roman form. They are the spellings that do not follow from the sound
     * of the word, as `messi` for मेस्सी or `stadium`.
     */
    fun withRomanSpellings(content: String): LexiconAliasTable =
        LexiconAliasTable(inputs, preferred, kinds, size, SortedLines.of(content))

    /** The words listed for the lower-case Roman form [lower], the usual one first. */
    internal fun wordsSpelled(lower: String): List<String> = roman.valueOf(lower)?.split(' ').orEmpty()

    /** The alias whose input equals [text], as written or after Devanagari normalization. */
    fun aliasOf(text: String): LexiconAlias? {
        if (inputs.isEmpty() || text.isEmpty()) return null
        val direct = find(text)
        if (direct != null) return direct
        val canonical = DevanagariUnicodeComposer.normalizeDevanagari(text)
        return if (canonical == text) null else find(canonical)
    }

    /** The preferred form of [text] when it is an alias input, else `null`. */
    fun preferredOf(text: String): String? = aliasOf(text)?.preferred

    private fun find(key: String): LexiconAlias? {
        val at = lowerBound(inputs, key)
        if (at >= inputs.size || inputs[at] != key) return null
        return LexiconAlias(key, preferred[at], KINDS[kinds[at].toInt()])
    }

    companion object {
        /** First line of the file. */
        const val HEADER: String = "# akshar-aliases-v1"

        /** File name of the asset, next to the lexicon. */
        const val ASSET_NAME: String = "akshar_ne_aliases_v1.tsv"

        private val KINDS: Array<LexiconAliasKind> = LexiconAliasKind.entries.toTypedArray()

        /** A table without rows. */
        val EMPTY: LexiconAliasTable = LexiconAliasTable(emptyArray(), emptyArray(), ByteArray(0), 0)

        /**
         * Reads the table from the text of the file. Comment lines, blank lines, rows without a
         * preferred form and rows whose input equals its preferred form are skipped. When an input
         * is listed twice the first row wins. Never throws on malformed content.
         */
        fun parse(content: String): LexiconAliasTable {
            val rows = HashMap<String, LexiconAlias>()
            var count = 0
            var first = true
            for (rawLine in content.lineSequence()) {
                var line = rawLine
                if (first) {
                    line = line.removePrefix("\uFEFF")
                    first = false
                }
                line = line.trimEnd('\r', '\n')
                if (line.isBlank() || line.trimStart().startsWith("#")) continue
                val cols = line.split('\t')
                if (cols.size < 2) continue
                val input = cols[0].trim(' ')
                val target = NepaliCoreLexicon.canonicalWord(cols[1].trim(' '))
                if (input.isEmpty() || target.isEmpty() || input == target) continue
                val alias = LexiconAlias(input, target, LexiconAliasKind.ofLabel(cols.getOrNull(2).orEmpty()))
                if (input in rows) continue
                rows[input] = alias
                count++
                // Text reaches the engines normalized, so the normalized input is indexed as well,
                // unless normalization already turns it into the preferred form.
                val canonical = DevanagariUnicodeComposer.normalizeDevanagari(input)
                if (canonical != input && canonical != target && canonical.isNotEmpty() && canonical !in rows) {
                    rows[canonical] = alias.copy(input = canonical)
                }
            }
            if (rows.isEmpty()) return EMPTY
            val keys = rows.keys.toTypedArray().also { it.sort() }
            return LexiconAliasTable(
                inputs = keys,
                preferred = Array(keys.size) { rows.getValue(keys[it]).preferred },
                kinds = ByteArray(keys.size) { rows.getValue(keys[it]).kind.ordinal.toByte() },
                size = count,
            )
        }
    }
}

/**
 * The answer of an explicit dictionary lookup ([NepaliCoreLexicon.lookup]): whether the text is a
 * word, and what kind of word it is.
 *
 * @property word the looked-up text in canonical form.
 * @property isWord the text is a real word: a lexicon entry of a tier that is a word, a regular
 *   form of one, or a word the user has taught the keyboard. False for fragments, confirmed
 *   misspellings and alias inputs that are not entries.
 * @property tier the tier of the lexicon entry; for a form that is not listed the tier its root
 *   gives it; `null` when the text is neither.
 * @property frequency the entry weight (1..1000), 0 when the lexicon does not list the text.
 * @property isSecondaryVariant an accepted spelling that is not the leading one.
 * @property isPossiblyOffensive the entry is flagged as possibly offensive.
 * @property isCompound a compound or hyphenated entry.
 * @property isPersonal the user has taught the keyboard this word.
 * @property preferredForm the form to write instead, when the alias table lists the text.
 * @property aliasKind why [preferredForm] is preferred.
 * @property isForm the lexicon does not list the text, and the rules read it as a regular form of
 *   a listed root. [tier] and [frequency] are then derived from the root.
 * @property root the root the rules lead to, for a form (listed or not); `null` for a root itself.
 */
data class LexiconLookupResult(
    val word: String,
    val isWord: Boolean,
    val tier: LexiconTier?,
    val frequency: Int,
    val isSecondaryVariant: Boolean,
    val isPossiblyOffensive: Boolean,
    val isCompound: Boolean,
    val isPersonal: Boolean,
    val preferredForm: String?,
    val aliasKind: LexiconAliasKind?,
    val isForm: Boolean = false,
    val root: String? = null,
)

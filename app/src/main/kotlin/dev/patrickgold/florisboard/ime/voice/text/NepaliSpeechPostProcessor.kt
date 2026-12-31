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

import org.akshar.linguistics.NepaliConservativeCorrector
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliGrammarPostProcessor
import org.akshar.linguistics.NepaliOrthography
import org.akshar.linguistics.NepaliPadayog
import org.akshar.linguistics.NepaliSentenceBoundary
import org.akshar.linguistics.NepaliVoiceContextCorrector
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.numbers.NepaliNumberEngine
import org.akshar.linguistics.numbers.NumberOptions

/**
 * Turns the raw text of a Nepali speech recogniser into written Nepali, one segment at a time.
 *
 * This class owns no linguistic knowledge. It runs the shared engine of `core/nepali-linguistics`
 * in a fixed order over the words of a segment:
 *
 * 1. Unicode sequence repair, eyelash-ra and the plural suffix ([NepaliOrthography]);
 * 2. joining and splitting of words ([NepaliPadayog]);
 * 3. conservative, lexicon-backed repair of words that are not words ([NepaliConservativeCorrector]),
 *    including a word boundary the recogniser put one syllable group too early or too late;
 * 4. subject-verb agreement ([NepaliGrammarPostProcessor.agreeSpokenClause]);
 * 5. numbers ([NepaliNumberEngine]): with [numbers] set, number words become digits where the engine's
 *    rules are sure (`पाँच सय रुपैयाँ` to `५०० रुपैयाँ`); with `null` they stay as spoken. Either way a
 *    number word is never "corrected" into a neighbouring word by step 3.
 *
 * Punctuation is not added here: [boundary] answers which mark belongs between two segments, and
 * [VoiceCommitComposer] asks it at the right moment.
 *
 * The processor is pure Kotlin, holds no Android type, keeps no state between calls and does not
 * load anything: the caller passes the lexicon the keyboard already has in memory. Words that are
 * not Devanagari (English, digits) pass through untouched. Processing its own output again changes
 * nothing.
 */
class NepaliSpeechPostProcessor(
    private val lexicon: NepaliCoreLexicon,
    private val overlay: UserLexiconOverlay? = null,
    private val boundaryConfig: NepaliSentenceBoundary.Config = NepaliSentenceBoundary.DEFAULT_CONFIG,
    private val rules: Rules = Rules(),
    private val numbers: NumberOptions? = null,
    private val languageModel: NepaliLanguageModel? = null,
    private val allowOffensive: Boolean = false,
    private val contextRepairConfig: NepaliVoiceContextCorrector.Config = NepaliVoiceContextCorrector.Config.DEFAULT,
) {

    /**
     * Which rule families run. The default is what the keyboard ships. The switches exist so that
     * the voice benchmark (`benchmarks/shrota`) can measure each family on real recogniser output
     * by turning one off at a time; the keyboard never changes them.
     */
    data class Rules(
        /** Unicode sequence repair ([NepaliOrthography.repairSequence]). */
        val sequenceRepair: Boolean = true,
        /** Eyelash-ra and reph ([NepaliOrthography.normalizeEyelashRa]). */
        val eyelashRa: Boolean = true,
        /** `हरु` to `हरू` ([NepaliOrthography.normalizePluralSuffix]). */
        val pluralSuffix: Boolean = true,
        /** Joining and splitting of words ([NepaliPadayog]). */
        val joining: Boolean = true,
        /** Lexicon-backed repair of words that are not words ([NepaliConservativeCorrector]). */
        val correction: Boolean = true,
        /** Moving a word boundary next to a word that is not a word. */
        val boundaryMove: Boolean = true,
        /** Subject-verb agreement ([NepaliGrammarPostProcessor.agreeSpokenClause]). */
        val agreement: Boolean = true,
        /**
         * A first-person singular subject (`म`, `मैले`) completes verbs only up to the first finite
         * verb after it. Off: it stays in force to the end of the segment, as before this switch.
         */
        val firstPersonOwnClause: Boolean = true,
        /**
         * A number word in any accepted spelling (`उनन्तीस`, `सत्ताइस`) and a token with a digit are not
         * repaired into other words; a number word may only get the dictionary's spelling of the same
         * number (`पच्चिस` to `पच्चीस`). Off: they are treated like any other word, as before this switch.
         */
        val protectNumbers: Boolean = true,
        /**
         * Context-aware repair of remaining OOV non-words ([NepaliVoiceContextCorrector]). Active
         * only when [languageModel] is provided and has enough vocabulary; off when null.
         */
        val contextRepair: Boolean = true,
    )

    /** Processes a whole utterance and returns it as one string without punctuation. */
    fun process(rawText: String): String = processSegment(rawText, emptyList(), emptyList()).joinToString(" ")

    /** Same as [process], supplying close alternative hypotheses from the decoder. */
    fun process(rawText: String, rivals: List<NepaliVoiceContextCorrector.Rival>): String =
        processSegment(rawText, emptyList(), rivals).joinToString(" ")

    /**
     * Returns the words of one recogniser segment in written form. [context] holds the words of
     * the same sentence that were already committed; they are read (for agreement and honorific
     * evidence) and never changed. The returned list is new and belongs to the caller.
     */
    fun processSegment(rawText: String, context: List<String>): MutableList<String> =
        processSegment(rawText, context, emptyList())

    /** Same as [processSegment], with optional close alternative hypotheses from the decoder. */
    fun processSegment(
        rawText: String,
        context: List<String>,
        rivals: List<NepaliVoiceContextCorrector.Rival>,
    ): MutableList<String> {
        val words = ArrayList<String>()
        splitWords(rawText, words)
        if (words.isEmpty()) return words
        for (i in words.indices) words[i] = orthography(words[i])

        if (rules.joining) NepaliPadayog.apply(words, context, lexicon, overlay)
        var changed = if (rules.correction || rules.boundaryMove) correctUnknownWords(words, context) else false
        if (rules.contextRepair && languageModel != null) {
            val repaired = NepaliVoiceContextCorrector.repairSegment(
                words = words,
                context = context,
                lexicon = lexicon,
                languageModel = languageModel,
                rivals = rivals,
                overlay = overlay,
                allowOffensive = allowOffensive,
                config = contextRepairConfig,
            )
            if (repaired) {
                for (i in words.indices) words[i] = orthography(words[i])
                changed = true
            }
        }
        if (changed && rules.joining) {
            NepaliPadayog.apply(words, context, lexicon, overlay)
        }
        if (rules.agreement) agree(words, context)
        if (numbers != null) writeNumbers(words, numbers)
        return words
    }

    /**
     * Number words to digits inside one segment. The engine decides number by number and leaves the
     * segment untouched when it holds no number or when it is not sure. A number that the recogniser
     * split over two segments is not joined: each segment is committed before the next one exists.
     */
    private fun writeNumbers(words: MutableList<String>, options: NumberOptions) {
        val spoken = words.joinToString(" ")
        val written = NepaliNumberEngine.normalize(spoken, options)
        if (written == spoken) return
        words.clear()
        splitWords(written, words)
    }

    /** The context-free spelling conventions of [NepaliOrthography.normalizeWord], family by family. */
    private fun orthography(word: String): String {
        if (rules.sequenceRepair && rules.eyelashRa && rules.pluralSuffix) {
            return NepaliOrthography.normalizeWord(word, lexicon, overlay)
        }
        if (word.isEmpty()) return word
        var w = if (rules.sequenceRepair) NepaliOrthography.repairSequence(word, lexicon, overlay) else word
        if (!NepaliWordForms.isDevanagariWord(w)) return w
        if (rules.eyelashRa) w = NepaliOrthography.normalizeEyelashRa(w, lexicon, overlay)
        if (rules.pluralSuffix) w = NepaliOrthography.normalizePluralSuffix(w, lexicon, overlay)
        return w
    }

    /**
     * The mark between [sentence] (the words since the last sentence-ending mark) and the words of
     * the next segment, or at the end of dictation when [next] is `null`.
     */
    fun boundary(sentence: List<String>, next: List<String>?, silenceBeforeMs: Int): NepaliSentenceBoundary.Mark =
        NepaliSentenceBoundary.decide(sentence, next, silenceBeforeMs, lexicon, boundaryConfig)

    /**
     * `true` when [previousLast] and [nextFirst] are the two halves of one word that a forced cut of
     * continuous speech separated: together they are a word and at least one half alone is not.
     */
    fun isSplitWord(previousLast: String, nextFirst: String): Boolean {
        val a = previousLast
        val b = nextFirst
        if (!NepaliWordForms.isDevanagariWord(a) || !NepaliWordForms.isDevanagariWord(b)) return false
        if (NepaliWordForms.isKnown(a, lexicon, overlay) && NepaliWordForms.isKnown(b, lexicon, overlay)) return false
        val joined = previousLast + nextFirst
        return lexicon.isRecognized(joined, overlay) || NepaliWordForms.isCoreWord(joined, lexicon, overlay)
    }

    // ---------------------------------------------------------------------------------------------

    private fun splitWords(text: String, out: MutableList<String>) {
        var start = -1
        for (i in text.indices) {
            val c = text[i]
            val space = c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\u00A0' || c == '\u3000'
            if (space) {
                if (start >= 0) out.add(text.substring(start, i))
                start = -1
            } else if (start < 0) {
                start = i
            }
        }
        if (start >= 0) out.add(text.substring(start))
    }

    private fun correctUnknownWords(words: MutableList<String>, context: List<String>): Boolean {
        var changed = false
        var i = 0
        while (i < words.size) {
            val word = words[i]
            if (!NepaliWordForms.isDevanagariWord(word) || NepaliWordForms.isKnown(word, lexicon, overlay)) {
                i++
                continue
            }
            val previous = if (i > 0) words[i - 1] else context.lastOrNull()
            val next = if (i + 1 < words.size) words[i + 1] else null
            val fix = if (rules.correction) {
                NepaliConservativeCorrector.correct(word, previous, next, lexicon, overlay)
            } else {
                null
            }
            if (rules.protectNumbers && NepaliNumberEngine.isProtected(word)) {
                // A number may get the dictionary's spelling of the same number and nothing else.
                val alone = fix != null && fix.compound == NepaliConservativeCorrector.Compound.NONE
                if (fix != null && alone && sameNumber(word, fix.word)) {
                    words[i] = fix.word
                    changed = true
                }
                i++
                continue
            }
            if (fix != null) {
                changed = true
                when (fix.compound) {
                    NepaliConservativeCorrector.Compound.WITH_PREVIOUS -> if (i > 0) {
                        words[i - 1] = words[i - 1] + fix.word
                        words.removeAt(i)
                        continue
                    } else {
                        words[i] = fix.word
                    }
                    NepaliConservativeCorrector.Compound.WITH_NEXT -> {
                        words[i] = fix.word + words[i + 1]
                        words.removeAt(i + 1)
                    }
                    NepaliConservativeCorrector.Compound.NONE -> words[i] = fix.word
                }
            } else if (rules.boundaryMove && shiftBoundary(words, i)) {
                changed = true
            }
            i++
        }
        return changed
    }

    private fun sameNumber(word: String, fix: String): Boolean {
        val value = NepaliNumberEngine.valueOf(word) ?: return false
        return NepaliNumberEngine.valueOf(fix) == value
    }

    /**
     * `words[index]` is not a word. Tries to move the word boundary on one of its sides so that both
     * neighbours become words (`गृह कार्यशक` to `गृहकार्य शक`). The move is made only when exactly one
     * position works and the word that grows is a long ranked headword.
     */
    private fun shiftBoundary(words: MutableList<String>, index: Int): Boolean {
        if (index > 0 && shiftBetween(words, index - 1)) return true
        return index + 1 < words.size && shiftBetween(words, index)
    }

    private fun shiftBetween(words: MutableList<String>, left: Int): Boolean {
        val a = words[left]
        val b = words[left + 1]
        if (!NepaliWordForms.isDevanagariWord(a) || !NepaliWordForms.isDevanagariWord(b)) return false
        val joined = a + b
        var foundA: String? = null
        var foundB: String? = null
        var count = 0
        var cut = 1
        while (cut < joined.length) {
            if (cut != a.length && isSyllableStart(joined, cut)) {
                val newA = joined.substring(0, cut)
                val newB = joined.substring(cut)
                val grown = if (cut > a.length) newA else newB
                val shrunk = if (cut > a.length) newB else newA
                if (NepaliWordForms.baseLetters(shrunk) >= 2 && isRankedHeadword(grown) &&
                    NepaliWordForms.baseLetters(grown) >= MIN_GROWN_LETTERS &&
                    NepaliWordForms.isKnown(shrunk, lexicon, overlay)
                ) {
                    count++
                    foundA = newA
                    foundB = newB
                }
            }
            cut++
        }
        if (count != 1 || foundA == null || foundB == null) return false
        words[left] = foundA
        words[left + 1] = foundB
        return true
    }

    private fun isRankedHeadword(word: String): Boolean {
        if (overlay?.isPersonalWord(word) == true) return true
        val entry = lexicon.entry(word) ?: return false
        return !entry.isExtendedVocabulary
    }

    /** A new syllable starts at [index]: a consonant or independent vowel not held by a virama. */
    private fun isSyllableStart(text: String, index: Int): Boolean {
        val c = text[index]
        val letter = (c in '\u0904'..'\u0939') || (c in '\u0958'..'\u0961')
        if (!letter) return false
        val before = text[index - 1]
        return before != '\u094D' && before != '\u200D' && before != '\u200C'
    }

    private fun agree(words: MutableList<String>, context: List<String>) {
        if (context.isEmpty()) {
            NepaliGrammarPostProcessor.agreeSpokenClause(words, lexicon, rules.firstPersonOwnClause)
            return
        }
        val clause = ArrayList<String>(context.size + words.size)
        clause.addAll(context)
        clause.addAll(words)
        if (!NepaliGrammarPostProcessor.agreeSpokenClause(clause, lexicon, rules.firstPersonOwnClause)) return
        for (i in words.indices) words[i] = clause[context.size + i]
    }

    private companion object {
        /** A word that grows by a boundary move must be long, so that names are not cut. */
        const val MIN_GROWN_LETTERS = 5
    }
}

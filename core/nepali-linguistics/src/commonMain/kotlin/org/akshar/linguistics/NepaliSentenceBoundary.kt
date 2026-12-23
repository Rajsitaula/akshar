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

/**
 * Decides which punctuation mark, if any, belongs at a pause in unpunctuated Nepali text.
 *
 * The decision is grammatical first and acoustic second: a pause is never enough for a full stop.
 * - `।` needs a finite verb or copula at the end of the clause ([NepaliVerbForms]) and a clause
 *   after the pause that does not continue the sentence (`र`, `कि`, `भने`, a form of `भन्नु` after
 *   quoted speech, ...).
 * - `?` needs the same sentence end plus a question signal: an interrogative word that is not
 *   inside an embedded clause, a question tag, or an alternative with `कि`.
 * - `!` is given only to interjections and to an exclamatory frame opened by one.
 * - `,` is given only before a contrast or result conjunction after a finite clause, after a
 *   subordinate clause opened by a `ज`-word or `यदि`, after an answer word (`हो`, `होइन`, `हजुर`) and
 *   after a term of address.
 *
 * Quotation marks are not produced: the start of quoted speech cannot be found reliably, and a
 * caller that commits text as it goes could not place an opening mark afterwards.
 */
object NepaliSentenceBoundary {

    enum class Mark(val text: String, val endsSentence: Boolean) {
        NONE("", false),
        COMMA(",", false),
        DANDA("\u0964", true),
        QUESTION("?", true),
        EXCLAMATION("!", true),

        /**
         * `!` after an interjection that stands alone (`ओहो!`). The clause after it is still read
         * together with the interjection, so that `ओहो! कति राम्रो!` gets its second mark.
         */
        INTERJECTION("!", false),
    }

    class Config(
        /** Shortest pause, in milliseconds, that may carry `।`, `?` or `!`. */
        val minSentencePauseMs: Int = 500,
        /** Shortest pause, in milliseconds, that may carry a comma. */
        val minCommaPauseMs: Int = 300,
    )

    val DEFAULT_CONFIG: Config = Config()

    /**
     * The mark between [sentence] (the words since the last sentence-ending mark, non-empty) and
     * [next] (the words after the pause), or at the end of the text when [next] is `null`.
     */
    fun decide(
        sentence: List<String>,
        next: List<String>?,
        silenceMs: Int,
        lexicon: NepaliCoreLexicon,
        config: Config = DEFAULT_CONFIG,
    ): Mark {
        if (sentence.isEmpty()) return Mark.NONE
        val atEnd = next == null
        val sentencePause = atEnd || silenceMs >= config.minSentencePauseMs
        val commaPause = atEnd || silenceMs >= config.minCommaPauseMs
        val first = next?.firstOrNull()

        if (isInterjectionOnly(sentence)) return if (sentencePause) Mark.INTERJECTION else Mark.NONE
        if (next != null && first != null) {
            if (sentence.size == 1 && sentence[0] in ANSWER_WORDS) return if (commaPause) Mark.COMMA else Mark.NONE
            if (isAddress(sentence) && addressesSecondPerson(next, lexicon)) {
                return if (commaPause) Mark.COMMA else Mark.NONE
            }
        }

        val exclamatoryFrame = isExclamatoryFrame(sentence)
        val firstVerb = if (first != null) NepaliVerbForms.analyze(first, lexicon) else null
        // `... भन्यो`, `... भनेर`: the clause before the pause was quoted speech.
        val continues = first != null && (first in CONTINUERS || firstVerb?.infinitive == "भन्नु")
        // `... थाहा छैन`, `... भन्ने थाहा भएन`: the clause before the pause is an indirect question.
        val embeddedByNext = next != null &&
            (next[0] in EMBEDDING_WORDS || (next.size > 1 && next[1] in EMBEDDING_WORDS))

        if (!endsWithFiniteVerb(sentence, first, lexicon)) {
            if (first == "नत्र" && endsWithBareImperative(sentence, lexicon)) {
                return if (commaPause) Mark.COMMA else Mark.NONE
            }
            // An auxiliary after the pause completes the verb: `फुलेको` + `रहेछ`.
            val auxiliaryFollows = firstVerb?.infinitive == "हुनु" || firstVerb?.infinitive == "रहनु"
            if (!continues && !embeddedByNext && !auxiliaryFollows && sentencePause &&
                (isParticipleQuestion(sentence, lexicon) || isOpenAlternative(sentence, lexicon))
            ) {
                return Mark.QUESTION
            }
            if (!atEnd) return Mark.NONE
            if (exclamatoryFrame) return Mark.EXCLAMATION
            return if (isVerblessQuestion(sentence, lexicon)) Mark.QUESTION else Mark.NONE
        }

        if (first != null) {
            if (continues) return Mark.NONE
            if (first in COMMA_CONJUNCTIONS) return if (commaPause) Mark.COMMA else Mark.NONE
            if (isOpenSubordinateClause(sentence)) return if (commaPause) Mark.COMMA else Mark.NONE
            if (embeddedByNext && isQuestion(sentence, false, lexicon)) return Mark.NONE
            if (!sentencePause) return Mark.NONE
        }
        if (exclamatoryFrame) return Mark.EXCLAMATION
        return if (isQuestion(sentence, atEnd, lexicon)) Mark.QUESTION else Mark.DANDA
    }

    // ---------------------------------------------------------------------------------------------

    private val INTERJECTIONS: Set<String> = setOf(
        "आहा", "अहा", "ओहो", "अहो", "वाह", "स्याबास", "स्याबास्", "धत्", "धत्तेरिका", "हत्तेरिका", "छि", "छिः",
        "छ्या", "उफ्",
        "उफ", "आम्मै", "आम्मामा", "अबुई", "आच्या", "बाफ्रे", "थुक्क", "धिक्कार", "जय",
    )

    private val EXCLAMATORY_WORDS: Set<String> = setOf("कति", "कस्तो", "कस्ता", "कस्ती", "क्या", "कत्रो", "कत्ति")

    /** Words that answer a question on their own and are set off by a comma. */
    private val ANSWER_WORDS: Set<String> =
        setOf(
            "हो", "होइन", "हैन", "हजुर", "अँ", "अहँ", "हुन्छ", "हुँदैन", "ल", "ठिक", "ठीक", "खै", "नमस्ते", "नमस्कार",
            "धन्यवाद",
        )

    private val ADDRESS_TERMS: Set<String> = setOf(
        "आमा", "बुबा", "बा", "बाबा", "दाइ", "दाजु", "दिदी", "भाइ", "बहिनी", "साथी", "साथीहरू", "हजुर", "सर", "म्याडम",
        "गुरु", "गुरुआमा", "बाबु", "नानी", "छोरा", "छोरी", "काका", "काकी", "मामा", "माइजू", "फुपू", "हजुरआमा",
        "हजुरबुबा",
        "भाइहरू", "दिदीबहिनीहरू", "दाजुभाइहरू", "महोदय", "श्रीमान्",
    )

    private val VOCATIVE_PARTICLES: Set<String> = setOf("हे", "ए", "ओ")

    private val SECOND_PERSON_WORDS: List<String> = listOf("तिमी", "तपाईं", "तपाईँ", "तँ", "तिम्रो", "तेरो", "हजुर")

    /** Words that, at the start of the next clause, show that the sentence goes on. */
    private val CONTINUERS: Set<String> = setOf(
        "र", "अनि", "कि", "भने", "भनेर", "भन्ने", "भनी", "भन्दै", "पनि", "त", "नि", "या", "वा", "अथवा", "भन्दा",
        "जस्तो", "जस्तै",
        "झैँ", "हुनाले", "भएकाले", "भएकोले", "किनभने", "किनकि", "ताकि", "जसले", "जसलाई", "जसको", "जसमा", "जहाँ",
        "जुन", "जो",
        "जसरी", "जब", "जबसम्म", "तथा", "एवं", "साथै",
    )

    /** Conjunctions that follow a finite clause after a comma. */
    private val COMMA_CONJUNCTIONS: Set<String> = setOf(
        "तर", "त्यसैले", "तैपनि", "तापनि", "नत्र", "नत्रभने", "त्यसकारण", "यसकारण", "यसैले", "तसर्थ", "बरु",
        "किन्तु", "परन्तु",
    )

    private val SUBORDINATORS: Set<String> = setOf(
        "जब", "जहाँ", "जसले", "जसलाई", "जसको", "जो", "जुन", "जति", "जसरी", "जस्तो", "यदि", "जबसम्म", "जहिले", "जता",
        "जे",
    )

    private val CORRELATES: Set<String> = setOf(
        "तब", "त्यहाँ", "उसले", "उसलाई", "उसको", "त्यो", "त्यही", "त्यति", "त्यसरी", "त्यस्तै", "उही", "त्यसबेला",
        "त्यतिबेला",
        "तबसम्म", "त्यता", "ऊ", "उनी", "त्यहीँ",
    )

    /** Particles that may follow the final verb without changing that it is final. */
    private val FINAL_PARTICLES: Set<String> =
        setOf("नि", "है", "रे", "त", "पो", "क्यारे", "र", "कि", "हगि", "ल", "के", "न")

    private val PLURAL_SUBJECTS: Set<String> = setOf(
        "उनीहरू", "तिनीहरू", "यिनीहरू", "उनी", "तिनी", "यिनी", "उनले", "तिनले", "उहाँहरू", "उनीहरूले", "तिनीहरूले",
        "सबै", "सबैले", "दुवै", "दुवैले",
    )

    private val CONDITIONAL_NEXT: Set<String> =
        setOf("भने", "पनि", "हुन्छ", "हुन्थ्यो", "हुँदैन", "त", "मात्र", "देखि", "सम्म", "पछि")

    private val INTERROGATIVE_STEMS: List<String> = listOf(
        "कसरी", "कहिले", "कस्तो", "कस्ता", "कस्ती", "कत्रो", "कहाँ", "किन", "कति", "कुन", "कता", "कस", "के", "को",
    )

    /** Words that turn a clause with an interrogative word into an embedded (indirect) question. */
    private val EMBEDDING_WORDS: Set<String> = setOf("थाहा", "भन्ने", "भनेर", "भनी", "भनेको", "जानकारी")

    private val INDEFINITE_NEXT: Set<String> = setOf("पनि", "काहीँ", "काहीं", "कहीँ", "न", "भने", "नै")

    private val WHO_HOSTS: Set<String> =
        setOf("तपाईं", "तपाईँ", "तिमी", "ऊ", "यो", "त्यो", "उनी", "उहाँ", "यी", "ती", "यहाँ", "त्यहाँ")

    private fun isInterjectionOnly(sentence: List<String>): Boolean {
        if (sentence.size > 2) return false
        for (w in sentence) if (w !in INTERJECTIONS) return false
        return true
    }

    private fun isAddress(sentence: List<String>): Boolean {
        val term = when (sentence.size) {
            1 -> sentence[0]
            2 -> if (sentence[0] in VOCATIVE_PARTICLES) sentence[1] else return false
            else -> return false
        }
        return term in ADDRESS_TERMS || (term.length > 3 && (term.endsWith("ज्यू") || term.endsWith("जी")))
    }

    private fun addressesSecondPerson(next: List<String>, lexicon: NepaliCoreLexicon): Boolean {
        for (w in next) {
            for (p in SECOND_PERSON_WORDS) if (w.startsWith(p)) return true
            val verb = NepaliVerbForms.analyze(w, lexicon) ?: continue
            if (verb.finiteness != NepaliVerbForms.Finiteness.FINITE) continue
            if (verb.person == NepaliVerbForms.Person.SECOND || verb.isImperative) return true
        }
        return false
    }

    /** Index of the last word that is not a final particle, or `-1`. */
    private fun finalVerbIndex(sentence: List<String>): Int {
        var i = sentence.size - 1
        while (i > 0 && sentence[i] in FINAL_PARTICLES) i--
        return i
    }

    private fun endsWithFiniteVerb(sentence: List<String>, nextFirst: String?, lexicon: NepaliCoreLexicon): Boolean {
        val at = finalVerbIndex(sentence)
        val verb = NepaliVerbForms.analyze(sentence[at], lexicon) ?: return false
        // A trailing `र` or `कि` before more speech is a conjunction, not a question tag.
        if (nextFirst != null && at < sentence.size - 1) {
            val tail = sentence[sentence.size - 1]
            if (tail == "र" || tail == "कि") return false
        }
        return when (verb.finiteness) {
            NepaliVerbForms.Finiteness.FINITE -> true
            NepaliVerbForms.Finiteness.NON_FINITE -> false
            NepaliVerbForms.Finiteness.WEAK -> {
                // A bare stem followed by a particle is a command: `हेर त`, `सोध न`, `आइज है`.
                if (verb.isImperative) return at < sentence.size - 1 && sentence[at + 1] in IMPERATIVE_PARTICLES
                // `गए` is "they went" with a plural or honorific subject, and "if ... goes" otherwise.
                if (!sentence[at].endsWith("ए") && !sentence[at].endsWith("े")) return false
                if (nextFirst != null && nextFirst in CONDITIONAL_NEXT) return false
                var plural = false
                for (j in 0 until at) {
                    val w = sentence[j]
                    // A plural pronoun, a plural noun, or two subjects joined by `र`.
                    if (w in PLURAL_SUBJECTS || w.endsWith("हरू") || w.endsWith("हरूले") || (w == "र" && j > 0)) {
                        plural = true
                    }
                }
                plural
            }
        }
    }

    private val IMPERATIVE_PARTICLES: Set<String> = setOf("त", "न", "है")

    private val PARTICIPLE_ENDINGS: List<String> = listOf("ने", "एको", "एकी", "एका", "ेको", "ेकी", "ेका")

    private fun endsWithBareImperative(sentence: List<String>, lexicon: NepaliCoreLexicon): Boolean {
        val verb = NepaliVerbForms.analyze(sentence[sentence.size - 1], lexicon) ?: return false
        return verb.isImperative && sentence.size >= 2
    }

    /** `ओहो ... कति राम्रो`, and the surprised `कति गह्रौँ रहेछ`. */
    private fun isExclamatoryFrame(sentence: List<String>): Boolean {
        var degree = false
        for (w in sentence) if (w in EXCLAMATORY_WORDS) degree = true
        if (!degree) return false
        return sentence[0] in INTERJECTIONS || sentence[finalVerbIndex(sentence)].startsWith("रहेछ")
    }

    /** Spoken questions that end in a participle: `तिमी कता हिँडेको`, `हामी कहिले भेट्ने`. */
    private fun isParticipleQuestion(sentence: List<String>, lexicon: NepaliCoreLexicon): Boolean {
        val word = sentence[finalVerbIndex(sentence)]
        var participle = false
        for (ending in PARTICIPLE_ENDINGS) if (word.endsWith(ending)) participle = true
        if (!participle) return false
        val verb = NepaliVerbForms.analyze(word, lexicon) ?: return false
        if (verb.finiteness != NepaliVerbForms.Finiteness.NON_FINITE) return false
        return isQuestion(sentence, false, lexicon)
    }

    /** `तिमी चिया खान्छौ कि कफी`: a second-person verb, `कि`, and a bare alternative. */
    private fun isOpenAlternative(sentence: List<String>, lexicon: NepaliCoreLexicon): Boolean {
        val n = sentence.size
        if (n < 4 || sentence[n - 2] != "कि") return false
        val verb = NepaliVerbForms.analyze(sentence[n - 3], lexicon) ?: return false
        if (verb.finiteness != NepaliVerbForms.Finiteness.FINITE) return false
        val addressed = verb.person == NepaliVerbForms.Person.SECOND || verb.person == NepaliVerbForms.Person.HONORIFIC
        if (!addressed) return false
        return NepaliVerbForms.analyze(sentence[n - 1], lexicon) == null
    }

    private fun isOpenSubordinateClause(sentence: List<String>): Boolean {
        var open = false
        for (w in sentence) {
            if (w in SUBORDINATORS) open = true else if (open && w in CORRELATES) return false
        }
        return open
    }

    private fun interrogativeAt(sentence: List<String>, index: Int, lexicon: NepaliCoreLexicon): Boolean {
        val w = sentence[index]
        var stem: String? = null
        for (s in INTERROGATIVE_STEMS) {
            if (w == s) {
                stem = s
                break
            }
            if (w.startsWith(s) && NepaliOrthography.isPostpositionChain(w.substring(s.length))) {
                stem = s
                break
            }
        }
        if (stem == null) return false
        val following = if (index + 1 < sentence.size) sentence[index + 1] else ""
        if (following in INDEFINITE_NEXT) return false
        if (w == "को") {
            // A separate `को` after a noun may be a genitive the recogniser did not join.
            // `को हो`, `त्यो को हो`, `त्यो मान्छे को हो`, `घरमा को छ` ask "who"; `राम को हो` may be "Ram's".
            if (index == 0) return true
            val before = sentence[index - 1]
            if (before in WHO_HOSTS || before.endsWith("मा") || before.endsWith("बाट")) return true
            return index == 2 && sentence[0] in WHO_HOSTS
        }
        if (w == "के" && index == sentence.size - 1 && index > 0) {
            // A final `के` is a filler after a verb (`आउँछु के`) and a question after a noun.
            return NepaliVerbForms.analyze(sentence[index - 1], lexicon) == null
        }
        return true
    }

    private fun isQuestion(sentence: List<String>, atEnd: Boolean, lexicon: NepaliCoreLexicon): Boolean {
        val last = sentence[sentence.size - 1]
        val verbAt = finalVerbIndex(sentence)
        val verb = NepaliVerbForms.analyze(sentence[verbAt], lexicon)
        if (verbAt < sentence.size - 1) {
            if (last == "र" || last == "कि") return atEnd
            // `राम्रो छ है?` asks for agreement; `म जान्छु है।` and `आऊ है।` do not.
            val firstPerson = verb?.person == NepaliVerbForms.Person.FIRST_SINGULAR ||
                verb?.person == NepaliVerbForms.Person.FIRST_PLURAL
            if (last == "है" && verb != null && !verb.isImperative && !firstPerson) {
                return true
            }
        }
        // Alternative question: `जान्छौ कि जाँदैनौ`, `हो कि होइन`.
        if (verbAt >= 2 && sentence[verbAt - 1] == "कि" && verb != null) {
            val firstVerb = NepaliVerbForms.analyze(sentence[verbAt - 2], lexicon)
            val word = sentence[verbAt]
            val negative = verb.isNegative || (
                word.length > 2 && word[0] == 'न' &&
                    NepaliVerbForms.analyze(word.substring(1), lexicon)?.infinitive == firstVerb?.infinitive
                )
            if (firstVerb != null && negative) return true
        }
        // An interrogative word next to `थाहा`, `भन्ने` or `भनेर` belongs to an indirect question.
        var found = false
        for (i in sentence.indices) {
            if (sentence[i] in EMBEDDING_WORDS) return false
            if (!found && interrogativeAt(sentence, i, lexicon) && asksInFinalClause(sentence, i, verbAt, lexicon)) {
                found = true
            }
        }
        return found
    }

    /**
     * Whether the interrogative word at [index] belongs to the clause that ends the sentence. In a
     * long sentence an interrogative word far from the end is usually a relative, an indefinite or
     * part of an embedded question (`... के हो भनी निर्धारण गर्न ... कुरा गर्नुहोस्`), and such a
     * sentence is a statement. The word counts only when all of this holds:
     * - it opens the sentence (first or second word) or stands within the last
     *   [QUESTION_WINDOW_WORDS] words;
     * - no finite verb closes its clause before the final verb (`कति ठूलो थियो र ...`);
     * - it does not follow the complementizer `कि` (`प्रश्न गर्‍यो कि के ...`).
     */
    private fun asksInFinalClause(
        sentence: List<String>,
        index: Int,
        verbAt: Int,
        lexicon: NepaliCoreLexicon,
    ): Boolean {
        if (index > 1 && sentence.size - index > QUESTION_WINDOW_WORDS) return false
        if (index > 0 && sentence[index - 1] == "कि") return false
        for (i in index + 1 until verbAt) {
            if (NepaliVerbForms.isFinite(sentence[i], lexicon)) return false
        }
        return true
    }

    private const val QUESTION_WINDOW_WORDS = 7

    /** At the end of the text only: `तिम्रो नाम के`, `अनि तिमी नि`, `चिया कि कफी`. */
    private fun isVerblessQuestion(sentence: List<String>, lexicon: NepaliCoreLexicon): Boolean {
        if (sentence.size < 2 || sentence.size > 6) return false
        for (w in sentence) {
            if (w in EMBEDDING_WORDS) return false
            if (NepaliVerbForms.isFinite(w, lexicon)) return false
        }
        val last = sentence.size - 1
        if (sentence[last] == "नि" && sentence.size <= 4) return true
        if (interrogativeAt(sentence, last, lexicon) && sentence[last] != "को") return true
        for (i in 1 until last) if (sentence[i] == "कि") return true
        return false
    }
}

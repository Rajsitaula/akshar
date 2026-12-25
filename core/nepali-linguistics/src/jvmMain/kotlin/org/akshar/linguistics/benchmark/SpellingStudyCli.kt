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

package org.akshar.linguistics.benchmark

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.lm.TypingLanguageModelConfig
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.Spelling
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.math.ln

/**
 * Measurements of the spelling corrector on running text (`AksharBenchmarkCli spelling-study
 * --mode scan|inject|missing|bench|recognise`). It reads development material only: a path that names the held-out
 * suite is refused. Nothing here changes what the keyboard does.
 *
 * - `scan`: every word of `--texts` is put to the corrector with the words before it, as a caller
 *   with the opt-in does. Counted: words the corrector does not recognise, words for which another
 *   word is listed first, words it would replace by itself. With `--attested` (rows
 *   `word<TAB>count<TAB>documents[<TAB>m]`, `m` for a recorded misspelling) the counts are split
 *   by how well the typed word is attested, so that a change to an attested word (a false
 *   correction) is counted apart from a change to a recorded misspelling. A word that the
 *   lexicon lists with a preferred form, or that a rule reads as a misspelt form, is counted
 *   with the recorded misspellings.
 * - `inject`: errors are made by rule in recognised words of `--texts`, one class of confusion at
 *   a time, and the corrector is asked to undo them. These errors are synthetic: they say how the
 *   corrector handles a class of error, not how often people make it.
 * - `missing`: one character is taken out of recognised words of `--texts`, once for every kind of
 *   character the word has (first, last, a consonant, the half consonant of a conjunct with its
 *   halant, a halant, a vowel sign, a nasal sign, an independent vowel), and the corrector is asked
 *   for the word again. Counted by kind, place and length of the word: the word comes first, is
 *   listed lower, was found but cut or filtered before the list, or was never found, and then
 *   whether its edit cost is above the corrector's limit. `--time-words N` also times
 *   `corrections` on N of the damaged words, by length. Synthetic, like `inject`.
 * - `bench`: the `spelling_correction.jsonl` records of `--suite-dirs` under every condition, with
 *   each record whose outcome differs from the corrector alone.
 * - `recognise`: what the engine knows of each word of a list, for tables made outside this tool.
 *
 * Conditions: `nocontext` (the word alone), `engine` (with the two words before it), and for every
 * `--lm-sets name=a.aklm,b.aklm;...`, every weight of `--lm-weights` and every entry of
 * `--margins`: `name/w<weight>/<margin>`, where the words the corrector lists are ordered by the
 * corrector's own score plus `weight` times the model's log probability in this context, and a
 * replacement stands only when the model finds it more probable than the typed word by at least
 * `margin` (natural logarithm); a replacement that does not stand is still listed first. Two
 * entries of `--margins` are rules without a number: `known` (the replacement stands only when
 * the model does not know the typed word) and `seen` (only when the model has not seen the typed
 * word after the words before it). Weight 0 keeps the corrector's order, so the model only
 * withholds replacements. The model never adds a word and never makes the corrector replace a
 * word it would not replace.
 *
 * Those conditions are worked out in this tool, for rules that were measured and not built. The
 * rule that was built is measured through the engine itself: for every entry of `--gate-margins`
 * the condition `name/gate/<margin>` hands the corrector the model with that
 * `replacementMargin`, exactly as a caller would.
 */
internal object SpellingStudyCli {
    const val COMMAND = "spelling-study"
    private const val HELD_OUT = "v3_heldout"
    private const val LISTED = 8

    /** A list long enough to tell a word that was found from one that was not. */
    private const val WIDE_LIST = 200

    /** The number of corrections the engine's `suggest` asks `corrections` for. */
    private const val CORRECTION_POOL = 8
    private const val DEFAULT_MODEL_WEIGHT = 0.3

    /** What a condition does with one typed word. */
    private class Outcome(val first: String?, val auto: String?, val listed: List<String>)

    /** How well the reference list attests a typed word. */
    private enum class Attested { VALID, FLAGGED, WEAK, UNSEEN }

    private class Condition(
        val name: String,
        val model: NepaliLanguageModel?,
        val weight: Double,
        val veto: String,
        val context: Boolean,
        /** Not null: the engine itself is given this model, and nothing is worked out here. */
        val typing: NepaliTypingLanguageModel? = null,
    ) {
        val margin: Double = veto.toDoubleOrNull() ?: 0.0
    }

    private class Study(val lexicon: NepaliCoreLexicon, opts: Map<String, String>) {
        val engine = NepaliAutocorrectEngine(lexicon)
        val conditions: List<Condition>
        val attested = HashMap<String, Attested>()
        private val asked = HashMap<String, List<TransliterationCandidate>>()
        private val standing = HashMap<String, Attested>()
        val hasAttested: Boolean

        init {
            val list = ArrayList<Condition>()
            list.add(Condition("nocontext", null, 0.0, "0", context = false))
            list.add(Condition("engine", null, 0.0, "0", context = true))
            val margins = opts["margins"]?.split(',')?.filter { it.isNotBlank() } ?: listOf("0")
            val weights = opts["lm-weights"]?.split(',')?.map { it.toDouble() } ?: listOf(DEFAULT_MODEL_WEIGHT)
            for (set in opts["lm-sets"]?.split(';')?.filter { it.isNotBlank() }.orEmpty()) {
                val name = set.substringBefore('=')
                val model = LanguageModelTypingCli.modelOf(mapOf("lm" to set.substringAfter('=')))
                for (w in weights) {
                    for (m in margins) list.add(Condition("$name/w${fmt(w)}/$m", model, w, m, context = true))
                }
                for (m in opts["gate-margins"]?.split(',')?.filter { it.isNotBlank() }.orEmpty()) {
                    val config = TypingLanguageModelConfig(replacementMargin = m.toDouble())
                    val loaded = requireNotNull(model) { "--lm-sets $name: no model" }
                    val typing = NepaliTypingLanguageModel(loaded, config)
                    list.add(Condition("$name/gate/$m", null, 0.0, "0", context = true, typing = typing))
                }
            }
            conditions = list
            val minDocuments = opts["min-docs"]?.toInt() ?: 5
            val file = opts["attested"]?.let { File(it) }
            hasAttested = file != null
            file?.forEachLine(StandardCharsets.UTF_8) { line ->
                val cols = line.split('\t')
                if (cols.size >= 3) {
                    val documents = cols[2].toIntOrNull() ?: return@forEachLine
                    attested[norm(cols[0])] = when {
                        cols.getOrNull(3) == "m" -> Attested.FLAGGED
                        documents >= minDocuments -> Attested.VALID
                        else -> Attested.WEAK
                    }
                }
            }
        }

        /**
         * A word the lexicon records as a misspelling, or that a rule of the engine reads as a
         * misspelt form, counts as flagged, whatever the list says. A form in the accepted
         * alternative spelling ([Spelling.ALTERNATIVE], the short-u plural marker) is counted with
         * them, as it was while the engine still called that spelling misspelt, so the study's
         * numbers stay comparable. Whether such a form should count as flagged at all is the
         * study's question, not the engine's: typed, the keyboard leaves it alone.
         */
        fun attestedOf(word: String): Attested = standing.getOrPut(word) {
            val preferred = lexicon.preferredFormOf(word)
            val known = NepaliMorphology.recognise(word, lexicon, null, weakRoots = true)
            val reading = known.analysis ?: known.weakAnalysis
            when {
                preferred != null && preferred != word -> Attested.FLAGGED
                !known.isListed && reading != null && reading.spelling >= Spelling.ALTERNATIVE -> Attested.FLAGGED
                else -> attested[word] ?: Attested.UNSEEN
            }
        }

        fun tierOf(word: String): String =
            NepaliMorphology.recognise(word, lexicon, null, weakRoots = true).tier?.name ?: "UNLISTED"

        /** The weight the lexicon stores for [word], or -1 when it stores none. */
        fun weightOf(word: String): Int = lexicon.entry(word)?.frequency ?: -1

        private fun logProb(model: NepaliLanguageModel, state: Long, word: String): Float {
            val id = model.wordId(word)
            if (id == NepaliLanguageModel.UNKNOWN) return model.unknownWordLogProb(state, word)
            return model.logProb(state, id)
        }

        /** The state of [model] after the words of [sentence] before [index]. */
        fun stateBefore(model: NepaliLanguageModel, sentence: List<String>, index: Int): Long {
            var state = model.startState
            for (i in maxOf(0, index - 4) until index) state = model.nextState(state, model.wordId(sentence[i]))
            return state
        }

        fun outcome(condition: Condition, typed: String, sentence: List<String>, index: Int): Outcome {
            val previous = if (condition.context) sentence.getOrNull(index - 1) else null
            val beforeThat = if (condition.context) sentence.getOrNull(index - 2) else null
            val gate = if (condition.typing != null) condition.name else ""
            val list = asked.getOrPut("$gate\u0001$typed\u0001${previous.orEmpty()}\u0001${beforeThat.orEmpty()}") {
                engine.suggest(
                    typed = typed,
                    previousWord = previous,
                    maxCandidates = LISTED,
                    conservativeAutocorrectOptIn = true,
                    previousPreviousWord = beforeThat,
                    languageModel = condition.typing,
                )
            }
            val listed = list.filter { !it.isVerbatim && it.text != typed }.map { it.text }
            val first = list.firstOrNull()?.takeIf { !it.isVerbatim && it.text != typed }?.text
            val auto = list.firstOrNull { it.isAutoCommit }?.text
            val model = condition.model
            if (model == null || listed.isEmpty()) return Outcome(first, auto, listed)
            val state = stateBefore(model, sentence, index)
            val typedScore = logProb(model, state, typed)
            // The corrector's own score of a word is the logarithm of its confidence, up to a
            // constant: the confidences of one list are a softmax of the scores.
            val own = list.associate { it.text to ln(it.confidence.coerceAtLeast(1e-12)) }
            val scored = listed.map { Triple(it, logProb(model, state, it), own[it] ?: 0.0) }
            val ordered = scored.sortedByDescending { it.third + condition.weight * it.second }
            val best = ordered[0]
            val stands = when (condition.veto) {
                // The model knows the typed word at all.
                "known" -> model.wordId(typed) == NepaliLanguageModel.UNKNOWN
                // The model has seen the typed word after these words (the evidence of 10.3).
                "seen" -> {
                    val typing = NepaliTypingLanguageModel(model)
                    val after = typing.stateAfter(sentence.getOrNull(index - 2), sentence.getOrNull(index - 1))
                    typing.contextEvidence(after, typed) <= 0.0
                }
                else -> best.second - typedScore >= condition.margin
            }
            // The model may reorder the listed words and withhold a replacement, never add: a
            // word is put first only where the corrector put one first, and the typed word is
            // replaced only where the corrector would replace it by this very word.
            val newFirst = if (first != null) best.first else null
            val newAuto = if (auto != null && stands && auto == best.first) auto else null
            return Outcome(newFirst, newAuto, ordered.map { it.first })
        }
    }

    fun run(opts: Map<String, String>) {
        for ((key, value) in opts) require(HELD_OUT !in value) { "--$key names the held-out suite" }
        val lexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            bytes = File(opts.getValue("ne-akd")).readBytes(),
            base = NepaliCoreLexicon.default(),
        )
        val study = Study(lexicon, opts)
        val out = StringBuilder()
        val listing = opts["list-out"]?.let { StringBuilder() }
        when (opts["mode"]) {
            "scan" -> scan(opts, study, out, listing)
            "inject" -> inject(opts, study, out, listing)
            "missing" -> missing(opts, study, out, listing)
            "bench" -> bench(opts, study, out, listing)
            "recognise" -> {
                recognise(opts, study)
                return
            }
            else -> error("--mode scan|inject|missing|bench|recognise")
        }
        print(out)
        opts["out-text"]?.let { write(it, out.toString()) }
        if (listing != null) write(opts.getValue("list-out"), listing.toString())
    }

    private fun write(path: String, text: String) {
        File(path).apply { parentFile?.mkdirs() }.writeText(text, StandardCharsets.UTF_8)
    }

    private fun fmt(value: Double): String =
        if (value == value.toLong().toDouble()) "${value.toLong()}" else "$value"

    private fun norm(word: String): String = DevanagariUnicodeComposer.normalizeDevanagari(word.trim())

    private fun sentencesOf(path: String, maxWords: Int): List<List<String>> {
        val lines = ArrayList<List<String>>()
        var words = 0
        File(path).useLines(StandardCharsets.UTF_8) { all ->
            for (line in all) {
                val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { norm(it) }
                if (tokens.isEmpty()) continue
                lines.add(tokens)
                words += tokens.size
                if (words >= maxWords) break
            }
        }
        return lines
    }

    private fun isWord(token: String): Boolean = token.length >= 2 && NepaliWordForms.isDevanagariWord(token)

    /** The class of a change, with a word that only continues the typed one named apart. */
    private fun changeOf(typed: String, other: String): String =
        if (other.length > typed.length && other.startsWith(typed)) {
            "COMPLETION"
        } else {
            SpellingDifference.of(typed, other).name
        }

    private fun MutableMap<String, Int>.add(key: String, by: Int = 1) {
        this[key] = (this[key] ?: 0) + by
    }

    /**
     * `--words <one word a line> --out-text <rows>`: what the engine knows of each word (tier,
     * recognised or not, the spelling level of its reading, the preferred form the lexicon
     * records for it). The rows go to the file only.
     */
    private fun recognise(opts: Map<String, String>, study: Study) {
        val rows = StringBuilder()
        File(opts.getValue("words")).forEachLine(StandardCharsets.UTF_8) { line ->
            val word = norm(line.substringBefore('\t'))
            if (word.isEmpty()) return@forEachLine
            val known = NepaliMorphology.recognise(word, study.lexicon, null, weakRoots = true, analyseListed = true)
            val reading = known.analysis ?: known.weakAnalysis
            val preferred = study.lexicon.preferredFormOf(word)?.takeIf { it != word }
            rows.append(word).append('\t').append(known.tier?.name ?: "UNLISTED")
                .append('\t').append(if (study.engine.isValidWord(word)) "recognised" else "not_recognised")
                .append('\t').append(reading?.spelling?.name ?: "-")
                .append('\t').append(if (known.isListed) "listed" else "form_or_unknown")
                .append('\t').append(preferred ?: "-").append('\n')
        }
        write(opts.getValue("out-text"), rows.toString())
    }

    // ---------------------------------------------------------------------------------------------
    // scan

    private fun scan(opts: Map<String, String>, study: Study, out: StringBuilder, listing: StringBuilder?) {
        val maxWords = opts["max-words"]?.toInt() ?: Int.MAX_VALUE
        out.append("# scan: words as written; a change to an attested word is a false correction\n")
        for (path in opts.getValue("texts").split(',').filter { it.isNotBlank() }) {
            val name = File(path).name
            val sentences = sentencesOf(path, maxWords)
            for (condition in study.conditions) {
                val totals = sortedMapOf<String, Int>()
                val detail = sortedMapOf<String, Int>()
                val words = HashMap<String, Int>()
                for (sentence in sentences) {
                    for ((index, typed) in sentence.withIndex()) {
                        if (!isWord(typed)) continue
                        val standing = if (study.hasAttested) study.attestedOf(typed).name else "ALL"
                        totals.add("$standing\ttokens")
                        val valid = study.engine.isValidWord(typed)
                        if (valid) totals.add("$standing\trecognised")
                        totals.add("$standing\tspelling_confidence_${study.engine.spellingConfidence(typed)}")
                        val result = study.outcome(condition, typed, sentence, index)
                        val kind = when {
                            result.auto != null -> "replaced"
                            result.first != null -> "other_first"
                            else -> continue
                        }
                        val other = result.auto ?: result.first ?: continue
                        totals.add("$standing\t$kind")
                        if (valid) totals.add("$standing\t${kind}_though_recognised")
                        val tiers = "${study.tierOf(typed)}\t${study.tierOf(other)}"
                        detail.add("$standing\t$kind\t${changeOf(typed, other)}\t$tiers")
                        if (listing != null) words.add("$standing\t$kind\t$typed\t$other")
                    }
                }
                for ((key, count) in totals) out.append("scan\t$name\t${condition.name}\t$key\t$count\n")
                for ((key, count) in detail) out.append("scan-detail\t$name\t${condition.name}\t$key\t$count\n")
                if (listing != null) {
                    for ((key, count) in words.entries.sortedByDescending { it.value }) {
                        val other = key.substringAfterLast('\t')
                        listing.append("$name\t${condition.name}\t$key\t$count")
                        listing.append("\t${study.weightOf(other)}\t${study.tierOf(other)}\n")
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // inject

    private const val I_SHORT = '\u093F'
    private const val I_LONG = '\u0940'
    private const val U_SHORT = '\u0941'
    private const val U_LONG = '\u0942'
    private const val HALANT = '\u094D'
    private const val CHANDRABINDU = '\u0901'
    private const val ANUSVARA = '\u0902'

    private val SWAPS: Map<String, Map<Char, Char>> = linkedMapOf(
        "I_LENGTH" to mapOf(I_SHORT to I_LONG, I_LONG to I_SHORT, '\u0907' to '\u0908', '\u0908' to '\u0907'),
        "U_LENGTH" to mapOf(U_SHORT to U_LONG, U_LONG to U_SHORT, '\u0909' to '\u090A', '\u090A' to '\u0909'),
        "SIBILANT" to mapOf('\u0938' to '\u0936', '\u0936' to '\u0938', '\u0937' to '\u0938'),
        "NA_NNA" to mapOf('\u0923' to '\u0928', '\u0928' to '\u0923'),
        "BA_VA" to mapOf('\u092C' to '\u0935', '\u0935' to '\u092C'),
        "NASAL_SIGN" to mapOf(CHANDRABINDU to ANUSVARA, ANUSVARA to CHANDRABINDU),
    )

    private val CLASSES: List<String> = SWAPS.keys.toList() + listOf("HALANT_DROPPED", "MISSING", "EXTRA")

    private fun isConsonant(c: Char): Boolean = c in '\u0915'..'\u0939'

    /** A position among [positions] that depends on the word alone, so that a run can be repeated. */
    private fun pick(word: String, salt: Int, positions: List<Int>): Int? =
        if (positions.isEmpty()) null else positions[Math.floorMod(word.hashCode() * 31 + salt, positions.size)]

    /** [word] with one error of [kind] made by rule, or `null` when the class does not apply to it. */
    private fun errorOf(word: String, kind: String): String? {
        val salt = kind.hashCode()
        val swap = SWAPS[kind]
        if (swap != null) {
            val at = pick(word, salt, word.indices.filter { word[it] in swap }) ?: return null
            return word.substring(0, at) + swap.getValue(word[at]) + word.substring(at + 1)
        }
        return when (kind) {
            "HALANT_DROPPED" -> {
                val inside = word.indices.filter { word[it] == HALANT && it < word.length - 1 }
                val at = pick(word, salt, inside) ?: return null
                word.removeRange(at, at + 1)
            }
            "MISSING" -> {
                val at = pick(word, salt, (1 until word.length).filter { word[it] != HALANT }) ?: return null
                word.removeRange(at, at + 1)
            }
            "EXTRA" -> {
                val at = pick(word, salt, word.indices.filter { isConsonant(word[it]) }) ?: return null
                word.substring(0, at) + word[at] + word.substring(at)
            }
            else -> null
        }
    }

    private val MISSING_KINDS: List<String> = listOf(
        "FIRST", "LAST", "CONSONANT", "CONJUNCT_MEMBER", "HALANT", "VOWEL_SIGN", "NASAL_SIGN", "INDEPENDENT_VOWEL",
    )

    private fun isVowelSign(c: Char): Boolean = c in '\u093E'..'\u094C' || c == '\u0962' || c == '\u0963'

    private fun isLetter(c: Char): Boolean = isConsonant(c) || c in '\u0904'..'\u0914'

    /**
     * [word] with one character of [kind] taken out, and where: `null` when the word has none.
     * FIRST and LAST name the place whatever the character is; the other kinds take a character
     * that is neither the first nor, except for signs, the last. A conjunct member is the half
     * consonant with its halant, which is one slip of the hand although it is two code units.
     */
    private fun missingOf(word: String, kind: String): Pair<String, Int>? {
        val salt = kind.hashCode()
        val last = word.length - 1
        val inside = 1 until last
        fun plain(i: Int): Boolean = word[i - 1] != HALANT && word[i + 1] != HALANT
        val at = when (kind) {
            "FIRST" -> if (isLetter(word[1])) 0 else null
            "LAST" -> last
            "CONSONANT" -> pick(word, salt, inside.filter { isConsonant(word[it]) && plain(it) })
            "CONJUNCT_MEMBER" ->
                pick(word, salt, inside.filter { isConsonant(word[it]) && word[it + 1] == HALANT })
            "HALANT" -> pick(word, salt, inside.filter { word[it] == HALANT })
            "VOWEL_SIGN" -> pick(word, salt, (1..last).filter { isVowelSign(word[it]) })
            "NASAL_SIGN" -> pick(word, salt, (1..last).filter { word[it] == ANUSVARA || word[it] == CHANDRABINDU })
            "INDEPENDENT_VOWEL" -> pick(word, salt, inside.filter { word[it] in '\u0904'..'\u0914' })
            else -> null
        } ?: return null
        val width = if (kind == "CONJUNCT_MEMBER") 2 else 1
        return word.removeRange(at, at + width) to at
    }

    private fun lengthClass(length: Int): String = when {
        length <= 3 -> "2-3"
        length <= 5 -> "4-5"
        length <= 8 -> "6-8"
        else -> "9+"
    }

    /** Rows `missing <text> <dimension> <value> <outcome> <count>`; the listing has one row an error. */
    private fun missing(opts: Map<String, String>, study: Study, out: StringBuilder, listing: StringBuilder?) {
        val maxWords = opts["max-words"]?.toInt() ?: Int.MAX_VALUE
        val every = opts["every"]?.toInt() ?: 1
        val timeWords = opts["time-words"]?.toInt() ?: 0
        val engine = study.engine
        val damaged = LinkedHashSet<String>()
        out.append("# missing: SYNTHETIC errors, one character taken out of a recognised word; not real errors\n")
        for (path in opts.getValue("texts").split(',').filter { it.isNotBlank() }) {
            val name = File(path).name
            val counts = sortedMapOf<String, Int>()
            var seen = 0
            for (sentence in sentencesOf(path, maxWords)) {
                for ((index, word) in sentence.withIndex()) {
                    if (!isWord(word) || word.length < 3) continue
                    if (!engine.isValidWord(word)) continue
                    if (study.hasAttested && study.attestedOf(word) != Attested.VALID) continue
                    if (seen++ % every != 0) continue
                    for (kind in MISSING_KINDS) {
                        val (error, at) = missingOf(word, kind) ?: continue
                        if (error.length < 2) continue
                        if (engine.isValidWord(error)) {
                            counts.add("kind\t$kind\terror_is_a_recognised_word")
                            continue
                        }
                        damaged.add(error)
                        val previous = sentence.getOrNull(index - 1)
                        val beforeThat = sentence.getOrNull(index - 2)
                        fun ask(size: Int): List<String> = engine.suggest(
                            typed = error,
                            previousWord = previous,
                            maxCandidates = size,
                            previousPreviousWord = beforeThat,
                        ).filter { !it.isVerbatim && it.text != error }.map { it.text }
                        val listed = ask(LISTED)
                        val outcome = when {
                            listed.firstOrNull() == word -> "first"
                            word in listed -> "listed_lower"
                            word in ask(WIDE_LIST) -> "found_below_the_list"
                            else -> {
                                val rank = engine.corrections(error, WIDE_LIST).indexOfFirst { it.word == word }
                                val limit = if (error.length >= 6) 1.5 else 1.0
                                when {
                                    rank in 0 until CORRECTION_POOL -> "found_then_filtered"
                                    rank >= CORRECTION_POOL -> "found_below_the_pool"
                                    engine.editCost(error, word) > limit -> "not_found_over_the_cost_limit"
                                    else -> "not_found_within_the_limit"
                                }
                            }
                        }
                        val place = if (at == 0) "first" else if (at >= word.length - 1) "last" else "inside"
                        val size = lengthClass(word.length)
                        counts.add("kind\t$kind\t$outcome")
                        counts.add("place\t$place\t$outcome")
                        counts.add("length\t$size\t$outcome")
                        counts.add("kind_and_length\t$kind $size\t$outcome")
                        counts.add("all\tall\t$outcome")
                        if (outcome != "first" && listed.isNotEmpty()) {
                            counts.add("first_instead\t$kind\t${changeOf(error, listed[0])}")
                        }
                        listing?.append("$name\t$kind\t$place\t${word.length}\t$outcome\t$word\t$error")
                        val shown = listed.firstOrNull().orEmpty()
                        listing?.append("\t$shown\t${study.weightOf(word)}\t${study.tierOf(word)}\n")
                    }
                }
            }
            for ((key, count) in counts) out.append("missing\t$name\t$key\t$count\n")
        }
        if (timeWords > 0) timeCorrections(engine, damaged.take(timeWords), out)
    }

    /** Wall time of `corrections` a word, by length, on the third pass over [words]. */
    private fun timeCorrections(engine: NepaliAutocorrectEngine, words: List<String>, out: StringBuilder) {
        val nanos = HashMap<String, MutableList<Long>>()
        repeat(3) { pass ->
            for (word in words) {
                val start = System.nanoTime()
                engine.corrections(word, CORRECTION_POOL)
                val took = System.nanoTime() - start
                if (pass == 2) nanos.getOrPut(lengthClass(word.length)) { ArrayList() }.add(took)
            }
        }
        for ((size, list) in nanos.toSortedMap()) {
            list.sort()
            val mean = list.average() / 1000.0
            val p95 = list[(list.size * 95 / 100).coerceAtMost(list.size - 1)] / 1000.0
            out.append("time\tlength $size\twords ${list.size}")
            out.append("\tmean_us ${"%.1f".format(mean)}\tp95_us ${"%.1f".format(p95)}\n")
        }
        val all = nanos.values.flatten()
        out.append("time\tall\twords ${all.size}\tmean_us ${"%.1f".format(all.average() / 1000.0)}\n")
    }

    /** A place to cut [word] in two parts that each begin with a letter, or `null`. */
    private fun splitPoint(word: String): Int? {
        val places = (2..word.length - 2).filter { i ->
            (isConsonant(word[i]) || word[i] in '\u0905'..'\u0914') && word[i - 1] != HALANT
        }
        return places.minByOrNull { kotlin.math.abs(it - word.length / 2) }
    }

    private fun inject(opts: Map<String, String>, study: Study, out: StringBuilder, listing: StringBuilder?) {
        val maxWords = opts["max-words"]?.toInt() ?: Int.MAX_VALUE
        val every = opts["every"]?.toInt() ?: 1
        val cap = opts["max-per-class"]?.toInt() ?: Int.MAX_VALUE
        out.append("# inject: SYNTHETIC errors made by rule in recognised words; not real typing errors\n")
        for (path in opts.getValue("texts").split(',').filter { it.isNotBlank() }) {
            val name = File(path).name
            val sentences = sentencesOf(path, maxWords)
            val counts = sortedMapOf<String, Int>()
            val made = HashMap<String, Int>()
            var seen = 0
            for (sentence in sentences) {
                for ((index, word) in sentence.withIndex()) {
                    if (!isWord(word) || word.length < 3) continue
                    if (!study.engine.isValidWord(word)) continue
                    if (study.hasAttested && study.attestedOf(word) != Attested.VALID) continue
                    if (seen++ % every != 0) continue
                    for (kind in CLASSES) {
                        val error = errorOf(word, kind) ?: continue
                        if (error == word) continue
                        if ((made[kind] ?: 0) >= cap) continue
                        made.add(kind)
                        if (study.engine.isValidWord(error)) {
                            counts.add("$kind\tall\terror_is_a_recognised_word")
                            continue
                        }
                        val typedSentence = sentence.toMutableList().also { it[index] = error }
                        for (condition in study.conditions) {
                            val result = study.outcome(condition, error, typedSentence, index)
                            val key = "$kind\t${condition.name}"
                            counts.add("$key\terrors")
                            when {
                                result.auto == word -> counts.add("$key\treplaced_right")
                                result.auto != null -> counts.add("$key\treplaced_wrong")
                            }
                            when {
                                result.first == word -> counts.add("$key\tfirst_right")
                                result.first != null -> counts.add("$key\tfirst_wrong")
                            }
                            if (word in result.listed.take(5)) counts.add("$key\tlisted_in_5")
                            if (result.listed.isEmpty()) counts.add("$key\tnothing_listed")
                            if (listing != null && condition.name == "engine") {
                                val what = when {
                                    result.auto == word -> "replaced_right"
                                    result.auto != null -> "replaced_wrong"
                                    result.first == word -> "first_right"
                                    result.first != null -> "first_wrong"
                                    else -> "not_first"
                                }
                                listing.append("$name\t$kind\t$what\t$word\t$error\t${result.first.orEmpty()}\n")
                            }
                        }
                    }
                    joinedAndSplit(study, sentence, index, made, cap, counts)
                }
            }
            for ((key, count) in counts) out.append("inject\t$name\t$key\t$count\n")
        }
    }

    /** Two words written as one, and one word written as two: what the corrector does with them. */
    private fun joinedAndSplit(
        study: Study,
        sentence: List<String>,
        index: Int,
        made: MutableMap<String, Int>,
        cap: Int,
        counts: MutableMap<String, Int>,
    ) {
        val condition = study.conditions[1]
        val word = sentence[index]
        val next = sentence.getOrNull(index + 1)
        if (next != null && isWord(next) && study.engine.isValidWord(next) && (made["JOINED"] ?: 0) < cap) {
            made.add("JOINED")
            val joined = word + next
            val typedSentence = sentence.toMutableList().also { it[index] = joined }
            val key = "JOINED\t${condition.name}"
            counts.add("$key\terrors")
            if (study.engine.isValidWord(joined)) counts.add("$key\taccepted_as_a_word")
            val result = study.outcome(condition, joined, typedSentence, index)
            if (result.auto != null) counts.add("$key\treplaced_by_one_word")
            if (result.first != null) counts.add("$key\tone_word_first")
            if (result.first == word || result.first == next) counts.add("$key\tfirst_is_one_of_the_two")
        }
        val cut = splitPoint(word) ?: return
        if ((made["SPLIT"] ?: 0) >= cap) return
        made.add("SPLIT")
        val head = word.substring(0, cut)
        val tail = word.substring(cut)
        val typedSentence = sentence.toMutableList().also {
            it[index] = head
            it.add(index + 1, tail)
        }
        val key = "SPLIT\t${condition.name}"
        counts.add("$key\terrors")
        val headValid = study.engine.isValidWord(head)
        val tailValid = study.engine.isValidWord(tail)
        if (headValid && tailValid) counts.add("$key\tboth_parts_recognised")
        val first = study.outcome(condition, head, typedSentence, index)
        val second = study.outcome(condition, tail, typedSentence, index + 1)
        if (first.auto != null || second.auto != null) counts.add("$key\ta_part_replaced")
        if (first.first != null || second.first != null) counts.add("$key\ta_part_has_another_word_first")
        if (first.first == word || second.first == word) counts.add("$key\tfirst_is_the_whole_word")
    }

    // ---------------------------------------------------------------------------------------------
    // bench

    private fun bench(opts: Map<String, String>, study: Study, out: StringBuilder, listing: StringBuilder?) {
        out.append("# bench: spelling_correction records; no words before them, so the model sees no context\n")
        for (dir in opts.getValue("suite-dirs").split(',').filter { it.isNotBlank() }) {
            val file = File(dir, "spelling_correction.jsonl")
            if (!file.isFile) continue
            val records = file.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
                .map { Json.parseToJsonElement(it).jsonObject }
            val reference = HashMap<String, String>()
            for (condition in study.conditions) {
                val counts = sortedMapOf<String, Int>()
                val changed = ArrayList<String>()
                for (record in records) {
                    val id = record["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val input = norm(record["input"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    val expected = norm(record["expected"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    val accepted = record["acceptable_alternatives"]?.jsonArray.orEmpty()
                        .mapNotNull { it.jsonPrimitive.contentOrNull }.map { norm(it) } + expected
                    val keep = record["must_not_autocorrect"]?.jsonPrimitive?.booleanOrNull == true
                    val result = study.outcome(condition, input, listOf(input), 0)
                    val verdict = if (keep) {
                        counts.add("valid_records")
                        when {
                            result.auto != null -> "valid_replaced"
                            result.first != null -> "valid_other_first"
                            else -> "valid_kept"
                        }
                    } else {
                        counts.add("typo_records")
                        when {
                            result.auto != null && result.auto in accepted -> "typo_replaced_right"
                            result.auto != null -> "typo_replaced_wrong"
                            result.first != null && result.first in accepted -> "typo_first_right"
                            result.listed.take(5).any { it in accepted } -> "typo_listed_in_5"
                            else -> "typo_missed"
                        }
                    }
                    counts.add(verdict)
                    val shown = result.listed.firstOrNull().orEmpty()
                    listing?.append("$dir\t${condition.name}\t$id\t$verdict\t$input\t$shown\n")
                    if (condition.name == "nocontext") {
                        reference[id] = verdict
                    } else if (reference[id] != verdict) {
                        changed.add("$id\t${reference[id]}\t$verdict")
                    }
                }
                for ((key, count) in counts) out.append("bench\t$dir\t${condition.name}\t$key\t$count\n")
                for (line in changed) out.append("bench-changed\t$dir\t${condition.name}\t$line\n")
            }
        }
    }
}

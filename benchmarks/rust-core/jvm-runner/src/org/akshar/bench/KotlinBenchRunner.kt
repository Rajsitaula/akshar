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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliTypingContext
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.numbers.NepaliNumberEngine
import java.io.BufferedWriter
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Standalone JVM benchmark runner exercising the Akshar Kotlin engine through the same public
 * calls the Android IME (`NlpManager`, `NepaliRomanizedProvider`, `NepaliDevanagariProvider`,
 * `LatinLanguageProvider`, `GlideGestureMatcher`, `SmartPhraseIndex`) invokes.
 *
 * Emits per-class latency/throughput/CPU/allocation metrics (`metrics.jsonl`), a full
 * candidate-list parity stream (`parity.jsonl`), and startup/memory/GC summaries (`summary.json`)
 * so any Kotlin optimization can be verified for both speedup and zero suggestion regressions.
 */
object KotlinBenchRunner {
    private const val RUNNER_VERSION = "1.0.0"
    private const val METRICS_SCHEMA = "akshar-kotlin-bench-metrics-v1"
    private const val PARITY_SCHEMA = "akshar-kotlin-bench-parity-v1"
    private const val SUMMARY_SCHEMA = "akshar-kotlin-bench-summary-v1"

    private val json = Json { ignoreUnknownKeys = true }

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty() || args[0] == "--version") {
            println("akshar-kotlin-bench $RUNNER_VERSION (Java ${System.getProperty("java.version")})")
            return
        }
        when (args[0]) {
            "--self-check" -> {
                println(
                    "ok version=$RUNNER_VERSION alloc_supported=${ProcMemoryMetrics.isAllocSupported} " +
                        "java=${System.getProperty("java.version")}",
                )
            }
            "run" -> runBenchmark(parseArgs(args.copyOfRange(1, args.size)))
            else -> error("Unknown subcommand: ${args[0]}. Expected run | --self-check | --version")
        }
    }

    private fun parseArgs(args: Array<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            if (arg.startsWith("--")) {
                val eq = arg.indexOf('=')
                if (eq > 2) {
                    map[arg.substring(2, eq)] = arg.substring(eq + 1)
                } else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                    map[arg.substring(2)] = args[i + 1]
                    i++
                } else {
                    map[arg.substring(2)] = "true"
                }
            }
            i++
        }
        return map
    }

    private class LoadedEngine(
        val lexicon: NepaliCoreLexicon,
        val english: EnglishWordEngine,
        val transliterator: RomanizedNepaliTransliterator,
        val predictor: NepaliWordPredictor,
        val autocorrect: NepaliAutocorrectEngine,
        val typingModel: NepaliTypingLanguageModel?,
        val romanGlideMatcher: BenchGlideGestureMatcher?,
        val englishGlideMatcher: BenchGlideGestureMatcher?,
        val loadTiming: JsonObject,
        val neAkdBytes: Long,
        val aklmBytes: Long,
        val neWordCount: Int,
        val enWordCount: Int,
    )

    private fun loadEngine(opts: Map<String, String>, enableGlide: Boolean): LoadedEngine {
        val totalStartNs = System.nanoTime()
        val neAkdFile = File(opts.getValue("ne-akd"))
        val aliasesFile = opts["ne-aliases"]?.let { File(it) }?.takeIf { it.isFile }
        val romanFile = opts["ne-roman"]?.let { File(it) }?.takeIf { it.isFile }
        val enDictFile = opts["en-dict"]?.let { File(it) }?.takeIf { it.isFile }
        val namesFile = opts["names"]?.let { File(it) }?.takeIf { it.isFile }
        val aklmFile = opts["aklm"]?.takeIf { it.isNotBlank() && it != "none" }?.let { File(it) }?.takeIf { it.isFile }
        val layoutFile = opts["layout"]?.let { File(it) }?.takeIf { it.isFile }

        val tRead0 = System.nanoTime()
        val akdBytes = neAkdFile.readBytes()
        val akdReadMs = elapsedMs(tRead0)

        val tParse0 = System.nanoTime()
        val baseLoaded = AksharDictionaryLoader.loadNepaliBinaryLexicon(
            bytes = akdBytes,
            base = NepaliCoreLexicon.default(),
            verifyChecksum = true,
        )
        val akdParseMs = elapsedMs(tParse0)

        val tAlias0 = System.nanoTime()
        val aliasText = aliasesFile?.readText(StandardCharsets.UTF_8)
        val romanText = romanFile?.readText(StandardCharsets.UTF_8)
        val lexicon = AksharDictionaryLoader.attachAliases(baseLoaded, aliasText, romanText)
        val aliasesAttachMs = elapsedMs(tAlias0)

        val tWarm0 = System.nanoTime()
        lexicon.warmUpIndexes()
        val warmupIndexesMs = elapsedMs(tWarm0)

        val tEn0 = System.nanoTime()
        val english = if (enDictFile != null) {
            val enTsv = enDictFile.readText(StandardCharsets.UTF_8)
            val namesText = namesFile?.readText(StandardCharsets.UTF_8).orEmpty()
            EnglishWordEngine.fromTsv(enTsv, namesText = namesText)
        } else {
            EnglishWordEngine.builtIn()
        }
        val englishLoadMs = elapsedMs(tEn0)

        val tAklm0 = System.nanoTime()
        val aklmBytes = aklmFile?.length() ?: 0L
        val typingModel = aklmFile?.let { file ->
            NepaliTypingLanguageModel(AklmFiles.map(file, verifyChecksum = true))
        }
        val aklmMapMs = elapsedMs(tAklm0)

        val transliterator = RomanizedNepaliTransliterator(
            lexicon = lexicon,
            englishEngine = english,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val predictor = NepaliWordPredictor(lexicon)
        val autocorrect = NepaliAutocorrectEngine(lexicon)

        var romanGlideMatcher: BenchGlideGestureMatcher? = null
        var englishGlideMatcher: BenchGlideGestureMatcher? = null
        var glideBuildMs = 0.0
        if (enableGlide && layoutFile != null) {
            val tGlide0 = System.nanoTime()
            val keys = BenchSwipePolicy.loadQwertyLayout(layoutFile)
            val roVocab = BenchSwipePolicy.buildRomanizedGlideVocabulary(lexicon, english)
            romanGlideMatcher = BenchGlideGestureMatcher(
                keys = keys,
                words = roVocab.keys.toList(),
                frequencyProvider = { w -> roVocab[w.lowercase()] ?: 0.05 },
            )
            val enVocab = BenchSwipePolicy.buildEnglishGlideVocabulary(english)
            englishGlideMatcher = BenchGlideGestureMatcher(
                keys = keys,
                words = enVocab.keys.toList(),
                frequencyProvider = { w -> enVocab[w.lowercase()] ?: 0.05 },
            )
            glideBuildMs = elapsedMs(tGlide0)
        }

        // First-keystroke latency right after load (exercises lazy autocorrect & LM page touch).
        val tFirst0 = System.nanoTime()
        transliterator.transliterate(
            romanizedWord = "namaste",
            previousNepaliWord = "आज",
            maxCandidates = 8,
            englishEngine = english,
            languageModel = typingModel,
        )
        predictor.predictNextWords("नमस्ते", maxCandidates = 8, languageModel = typingModel)
        autocorrect.isValidWord("नमस्ते")
        val firstKeyMs = elapsedMs(tFirst0)
        val totalReadyMs = elapsedMs(totalStartNs)

        val loadTiming = buildJsonObject {
            put("akd_read_ms", round3(akdReadMs))
            put("akd_parse_ms", round3(akdParseMs))
            put("aliases_attach_ms", round3(aliasesAttachMs))
            put("warmup_indexes_ms", round3(warmupIndexesMs))
            put("english_load_ms", round3(englishLoadMs))
            put("aklm_map_ms", round3(aklmMapMs))
            put("glide_build_ms", round3(glideBuildMs))
            put("first_key_ms", round3(firstKeyMs))
            put("total_ready_ms", round3(totalReadyMs))
        }
        return LoadedEngine(
            lexicon = lexicon,
            english = english,
            transliterator = transliterator,
            predictor = predictor,
            autocorrect = autocorrect,
            typingModel = typingModel,
            romanGlideMatcher = romanGlideMatcher,
            englishGlideMatcher = englishGlideMatcher,
            loadTiming = loadTiming,
            neAkdBytes = akdBytes.size.toLong(),
            aklmBytes = aklmBytes,
            neWordCount = lexicon.size,
            enWordCount = english.size,
        )
    }

    private class ClassAccumulator {
        val wallNs = ArrayList<Long>(256)
        var totalWallNs: Long = 0L
        var totalCpuNs: Long = 0L
        var totalAllocBytes: Long = 0L

        fun record(wall: Long, cpu: Long, alloc: Long) {
            wallNs.add(wall)
            totalWallNs += wall
            if (cpu >= 0L) totalCpuNs += cpu
            if (alloc >= 0L) totalAllocBytes += alloc
        }
    }

    private class SessionState {
        var overlay: UserLexiconOverlay = UserLexiconOverlay()
        var smartPhrase: BenchSmartPhraseIndex = BenchSmartPhraseIndex.EMPTY
        var composeBuffer: String = ""

        fun reset() {
            overlay = UserLexiconOverlay()
            smartPhrase = BenchSmartPhraseIndex.EMPTY
            composeBuffer = ""
        }
    }

    private class StepOutcome(
        val candidates: List<JsonObject>,
        val autoCommit: String?,
        val outputText: String? = null,
        val extraFields: Map<String, JsonPrimitive> = emptyMap(),
    )

    private fun executeEvent(
        ev: JsonObject,
        engine: LoadedEngine,
        state: SessionState,
    ): StepOutcome? {
        val op = ev.str("op")
        val maxCands = ev["max_candidates"]?.jsonPrimitive?.intOrNull ?: 8
        val isPrivate = ev["is_private_session"]?.jsonPrimitive?.booleanOrNull ?: false
        val canUsePersonal = (ev["can_use_personal_data"]?.jsonPrimitive?.booleanOrNull ?: true) && !isPrivate
        val overlay = if (canUsePersonal) state.overlay else null
        val textBefore = ev.str("text_before")
        val textAfter = ev.str("text_after")
        val composing = ev.str("composing")

        return when (op) {
            "session_reset" -> {
                engine.lexicon.clearRecognitionCache()
                state.reset()
                null
            }
            "session_end" -> {
                engine.lexicon.clearRecognitionCache()
                null
            }
            "overlay_mutate" -> {
                applyOverlayMutation(ev, state.overlay, isPrivate)
                StepOutcome(emptyList(), null)
            }
            "smart_phrase_load" -> {
                val arr = ev["phrases"]?.jsonArray
                val list = ArrayList<BenchSmartPhrase>(arr?.size ?: 0)
                if (arr != null) {
                    for (elem in arr) {
                        val o = elem.jsonObject
                        list.add(
                            BenchSmartPhrase(
                                id = o["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                                text = o.str("text"),
                                nepaliShortcut = o["nepali_shortcut"]?.jsonPrimitive?.contentOrNull,
                                romanShortcut = o["roman_shortcut"]?.jsonPrimitive?.contentOrNull,
                            ),
                        )
                    }
                }
                state.smartPhrase = BenchSmartPhraseIndex(list)
                StepOutcome(emptyList(), null)
            }
            "romanized_suggest" -> {
                val (prev, prevPrev) = resolveContext(ev, textBefore, composing)
                val cands = engine.transliterator.transliterate(
                    romanizedWord = composing,
                    previousNepaliWord = prev,
                    maxCandidates = maxCands,
                    overlay = overlay,
                    allowPossiblyOffensive = false,
                    englishEngine = engine.english,
                    previousPreviousNepaliWord = prevPrev,
                    languageModel = engine.typingModel,
                )
                val finalList = appendDevanagariDigitsIfApplicable(cands, composing, maxCands)
                val auto = finalList.firstOrNull { it.isAutoCommit }?.text
                StepOutcome(finalList.map(::candidateToJson), auto)
            }
            "romanized_autocommit" -> {
                val (prev, prevPrev) = resolveContext(ev, textBefore, composing)
                val cands = engine.transliterator.transliterate(
                    romanizedWord = composing,
                    previousNepaliWord = prev,
                    maxCandidates = maxCands.coerceAtMost(4),
                    overlay = overlay,
                    allowPossiblyOffensive = false,
                    englishEngine = engine.english,
                    previousPreviousNepaliWord = prevPrev,
                    languageModel = engine.typingModel,
                )
                val auto = cands.firstOrNull { it.isAutoCommit }
                val outList = if (auto != null) listOf(candidateToJson(auto)) else emptyList()
                StepOutcome(outList, auto?.text)
            }
            "devanagari_compose" -> {
                val resetBuf = ev["reset_buffer"]?.jsonPrimitive?.booleanOrNull ?: false
                if (resetBuf) state.composeBuffer = textBefore
                val insertText = ev.str("insert_text")
                val preetiIkar = ev["preeti_ikar_reorder"]?.jsonPrimitive?.booleanOrNull ?: false
                val preetiFull = ev["preeti_full_mode"]?.jsonPrimitive?.booleanOrNull ?: false
                val action = DevanagariUnicodeComposer.compose(
                    precedingText = state.composeBuffer,
                    toInsert = insertText,
                    preetiIkarReorder = preetiIkar,
                    preetiFullMode = preetiFull,
                )
                val del = minOf(action.deleteCharsBeforeCursor, state.composeBuffer.length)
                state.composeBuffer = state.composeBuffer.dropLast(del) + action.insertText
                StepOutcome(
                    candidates = listOf(simpleCandidateJson(state.composeBuffer, isAutoCommit = true)),
                    autoCommit = state.composeBuffer,
                    outputText = state.composeBuffer,
                    extraFields = mapOf(
                        "compose_delete" to JsonPrimitive(action.deleteCharsBeforeCursor),
                        "compose_insert" to JsonPrimitive(action.insertText),
                    ),
                )
            }
            "devanagari_suggest" -> {
                val (prev, prevPrev) = resolveContext(ev, textBefore, composing)
                val completions = engine.predictor.predictCompletions(
                    devanagariPrefix = composing,
                    previousNepaliWord = prev,
                    maxCandidates = maxCands,
                    overlay = overlay,
                    allowPossiblyOffensive = false,
                    previousPreviousNepaliWord = prevPrev,
                )
                val combined = LinkedHashMap<String, TransliterationCandidate>()
                for (c in completions) combined[c.text] = c
                if (composing.length >= 2 && !engine.autocorrect.isValidWord(composing, overlay)) {
                    val corrs = engine.autocorrect.corrections(
                        typed = composing,
                        maxCandidates = maxCands,
                        allowPossiblyOffensive = false,
                        overlay = overlay,
                    )
                    for (c in corrs) {
                        if (c.word != composing && !combined.containsKey(c.word)) {
                            combined[c.word] = TransliterationCandidate(
                                text = c.word,
                                confidence = c.confidence,
                                isAutoCommit = false,
                                isVerbatim = false,
                            )
                        }
                    }
                }
                val out = combined.values.take(maxCands)
                StepOutcome(out.map(::candidateToJson), null)
            }
            "devanagari_autocorrect" -> {
                val (prev, prevPrev) = resolveContext(ev, textBefore, composing)
                val optIn = ev["conservative_opt_in"]?.jsonPrimitive?.booleanOrNull ?: true
                val out = engine.autocorrect.suggest(
                    typed = composing,
                    previousWord = prev,
                    maxCandidates = maxCands,
                    conservativeAutocorrectOptIn = optIn,
                    allowPossiblyOffensive = false,
                    overlay = overlay,
                    previousPreviousWord = prevPrev,
                    languageModel = engine.typingModel,
                )
                val auto = out.firstOrNull { it.isAutoCommit }?.text
                StepOutcome(out.map(::candidateToJson), auto)
            }
            "devanagari_delete" -> {
                val resetBuf = ev["reset_buffer"]?.jsonPrimitive?.booleanOrNull ?: false
                val boundaryCheck = ev["boundary_check"]?.jsonPrimitive?.booleanOrNull ?: false
                if (resetBuf) state.composeBuffer = textBefore
                val del = DevanagariDeletionEngine.charsToDeleteBeforeCursor(state.composeBuffer)
                val effectiveDel = del ?: 1
                if (!boundaryCheck && effectiveDel > 0 && state.composeBuffer.isNotEmpty()) {
                    state.composeBuffer = state.composeBuffer.dropLast(minOf(effectiveDel, state.composeBuffer.length))
                }
                val extras = LinkedHashMap<String, JsonPrimitive>()
                if (del != null) extras["delete_chars"] = JsonPrimitive(del)
                if (boundaryCheck) {
                    val fullText = ev.str("full_text").ifEmpty { textBefore + textAfter }
                    val cursorIdx = ev["cursor_index"]?.jsonPrimitive?.intOrNull ?: textBefore.length
                    val prevB = DevanagariDeletionEngine.previousAksharaBoundary(fullText, cursorIdx)
                    val nextB = DevanagariDeletionEngine.nextAksharaBoundary(fullText, cursorIdx)
                    extras["prev_boundary"] = JsonPrimitive(prevB)
                    extras["next_boundary"] = JsonPrimitive(nextB)
                }
                StepOutcome(
                    candidates = listOf(simpleCandidateJson(state.composeBuffer, isAutoCommit = false)),
                    autoCommit = state.composeBuffer,
                    outputText = state.composeBuffer,
                    extraFields = extras,
                )
            }
            "english_suggest" -> {
                val prev = ev["prev_word"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val autoEnabled = ev["autocorrect_enabled"]?.jsonPrimitive?.booleanOrNull ?: true
                val out = engine.english.suggest(
                    composing = composing,
                    previousWord = prev,
                    maxCandidates = maxCands,
                    allowPossiblyOffensive = false,
                    autocorrectEnabled = autoEnabled,
                    overlay = overlay,
                )
                val auto = out.firstOrNull { it.isAutoCommit }?.text
                StepOutcome(out.map(::candidateToJson), auto)
            }
            "next_word" -> {
                val (prev, prevPrev) = resolveContext(ev, textBefore, "")
                val out = if (prev != null) {
                    engine.predictor.predictNextWords(
                        previousNepaliWord = prev,
                        maxCandidates = maxCands,
                        overlay = overlay,
                        allowPossiblyOffensive = false,
                        previousPreviousNepaliWord = prevPrev,
                        languageModel = engine.typingModel,
                    )
                } else {
                    emptyList()
                }
                StepOutcome(out.map(::candidateToJson), null)
            }
            "glide_match" -> {
                val mode = ev.str("routing_mode")
                val isRoman = mode != "latin_direct"
                val matcher = if (isRoman) engine.romanGlideMatcher else engine.englishGlideMatcher
                if (matcher == null) {
                    StepOutcome(emptyList(), null, extraFields = mapOf("status" to JsonPrimitive("skipped_no_glide")))
                } else {
                    val path = BenchGlideGesturePath()
                    val pts = ev["points"]?.jsonArray
                    if (pts != null) {
                        for (pt in pts) {
                            val pair = pt.jsonArray
                            val x = pair[0].jsonPrimitive.doubleOrNull?.toFloat() ?: 0f
                            val y = pair[1].jsonPrimitive.doubleOrNull?.toFloat() ?: 0f
                            path.addPoint(x, y)
                        }
                    }
                    val prev = ev["prev_word"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val prevPrev = ev["prev_prev_word"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val trace = BenchSwipePolicy.evaluateGlideGesture(
                        matcher = matcher,
                        gesture = path,
                        isRomanizedNepali = isRoman,
                        transliterator = engine.transliterator,
                        lexicon = engine.lexicon,
                        englishEngine = engine.english,
                        previousWord = prev,
                        previousPreviousWord = prevPrev,
                        maxCandidates = maxCands,
                        overlay = overlay,
                    )
                    val extras = LinkedHashMap<String, JsonPrimitive>()
                    trace.chosenRomanToken?.let { extras["chosen_roman"] = JsonPrimitive(it) }
                    trace.capturedKeyPath?.let { extras["captured_key_path"] = JsonPrimitive(it) }
                    val candObjs = trace.candidates.map { c ->
                        buildJsonObject {
                            put("text", c.text)
                            put("confidence", round6(c.confidence))
                            put("is_auto_commit", c.isAutoCommit)
                            put("is_verbatim", c.isVerbatim)
                        }
                    }
                    StepOutcome(candObjs, trace.primaryCommitText, extraFields = extras)
                }
            }
            "smart_phrase_match" -> {
                val match = state.smartPhrase.match(textBefore, textAfter, composing)
                if (match != null) {
                    StepOutcome(
                        candidates = listOf(simpleCandidateJson(match.phrase.text, isAutoCommit = false)),
                        autoCommit = null,
                        outputText = match.phrase.text,
                        extraFields = mapOf("matched_typed" to JsonPrimitive(match.typed)),
                    )
                } else {
                    StepOutcome(emptyList(), null)
                }
            }
            "smart_phrase_search" -> {
                val query = ev.str("query").ifEmpty { composing }
                val hits = state.smartPhrase.search(query)
                val candObjs = hits.take(maxCands).map { p -> simpleCandidateJson(p.text, isAutoCommit = false) }
                StepOutcome(
                    candidates = candObjs,
                    autoCommit = null,
                    extraFields = mapOf("total_hits" to JsonPrimitive(hits.size)),
                )
            }
            else -> error("Unsupported workload op: $op")
        }
    }

    private fun resolveContext(
        ev: JsonObject,
        textBefore: String,
        composing: String,
    ): Pair<String?, String?> {
        val explicitPrev = ev["prev_word"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val explicitPrevPrev = ev["prev_prev_word"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        // Run NepaliTypingContext.previousTwoWords on every keystroke, matching the real provider path.
        val derived = NepaliTypingContext.previousTwoWords(textBefore, composing)
        return if (explicitPrev != null || explicitPrevPrev != null) {
            explicitPrev to explicitPrevPrev
        } else {
            derived
        }
    }

    private fun appendDevanagariDigitsIfApplicable(
        cands: List<TransliterationCandidate>,
        raw: String,
        limit: Int,
    ): List<TransliterationCandidate> {
        val devaDigits = NepaliNumberEngine.devanagariDigits(raw)
        if (devaDigits == null || cands.isEmpty() || cands.size >= limit) return cands
        return cands + TransliterationCandidate(
            text = devaDigits,
            confidence = 0.0,
            isAutoCommit = false,
            isVerbatim = false,
        )
    }

    private fun applyOverlayMutation(ev: JsonObject, overlay: UserLexiconOverlay, isPrivate: Boolean) {
        when (ev.str("action")) {
            "add_word" -> overlay.addWord(
                word = ev.str("word"),
                frequency = ev["frequency"]?.jsonPrimitive?.intOrNull ?: 800,
                localeTag = ev["locale_tag"]?.jsonPrimitive?.contentOrNull ?: "ne",
            )
            "add_shortcut" -> overlay.addShortcut(
                shortcut = ev.str("shortcut"),
                expansion = ev.str("expansion"),
            )
            "block_word" -> overlay.blockWord(ev.str("word"))
            "record_commit" -> overlay.recordCommittedWord(ev.str("word"), isPrivateSession = isPrivate)
            "record_bigram" -> overlay.recordCommittedBigram(
                previousWord = ev.str("prev_word"),
                nextWord = ev.str("next_word"),
                isPrivateSession = isPrivate,
            )
            "record_roman_pref" -> overlay.recordRomanizedPreference(
                romanInput = ev.str("roman_input"),
                targetWord = ev.str("target_word"),
                isVerbatim = ev["is_verbatim"]?.jsonPrimitive?.booleanOrNull ?: false,
                epochDay = ev["epoch_day"]?.jsonPrimitive?.longOrNull ?: 20818L,
                isPrivateSession = isPrivate,
            )
            "record_rejection" -> overlay.recordRejection(
                rawTyped = ev.str("raw_typed"),
                rejectedText = ev.str("rejected_text"),
                isPrivateSession = isPrivate,
            )
            "clear_learned" -> overlay.clearLearnedHistory()
        }
    }

    private fun runBenchmark(opts: Map<String, String>) {
        val jvmEntryUptimeMs = ProcMemoryMetrics.jvmUptimeMs()
        val mode = opts["mode"] ?: "warm"
        val engineName = opts["engine-name"] ?: "kotlin-jvm"
        val engineVariant = opts["engine-variant"] ?: "c2-warm"
        val enableGlide = opts["enable-glide"]?.equals("false", ignoreCase = true) != true
        val warmupPasses = opts["warmup-passes"]?.toIntOrNull() ?: 3
        val sustainedSeconds = opts["sustained-seconds"]?.toIntOrNull() ?: 180
        val bucketSeconds = opts["bucket-seconds"]?.toIntOrNull() ?: 10
        val metricsOut = opts["metrics-out"]?.let { File(it) }
        val parityOut = opts["parity-out"]?.let { File(it) }
        val summaryOut = File(opts.getValue("summary-out"))

        val memBeforeLoad = ProcMemoryMetrics.captureSnapshot(
            forceGc = (mode != "cold" && mode != "sustained"),
            mappedAklmBytes = 0L,
        )
        val engine = loadEngine(opts, enableGlide = enableGlide)
        val readyUptimeMs = ProcMemoryMetrics.jvmUptimeMs()

        if (mode == "cold") {
            val memAfterCold = ProcMemoryMetrics.captureSnapshot(forceGc = false, mappedAklmBytes = engine.aklmBytes)
            val summary = buildSummary(
                mode = mode,
                engineName = engineName,
                engineVariant = engineVariant,
                engine = engine,
                jvmEntryUptimeMs = jvmEntryUptimeMs,
                readyUptimeMs = readyUptimeMs,
                memBeforeLoad = memBeforeLoad,
                memAfterLoadIdle = memAfterCold,
                memActive = null,
                memAfterRunPostGc = null,
                gcDelta = ProcMemoryMetrics.GcCounters(0, 0),
                totalMeasuredOps = 0,
                measuredWallMs = 0.0,
                measuredProcessCpuMs = 0.0,
                measuredUptimeStartS = 0.0,
                measuredUptimeEndS = 0.0,
                sustainedBuckets = null,
            )
            writeTextFile(summaryOut, summary.toString() + "\n")
            return
        }

        val memAfterLoadIdle = ProcMemoryMetrics.captureSnapshot(
            forceGc = (mode != "sustained"),
            mappedAklmBytes = engine.aklmBytes,
        )
        ProcMemoryMetrics.resetPeakPools()

        val warmupEvents = opts["warmup"]?.let { File(it) }?.takeIf { it.isFile }?.let(::readJsonl).orEmpty()
        val workloadFile = File(opts.getValue("workload"))
        val workloadEvents = readJsonl(workloadFile)

        // Execute warm-up stream completely separately from measured events.
        // Cap glide_match to the first 3 warmup passes so high C2 warmup pass counts stay fast
        // while still triggering C2 OSR compilation on the 200-point glide inner loops.
        val state = SessionState()
        repeat(warmupPasses) { passIdx ->
            for (ev in warmupEvents) {
                if (passIdx >= 3 && ev.str("op") == "glide_match") continue
                executeEvent(ev, engine, state)
            }
            engine.lexicon.clearRecognitionCache()
            state.reset()
        }

        if (mode == "memory-only") {
            var midSnap: JsonObject? = null
            val midPoint = workloadEvents.size / 2
            for ((idx, ev) in workloadEvents.withIndex()) {
                executeEvent(ev, engine, state)
                if (idx == midPoint) {
                    midSnap = ProcMemoryMetrics.captureSnapshot(forceGc = false, mappedAklmBytes = engine.aklmBytes)
                }
            }
            engine.lexicon.clearRecognitionCache()
            state.reset()
            val postGc = ProcMemoryMetrics.captureSnapshot(forceGc = true, mappedAklmBytes = engine.aklmBytes)
            val summary = buildSummary(
                mode = mode,
                engineName = engineName,
                engineVariant = engineVariant,
                engine = engine,
                jvmEntryUptimeMs = jvmEntryUptimeMs,
                readyUptimeMs = readyUptimeMs,
                memBeforeLoad = memBeforeLoad,
                memAfterLoadIdle = memAfterLoadIdle,
                memActive = midSnap,
                memAfterRunPostGc = postGc,
                gcDelta = ProcMemoryMetrics.GcCounters(0, 0),
                totalMeasuredOps = workloadEvents.size,
                measuredWallMs = 0.0,
                measuredProcessCpuMs = 0.0,
                measuredUptimeStartS = 0.0,
                measuredUptimeEndS = 0.0,
                sustainedBuckets = null,
            )
            writeTextFile(summaryOut, summary.toString() + "\n")
            return
        }

        val gcBefore = ProcMemoryMetrics.readGcCounters()
        val procCpuBefore = ProcMemoryMetrics.processCpuNanos()
        val measuredUptimeStartS = ProcMemoryMetrics.jvmUptimeMs() / 1000.0
        val measuredStartNs = System.nanoTime()

        val accumulators = LinkedHashMap<String, ClassAccumulator>()
        var memActive: JsonObject? = null
        var totalTimedOps = 0
        var sustainedBuckets: List<JsonObject>? = null

        if (mode == "sustained") {
            val buckets = ArrayList<JsonObject>()
            val endNs = measuredStartNs + sustainedSeconds.toLong() * 1_000_000_000L
            val bucketSpanNs = bucketSeconds.coerceAtLeast(1).toLong() * 1_000_000_000L
            var nextBucketNs = measuredStartNs + bucketSpanNs
            var bucketIdx = 0
            var bucketLats = ArrayList<Long>(2048)
            var bucketGcBefore = ProcMemoryMetrics.readGcCounters()
            var loops = 0

            while (System.nanoTime() < endNs) {
                loops++
                for (ev in workloadEvents) {
                    val now = System.nanoTime()
                    if (now >= endNs) break
                    val timed = ev["timed"]?.jsonPrimitive?.booleanOrNull ?: true
                    if (!timed) {
                        executeEvent(ev, engine, state)
                        continue
                    }
                    val opClass = ev.str("op_class")
                    val c0 = ProcMemoryMetrics.currentThreadCpuNanos()
                    val a0 = ProcMemoryMetrics.currentThreadAllocatedBytes()
                    val t0 = System.nanoTime()
                    executeEvent(ev, engine, state)
                    val dt = System.nanoTime() - t0
                    val dCpu = ProcMemoryMetrics.currentThreadCpuNanos() - c0
                    val dAlloc = if (a0 >= 0L) ProcMemoryMetrics.currentThreadAllocatedBytes() - a0 else -1L
                    accumulators.getOrPut(opClass) { ClassAccumulator() }.record(dt, dCpu, dAlloc)
                    bucketLats.add(dt)
                    totalTimedOps++

                    if (System.nanoTime() >= nextBucketNs) {
                        bucketIdx++
                        val gcNow = ProcMemoryMetrics.readGcCounters()
                        val snap = ProcMemoryMetrics.captureSnapshot(
                            forceGc = false,
                            mappedAklmBytes = engine.aklmBytes,
                        )
                        val sorted = bucketLats.sorted()
                        buckets.add(
                            buildJsonObject {
                                put("bucket_index", bucketIdx)
                                put("elapsed_s", round2((System.nanoTime() - measuredStartNs) / 1e9))
                                put("ops_count", sorted.size)
                                put("p50_us", round2(percentileNs(sorted, 50.0) / 1000.0))
                                put("p95_us", round2(percentileNs(sorted, 95.0) / 1000.0))
                                put("p99_us", round2(percentileNs(sorted, 99.0) / 1000.0))
                                put("gc_count_delta", gcNow.count - bucketGcBefore.count)
                                put("gc_time_ms_delta", gcNow.timeMs - bucketGcBefore.timeMs)
                                put("live_heap_bytes", snap["live_heap_bytes"]!!)
                                put("rss_total_kb", snap["rss_total_kb"]!!)
                            },
                        )
                        if (memActive == null && bucketIdx >= 2) memActive = snap
                        bucketLats = ArrayList(2048)
                        bucketGcBefore = gcNow
                        nextBucketNs += bucketSpanNs
                    }
                }
                engine.lexicon.clearRecognitionCache()
                state.reset()
            }
            if (memActive == null) {
                memActive = ProcMemoryMetrics.captureSnapshot(forceGc = false, mappedAklmBytes = engine.aklmBytes)
            }
            sustainedBuckets = buckets
        } else {
            // Standard "warm" run: record every timed step's latency, CPU, allocs, and full parity output.
            val midPoint = workloadEvents.size / 2
            val parityWriter: BufferedWriter? = parityOut?.let { file ->
                file.parentFile?.mkdirs()
                file.bufferedWriter(StandardCharsets.UTF_8)
            }
            parityWriter.use { pw ->
                for ((idx, ev) in workloadEvents.withIndex()) {
                    val timed = ev["timed"]?.jsonPrimitive?.booleanOrNull ?: true
                    if (!timed) {
                        executeEvent(ev, engine, state)
                        continue
                    }
                    val opClass = ev.str("op_class")
                    val c0 = ProcMemoryMetrics.currentThreadCpuNanos()
                    val a0 = ProcMemoryMetrics.currentThreadAllocatedBytes()
                    val t0 = System.nanoTime()
                    val outcome = executeEvent(ev, engine, state)
                    val dt = System.nanoTime() - t0
                    val dCpu = ProcMemoryMetrics.currentThreadCpuNanos() - c0
                    val dAlloc = if (a0 >= 0L) ProcMemoryMetrics.currentThreadAllocatedBytes() - a0 else -1L
                    accumulators.getOrPut(opClass) { ClassAccumulator() }.record(dt, dCpu, dAlloc)
                    totalTimedOps++

                    if (pw != null && outcome != null) {
                        val parityLine = buildJsonObject {
                            put("schema_version", PARITY_SCHEMA)
                            put("id", ev.str("id"))
                            put("op", ev.str("op"))
                            put("op_class", opClass)
                            put("candidates", buildJsonArray { outcome.candidates.forEach { add(it) } })
                            if (outcome.autoCommit != null) put("auto_commit", outcome.autoCommit)
                            if (outcome.outputText != null) put("output_text", outcome.outputText)
                            for ((k, v) in outcome.extraFields) put(k, v)
                        }
                        pw.write(parityLine.toString())
                        pw.newLine()
                    }
                    if (idx == midPoint) {
                        memActive = ProcMemoryMetrics.captureSnapshot(
                            forceGc = false,
                            mappedAklmBytes = engine.aklmBytes,
                        )
                    }
                }
            }
        }

        val measuredWallMs = (System.nanoTime() - measuredStartNs) / 1_000_000.0
        val measuredUptimeEndS = ProcMemoryMetrics.jvmUptimeMs() / 1000.0
        val gcAfter = ProcMemoryMetrics.readGcCounters()
        val procCpuAfter = ProcMemoryMetrics.processCpuNanos()
        val gcDelta = ProcMemoryMetrics.GcCounters(gcAfter.count - gcBefore.count, gcAfter.timeMs - gcBefore.timeMs)
        val measuredProcCpuMs = if (procCpuBefore >= 0L && procCpuAfter >= procCpuBefore) {
            (procCpuAfter - procCpuBefore) / 1_000_000.0
        } else {
            -1.0
        }

        engine.lexicon.clearRecognitionCache()
        state.reset()
        val memAfterRunPostGc = ProcMemoryMetrics.captureSnapshot(
            forceGc = (mode != "sustained"),
            mappedAklmBytes = engine.aklmBytes,
        )

        if (metricsOut != null) {
            metricsOut.parentFile?.mkdirs()
            metricsOut.bufferedWriter(StandardCharsets.UTF_8).use { mw ->
                for ((opClass, acc) in accumulators.entries.sortedBy { it.key }) {
                    val sorted = acc.wallNs.sorted()
                    val count = sorted.size
                    val totalWallSec = acc.totalWallNs / 1e9
                    val throughput = if (totalWallSec > 0.0) count / totalWallSec else 0.0
                    val allocSupported = ProcMemoryMetrics.isAllocSupported
                    val line = buildJsonObject {
                        put("schema_version", METRICS_SCHEMA)
                        put("engine", engineName)
                        put("engine_variant", engineVariant)
                        put("op_class", opClass)
                        put("count", count)
                        put("p50_us", round3(percentileNs(sorted, 50.0) / 1000.0))
                        put("p95_us", round3(percentileNs(sorted, 95.0) / 1000.0))
                        put("p99_us", round3(percentileNs(sorted, 99.0) / 1000.0))
                        put("mean_us", round3((acc.totalWallNs.toDouble() / count) / 1000.0))
                        put("min_us", round3((sorted.firstOrNull() ?: 0L) / 1000.0))
                        put("max_us", round3((sorted.lastOrNull() ?: 0L) / 1000.0))
                        put("total_wall_ms", round3(acc.totalWallNs / 1e6))
                        put("total_cpu_ms", round3(acc.totalCpuNs / 1e6))
                        put("throughput_ops_sec", round2(throughput))
                        put("alloc_measured", allocSupported)
                        if (allocSupported) {
                            put("alloc_bytes_total", acc.totalAllocBytes)
                            put("alloc_bytes_per_op", round2(acc.totalAllocBytes.toDouble() / count))
                        }
                    }
                    mw.write(line.toString())
                    mw.newLine()
                }
            }
        }

        val summary = buildSummary(
            mode = mode,
            engineName = engineName,
            engineVariant = engineVariant,
            engine = engine,
            jvmEntryUptimeMs = jvmEntryUptimeMs,
            readyUptimeMs = readyUptimeMs,
            memBeforeLoad = memBeforeLoad,
            memAfterLoadIdle = memAfterLoadIdle,
            memActive = memActive,
            memAfterRunPostGc = memAfterRunPostGc,
            gcDelta = gcDelta,
            totalMeasuredOps = totalTimedOps,
            measuredWallMs = measuredWallMs,
            measuredProcessCpuMs = measuredProcCpuMs,
            measuredUptimeStartS = measuredUptimeStartS,
            measuredUptimeEndS = measuredUptimeEndS,
            sustainedBuckets = sustainedBuckets,
        )
        writeTextFile(summaryOut, summary.toString() + "\n")
    }

    private fun buildSummary(
        mode: String,
        engineName: String,
        engineVariant: String,
        engine: LoadedEngine,
        jvmEntryUptimeMs: Long,
        readyUptimeMs: Long,
        memBeforeLoad: JsonObject,
        memAfterLoadIdle: JsonObject,
        memActive: JsonObject?,
        memAfterRunPostGc: JsonObject?,
        gcDelta: ProcMemoryMetrics.GcCounters,
        totalMeasuredOps: Int,
        measuredWallMs: Double,
        measuredProcessCpuMs: Double,
        measuredUptimeStartS: Double,
        measuredUptimeEndS: Double,
        sustainedBuckets: List<JsonObject>?,
    ): JsonObject = buildJsonObject {
        put("schema_version", SUMMARY_SCHEMA)
        put("measured_at_utc", Instant.now().toString())
        put("mode", mode)
        put("engine", engineName)
        put("engine_variant", engineVariant)
        put(
            "runtime",
            buildJsonObject {
                put("kind", "jvm-hotspot")
                put("java_version", System.getProperty("java.version") ?: "unknown")
                put("java_vm_name", System.getProperty("java.vm.name") ?: "unknown")
                put("os_name", System.getProperty("os.name") ?: "unknown")
                put("os_arch", System.getProperty("os.arch") ?: "unknown")
                put("jvm_input_args", buildJsonArray {
                    for (a in java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments) {
                        add(JsonPrimitive(a))
                    }
                })
                put("jvm_entry_uptime_ms", jvmEntryUptimeMs)
                put("jvm_ready_uptime_ms", readyUptimeMs)
            },
        )
        put(
            "vocab_info",
            buildJsonObject {
                put("ne_word_count", engine.neWordCount)
                put("ne_akd_bytes", engine.neAkdBytes)
                put("en_word_count", engine.enWordCount)
                put("aklm_bytes", engine.aklmBytes)
            },
        )
        put("load_timing_ms", engine.loadTiming)
        put(
            "memory",
            buildJsonObject {
                put("before_load", memBeforeLoad)
                put("after_load_idle", memAfterLoadIdle)
                if (memActive != null) put("active_mid_run", memActive)
                if (memAfterRunPostGc != null) put("after_run_post_gc", memAfterRunPostGc)
            },
        )
        put(
            "execution",
            buildJsonObject {
                put("total_timed_ops", totalMeasuredOps)
                put("measured_wall_ms", round3(measuredWallMs))
                put("measured_process_cpu_ms", round3(measuredProcessCpuMs))
                put("uptime_start_s", round3(measuredUptimeStartS))
                put("uptime_end_s", round3(measuredUptimeEndS))
                put("gc_count_delta", gcDelta.count)
                put("gc_time_ms_delta", gcDelta.timeMs)
            },
        )
        if (sustainedBuckets != null) {
            put("sustained_buckets", buildJsonArray { sustainedBuckets.forEach { add(it) } })
        }
    }

    private fun candidateToJson(c: TransliterationCandidate): JsonObject = buildJsonObject {
        put("text", c.text)
        put("confidence", round6(c.confidence))
        put("is_auto_commit", c.isAutoCommit)
        put("is_verbatim", c.isVerbatim)
    }

    private fun simpleCandidateJson(text: String, isAutoCommit: Boolean): JsonObject = buildJsonObject {
        put("text", text)
        put("confidence", 1.0)
        put("is_auto_commit", isAutoCommit)
        put("is_verbatim", false)
    }

    private fun readJsonl(file: File): List<JsonObject> {
        val out = ArrayList<JsonObject>(1024)
        file.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val t = raw.trim()
                if (t.isNotEmpty()) out.add(json.parseToJsonElement(t).jsonObject)
            }
        }
        return out
    }

    private fun writeTextFile(file: File, content: String) {
        file.parentFile?.mkdirs()
        file.writeText(content, StandardCharsets.UTF_8)
    }

    private fun JsonObject.str(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun elapsedMs(startNs: Long): Double = (System.nanoTime() - startNs) / 1_000_000.0

    private fun percentileNs(sorted: List<Long>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0].toDouble()
        val rank = (sorted.size - 1) * (p / 100.0)
        val lo = floor(rank).toInt().coerceIn(0, sorted.lastIndex)
        val hi = (lo + 1).coerceAtMost(sorted.lastIndex)
        val frac = rank - lo
        return sorted[lo] + (sorted[hi] - sorted[lo]) * frac
    }

    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
    private fun round3(v: Double): Double = (v * 1_000.0).roundToLong() / 1_000.0
    private fun round6(v: Double): Double = (v * 1_000_000.0).roundToLong() / 1_000_000.0
}

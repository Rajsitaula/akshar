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

@file:OptIn(ExperimentalJsExport::class)

package org.akshar.linguistics.web

import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.RomanizedSentenceTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array

// Romanized typing. Starts with the lexicon built into the engine; [loadDictionaries] replaces it
// with the app's dictionaries. The set-up is that of `AksharLinguisticsStore` in the Android app.

@JsExport
external interface EngineInfo {
    /** App version and a hash of the engine sources: `0.9.0-alpha.1+core.1a2b3c4d`. */
    var engineVersion: String
    var fullDictLoaded: Boolean
    var lexiconEntryCount: Int
}

@JsExport
external interface Candidate {
    var text: String
    var confidence: Double

    /** Space commits this one. At most one of a row, and none when the typed letters stay. */
    var isAutoCommit: Boolean

    /** The typed letters themselves. */
    var isVerbatim: Boolean
}

@JsExport
external interface SentenceToken {
    var raw: String
    var isWord: Boolean
    var selected: String
    var candidates: Array<Candidate>
}

@JsExport
external interface SentenceResult {
    var output: String
    var tokens: Array<SentenceToken>
}

private class Engine(val lexicon: NepaliCoreLexicon, english: EnglishWordEngine, val hasFullDictionary: Boolean) {
    val words = RomanizedNepaliTransliterator(lexicon, english, TransliterationEnhancementConfig.ARCHITECTURE_A)
    val sentences = RomanizedSentenceTransliterator(words)
}

private var engine: Engine = Engine(NepaliCoreLexicon.default(), EnglishWordEngine.builtIn(), hasFullDictionary = false)

@JsExport
fun engineInfo(): EngineInfo = plain {
    engineVersion = ENGINE_VERSION
    fullDictLoaded = engine.hasFullDictionary
    lexiconEntryCount = engine.lexicon.size
}

/**
 * The candidate row for one Romanized word, as the app's rule engine gives it without personal
 * words. [previousWord] and [previousPreviousWord] are the words before it, nearest first.
 */
@JsExport
fun transliterateWord(
    input: String,
    previousWord: String? = null,
    maxCandidates: Int = 8,
    previousPreviousWord: String? = null,
): Array<Candidate> = candidatesOf(
    engine.words.transliterate(
        romanizedWord = input,
        previousNepaliWord = previousWord,
        maxCandidates = maxCandidates,
        previousPreviousNepaliWord = previousPreviousWord,
    ),
)

/**
 * Running Romanized text, each word committed as Space would commit it.
 *
 * @param overridesJson the visitor's own choices as a JSON object from token index to text,
 *   `{"2":"नेपाल"}`, or `null`. Anything that is not such an object throws.
 */
@JsExport
fun transliterateSentence(input: String, overridesJson: String? = null, maxCandidates: Int = 5): SentenceResult {
    val result = engine.sentences.transliterate(input, choicesOf(overridesJson), maxCandidates)
    return plain {
        output = result.output
        tokens = Array(result.tokens.size) { index ->
            val token = result.tokens[index]
            plain {
                raw = token.raw
                isWord = token.isWord
                selected = token.selected
                candidates = candidatesOf(token.candidates)
            }
        }
    }
}

/**
 * Loads the app's dictionaries. Throws, and keeps the engine as it was, when [akdBytes] is not an
 * intact dictionary file. The engine keeps reading [akdBytes]: do not change or transfer it.
 *
 * @param aliasesText `akshar_ne_aliases_v1.tsv`; empty for none.
 * @param romanText `akshar_ne_roman_v1.tsv`; empty for none.
 * @param englishText `akshar_en_v1.tsv`; empty keeps the built-in English words.
 * @param namesText `akshar_names_v1.txt`; empty for none.
 */
@JsExport
fun loadDictionaries(
    akdBytes: Uint8Array,
    aliasesText: String,
    romanText: String,
    englishText: String,
    namesText: String,
): EngineInfo {
    val bytes = Int8Array(akdBytes.buffer, akdBytes.byteOffset, akdBytes.length).unsafeCast<ByteArray>()
    val nepali = AksharDictionaryLoader.attachAliases(
        AksharDictionaryLoader.loadNepaliBinaryLexicon(bytes, NepaliCoreLexicon.default(), verifyChecksum = true),
        aliasesText,
        romanText,
    )
    val english = if (englishText.isEmpty()) {
        EnglishWordEngine.builtIn()
    } else {
        EnglishWordEngine.fromTsv(englishText, namesText = namesText)
    }
    engine = Engine(nepali, english, hasFullDictionary = true)
    return engineInfo()
}

/**
 * Forgets the analyses of the words that were typed, as the app does when the visitor leaves a
 * field. They are kept in memory only, and results do not depend on them.
 */
@JsExport
fun endInputSession() {
    engine.lexicon.clearRecognitionCache()
}

private fun candidatesOf(row: List<org.akshar.linguistics.TransliterationCandidate>): Array<Candidate> =
    Array(row.size) { index ->
        plain {
            text = row[index].text
            confidence = row[index].confidence
            isAutoCommit = row[index].isAutoCommit
            isVerbatim = row[index].isVerbatim
        }
    }

private fun choicesOf(json: String?): Map<Int, String> {
    if (json.isNullOrBlank()) return emptyMap()
    val parsed = JSON.parse<dynamic>(json)
    require(jsTypeOf(parsed) == "object" && parsed != null && !js("Array").isArray(parsed).unsafeCast<Boolean>()) {
        "overridesJson must be a JSON object"
    }
    val keys = js("Object").keys(parsed).unsafeCast<Array<String>>()
    return keys.associate { key ->
        val index = requireNotNull(key.toIntOrNull()) { "not a token index: $key" }
        val text: Any? = parsed[key]
        index to requireNotNull(text as? String) { "not a text at index $key" }
    }
}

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

package org.akshar.linguistics.vectors

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.akshar.linguistics.AdDate
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.BsDate
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliFullStopRules
import org.akshar.linguistics.NepaliFullStopSession
import org.akshar.linguistics.NepaliHardwareKeyMapper
import org.akshar.linguistics.NepaliSnippets
import org.akshar.linguistics.PreetiUnicodeConverter
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.RomanizedSentenceTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.NepaliDigits
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToLong

/**
 * The reference answers of the engine on the JVM, which every other build must give row for row
 * (`website/src/lib/engine/coreParity.test.ts` holds the website's JavaScript build to them).
 *
 * They prove that two builds are the same, not that the engine is right: accuracy is measured in
 * `benchmarks/`. Inputs come from the public development sets and from rows written here. The
 * held-out set (`v3_heldout`) and private corpora are never read, and [main] and the test take
 * their inputs from [INPUT_FILES] only.
 *
 * `./gradlew :core:nepali-linguistics:writeGoldenVectors` writes the files.
 */
object GoldenVectors {
    const val DIRECTORY = "core/nepali-linguistics/testvectors/v1"
    const val MANIFEST = "manifest.json"

    private const val NEPALI = "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd"
    private const val ALIASES = "app/src/main/assets/ime/dict/ne_NP/akshar_ne_aliases_v1.tsv"
    private const val ROMAN = "app/src/main/assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv"
    private const val ENGLISH = "app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv"
    private const val NAMES = "app/src/main/assets/ime/dict/names/akshar_names_v1.txt"
    private val DICTIONARIES = listOf(NEPALI, ALIASES, ROMAN, ENGLISH, NAMES)

    private val WORD_SETS = listOf(
        "benchmarks/datasets/romanized_words.jsonl",
        "benchmarks/datasets/v2_realworld/romanized_words.jsonl",
    )
    private val SENTENCE_SETS = listOf(
        "benchmarks/datasets/romanized_sentences.jsonl",
        "benchmarks/datasets/v2_realworld/romanized_sentences.jsonl",
    )
    private const val COMPOSITION_SET = "benchmarks/datasets/unicode_composition.jsonl"
    val INPUT_FILES: List<String> = WORD_SETS + SENTENCE_SETS + COMPOSITION_SET

    private const val ROW = 8

    /** The files by name, manifest included, for the repository at [root]. */
    fun generate(root: File): Map<String, String> {
        val files = linkedMapOf(
            "romanized.jsonl" to romanized(root),
            "compose.jsonl" to compose(root),
            "delete.jsonl" to delete(root),
            "full_stop.jsonl" to fullStop(),
            "calendar.jsonl" to calendar(),
            "preeti.jsonl" to preeti(root),
            "numbers.jsonl" to numbers(),
            "hardware_keys.jsonl" to hardwareKeys(),
            "snippets.jsonl" to snippets(),
        )
        val contents = files.mapValuesTo(LinkedHashMap()) { (_, rows) -> rows.joinToString("") { "$it\n" } }
        contents[MANIFEST] = manifest(root, files, contents)
        return contents
    }

    private fun manifest(root: File, rows: Map<String, List<JsonObject>>, contents: Map<String, String>): String {
        val json = Json { prettyPrint = true }
        val manifest = buildJsonObject {
            put("schema_version", 1)
            put("generator", "./gradlew :core:nepali-linguistics:writeGoldenVectors")
            put("held_out_or_private_data", false)
            put("files", JsonObject(rows.mapValues { (name, list) ->
                buildJsonObject {
                    put("rows", list.size)
                    put("sha256", sha256(contents.getValue(name).encodeToByteArray()))
                }
            }))
            put("inputs", digests(root, INPUT_FILES))
            put("dictionaries", digests(root, DICTIONARIES))
        }
        return json.encodeToString(JsonObject.serializer(), manifest) + "\n"
    }

    private fun digests(root: File, paths: List<String>): JsonObject =
        JsonObject(paths.associateWith { JsonPrimitive(sha256(File(root, it).readBytes())) })

    // Romanized typing ------------------------------------------------------------------------

    private class Profile(val name: String, val prefix: String, lexicon: NepaliCoreLexicon, english: EnglishWordEngine) {
        val words = RomanizedNepaliTransliterator(lexicon, english, TransliterationEnhancementConfig.ARCHITECTURE_A)
        val sentences = RomanizedSentenceTransliterator(words)
    }

    private fun profiles(root: File): List<Profile> {
        val lexicon = AksharDictionaryLoader.attachAliases(
            AksharDictionaryLoader.loadNepaliBinaryLexicon(File(root, NEPALI).readBytes()),
            File(root, ALIASES).readText(),
            File(root, ROMAN).readText(),
        )
        val english = EnglishWordEngine.fromTsv(File(root, ENGLISH).readText(), namesText = File(root, NAMES).readText())
        return listOf(
            Profile("builtin", "b", NepaliCoreLexicon.default(), EnglishWordEngine.builtIn()),
            Profile("full", "f", lexicon, english),
        )
    }

    /** Previous word and the word before it. */
    private val CONTEXTS: List<Pair<String?, String?>> =
        listOf(null to null, "मेरो" to null, "घर" to "मेरो", "office" to "आज")

    private fun romanized(root: File): List<JsonObject> {
        val sentences = SENTENCE_SETS.flatMap { inputs(root, it) }.distinct()
        val setWords = WORD_SETS.flatMap { inputs(root, it) }
        val words = (setWords + sentences.flatMap { it.split(Regex("[ \t\n]+")) } + EXTRA_WORDS)
            .filter { it.isNotEmpty() }.distinct()
        // What is on screen while a word is being typed.
        val prefixes = setWords.distinct().filterIndexed { i, _ -> i % 8 == 0 }
            .flatMap { word -> (1 until word.length).map { word.substring(0, it) } }
            .distinct().filter { it !in words }
        return profiles(root).flatMap { profile ->
            val rows = ArrayList<JsonObject>()
            fun word(input: String, previous: String?, beforePrevious: String?, max: Int) {
                val row = profile.words.transliterate(
                    romanizedWord = input,
                    previousNepaliWord = previous,
                    maxCandidates = max,
                    previousPreviousNepaliWord = beforePrevious,
                )
                rows.add(
                    buildJsonObject {
                        put("id", "rom-${profile.prefix}-${number(rows.size + 1)}")
                        put("op", "word")
                        put("profile", profile.name)
                        put("input", input)
                        put("previous", previous)
                        put("beforePrevious", beforePrevious)
                        put("max", max)
                        put("expect", candidates(row))
                    },
                )
            }
            words.forEachIndexed { i, input ->
                word(input, null, null, ROW)
                // Every word gets one context, so that each context meets a quarter of the words or more.
                val (previous, beforePrevious) = CONTEXTS[1 + i % (CONTEXTS.size - 1)]
                word(input, previous, beforePrevious, ROW)
            }
            prefixes.forEach { word(it, null, null, ROW) }
            for (max in listOf(0, 1, 2, 3, 5)) for (input in words.take(12)) word(input, null, null, max)
            for (input in sentences + EXTRA_SENTENCES) {
                val result = profile.sentences.transliterate(input)
                rows.add(
                    buildJsonObject {
                        put("id", "sen-${profile.prefix}-${number(rows.size + 1)}")
                        put("op", "sentence")
                        put("profile", profile.name)
                        put("input", input)
                        put("expect", buildJsonObject {
                            put("output", result.output)
                            put("raw", strings(result.tokens.map { it.raw }))
                            put("selected", strings(result.tokens.map { it.selected }))
                            put("isWord", JsonArray(result.tokens.map { JsonPrimitive(it.isWord) }))
                        })
                    },
                )
            }
            rows
        }
    }

    private fun candidates(row: List<TransliterationCandidate>): JsonArray = JsonArray(
        row.map {
            buildJsonObject {
                put("text", it.text)
                put("auto", it.isAutoCommit)
                put("verbatim", it.isVerbatim)
                // Rounded: the last digits of exp() may differ between platforms.
                put("confidence", (it.confidence * 1_000_000).roundToLong() / 1_000_000.0)
            }
        },
    )

    private val EXTRA_WORDS = listOf(
        "", " ", "a", "x", "aa", "Ram", "NEPAL", "namasteee", "ma", "ra", "chha", "pachas", "ek", "123", "१२३",
        "घर", "GitHub", "foo_bar", "@ram", "#nepal", "a@b.com", "https://example.com/x", "www.example.com",
        "example.com", "don't", "x-ray", "qwrtpsdfg", "zzzz", "aaaaaaaaaaaaaaaa", "kshetra", "gyan", "xetri", "🙂",
    )

    private val EXTRA_SENTENCES = listOf(
        "", " ", "ma ghar janchu.", "ma ghar  janchu,\nani sutchu!", "timi (ra ma) \"sathi\" hau?",
        "https://example.com/a?b=c, hera ta", "mail a@b.com. dhanyabad", "v1.2.3 ma 10:30 baje",
        "नमस्ते sathi। kasto chha॥", "bato\u00A0ma\u3000gaadi", "ghar\tma\r\nko chha", "🙂 ramro",
    )

    // Devanagari editing ----------------------------------------------------------------------

    private const val VIRAMA = "\u094D"
    private const val ZWJ = "\u200D"
    private const val ZWNJ = "\u200C"

    private val COMPOSE_CONTEXTS = listOf(
        "", "क", "र", "क$VIRAMA", "र$VIRAMA", "र$VIRAMA$ZWJ", "क$VIRAMA$ZWNJ", "कि", "$ZWNJ" + "ि", "क$ZWNJ" + "ि",
        "ि", "सि", "स$VIRAMA" + "ि", "का", "कं", "कँ", "कः", "कु", "के", "क़", "ड", "न", "ऩ", "ऱ", "अ", "आ", "ओ", "ज्ञ", "क्ष",
        "म घर", "घर ", "abc", "क।", "५", "🙂", "क्\u093C", "कं\u0951", "ा", "ँ", "त्त्र",
    )
    private val COMPOSE_INSERTS = listOf(
        "क", "र", "स", "त", VIRAMA, "ि", "ी", "ा", "ु", "े", "ो", "ँ", "ं", "ः", "\u093C", ZWJ, ZWNJ, "र$VIRAMA", "$VIRAMA" + "र",
        "त्र", "ज्ञ", "क्ष", "र$VIRAMA$ZWJ", "\u0958", "\u0929", "\u0951", "अ", "।", " ", "a", "५", "🙂", "",
    )

    private fun compose(root: File): List<JsonObject> {
        val rows = ArrayList<JsonObject>()
        fun row(before: String, insert: String, preeti: Boolean): String {
            val action = DevanagariUnicodeComposer.compose(before, insert, preeti)
            rows.add(
                buildJsonObject {
                    put("id", "cmp-${number(rows.size + 1)}")
                    put("op", "compose")
                    put("before", before)
                    put("insert", insert)
                    put("preeti", preeti)
                    put("expect", buildJsonObject {
                        put("deleteBefore", action.deleteCharsBeforeCursor)
                        put("insert", action.insertText)
                    })
                },
            )
            return before.dropLast(action.deleteCharsBeforeCursor) + action.insertText
        }
        for (preeti in listOf(false, true)) {
            // The public composition set, key by key.
            for (line in lines(root, COMPOSITION_SET)) {
                val keys = line.getValue("input_sequence").jsonArray.map { it.jsonPrimitive.content }
                keys.filter { !it.startsWith("<") }.fold("") { text, key -> row(text, key, preeti) }
            }
            for (before in COMPOSE_CONTEXTS) for (insert in COMPOSE_INSERTS) row(before, insert, preeti)
        }
        return rows
    }

    private fun delete(root: File): List<JsonObject> {
        val texts = LinkedHashSet<String>()
        for (before in COMPOSE_CONTEXTS) for (insert in COMPOSE_INSERTS) texts.add(before + insert)
        for (line in lines(root, COMPOSITION_SET)) {
            val expected = line.getValue("expected").jsonPrimitive.content
            for (end in 0..expected.length) texts.add(expected.substring(0, end))
        }
        return texts.mapIndexed { i, text ->
            buildJsonObject {
                put("id", "del-${number(i + 1)}")
                put("op", "delete")
                put("before", text)
                put("expect", DevanagariDeletionEngine.charsToDeleteBeforeCursor(text))
            }
        }
    }

    // Full stop -------------------------------------------------------------------------------

    /**
     * Keys for one editor. `।` is the full stop key and `‥` the same key again within the double
     * tap time; `␣` is a quick second space; `←` moves the cursor away and back, which the session
     * sees as another position; anything else is typed as it is.
     */
    private val FULL_STOP_KEYS = listOf(
        "।", "।‥", "।‥‥", "।‥‥‥", "।।", "।5", "।५", "।c", "।com", "। a", "।‥3", "।←‥", "।←5", " ␣", "।␣", " ␣a", "।com।np", "‥",
    )
    private val FULL_STOP_TEXTS = listOf(
        "", "घर", "ghar", "नेपाल।", "मेरो phone", "thik chha ", "वर्ष २०८३", "३", "3", "25", "192.168", "name@site", "@ram",
        "https://example", "www", "WWW", "www.google", "example", "my_file", "घर..", "hello?", "a.b", ".", "a.", " ",
    )
    private val FIELDS = listOf("text", "search", "email", "url", "password", "number", "tel", "date")

    private fun fullStop(): List<JsonObject> {
        val rows = ArrayList<JsonObject>()
        for (field in FIELDS) for (language in listOf("ne", "en")) {
            if (language == "en" && field != "text") continue
            val texts = if (field == "text") FULL_STOP_TEXTS else FULL_STOP_TEXTS.take(6)
            for (start in texts) for (keys in FULL_STOP_KEYS) {
                rows.add(
                    buildJsonObject {
                        put("id", "fst-${number(rows.size + 1)}")
                        put("op", "full_stop")
                        put("field", field)
                        put("language", language)
                        put("start", start)
                        put("keys", keys)
                        put("expect", strings(typeFullStops(start, keys, field, language)))
                    },
                )
            }
        }
        return rows
    }

    /** The text after every key, typed the way the keyboard drives the session. */
    private fun typeFullStops(start: String, keys: String, field: String, language: String): List<String> {
        val session = NepaliFullStopSession()
        val prose = NepaliFullStopRules.isProseFieldType(field)
        val text = StringBuilder(start)
        var moved = 0
        return keys.map { key ->
            val cursor = text.length + moved
            when (key) {
                '।', '‥' -> {
                    val step = session.onFullStopTap(text, cursor, prose, isConsecutiveTap = key == '‥')
                    text.setLength(text.length - step.deleteBefore)
                    text.append(step.insert)
                    session.onStepApplied(step, text.length + moved)
                }
                '␣' -> {
                    session.shouldRestorePeriod(text, cursor, " ")
                    val edit = NepaliFullStopRules.doubleSpaceReplacement(text.toString(), language, prose)
                    if (edit != null) text.setLength(text.length - 1)
                    text.append(edit ?: " ")
                }
                '←' -> moved++
                else -> {
                    if (session.shouldRestorePeriod(text, cursor, key.toString())) text.setCharAt(text.length - 1, '.')
                    text.append(key)
                }
            }
            text.toString()
        }
    }

    // Tools -----------------------------------------------------------------------------------

    private fun calendar(): List<JsonObject> {
        val rows = ArrayList<JsonObject>()
        fun row(op: String, input: List<Int>, expect: JsonElement) = rows.add(
            buildJsonObject {
                put("id", "cal-${number(rows.size + 1)}")
                put("op", op)
                put("input", JsonArray(input.map { JsonPrimitive(it) }))
                put("expect", expect)
            },
        )
        for (year in BikramSambatCalendar.SUPPORTED_RANGE) for (month in 1..12) {
            val first = BsDate(year, month, 1)
            row("month", listOf(year, month), buildJsonObject {
                put("days", BikramSambatCalendar.daysInMonth(year, month))
                put("firstWeekday", BikramSambatCalendar.dayOfWeek(first))
                put("firstAd", ad(BikramSambatCalendar.bsToAd(first)))
                put("name", BikramSambatCalendar.MONTH_NAMES_NEPALI[month - 1])
            })
        }
        val start = BikramSambatCalendar.epochDayOf(BikramSambatCalendar.EPOCH_AD)
        val end = BikramSambatCalendar.epochDayOf(BikramSambatCalendar.SUPPORTED_AD_RANGE.endInclusive)
        for (epochDay in (start..end step 97) + end) {
            val gregorian = BikramSambatCalendar.adFromEpochDay(epochDay)
            val bs = BikramSambatCalendar.adToBs(gregorian)
            row("adToBs", listOf(gregorian.year, gregorian.month, gregorian.day), buildJsonObject {
                put("bs", JsonArray(listOf(bs.year, bs.month, bs.day).map { JsonPrimitive(it) }))
                put("weekday", BikramSambatCalendar.dayOfWeek(bs))
                put("weekdayNepali", BikramSambatCalendar.weekdayNepali(bs))
                put("nepali", BikramSambatCalendar.formatNepali(bs))
                put("numeric", BikramSambatCalendar.formatNepaliNumeric(bs))
                put("english", BikramSambatCalendar.formatEnglish(bs))
            })
            row("bsToAd", listOf(bs.year, bs.month, bs.day), ad(BikramSambatCalendar.bsToAd(bs)))
        }
        // Days that do not exist, and days outside the tables.
        for (bad in listOf(listOf(1969, 12, 1), listOf(2101, 1, 1), listOf(2083, 0, 1), listOf(2083, 13, 1), listOf(2083, 1, 33))) {
            row("bsToAd", bad, JsonNull)
        }
        for (bad in listOf(listOf(1913, 4, 12), listOf(2100, 1, 1), listOf(2026, 2, 29), listOf(2026, 13, 1), listOf(2026, 1, 0))) {
            row("adToBs", bad, JsonNull)
        }
        return rows
    }

    private fun ad(date: AdDate) = JsonArray(listOf(date.year, date.month, date.day).map { JsonPrimitive(it) })

    private fun preeti(root: File): List<JsonObject> {
        val legacy = (' '..'~').map { it.toString() } + listOf(
            "g]kfn", "gd:t]", "sf7df8f}+", "x'g'x'G5", "/fd|f]", "ljBfyL{", "lk|o", "lzIff", "sfo{qmd", "sfo{s|d", "sLlt{",
            "O{Zj/", "km\"n", "emf]nf", "pmF", "sIff", "p4f/", ";Demgf", ">L", "s07", "cf}iflw", "@)*#", "..", "",
            "sf7df8f}+ dxfgu/kflnsf .", "d]/f] gfd /fd xf].", "g]kfn\nef/t", "§ÅÆ×¶",
        )
        val expected = WORD_SETS.flatMap { path -> lines(root, path).map { it.getValue("expected").jsonPrimitive.content } }
        val unicode = (NepaliSnippets.all.map { it.text } + expected + ('\u0900'..'\u097F').map { it.toString() }).distinct()
        return legacy.map { "preetiToUnicode" to it }.plus(unicode.map { "unicodeToPreeti" to it }).mapIndexed { i, (op, text) ->
            buildJsonObject {
                put("id", "pre-${number(i + 1)}")
                put("op", op)
                put("input", text)
                put("expect", if (op == "preetiToUnicode") {
                    PreetiUnicodeConverter.preetiToUnicode(text)
                } else {
                    PreetiUnicodeConverter.unicodeToPreeti(text)
                })
            }
        }
    }

    private fun numbers(): List<JsonObject> {
        val written = listOf(
            "0", "7", "10", "999", "1000", "12345", "123456", "1234567", "12345678", "9007199254740993", "9223372036854775807",
            "9223372036854775808", "-5", "-12345.67", "1.5", "1.50", "0.001", ".5", "5.", "1,23,456", "१२३४५", "१२३.४५", "1२3", "abc", "",
            " 42 ", "1e5", "1.2.3", "+5", "--5",
        )
        val texts = written + listOf("वर्ष २०८३ को 15 गते", "phone 9841000000", "10:30", "no digits", "५०% and 50%")
        val rows = ArrayList<JsonObject>()
        fun row(op: String, input: String, expect: String?) = rows.add(
            buildJsonObject {
                put("id", "num-${number(rows.size + 1)}")
                put("op", op)
                put("input", input)
                put("expect", expect)
            },
        )
        for (text in texts) {
            row("toNepali", text, NepaliDigits.convert(text, DigitSystem.DEVANAGARI))
            row("toInternational", text, NepaliDigits.convert(text, DigitSystem.INTERNATIONAL))
        }
        for (text in written) {
            row("format", text, NepaliDigits.parse(text.trim())?.let { NepaliDigits.format(it, DigitSystem.DEVANAGARI, grouping = true) })
        }
        return rows
    }

    private fun hardwareKeys(): List<JsonObject> {
        val layouts = listOf(
            "nepali_bakaman", "nepali_bakaman_preeti", "nepali_alphabet", "nepali_romanized", "nepali_unicode_phonetic", "qwerty",
        )
        return layouts.map { layout ->
            buildJsonObject {
                put("id", "key-$layout")
                put("op", "hardware_keys")
                put("layout", layout)
                // By US keycap: every printable ASCII character is one key, plain or shifted.
                put("expect", JsonObject((('!'..'~')).associate { key ->
                    val typed = NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.layoutForCharactersId(layout), key)
                    key.toString() to JsonPrimitive(typed)
                }))
            }
        }
    }

    private fun snippets(): List<JsonObject> =
        listOf("", " ", "namaste", "NAMASTE", "नमस्ते", "thank", "श्री", "danda", "zzz").mapIndexed { i, query ->
            buildJsonObject {
                put("id", "snp-${number(i + 1)}")
                put("op", "snippets")
                put("query", query)
                put("expect", JsonArray(NepaliSnippets.search(query).map {
                    strings(listOf(it.text, it.hint, it.category.name.lowercase()))
                }))
            }
        }

    // Helpers ---------------------------------------------------------------------------------

    private fun number(n: Int): String = n.toString().padStart(4, '0')

    private fun strings(values: List<String>) = JsonArray(values.map { JsonPrimitive(it) })

    private fun lines(root: File, path: String): List<JsonObject> {
        require(path in INPUT_FILES) { "not an input of the golden vectors: $path" }
        return File(root, path).readLines().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }
    }

    private fun inputs(root: File, path: String): List<String> =
        lines(root, path).map { it.getValue("input").jsonPrimitive.content }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

fun main() {
    val directory = File(GoldenVectors.DIRECTORY)
    directory.mkdirs()
    for ((name, content) in GoldenVectors.generate(File("."))) {
        File(directory, name).writeText(content)
        println("$name: ${content.count { it == '\n' }} lines, ${content.encodeToByteArray().size} bytes")
    }
}

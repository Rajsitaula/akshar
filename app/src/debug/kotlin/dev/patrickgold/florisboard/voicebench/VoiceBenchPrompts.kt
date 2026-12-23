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

package dev.patrickgold.florisboard.voicebench

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Random

/**
 * A sentence to read. [text] is the reference exactly as the manifest (or the tester) wrote it.
 * [spoken] is the reading-aloud form, present only when it differs from [text].
 */
data class BenchPrompt(
    val id: String,
    val dataset: String,
    val split: String,
    val category: String,
    val text: String,
    val spoken: String?,
    val tags: List<String>,
    val fromManifest: Boolean,
)

/** The conditions of section 4 of `benchmarks/voice/recording/PROTOCOL.md`. */
enum class BenchCondition(
    val id: String,
    val environment: String,
    val micDistance: String,
    val speakingSpeed: String,
    val pauses: String,
    val label: String,
) {
    C0("c0", "quiet", "near", "normal", "none", "quiet room, phone near, normal speed"),
    C1("c1", "fan", "near", "normal", "none", "fan noise"),
    C2("c2", "traffic", "near", "normal", "none", "traffic noise"),
    C3("c3", "quiet", "arm_length", "normal", "none", "phone at arm's length"),
    C4("c4", "quiet", "near", "fast", "none", "fast speech"),
    C5("c5", "quiet", "near", "normal", "natural", "natural pauses"),
    C6("c6", "traffic", "arm_length", "fast", "none", "traffic, arm's length, fast (optional)"),
    ;

    /** The four descriptive values, for the `meta.condition_tags` field of an exported line. */
    val tags: List<String> get() = listOf(environment, micDistance, speakingSpeed, pauses)
}

/** Device classes of section 5 of the protocol. [code] is the short form used in file names. */
enum class BenchDeviceClass(val id: String, val code: String, val label: String) {
    LOW_END("low_end", "low", "entry level, 4 GB RAM or less"),
    MID_RANGE("mid_range", "mid", "middle of the market, 6 to 8 GB RAM"),
    FLAGSHIP("flagship", "flag", "top model of its generation"),
}

/** The bundled recording manifest, reading sheets and reading order. No Android types. */
object VoiceBenchPrompts {
    /** Version of the manifest copied to `app/src/debug/res/raw/voicebench_prompts.jsonl`. */
    const val MANIFEST_VERSION = "0.1.0"
    const val MANIFEST_FILE = "akshar-realworld-v$MANIFEST_VERSION.jsonl"
    const val MANIFEST_DATASET = "akshar-realworld"
    const val FREE_TEXT_DATASET = "akshar-android-freetext"
    const val FREE_TEXT_SPLIT = "dev"
    const val FREE_TEXT_CATEGORY = "free_text"
    const val PROMPT_SCHEMA = "akshar.voice.prompt/1"

    /** Prompts with this tag are the core prompts every speaker of a split reads. */
    const val CORE_TAG = "condition_matrix"
    const val PARAGRAPH_CATEGORY = "paragraph"

    val SPLITS: List<String> = listOf("dev", "validation", "test")

    private val SPEAKER_ID = Regex("spk-[0-9]{4}")

    /** Parses the JSON Lines manifest. A line with another schema or a repeated id is an error. */
    fun parseManifest(jsonl: String): List<BenchPrompt> {
        val seen = HashSet<String>()
        val prompts = ArrayList<BenchPrompt>()
        for ((index, line) in jsonl.split('\n').withIndex()) {
            if (line.isBlank()) continue
            val row = Json.parseToJsonElement(line).jsonObject
            require(row.string("schema") == PROMPT_SCHEMA) { "line ${index + 1}: schema must be $PROMPT_SCHEMA" }
            val id = requireNotNull(row.string("id")) { "line ${index + 1}: no id" }
            require(seen.add(id)) { "line ${index + 1}: duplicate prompt id $id" }
            prompts.add(
                BenchPrompt(
                    id = id,
                    dataset = MANIFEST_DATASET,
                    split = requireNotNull(row.string("split")) { "$id: no split" },
                    category = requireNotNull(row.string("category")) { "$id: no category" },
                    text = requireNotNull(row.string("text")) { "$id: no text" },
                    spoken = row.string("spoken")?.takeIf { it.isNotBlank() },
                    tags = row["tags"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
                    fromManifest = true,
                ),
            )
        }
        return prompts
    }

    private fun JsonObject.string(name: String): String? = this[name]?.jsonPrimitive?.takeIf { it.isString }?.content

    /**
     * A prompt for typed or pasted text. The id is derived from the text alone, so the same
     * sentence gets the same id in every session and repeated readings group together in the
     * scorer. Returns null for blank text.
     */
    fun freeText(text: String): BenchPrompt? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val nfc = Normalizer.normalize(trimmed, Normalizer.Form.NFC)
        val digest = MessageDigest.getInstance("SHA-256").digest(nfc.toByteArray(Charsets.UTF_8))
        val id = "free-" + digest.take(5).joinToString("") { "%02x".format(it) }
        val none = emptyList<String>()
        return BenchPrompt(id, FREE_TEXT_DATASET, FREE_TEXT_SPLIT, FREE_TEXT_CATEGORY, trimmed, null, none, false)
    }

    fun categories(prompts: List<BenchPrompt>): List<String> = prompts.map { it.category }.distinct().sorted()

    /** Prompts of [split] and [category]; null means "any". Manifest order is kept. */
    fun filter(prompts: List<BenchPrompt>, split: String?, category: String?): List<BenchPrompt> =
        prompts.filter { (split == null || it.split == split) && (category == null || it.category == category) }

    /** Number of reading sheets of a split (protocol section 3). */
    fun sheetCount(split: String): Int = when (split) {
        "test" -> 4
        "dev" -> 3
        "validation" -> 2
        else -> 1
    }

    fun corePrompts(prompts: List<BenchPrompt>, split: String): List<BenchPrompt> =
        prompts.filter { it.split == split && CORE_TAG in it.tags }.sortedBy { it.id }

    /**
     * Reading sheet [sheet] (1-based) of [split]: of the prompts that are not core prompts, those
     * whose number inside their category (ordered by id, counted from 0) modulo the number of
     * sheets, plus 1, equals [sheet].
     */
    fun sheet(prompts: List<BenchPrompt>, split: String, sheet: Int): List<BenchPrompt> {
        val count = sheetCount(split)
        require(sheet in 1..count) { "split $split has sheets 1 to $count" }
        return prompts.filter { it.split == split && CORE_TAG !in it.tags }
            .groupBy { it.category }
            .flatMap { (_, group) -> group.sortedBy { it.id }.filterIndexed { index, _ -> index % count + 1 == sheet } }
            .sortedBy { it.id }
    }

    /**
     * The order in which a list is read: shuffled so that categories mix, with the paragraphs
     * spread evenly through the session. The same [seed] always gives the same order, and the
     * order is exported with the results.
     */
    fun readingOrder(prompts: List<BenchPrompt>, seed: String): List<BenchPrompt> {
        val random = Random(seed.hashCode().toLong())
        val long = prompts.filter { it.category == PARAGRAPH_CATEGORY }.sortedBy { it.id }.toMutableList()
        val rest = prompts.filter { it.category != PARAGRAPH_CATEGORY }.sortedBy { it.id }.toMutableList()
        long.shuffle(random)
        rest.shuffle(random)
        if (long.isEmpty()) return rest
        val out = ArrayList<BenchPrompt>(prompts.size)
        val total = prompts.size
        var nextLong = 0
        var nextRest = 0
        for (position in 0 until total) {
            // Paragraph k sits in the middle of the k-th of equally long stretches.
            val due = nextLong < long.size && position >= ((nextLong + 0.5) * total / long.size).toInt()
            if ((due || nextRest >= rest.size) && nextLong < long.size) {
                out.add(long[nextLong++])
            } else {
                out.add(rest[nextRest++])
            }
        }
        return out
    }

    fun isSpeakerId(value: String): Boolean = SPEAKER_ID.matches(value)

    /**
     * Keeps a typed speaker code harmless: letters, digits, hyphen and underscore only, at most
     * 16 characters. It is a code such as `S07`, never a name.
     */
    fun cleanSpeakerCode(value: String): String =
        value.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }.take(16)
}

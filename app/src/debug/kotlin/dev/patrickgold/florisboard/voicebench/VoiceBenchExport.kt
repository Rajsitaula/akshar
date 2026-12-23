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

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToLong

/** The phone, described only by what every phone of that model shares. No serial, no Android ID. */
data class BenchDevice(val manufacturer: String, val model: String, val sdk: Int, val release: String) {
    val machine: String get() = "$manufacturer $model, Android $release (SDK $sdk)"
    val deviceModel: String get() = "$manufacturer $model"
}

/** The build under test. */
data class BenchApp(
    val versionName: String,
    val edition: String,
    val gitCommit: String,
    val modelId: String,
    val modelSha256: String?,
)

/** What the speaker agreed to, as the coordinator entered it from the speaker sheet. */
data class BenchConsent(val version: String, val benchmarkUse: Boolean, val publicRelease: Boolean)

/**
 * Writers for everything the utility exports. They only build text: the Android side decides
 * where it goes, and it goes nowhere without the system file picker.
 *
 * The hypothesis lines follow `akshar.voice.hyp/1` so that `voice_manifest_join.py` and
 * `voice_score.py` read them unchanged. Text is written exactly as the pipeline produced it.
 */
object VoiceBenchExport {
    const val HYP_SCHEMA = "akshar.voice.hyp/1"
    const val RUN_SCHEMA = "akshar.voice.bench.run/1"
    const val RECORDING_SCHEMA = "akshar.voice.recording/1"
    const val NOT_MEASURED = "NOT_MEASURED"
    const val CAPTURE_PATH = "keyboard_utility"

    /** A status for a take nobody has listened to yet. The protocol's checker replaces it. */
    const val STATUS_UNCHECKED = "unchecked"
    const val STATUS_SUPERSEDED = "superseded"

    const val RAW_STAGE_DEFINITION =
        "Segments delivered by the production controller (live segmentation, lexicon-aware decoder and " +
            "word-boundary rules), joined by one space, before the grammar and punctuation stage. It is NOT " +
            "the greedy CTC output of the whole clip that the desktop harness calls raw."
    const val LIVE_STAGE_DEFINITION =
        "What the keyboard would have committed into an empty text field: the same segments through the " +
            "production VoiceDictationWriter and VoiceCommitComposer, including the closing mark and the " +
            "trailing space."

    /** Metrics the utility can never fill, with the reason, for the run information. */
    val NEVER_MEASURED: Map<String, String> = mapOf(
        "live_total_ms" to "The controller does not report the time spent in feature extraction and decoding.",
        "features_ms" to "Not exposed by the controller.",
        "decode_ms" to "Not exposed by the controller. model_infer_ms covers the acoustic model only.",
        "model_ready_ms" to "The controller does not say when the model finished loading.",
        "cpu_percent" to "Not sampled.",
        "peak_rss_mb" to "Only sampled Java and native heap are recorded, not the resident set size.",
    )

    // Hypotheses ------------------------------------------------------------------------------

    /**
     * One hypothesis line. `id` is the prompt id alone: the manifest join looks the prompt up by
     * it, and the scorer groups repeated readings of a prompt by it. What makes the line unique
     * (attempt number and session code) is in `meta.utterance`.
     */
    fun hypothesisLine(attempt: BenchAttempt, session: String, device: BenchDevice): JsonObject {
        val prompt = attempt.prompt
        val timing = attempt.timing
        return buildJsonObject {
            put("schema", HYP_SCHEMA)
            put("dataset", prompt.dataset)
            put("split", prompt.split)
            put("id", prompt.id)
            put("speaker", attempt.speaker?.takeIf { it.isNotEmpty() })
            put("category", prompt.category)
            put("audio_sec", round(timing.audioSec, 3))
            put("ref_raw", prompt.text)
            put("ref_norm", JsonNull)
            putJsonObject("stages") {
                put("raw", attempt.rawText.orEmpty())
                put("live", attempt.liveText.orEmpty())
            }
            put("timing", timingObject(timing))
            putJsonObject("meta") {
                put("utterance", utteranceId(attempt, session))
                put("session", session)
                put("attempt", attempt.attempt)
                put("seq", attempt.seq)
                put("source", attempt.source.name.lowercase())
                put("replay_of_seq", attempt.replayOf)
                putJsonObject("device") {
                    put("manufacturer", device.manufacturer)
                    put("model", device.model)
                    put("sdk", device.sdk)
                }
                put("speaker_code", attempt.speaker?.takeIf { it.isNotEmpty() })
                put("condition", attempt.condition?.id)
                putJsonArray("condition_tags") { attempt.condition?.tags?.forEach { add(JsonPrimitive(it)) } }
                put("device_class", attempt.deviceClass?.id)
                put("model_cold", timing.modelCold)
                put("end_reason", attempt.endReason)
                put("segments", attempt.segments.size)
                put("forced_splits", attempt.forcedSplits)
                put("audio_sha256", attempt.audio?.sha256)
                if (prompt.fromManifest) put("manifest_version", VoiceBenchPrompts.MANIFEST_VERSION)
            }
        }
    }

    fun utteranceId(attempt: BenchAttempt, session: String): String {
        val kind = if (attempt.source == AttemptSource.REPLAY) "r" else "a"
        return "${attempt.prompt.id}#$kind${attempt.attempt}.${attempt.seq}@$session"
    }

    private fun timingObject(timing: AttemptTiming): JsonObject = buildJsonObject {
        put("source_open_ms", round(timing.sourceOpenMs, 1))
        put("first_audio_ms", round(timing.firstAudioMs, 1))
        put("first_preview_ms", round(timing.firstPreviewMs, 1))
        put("first_segment_ms", round(timing.firstSegmentMs, 1))
        put("stop_to_final_ms", round(timing.stopToFinalMs, 1))
        put("finalize_ms", round(timing.finalizeMs, 1))
        put("total_ms", round(timing.totalMs, 1))
        put("model_open_ms", round(timing.modelOpenMs, 1))
        put("model_infer_ms", round(timing.inferMs, 1))
        put("model_infer_calls", timing.inferCalls)
        put("model_real_time_factor", round(timing.modelRealTimeFactor, 4))
        put("text_stage_ms", round(timing.textStageMs, 2))
        put("java_heap_peak_mb", round(timing.javaHeapPeakMb, 1))
        put("native_heap_peak_mb", round(timing.nativeHeapPeakMb, 1))
    }

    /**
     * The scored attempts of one kind as JSON Lines. Live readings and replays go to different
     * files: a replay is the same audio again and must not be counted as another reading. Prompts
     * of the manifest and free text go to different files as well, because only the former can go
     * through `voice_manifest_join.py`, which stops at an id the manifest does not have.
     */
    fun hypotheses(
        attempts: List<BenchAttempt>,
        source: AttemptSource,
        fromManifest: Boolean,
        session: String,
        device: BenchDevice,
    ): String = attempts
        .filter { it.isScored && it.source == source && it.prompt.fromManifest == fromManifest }
        .joinToString("") { hypothesisLine(it, session, device).toString() + "\n" }

    /** `hyp-live.jsonl`, `hyp-replay.jsonl`, `hyp-live-freetext.jsonl` or `hyp-replay-freetext.jsonl`. */
    fun hypothesisFileName(source: AttemptSource, fromManifest: Boolean): String =
        "hyp-" + source.name.lowercase() + (if (fromManifest) "" else "-freetext") + ".jsonl"

    // Run information -------------------------------------------------------------------------

    fun runInfo(
        session: VoiceBenchSession,
        device: BenchDevice,
        app: BenchApp,
        exportedOn: String,
        readingOrder: List<String> = emptyList(),
    ): JsonObject {
        val attempts = session.attempts
        val live = attempts.filter { it.isScored && it.source == AttemptSource.LIVE }
        val replays = attempts.filter { it.isScored && it.source == AttemptSource.REPLAY }
        val cold = live.firstOrNull { it.timing.modelCold && it.timing.modelOpenMs != null }
        val startup = live.mapNotNull { it.timing.firstAudioMs }.sorted()
        val inferred = (live + replays).filter { it.timing.inferMs != null && it.timing.audioSec > 0.0 }
        val audioSec = inferred.sumOf { it.timing.audioSec }
        fun summary(pick: (AttemptTiming) -> Double?): JsonElement =
            spreadObject(VoiceBenchMetrics.spread(live.mapNotNull { pick(it.timing) }))
        return buildJsonObject {
            put("schema", RUN_SCHEMA)
            put("tool", "Akshar Voice Bench (Android developer utility)")
            put("session", session.code)
            put("exported_on", exportedOn)
            put("machine", device.machine)
            putJsonObject("device") {
                put("manufacturer", device.manufacturer)
                put("model", device.model)
                put("sdk", device.sdk)
                put("android_version", device.release)
            }
            putJsonObject("app") {
                put("version", app.versionName)
                put("edition", app.edition)
                put("build_type", "debug")
                put("git_commit", app.gitCommit)
            }
            put("model_id", app.modelId)
            put("model_sha256", app.modelSha256)
            put("manifest_version", VoiceBenchPrompts.MANIFEST_VERSION)
            put("dataset_version", VoiceBenchPrompts.MANIFEST_VERSION)
            putJsonObject("normalization") {
                put("version", VoiceBenchNormalizer.VERSION)
                put("fingerprint", VoiceBenchNormalizer.fingerprint())
                put(
                    "note",
                    "Used only for the numbers shown on the phone. The numbers of record come from " +
                        "voice_score.py on the exported hypothesis file.",
                )
            }
            putJsonObject("stage_definitions") {
                put("raw", RAW_STAGE_DEFINITION)
                put("live", LIVE_STAGE_DEFINITION)
            }
            putJsonObject("counts") {
                put("attempts", attempts.size)
                put("scored_live", live.size)
                put("scored_replay", replays.size)
                put("void", attempts.count { it.status == AttemptStatus.VOID })
                put("cancelled", attempts.count { it.status == AttemptStatus.CANCELLED })
                put("error", attempts.count { it.status == AttemptStatus.ERROR })
                put("collection_takes", attempts.count { it.collection })
                put("prompts", live.map { it.prompt.id }.distinct().size)
            }
            put("speakers", JsonArray(attempts.mapNotNull { it.speaker }.filter { it.isNotEmpty() }.distinct().sorted()
                .map { JsonPrimitive(it) }))
            // Keys the scorer copies into its timing block.
            put("mic_startup_ms", if (startup.isEmpty()) JsonPrimitive(NOT_MEASURED) else num(median(startup), 1))
            put(
                "mic_startup_ms_definition",
                "Median over scored live attempts of: tap on Record to the first 50 ms chunk of audio handed " +
                    "to the pipeline.",
            )
            put("cold_load_ms", cold?.timing?.modelOpenMs?.let { num(it, 1) } ?: JsonPrimitive(NOT_MEASURED))
            put(
                "cold_load_ms_definition",
                "Time inside the platform's model open call on the first cold attempt. Tokenizer and lexicon " +
                    "loading are not included.",
            )
            put(
                "model_real_time_factor",
                if (audioSec > 0.0) num(inferred.sumOf { it.timing.inferMs ?: 0.0 } / 1000.0 / audioSec, 4)
                else JsonPrimitive(NOT_MEASURED),
            )
            put(
                "model_real_time_factor_definition",
                "Acoustic model time (previews included) over audio time, for attempts where the model was " +
                    "instrumented. Feature extraction, decoding and the text stage are not included, so this is " +
                    "not the pipeline's real-time factor.",
            )
            putJsonObject("timing_summary") {
                put("first_audio_ms", summary { it.firstAudioMs })
                put("source_open_ms", summary { it.sourceOpenMs })
                put("first_preview_ms", summary { it.firstPreviewMs })
                put("stop_to_final_ms", summary { it.stopToFinalMs })
                put("model_infer_ms", summary { it.inferMs })
                put("java_heap_peak_mb", summary { it.javaHeapPeakMb })
                put("native_heap_peak_mb", summary { it.nativeHeapPeakMb })
            }
            putJsonObject("not_measured") { NEVER_MEASURED.forEach { (name, why) -> put(name, why) } }
            put("on_screen_summary", onScreenSummary(live))
            put("reading_order", JsonArray(readingOrder.map { JsonPrimitive(it) }))
        }
    }

    /** Corpus-level rates over the scored live attempts, as the phone showed them. A convenience. */
    private fun onScreenSummary(live: List<BenchAttempt>): JsonElement {
        val scores = live.mapNotNull { it.scores }
        if (scores.isEmpty()) return JsonPrimitive(NOT_MEASURED)
        fun rate(errors: Int, total: Int): JsonElement = if (total > 0) num(errors.toDouble() / total, 6) else JsonNull
        fun wer(pick: (AttemptScores) -> TextScore) =
            rate(scores.sumOf { pick(it).words.errors }, scores.sumOf { pick(it).words.reference })
        return buildJsonObject {
            put("note", "Convenience numbers from the phone. Score the hypothesis file for the numbers of record.")
            put("utterances", scores.size)
            put("live_wer_normalized", wer { it.liveNormalized })
            put("live_wer_strict", wer { it.liveStrict })
            put("raw_wer_normalized", wer { it.rawNormalized })
            put("raw_wer_strict", wer { it.rawStrict })
        }
    }

    private fun spreadObject(spread: Spread?): JsonElement {
        if (spread == null) return JsonPrimitive(NOT_MEASURED)
        return buildJsonObject {
            put("n", spread.n)
            put("mean", round(spread.mean, 2))
            put("min", round(spread.min, 2))
            put("max", round(spread.max, 2))
            put("std_dev", round(spread.stdDev, 2))
        }
    }

    // CSV -------------------------------------------------------------------------------------

    val CSV_COLUMNS: List<String> = listOf(
        "session", "seq", "prompt_id", "dataset", "split", "category", "attempt", "source", "replay_of_seq",
        "status", "end_reason", "collection", "speaker", "condition", "device_class", "ref_words",
        "live_wer_normalized", "live_wer_strict", "live_cer_normalized", "live_cer_strict",
        "live_sub", "live_ins", "live_del", "live_exact_normalized",
        "raw_wer_normalized", "raw_wer_strict", "raw_cer_normalized",
        "stage_fixed_words", "stage_broken_words",
        "audio_sec", "source_open_ms", "first_audio_ms", "first_preview_ms", "first_segment_ms",
        "stop_to_final_ms", "finalize_ms", "total_ms", "model_cold", "model_open_ms", "model_infer_ms",
        "model_real_time_factor", "text_stage_ms", "java_heap_peak_mb", "native_heap_peak_mb",
        "segments", "forced_splits", "audio_file", "audio_sha256", "device_model", "android_sdk",
    )

    /** One row per attempt, every attempt of the session, including void, cancelled and failed ones. */
    fun csv(session: VoiceBenchSession, device: BenchDevice): String {
        val out = StringBuilder()
        out.append(CSV_COLUMNS.joinToString(",")).append('\n')
        for (attempt in session.attempts) {
            val scores = attempt.scores
            val timing = attempt.timing
            val row = listOf<Any?>(
                session.code, attempt.seq, attempt.prompt.id, attempt.prompt.dataset, attempt.prompt.split,
                attempt.prompt.category, attempt.attempt, attempt.source.name.lowercase(), attempt.replayOf ?: "",
                attempt.status.name.lowercase(), attempt.endReason, attempt.collection, attempt.speaker.orEmpty(),
                attempt.condition?.id.orEmpty(), attempt.deviceClass?.id.orEmpty(),
                scores?.liveNormalized?.words?.reference,
                scores?.liveNormalized?.words?.rate, scores?.liveStrict?.words?.rate,
                scores?.liveNormalized?.chars?.rate, scores?.liveStrict?.chars?.rate,
                scores?.liveNormalized?.words?.substitutions, scores?.liveNormalized?.words?.insertions,
                scores?.liveNormalized?.words?.deletions, scores?.liveNormalized?.exact,
                scores?.rawNormalized?.words?.rate, scores?.rawStrict?.words?.rate, scores?.rawNormalized?.chars?.rate,
                scores?.stage?.count(StageEffect.FIXED), scores?.stage?.count(StageEffect.BROKEN),
                timing.audioSec, timing.sourceOpenMs, timing.firstAudioMs, timing.firstPreviewMs,
                timing.firstSegmentMs, timing.stopToFinalMs, timing.finalizeMs, timing.totalMs, timing.modelCold,
                timing.modelOpenMs, timing.inferMs, timing.modelRealTimeFactor, timing.textStageMs,
                timing.javaHeapPeakMb, timing.nativeHeapPeakMb,
                attempt.segments.size, attempt.forcedSplits, attempt.audio?.relativePath.orEmpty(),
                attempt.audio?.sha256.orEmpty(), device.deviceModel, device.sdk,
            )
            check(row.size == CSV_COLUMNS.size) { "CSV row and header differ" }
            out.append(row.joinToString(",") { csvCell(it) }).append('\n')
        }
        return out.toString()
    }

    /** A value that was not measured is written as the words NOT_MEASURED, never as 0 or blank. */
    internal fun csvCell(value: Any?): String = when (value) {
        null -> NOT_MEASURED
        is Double -> if (value.isNaN() || value.isInfinite()) NOT_MEASURED else trim(value, 4)
        is String -> if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
        else -> value.toString()
    }

    // Recordings ------------------------------------------------------------------------------

    /** `<prompt id>_<speaker id>_<condition>_<device code>_t<take>.wav`, as protocol section 7. */
    fun audioFileName(
        promptId: String,
        speaker: String?,
        condition: BenchCondition?,
        deviceClass: BenchDeviceClass?,
        take: Int,
    ): String = listOf(
        promptId,
        speaker?.takeIf { it.isNotEmpty() } ?: NO_SPEAKER,
        condition?.id ?: NO_CONDITION,
        deviceClass?.code ?: NO_DEVICE_CLASS,
        "t$take",
    ).joinToString("_") + ".wav"

    /** Path of a recording below the data root: `audio/<split>/<speaker id>/<file name>`. */
    fun audioRelativePath(split: String, speaker: String?, fileName: String): String =
        "audio/$split/${speaker?.takeIf { it.isNotEmpty() } ?: NO_SPEAKER}/$fileName"

    /**
     * The line that describes one take, written next to the audio when it is kept. The fields a
     * checker fills later (`read_as_prompted`, `said`, `flags`, `checked_by`) are left empty, and
     * `recording_id` is null because only the person who assembles a recordings release can give
     * numbers that are unique across phones.
     */
    fun recordingLine(
        prompt: BenchPrompt,
        speaker: String?,
        condition: BenchCondition?,
        deviceClass: BenchDeviceClass?,
        device: BenchDevice,
        consent: BenchConsent?,
        take: Int,
        audio: KeptAudio,
        recordedOn: String,
        session: String,
        endReason: String,
    ): JsonObject = buildJsonObject {
        put("schema", RECORDING_SCHEMA)
        put("recording_id", JsonNull)
        put("prompt_id", prompt.id)
        put("manifest_version", if (prompt.fromManifest) VoiceBenchPrompts.MANIFEST_VERSION else null)
        put("speaker_id", speaker?.takeIf { it.isNotEmpty() })
        put("split", prompt.split)
        put("condition", condition?.id)
        put("environment", condition?.environment)
        put("mic_distance", condition?.micDistance)
        put("speaking_speed", condition?.speakingSpeed)
        put("pauses", condition?.pauses)
        put("device_class", deviceClass?.id)
        put("device_model", device.deviceModel)
        put("android_version", device.release)
        put("capture_path", CAPTURE_PATH)
        put("sample_rate_hz", VoiceBenchWav.SAMPLE_RATE)
        put("channels", VoiceBenchWav.CHANNELS)
        put("bits_per_sample", VoiceBenchWav.BITS_PER_SAMPLE)
        put("audio_file", audio.relativePath)
        put("audio_sha256", audio.sha256)
        put("audio_sec", round(audio.samples.toDouble() / VoiceBenchWav.SAMPLE_RATE, 3))
        put("take", take)
        put("recorded_on", recordedOn)
        if (consent == null) {
            put("consent", JsonNull)
        } else {
            putJsonObject("consent") {
                put("version", consent.version)
                put("benchmark_use", consent.benchmarkUse)
                put("public_release", consent.publicRelease)
            }
        }
        put("status", STATUS_UNCHECKED)
        put("reject_reason", "")
        put("read_as_prompted", JsonNull)
        put("said", JsonNull)
        put("flags", buildJsonArray { })
        put("checked_by", buildJsonArray { })
        put("notes", "")
        putJsonObject("utility") {
            put("session", session)
            put("end_reason", endReason)
            // Free text has no manifest entry, so its reference travels with the recording.
            if (!prompt.fromManifest) put("reference_text", prompt.text)
        }
    }

    /**
     * Recording lines ready for export: of several takes of one prompt, speaker and condition only
     * the last keeps its status; the earlier ones become `superseded` (protocol section 6).
     */
    fun finalRecordingLines(lines: List<JsonObject>): List<JsonObject> {
        fun key(line: JsonObject) = listOf("prompt_id", "speaker_id", "condition").map { line[it].toString() }
        fun take(line: JsonObject) = (line["take"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val last = lines.groupBy(::key).mapValues { (_, group) -> group.maxOf(::take) }
        return lines.map { line ->
            if (take(line) < last.getValue(key(line))) {
                JsonObject(line.toMutableMap().apply { put("status", JsonPrimitive(STATUS_SUPERSEDED)) })
            } else {
                line
            }
        }
    }

    /**
     * Where the audio of a recording line belongs below an export folder. Null when the line does
     * not name a plain path below `audio/`.
     */
    fun recordingPath(line: JsonObject): String? {
        val path = (line["audio_file"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val parts = path.split('/')
        val plain = parts.size >= 2 && parts.first() == "audio" &&
            parts.none { it.isEmpty() || it == "." || it == ".." }
        return if (plain && '\\' !in path) path else null
    }

    /** `SHA256SUMS` content: one `<hash>  <path>` line per recording, sorted by path. */
    fun sha256Sums(lines: List<JsonObject>): String = lines
        .mapNotNull { line ->
            val file = (line["audio_file"] as? JsonPrimitive)?.content
            val hash = (line["audio_sha256"] as? JsonPrimitive)?.content
            if (file == null || hash == null) null else file to hash
        }
        .sortedBy { it.first }
        .joinToString("") { (file, hash) -> "$hash  $file\n" }

    // Numbers ---------------------------------------------------------------------------------

    private fun median(sorted: List<Double>): Double {
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2.0
    }

    private fun round(value: Double?, digits: Int): JsonElement = if (value == null) JsonNull else num(value, digits)

    private fun num(value: Double, digits: Int): JsonElement {
        if (value.isNaN() || value.isInfinite()) return JsonNull
        var scale = 1.0
        repeat(digits) { scale *= 10.0 }
        return JsonPrimitive((value * scale).roundToLong() / scale)
    }

    private fun trim(value: Double, digits: Int): String {
        var scale = 1.0
        repeat(digits) { scale *= 10.0 }
        return ((value * scale).roundToLong() / scale).toString()
    }

    private const val NO_SPEAKER = "anon"
    private const val NO_CONDITION = "cx"
    private const val NO_DEVICE_CLASS = "unk"
}

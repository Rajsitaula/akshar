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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceBenchExportTest {
    private val device = VoiceBenchFixtures.device
    private val app = VoiceBenchFixtures.app

    private fun JsonObject.text(name: String): String? = this[name]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private fun parse(line: String): JsonObject = Json.parseToJsonElement(line).jsonObject

    /** A session with every kind of attempt the utility can produce. */
    private fun session(): VoiceBenchSession {
        val session = VoiceBenchSession("K7QMD")
        val prompts = VoiceBenchTestFiles.prompts
        val first = prompts.first { it.split == "dev" }
        val second = prompts.last { it.split == "dev" }
        val kept = KeptAudio("a.wav", "audio/dev/S07/a.wav", "ab".repeat(32), 32_000)
        VoiceBenchFixtures.attempt(
            session, prompt = first, raw = first.text, live = first.text + " ",
            timing = VoiceBenchFixtures.timing(modelCold = true), audio = kept, take = 1,
        )
        VoiceBenchFixtures.attempt(session, prompt = first, raw = "", live = "")
        VoiceBenchFixtures.attempt(session, prompt = second, raw = second.text, live = second.text + "। ")
        VoiceBenchFixtures.attempt(session, prompt = first, raw = "x", live = "x ", status = AttemptStatus.VOID)
        VoiceBenchFixtures.attempt(session, prompt = first, raw = "", live = "", status = AttemptStatus.CANCELLED)
        VoiceBenchFixtures.attempt(session, prompt = first, raw = "", live = "", status = AttemptStatus.ERROR)
        VoiceBenchFixtures.attempt(session, prompt = second, raw = null, live = null, collection = true)
        VoiceBenchFixtures.attempt(
            session, prompt = first, raw = first.text, live = first.text + " ", source = AttemptSource.REPLAY,
            replayOf = 1, timing = VoiceBenchFixtures.timing(stopToFinalMs = null, firstAudioMs = 2.0),
        )
        VoiceBenchFixtures.attempt(
            session, prompt = VoiceBenchPrompts.freeText("नमस्ते, के छ?")!!, raw = "नमस्ते के छ",
            live = "नमस्ते के छ? ",
            condition = null, speaker = "", timing = VoiceBenchFixtures.timing(inferMs = null),
        )
        return session
    }

    // Hypotheses ----------------------------------------------------------------------------------

    @Test
    fun `a hypothesis line carries what the scorer reads and nothing that identifies a person`() {
        val session = session()
        val attempt = session.find(1)!!
        val line = VoiceBenchExport.hypothesisLine(attempt, session.code, device)
        assertEquals("akshar.voice.hyp/1", line.text("schema"))
        assertEquals("akshar-realworld", line.text("dataset"))
        assertEquals("dev", line.text("split"))
        assertEquals(attempt.prompt.id, line.text("id"), "the join looks the prompt up by this id")
        assertEquals("S07", line.text("speaker"))
        assertEquals(attempt.prompt.category, line.text("category"))
        assertEquals(attempt.prompt.text, line.text("ref_raw"))
        assertEquals(JsonNull, line["ref_norm"])
        assertEquals(2.0, line["audio_sec"]!!.jsonPrimitive.double)
        val stages = line["stages"]!!.jsonObject
        assertEquals(setOf("raw", "live"), stages.keys)
        assertEquals(attempt.prompt.text + " ", stages.text("live"), "text is exported exactly as committed")

        val timing = line["timing"]!!.jsonObject
        assertEquals(95.0, timing["first_audio_ms"]!!.jsonPrimitive.double)
        assertEquals(812.5, timing["model_open_ms"]!!.jsonPrimitive.double)
        assertEquals(0.2, timing["model_real_time_factor"]!!.jsonPrimitive.double)
        assertEquals(JsonNull, timing["first_preview_ms"], "not observed is null, never 0")
        assertEquals(JsonNull, timing["native_heap_peak_mb"])
        // The scorer would report these as measured pipeline numbers; the utility cannot measure them.
        for (key in listOf("live_total_ms", "decode_ms", "features_ms", "post_ms")) assertFalse(key in timing, key)

        val meta = line["meta"]!!.jsonObject
        assertEquals("${attempt.prompt.id}#a1.1@K7QMD", meta.text("utterance"))
        assertEquals("K7QMD", meta.text("session"))
        assertEquals(1, meta["attempt"]!!.jsonPrimitive.int)
        assertEquals("live", meta.text("source"))
        assertEquals("c0", meta.text("condition"))
        assertEquals(
            listOf("quiet", "near", "normal", "none"),
            meta["condition_tags"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals("mid_range", meta.text("device_class"))
        assertEquals("ab".repeat(32), meta.text("audio_sha256"))
        assertEquals("0.1.0", meta.text("manifest_version"))
        assertEquals(setOf("manufacturer", "model", "sdk"), meta["device"]!!.jsonObject.keys)
        assertFalse("tags" in meta, "meta.tags belongs to the manifest join")

        val all = line.toString().lowercase()
        for (word in listOf("serial", "android_id", "imei", "account", "fingerprint", "name\"")) {
            assertFalse(word in all, word)
        }
    }

    @Test
    fun `only scored attempts are exported and live readings are kept apart from replays`() {
        val session = session()
        val live = VoiceBenchExport.hypotheses(session.attempts, AttemptSource.LIVE, true, session.code, device)
        assertTrue(live.endsWith("\n"))
        val lines = live.trimEnd('\n').split('\n').map(::parse)
        assertEquals(listOf(1, 2, 3), lines.map { it["meta"]!!.jsonObject["seq"]!!.jsonPrimitive.int })
        assertEquals(lines.size, lines.map { it["meta"]!!.jsonObject.text("utterance") }.toSet().size)
        // An attempt that heard nothing is a result and is exported with empty stages.
        assertEquals("", lines[1]["stages"]!!.jsonObject.text("live"))

        // Free text has no manifest entry, so it gets a file of its own that needs no join.
        val free = parse(
            VoiceBenchExport.hypotheses(session.attempts, AttemptSource.LIVE, false, session.code, device)
                .trimEnd('\n'),
        )
        assertEquals(9, free["meta"]!!.jsonObject["seq"]!!.jsonPrimitive.int)
        assertEquals("akshar-android-freetext", free.text("dataset"))
        assertEquals("नमस्ते, के छ?", free.text("ref_raw"))
        assertEquals(JsonNull, free["speaker"], "an empty speaker code is no speaker")
        assertEquals(JsonNull, free["meta"]!!.jsonObject["condition"])
        assertTrue(free["meta"]!!.jsonObject["condition_tags"]!!.jsonArray.isEmpty())
        assertFalse("manifest_version" in free["meta"]!!.jsonObject)
        assertEquals(JsonNull, free["timing"]!!.jsonObject["model_infer_ms"])

        val replays = VoiceBenchExport.hypotheses(session.attempts, AttemptSource.REPLAY, true, session.code, device)
        val replay = parse(replays.trimEnd('\n'))
        assertEquals(8, replay["meta"]!!.jsonObject["seq"]!!.jsonPrimitive.int)
        assertEquals(1, replay["meta"]!!.jsonObject["replay_of_seq"]!!.jsonPrimitive.int)
        assertEquals("replay", replay["meta"]!!.jsonObject.text("source"))
        assertTrue(replay["meta"]!!.jsonObject.text("utterance")!!.contains("#r1.8@"))
        assertEquals("", VoiceBenchExport.hypotheses(session.attempts, AttemptSource.REPLAY, false, "X", device))
        assertEquals("hyp-live.jsonl", VoiceBenchExport.hypothesisFileName(AttemptSource.LIVE, true))
        assertEquals("hyp-replay-freetext.jsonl", VoiceBenchExport.hypothesisFileName(AttemptSource.REPLAY, false))
    }

    // Run information -----------------------------------------------------------------------------

    @Test
    fun `run information describes the build and the phone and marks what was not measured`() {
        val session = session()
        val info = VoiceBenchExport.runInfo(session, device, app, "2026-01-02", listOf("b", "a"))
        assertEquals("akshar.voice.bench.run/1", info.text("schema"))
        assertEquals("K7QMD", info.text("session"))
        assertEquals("Acme Phone 3, Android 14 (SDK 34)", info.text("machine"))
        assertEquals("f".repeat(64), info.text("model_sha256"))
        assertEquals("0.1.0", info.text("manifest_version"))
        assertEquals("abc1234", info["app"]!!.jsonObject.text("git_commit"))
        assertEquals("debug", info["app"]!!.jsonObject.text("build_type"))
        assertEquals("1.0.0", info["normalization"]!!.jsonObject.text("version"))
        assertEquals(VoiceBenchNormalizer.fingerprint(), info["normalization"]!!.jsonObject.text("fingerprint"))
        assertEquals(listOf("b", "a"), info["reading_order"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("S07"), info["speakers"]!!.jsonArray.map { it.jsonPrimitive.content })

        val counts = info["counts"]!!.jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(
            mapOf(
                "attempts" to 9, "scored_live" to 4, "scored_replay" to 1, "void" to 1, "cancelled" to 1,
                "error" to 1, "collection_takes" to 1, "prompts" to 3,
            ),
            counts,
        )
        // Median of the live first-audio times (all 95 ms); the replay's 2 ms is not a microphone start.
        assertEquals(95.0, info["mic_startup_ms"]!!.jsonPrimitive.double)
        assertEquals(812.5, info["cold_load_ms"]!!.jsonPrimitive.double)
        // 4 instrumented attempts of 2 s with 400 ms of model time each.
        assertEquals(0.2, info["model_real_time_factor"]!!.jsonPrimitive.double)
        assertFalse("real_time_factor" in info, "the scorer would read it as the pipeline's")
        assertFalse("live_total_ms" in info)
        assertEquals("NOT_MEASURED", info["timing_summary"]!!.jsonObject.text("first_preview_ms"))
        assertEquals("NOT_MEASURED", info["timing_summary"]!!.jsonObject.text("native_heap_peak_mb"))
        assertEquals(4, info["timing_summary"]!!.jsonObject["stop_to_final_ms"]!!.jsonObject["n"]!!.jsonPrimitive.int)
        val missing = info["not_measured"]!!.jsonObject.keys
        assertTrue(missing.containsAll(listOf("live_total_ms", "decode_ms", "peak_rss_mb")))
        assertTrue(info["stage_definitions"]!!.jsonObject.text("raw")!!.contains("NOT the greedy CTC"))
        assertEquals(4, info["on_screen_summary"]!!.jsonObject["utterances"]!!.jsonPrimitive.int)
    }

    @Test
    fun `an empty session reports not measured instead of zeros`() {
        val unknown = app.copy(modelSha256 = null)
        val info = VoiceBenchExport.runInfo(VoiceBenchSession("EMPTY"), device, unknown, "2026-01-02")
        assertEquals("NOT_MEASURED", info.text("mic_startup_ms"))
        assertEquals("NOT_MEASURED", info.text("cold_load_ms"))
        assertEquals("NOT_MEASURED", info.text("model_real_time_factor"))
        assertEquals("NOT_MEASURED", info.text("on_screen_summary"))
        assertEquals(JsonNull, info["model_sha256"])
    }

    // CSV -----------------------------------------------------------------------------------------

    @Test
    fun `the csv has one row per attempt and writes not measured in words`() {
        val session = session()
        val rows = VoiceBenchExport.csv(session, device).trimEnd('\n').split('\n').map { it.split(',') }
        assertEquals(VoiceBenchExport.CSV_COLUMNS, rows[0])
        assertEquals(VoiceBenchExport.CSV_COLUMNS.size, VoiceBenchExport.CSV_COLUMNS.toSet().size)
        assertEquals(1 + session.attempts.size, rows.size)
        assertTrue(rows.all { it.size == VoiceBenchExport.CSV_COLUMNS.size }, "no cell needed quoting in this session")
        fun cell(row: Int, column: String) = rows[row][VoiceBenchExport.CSV_COLUMNS.indexOf(column)]

        assertEquals("K7QMD", cell(1, "session"))
        assertEquals("ok", cell(1, "status"))
        assertEquals("0.0", cell(1, "live_wer_normalized"))
        assertEquals("true", cell(1, "live_exact_normalized"))
        assertEquals("true", cell(1, "model_cold"))
        assertEquals("812.5", cell(1, "model_open_ms"))
        assertEquals("NOT_MEASURED", cell(1, "first_preview_ms"))
        assertEquals("NOT_MEASURED", cell(1, "native_heap_peak_mb"))
        assertEquals("audio/dev/S07/a.wav", cell(1, "audio_file"))
        assertEquals("Acme Phone 3", cell(1, "device_model"))
        assertEquals("1.0", cell(2, "live_wer_normalized"))
        assertEquals("void", cell(4, "status"))
        assertEquals("cancelled", cell(5, "status"))
        assertEquals("NOT_MEASURED", cell(5, "live_wer_normalized"))
        assertEquals("error", cell(6, "status"))
        assertEquals("true", cell(7, "collection"))
        assertEquals("NOT_MEASURED", cell(7, "live_wer_strict"))
        assertEquals("replay", cell(8, "source"))
        assertEquals("1", cell(8, "replay_of_seq"))
        assertEquals("NOT_MEASURED", cell(8, "stop_to_final_ms"))
        assertEquals("", cell(9, "condition"))
        assertEquals("NOT_MEASURED", cell(9, "model_infer_ms"))
        assertEquals("NOT_MEASURED", cell(9, "model_real_time_factor"))
    }

    @Test
    fun `csv cells are quoted when they have to be`() {
        assertEquals("NOT_MEASURED", VoiceBenchExport.csvCell(null))
        assertEquals("NOT_MEASURED", VoiceBenchExport.csvCell(Double.NaN))
        assertEquals("0.3333", VoiceBenchExport.csvCell(1.0 / 3.0))
        assertEquals("12", VoiceBenchExport.csvCell(12))
        assertEquals("plain", VoiceBenchExport.csvCell("plain"))
        assertEquals("\"a,b\"", VoiceBenchExport.csvCell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", VoiceBenchExport.csvCell("say \"hi\""))
        assertEquals("\"two\nlines\"", VoiceBenchExport.csvCell("two\nlines"))
    }

    // Recordings ----------------------------------------------------------------------------------

    private fun recording(
        take: Int,
        speaker: String? = "spk-0007",
        condition: BenchCondition? = BenchCondition.C3,
    ): JsonObject {
        val prompt = VoiceBenchTestFiles.prompts.first { it.split == "validation" }
        val name = VoiceBenchExport.audioFileName(prompt.id, speaker, condition, BenchDeviceClass.LOW_END, take)
        val path = VoiceBenchExport.audioRelativePath(prompt.split, speaker, name)
        return VoiceBenchExport.recordingLine(
            prompt, speaker, condition, BenchDeviceClass.LOW_END, device, BenchConsent("draft-0.1", true, false), take,
            KeptAudio(name, path, "%064x".format(take), 24_000), "2026-01-02", "K7QMD", "STOPPED",
        )
    }

    @Test
    fun `recording files are named and placed as the protocol says`() {
        assertEquals(
            "rw-dev-0001_spk-0007_c3_low_t2.wav",
            VoiceBenchExport.audioFileName("rw-dev-0001", "spk-0007", BenchCondition.C3, BenchDeviceClass.LOW_END, 2),
        )
        assertEquals(
            "free-0123456789_anon_cx_unk_t1.wav",
            VoiceBenchExport.audioFileName("free-0123456789", "", null, null, 1),
        )
        assertEquals("audio/dev/spk-0007/x.wav", VoiceBenchExport.audioRelativePath("dev", "spk-0007", "x.wav"))
        assertEquals("audio/dev/anon/x.wav", VoiceBenchExport.audioRelativePath("dev", null, "x.wav"))
    }

    @Test
    fun `a recording line has the fields of the protocol and leaves the fields of the checker open`() {
        val line = recording(1)
        assertEquals("akshar.voice.recording/1", line.text("schema"))
        assertEquals(JsonNull, line["recording_id"])
        assertEquals("spk-0007", line.text("speaker_id"))
        assertEquals("validation", line.text("split"))
        assertEquals("c3", line.text("condition"))
        assertEquals("quiet", line.text("environment"))
        assertEquals("arm_length", line.text("mic_distance"))
        assertEquals("normal", line.text("speaking_speed"))
        assertEquals("none", line.text("pauses"))
        assertEquals("low_end", line.text("device_class"))
        assertEquals("Acme Phone 3", line.text("device_model"))
        assertEquals("keyboard_utility", line.text("capture_path"))
        assertEquals(16_000, line["sample_rate_hz"]!!.jsonPrimitive.int)
        assertEquals(1, line["channels"]!!.jsonPrimitive.int)
        assertEquals(16, line["bits_per_sample"]!!.jsonPrimitive.int)
        assertEquals(1.5, line["audio_sec"]!!.jsonPrimitive.double)
        assertTrue(line.text("audio_file")!!.startsWith("audio/validation/spk-0007/"))
        assertEquals(64, line.text("audio_sha256")!!.length)
        assertEquals("2026-01-02", line.text("recorded_on"))
        assertEquals(
            mapOf(
                "version" to JsonPrimitive("draft-0.1"),
                "benchmark_use" to JsonPrimitive(true),
                "public_release" to JsonPrimitive(false),
            ),
            line["consent"]!!.jsonObject.toMap(),
        )
        assertEquals("unchecked", line.text("status"))
        assertEquals(JsonNull, line["read_as_prompted"])
        assertEquals(JsonNull, line["said"])
        assertTrue(line["flags"]!!.jsonArray.isEmpty() && line["checked_by"]!!.jsonArray.isEmpty())
        assertFalse("reference_text" in line["utility"]!!.jsonObject, "the manifest holds the text of its prompts")
        // No transcript of what the recogniser heard travels with a recording.
        assertFalse(line.toString().contains("stages"))
    }

    @Test
    fun `a free text recording carries its own reference and no consent claim`() {
        val prompt = VoiceBenchPrompts.freeText("आज पानी पर्छ")!!
        val line = VoiceBenchExport.recordingLine(
            prompt, null, null, null, device, null, 1,
            KeptAudio("f.wav", "audio/dev/anon/f.wav", "0".repeat(64), 16_000),
            "2026-01-02", "K7QMD", "SILENCE_TIMEOUT",
        )
        assertEquals(JsonNull, line["consent"])
        assertEquals(JsonNull, line["speaker_id"])
        assertEquals(JsonNull, line["manifest_version"])
        assertEquals("आज पानी पर्छ", line["utility"]!!.jsonObject.text("reference_text"))
        assertEquals("SILENCE_TIMEOUT", line["utility"]!!.jsonObject.text("end_reason"))
    }

    @Test
    fun `of several takes only the last stays open and the checksum file lists them all`() {
        val lines = listOf(recording(1), recording(2), recording(3), recording(1, condition = BenchCondition.C4))
        val final = VoiceBenchExport.finalRecordingLines(lines)
        assertEquals(listOf("superseded", "superseded", "unchecked", "unchecked"), final.map { it.text("status") })
        assertEquals(lines.map { it.text("audio_file") }, final.map { it.text("audio_file") })
        val sums = VoiceBenchExport.sha256Sums(final)
        val rows = sums.trimEnd('\n').split('\n')
        assertEquals(4, rows.size)
        assertTrue(rows.all { Regex("[0-9a-f]{64}  audio/validation/spk-0007/.+\\.wav").matches(it) })
        assertEquals(rows.map { it.substringAfter("  ") }.sorted(), rows.map { it.substringAfter("  ") })
    }

    @Test
    fun `a recording is exported only to a plain path below the audio folder`() {
        val line = recording(1)
        assertEquals(line.text("audio_file"), VoiceBenchExport.recordingPath(line))
        fun withPath(path: String) = JsonObject(line.toMutableMap().apply { put("audio_file", JsonPrimitive(path)) })
        for (bad in listOf("audio/../x.wav", "/audio/x.wav", "other/x.wav", "audio//x.wav", "audio", "audio\\x.wav")) {
            assertEquals(null, VoiceBenchExport.recordingPath(withPath(bad)), bad)
        }
        assertEquals(null, VoiceBenchExport.recordingPath(JsonObject(emptyMap())))
    }

    // Files for the Python tools ------------------------------------------------------------------

    /**
     * When AKSHAR_VOICEBENCH_SAMPLE_DIR is set, writes one export there so that
     * `voice_manifest_join.py` and `voice_score.py` can be run on files the utility's own writers
     * produced. Without it this test does nothing.
     */
    @Test
    fun `sample export for the Python scorer`() {
        val dir = System.getenv("AKSHAR_VOICEBENCH_SAMPLE_DIR")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        check(dir.isDirectory || dir.mkdirs())
        val session = VoiceBenchSession("SAMPL")
        val dev = VoiceBenchTestFiles.prompts.filter { it.split == "dev" }
        for ((index, prompt) in dev.take(12).withIndex()) {
            val words = prompt.text.split(' ')
            val kept = words.filterIndexed { k, _ -> !(index % 3 == 1 && k == 1) }
            val raw = kept.joinToString(" ").trimEnd('।', '?', '!')
            val live = if (index % 4 == 2) raw else prompt.text
            repeat(if (index < 2) 2 else 1) {
                VoiceBenchFixtures.attempt(session, prompt = prompt, raw = raw, live = "$live ")
            }
        }
        VoiceBenchFixtures.attempt(
            session, prompt = dev[0], raw = dev[0].text, live = dev[0].text + " ", source = AttemptSource.REPLAY,
            replayOf = 1,
        )
        val free = VoiceBenchPrompts.freeText("आज पानी पर्छ होला")!!
        VoiceBenchFixtures.attempt(
            session, prompt = free, raw = "आज पानी पर्छ", live = "आज पानी पर्छ। ", condition = null,
        )
        for (source in AttemptSource.entries) {
            for (fromManifest in listOf(true, false)) {
                val text = VoiceBenchExport.hypotheses(session.attempts, source, fromManifest, session.code, device)
                if (text.isNotEmpty()) {
                    File(dir, VoiceBenchExport.hypothesisFileName(source, fromManifest)).writeText(text, Charsets.UTF_8)
                }
            }
        }
        File(dir, "run-info.json").writeText(
            VoiceBenchExport.runInfo(session, device, app, "2026-01-02").toString(), Charsets.UTF_8,
        )
        File(dir, "attempts.csv").writeText(VoiceBenchExport.csv(session, device), Charsets.UTF_8)
    }
}

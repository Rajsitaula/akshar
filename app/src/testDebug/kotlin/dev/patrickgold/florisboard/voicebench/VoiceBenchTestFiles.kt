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

import java.io.File

/** Finds repository files from a unit test, whatever directory the test runner starts in. */
internal object VoiceBenchTestFiles {
    val repoRoot: File by lazy {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "benchmarks/voice/tools/voice_normalize.py").isFile) dir = dir.parentFile
        checkNotNull(dir) { "the repository root was not found above ${File("").absolutePath}" }
    }

    fun repoFile(path: String): File = File(repoRoot, path).also { check(it.isFile) { "missing $path" } }

    /** The prompt list as bundled in debug builds. */
    val bundledManifest: File get() = repoFile("app/src/debug/res/raw/voicebench_prompts.jsonl")

    val prompts: List<BenchPrompt> by lazy { VoiceBenchPrompts.parseManifest(bundledManifest.readText(Charsets.UTF_8)) }
}

/** Builders for attempts, so that tests state only what they are about. */
internal object VoiceBenchFixtures {
    val device = BenchDevice("Acme", "Phone 3", 34, "14")
    val app = BenchApp("0.0.0-test", "full", "abc1234", "shrota-test", "f".repeat(64))

    val prompt = BenchPrompt(
        id = "rw-test-0001",
        dataset = VoiceBenchPrompts.MANIFEST_DATASET,
        split = "test",
        category = "everyday",
        text = "म भोलि घर जान्छु।",
        spoken = null,
        tags = emptyList(),
        fromManifest = true,
    )

    fun timing(
        stopToFinalMs: Double? = 180.0,
        firstAudioMs: Double? = 95.0,
        inferMs: Double? = 400.0,
        audioSec: Double = 2.0,
        modelCold: Boolean = false,
    ) = AttemptTiming(
        sourceOpenMs = 40.0,
        firstAudioMs = firstAudioMs,
        firstPreviewMs = null,
        firstSegmentMs = 1500.0,
        stopToFinalMs = stopToFinalMs,
        finalizeMs = 120.0,
        totalMs = 2600.0,
        audioSec = audioSec,
        modelCold = modelCold,
        modelOpenMs = if (modelCold) 812.5 else null,
        inferMs = inferMs,
        inferCalls = if (inferMs == null) 0 else 3,
        textStageMs = 1.25,
        javaHeapPeakMb = 31.5,
        nativeHeapPeakMb = null,
    )

    fun attempt(
        session: VoiceBenchSession,
        raw: String? = "म भोली घर जान्छु",
        live: String? = "म भोलि घर जान्छु। ",
        prompt: BenchPrompt = this.prompt,
        source: AttemptSource = AttemptSource.LIVE,
        replayOf: Int? = null,
        condition: BenchCondition? = BenchCondition.C0,
        status: AttemptStatus = AttemptStatus.OK,
        collection: Boolean = false,
        speaker: String? = "S07",
        timing: AttemptTiming = timing(),
        audio: KeptAudio? = null,
        take: Int = 0,
    ): BenchAttempt {
        val number = if (replayOf != null) {
            session.find(replayOf)!!.attempt
        } else {
            session.nextAttemptNumber(prompt.id, condition)
        }
        val attempt = BenchAttempt(
            seq = session.nextSeq(),
            attempt = number,
            prompt = prompt,
            source = source,
            replayOf = replayOf,
            condition = condition,
            deviceClass = BenchDeviceClass.MID_RANGE,
            speaker = speaker,
            collection = collection,
            status = status,
            endReason = when (status) {
                AttemptStatus.CANCELLED -> "CANCELLED"
                AttemptStatus.ERROR -> "ERROR"
                else -> "STOPPED"
            },
            errorMessage = if (status == AttemptStatus.ERROR) "the microphone could not be opened" else null,
            rawText = raw,
            liveText = live,
            segments = raw?.let { listOf(BenchSegment(it, 0, false)) } ?: emptyList(),
            timing = timing,
            audio = audio,
            take = take,
        )
        session.add(attempt)
        return attempt
    }
}

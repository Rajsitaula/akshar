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

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.ime.voice.VoiceDictationWriter
import dev.patrickgold.florisboard.ime.voice.VoiceState
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDictationListener
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaEndReason
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaModelPack
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPlatform
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVoiceController
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextProcessing
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * The Android side of the bench: it owns the PRODUCTION voice controller and the production
 * dictation writer and feeds what they report into the plain-Kotlin bench classes.
 *
 * The controller is the keyboard's `ShrotaVoiceController`, given the keyboard's runtime
 * (`ShrotaPlatform`) seen through a [VoiceBenchRuntime], which only counts, times and, when the
 * tester asked for it, copies the audio. The committed text is produced by the keyboard's
 * `VoiceDictationWriter` with `VoiceTextProcessing.newComposer`, writing into an empty "field".
 *
 * Everything here is in memory. The only thing ever written to the phone's storage is a take the
 * tester chose to keep (see [VoiceBenchAudioStore]), and the only way out of the phone is the
 * system file picker (see [VoiceBenchSafWriter]). Nothing is logged.
 *
 * All members are used on the main thread. Create it only where on-device voice typing exists.
 */
internal class VoiceBenchHost(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "voice-bench-io") }
    private val clock: () -> Long = SystemClock::elapsedRealtimeNanos
    private val tap = VoiceBenchTap(clock)
    private val controller = ShrotaVoiceController(appContext, VoiceBenchRuntime(ShrotaPlatform, tap))
    private val store = VoiceBenchAudioStore(File(appContext.noBackupFilesDir, STORE_FOLDER))

    val engineState: StateFlow<VoiceState> get() = controller.state
    val level: StateFlow<Float> get() = controller.level

    val device = BenchDevice(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        sdk = Build.VERSION.SDK_INT,
        release = Build.VERSION.RELEASE.orEmpty(),
    )
    val app = BenchApp(
        versionName = BuildConfig.VERSION_NAME,
        edition = BuildConfig.FLAVOR,
        gitCommit = BuildConfig.BUILD_COMMIT_HASH,
        modelId = ShrotaModelPack.PACK_ID,
        modelSha256 = ShrotaModelPack.entry(ShrotaModelPack.Role.MODEL).sha256,
    )

    // Prompts and the session ---------------------------------------------------------------------

    var prompts by mutableStateOf<List<BenchPrompt>>(emptyList())
        private set
    var session by mutableStateOf(VoiceBenchSession(VoiceBenchSession.newCode()))
        private set

    /** The attempts of [session]; replaced on every change so that the screen redraws. */
    var attempts by mutableStateOf<List<BenchAttempt>>(emptyList())
        private set
    var selectedSeq by mutableStateOf<Int?>(null)

    // Which sentence ------------------------------------------------------------------------------

    var freeTextMode by mutableStateOf(false)
    var freeText by mutableStateOf("")
    var split by mutableStateOf<String?>("dev")
        private set
    var category by mutableStateOf<String?>(null)
        private set

    /** The prompts the Previous and Next buttons step through. */
    var list by mutableStateOf<List<BenchPrompt>>(emptyList())
        private set
    var index by mutableStateOf(0)
        private set

    // Who and where -------------------------------------------------------------------------------

    var speaker by mutableStateOf("")
        private set
    var condition by mutableStateOf<BenchCondition?>(BenchCondition.C0)
    var deviceClass by mutableStateOf<BenchDeviceClass?>(null)

    /** Off unless the tester switches it on. While it is off no sample is copied anywhere. */
    var keepAudio by mutableStateOf(false)
        private set
    var storedTakes by mutableStateOf(0)
        private set
    var storedBytes by mutableStateOf(0L)
        private set

    // Collection mode -----------------------------------------------------------------------------

    var collection by mutableStateOf(false)
        private set
    var collectionSplit by mutableStateOf("dev")

    /** 0 for the core prompts alone, otherwise the number of the sheet read together with them. */
    var collectionBlock by mutableStateOf(1)
    var consentBenchmark by mutableStateOf(false)
    var consentPublic by mutableStateOf(false)
    private var readingOrder: List<String> = emptyList()

    // The running attempt -------------------------------------------------------------------------

    private class Pending(
        val prompt: BenchPrompt,
        val source: AttemptSource,
        val replayOf: BenchAttempt?,
        val condition: BenchCondition?,
        val deviceClass: BenchDeviceClass?,
        val speaker: String,
        val collection: Boolean,
        val consent: BenchConsent?,
    )

    private var tracker: VoiceBenchAttemptTracker? = null
    var phase by mutableStateOf<AttemptPhase?>(null)
        private set
    var preview by mutableStateOf("")
        private set
    var elapsedMs by mutableStateOf(0.0)
        private set

    /** Non-null while a file is being read or written; recording waits for it. */
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    val isRunning: Boolean get() = phase?.isRunning == true

    val currentPrompt: BenchPrompt?
        get() = if (freeTextMode && !collection) VoiceBenchPrompts.freeText(freeText) else list.getOrNull(index)

    init {
        worker.execute {
            val loaded = runCatching {
                appContext.resources.openRawResource(R.raw.voicebench_prompts).use { input ->
                    VoiceBenchPrompts.parseManifest(input.readBytes().toString(Charsets.UTF_8))
                }
            }
            val stored = runCatching { store.list() }.getOrDefault(emptyList())
            main.post {
                prompts = loaded.getOrDefault(emptyList())
                if (loaded.isFailure) message = "The bundled prompt list could not be read. Free text still works."
                refilter()
                showStore(stored)
            }
        }
    }

    // Choosing the sentence -----------------------------------------------------------------------

    fun chooseSplit(value: String?) {
        split = value
        refilter()
    }

    fun chooseCategory(value: String?) {
        category = value
        refilter()
    }

    private fun refilter() {
        list = VoiceBenchPrompts.filter(prompts, split, category)
        index = 0
    }

    fun step(by: Int) {
        if (list.isEmpty() || isRunning) return
        index = (index + by).coerceIn(0, list.size - 1)
    }

    fun random() {
        if (list.size < 2 || isRunning) return
        var next = index
        while (next == index) next = (Math.random() * list.size).toInt().coerceIn(0, list.size - 1)
        index = next
    }

    fun changeSpeaker(value: String) {
        speaker = VoiceBenchPrompts.cleanSpeakerCode(value)
    }

    fun changeKeepAudio(value: Boolean) {
        // Collection is only possible with audio kept; the switch cannot be turned off under it.
        keepAudio = value || collection
    }

    // Collection mode -----------------------------------------------------------------------------

    fun changeCollection(value: Boolean) {
        if (isRunning || value == collection) return
        collection = value
        selectedSeq = null
        if (value) {
            keepAudio = true
            list = emptyList()
            index = 0
        } else {
            keepAudio = false
            readingOrder = emptyList()
            refilter()
        }
    }

    /** Builds the reading list of protocol section 3 for the chosen speaker, split and block. */
    fun loadCollectionList() {
        if (!collection || isRunning) return
        if (!VoiceBenchPrompts.isSpeakerId(speaker)) {
            message = "Enter the speaker id from the id slip first, for example spk-0007."
            return
        }
        val core = VoiceBenchPrompts.corePrompts(prompts, collectionSplit)
        val block = collectionBlock.coerceIn(0, VoiceBenchPrompts.sheetCount(collectionSplit))
        val sheet = if (block == 0) emptyList() else VoiceBenchPrompts.sheet(prompts, collectionSplit, block)
        val seed = "$speaker/$collectionSplit/$block"
        list = VoiceBenchPrompts.readingOrder(core + sheet, seed)
        readingOrder = list.map { it.id }
        index = 0
    }

    // Recording -----------------------------------------------------------------------------------

    /** The reason a live attempt cannot start now, or null. Shown instead of opening the microphone. */
    fun cannotRecordReason(): String? {
        if (isRunning) return "An attempt is already running."
        if (busy != null) return "Wait until the file work has finished."
        if (currentPrompt == null) {
            return if (collection) "Load a reading list first." else "Choose or type a sentence first."
        }
        if (!collection) return null
        return when {
            !VoiceBenchPrompts.isSpeakerId(speaker) -> "Collection needs the speaker id, for example spk-0007."
            condition == null -> "Collection needs a condition (c0 to c6)."
            deviceClass == null -> "Collection needs the device class of this phone."
            !consentBenchmark -> "Record only after the speaker has agreed to benchmark use on the consent sheet."
            else -> null
        }
    }

    /** Starts a live attempt. Call only after an explicit tap and with the permission granted. */
    fun startLive() {
        val reason = cannotRecordReason()
        if (reason != null) {
            message = reason
            return
        }
        val prompt = currentPrompt ?: return
        val consent = if (collection) BenchConsent(CONSENT_VERSION, consentBenchmark, consentPublic) else null
        val pending = Pending(prompt, AttemptSource.LIVE, null, condition, deviceClass, speaker, collection, consent)
        begin(pending, VoiceBenchProbe(clock, replay = null, keepAudio = keepAudio))
    }

    /** Runs the pipeline again on the kept audio of attempt [seq]. No microphone is opened. */
    fun replayKept(seq: Int) {
        val original = session.find(seq) ?: return
        val audio = original.audio ?: return
        if (isRunning || busy != null || original.collection) return
        busy = "Reading the recording"
        worker.execute {
            val samples = runCatching { VoiceBenchWav.decode(store.readWav(audio.fileName)) }
            main.post {
                busy = null
                val pcm = samples.getOrNull()
                if (pcm == null) {
                    message = "The kept recording could not be read. It may have been deleted."
                } else {
                    val pending = Pending(
                        original.prompt, AttemptSource.REPLAY, original, original.condition, original.deviceClass,
                        original.speaker.orEmpty(), false, null,
                    )
                    begin(pending, VoiceBenchProbe(clock, replay = pcm, keepAudio = false))
                }
            }
        }
    }

    /** Runs the pipeline on a WAV file the tester picked, scored against the sentence on screen. */
    fun replayFile(read: () -> ByteArray) {
        val prompt = currentPrompt
        if (prompt == null || collection) {
            message = "Choose or type the sentence the file should be compared with first."
            return
        }
        if (isRunning || busy != null) return
        busy = "Reading the file"
        worker.execute {
            val samples = runCatching { VoiceBenchWav.decode(read()) }
            main.post {
                busy = null
                val pcm = samples.getOrNull()
                if (pcm == null) {
                    message = "That file cannot be used: " +
                        (samples.exceptionOrNull()?.message ?: "it could not be read") + "."
                } else {
                    val pending =
                        Pending(prompt, AttemptSource.REPLAY, null, condition, deviceClass, speaker, false, null)
                    begin(pending, VoiceBenchProbe(clock, replay = pcm, keepAudio = false))
                }
            }
        }
    }

    private fun begin(pending: Pending, probe: VoiceBenchProbe) {
        if (isRunning) return
        val attempt = VoiceBenchAttemptTracker(clock, probe)
        tracker = attempt
        tap.current = probe
        preview = ""
        elapsedMs = 0.0
        message = null
        phase = attempt.phase
        // The keyboard's own writer, writing into an empty field instead of an editor.
        val field = StringBuilder()
        val writer = VoiceDictationWriter(
            textBeforeCursor = { field.toString() },
            newComposer = VoiceTextProcessing::newComposer,
            commit = { text ->
                field.append(text)
                attempt.onCommitted(text)
                true
            },
        )
        controller.startDictation(object : ShrotaDictationListener {
            override fun onSegment(segment: ShrotaSegment) {
                attempt.onSegment(BenchSegment(segment.text, segment.silenceBeforeMs, segment.forcedSplit))
                val started = clock()
                writer.onSegment(segment)
                attempt.addTextStageNanos(clock() - started)
                show(attempt)
            }

            override fun onEnd(reason: ShrotaEndReason) {
                val started = clock()
                writer.onEnd(reason)
                attempt.addTextStageNanos(clock() - started)
                // The controller sets its error state right before it reports the end.
                attempt.onEnd(reason.name, (controller.state.value as? VoiceState.Error)?.message)
                finish(pending, attempt)
            }
        })
    }

    /** Called for every state the production controller publishes. */
    fun onEngineState(state: VoiceState) {
        val attempt = tracker ?: return
        when (state) {
            is VoiceState.Partial -> attempt.onEngineState(EngineSignal.PARTIAL, state.text)
            is VoiceState.Error -> attempt.onEngineState(EngineSignal.ERROR)
            VoiceState.Preparing -> attempt.onEngineState(EngineSignal.PREPARING)
            VoiceState.Listening -> attempt.onEngineState(EngineSignal.LISTENING)
            VoiceState.Finishing -> attempt.onEngineState(EngineSignal.FINISHING)
            else -> attempt.onEngineState(EngineSignal.IDLE)
        }
        show(attempt)
    }

    /** Called about ten times a second while an attempt runs: the clock and a memory reading. */
    fun tick() {
        val attempt = tracker ?: return
        elapsedMs = attempt.elapsedMs
        val runtime = Runtime.getRuntime()
        attempt.onMemorySample(runtime.totalMemory() - runtime.freeMemory(), Debug.getNativeHeapAllocatedSize())
    }

    private fun show(attempt: VoiceBenchAttemptTracker) {
        if (tracker !== attempt) return
        phase = attempt.phase
        // In collection mode nothing the recogniser produced is ever put on the screen.
        preview = if (collection) "" else attempt.preview
    }

    fun stop() {
        val attempt = tracker ?: return
        attempt.onStopRequested()
        controller.stopListening()
    }

    /** Ends the attempt and discards its audio and text. Also releases the microphone. */
    fun cancel() {
        if (tracker != null) controller.cancel()
    }

    private fun finish(pending: Pending, attempt: VoiceBenchAttemptTracker) {
        tap.current = null
        tracker = null
        phase = attempt.phase
        preview = ""
        elapsedMs = attempt.elapsedMs
        val status = when (attempt.phase) {
            AttemptPhase.CANCELLED -> AttemptStatus.CANCELLED
            AttemptPhase.FAILED -> AttemptStatus.ERROR
            else -> AttemptStatus.OK
        }
        if (status == AttemptStatus.ERROR) {
            message = attempt.errorMessage ?: "The dictation failed."
        }
        val buffer = attempt.probe.audio
        val samples = if (status == AttemptStatus.OK && buffer != null && buffer.size > 0) {
            buffer.toShortArray()
        } else {
            null
        }
        if (samples == null) {
            if (pending.collection && status == AttemptStatus.OK) {
                message = "No audio was captured, so no take was saved."
            }
            add(pending, attempt, status, null, 0)
            return
        }
        // Encoding, hashing and writing a long take are kept off the main thread.
        busy = "Saving the recording"
        val recordedOn = LocalDate.now().toString()
        val code = session.code
        val truncated = buffer?.truncated == true
        worker.execute {
            val saved = runCatching { saveTake(pending, samples, recordedOn, code, attempt.endReason.orEmpty()) }
            val stored = runCatching { store.list() }.getOrDefault(emptyList())
            main.post {
                busy = null
                val kept = saved.getOrNull()
                when {
                    kept == null -> message = "The recording could not be saved; this attempt has no kept audio."
                    truncated -> message = "The recording was longer than the utility keeps; its end is missing."
                }
                add(pending, attempt, status, kept?.first, kept?.second ?: 0)
                showStore(stored)
            }
        }
    }

    /** Worker thread. Writes the take exactly as the pipeline read it: no trimming, gain or filter. */
    private fun saveTake(
        pending: Pending,
        samples: ShortArray,
        recordedOn: String,
        sessionCode: String,
        endReason: String,
    ): Pair<KeptAudio, Int> {
        val prompt = pending.prompt
        val wav = VoiceBenchWav.encode(samples)
        val take = store.nextTake(prompt.id, pending.speaker, pending.condition?.id)
        val name =
            VoiceBenchExport.audioFileName(prompt.id, pending.speaker, pending.condition, pending.deviceClass, take)
        val kept = KeptAudio(
            fileName = name,
            relativePath = VoiceBenchExport.audioRelativePath(prompt.split, pending.speaker, name),
            sha256 = VoiceBenchWav.sha256Hex(wav),
            samples = samples.size,
        )
        val line = VoiceBenchExport.recordingLine(
            prompt, pending.speaker, pending.condition, pending.deviceClass, device, pending.consent, take, kept,
            recordedOn, sessionCode, endReason,
        )
        store.save(name, wav, line)
        return kept to take
    }

    private fun add(
        pending: Pending,
        attempt: VoiceBenchAttemptTracker,
        status: AttemptStatus,
        audio: KeptAudio?,
        take: Int,
    ) {
        val current = session
        val prompt = pending.prompt
        val replayOf = pending.replayOf
        val number = when {
            replayOf != null -> replayOf.attempt
            pending.source == AttemptSource.LIVE -> current.nextAttemptNumber(prompt.id, pending.condition)
            else -> current.attempts.count {
                it.source == AttemptSource.REPLAY && it.replayOf == null && it.prompt.id == prompt.id
            } + 1
        }
        // Collection mode discards what the recogniser produced: it is neither shown nor exported.
        val keepText = !pending.collection
        val result = BenchAttempt(
            seq = current.nextSeq(),
            attempt = number,
            prompt = prompt,
            source = pending.source,
            replayOf = replayOf?.seq,
            condition = pending.condition,
            deviceClass = pending.deviceClass,
            speaker = pending.speaker,
            collection = pending.collection,
            status = status,
            endReason = attempt.endReason.orEmpty(),
            errorMessage = attempt.errorMessage,
            rawText = if (keepText) attempt.rawText else null,
            liveText = if (keepText) attempt.liveText else null,
            segments = if (keepText) attempt.segments.toList() else emptyList(),
            timing = attempt.timing(),
            audio = audio ?: replayOf?.audio,
            take = take,
        )
        current.add(result)
        attempts = current.attempts.toList()
        selectedSeq = result.seq
    }

    fun setVoid(seq: Int, void: Boolean) {
        session.setVoid(seq, void)
        attempts = session.attempts.toList()
    }

    /** Frees the loaded model, so that the next attempt has to load it: a cold start. */
    fun unloadModel() {
        if (isRunning) return
        controller.trimMemory()
        message = "The model was unloaded. The next attempt is a cold start."
    }

    /** Forgets every attempt of this visit and starts a new session code. Kept takes stay stored. */
    fun forgetSession() {
        if (isRunning) return
        session = VoiceBenchSession(VoiceBenchSession.newCode())
        attempts = emptyList()
        selectedSeq = null
        phase = null
        message = "The results of this session were forgotten."
    }

    // Kept takes ----------------------------------------------------------------------------------

    private fun showStore(stored: List<StoredRecording>) {
        storedTakes = stored.size
        storedBytes = stored.sumOf { it.bytes }
    }

    fun deleteStoredTakes() {
        if (isRunning || busy != null) return
        busy = "Deleting the kept recordings"
        worker.execute {
            val deleted = runCatching { store.deleteAll() }.getOrDefault(0)
            val stored = runCatching { store.list() }.getOrDefault(emptyList())
            main.post {
                busy = null
                showStore(stored)
                message = "$deleted kept recording(s) deleted from this phone."
            }
        }
    }

    // Export --------------------------------------------------------------------------------------

    val hasResults: Boolean get() = attempts.isNotEmpty()

    /** Writes the result files of this session into a new folder below the picked one. No audio. */
    fun exportResults(saf: () -> VoiceBenchSafWriter) {
        if (isRunning || busy != null) return
        val current = session
        val snapshot = current.attempts.toList()
        val order = readingOrder
        val today = LocalDate.now().toString()
        val folderName = "akshar-voice-bench-results-${current.code}-${stamp()}"
        busy = "Exporting the results"
        worker.execute {
            val outcome = runCatching {
                val writer = saf()
                val folder = writer.createFolder(folderName)
                for (source in AttemptSource.entries) {
                    for (fromManifest in listOf(true, false)) {
                        val text = VoiceBenchExport.hypotheses(snapshot, source, fromManifest, current.code, device)
                        val name = VoiceBenchExport.hypothesisFileName(source, fromManifest)
                        if (text.isNotEmpty()) writer.write(folder, name, text.toByteArray(Charsets.UTF_8))
                    }
                }
                val info = VoiceBenchExport.runInfo(current, device, app, today, order).toString() + "\n"
                writer.write(folder, FILE_RUN_INFO, info.toByteArray(Charsets.UTF_8))
                writer.write(folder, FILE_CSV, VoiceBenchExport.csv(current, device).toByteArray(Charsets.UTF_8))
            }
            main.post {
                busy = null
                message = if (outcome.isSuccess) {
                    "Results exported to the folder $folderName."
                } else {
                    "The export failed. Nothing else was changed; pick another folder and try again."
                }
            }
        }
    }

    /**
     * Copies every kept take into a new folder below the picked one, with the recording lines and
     * a checksum file. Call only after the tester confirmed this export.
     */
    fun exportRecordings(saf: () -> VoiceBenchSafWriter) {
        if (isRunning || busy != null) return
        val folderName = "akshar-voice-bench-recordings-${stamp()}"
        busy = "Exporting the recordings"
        worker.execute {
            val outcome = runCatching {
                val stored = store.list()
                check(stored.isNotEmpty()) { "nothing to export" }
                val writer = saf()
                val folder = writer.createFolder(folderName)
                val lines = VoiceBenchExport.finalRecordingLines(stored.map { it.line })
                for (take in stored) {
                    val path = VoiceBenchExport.recordingPath(take.line) ?: "audio/${take.fileName}"
                    writer.write(folder, path, store.readWav(take.fileName))
                }
                val text = lines.joinToString("") { it.toString() + "\n" }
                writer.write(folder, FILE_RECORDINGS, text.toByteArray(Charsets.UTF_8))
                writer.write(folder, FILE_SUMS, VoiceBenchExport.sha256Sums(lines).toByteArray(Charsets.UTF_8))
                stored.size
            }
            main.post {
                busy = null
                val count = outcome.getOrNull()
                message = if (count != null) {
                    "$count recording(s) exported to the folder $folderName. They are still kept on this phone " +
                        "until you delete them here."
                } else {
                    "The export failed. The kept recordings are unchanged; pick another folder and try again."
                }
            }
        }
    }

    private fun stamp(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))

    // Lifecycle -----------------------------------------------------------------------------------

    /** The screen is no longer in front: stop capturing at once. The attempt is discarded. */
    fun onPause() {
        cancel()
    }

    /**
     * The screen was closed. The results exist only in this object, so they are gone with it. The
     * model is released as well, so that the keyboard loads its own, uninstrumented one next time.
     */
    fun close() {
        controller.destroy()
        tap.current = null
        tracker = null
        controller.trimMemory()
        worker.shutdown()
    }

    companion object {
        /** Version of the consent text in `benchmarks/voice/recording/CONSENT.md`. */
        const val CONSENT_VERSION = "draft-0.1"
        const val STORE_FOLDER = "voice-bench"
        const val FILE_RUN_INFO = "run-info.json"
        const val FILE_CSV = "attempts.csv"
        const val FILE_RECORDINGS = "recordings.jsonl"
        const val FILE_SUMS = "SHA256SUMS"
    }
}

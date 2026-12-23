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


package dev.patrickgold.florisboard.ime.voice.shrota

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.patrickgold.florisboard.ime.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Runs on-device Nepali dictation sessions with the Shrota model.
 *
 * Lifecycle guarantees:
 * - Nothing is loaded and the microphone is closed until [startListening] is called. The model
 *   is read from the APK's own assets; nothing is downloaded.
 * - Every session has an id. Text reaches the editor only on the main thread and only while its
 *   session is still the active one, so stale or cancelled results can never be committed.
 * - [cancel] discards buffered audio without decoding it. [destroy] also unloads the model.
 * - Audio lives only in memory for the segment being spoken. It is never written to disk, logged,
 *   or sent anywhere. Recognized text is never logged.
 */
class ShrotaVoiceController(
    context: Context,
    private val runtime: ShrotaRuntime,
) {
    companion object {
        const val MESSAGE_MODEL_MISSING =
            "आवाज मोडल खोल्न सकिएन। " +
                "The voice model could not be loaded. Free up some memory and try again."
        const val MESSAGE_UNSUPPORTED =
            "Offline voice typing is not available on this device."
        const val MESSAGE_MIC_FAILED =
            "माइक खोल्न सकिएन। " +
                "The microphone could not be opened. Another app may be using it."
        const val MESSAGE_FAILED =
            "आवाज चिन्न सकिएन। " +
                "Voice recognition failed. Please try again."

        private const val CHUNK_SAMPLES = ShrotaFeatures.SAMPLE_RATE / 10
        private const val QUEUE_CHUNKS = 50
        private const val MODEL_THREADS = 2

        /** The microphone is released after this much continuous silence. */
        private const val AUTO_STOP_SILENCE_SAMPLES = 8L * ShrotaFeatures.SAMPLE_RATE

        /** Hard cap on one dictation session. */
        private const val MAX_SESSION_SAMPLES = 300L * ShrotaFeatures.SAMPLE_RATE
    }

    /**
     * Serializes every use of the native model. A cancelled session may still be inside a decode
     * when the next session starts or when the model is unloaded, so decode and close must never
     * overlap. After [close], late decodes fail instead of touching freed native memory.
     */
    private class GuardedModel(private val delegate: ShrotaAcousticModel) : ShrotaAcousticModel {
        private var closed = false

        @Synchronized
        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            check(!closed) { "Model is unloaded" }
            return delegate.logProbs(features, frames)
        }

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            delegate.close()
        }
    }

    private class Engine(
        val model: GuardedModel,
        val cmvnJson: String,
        val tokenizer: ShrotaTokenizer,
        val rules: ShrotaBoundaryRules,
    )

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val engineLock = Any()
    private var engine: Engine? = null

    // Main-thread state.
    private var nextSessionId = 1
    private var activeSession: Session? = null

    /** Threads of sessions that may still be running, including cancelled ones. */
    private val sessionThreads = ArrayList<Thread>()

    /** Starts a new session. [onFinalResult] runs on the main thread once per finished segment. */
    fun startListening(onFinalResult: (String) -> Unit) {
        runOnMain {
            activeSession?.cancel()
            if (!runtime.isSupported) {
                _state.value = VoiceState.Error(MESSAGE_UNSUPPORTED)
                return@runOnMain
            }
            val session = Session(nextSessionId++, onFinalResult)
            activeSession = session
            _state.value = VoiceState.Preparing
            sessionThreads.removeAll { !it.isAlive }
            sessionThreads.add(session.thread)
            session.thread.start()
        }
    }

    /** Stops recording and commits what was said so far. */
    fun stopListening() {
        runOnMain { activeSession?.requestStop() }
    }

    /** Stops recording and throws away everything that was not committed yet. */
    fun cancel() {
        runOnMain {
            activeSession?.cancel()
            activeSession = null
            _state.value = VoiceState.Idle
        }
    }

    /** Cancels any session and unloads the model so no memory is held while the panel is closed. */
    fun destroy() {
        runOnMain {
            activeSession?.cancel()
            activeSession = null
            _state.value = VoiceState.Idle
            // Wait for every session thread, including ones cancelled earlier that may still be
            // loading or decoding, so the model is closed exactly once and never leaked.
            val pending = ArrayList(sessionThreads)
            sessionThreads.clear()
            Thread({
                for (thread in pending) runCatching { thread.join() }
                synchronized(engineLock) {
                    runCatching { engine?.model?.close() }
                    engine = null
                }
            }, "shrota-voice-release").start()
        }
    }

    fun clearError() {
        runOnMain {
            if (_state.value is VoiceState.Error) _state.value = VoiceState.Idle
        }
    }

    private fun obtainEngine(): Engine {
        synchronized(engineLock) {
            val cached = engine
            if (cached != null) return cached
            // The model files ship inside the signed APK, so they need no separate verification.
            val tokenizer = ShrotaTokenizer.fromJson(readAsset(ShrotaModelPack.entry(ShrotaModelPack.Role.TOKENIZER)))
            val cmvnJson = readAsset(ShrotaModelPack.entry(ShrotaModelPack.Role.CMVN))
            // Parse once now so a malformed file fails here instead of in the middle of a session.
            ShrotaModelPack.featuresFromCmvnJson(cmvnJson)
            val rules = runCatching {
                appContext.assets.open(ShrotaVoice.BOUNDARY_RULES_ASSET).use { input ->
                    ShrotaBoundaryRules.fromJson(input.readBytes().toString(Charsets.UTF_8))
                }
            }.getOrDefault(ShrotaBoundaryRules.NONE)
            val model = GuardedModel(runtime.openModel(appContext, MODEL_THREADS))
            val created = Engine(model, cmvnJson, tokenizer, rules)
            engine = created
            return created
        }
    }

    private fun readAsset(entry: ShrotaModelPack.Entry): String =
        appContext.assets.open(entry.assetPath).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private inner class Session(val id: Int, val onFinalResult: (String) -> Unit) {
        @Volatile private var stopRequested = false

        @Volatile private var cancelled = false

        @Volatile private var microphone: ShrotaAudioSource? = null

        @Volatile private var readerThread: Thread? = null

        val thread = Thread({ run() }, "shrota-voice-$id")

        fun requestStop() {
            stopRequested = true
            microphone?.stop()
        }

        fun cancel() {
            cancelled = true
            stopRequested = true
            microphone?.stop()
        }

        /** Runs [block] on the main thread only while this session is still the active one. */
        private fun postIfActive(block: () -> Unit) {
            mainHandler.post {
                if (activeSession === this && !cancelled) block()
            }
        }

        private fun fail(message: String) {
            postIfActive {
                activeSession = null
                _state.value = VoiceState.Error(message)
            }
        }

        private fun deliver(result: ShrotaResult) {
            when (result) {
                ShrotaResult.None -> Unit
                is ShrotaResult.Partial -> postIfActive {
                    if (result.text.isNotEmpty()) _state.value = VoiceState.Partial(result.text)
                }
                is ShrotaResult.Final -> postIfActive {
                    if (result.text.isNotEmpty()) onFinalResult(result.text)
                    // The callback may cancel the session (for example after a focus change).
                    if (activeSession === this && !cancelled) _state.value = VoiceState.Listening
                }
            }
        }

        private fun run() {
            val loaded = try {
                obtainEngine()
            } catch (_: UnsupportedOperationException) {
                return fail(MESSAGE_UNSUPPORTED)
            } catch (_: Exception) {
                return fail(MESSAGE_MODEL_MISSING)
            }
            if (cancelled) return
            if (stopRequested) {
                // Stop was pressed while the model was loading: never open the microphone.
                postIfActive {
                    activeSession = null
                    _state.value = VoiceState.Idle
                }
                return
            }
            val mic = try {
                runtime.openMicrophone(appContext)
            } catch (_: Exception) {
                return fail(MESSAGE_MIC_FAILED)
            }
            microphone = mic
            // The feature extractor keeps scratch buffers, so every session gets its own.
            val features = ShrotaModelPack.featuresFromCmvnJson(loaded.cmvnJson)
            val recognizer = ShrotaRecognizer(loaded.model, features, loaded.tokenizer, loaded.rules)
            try {
                if (cancelled) return
                if (stopRequested) {
                    postIfActive {
                        activeSession = null
                        _state.value = VoiceState.Idle
                    }
                    return
                }
                postIfActive { _state.value = VoiceState.Listening }
                capture(mic, recognizer)
                mic.stop()
                if (cancelled) return
                postIfActive { _state.value = VoiceState.Finishing }
                val last = recognizer.finish()
                postIfActive {
                    if (last.text.isNotEmpty()) onFinalResult(last.text)
                    if (activeSession === this) activeSession = null
                    _state.value = VoiceState.Idle
                }
            } catch (_: Exception) {
                fail(MESSAGE_FAILED)
            } finally {
                recognizer.reset()
                runCatching { mic.stop() }
                releaseMicrophone(mic)
            }
        }

        /** Releases the recorder only after the reader thread has left its blocking read. */
        private fun releaseMicrophone(mic: ShrotaAudioSource) {
            val reader = readerThread
            if (reader == null || !reader.isAlive) {
                runCatching { mic.close() }
                return
            }
            Thread({
                runCatching { reader.join() }
                runCatching { mic.close() }
            }, "shrota-voice-mic-release-$id").start()
        }

        private fun capture(mic: ShrotaAudioSource, recognizer: ShrotaRecognizer) {
            val queue = ArrayBlockingQueue<ShortArray>(QUEUE_CHUNKS)
            val reader = Thread({
                try {
                    while (!stopRequested) {
                        val buffer = ShortArray(CHUNK_SAMPLES)
                        val read = mic.read(buffer)
                        if (read <= 0) break
                        val chunk = if (read == buffer.size) buffer else buffer.copyOf(read)
                        // If recognition falls far behind, drop the oldest audio instead of growing.
                        while (!queue.offer(chunk)) queue.poll()
                    }
                } catch (_: Exception) {
                    // Treated as end of audio below.
                }
            }, "shrota-voice-mic-$id")
            readerThread = reader
            reader.start()
            var total = 0L
            try {
                while (!cancelled) {
                    val chunk = queue.poll(50, TimeUnit.MILLISECONDS)
                    if (chunk == null) {
                        if (!reader.isAlive && queue.isEmpty()) break
                        continue
                    }
                    recognizer.accept(chunk, chunk.size)
                    total += chunk.size
                    deliver(recognizer.step(allowPartial = queue.isEmpty()))
                    if (recognizer.samplesSinceSpeech >= AUTO_STOP_SILENCE_SAMPLES || total >= MAX_SESSION_SAMPLES) {
                        requestStop()
                    }
                }
            } finally {
                mic.stop()
                reader.join(1000)
            }
        }
    }
}

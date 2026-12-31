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

import dev.patrickgold.florisboard.ime.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.akshar.linguistics.NepaliVoiceContextCorrector
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** The platform services [ShrotaDictationCore] runs on. Android supplies them in production. */
interface ShrotaDictationHost {
    /** False in editions that ship without on-device voice typing. */
    val isSupported: Boolean

    /**
     * Loads the model and its companion files. Called on a worker thread. Throws
     * [UnsupportedOperationException] when the device cannot run the model at all.
     */
    fun loadEngine(): ShrotaEngine

    /** Opens the microphone and starts capturing. Called on a worker thread. */
    fun openMicrophone(): ShrotaAudioSource

    fun isMainThread(): Boolean

    /** Queues [block] on the main thread. */
    fun postToMain(block: () -> Unit)
}

/**
 * Runs on-device Nepali dictation sessions. Platform independent: [ShrotaVoiceController] wraps it
 * with Android's microphone, assets and main thread.
 *
 * What happens after the user asks to dictate:
 * - The microphone opens at once, on its own thread, while the model loads on another. Audio
 *   captured in the meantime waits in a bounded in-memory queue, so the first words are not lost
 *   even on a cold start. Nothing is recorded before that explicit request.
 * - Every session has an id. Text reaches the listener only on the main thread and only while its
 *   session is still the active one, so stale or cancelled results can never be committed.
 * - [cancel] discards buffered audio without decoding it. [stopListening] decodes what was said.
 * - Audio lives only in memory. It is never written to disk, logged, or sent anywhere.
 *   Recognized text is never logged.
 * - When the engine has a language model ([ShrotaEngine.languageModel]) at the start of a
 *   dictation, and the model knows at least [ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS] words,
 *   that dictation is decoded with [languageModelDecoderConfig]; otherwise with [decoderConfig],
 *   which is the decoder without a language model.
 */
class ShrotaDictationCore(
    private val host: ShrotaDictationHost,
    private val engines: ShrotaEngineCache,
    private val recognizerConfig: ShrotaRecognizerConfig = ShrotaRecognizerConfig(),
    private val decoderConfig: ShrotaDecoderConfig = ShrotaDecoderConfig(),
    private val languageModelDecoderConfig: ShrotaDecoderConfig = ShrotaDecoderConfig.LANGUAGE_MODEL,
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

        /** Microphone read size: 50 ms, which also gives the level meter 20 updates a second. */
        const val CHUNK_SAMPLES = ShrotaRecognizer.CAPTURE_CHUNK

        /** Audio that may wait for the model or a slow decode: 15 s, about 0.5 MB. */
        const val QUEUE_CHUNKS = 300

        /** The microphone is released after this much continuous silence. */
        const val AUTO_STOP_SILENCE_SAMPLES = 8L * ShrotaFeatures.SAMPLE_RATE

        /** Hard cap on one dictation session. */
        const val MAX_SESSION_SAMPLES = 300L * ShrotaFeatures.SAMPLE_RATE

        private const val LEVEL_FLOOR_DB = -60f
        private const val LEVEL_CEILING_DB = -12f
        private const val LEVEL_RELEASE = 0.7f

        /**
         * Maps the loudness of one chunk to 0..1 on a decibel scale, so that quiet speech is
         * clearly visible and normal speech does not sit at the top of the meter.
         */
        fun levelOf(samples: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sum = 0.0
            for (i in 0 until count) {
                val s = samples[i] / 32768.0
                sum += s * s
            }
            val db = 20f * log10(max(sqrt(sum / count), 1e-6)).toFloat()
            return ((db - LEVEL_FLOOR_DB) / (LEVEL_CEILING_DB - LEVEL_FLOOR_DB)).coerceIn(0f, 1f)
        }
    }

    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _level = MutableStateFlow(0f)

    /**
     * Smoothed microphone level in 0..1, taken from the audio actually captured and updated
     * about 20 times a second while a dictation is capturing. 0 at all other times.
     */
    val level: StateFlow<Float> = _level.asStateFlow()

    // Main-thread state.
    private var nextSessionId = 1
    private var activeSession: Session? = null

    /** Starts a new dictation, cancelling the current one. Results go to [listener]. */
    fun startDictation(listener: ShrotaDictationListener) {
        runOnMain {
            activeSession?.cancelFromMain()
            activeSession = null
            _level.value = 0f
            if (!host.isSupported) {
                _state.value = VoiceState.Error(MESSAGE_UNSUPPORTED)
                listener.onEnd(ShrotaEndReason.ERROR)
                return@runOnMain
            }
            val session = Session(nextSessionId++, listener)
            activeSession = session
            _state.value = VoiceState.Preparing
            session.start()
        }
    }

    /** Starts a new session. [onFinalResult] runs on the main thread once per finished segment. */
    fun startListening(onFinalResult: (String) -> Unit) {
        startDictation(object : ShrotaDictationListener {
            override fun onSegment(segment: ShrotaSegment) = onFinalResult(segment.text)

            override fun onEnd(reason: ShrotaEndReason) = Unit
        })
    }

    /** Stops recording and commits what was said so far. */
    fun stopListening() {
        runOnMain { activeSession?.requestStop() }
    }

    /** Stops recording and throws away everything that was not committed yet. */
    fun cancel() {
        runOnMain {
            activeSession?.cancelFromMain()
            activeSession = null
            _level.value = 0f
            _state.value = VoiceState.Idle
        }
    }

    /**
     * Cancels any session. The loaded model stays cached for the idle period of the
     * [ShrotaEngineCache] so that reopening the voice panel does not reload it.
     */
    fun destroy() = cancel()

    fun clearError() {
        runOnMain {
            if (_state.value is VoiceState.Error) _state.value = VoiceState.Idle
        }
    }

    /** Frees the cached model now (or as soon as the running dictation ends). */
    fun trimMemory() = engines.trim()

    private fun runOnMain(block: () -> Unit) {
        if (host.isMainThread()) block() else host.postToMain(block)
    }

    private inner class Session(val id: Int, val listener: ShrotaDictationListener) {
        @Volatile private var stopRequested = false

        @Volatile private var cancelled = false

        @Volatile private var microphone: ShrotaAudioSource? = null

        @Volatile private var captureDone = false

        @Volatile private var endReason = ShrotaEndReason.STOPPED

        /** Main thread only: true once [listener] has been told that the dictation ended. */
        private var ended = false
        private var meter = 0f

        private val queue = ArrayBlockingQueue<ShortArray>(QUEUE_CHUNKS)
        private val captureThread = Thread({ capture() }, "shrota-voice-mic-$id")
        private val workerThread = Thread({ recognize() }, "shrota-voice-$id")

        fun start() {
            captureThread.start()
            workerThread.start()
        }

        fun requestStop() {
            stopRequested = true
            microphone?.stop()
        }

        /** Main thread only. */
        fun cancelFromMain() {
            cancelled = true
            requestStop()
            end(ShrotaEndReason.CANCELLED)
        }

        private fun end(reason: ShrotaEndReason) {
            if (ended) return
            ended = true
            listener.onEnd(reason)
        }

        /** Runs [block] on the main thread only while this session is still the active one. */
        private fun postIfActive(block: () -> Unit) {
            host.postToMain {
                if (activeSession === this && !cancelled) block()
            }
        }

        private fun fail(message: String) {
            // Stop both threads now; the error itself is reported on the main thread.
            stopRequested = true
            microphone?.stop()
            host.postToMain {
                if (activeSession === this && !cancelled) {
                    cancelled = true
                    activeSession = null
                    _level.value = 0f
                    _state.value = VoiceState.Error(message)
                    end(ShrotaEndReason.ERROR)
                }
            }
        }

        /** Microphone thread: opens the microphone immediately and queues everything it hears. */
        private fun capture() {
            // Stop or cancel arrived before this thread ran: the microphone is never opened.
            if (stopRequested) {
                captureDone = true
                return
            }
            val mic = try {
                host.openMicrophone()
            } catch (_: Exception) {
                // Report first: once captureDone is set the worker may end the session normally.
                fail(MESSAGE_MIC_FAILED)
                captureDone = true
                return
            }
            try {
                microphone = mic
                // Stop or cancel may have arrived before the microphone existed.
                if (stopRequested) mic.stop()
                postIfActive {
                    if (_state.value == VoiceState.Preparing) _state.value = VoiceState.Listening
                }
                while (!stopRequested) {
                    val buffer = ShortArray(CHUNK_SAMPLES)
                    val read = mic.read(buffer)
                    if (read <= 0) break
                    val chunk = if (read == buffer.size) buffer else buffer.copyOf(read)
                    val heard = levelOf(chunk, read)
                    postIfActive {
                        meter = max(heard, meter * LEVEL_RELEASE)
                        _level.value = meter
                    }
                    // If recognition falls far behind, drop the oldest audio instead of growing.
                    while (!queue.offer(chunk)) queue.poll()
                }
            } catch (_: Exception) {
                // Treated as end of audio by the worker.
            } finally {
                captureDone = true
                runCatching { mic.stop() }
                runCatching { mic.close() }
                postIfActive { _level.value = 0f }
            }
        }

        private fun deliver(result: ShrotaResult) {
            when (result) {
                ShrotaResult.None -> Unit
                is ShrotaResult.Partial -> postIfActive {
                    if (result.text.isNotEmpty()) _state.value = VoiceState.Partial(result.text)
                }
                is ShrotaResult.Final -> postIfActive {
                    deliverSegment(result)
                    // The callback may cancel the session (for example after a focus change).
                    if (activeSession === this && !cancelled) _state.value = VoiceState.Listening
                }
            }
        }

        /** Main thread only. */
        private fun deliverSegment(result: ShrotaResult.Final) {
            if (result.text.isEmpty() || ended) return
            listener.onSegment(ShrotaSegment(result.text, result.silenceBeforeMs, result.forcedSplit))
        }

        /** Worker thread: loads (or reuses) the model, then turns queued audio into text. */
        private fun recognize() {
            val engine = try {
                engines.acquire { host.loadEngine() }
            } catch (_: UnsupportedOperationException) {
                return fail(MESSAGE_UNSUPPORTED)
            } catch (_: Throwable) {
                return fail(MESSAGE_MODEL_MISSING)
            }
            var recognizer: ShrotaRecognizer? = null
            try {
                if (cancelled) return
                // The feature extractor and the decoder keep scratch buffers: one set per session.
                val features = ShrotaModelPack.featuresFromCmvnJson(engine.cmvnJson)
                // Without a language model the decoder is the lexicon-only one. A model with a small
                // vocabulary is left out too: it costs unknown words more than it gives.
                val languageModel = runCatching { engine.languageModel() }.getOrNull()
                    ?.takeIf { it.vocabularySize >= ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS }
                val decoder = ShrotaLexiconDecoder(
                    engine.tokenizer,
                    engine.lexicon,
                    if (languageModel == null) decoderConfig else languageModelDecoderConfig,
                    languageModel,
                    engine.userWords,
                    if (languageModel == null) null else engine.lookAhead,
                )
                val coreLexicon = engine.lexicon as? ShrotaCoreLexicon
                val contextRepair: (
                    (String, List<NepaliVoiceContextCorrector.Rival>, String) -> String
                )? = if (languageModel != null && coreLexicon != null) {
                    { text, rivals, previous ->
                        NepaliVoiceContextCorrector.repairText(
                            text = text,
                            contextText = previous,
                            lexicon = coreLexicon.currentLexicon(),
                            languageModel = languageModel,
                            rivals = rivals,
                            overlay = coreLexicon.currentProtectedWords(),
                            allowOffensive = coreLexicon.allowsOffensive(),
                        )
                    }
                } else {
                    null
                }
                val active = ShrotaRecognizer(
                    engine.model,
                    features,
                    engine.tokenizer,
                    engine.rules,
                    recognizerConfig,
                    decoder,
                    contextRepair = contextRepair,
                )
                recognizer = active
                var total = 0L
                while (!cancelled) {
                    val chunk = queue.poll(20, TimeUnit.MILLISECONDS)
                    if (chunk == null) {
                        if (captureDone && queue.isEmpty()) break
                        continue
                    }
                    active.accept(chunk, chunk.size)
                    total += chunk.size
                    // No previews while catching up with audio that queued up during loading.
                    deliver(active.step(allowPartial = queue.isEmpty()))
                    if (!stopRequested) {
                        if (active.samplesSinceSpeech >= AUTO_STOP_SILENCE_SAMPLES) {
                            endReason = ShrotaEndReason.SILENCE_TIMEOUT
                            requestStop()
                        } else if (total >= MAX_SESSION_SAMPLES) {
                            endReason = ShrotaEndReason.MAX_DURATION
                            requestStop()
                        }
                    }
                }
                if (cancelled) return
                postIfActive { _state.value = VoiceState.Finishing }
                val last = active.finish()
                postIfActive {
                    deliverSegment(last)
                    if (activeSession === this && !cancelled) {
                        activeSession = null
                        _level.value = 0f
                        _state.value = VoiceState.Idle
                        end(endReason)
                    }
                }
            } catch (_: Throwable) {
                // Also an OutOfMemoryError from the decoder: end this dictation, keep the keyboard.
                fail(MESSAGE_FAILED)
            } finally {
                recognizer?.reset()
                engines.release()
            }
        }
    }
}

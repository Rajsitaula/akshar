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
import android.content.res.AssetManager
import android.os.Handler
import android.os.Looper
import dev.patrickgold.florisboard.ime.nlp.nepali.AksharLinguisticsStore
import dev.patrickgold.florisboard.ime.voice.VoiceState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import java.io.FileInputStream

/**
 * Runs on-device Nepali dictation sessions with the Shrota model. This is the Android side of
 * [ShrotaDictationCore], which holds the session logic and its guarantees.
 *
 * - Nothing is loaded and the microphone is closed until [startDictation] (or [startListening])
 *   is called. The microphone then opens at once and the model loads in parallel, so words spoken
 *   right after the tap are kept. The model is read from the APK's own assets; nothing is
 *   downloaded.
 * - The loaded model is shared by all controllers of the process and kept for
 *   [IDLE_RELEASE_MS] after the last dictation, so dictating again does not reload it. While it
 *   is only cached there is no microphone, no inference and no thread. Call [trimMemory] from the
 *   input method service when the system is short of memory.
 * - Text reaches the listener only on the main thread and only while its session is the active
 *   one. [cancel] discards buffered audio without decoding it.
 * - Audio lives only in memory. It is never written to disk, logged, or sent anywhere.
 *   Recognized text is never logged.
 * - When a language model pack is installed in the APK's assets (see [ShrotaLanguageModelPacks]),
 *   its model is mapped once per process and dictations are decoded with it. Without a pack, or
 *   when a pack cannot be read, dictation works exactly as it does without a language model.
 *   Nothing is downloaded in either case.
 */
class ShrotaVoiceController(
    context: Context,
    private val runtime: ShrotaRuntime,
) {
    companion object {
        const val MESSAGE_MODEL_MISSING = ShrotaDictationCore.MESSAGE_MODEL_MISSING
        const val MESSAGE_UNSUPPORTED = ShrotaDictationCore.MESSAGE_UNSUPPORTED
        const val MESSAGE_MIC_FAILED = ShrotaDictationCore.MESSAGE_MIC_FAILED
        const val MESSAGE_FAILED = ShrotaDictationCore.MESSAGE_FAILED

        /**
         * How long the loaded model is kept after the last dictation. Long enough to cover the
         * usual "dictate, read, send, dictate the next message" rhythm of a chat, short enough
         * that an idle keyboard does not hold the model's memory for long. A reload costs time
         * but no words, because the microphone does not wait for it.
         */
        const val IDLE_RELEASE_MS = 45_000L

        private const val MODEL_THREADS = 2

        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        private val engines by lazy {
            ShrotaEngineCache(
                idleReleaseMs = IDLE_RELEASE_MS,
                schedule = { delayMs, block ->
                    val task = Runnable { block() }
                    mainHandler.postDelayed(task, delayMs)
                    val cancel: () -> Unit = { mainHandler.removeCallbacks(task) }
                    cancel
                },
            )
        }

        /** The language model of the installed packs, looked for when the first engine loads. */
        private val languageModels = ShrotaLanguageModelHolder()

        /**
         * Frees the cached voice model now, or as soon as the running dictation ends, and lets go
         * of the language model; both are loaded again by the next dictation. Safe to call from
         * any thread and when voice typing was never used.
         */
        fun trimMemory() {
            engines.trim()
            languageModels.release()
        }
    }

    /**
     * Language model packs in the APK's own assets. A model file is mapped in place, which needs
     * the asset to be stored uncompressed (`noCompress` for `aklm` in `app/build.gradle.kts`);
     * `openFd` refuses a compressed asset, and the pack is then not used.
     */
    private class AssetPackFiles(private val assets: AssetManager) : ShrotaPackFiles {
        override fun list(dir: String): List<String> = assets.list(dir)?.toList().orEmpty()

        override fun read(path: String): ByteArray? = try {
            assets.open(path).use { it.readBytes() }
        } catch (_: Exception) {
            null
        }

        override fun openModel(path: String): AksharNgramLanguageModel =
            assets.openFd(path).use { descriptor ->
                // The mapping stays valid after the stream and the descriptor are closed.
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    AklmFiles.map(stream.channel, descriptor.startOffset, descriptor.length)
                }
            }
    }

    /**
     * Serializes every use of the native model. A cancelled session may still be inside a decode
     * when the model is released, so decode and close must never overlap. After [close], late
     * decodes fail instead of touching freed native memory.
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

    private val appContext = context.applicationContext

    private val host = object : ShrotaDictationHost {
        override val isSupported: Boolean get() = runtime.isSupported

        override fun loadEngine(): ShrotaEngine {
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
            // The keyboard normally has its dictionary loaded already; make sure of it so the
            // decoder can tell Nepali words from non-words. A failure only costs that knowledge.
            runCatching { runBlocking { AksharLinguisticsStore.ensureLoaded(appContext) } }
            val lexicon = ShrotaCoreLexicon { AksharLinguisticsStore.nepaliLexicon }
            // Optional: a pack that is missing or unreadable leaves the decoder as it is without one.
            languageModels.ensureLoaded { ShrotaLanguageModelPacks.load(AssetPackFiles(appContext.assets)) }
            // The look-ahead index is heap, so it is built per engine and freed with it.
            val lookAhead = ShrotaVocabularyBound.forDictation(languageModels.current)
            return ShrotaEngine(
                model, cmvnJson, tokenizer, rules, lexicon,
                languageModel = { languageModels.current },
                lookAhead = lookAhead,
            )
        }

        override fun openMicrophone(): ShrotaAudioSource = runtime.openMicrophone(appContext)

        override fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

        override fun postToMain(block: () -> Unit) {
            mainHandler.post(block)
        }
    }

    private val core = ShrotaDictationCore(host, engines)

    val state: StateFlow<VoiceState> get() = core.state

    /**
     * Smoothed microphone level in 0..1, taken from the audio actually captured and updated
     * about 20 times a second while a dictation is capturing. 0 at all other times.
     */
    val level: StateFlow<Float> get() = core.level

    /**
     * Starts a dictation, cancelling the current one. Each finished segment and the end of the
     * dictation are reported to [listener] on the main thread.
     */
    fun startDictation(listener: ShrotaDictationListener) = core.startDictation(listener)

    /** Starts a new session. [onFinalResult] runs on the main thread once per finished segment. */
    fun startListening(onFinalResult: (String) -> Unit) = core.startListening(onFinalResult)

    /** Stops recording and commits what was said so far. */
    fun stopListening() = core.stopListening()

    /** Stops recording and throws away everything that was not committed yet. */
    fun cancel() = core.cancel()

    /**
     * Cancels any session and closes the microphone. The model stays cached for
     * [IDLE_RELEASE_MS]; see [trimMemory].
     */
    fun destroy() = core.destroy()

    fun clearError() = core.clearError()

    /** Same as the companion [Companion.trimMemory], for callers that hold a controller. */
    fun trimMemory() {
        core.trimMemory()
        languageModels.release()
    }

    private fun readAsset(entry: ShrotaModelPack.Entry): String =
        appContext.assets.open(entry.assetPath).use { it.readBytes().toString(Charsets.UTF_8) }
}

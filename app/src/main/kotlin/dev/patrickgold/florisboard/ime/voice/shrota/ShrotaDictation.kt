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

import org.akshar.linguistics.lm.NepaliLanguageModel

/** A live 16 kHz mono 16-bit microphone stream. */
interface ShrotaAudioSource : AutoCloseable {
    /** Blocks until [buffer] is filled. Returns the samples read, or a value <= 0 once stopped. */
    fun read(buffer: ShortArray): Int

    /** Stops capture so a blocked [read] returns. Safe to call from any thread. */
    fun stop()
}

/**
 * One finished piece of a dictation.
 *
 * @property text recognized words, never empty.
 * @property silenceBeforeMs pause between the previous segment's last speech and this segment's
 *   first speech. 0 for the first segment of a dictation.
 * @property forcedSplit true when this segment was cut from the previous one without a pause
 *   (the speaker went on for longer than one segment can hold), so no sentence ended between them.
 */
data class ShrotaSegment(val text: String, val silenceBeforeMs: Int, val forcedSplit: Boolean)

/** Why a dictation ended. */
enum class ShrotaEndReason {
    /** The user pressed stop, or the microphone stream ended by itself. */
    STOPPED,

    /** Nobody spoke for [ShrotaDictationCore.AUTO_STOP_SILENCE_SAMPLES]. */
    SILENCE_TIMEOUT,

    /** The dictation reached [ShrotaDictationCore.MAX_SESSION_SAMPLES]. */
    MAX_DURATION,

    /** Cancelled, replaced by a newer dictation, or the controller was destroyed. */
    CANCELLED,

    /** The model or the microphone failed. `state` holds the message. */
    ERROR,
}

/**
 * Receives the results of one dictation. Both callbacks run on the main thread. [onSegment] is
 * never called after [onEnd], and neither is called for a dictation that is no longer the active
 * one, except for the single `onEnd(CANCELLED)` that tells it so.
 */
interface ShrotaDictationListener {
    fun onSegment(segment: ShrotaSegment)

    /** Called exactly once per dictation. */
    fun onEnd(reason: ShrotaEndReason)
}

/**
 * Everything a dictation needs that is expensive to load. Shared by consecutive dictations.
 *
 * @property languageModel asked once at the start of every dictation, on the worker thread. It
 *   returns the word language model when one is loaded and null otherwise, and must not block or
 *   load anything itself: a dictation that starts before the model is ready simply runs without
 *   it. The engine does not own the model and never closes it. A model that knows fewer than
 *   [ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS] words is ignored.
 * @property userWords the user's own words (names, places), or null. Like [lexicon] it is asked
 *   on the worker thread and must answer from memory.
 * @property lookAhead the prefix index of the language model's vocabulary
 *   ([ShrotaVocabularyBound.forDictation]), or null. It is used only by a dictation that uses the
 *   language model, and lives as long as the engine.
 */
class ShrotaEngine(
    val model: ShrotaAcousticModel,
    val cmvnJson: String,
    val tokenizer: ShrotaTokenizer,
    val rules: ShrotaBoundaryRules,
    val lexicon: ShrotaLexicon?,
    val languageModel: () -> NepaliLanguageModel? = { null },
    val userWords: ShrotaLexicon? = null,
    val lookAhead: ShrotaPrefixBound? = null,
)

/**
 * Keeps the loaded [ShrotaEngine] alive between dictations so that repeated voice typing does not
 * reload the model, and lets go of it once it has not been used for [idleReleaseMs].
 *
 * While the engine is only cached, nothing runs: there is no thread, no microphone and no
 * inference, just the loaded model in memory and one pending timer. [trim] drops it at once.
 *
 * @param schedule runs a block after a delay and returns a function that cancels it.
 * @param closeAsync closes an engine off the caller's thread.
 */
class ShrotaEngineCache(
    private val idleReleaseMs: Long,
    private val schedule: (delayMs: Long, block: () -> Unit) -> (() -> Unit),
    private val closeAsync: (ShrotaEngine) -> Unit = { engine ->
        Thread({ runCatching { engine.model.close() } }, "shrota-voice-release").start()
    },
) {
    private val lock = Any()
    private val loadLock = Any()
    private var engine: ShrotaEngine? = null
    private var users = 0
    private var cancelIdleTimer: (() -> Unit)? = null
    private var releaseWhenUnused = false

    /** True while a loaded model is held in memory. */
    val isLoaded: Boolean get() = synchronized(lock) { engine != null }

    /**
     * Returns the cached engine or loads one with [load]. Every call that returns must be paired
     * with exactly one [release]. Concurrent callers wait for a single load, and the cache stays
     * responsive to [trim] while that load runs.
     */
    fun acquire(load: () -> ShrotaEngine): ShrotaEngine {
        synchronized(lock) {
            cancelIdleTimer?.invoke()
            cancelIdleTimer = null
            users++
            engine?.let { return it }
        }
        synchronized(loadLock) {
            synchronized(lock) { engine?.let { return it } }
            val loaded = try {
                load()
            } catch (failure: Throwable) {
                synchronized(lock) {
                    users--
                    // Nothing was loaded, so a trim that waited for this user has nothing to free.
                    if (users == 0) releaseWhenUnused = false
                }
                throw failure
            }
            synchronized(lock) { engine = loaded }
            return loaded
        }
    }

    /** Marks one use as finished. The engine is closed after the idle period, not now. */
    fun release() {
        synchronized(lock) {
            if (users > 0) users--
            if (users > 0 || engine == null) return
            if (releaseWhenUnused) {
                closeLocked()
                return
            }
            cancelIdleTimer?.invoke()
            cancelIdleTimer = schedule(idleReleaseMs) { onIdleTimeout() }
        }
    }

    /**
     * Frees the model now if no dictation is using it. A running dictation is not interrupted;
     * its engine is freed as soon as it finishes.
     */
    fun trim() {
        synchronized(lock) {
            if (users > 0) {
                releaseWhenUnused = true
                return
            }
            closeLocked()
        }
    }

    private fun onIdleTimeout() {
        synchronized(lock) {
            cancelIdleTimer = null
            if (users == 0) closeLocked()
        }
    }

    private fun closeLocked() {
        cancelIdleTimer?.invoke()
        cancelIdleTimer = null
        releaseWhenUnused = false
        val closing = engine ?: return
        engine = null
        closeAsync(closing)
    }
}

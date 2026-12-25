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

package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.akshar.linguistics.neural.LoadedNeuralModel
import org.akshar.linguistics.neural.NeuralHypothesis
import org.akshar.linguistics.neural.StepRuntimeNeuralEngine
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Limits of the neural transliteration lifecycle. The defaults are the provisional settings of the
 * first functional build; none of them was tuned on a phone yet.
 *
 * @property beamWidth hypotheses kept per decoder step. Upstream uses 5 (`hybrid.K`).
 * @property maxResults spellings returned per word.
 * @property threads threads one inference call may use. One thread never competes with a running
 *   voice session for cores and needs no thread pool.
 * @property beamCacheEntries typed words whose spellings are remembered (least recently used out).
 * @property idleReleaseMillis the model is closed after this long without a request.
 * @property maxLoadAttempts failed loads in a row before the model is given up for this process.
 * @property maxInferenceFailures failed inference calls before the model is given up for this process.
 * @property warmUpWord the word decoded once after loading, so that the first typed word does not
 *   pay for the runtime's first-run allocations.
 */
data class NeuralControllerConfig(
    val beamWidth: Int = 5,
    val maxResults: Int = 5,
    val threads: Int = 1,
    val beamCacheEntries: Int = 256,
    val idleReleaseMillis: Long = 120_000L,
    val maxLoadAttempts: Int = 2,
    val maxInferenceFailures: Int = 3,
    val warmUpWord: String = "namaste",
)

enum class NeuralState {
    /** No model in memory. The next request or warm-up loads it. */
    NOT_LOADED,
    LOADING,
    READY,

    /** No model will be loaded in this process: see [NeuralStatus.unavailable]. */
    UNAVAILABLE,
}

/** What the loader of a controller returns: the opened model, or why there is none. */
sealed class NeuralLoad {
    class Loaded(val model: LoadedNeuralModel) : NeuralLoad()

    /** @property permanent trying again in this process cannot help (no runtime, no files, wrong bytes). */
    class Failed(val reason: NeuralUnavailable, val detail: String, val permanent: Boolean) : NeuralLoad()
}

/** Answer to one [NeuralTransliterationController.beam] request. */
sealed class NeuralBeam {
    /**
     * @property waitMillis time between the request and the start of inference: queueing behind
     *   another request and, for the first word, loading the model.
     * @property inferenceMillis time of the encoder call and the beam search.
     */
    class Ready(
        val hypotheses: List<NeuralHypothesis>,
        val waitMillis: Double,
        val inferenceMillis: Double,
    ) : NeuralBeam()

    /** A newer request arrived first. Nothing was produced. */
    object Cancelled : NeuralBeam()

    class Unavailable(val reason: NeuralUnavailable, val detail: String) : NeuralBeam()
}

/** Snapshot for the status screen and the diagnostics. Holds no typed text. */
data class NeuralStatus(
    val state: NeuralState,
    val unavailable: NeuralUnavailable?,
    val detail: String,
    val loads: Int,
    val releases: Int,
    val lastLoadMillis: Double,
    val inferences: Long,
    val cancelled: Long,
    val lastInferenceMillis: Double,
    val cachedWords: Int,
    val modelBytes: Long,
    val sessionsEnded: Long = 0L,
    val firstLoadMillis: Double = 0.0,
    val loadTimes: NeuralDurationSummary = NeuralDurationSummary.EMPTY,
    val inferenceTimes: NeuralDurationSummary = NeuralDurationSummary.EMPTY,
    val waitTimes: NeuralDurationSummary = NeuralDurationSummary.EMPTY,
    val nativeHeapGrowthOnLoadBytes: Long = NeuralDeviceReport.UNKNOWN_BYTES,
    val nativeHeapGrowthWarmBytes: Long = NeuralDeviceReport.UNKNOWN_BYTES,
)

/** Told about loads, releases and failures. Never receives typed text. */
fun interface NeuralLifecycleListener {
    fun onEvent(event: String, detail: String, millis: Double)
}

/**
 * Owns the one loaded transliteration model of the process and everything around its use:
 *
 * - **One worker thread.** Loading, inference and release run on it and nowhere else, one at a
 *   time, slightly below normal priority. No caller ever blocks on it: [beam] suspends.
 * - **Lazy.** Nothing is loaded until the first [warmUp] or [beam]. [warmUp] returns at once.
 * - **One model, reused.** The sessions stay open between words.
 * - **Stale requests stop.** [newRequest] hands out a token and makes every earlier one stale. A
 *   stale request is dropped before it starts and stops between two decoder steps when it runs.
 * - **Bounded memory.** Remembered spellings are limited in number ([NeuralControllerConfig]),
 *   and the caller decides per request whether a word may be remembered at all.
 * - **Gives memory back.** The model is closed after an idle period and on [trimMemory] or
 *   [release]; the next request loads it again.
 * - **Keeps nothing past the input session.** [endSession] stops the running request and forgets
 *   every remembered spelling in one step, so that nothing derived from typed text outlives the
 *   field it was typed in. The loaded model stays: it holds weights, not input.
 * - **Fails closed.** A missing runtime, missing files or wrong bytes switch the model off for the
 *   process. Repeated load or inference failures do the same. The caller keeps its rule-based
 *   candidates in every one of these cases.
 *
 * The class has no Android dependency, so all of this is unit-tested on the JVM with a stand-in
 * runtime.
 *
 * It also keeps the numbers of the device report: how long loads took, and for the newest words how
 * long the model ran and how long a request waited. Durations and counters only, in memory only. A
 * request of a private session (`mayRemember = false`) adds no duration: nothing is recorded there.
 *
 * @param load opens the model. Runs on the worker thread.
 * @param nativeHeapBytes the native heap in use in this process, or
 *   [NeuralDeviceReport.UNKNOWN_BYTES]. Read on the worker thread before and after a load and after
 *   the warm-up word, to say roughly what the loaded model costs. The whole process is measured, so
 *   other work that allocates at the same moment is included.
 */
class NeuralTransliterationController(
    private val load: () -> NeuralLoad,
    val config: NeuralControllerConfig = NeuralControllerConfig(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val listener: NeuralLifecycleListener? = null,
    private val nativeHeapBytes: () -> Long = { NeuralDeviceReport.UNKNOWN_BYTES },
) {
    private val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "akshar-neural").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    // Worker thread only.
    private var lastFailure: NeuralLoad.Failed? = null
    private val engine = StepRuntimeNeuralEngine { loadOnWorker() }
    private var failedLoadsInARow = 0
    private var inferenceFailures = 0
    private var warmedUp = false
    private var idleCheckPending = false
    private var nativeHeapBeforeLoad = NeuralDeviceReport.UNKNOWN_BYTES

    private val loadTimes = NeuralDurationWindow(LOAD_TIMES_KEPT)
    private val inferenceTimes = NeuralDurationWindow()
    private val waitTimes = NeuralDurationWindow()

    @Volatile
    var state: NeuralState = NeuralState.NOT_LOADED
        private set

    @Volatile
    private var unavailable: NeuralBeam.Unavailable? = null

    @Volatile
    private var lastUseNanos = 0L

    @Volatile
    private var loads = 0

    @Volatile
    private var releases = 0

    @Volatile
    private var lastLoadMillis = 0.0

    @Volatile
    private var inferences = 0L

    @Volatile
    private var cancelled = 0L

    @Volatile
    private var lastInferenceMillis = 0.0

    @Volatile
    private var modelBytes = 0L

    @Volatile
    private var sessionsEnded = 0L

    @Volatile
    private var firstLoadMillis = 0.0

    @Volatile
    private var nativeHeapGrowthOnLoad = NeuralDeviceReport.UNKNOWN_BYTES

    @Volatile
    private var nativeHeapGrowthWarm = NeuralDeviceReport.UNKNOWN_BYTES

    private val cache = object : LinkedHashMap<String, List<NeuralHypothesis>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<NeuralHypothesis>>?): Boolean =
            size > config.beamCacheEntries
    }

    /** `false` once the model was given up for this process. Cheap; any thread. */
    val isUsable: Boolean get() = unavailable == null

    /**
     * Starts a new request: every request made before becomes stale and stops. Any thread.
     *
     * @return the token to pass to [beam].
     */
    fun newRequest(): Long = engine.cancelInFlight()

    /** Makes every running and waiting request stale, for instance when the composing word is gone. */
    fun cancel() {
        engine.cancelInFlight()
    }

    /** The remembered spellings of [query], or `null`. Never loads and never waits for inference. */
    fun cached(query: String): List<NeuralHypothesis>? = synchronized(cache) { cache[query] }

    /**
     * The model's spellings of [query], best first.
     *
     * @param query lowercase Latin letters, as `HybridTransliterationCoordinator.neuralQueryFor` gives them.
     * @param token from [newRequest].
     * @param mayRemember `false` in a private session: the word is then neither stored nor looked up.
     */
    suspend fun beam(query: String, token: Long, mayRemember: Boolean): NeuralBeam {
        unavailable?.let { return it }
        if (mayRemember) {
            cached(query)?.let { return NeuralBeam.Ready(it, waitMillis = 0.0, inferenceMillis = 0.0) }
        }
        val asked = nanoTime()
        return try {
            withContext(dispatcher) { beamOnWorker(query, token, mayRemember, asked) }
        } catch (_: RejectedExecutionException) {
            NeuralBeam.Unavailable(NeuralUnavailable.LOAD_FAILED, "worker stopped")
        }
    }

    private fun beamOnWorker(query: String, token: Long, mayRemember: Boolean, asked: Long): NeuralBeam {
        if (engine.currentGeneration() != token) return cancelledResult()
        if (!ensureLoadedOnWorker()) {
            val failure = lastFailure
            return unavailable ?: NeuralBeam.Unavailable(
                failure?.reason ?: NeuralUnavailable.LOAD_FAILED,
                failure?.detail ?: "the model could not be loaded",
            )
        }
        if (engine.currentGeneration() != token) return cancelledResult()
        val started = nanoTime()
        val pairs = try {
            engine.beamSearch(query, config.beamWidth, config.maxResults, token)
        } catch (t: Throwable) {
            return inferenceFailedOnWorker(t)
        }
        val finished = nanoTime()
        touchOnWorker(finished)
        // A stopped search returns nothing, and a result for a stale word is of no use to anyone.
        if (engine.currentGeneration() != token) return cancelledResult()
        val hypotheses = pairs.map { NeuralHypothesis(it.first, it.second) }
        if (mayRemember && hypotheses.isNotEmpty()) {
            // Checked again under the lock of the cache: [endSession] and [release] make the request
            // stale and clear the cache under the same lock, so nothing is stored after either.
            synchronized(cache) { if (engine.currentGeneration() == token) cache[query] = hypotheses }
        }
        inferences++
        val waited = millis(asked, started)
        val took = millis(started, finished)
        if (mayRemember) {
            // Not in a private session: there not even a duration is kept.
            lastInferenceMillis = took
            inferenceTimes.add(took)
            waitTimes.add(waited)
        }
        return NeuralBeam.Ready(hypotheses, waited, took)
    }

    private fun cancelledResult(): NeuralBeam {
        cancelled++
        return NeuralBeam.Cancelled
    }

    /**
     * Loads the model in the background and decodes one word, so that the first typed word finds a
     * warm runtime. Returns at once; does nothing when the model is loaded, loading or given up.
     */
    fun warmUp() {
        if (unavailable != null || state != NeuralState.NOT_LOADED) return
        post {
            if (ensureLoadedOnWorker() && !warmedUp) {
                try {
                    // The current token: a key pressed meanwhile stops the warm-up word.
                    engine.beamSearch(config.warmUpWord, config.beamWidth, 1, engine.currentGeneration())
                    warmedUp = true
                    nativeHeapGrowthWarm = growthSince(nativeHeapBeforeLoad)
                    touchOnWorker(nanoTime())
                } catch (t: Throwable) {
                    inferenceFailedOnWorker(t)
                }
            }
        }
    }

    /**
     * The system's memory signal, with the levels of `android.content.ComponentCallbacks2`:
     * running low drops the remembered spellings; running critical, and every level from
     * "background" up, closes the model as well. A hidden keyboard alone closes nothing: the idle
     * timer does that.
     */
    fun trimMemory(level: Int) {
        when {
            level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL -> release("trim-memory-$level")
            level == TRIM_MEMORY_RUNNING_LOW -> clearRemembered()
        }
    }

    /** Forgets every remembered spelling. Any thread. */
    fun clearRemembered() {
        synchronized(cache) { cache.clear() }
    }

    /**
     * The input session ended: the field lost focus, the keyboard was hidden or the private mode
     * was switched. The running and waiting requests become stale and every remembered spelling is
     * forgotten, in one step: a request that finishes afterwards returns [NeuralBeam.Cancelled] and
     * stores nothing. The model itself stays loaded. Returns at once; any thread.
     */
    fun endSession() {
        cancelAndForget()
        sessionsEnded++
    }

    private fun cancelAndForget() {
        synchronized(cache) {
            engine.cancelInFlight()
            cache.clear()
        }
    }

    /**
     * Stops running work, closes the model and forgets the remembered spellings. Returns at once;
     * the model is closed on the worker thread. The next request loads it again.
     */
    fun release(reason: String) {
        cancelAndForget()
        post { releaseOnWorker(reason) }
    }

    fun status(): NeuralStatus {
        val gone = unavailable
        return NeuralStatus(
            state = state,
            unavailable = gone?.reason,
            detail = gone?.detail.orEmpty(),
            loads = loads,
            releases = releases,
            lastLoadMillis = lastLoadMillis,
            inferences = inferences,
            cancelled = cancelled,
            lastInferenceMillis = lastInferenceMillis,
            cachedWords = synchronized(cache) { cache.size },
            modelBytes = modelBytes,
            sessionsEnded = sessionsEnded,
            firstLoadMillis = firstLoadMillis,
            loadTimes = loadTimes.summary(),
            inferenceTimes = inferenceTimes.summary(),
            waitTimes = waitTimes.summary(),
            nativeHeapGrowthOnLoadBytes = nativeHeapGrowthOnLoad,
            nativeHeapGrowthWarmBytes = nativeHeapGrowthWarm,
        )
    }

    /** Forgets the durations of the device report. The counters and the loaded model stay. Any thread. */
    fun resetMeasurements() {
        inferenceTimes.clear()
        waitTimes.clear()
        loadTimes.clear()
        lastInferenceMillis = 0.0
    }

    /** Waits until everything posted so far has run. For tests and the benchmark, never for typing. */
    fun awaitIdle() {
        try {
            executor.submit {}.get()
        } catch (_: Exception) {
            // Stopped: nothing is left to wait for.
        }
    }

    /** Closes the model and stops the worker for good. For tests and the benchmark. */
    fun shutdown() {
        post { releaseOnWorker("shutdown") }
        executor.shutdown()
        executor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    private fun post(task: () -> Unit) {
        try {
            executor.execute(task)
        } catch (_: RejectedExecutionException) {
            // The worker was shut down; there is nothing to load or release any more.
        }
    }

    private fun loadOnWorker(): LoadedNeuralModel? = when (val result = load()) {
        is NeuralLoad.Loaded -> {
            lastFailure = null
            result.model
        }
        is NeuralLoad.Failed -> {
            lastFailure = result
            null
        }
    }

    private fun ensureLoadedOnWorker(): Boolean {
        if (engine.isLoaded) return true
        if (unavailable != null) return false
        state = NeuralState.LOADING
        val heapBefore = nativeHeapBytes()
        val started = nanoTime()
        val loaded = try {
            engine.ensureLoaded()
        } catch (t: Throwable) {
            lastFailure = NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, t.javaClass.simpleName, permanent = false)
            false
        }
        val took = millis(started, nanoTime())
        if (loaded) {
            failedLoadsInARow = 0
            loads++
            lastLoadMillis = took
            if (loads == 1) firstLoadMillis = took
            loadTimes.add(took)
            nativeHeapBeforeLoad = heapBefore
            nativeHeapGrowthOnLoad = growthSince(heapBefore)
            nativeHeapGrowthWarm = NeuralDeviceReport.UNKNOWN_BYTES
            modelBytes = engine.estimatedMemoryBytes()
            state = NeuralState.READY
            touchOnWorker(nanoTime())
            listener?.onEvent("loaded", "", took)
            return true
        }
        failedLoadsInARow++
        val failure = lastFailure
            ?: NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, "the loader returned nothing", permanent = false)
        if (failure.permanent || failedLoadsInARow >= config.maxLoadAttempts) {
            giveUpOnWorker(failure.reason, failure.detail)
        } else {
            state = NeuralState.NOT_LOADED
        }
        listener?.onEvent("load-failed", "${failure.reason}: ${failure.detail}", took)
        return false
    }

    private fun inferenceFailedOnWorker(t: Throwable): NeuralBeam {
        inferenceFailures++
        val detail = "inference failed: ${t.javaClass.simpleName}"
        releaseOnWorker(detail)
        if (inferenceFailures >= config.maxInferenceFailures) giveUpOnWorker(NeuralUnavailable.LOAD_FAILED, detail)
        return NeuralBeam.Unavailable(NeuralUnavailable.LOAD_FAILED, detail)
    }

    private fun giveUpOnWorker(reason: NeuralUnavailable, detail: String) {
        unavailable = NeuralBeam.Unavailable(reason, detail)
        state = NeuralState.UNAVAILABLE
        clearRemembered()
    }

    private fun releaseOnWorker(reason: String) {
        val wasLoaded = engine.isLoaded
        try {
            engine.releaseMemory()
        } catch (_: Throwable) {
            // A runtime that fails to close has nothing left that could be used.
        }
        clearRemembered()
        warmedUp = false
        modelBytes = 0L
        if (unavailable == null) state = NeuralState.NOT_LOADED
        if (wasLoaded) {
            releases++
            listener?.onEvent("released", reason, 0.0)
        }
    }

    private fun touchOnWorker(now: Long) {
        lastUseNanos = now
        if (idleCheckPending || config.idleReleaseMillis <= 0L) return
        scheduleIdleCheckOnWorker(config.idleReleaseMillis)
    }

    private fun scheduleIdleCheckOnWorker(delayMillis: Long) {
        idleCheckPending = true
        try {
            executor.schedule({ idleCheckOnWorker() }, delayMillis, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            idleCheckPending = false
        }
    }

    private fun idleCheckOnWorker() {
        idleCheckPending = false
        if (!engine.isLoaded) return
        val idleMillis = millis(lastUseNanos, nanoTime()).toLong()
        if (idleMillis >= config.idleReleaseMillis) {
            releaseOnWorker("idle")
        } else {
            scheduleIdleCheckOnWorker(config.idleReleaseMillis - idleMillis)
        }
    }

    private fun millis(from: Long, to: Long): Double = (to - from) / NANOS_PER_MILLI

    private fun growthSince(before: Long): Long {
        val now = nativeHeapBytes()
        val unknown = NeuralDeviceReport.UNKNOWN_BYTES
        return if (before == unknown || now == unknown) unknown else now - before
    }

    companion object {
        // Values of android.content.ComponentCallbacks2, repeated so that this class stays plain JVM.
        const val TRIM_MEMORY_RUNNING_LOW = 10
        const val TRIM_MEMORY_RUNNING_CRITICAL = 15
        const val TRIM_MEMORY_BACKGROUND = 40

        private const val NANOS_PER_MILLI = 1_000_000.0
        private const val LOAD_TIMES_KEPT = 32
        private const val SHUTDOWN_WAIT_SECONDS = 5L
    }
}

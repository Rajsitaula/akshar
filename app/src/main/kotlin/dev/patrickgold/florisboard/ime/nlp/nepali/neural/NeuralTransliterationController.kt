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
import org.akshar.linguistics.NeuralFallbackEngine
import org.akshar.linguistics.neural.LoadedNeuralModel
import org.akshar.linguistics.neural.NeuralHypothesis
import org.akshar.linguistics.neural.StepRuntimeNeuralEngine
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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

/**
 * Answer to one [NeuralTransliterationController.refine] request.
 *
 * @property value what the caller's work returned, or `null` when it did not run to its end: the
 *   request was stale, the model is unavailable, or the work failed.
 * @property cancelled a newer request, or the end of the input session, made this one stale.
 * @property unavailable why the model could not be used, when that is the reason.
 * @property waitMillis time between the request and the first call of the model: queueing behind
 *   another request and, for the first word, loading the model.
 * @property modelMillis time spent inside the model (beam search and scoring together).
 * @property beam the model's own spellings of the request, for the diagnostics.
 */
class NeuralRefinement<T>(
    val value: T?,
    val cancelled: Boolean,
    val unavailable: NeuralBeam.Unavailable?,
    val waitMillis: Double,
    val modelMillis: Double,
    val beam: List<NeuralHypothesis>,
)

/**
 * Rows that a ranker remembers on top of the controller's model: the result memory of the core's
 * `NeuralPrimaryCoordinator`. The controller forgets them together with its own state, so that one
 * call ends a session for both.
 */
interface NeuralRowMemory {
    /** Which ranker these rows come from, for the status line and the diagnostics. */
    val rankerName: String

    /** The input session ended: stop work in flight and keep nothing derived from its text. */
    fun endSession()

    /** Forget every remembered row. */
    fun clear()

    fun size(): Int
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
    /** The ranker that turns the model's answer into the row, or empty before the first typed word. */
    val ranker: String = "",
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
 *   process. Repeated load or inference failures do the same, and so do repeated failures of the
 *   ranker around the model ([rankerFailed]). The caller keeps its rule-based candidates in every
 *   one of these cases, and [status] says which one it was.
 * - **Survives a model that kills the process.** A crash inside the native runtime cannot be
 *   caught. The [NeuralLoadGuard] notices starts that ended with the process and stops loading the
 *   model after two of them in a row.
 *
 * - **Serves the ranker.** [rankingEngine] is the model as the core's ranking coordinator sees it,
 *   and [refine] runs the coordinator's second stage on the worker thread. Loading, failures,
 *   timings and the end of a session are handled here for both.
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
 * @param guard remembers across processes whether the model's last starts finished. Without one
 *   (tests, the benchmark) every start is allowed.
 */
class NeuralTransliterationController(
    private val load: () -> NeuralLoad,
    val config: NeuralControllerConfig = NeuralControllerConfig(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val listener: NeuralLifecycleListener? = null,
    private val nativeHeapBytes: () -> Long = { NeuralDeviceReport.UNKNOWN_BYTES },
    private val guard: NeuralLoadGuard? = null,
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

    /** A start is open in the [guard]: the model was loaded and has not run a word yet. */
    private var guardOpen = false

    private val rankerFailures = AtomicInteger()

    /** What the request that is running on the worker has used of the model so far. */
    private var meter: RequestMeter? = null

    /**
     * The model for a ranker (`NeuralPrimaryCoordinator`). Loading, searching and scoring are called
     * on the worker thread only, inside [refine]; the two generation calls may come from any thread.
     * A failure of the runtime is caught here: the ranker receives nothing and keeps the rule row.
     */
    val rankingEngine: NeuralFallbackEngine = WorkerEngine()

    /** The ranker's remembered rows, forgotten whenever this controller forgets. Set once, by the platform. */
    @Volatile
    var rowMemory: NeuralRowMemory? = null

    // Counts ended sessions and releases. A request that began before one of them and stored a row
    // while it happened is noticed by this number, and the row is forgotten again.
    @Volatile
    private var forgetEpoch = 0L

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
     * @param query lowercase Latin letters ([NeuralWordPolicy]).
     * @param token from [newRequest].
     * @param mayRemember `false` in a private session: the word is then neither stored nor looked up.
     */
    suspend fun beam(query: String, token: Long, mayRemember: Boolean): NeuralBeam {
        unavailable?.let { return it }
        if (mayRemember) {
            cached(query)?.let { return NeuralBeam.Ready(it, waitMillis = 0.0, inferenceMillis = 0.0) }
        }
        val answer = refine(token, mayRecord = mayRemember) {
            val model = rankingEngine
            when {
                !model.ensureLoaded() -> emptyList()
                // Loading may have taken long: a word that is stale by now is not searched.
                model.currentGeneration() != token -> emptyList()
                else -> model.beamSearch(query, config.beamWidth, config.maxResults, token)
            }
        }
        answer.unavailable?.let { return it }
        val pairs = answer.value
        if (answer.cancelled || pairs == null) return NeuralBeam.Cancelled
        val hypotheses = pairs.map { NeuralHypothesis(it.first, it.second) }
        if (mayRemember && hypotheses.isNotEmpty()) {
            // Checked again under the lock of the cache: [endSession] and [release] make the request
            // stale and clear the cache under the same lock, so nothing is stored after either.
            synchronized(cache) { if (engine.currentGeneration() == token) cache[query] = hypotheses }
        }
        return NeuralBeam.Ready(hypotheses, answer.waitMillis, answer.modelMillis)
    }

    /**
     * Runs [work] on the worker thread, where it may use [rankingEngine]: the second stage of the
     * ranking coordinator. The request is dropped unrun when [token] is stale by the time its turn
     * comes, and its result is dropped when it became stale while it ran. An exception of the
     * runtime or of [work] never reaches the caller: the answer then holds no value, and after
     * repeated failures the model is given up for the process.
     *
     * @param token from [newRequest].
     * @param mayRecord `false` in a private session: no duration of this request is kept.
     */
    suspend fun <T : Any> refine(token: Long, mayRecord: Boolean, work: () -> T): NeuralRefinement<T> {
        unavailable?.let { return noValue(cancelled = false, unavailable = it) }
        val asked = nanoTime()
        return try {
            withContext(dispatcher) { refineOnWorker(token, mayRecord, asked, work) }
        } catch (_: RejectedExecutionException) {
            noValue(cancelled = false, NeuralBeam.Unavailable(NeuralUnavailable.LOAD_FAILED, "worker stopped"))
        }
    }

    private fun <T : Any> refineOnWorker(
        token: Long,
        mayRecord: Boolean,
        asked: Long,
        work: () -> T,
    ): NeuralRefinement<T> {
        if (engine.currentGeneration() != token) return staleResult()
        val epoch = forgetEpoch
        val started = nanoTime()
        val used = RequestMeter()
        meter = used
        val value = try {
            work()
        } catch (t: Throwable) {
            used.failure = inferenceFailedOnWorker(t)
            null
        } finally {
            meter = null
        }
        // A session that ended while the work ran has cleared the ranker's rows, but the work may
        // have stored one after that. Nothing of an ended session is kept: forget again.
        if (forgetEpoch != epoch) rowMemory?.clear()
        used.failure?.let { return noValue(cancelled = false, unavailable = it) }
        // A stopped search returns nothing, and a result for a stale word is of no use to anyone.
        if (engine.currentGeneration() != token) return staleResult()
        val waited = millis(asked, if (used.calls > 0) used.firstCallNanos else started)
        val took = used.modelNanos / NANOS_PER_MILLI
        if (used.calls > 0) {
            inferences++
            if (mayRecord) {
                // Not in a private session: there not even a duration is kept.
                lastInferenceMillis = took
                inferenceTimes.add(took)
                waitTimes.add(waited)
            }
        }
        val beam = used.beam.map { NeuralHypothesis(it.first, it.second) }
        return NeuralRefinement(value, cancelled = false, unavailable = null, waited, took, beam)
    }

    private fun <T> noValue(cancelled: Boolean, unavailable: NeuralBeam.Unavailable?): NeuralRefinement<T> =
        NeuralRefinement(null, cancelled, unavailable, waitMillis = 0.0, modelMillis = 0.0, beam = emptyList())

    private fun <T> staleResult(): NeuralRefinement<T> {
        cancelled++
        return noValue(cancelled = true, unavailable = null)
    }

    /** One request's use of the model. Worker thread only. */
    private class RequestMeter {
        var calls = 0
        var firstCallNanos = 0L
        var modelNanos = 0L
        var beam: List<Pair<String, Double>> = emptyList()
        var failure: NeuralBeam.Unavailable? = null

        fun add(from: Long, to: Long) {
            if (calls == 0) firstCallNanos = from
            calls++
            modelNanos += to - from
        }
    }

    /** [rankingEngine]: the model behind this controller's loading, failure handling and timings. */
    private inner class WorkerEngine : NeuralFallbackEngine {
        override val isLoaded: Boolean get() = engine.isLoaded

        override fun ensureLoaded(): Boolean {
            if (ensureLoadedOnWorker()) return true
            val failure = lastFailure
            meter?.failure = unavailable ?: NeuralBeam.Unavailable(
                failure?.reason ?: NeuralUnavailable.LOAD_FAILED,
                failure?.detail ?: "the model could not be loaded",
            )
            return false
        }

        /** Asks the controller to close the model; it is closed on the worker thread. */
        override fun releaseMemory() = release("ranker")

        override fun estimatedMemoryBytes(): Long = engine.estimatedMemoryBytes()

        override fun cancelInFlight(): Long = engine.cancelInFlight()

        override fun currentGeneration(): Long = engine.currentGeneration()

        override fun beamSearch(
            roman: String,
            beamSize: Int,
            maxResults: Int,
            cancelGen: Long,
        ): List<Pair<String, Double>> {
            val started = nanoTime()
            val pairs = try {
                engine.beamSearch(roman, beamSize, maxResults, cancelGen)
            } catch (t: Throwable) {
                meter?.failure = inferenceFailedOnWorker(t)
                return emptyList()
            }
            val finished = nanoTime()
            meter?.let {
                it.add(started, finished)
                it.beam = pairs
            }
            if (pairs.isNotEmpty()) firstWordRanOnWorker()
            touchOnWorker(finished)
            return pairs
        }

        override fun scoreCandidates(roman: String, candidates: List<String>, cancelGen: Long): DoubleArray {
            val started = nanoTime()
            val scores = try {
                engine.scoreCandidates(roman, candidates, cancelGen)
            } catch (t: Throwable) {
                meter?.failure = inferenceFailedOnWorker(t)
                return DoubleArray(0)
            }
            val finished = nanoTime()
            meter?.add(started, finished)
            if (scores.isNotEmpty()) firstWordRanOnWorker()
            touchOnWorker(finished)
            return scores
        }

        override fun beamAndScore(
            roman: String,
            beamSize: Int,
            maxResults: Int,
            cancelGen: Long,
            candidatesToScore: (List<Pair<String, Double>>) -> List<String>,
        ): Pair<List<Pair<String, Double>>, DoubleArray> {
            val started = nanoTime()
            val result = try {
                engine.beamAndScore(roman, beamSize, maxResults, cancelGen, candidatesToScore)
            } catch (t: Throwable) {
                meter?.failure = inferenceFailedOnWorker(t)
                return emptyList<Pair<String, Double>>() to DoubleArray(0)
            }
            val finished = nanoTime()
            meter?.let {
                it.add(started, finished)
                it.beam = result.first
            }
            if (result.first.isNotEmpty() || result.second.isNotEmpty()) firstWordRanOnWorker()
            touchOnWorker(finished)
            return result
        }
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
                    val warm = engine.beamSearch(config.warmUpWord, config.beamWidth, 1, engine.currentGeneration())
                    if (warm.isNotEmpty()) firstWordRanOnWorker()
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
     * Runs a step of the neural path that is not on the worker thread and keeps its failure away
     * from the keyboard: whatever [work] throws is reported to [rankerFailed] and answered with
     * `null`, and the caller goes on with the rule engine. Cancellation of the caller's coroutine
     * passes through untouched.
     */
    inline fun <T : Any> guarded(step: String, work: () -> T?): T? = try {
        work()
    } catch (t: Throwable) {
        if (t is java.util.concurrent.CancellationException) throw t
        rankerFailed(step, t)
        null
    }

    /**
     * A step of the ranker outside the worker thread failed: building the ranker, the row of its
     * first stage, or turning a ranked row into the row on screen. The caller types this word with
     * the rule engine. After [NeuralControllerConfig.maxInferenceFailures] such failures the model
     * is given up for the process, so that typing stops paying for a ranker that does not work and
     * the developer tools say why. Returns at once; any thread; never throws.
     *
     * @param step which step failed, for the status text. Never typed text.
     */
    fun rankerFailed(step: String, cause: Throwable) {
        val detail = "ranker failed ($step): ${cause.javaClass.simpleName}"
        notify("ranker-failed", detail, 0.0)
        if (rankerFailures.incrementAndGet() < config.maxInferenceFailures) return
        post {
            if (unavailable == null) {
                releaseOnWorker(detail)
                giveUpOnWorker(NeuralUnavailable.RANKER_FAILED, detail)
            }
        }
    }

    /**
     * The user switched the setting off and on again: a model that was given up because its starts
     * ended with the process ([NeuralUnavailable.UNSTABLE]) gets another try. Every other reason
     * stays for the process. Returns at once; any thread.
     */
    fun retryUnstable() {
        try {
            guard?.reset()
        } catch (_: Throwable) {
            // The guard never stands in the way.
        }
        post {
            if (unavailable?.reason == NeuralUnavailable.UNSTABLE) {
                unavailable = null
                failedLoadsInARow = 0
                state = NeuralState.NOT_LOADED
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

    /** Forgets every remembered spelling and every row the ranker remembers. Any thread. */
    fun clearRemembered() {
        synchronized(cache) { cache.clear() }
        rowMemory?.clear()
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
            forgetEpoch++
        }
        rowMemory?.endSession()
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
            cachedWords = synchronized(cache) { cache.size } + (rowMemory?.size() ?: 0),
            modelBytes = modelBytes,
            sessionsEnded = sessionsEnded,
            firstLoadMillis = firstLoadMillis,
            loadTimes = loadTimes.summary(),
            inferenceTimes = inferenceTimes.summary(),
            waitTimes = waitTimes.summary(),
            nativeHeapGrowthOnLoadBytes = nativeHeapGrowthOnLoad,
            nativeHeapGrowthWarmBytes = nativeHeapGrowthWarm,
            ranker = rowMemory?.rankerName.orEmpty(),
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
        if (!enterGuardOnWorker()) {
            val detail = "the last starts of the model ended with the keyboard process; not loaded again " +
                "until the app is updated or the setting is switched off and on"
            giveUpOnWorker(NeuralUnavailable.UNSTABLE, detail)
            notify("load-refused", "${NeuralUnavailable.UNSTABLE}: $detail", 0.0)
            return false
        }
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
            notify("loaded", "", took)
            return true
        }
        // The load failed and the process is still here: not the kind of start the guard counts.
        leaveGuardOnWorker(ranAWord = false)
        failedLoadsInARow++
        val failure = lastFailure
            ?: NeuralLoad.Failed(NeuralUnavailable.LOAD_FAILED, "the loader returned nothing", permanent = false)
        if (failure.permanent || failedLoadsInARow >= config.maxLoadAttempts) {
            giveUpOnWorker(failure.reason, failure.detail)
        } else {
            state = NeuralState.NOT_LOADED
        }
        notify("load-failed", "${failure.reason}: ${failure.detail}", took)
        return false
    }

    private fun enterGuardOnWorker(): Boolean {
        val allowed = try {
            guard?.enter() ?: return true
        } catch (_: Throwable) {
            // A guard that fails protects nothing and forbids nothing.
            return true
        }
        guardOpen = allowed
        return allowed
    }

    private fun leaveGuardOnWorker(ranAWord: Boolean) {
        if (!guardOpen) return
        guardOpen = false
        try {
            if (ranAWord) guard?.finished() else guard?.abandoned()
        } catch (_: Throwable) {
            // See enterGuardOnWorker.
        }
    }

    /** The model returned an answer after its load: this start is over, and it went well. */
    private fun firstWordRanOnWorker() = leaveGuardOnWorker(ranAWord = true)

    private fun notify(event: String, detail: String, millis: Double) {
        try {
            listener?.onEvent(event, detail, millis)
        } catch (_: Throwable) {
            // The listener writes diagnostics. Its failure must not reach the model or the typing.
        }
    }

    private fun inferenceFailedOnWorker(t: Throwable): NeuralBeam.Unavailable {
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
        // Closed before it ran a word, by a caught failure or a release: no crash, nothing to count.
        leaveGuardOnWorker(ranAWord = false)
        warmedUp = false
        modelBytes = 0L
        if (unavailable == null) state = NeuralState.NOT_LOADED
        if (wasLoaded) {
            releases++
            notify("released", reason, 0.0)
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

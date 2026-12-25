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

import java.io.File

/**
 * Keeps the keyboard alive on a device where the model takes the whole process down.
 *
 * Every failure the Java side can see is caught and ends in the rule engine. One kind cannot be
 * caught: a crash inside the native runtime (an instruction the processor does not have, a fault
 * in the library, memory the system refuses) kills the process at once. Without this guard the
 * keyboard would then load the model again at its next start, die again, and the user could not
 * type at all.
 *
 * The controller calls [enter] before it loads the model and [finished] after the model has run its
 * first word. A start that never reaches [finished] and never reports [abandoned] ended with the
 * process: it is counted when the next process asks. After [DEFAULT_LIMIT] such starts in a row
 * [enter] answers `false`, the model is not loaded any more and the keyboard types with its rule
 * engine. One finished start forgets the count.
 */
interface NeuralLoadGuard {
    /** Before a load, on the worker thread. `false`: the model must not be loaded on this device. */
    fun enter(): Boolean

    /** The model was loaded and ran a word, and the process is still here. */
    fun finished()

    /** The start ended without a word and without a crash: a caught failure, or a release. */
    fun abandoned()

    /** The user asks for another try (the setting was switched off and on), or the app was updated. */
    fun reset()

    /** For the developer tools: how many starts in a row did not finish. */
    fun unfinishedStarts(): Int
}

/**
 * [NeuralLoadGuard] in one small file of the app's private storage that is never backed up.
 *
 * The file holds four numbers and nothing else: a format version, the version code of the app
 * that wrote it, the count of unfinished starts and whether a start is open. Nothing typed, no
 * time and no identifier. A file of another app version is ignored, so an update that brings
 * another runtime or model starts from zero. If the file cannot be read or written the guard
 * allows the load: it protects where it can and never stands in the way.
 *
 * @param file the state file; its folder is created when needed.
 * @param appVersion version code of the running app.
 * @param limit unfinished starts in a row after which the model is not loaded any more.
 */
class NeuralStartGuard(
    private val file: File,
    private val appVersion: Long,
    private val limit: Int = DEFAULT_LIMIT,
) : NeuralLoadGuard {
    private var known = false
    private var unfinished = 0
    private var open = false

    @Synchronized
    override fun enter(): Boolean {
        readOnce()
        if (unfinished >= limit) return false
        open = true
        write()
        return true
    }

    @Synchronized
    override fun finished() {
        if (!open) return
        open = false
        unfinished = 0
        write()
    }

    @Synchronized
    override fun abandoned() {
        if (!open) return
        open = false
        write()
    }

    @Synchronized
    override fun reset() {
        readOnce()
        if (unfinished == 0) return
        unfinished = 0
        write()
    }

    @Synchronized
    override fun unfinishedStarts(): Int {
        readOnce()
        return unfinished
    }

    /** What an earlier process left behind. Read once: afterwards this object is the truth. */
    private fun readOnce() {
        if (known) return
        known = true
        val numbers = try {
            if (file.isFile) file.readText(Charsets.US_ASCII).trim().split(' ').map { it.toLong() } else null
        } catch (_: Throwable) {
            null
        }
        if (numbers == null || numbers.size != FIELDS || numbers[0] != FORMAT || numbers[1] != appVersion) return
        val counted = numbers[2].coerceIn(0L, limit.toLong()).toInt()
        val leftOpen = numbers[3] == 1L
        // A start that was still open when its process ended did not finish.
        unfinished = if (leftOpen) (counted + 1).coerceAtMost(limit) else counted
        if (leftOpen) write()
    }

    private fun write() {
        try {
            file.parentFile?.mkdirs()
            file.writeText("$FORMAT $appVersion $unfinished ${if (open) 1 else 0}\n", Charsets.US_ASCII)
        } catch (_: Throwable) {
            // No storage: the guard cannot remember, and the model is used as if there were no guard.
        }
    }

    companion object {
        /** Two starts in a row that ended with the process: the third does not load the model. */
        const val DEFAULT_LIMIT = 2

        /** Name of the state file under the app's no-backup folder. */
        const val FILE_NAME = "neural-transliteration-start-guard"

        private const val FORMAT = 1L
        private const val FIELDS = 4
    }
}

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

package dev.patrickgold.florisboard.ime.nlp.personalization

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.akshar.linguistics.UserLexiconOverlay
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.coroutineContext

/**
 * On-device file persistence store for Akshar's learned personalization state.
 *
 * Owns `learned-v1.tsv` inside [directory] (in production `context.noBackupFilesDir/personalization/`),
 * outside every Android backup and device-transfer include rule.
 *
 * Design guarantees:
 * - Pure JVM over plain [File], [CoroutineDispatcher], clock, and [ErrorCode] callback so unit
 *   tests run cleanly without Android framework stubs or Robolectric.
 * - Single-writer serialized file I/O on [ioDispatcher] guarded by [ioMutex]; zero disk I/O on the
 *   caller thread.
 * - Atomic writes: write `learned-v1.tsv.tmp`, flush and `fd.sync()`, then replace `learned-v1.tsv`
 *   via `Files.move(..., REPLACE_EXISTING, ATOMIC_MOVE)` with `renameTo` fallback.
 * - Coalesced writes: [markDirty] schedules a single write [debounceMs] later; repeated calls
 *   within that window do not add extra writes, and identical exported content is never rewritten.
 * - Switchable: when [isEnabled] returns `false`, nothing is read or written, and switching from
 *   enabled to disabled cancels pending writes without deleting the file.
 * - Zero vocabulary logging: errors are reported strictly as closed [ErrorCode] values.
 * - With [persistUsageHistory] `false` (the keyboard's setting) the counts of typed words are never
 *   written: the file then holds only what the user did on purpose, that is the candidates picked
 *   for Romanized input, undone corrections and removed suggestions.
 */
class PersonalizationStore(
    private val directory: File,
    private val overlay: UserLexiconOverlay,
    private val isEnabled: () -> Boolean,
    private val readLastDecayEpochDay: () -> Long,
    private val writeLastDecayEpochDay: suspend (Long) -> Unit,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val epochDayProvider: () -> Long = { System.currentTimeMillis() / MILLIS_PER_DAY },
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val onError: (ErrorCode) -> Unit = {},
    private val fileReader: (File, Long) -> ByteArray? = { file, limit -> defaultReadBoundedBytes(file, limit) },
    private val fileWriter: (File, ByteArray) -> Unit = { file, bytes -> defaultWriteTempAndSync(file, bytes) },
    private val atomicMover: (File, File) -> Unit = { temp, target -> defaultAtomicMove(temp, target) },
    private val persistUsageHistory: Boolean = true,
) : Closeable {

    enum class ErrorCode {
        FILE_TOO_LARGE,
        INVALID_HEADER,
        READ_FAILED,
        WRITE_FAILED,
        RENAME_FAILED,
        DELETE_FAILED,
    }

    companion object {
        const val DIRECTORY_NAME: String = "personalization"
        const val FILE_NAME: String = "learned-v1.tsv"
        const val TEMP_FILE_NAME: String = "learned-v1.tsv.tmp"
        const val DEFAULT_DEBOUNCE_MS: Long = 2_000L
        const val MAX_FILE_BYTES: Long = 2L * 1024L * 1024L

        private const val MILLIS_PER_DAY: Long = 86_400_000L
        private val EMPTY_TSV: String = UserLexiconOverlay.TSV_HEADER + "\n"
        private val EXPECTED_HEADER_BYTES: ByteArray = UserLexiconOverlay.TSV_HEADER.toByteArray(Charsets.UTF_8)

        internal fun defaultReadBoundedBytes(file: File, maxBytes: Long): ByteArray? {
            if (!file.isFile) {
                throw IOException("Learned state path is not a regular file")
            }
            val declaredLength = file.length()
            if (declaredLength > maxBytes) {
                return null
            }
            val initialCapacity = declaredLength
                .coerceAtLeast(0L)
                .coerceAtMost(maxBytes.coerceAtMost(Int.MAX_VALUE.toLong()))
                .toInt()
            FileInputStream(file).use { input ->
                val out = ByteArrayOutputStream(initialCapacity)
                val buffer = ByteArray(8_192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        return null
                    }
                    out.write(buffer, 0, read)
                }
                return out.toByteArray()
            }
        }

        internal fun defaultWriteTempAndSync(tempFile: File, bytes: ByteArray) {
            FileOutputStream(tempFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
        }

        internal fun defaultAtomicMove(tempFile: File, targetFile: File) {
            val movedAtomically = try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                true
            } catch (_: Exception) {
                false
            }
            if (!movedAtomically && !tempFile.renameTo(targetFile)) {
                throw IOException("Failed to atomically move temp file")
            }
        }

        private fun hasExpectedHeader(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            var offset = 0
            if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
            ) {
                offset = 3
            }
            var lineEnd = offset
            while (lineEnd < bytes.size && bytes[lineEnd] != '\n'.code.toByte()) {
                lineEnd++
            }
            var trimmedEnd = lineEnd
            if (trimmedEnd > offset && bytes[trimmedEnd - 1] == '\r'.code.toByte()) {
                trimmedEnd--
            }
            while (offset < trimmedEnd && bytes[offset] == ' '.code.toByte()) offset++
            while (trimmedEnd > offset && bytes[trimmedEnd - 1] == ' '.code.toByte()) trimmedEnd--
            if (trimmedEnd - offset != EXPECTED_HEADER_BYTES.size) return false
            for (i in EXPECTED_HEADER_BYTES.indices) {
                if (bytes[offset + i] != EXPECTED_HEADER_BYTES[i]) return false
            }
            return true
        }

        private fun decodeStrictUtf8(bytes: ByteArray): String {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }
    }

    val dataFile: File = File(directory, FILE_NAME)
    val tempFile: File = File(directory, TEMP_FILE_NAME)

    private val stateLock = Any()
    private val ioMutex = Mutex()

    private var pendingWriteJob: Job? = null
    private var activeFlushJob: Job? = null
    private var writeGeneration: Long = 0L

    private var lastMarkedSnapshot: UserLexiconOverlay.Snapshot? = null

    private var hasLoadedOnce: Boolean = false
    private var lastWrittenTsv: String? = null

    /**
     * Handles changes to the `personalization.enabled` preference.
     *
     * When `enabled` becomes `false`, pending writes are cancelled without deleting existing data.
     * When `enabled` becomes `true`, learned state is loaded once on [ioDispatcher].
     */
    fun onEnabledChanged(enabled: Boolean): Job? {
        if (!enabled) {
            synchronized(stateLock) {
                writeGeneration++
                pendingWriteJob?.cancel()
                pendingWriteJob = null
                activeFlushJob?.cancel()
                activeFlushJob = null
            }
            return null
        }
        return loadIfEnabled()
    }

    /**
     * Loads persisted learned state on [ioDispatcher] at most once, only when [isEnabled] is
     * `true`. Deletes any leftover temp file, validates the header and size limit, merges the
     * learned rows into [overlay], and runs daily decay and cap eviction at most once per day.
     */
    fun loadIfEnabled(): Job? {
        if (!isEnabled()) return null
        val generation = currentWriteGeneration()
        return scope.launch(ioDispatcher) {
            ioMutex.withLock {
                loadInternalLocked(allowMaintenanceWrite = true, expectedGeneration = generation)
            }
        }
    }

    /**
     * Schedules one coalesced write [debounceMs] from now when personalization is enabled.
     * Additional calls during the pending window do not add extra writes.
     */
    fun markDirty() {
        if (!isEnabled()) return
        synchronized(stateLock) {
            // Without the counts of typed words in the file, a call after which nothing that is
            // written has changed schedules nothing: typing ordinary words costs one comparison.
            val now = overlay.snapshot
            if (!persistUsageHistory && lastMarkedSnapshot?.hasSameChoicesAs(now) == true) return
            lastMarkedSnapshot = now
            if (pendingWriteJob?.isActive == true) return
            val gen = writeGeneration
            pendingWriteJob = scope.launch(ioDispatcher) {
                delay(debounceMs)
                val thisJob = coroutineContext[Job]
                synchronized(stateLock) {
                    if (pendingWriteJob === thisJob) {
                        pendingWriteJob = null
                    }
                }
                ioMutex.withLock {
                    writeInternalLocked(gen)
                }
            }
        }
    }

    /**
     * Cancels any delayed write timer and flushes the current learned state immediately on
     * [ioDispatcher] without blocking the caller thread. No-op when disabled or unchanged.
     */
    fun flushNow(): Job? {
        if (!isEnabled()) return null
        return synchronized(stateLock) {
            pendingWriteJob?.cancel()
            pendingWriteJob = null
            val gen = writeGeneration
            scope.launch(ioDispatcher) {
                ioMutex.withLock {
                    writeInternalLocked(gen)
                }
            }.also { activeFlushJob = it }
        }
    }

    /**
     * Cancels pending writes, clears learned history in [overlay] synchronously, and deletes both
     * `learned-v1.tsv` and `learned-v1.tsv.tmp` on [ioDispatcher]. Pending writes cancelled by
     * this call can never recreate the deleted files, and a load that is still running does not
     * bring the cleared choices back. Suggestions the user removed stay removed: when there are
     * any and saving is on, a new file with only those is written.
     */
    fun clearLearnedData(): Job {
        val postClearTsv: String
        synchronized(stateLock) {
            writeGeneration++
            pendingWriteJob?.cancel()
            pendingWriteJob = null
            activeFlushJob?.cancel()
            activeFlushJob = null
            overlay.clearLearnedHistory()
            postClearTsv = exportState()
        }
        return scope.launch(ioDispatcher) {
            ioMutex.withLock {
                deleteFileIfExists(tempFile)
                deleteFileIfExists(dataFile)
                hasLoadedOnce = true
                lastWrittenTsv = EMPTY_TSV
                // Removed suggestions are not learned history: they stay, also after a restart.
                if (isEnabled() && postClearTsv != EMPTY_TSV) {
                    writeTsvToDiskLocked(postClearTsv)
                }
            }
        }
    }

    override fun close() {
        synchronized(stateLock) {
            writeGeneration++
            pendingWriteJob?.cancel()
            pendingWriteJob = null
            activeFlushJob?.cancel()
            activeFlushJob = null
        }
        scope.cancel()
    }

    /** What is written: the learned state, without the counts of typed words unless they are kept. */
    private fun exportState(): String = overlay.exportLearnedStateTsv(includeUsageHistory = persistUsageHistory)

    private fun currentWriteGeneration(): Long = synchronized(stateLock) { writeGeneration }

    private suspend fun loadInternalLocked(allowMaintenanceWrite: Boolean, expectedGeneration: Long) {
        if (hasLoadedOnce || !isEnabled()) return

        deleteFileIfExists(tempFile)

        if (!dataFile.exists()) {
            hasLoadedOnce = true
            lastWrittenTsv = EMPTY_TSV
            val changed = runDailyMaintenanceIfDue()
            if (changed && allowMaintenanceWrite) {
                writeTsvToDiskLocked(exportState())
            }
            return
        }

        val bytes = try {
            fileReader(dataFile, maxFileBytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            handleDamagedFileLocked(ErrorCode.READ_FAILED)
            return
        }

        if (bytes == null) {
            handleDamagedFileLocked(ErrorCode.FILE_TOO_LARGE)
            return
        }

        if (!hasExpectedHeader(bytes)) {
            handleDamagedFileLocked(ErrorCode.INVALID_HEADER)
            return
        }

        val text = try {
            decodeStrictUtf8(bytes)
        } catch (_: CharacterCodingException) {
            handleDamagedFileLocked(ErrorCode.READ_FAILED)
            return
        }

        // Cleared or switched off since the load was asked for: what was read is no longer wanted.
        val imported = synchronized(stateLock) {
            (writeGeneration == expectedGeneration).also { if (it) overlay.importLearnedStateTsv(text) }
        }
        if (!imported) return
        hasLoadedOnce = true
        lastWrittenTsv = text

        val changed = runDailyMaintenanceIfDue()
        if (changed && allowMaintenanceWrite && isEnabled()) {
            writeTsvToDiskLocked(exportState())
        }
    }

    private fun handleDamagedFileLocked(code: ErrorCode) {
        deleteFileIfExists(dataFile)
        overlay.clearLearnedHistory()
        hasLoadedOnce = true
        lastWrittenTsv = EMPTY_TSV
        onError(code)
    }

    private suspend fun runDailyMaintenanceIfDue(): Boolean {
        val today = epochDayProvider()
        val lastDecayDay = readLastDecayEpochDay()
        if (today <= 0L || today <= lastDecayDay) return false
        val decayed = overlay.applyDecay(today)
        val evicted = overlay.evictLearnedOverCap(today)
        try {
            writeLastDecayEpochDay(today)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Non-fatal: daily maintenance timestamp will retry on next startup.
        }
        return decayed || evicted
    }

    private suspend fun writeInternalLocked(expectedGeneration: Long) {
        if (!isEnabled()) return
        if (expectedGeneration != currentWriteGeneration()) return
        if (!hasLoadedOnce) {
            loadInternalLocked(allowMaintenanceWrite = false, expectedGeneration = expectedGeneration)
            if (!isEnabled() || expectedGeneration != currentWriteGeneration()) return
        }
        val exported = exportState()
        if (exported == lastWrittenTsv) return
        if (exported == EMPTY_TSV && !dataFile.exists()) {
            lastWrittenTsv = EMPTY_TSV
            return
        }
        writeTsvToDiskLocked(exported)
    }

    private fun writeTsvToDiskLocked(tsv: String) {
        val bytes = tsv.toByteArray(Charsets.UTF_8)
        try {
            if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
                onError(ErrorCode.WRITE_FAILED)
                return
            }
            fileWriter(tempFile, bytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            deleteFileIfExists(tempFile)
            onError(ErrorCode.WRITE_FAILED)
            return
        }

        try {
            atomicMover(tempFile, dataFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            deleteFileIfExists(tempFile)
            onError(ErrorCode.RENAME_FAILED)
            return
        }

        lastWrittenTsv = tsv
    }

    private fun deleteFileIfExists(file: File) {
        if (!file.exists()) return
        val deleted = try {
            if (file.isDirectory) file.deleteRecursively() else file.delete()
        } catch (_: Exception) {
            false
        }
        if (!deleted && file.exists()) {
            onError(ErrorCode.DELETE_FAILED)
        }
    }
}

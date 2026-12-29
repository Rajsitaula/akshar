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

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.akshar.linguistics.UserLexiconOverlay
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PersonalizationStoreTest {

    /**
     * The scope the store works in. Not the test's `backgroundScope`: `advanceUntilIdle()` does not
     * run work that only a background scope is waiting for, so the store would never write.
     */
    private fun storeScope(dispatcher: CoroutineDispatcher) = CoroutineScope(SupervisorJob() + dispatcher)

    private inline fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("akshar-personalization-store-test-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `round trip persists learned state and restores alongside existing explicit words`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            val dispatcher = StandardTestDispatcher(testScheduler)
            var lastDecayDay = 20_500L
            val errors = mutableListOf<PersonalizationStore.ErrorCode>()

            val overlay1 = UserLexiconOverlay().apply {
                addWord("म्यानुअलस्रोत", frequency = 500, localeTag = "ne")
                addShortcut("src", "source-only")
                addLearnedWord(
                    word = "नमुनाशब्द",
                    frequency = 180,
                    localeTag = "ne",
                    confirmCount = 5,
                    lastUsedEpochDay = 20_495L,
                )
                addLearnedWord(
                    word = "pokhareli",
                    frequency = 140,
                    localeTag = "en",
                    confirmCount = 3,
                    lastUsedEpochDay = 20_498L,
                )
                recordCommittedWord("नेपाल", isPrivateSession = false)
                recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_499L)
                recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_500L)
                recordRejection("teh", "the", isPrivateSession = false)
                blockWord("निषेधित")
            }

            val store1 = PersonalizationStore(
                directory = storeDir,
                overlay = overlay1,
                isEnabled = { true },
                readLastDecayEpochDay = { lastDecayDay },
                writeLastDecayEpochDay = { lastDecayDay = it },
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { errors.add(it) },
            )

            store1.flushNow()
            advanceUntilIdle()

            assertTrue(store1.dataFile.isFile, "Expected learned-v1.tsv to be written")
            assertFalse(store1.tempFile.exists(), "Atomic rename must leave no temp file behind")
            assertTrue(errors.isEmpty(), "Unexpected errors: $errors")

            val overlay2 = UserLexiconOverlay().apply {
                addWord("हिमाली", frequency = 700, localeTag = "ne")
                addShortcut("नम", "नमस्ते")
            }
            val store2 = PersonalizationStore(
                directory = storeDir,
                overlay = overlay2,
                isEnabled = { true },
                readLastDecayEpochDay = { lastDecayDay },
                writeLastDecayEpochDay = { lastDecayDay = it },
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { errors.add(it) },
            )

            store2.loadIfEnabled()
            advanceUntilIdle()

            assertTrue(errors.isEmpty(), "Unexpected load errors: $errors")
            // Existing explicit words and shortcuts in overlay2 are preserved; source explicit data is absent.
            assertEquals(700, overlay2.personalWord("हिमाली")?.frequency)
            assertTrue(overlay2.personalWord("हिमाली")?.isExplicit == true)
            assertEquals("नमस्ते", overlay2.expansionFor("नम"))
            assertFalse(overlay2.isPersonalWord("म्यानुअलस्रोत"))
            assertEquals(null, overlay2.expansionFor("src"))

            // Restored learned state matches exactly.
            val restoredNe = overlay2.personalWord("नमुनाशब्द")
            assertNotNull(restoredNe)
            assertFalse(restoredNe.isExplicit)
            assertEquals(180, restoredNe.frequency)
            assertEquals(5, restoredNe.confirmCount)
            assertEquals(20_495L, restoredNe.lastUsedEpochDay)
            assertEquals(140, overlay2.personalWord("pokhareli")?.frequency)
            assertTrue(overlay2.wordUsageBoost("नेपाल") > 0.0)
            assertEquals(2, overlay2.romanizedPreferences("kathmandu").single().acceptCount)
            assertEquals(1, overlay2.rejectionCount("teh", "the"))
            assertTrue(overlay2.isBlocked("निषेधित"))
        }
    }

    @Test
    fun `atomic write leaves no temp file keeps old file on failure and cleans leftover temp`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            val dispatcher = StandardTestDispatcher(testScheduler)
            var failNextWrite = false
            val errors = mutableListOf<PersonalizationStore.ErrorCode>()
            val overlay = UserLexiconOverlay()

            val store = PersonalizationStore(
                directory = storeDir,
                overlay = overlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { errors.add(it) },
                fileWriter = { file, bytes ->
                    if (failNextWrite) {
                        // Simulate a partial write failing before rename.
                        file.writeBytes(bytes.copyOf(minOf(bytes.size, 8)))
                        throw IOException("simulated disk full")
                    }
                    PersonalizationStore.defaultWriteTempAndSync(file, bytes)
                },
            )

            overlay.addLearnedWord(
                word = "पहिलोशब्द",
                frequency = 150,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.flushNow()
            advanceUntilIdle()

            assertTrue(store.dataFile.isFile)
            assertFalse(store.tempFile.exists())
            val originalContent = store.dataFile.readText(Charsets.UTF_8)
            assertTrue("पहिलोशब्द" in originalContent)

            // Trigger a failing write before rename: old file must remain untouched and temp file deleted.
            failNextWrite = true
            overlay.addLearnedWord(
                word = "दोस्रोशब्द",
                frequency = 160,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.flushNow()
            advanceUntilIdle()

            assertEquals(listOf(PersonalizationStore.ErrorCode.WRITE_FAILED), errors)
            assertEquals(originalContent, store.dataFile.readText(Charsets.UTF_8))
            assertFalse(store.tempFile.exists(), "Partial temp file must be removed on write failure")

            // Leftover temp file from a crash is deleted on startup load without harming the real file.
            store.tempFile.writeText("stale temp garbage", Charsets.UTF_8)
            assertTrue(store.tempFile.exists())

            val freshOverlay = UserLexiconOverlay()
            val loader = PersonalizationStore(
                directory = storeDir,
                overlay = freshOverlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { errors.add(it) },
            )
            loader.loadIfEnabled()
            advanceUntilIdle()

            assertFalse(loader.tempFile.exists(), "Leftover temp file must be deleted on load")
            assertTrue(freshOverlay.isPersonalWord("पहिलोशब्द"))
            assertEquals(1, errors.size)

            // Rename failure also keeps the old file intact, removes temp file, and reports RENAME_FAILED.
            val renameErrors = mutableListOf<PersonalizationStore.ErrorCode>()
            val renameOverlay = UserLexiconOverlay().apply {
                addLearnedWord(
                    word = "तेस्रोशब्द",
                    frequency = 170,
                    localeTag = "ne",
                    confirmCount = 3,
                    lastUsedEpochDay = 20_500L,
                )
            }
            val renameFailingStore = PersonalizationStore(
                directory = storeDir,
                overlay = renameOverlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { renameErrors.add(it) },
                atomicMover = { _, _ -> throw IOException("simulated rename failure") },
            )
            renameFailingStore.flushNow()
            advanceUntilIdle()

            assertEquals(listOf(PersonalizationStore.ErrorCode.RENAME_FAILED), renameErrors)
            assertEquals(originalContent, renameFailingStore.dataFile.readText(Charsets.UTF_8))
            assertFalse(renameFailingStore.tempFile.exists())
        }
    }

    @Test
    fun `oversize garbage and unreadable files are deleted and reported by error code`() = runTest {
        withTempDir { root ->
            val dispatcher = StandardTestDispatcher(testScheduler)

            // 1. Oversize file (> 2 MB).
            val oversizeDir = File(root, "oversize")
            oversizeDir.mkdirs()
            val oversizeFile = File(oversizeDir, PersonalizationStore.FILE_NAME)
            val overTwoMb = ByteArray(PersonalizationStore.MAX_FILE_BYTES.toInt() + 16) { 'a'.code.toByte() }
            oversizeFile.writeBytes(overTwoMb)

            val oversizeErrors = mutableListOf<PersonalizationStore.ErrorCode>()
            val oversizeOverlay = UserLexiconOverlay()
            val oversizeStore = PersonalizationStore(
                directory = oversizeDir,
                overlay = oversizeOverlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { oversizeErrors.add(it) },
            )
            oversizeStore.loadIfEnabled()
            advanceUntilIdle()

            assertFalse(oversizeFile.exists(), "Oversize file must be deleted")
            assertEquals(listOf(PersonalizationStore.ErrorCode.FILE_TOO_LARGE), oversizeErrors)
            assertTrue(oversizeOverlay.snapshot.isEmpty)

            // 2. Garbage file without expected header.
            val garbageDir = File(root, "garbage")
            garbageDir.mkdirs()
            val garbageFile = File(garbageDir, PersonalizationStore.FILE_NAME)
            garbageFile.writeText("not-a-valid-header\nlearned\tनमुनाशब्द\t180\tne\t3\t10\n", Charsets.UTF_8)

            val garbageErrors = mutableListOf<PersonalizationStore.ErrorCode>()
            val garbageOverlay = UserLexiconOverlay()
            val garbageStore = PersonalizationStore(
                directory = garbageDir,
                overlay = garbageOverlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { garbageErrors.add(it) },
            )
            garbageStore.loadIfEnabled()
            advanceUntilIdle()

            assertFalse(garbageFile.exists(), "Garbage file must be deleted")
            assertEquals(listOf(PersonalizationStore.ErrorCode.INVALID_HEADER), garbageErrors)
            assertTrue(garbageOverlay.snapshot.isEmpty)

            // 3. Unreadable path (directory where regular file is expected).
            val unreadableDir = File(root, "unreadable")
            unreadableDir.mkdirs()
            val unreadablePath = File(unreadableDir, PersonalizationStore.FILE_NAME)
            unreadablePath.mkdirs()

            val unreadableErrors = mutableListOf<PersonalizationStore.ErrorCode>()
            val unreadableOverlay = UserLexiconOverlay()
            val unreadableStore = PersonalizationStore(
                directory = unreadableDir,
                overlay = unreadableOverlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { unreadableErrors.add(it) },
            )
            unreadableStore.loadIfEnabled()
            advanceUntilIdle()

            assertFalse(unreadablePath.exists(), "Unreadable path must be deleted")
            assertEquals(listOf(PersonalizationStore.ErrorCode.READ_FAILED), unreadableErrors)
            assertTrue(unreadableOverlay.snapshot.isEmpty)

            // 4. Valid header followed by invalid UTF-8 bytes is deleted and reported as READ_FAILED.
            val badUtf8Dir = File(root, "bad_utf8")
            badUtf8Dir.mkdirs()
            val badUtf8File = File(badUtf8Dir, PersonalizationStore.FILE_NAME)
            val badBytes = (UserLexiconOverlay.TSV_HEADER + "\n").toByteArray(Charsets.UTF_8) +
                byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            badUtf8File.writeBytes(badBytes)

            val badUtf8Errors = mutableListOf<PersonalizationStore.ErrorCode>()
            val badUtf8Overlay = UserLexiconOverlay()
            val badUtf8Store = PersonalizationStore(
                directory = badUtf8Dir,
                overlay = badUtf8Overlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                onError = { badUtf8Errors.add(it) },
            )
            badUtf8Store.loadIfEnabled()
            advanceUntilIdle()

            assertFalse(badUtf8File.exists(), "Corrupt UTF-8 file must be deleted")
            assertEquals(listOf(PersonalizationStore.ErrorCode.READ_FAILED), badUtf8Errors)
            assertTrue(badUtf8Overlay.snapshot.isEmpty)
        }
    }

    @Test
    fun `clearLearnedData deletes both files clears learned state and cancels pending writes`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val overlay = UserLexiconOverlay().apply {
                addWord("हिमाली", frequency = 500, localeTag = "ne")
                addLearnedWord(
                    word = "नमुनाशब्द",
                    frequency = 180,
                    localeTag = "ne",
                    confirmCount = 4,
                    lastUsedEpochDay = 20_500L,
                )
                recordCommittedWord("नेपाल", isPrivateSession = false)
                recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_500L)
            }

            val store = PersonalizationStore(
                directory = storeDir,
                overlay = overlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
            )

            store.flushNow()
            advanceUntilIdle()
            assertTrue(store.dataFile.isFile)

            // Plant a temp file and schedule a pending debounced write right before clearing.
            store.tempFile.writeText("temp", Charsets.UTF_8)
            overlay.recordCommittedWord("काठमाडौं", isPrivateSession = false)
            store.markDirty()

            store.clearLearnedData()
            advanceTimeBy(10_000L)
            advanceUntilIdle()

            assertFalse(store.dataFile.exists(), "clearLearnedData must delete learned-v1.tsv")
            assertFalse(store.tempFile.exists(), "clearLearnedData must delete learned-v1.tsv.tmp")
            assertTrue(overlay.isPersonalWord("हिमाली"), "Explicit word must remain intact")
            assertFalse(overlay.isPersonalWord("नमुनाशब्द"))
            assertEquals(0.0, overlay.wordUsageBoost("नेपाल"))
            assertTrue(overlay.romanizedPreferences("kathmandu").isEmpty())

            // A follow-up lifecycle flush without new learning must not recreate the deleted file.
            store.flushNow()
            advanceUntilIdle()
            assertFalse(store.dataFile.exists())
        }
    }

    private fun choiceStore(
        root: File,
        overlay: UserLexiconOverlay,
        dispatcher: CoroutineDispatcher,
    ) = PersonalizationStore(
        directory = File(root, PersonalizationStore.DIRECTORY_NAME),
        overlay = overlay,
        isEnabled = { true },
        readLastDecayEpochDay = { 20_500L },
        writeLastDecayEpochDay = {},
        ioDispatcher = dispatcher,
        scope = storeScope(dispatcher),
        epochDayProvider = { 20_500L },
    )

    @Test
    fun `clearing learned data keeps removed suggestions removed after a restart`() = runTest {
        withTempDir { root ->
            val dispatcher = StandardTestDispatcher(testScheduler)
            val overlay = UserLexiconOverlay().apply {
                blockWord("नमुनाशब्द")
                recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_500L)
            }
            val store = choiceStore(root, overlay, dispatcher)
            store.flushNow()
            advanceUntilIdle()
            store.clearLearnedData()
            advanceUntilIdle()

            val restarted = UserLexiconOverlay()
            choiceStore(root, restarted, dispatcher).loadIfEnabled()
            advanceUntilIdle()
            assertTrue(restarted.isBlocked("नमुनाशब्द"))
            assertTrue(restarted.romanizedPreferences("kathmandu").isEmpty())
        }
    }

    @Test
    fun `clearing learned data while the file is still to be loaded does not bring it back`() = runTest {
        withTempDir { root ->
            val dispatcher = StandardTestDispatcher(testScheduler)
            val saved = UserLexiconOverlay().apply {
                recordRomanizedPreference("kathmandu", "काठमाडौँ", isVerbatim = false, epochDay = 20_500L)
            }
            choiceStore(root, saved, dispatcher).flushNow()
            advanceUntilIdle()

            val overlay = UserLexiconOverlay()
            val store = choiceStore(root, overlay, dispatcher)
            assertTrue(store.dataFile.isFile)
            store.loadIfEnabled()
            store.clearLearnedData()
            advanceUntilIdle()
            assertTrue(overlay.romanizedPreferences("kathmandu").isEmpty())
            assertFalse(store.dataFile.exists())
        }
    }

    @Test
    fun `multiple markDirty calls within debounce window coalesce into one write`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            val dispatcher = StandardTestDispatcher(testScheduler)
            var writeCount = 0
            val overlay = UserLexiconOverlay()

            val store = PersonalizationStore(
                directory = storeDir,
                overlay = overlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                debounceMs = 2_000L,
                fileWriter = { file, bytes ->
                    writeCount++
                    PersonalizationStore.defaultWriteTempAndSync(file, bytes)
                },
            )

            overlay.addLearnedWord(
                word = "पहिलो",
                frequency = 150,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.markDirty()
            advanceTimeBy(500L)
            runCurrent()

            overlay.addLearnedWord(
                word = "दोस्रो",
                frequency = 160,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.markDirty()
            advanceTimeBy(500L)
            runCurrent()

            overlay.addLearnedWord(
                word = "तेस्रो",
                frequency = 170,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.markDirty()
            advanceTimeBy(999L)
            runCurrent()
            assertEquals(0, writeCount, "Write must not fire before the 2 second window expires")

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, writeCount, "All markDirty calls inside window must coalesce into one write")

            val persisted = store.dataFile.readText(Charsets.UTF_8)
            assertTrue("पहिलो" in persisted)
            assertTrue("दोस्रो" in persisted)
            assertTrue("तेस्रो" in persisted)
        }
    }

    @Test
    fun `identical exported content is not rewritten`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            val dispatcher = StandardTestDispatcher(testScheduler)
            var writeCount = 0
            val overlay = UserLexiconOverlay().apply {
                addLearnedWord(
                    word = "नमुनाशब्द",
                    frequency = 180,
                    localeTag = "ne",
                    confirmCount = 3,
                    lastUsedEpochDay = 20_500L,
                )
            }

            val store = PersonalizationStore(
                directory = storeDir,
                overlay = overlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                fileWriter = { file, bytes ->
                    writeCount++
                    PersonalizationStore.defaultWriteTempAndSync(file, bytes)
                },
            )

            store.flushNow()
            advanceUntilIdle()
            assertEquals(1, writeCount)

            // Repeated markDirty and flushNow without state change must skip disk writes.
            store.markDirty()
            advanceTimeBy(5_000L)
            advanceUntilIdle()
            store.flushNow()
            advanceUntilIdle()
            assertEquals(1, writeCount, "Unchanged content must not trigger a rewrite")
        }
    }

    @Test
    fun `nothing is read or written while disabled and toggling off cancels pending writes`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            storeDir.mkdirs()
            val seedOverlay = UserLexiconOverlay().apply {
                addLearnedWord(
                    word = "पुरानोशब्द",
                    frequency = 160,
                    localeTag = "ne",
                    confirmCount = 3,
                    lastUsedEpochDay = 20_500L,
                )
            }
            val existingFile = File(storeDir, PersonalizationStore.FILE_NAME)
            existingFile.writeText(seedOverlay.exportLearnedStateTsv(), Charsets.UTF_8)
            val originalDiskText = existingFile.readText(Charsets.UTF_8)

            val dispatcher = StandardTestDispatcher(testScheduler)
            var enabled = false
            var readCount = 0
            var writeCount = 0
            val overlay = UserLexiconOverlay()

            val store = PersonalizationStore(
                directory = storeDir,
                overlay = overlay,
                isEnabled = { enabled },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
                fileReader = { file, limit ->
                    readCount++
                    PersonalizationStore.defaultReadBoundedBytes(file, limit)
                },
                fileWriter = { file, bytes ->
                    writeCount++
                    PersonalizationStore.defaultWriteTempAndSync(file, bytes)
                },
            )

            // While disabled: load, markDirty, and flushNow must never read or write disk.
            store.loadIfEnabled()
            overlay.recordCommittedWord("नेपाल", isPrivateSession = false)
            store.markDirty()
            store.flushNow()
            advanceTimeBy(5_000L)
            advanceUntilIdle()

            assertEquals(0, readCount, "Disabled store must not read from disk")
            assertEquals(0, writeCount, "Disabled store must not write to disk")
            assertFalse(overlay.isPersonalWord("पुरानोशब्द"))
            assertEquals(originalDiskText, existingFile.readText(Charsets.UTF_8))

            // Turning enabled on loads once and allows persistence.
            enabled = true
            store.onEnabledChanged(true)
            advanceUntilIdle()
            assertEquals(1, readCount)
            assertTrue(overlay.isPersonalWord("पुरानोशब्द"))

            // Schedule a write, then toggle disabled before debounce expires: write is cancelled, file kept.
            overlay.addLearnedWord(
                word = "रद्दशब्द",
                frequency = 150,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.markDirty()
            advanceTimeBy(1_000L)
            runCurrent()
            enabled = false
            store.onEnabledChanged(false)
            advanceTimeBy(5_000L)
            advanceUntilIdle()

            assertEquals(0, writeCount, "Switching disabled must cancel pending writes")
            assertTrue(existingFile.isFile, "Switching disabled must not delete the file")
            assertEquals(originalDiskText, existingFile.readText(Charsets.UTF_8))
        }
    }

    @Test
    fun `daily decay and eviction run at most once per day on load`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            storeDir.mkdirs()
            val seed = UserLexiconOverlay().apply {
                addLearnedWord(
                    word = "पुरानोसिकाइ",
                    frequency = 200,
                    localeTag = "ne",
                    confirmCount = 4,
                    lastUsedEpochDay = 10L,
                )
            }
            File(storeDir, PersonalizationStore.FILE_NAME).writeText(seed.exportLearnedStateTsv(), Charsets.UTF_8)

            val dispatcher = StandardTestDispatcher(testScheduler)
            var lastDecayDay = 0L

            val overlayDay105 = UserLexiconOverlay()
            val store1 = PersonalizationStore(
                directory = storeDir,
                overlay = overlayDay105,
                isEnabled = { true },
                readLastDecayEpochDay = { lastDecayDay },
                writeLastDecayEpochDay = { lastDecayDay = it },
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 105L },
            )
            store1.loadIfEnabled()
            advanceUntilIdle()

            // 200 * 0.85 = 170 on first load of day 105; lastDecayDay saved as 105.
            assertEquals(170, overlayDay105.personalWord("पुरानोसिकाइ")?.frequency)
            assertEquals(105L, lastDecayDay)

            // Reloading again on the same day (105) must not apply decay a second time.
            val overlaySameDay = UserLexiconOverlay()
            val store2 = PersonalizationStore(
                directory = storeDir,
                overlay = overlaySameDay,
                isEnabled = { true },
                readLastDecayEpochDay = { lastDecayDay },
                writeLastDecayEpochDay = { lastDecayDay = it },
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 105L },
            )
            store2.loadIfEnabled()
            advanceUntilIdle()

            assertEquals(170, overlaySameDay.personalWord("पुरानोसिकाइ")?.frequency)
        }
    }

    @Test
    fun `sensitive rows bigrams and explicit words never reach the file`() = runTest {
        withTempDir { root ->
            val storeDir = File(root, PersonalizationStore.DIRECTORY_NAME)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val overlay = UserLexiconOverlay().apply {
                // Non-persisted kinds and sensitive tokens only: flush must not even create a file.
                addWord("हिमाली", frequency = 500, localeTag = "ne")
                addWord("Akshar", frequency = 450, localeTag = "en")
                addShortcut("नम", "नमस्ते")
                recordCommittedBigram("मेरो", "नेपाल", isPrivateSession = false)
                recordConfirmedWord(
                    word = "अस्थायीशब्द",
                    isExplicitTap = false,
                    knownInStaticLexicon = false,
                    epochDay = 20_500L,
                    isPrivateSession = false,
                )
                recordCommittedWord("482910", isPrivateSession = false)
                recordCommittedWord("user@example.com", isPrivateSession = false)
                recordCommittedWord("https://example.com", isPrivateSession = false)
                recordRejection("482910", "४८२९१०", isPrivateSession = false)
                blockWord("9841000000")
            }

            val store = PersonalizationStore(
                directory = storeDir,
                overlay = overlay,
                isEnabled = { true },
                readLastDecayEpochDay = { 20_500L },
                writeLastDecayEpochDay = {},
                ioDispatcher = dispatcher,
                scope = storeScope(dispatcher),
                epochDayProvider = { 20_500L },
            )

            store.flushNow()
            advanceUntilIdle()
            assertFalse(
                store.dataFile.exists(),
                "Sensitive, explicit, bigram, and staging-only state must not write a file",
            )

            // Add one valid learned word: file is created with ONLY the valid learned word.
            overlay.addLearnedWord(
                word = "नमुनाशब्द",
                frequency = 180,
                localeTag = "ne",
                confirmCount = 3,
                lastUsedEpochDay = 20_500L,
            )
            store.flushNow()
            advanceUntilIdle()

            assertTrue(store.dataFile.isFile)
            val content = store.dataFile.readText(Charsets.UTF_8)
            assertTrue("नमुनाशब्द" in content)
            assertFalse("\nword\t" in content)
            assertFalse("\nshortcut\t" in content)
            assertFalse("\nbigram\t" in content)
            assertFalse("हिमाली" in content)
            assertFalse("Akshar" in content)
            assertFalse("अस्थायीशब्द" in content)
            assertFalse("482910" in content)
            assertFalse("user@example.com" in content)
            assertFalse("https://example.com" in content)
            assertFalse("9841000000" in content)
        }
    }
}

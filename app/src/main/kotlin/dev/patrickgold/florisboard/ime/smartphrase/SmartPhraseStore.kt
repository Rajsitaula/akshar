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
package dev.patrickgold.florisboard.ime.smartphrase

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

sealed interface SmartPhraseResult {
    data class Saved(val phrase: SmartPhrase) : SmartPhraseResult
    data class Refused(val error: SmartPhraseError) : SmartPhraseResult
}

/**
 * The saved phrases, in one file inside [directory] (in production a folder of
 * `context.noBackupFilesDir`, so no cloud backup or device transfer holds them).
 *
 * Typing reads [index] only, which is in memory. A change is written to disk first and then shown,
 * so [index] never offers a phrase that would be gone after a restart. Nothing here is logged.
 */
class SmartPhraseStore(
    private val directory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    @Serializable
    private data class Saved(val version: Int = 1, val nextId: Long = 1, val phrases: List<SmartPhrase> = emptyList())

    private val file = File(directory, FILE_NAME)
    private val mutex = Mutex()
    private var isLoadAllowed = false
    private var isLoaded = false
    private var nextId = 1L

    private val _index = MutableStateFlow(SmartPhraseIndex.Empty)
    val index: StateFlow<SmartPhraseIndex> = _index.asStateFlow()

    /**
     * Reads the file once; later calls do nothing. Call it only when the user has unlocked the device:
     * before that the file looks missing. Until then every change is refused, so that an empty list
     * never replaces the saved one.
     */
    suspend fun load() = withContext(ioDispatcher) {
        mutex.withLock {
            isLoadAllowed = true
            if (!isLoaded) read()
        }
    }

    /** Adds [draft], or refuses it and changes nothing. */
    suspend fun add(draft: SmartPhraseDraft): SmartPhraseResult = locked { save(draft, id = null) }

    /** Replaces the phrase [id] with [draft], or refuses it and changes nothing. */
    suspend fun update(id: Long, draft: SmartPhraseDraft): SmartPhraseResult = locked { save(draft, id) }

    /** Returns the deleted phrase, which [restore] can put back, or null when nothing was deleted. */
    suspend fun delete(id: Long): SmartPhrase? = locked {
        val phrase = _index.value.byId(id) ?: return@locked null
        phrase.takeIf { write(_index.value.phrases - phrase) }
    }

    /** Undoes a deletion. Refused when one of the shortcuts has been given to another phrase. */
    suspend fun restore(phrase: SmartPhrase): SmartPhraseResult = locked {
        val phrases = _index.value.phrases
        if (_index.value.byId(phrase.id) != null) return@locked SmartPhraseResult.Saved(phrase)
        conflict(phrase)?.let { return@locked SmartPhraseResult.Refused(it) }
        // New phrases go to the top, so a higher id stands before a lower one.
        val position = phrases.indexOfFirst { it.id < phrase.id }.let { if (it < 0) phrases.size else it }
        finish(phrase, phrases.toMutableList().apply { add(position, phrase) })
    }

    private fun save(draft: SmartPhraseDraft, id: Long?): SmartPhraseResult {
        SmartPhraseRules.check(draft)?.let { return SmartPhraseResult.Refused(it) }
        val phrases = _index.value.phrases
        if (id != null && _index.value.byId(id) == null) return SmartPhraseResult.Refused(SmartPhraseError.NotFound)
        if (id == null && phrases.size >= SmartPhraseRules.MAX_PHRASES) {
            return SmartPhraseResult.Refused(SmartPhraseError.TooManyPhrases)
        }
        val phrase = SmartPhrase(
            id = id ?: nextId,
            text = draft.text,
            nepaliShortcut = SmartPhraseRules.cleanShortcut(draft.nepaliShortcut),
            romanShortcut = SmartPhraseRules.cleanShortcut(draft.romanShortcut),
        )
        conflict(phrase)?.let { return SmartPhraseResult.Refused(it) }
        val changed = if (id == null) listOf(phrase) + phrases else phrases.map { if (it.id == id) phrase else it }
        return finish(phrase, changed)
    }

    private fun conflict(phrase: SmartPhrase): SmartPhraseError? {
        val fields = listOf(
            SmartPhraseField.NEPALI_SHORTCUT to phrase.nepaliShortcut,
            SmartPhraseField.ROMAN_SHORTCUT to phrase.romanShortcut,
        )
        for ((field, shortcut) in fields) {
            val owner = shortcut?.let { _index.value.byShortcut(it) } ?: continue
            if (owner.id != phrase.id) return SmartPhraseError.ShortcutTaken(field, owner)
        }
        return null
    }

    private fun finish(phrase: SmartPhrase, phrases: List<SmartPhrase>): SmartPhraseResult =
        if (write(phrases, maxOf(nextId, phrase.id + 1))) {
            SmartPhraseResult.Saved(phrase)
        } else {
            SmartPhraseResult.Refused(SmartPhraseError.NotSaved)
        }

    private suspend fun <T> locked(block: () -> T): T = withContext(ioDispatcher) {
        mutex.withLock {
            if (isLoadAllowed && !isLoaded) read()
            block()
        }
    }

    private fun read() {
        if (file.exists()) {
            try {
                val saved = JsonConfig.decodeFromString<Saved>(file.readText())
                nextId = maxOf(saved.nextId, (saved.phrases.maxOfOrNull { it.id } ?: 0L) + 1)
                _index.value = SmartPhraseIndex(saved.phrases)
            } catch (_: IllegalArgumentException) {
                // Damaged: kept under another name, so that the next change does not destroy it.
                if (!file.renameTo(File(directory, "$FILE_NAME.damaged-${System.currentTimeMillis()}"))) return
            } catch (_: IOException) {
                return // Not readable now. The next call tries again.
            }
        }
        isLoaded = true
    }

    private fun write(phrases: List<SmartPhrase>, newNextId: Long = nextId): Boolean {
        if (!isLoaded) return false
        val temp = File(directory, "$FILE_NAME.tmp")
        try {
            directory.mkdirs()
            FileOutputStream(temp).use { out ->
                out.write(JsonConfig.encodeToString(Saved(nextId = newNextId, phrases = phrases)).toByteArray())
                out.fd.sync()
            }
            Files.move(
                temp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: IOException) {
            temp.delete()
            return false
        }
        nextId = newNextId
        _index.value = SmartPhraseIndex(phrases)
        return true
    }

    companion object {
        const val DIRECTORY_NAME = "smart_phrases"
        internal const val FILE_NAME = "phrases-v1.json"
        private val JsonConfig = Json { ignoreUnknownKeys = true }
    }
}

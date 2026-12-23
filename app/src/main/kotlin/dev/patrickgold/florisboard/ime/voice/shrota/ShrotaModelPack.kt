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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Pinned description of the one optional voice model pack this build accepts.
 *
 * The files are the unmodified upstream Shrota Tiny v9 release by Nikit Hamal, distributed under
 * the Shrota Model License 1.0. They are never bundled in the APK and never downloaded by the app:
 * the user imports them, and only bytes matching these SHA-256 digests are ever installed.
 */
object ShrotaModelPack {
    const val PACK_ID = "shrota-tiny-v9"
    const val PACK_VERSION = 1
    const val DISPLAY_NAME = "Shrota Tiny v9"
    const val AUTHOR = "Nikit Hamal"
    const val UPSTREAM_URL = "https://github.com/NikitHamal/asr"
    const val UPSTREAM_COMMIT = "53151b0284a223083e7c70c63807cb37c5250645"
    const val DOWNLOAD_PAGE_URL = "https://huggingface.co/NikitHamal/shrota-tiny-v9/tree/main"
    const val LICENSE_URL = "https://github.com/NikitHamal/asr/blob/main/LICENSE-MODELS.md"

    /** Hard cap on any single imported file or archive entry. */
    const val MAX_FILE_BYTES = 64L * 1024 * 1024

    enum class Role { MODEL, TOKENIZER, CMVN }

    data class Entry(val role: Role, val fileName: String, val sha256: String, val sizeBytes: Long)

    val ENTRIES: List<Entry> = listOf(
        Entry(
            role = Role.MODEL,
            fileName = "model.int8.onnx",
            sha256 = "5f19f9a840ef3befa2654d43e9e05293b8696272d2f17a17e36344a403acf201",
            sizeBytes = 31_131_292L,
        ),
        Entry(
            role = Role.TOKENIZER,
            fileName = "tokenizer.json",
            sha256 = "7315937d74e8b56b093c341907a2280f6088a7028d364d28365430b6e58b15de",
            sizeBytes = 7_774L,
        ),
        Entry(
            role = Role.CMVN,
            fileName = "cmvn.json",
            sha256 = "3f012f6f932cdd9c3c4a259e239ae7002c4584d0352e7924656d4454c572e04c",
            sizeBytes = 3_235L,
        ),
    )

    val totalBytes: Long get() = ENTRIES.sumOf { it.sizeBytes }

    fun entry(role: Role): Entry = ENTRIES.first { it.role == role }

    /** Parses upstream `cmvn.json` (`{"mean": [...], "std": [...]}`) into a feature front end. */
    fun featuresFromCmvnJson(json: String): ShrotaFeatures {
        val root = Json.parseToJsonElement(json).jsonObject
        val mean = root.getValue("mean").jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
        val std = root.getValue("std").jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
        return ShrotaFeatures(mean, std)
    }
}

/** Outcome of one import attempt. [installed] is true once every required file is present. */
data class ShrotaImportReport(
    val installed: Boolean,
    val accepted: Set<ShrotaModelPack.Role>,
    val missing: Set<ShrotaModelPack.Role>,
    val rejectedSources: Int,
)

/**
 * On-device storage for the optional Shrota model pack under [root].
 *
 * Imports are verified by SHA-256 against the pinned [entries] before they are kept, files are
 * identified by content instead of by name, and the pack becomes visible through one directory
 * rename, so a crash or a failed import can never leave a half-installed or untrusted model.
 */
class ShrotaModelStore(
    private val root: File,
    private val entries: List<ShrotaModelPack.Entry> = ShrotaModelPack.ENTRIES,
) {
    companion object {
        private const val INCOMING_DIR = "incoming"
        private const val TRASH_DIR = "trash"
        private const val TEMP_PREFIX = "import-"
        private const val MAX_ARCHIVE_ENTRIES = 64
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    }

    private val packDir = File(root, ShrotaModelPack.PACK_ID)
    private val incomingDir = File(root, INCOMING_DIR)

    fun fileFor(role: ShrotaModelPack.Role): File = File(packDir, entries.first { it.role == role }.fileName)

    /** Cheap check (existence and exact size) used by the UI. */
    @Synchronized
    fun isInstalled(): Boolean = entries.all { entry ->
        val file = File(packDir, entry.fileName)
        file.isFile && file.length() == entry.sizeBytes
    }

    /** Full SHA-256 verification of the installed pack. Run before the model is loaded. */
    @Synchronized
    fun verifyInstalled(): Boolean = isInstalled() && entries.all { entry ->
        File(packDir, entry.fileName).inputStream().use { sha256Hex(it) } == entry.sha256
    }

    /** Roles already accepted by earlier imports but not yet forming a complete pack. */
    @Synchronized
    fun pendingRoles(): Set<ShrotaModelPack.Role> = entries
        .filter { File(incomingDir, it.fileName).isFile }
        .mapTo(LinkedHashSet()) { it.role }

    @Synchronized
    fun delete() {
        packDir.deleteRecursively()
        incomingDir.deleteRecursively()
        cleanTemporaryFiles()
    }

    /**
     * Imports model files from [sources]. Each source may be one of the raw upstream files or a zip
     * archive containing them. Anything that does not match a pinned digest is discarded.
     */
    @Synchronized
    fun importFrom(sources: List<() -> InputStream>): ShrotaImportReport {
        root.mkdirs()
        cleanTemporaryFiles()
        incomingDir.mkdirs()
        val accepted = LinkedHashSet<ShrotaModelPack.Role>()
        var rejected = 0
        for (open in sources) {
            val matched = runCatching { open().use { importSource(it) } }.getOrDefault(emptySet())
            if (matched.isEmpty()) rejected++ else accepted.addAll(matched)
        }
        val missing = entries
            .filterNot { File(incomingDir, it.fileName).isFile }
            .mapTo(LinkedHashSet()) { it.role }
        val installed = missing.isEmpty() && promoteIncoming()
        cleanTemporaryFiles()
        return ShrotaImportReport(
            installed = installed,
            accepted = accepted,
            missing = if (installed) emptySet() else missing,
            rejectedSources = rejected,
        )
    }

    private fun importSource(input: InputStream): Set<ShrotaModelPack.Role> {
        val temp = File.createTempFile(TEMP_PREFIX, ".part", root)
        try {
            val digest = copyHashed(input, temp) ?: return emptySet()
            keepIfPinned(temp, digest)?.let { return setOf(it) }
            if (!isZip(temp)) return emptySet()
            val matched = LinkedHashSet<ShrotaModelPack.Role>()
            ZipInputStream(temp.inputStream().buffered()).use { zip ->
                var seen = 0
                while (seen < MAX_ARCHIVE_ENTRIES) {
                    val entry = zip.nextEntry ?: break
                    seen++
                    if (entry.isDirectory) continue
                    // The entry name is ignored on purpose: files are identified by digest only.
                    val part = File.createTempFile(TEMP_PREFIX, ".part", root)
                    try {
                        val entryDigest = copyHashed(zip, part) ?: continue
                        keepIfPinned(part, entryDigest)?.let { matched.add(it) }
                    } finally {
                        part.delete()
                    }
                }
            }
            return matched
        } finally {
            temp.delete()
        }
    }

    private fun keepIfPinned(file: File, digest: String): ShrotaModelPack.Role? {
        val entry = entries.firstOrNull { it.sha256 == digest && it.sizeBytes == file.length() }
            ?: return null
        val target = File(incomingDir, entry.fileName)
        target.delete()
        return if (file.renameTo(target)) entry.role else null
    }

    /** Swaps the fully verified incoming directory into place. */
    private fun promoteIncoming(): Boolean {
        val trash = File(root, TRASH_DIR)
        trash.deleteRecursively()
        if (packDir.exists() && !packDir.renameTo(trash)) return false
        val promoted = incomingDir.renameTo(packDir)
        if (!promoted && trash.exists()) trash.renameTo(packDir)
        trash.deleteRecursively()
        return promoted
    }

    private fun cleanTemporaryFiles() {
        root.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(TEMP_PREFIX)) file.delete()
        }
        File(root, TRASH_DIR).deleteRecursively()
    }

    private fun isZip(file: File): Boolean {
        val head = ByteArray(ZIP_MAGIC.size)
        val read = file.inputStream().use { it.read(head) }
        return read == head.size && head.contentEquals(ZIP_MAGIC)
    }

    /** Copies [input] to [target] and returns its SHA-256, or null when it exceeds the size cap. */
    private fun copyHashed(input: InputStream, target: File): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        target.outputStream().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > ShrotaModelPack.MAX_FILE_BYTES) return null
                digest.update(buffer, 0, read)
                out.write(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }
}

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

package dev.patrickgold.florisboard.voicebench

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File

/** A kept take: the WAV file and the recording line written next to it. */
class StoredRecording(val fileName: String, val line: JsonObject, val bytes: Long)

/**
 * The only place the utility ever writes audio by itself: a folder inside the app's private
 * storage, used only while the tester has switched "keep audio" on. Each take is one WAV file and
 * one `.json` file with its recording line. Nothing else is written, and the folder is emptied by
 * [deleteAll].
 *
 * The folder survives closing the screen on purpose: a collection session is long, and a phone
 * call or the system closing the app must not lose an hour of a volunteer's reading. The screen
 * always shows how many takes are stored and offers to delete them.
 */
class VoiceBenchAudioStore(private val dir: File) {

    /** Writes a take. An existing file of the same name is never overwritten. */
    fun save(fileName: String, wav: ByteArray, line: JsonObject) {
        require(isSafeName(fileName)) { "unsafe file name" }
        check(dir.isDirectory || dir.mkdirs()) { "cannot create the recordings folder" }
        val target = File(dir, fileName)
        check(!target.exists()) { "a recording named $fileName already exists" }
        val pending = File(dir, "$fileName$PENDING")
        pending.writeBytes(wav)
        File(dir, fileName + SIDECAR).writeText(line.toString(), Charsets.UTF_8)
        check(pending.renameTo(target)) { "cannot store the recording" }
    }

    /** Every complete take, ordered by file name. */
    fun list(): List<StoredRecording> {
        val files = dir.listFiles() ?: return emptyList()
        return files.filter { it.isFile && it.name.endsWith(WAV) }.sortedBy { it.name }.mapNotNull { wav ->
            val sidecar = File(dir, wav.name + SIDECAR)
            val line = runCatching { Json.parseToJsonElement(sidecar.readText(Charsets.UTF_8)).jsonObject }.getOrNull()
            if (line == null) null else StoredRecording(wav.name, line, wav.length())
        }
    }

    fun readWav(fileName: String): ByteArray {
        require(isSafeName(fileName)) { "unsafe file name" }
        return File(dir, fileName).readBytes()
    }

    /** Deletes every file in the folder, including leftovers of an interrupted save. Returns the takes deleted. */
    fun deleteAll(): Int {
        val files = dir.listFiles() ?: return 0
        var takes = 0
        for (file in files) {
            if (file.isFile && file.delete() && file.name.endsWith(WAV)) takes++
        }
        return takes
    }

    /** The take number the next recording of this prompt, speaker and condition gets. */
    fun nextTake(promptId: String, speaker: String?, condition: String?): Int {
        fun text(line: JsonObject, name: String) = (line[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val takes = list().filter {
            text(it.line, "prompt_id") == promptId &&
                text(it.line, "speaker_id") == speaker?.takeIf { s -> s.isNotEmpty() } &&
                text(it.line, "condition") == condition
        }.mapNotNull { (it.line["take"] as? JsonPrimitive)?.content?.toIntOrNull() }
        return (takes.maxOrNull() ?: 0) + 1
    }

    private fun isSafeName(name: String): Boolean =
        name.endsWith(WAV) && name.none { it == '/' || it == '\\' } && !name.startsWith(".")

    private companion object {
        const val WAV = ".wav"
        const val SIDECAR = ".json"
        const val PENDING = ".part"
    }
}

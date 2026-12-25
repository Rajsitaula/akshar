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

package dev.patrickgold.florisboard.ime.media.studio

/**
 * Names and limits of the picture files of sent blends.
 *
 * A blend is drawn again from its outlines whenever it is shown, which takes a few milliseconds, so
 * only pictures that were handed to another app are kept as files, and only so that the same blend
 * sent twice is not encoded twice. The files live in their own folder below the keyboard's sticker
 * cache, which Android may empty at any time and which the app's file provider already shares.
 */
object StudioCachePolicy {
    /** Changes whenever a blend would be drawn differently, so that older files are not sent again. */
    const val RENDER_VERSION = 1

    /** Folder below the sticker cache folder. */
    const val SUBDIR = "studio"

    const val FILE_PREFIX = "mix_v${RENDER_VERSION}_"

    /** Most files kept. */
    const val MAX_FILES = 40

    /** Most bytes kept in all files together. */
    const val MAX_BYTES = 4L * 1024 * 1024

    /** Preview pictures kept in memory. At 160 pixels a side each takes about 100 KB. */
    const val MAX_PREVIEWS_IN_MEMORY = 32

    /** One file of the folder. */
    data class Entry(val name: String, val bytes: Long, val lastUsed: Long)

    /**
     * The file name of [spec] drawn at [sizePx] pixels: the pair, its order, the style, the size and
     * the format ([extension]) all take part, and [variant] tells files of one format apart
     * (`wa` for a WhatsApp sticker).
     */
    fun fileName(spec: StudioMixSpec, sizePx: Int, extension: String, variant: String = ""): String {
        val tag = if (variant.isEmpty()) "" else "_$variant"
        return FILE_PREFIX + spec.key + "_" + sizePx + tag + "." + extension
    }

    /** True for a file this version wrote. Every other file of the folder is left over and goes. */
    fun isCurrent(name: String): Boolean = name.startsWith(FILE_PREFIX)

    /**
     * The files to delete so that the folder keeps to [maxFiles] and [maxBytes]: left-over files
     * first, then the ones that were not used for the longest time.
     */
    fun toDelete(entries: List<Entry>, maxFiles: Int = MAX_FILES, maxBytes: Long = MAX_BYTES): List<String> {
        val out = ArrayList<String>()
        val kept = ArrayList<Entry>()
        for (entry in entries) if (isCurrent(entry.name)) kept.add(entry) else out.add(entry.name)
        kept.sortWith(compareByDescending<Entry> { it.lastUsed }.thenBy { it.name })
        var files = 0
        var bytes = 0L
        for (entry in kept) {
            if (files < maxFiles && bytes + entry.bytes <= maxBytes) {
                files++
                bytes += entry.bytes
            } else {
                out.add(entry.name)
            }
        }
        return out
    }
}

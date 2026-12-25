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
 * Finds emoji of the parts pack by a typed word.
 *
 * Nepali and Romanized Nepali words are answered by the keyboard's own emoji search, which is handed
 * in as [nepali] (query and limit in, emoji out, best first), so both places know the same words.
 * English words are also looked up in the names and keywords that come with the artwork, which cover
 * every emoji of the pack.
 */
class StudioSearch(
    private val index: StudioIndex,
    private val nepali: (query: String, limit: Int) -> List<String>,
) {
    private class Words(val entry: StudioEntry, val name: String, val words: List<String>)

    private val words: List<Words> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        index.entries.map { entry ->
            val name = entry.name.lowercase()
            Words(entry, name, (name.split(' ', '-') + entry.keywords.map { it.lowercase() }).distinct())
        }
    }

    /** The emoji of the pack that match [query], best first, at most [limit]. Empty for a blank query. */
    fun search(query: String, limit: Int = 48): List<StudioEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val out = LinkedHashMap<String, StudioEntry>()
        for (glyph in nepali(q, limit)) {
            val entry = index.byGlyph(glyph) ?: continue
            out.putIfAbsent(entry.id, entry)
        }
        if (q.all { it.code < 0x80 }) {
            val scored = ArrayList<Pair<Int, StudioEntry>>()
            for (item in words) {
                val score = when {
                    item.name == q -> 0
                    item.words.any { it == q } -> 1
                    item.name.startsWith(q) -> 2
                    item.words.any { it.startsWith(q) } -> 3
                    q.length >= 3 && item.name.contains(q) -> 4
                    else -> continue
                }
                scored.add(score to item.entry)
            }
            // The sort is stable, so emoji with the same score keep the order of the pack.
            scored.sortBy { it.first }
            for ((_, entry) in scored) out.putIfAbsent(entry.id, entry)
        }
        return out.values.take(limit)
    }
}

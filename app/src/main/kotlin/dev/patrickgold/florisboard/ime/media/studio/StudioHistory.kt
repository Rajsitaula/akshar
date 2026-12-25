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
 * The blends a person made lately and the ones they marked as favourites.
 *
 * Only the names of the blends are kept (style and the two emoji), never a picture, and only on the
 * device: the text form goes into the keyboard's own preferences and nowhere else. Values are
 * immutable; every change returns a new history.
 */
data class StudioHistory(
    val recent: List<StudioMixSpec> = emptyList(),
    val favourites: List<StudioMixSpec> = emptyList(),
) {
    val isEmpty: Boolean get() = recent.isEmpty() && favourites.isEmpty()

    fun isFavourite(spec: StudioMixSpec): Boolean = spec in favourites

    /** [spec] was sent: it becomes the newest recent blend. */
    fun used(spec: StudioMixSpec): StudioHistory {
        val next = ArrayList<StudioMixSpec>(recent.size + 1)
        next.add(spec)
        for (old in recent) if (old != spec && next.size < MAX_RECENT) next.add(old)
        return copy(recent = next)
    }

    /** Marks [spec] as a favourite, or takes the mark away when it has one. The newest comes first. */
    fun toggleFavourite(spec: StudioMixSpec): StudioHistory {
        if (spec in favourites) return copy(favourites = favourites - spec)
        return copy(favourites = (listOf(spec) + favourites).take(MAX_FAVOURITES))
    }

    /** Forgets the recent blends and keeps the favourites. */
    fun withoutRecent(): StudioHistory = copy(recent = emptyList())

    /** The text form kept in the preferences: `r=key,key;f=key,key`. */
    fun encode(): String {
        return "r=" + recent.joinToString(",") { it.key } + ";f=" + favourites.joinToString(",") { it.key }
    }

    companion object {
        const val MAX_RECENT = 24
        const val MAX_FAVOURITES = 60

        val EMPTY = StudioHistory()

        /** Reads [text] back. Anything [encode] did not write is skipped, so a damaged value is harmless. */
        fun decode(text: String): StudioHistory {
            var recent = emptyList<StudioMixSpec>()
            var favourites = emptyList<StudioMixSpec>()
            for (field in text.split(';')) {
                val specs = field.substringAfter('=', "").split(',').mapNotNull { StudioMixSpec.parse(it) }.distinct()
                when {
                    field.startsWith("r=") -> recent = specs.take(MAX_RECENT)
                    field.startsWith("f=") -> favourites = specs.take(MAX_FAVOURITES)
                }
            }
            return StudioHistory(recent, favourites)
        }
    }
}

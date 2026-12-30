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

package dev.patrickgold.florisboard.ime.media

/**
 * Top-level tabs of the Emoji / Media panel (opened from the Emoji key or the Smartbar Stickers button).
 *
 * Stickers live here, one tap away from Emoji, instead of being buried inside the
 * Calendar / Nepali Utilities panel.
 */
enum class MediaPanelTab {
    EMOJI,
    STICKERS,

    /** Emoji Studio: two emoji blended into one sticker, on the phone. */
    STUDIO;

    companion object {
        /** Tab shown when the panel is opened with the Emoji key. */
        val DEFAULT: MediaPanelTab = EMOJI

        /** Tabs in the order they appear in the panel's bottom row. */
        val ordered: List<MediaPanelTab> = listOf(EMOJI, STICKERS, STUDIO)
    }
}

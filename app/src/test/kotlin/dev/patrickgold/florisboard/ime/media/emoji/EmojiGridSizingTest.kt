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

package dev.patrickgold.florisboard.ime.media.emoji

import dev.patrickgold.florisboard.ime.media.MediaPanelTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmojiGridSizingTest {

    @Test
    fun `standard phones show roughly 7 to 8 emojis per row`() {
        assertEquals(7, EmojiGridSizing.columnCount(360f))
        assertEquals(7, EmojiGridSizing.columnCount(384f))
        assertEquals(7, EmojiGridSizing.columnCount(392f))
        assertEquals(8, EmojiGridSizing.columnCount(400f))
        assertEquals(8, EmojiGridSizing.columnCount(411f))
        assertEquals(8, EmojiGridSizing.columnCount(412f))
    }

    @Test
    fun `old adaptive 42dp grid would have packed 8 to 9 per row, new grid is strictly fewer`() {
        for (width in listOf(360f, 384f, 392f, 400f, 412f)) {
            val oldColumns = (width / 42f).toInt()
            assertTrue(
                EmojiGridSizing.columnCount(width) < oldColumns,
                "Expected fewer, larger emojis than the old 42dp grid at ${width}dp",
            )
        }
    }

    @Test
    fun `cells stay comfortable touch targets on phones`() {
        for (width in listOf(320f, 360f, 392f, 412f, 480f)) {
            val spec = EmojiGridSizing.compute(width)
            assertTrue(spec.cellWidthDp >= 48f, "Cell ${spec.cellWidthDp}dp too small at ${width}dp")
            assertTrue(spec.cellWidthDp < 2 * EmojiGridSizing.TARGET_MIN_CELL_WIDTH_DP)
        }
    }

    @Test
    fun `glyphs are noticeably larger than the old 22sp default`() {
        val spec = EmojiGridSizing.compute(392f)
        assertTrue(spec.glyphSizeDp >= 28f, "Glyph ${spec.glyphSizeDp}dp should be larger than 22")
        assertTrue(spec.glyphSizeDp <= EmojiGridSizing.MAX_GLYPH_SIZE_DP)
        assertTrue(spec.glyphSizeDp < spec.cellWidthDp, "Glyph must fit inside its cell")
    }

    @Test
    fun `narrow widths clamp to the minimum column count`() {
        assertEquals(EmojiGridSizing.MIN_COLUMNS, EmojiGridSizing.columnCount(200f))
        assertEquals(EmojiGridSizing.MIN_COLUMNS, EmojiGridSizing.columnCount(1f))
        val spec = EmojiGridSizing.compute(240f)
        assertEquals(EmojiGridSizing.MIN_COLUMNS, spec.columns)
        assertTrue(spec.glyphSizeDp >= EmojiGridSizing.MIN_GLYPH_SIZE_DP)
    }

    @Test
    fun `landscape and tablet widths scale columns but stay bounded`() {
        val landscape = EmojiGridSizing.compute(780f)
        assertEquals(15, landscape.columns)
        assertTrue(landscape.glyphSizeDp in EmojiGridSizing.MIN_GLYPH_SIZE_DP..EmojiGridSizing.MAX_GLYPH_SIZE_DP)

        val tablet = EmojiGridSizing.compute(1280f)
        assertEquals(EmojiGridSizing.MAX_COLUMNS, tablet.columns)
        assertEquals(EmojiGridSizing.MAX_GLYPH_SIZE_DP, tablet.glyphSizeDp)
    }

    @Test
    fun `invalid widths fall back safely`() {
        val fallback = EmojiGridSizing.compute(EmojiGridSizing.FALLBACK_WIDTH_DP)
        assertEquals(fallback, EmojiGridSizing.compute(0f))
        assertEquals(fallback, EmojiGridSizing.compute(-10f))
        assertEquals(fallback, EmojiGridSizing.compute(Float.NaN))
        assertEquals(fallback, EmojiGridSizing.compute(Float.POSITIVE_INFINITY))
        assertEquals(EmojiGridSizing.MIN_GLYPH_SIZE_DP, EmojiGridSizing.glyphSizeDp(Float.NaN))
        assertEquals(EmojiGridSizing.MIN_GLYPH_SIZE_DP, EmojiGridSizing.glyphSizeDp(0f))
    }

    @Test
    fun `cell widths tile the full available width`() {
        for (width in listOf(360f, 393f, 412f, 600f)) {
            val spec = EmojiGridSizing.compute(width)
            assertEquals(width, spec.cellWidthDp * spec.columns, 0.01f)
        }
    }

    @Test
    fun `media panel opens on Emoji with Stickers as a top-level sibling tab`() {
        assertEquals(MediaPanelTab.EMOJI, MediaPanelTab.DEFAULT)
        assertEquals(
            listOf(MediaPanelTab.EMOJI, MediaPanelTab.STICKERS, MediaPanelTab.STUDIO),
            MediaPanelTab.ordered,
        )
        assertEquals(MediaPanelTab.entries.toSet(), MediaPanelTab.ordered.toSet())
    }
}

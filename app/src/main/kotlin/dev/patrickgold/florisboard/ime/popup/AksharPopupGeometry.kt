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

package dev.patrickgold.florisboard.ime.popup

import androidx.compose.ui.geometry.Size
import dev.patrickgold.florisboard.lib.FlorisRect

/**
 * Pure, testable geometry helpers for Akshar's Material 3 Expressive compact keypress preview
 * popup (`PopupBaseBox`) and decoupled long-press extended popup menu (`PopupExtBox`).
 *
 * Separating base-popup bounds from extended-popup cell sizing allows the optional keypress
 * preview bubble to stay compact (~1.22x key height, floating just above the key, edge-clamped)
 * without shrinking or crowding multi-character long-press menus (`PopupExtBox`).
 */
internal object AksharPopupGeometry {
    private const val COMPACT_WIDTH_SCALE_SELF = 1.12f
    private const val COMPACT_WIDTH_SCALE_REF = 1.18f
    private const val COMPACT_HEIGHT_SCALE_PORTRAIT = 1.22f
    private const val COMPACT_HEIGHT_SCALE_LANDSCAPE = 1.16f
    private const val BASE_GAP_RATIO = 0.14f
    private const val EXT_WIDTH_SCALE_PORTRAIT = 1.10f
    private const val EXT_WIDTH_SCALE_LANDSCAPE = 1.00f
    private const val EXT_HEIGHT_SCALE_PORTRAIT = 1.04f
    private const val EXT_HEIGHT_SCALE_LANDSCAPE = 1.12f
    private const val EXT_GAP_RATIO = 0.16f
    private const val MIN_GAP_PX = 4.0f
    private const val DEFAULT_EDGE_MARGIN_PX = 4.0f

    fun computeCompactBaseBounds(
        keyBounds: FlorisRect,
        referenceKeyBounds: FlorisRect,
        keyboardWidth: Float,
        isLandscape: Boolean,
        edgeMargin: Float = DEFAULT_EDGE_MARGIN_PX,
    ): FlorisRect {
        val popupWidth = maxOf(
            keyBounds.width * COMPACT_WIDTH_SCALE_SELF,
            referenceKeyBounds.width * COMPACT_WIDTH_SCALE_REF,
        ).coerceAtLeast(1f)
        val popupHeight = (referenceKeyBounds.height * if (isLandscape) {
            COMPACT_HEIGHT_SCALE_LANDSCAPE
        } else {
            COMPACT_HEIGHT_SCALE_PORTRAIT
        }).coerceAtLeast(1f)
        val gap = (referenceKeyBounds.height * BASE_GAP_RATIO).coerceAtLeast(MIN_GAP_PX)

        val centeredLeft = keyBounds.left + (keyBounds.width - popupWidth) / 2.0f
        val left = if (keyboardWidth > 0f) {
            val maxLeft = (keyboardWidth - popupWidth - edgeMargin).coerceAtLeast(edgeMargin)
            centeredLeft.coerceIn(edgeMargin, maxLeft)
        } else {
            centeredLeft
        }
        val top = keyBounds.top - popupHeight - gap
        return FlorisRect.new(
            left = left,
            top = top,
            right = left + popupWidth,
            bottom = top + popupHeight,
        )
    }

    fun computeExtCellSize(
        referenceKeyBounds: FlorisRect,
        isLandscape: Boolean,
    ): Size {
        val width = (referenceKeyBounds.width * if (isLandscape) {
            EXT_WIDTH_SCALE_LANDSCAPE
        } else {
            EXT_WIDTH_SCALE_PORTRAIT
        }).coerceAtLeast(1f)
        val height = (referenceKeyBounds.height * if (isLandscape) {
            EXT_HEIGHT_SCALE_LANDSCAPE
        } else {
            EXT_HEIGHT_SCALE_PORTRAIT
        }).coerceAtLeast(1f)
        return Size(width, height)
    }

    fun computeExtPopupBounds(
        keyBounds: FlorisRect,
        cellWidth: Float,
        cellHeight: Float,
        row0Count: Int,
        row1Count: Int,
        anchorLeft: Boolean,
        anchorOffset: Int,
        keyboardWidth: Float,
        edgeMargin: Float = DEFAULT_EDGE_MARGIN_PX,
    ): FlorisRect {
        val extWidth = row0Count.coerceAtLeast(1) * cellWidth
        val rowCount = if (row1Count > 0) 2 else 1
        val extHeight = rowCount * cellHeight
        val gap = (cellHeight * EXT_GAP_RATIO).coerceAtLeast(MIN_GAP_PX)
        val rawLeft = ((keyBounds.width - cellWidth) / 2.0f) + when {
            anchorLeft -> -anchorOffset * cellWidth
            else -> -extWidth + cellWidth + anchorOffset * cellWidth
        } + keyBounds.left
        val left = if (keyboardWidth > 0f) {
            val maxLeft = (keyboardWidth - extWidth - edgeMargin).coerceAtLeast(edgeMargin)
            rawLeft.coerceIn(edgeMargin, maxLeft)
        } else {
            rawLeft
        }
        val top = keyBounds.top - extHeight - gap
        return FlorisRect.new(
            left = left,
            top = top,
            right = left + extWidth,
            bottom = top + extHeight,
        )
    }
}

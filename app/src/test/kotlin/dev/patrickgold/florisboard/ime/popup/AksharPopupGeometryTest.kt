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

import dev.patrickgold.florisboard.lib.FlorisRect
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AksharPopupGeometryTest {
    private val refKey = FlorisRect.new(left = 0f, top = 0f, right = 100f, bottom = 120f)
    private val keyboardWidth = 1080f

    @Test
    fun compactBasePopupIsCompactAndFloatsAboveKey() {
        val midKey = FlorisRect.new(left = 440f, top = 240f, right = 540f, bottom = 360f)
        val portrait = AksharPopupGeometry.computeCompactBaseBounds(midKey, refKey, keyboardWidth, isLandscape = false)
        val landscape = AksharPopupGeometry.computeCompactBaseBounds(midKey, refKey, keyboardWidth, isLandscape = true)

        // Significantly more compact than legacy 2.5x / 3.0x chimney popups
        assertTrue(portrait.height < refKey.height * 1.35f, "Portrait popup too tall: ${portrait.height}")
        assertTrue(landscape.height < refKey.height * 1.30f, "Landscape popup too tall: ${landscape.height}")
        // Floats strictly above the pressed key without overlapping it
        assertTrue(portrait.bottom < midKey.top, "Portrait popup must float above key top")
        assertTrue(landscape.bottom < midKey.top, "Landscape popup must float above key top")
    }

    @Test
    fun compactBasePopupClampsHorizontalEdges() {
        val leftEdgeKey = FlorisRect.new(left = 2f, top = 120f, right = 96f, bottom = 240f)
        val rightEdgeKey = FlorisRect.new(left = 984f, top = 120f, right = 1078f, bottom = 240f)

        val leftPopup = AksharPopupGeometry.computeCompactBaseBounds(leftEdgeKey, refKey, keyboardWidth, false)
        val rightPopup = AksharPopupGeometry.computeCompactBaseBounds(rightEdgeKey, refKey, keyboardWidth, false)

        assertTrue(leftPopup.left >= 4f, "Left edge popup clipped off-screen: ${leftPopup.left}")
        assertTrue(rightPopup.right <= keyboardWidth - 4f, "Right edge popup clipped off-screen: ${rightPopup.right}")
    }

    @Test
    fun extendedPopupCellsStayComfortableAndEdgeClamped() {
        val extCell = AksharPopupGeometry.computeExtCellSize(refKey, isLandscape = false)
        assertTrue(extCell.height >= refKey.height, "Extended popup cell height must remain comfortable")
        assertTrue(extCell.width >= refKey.width, "Extended popup cell width must remain comfortable")

        val rightEdgeKey = FlorisRect.new(left = 984f, top = 120f, right = 1078f, bottom = 240f)
        val extBounds = AksharPopupGeometry.computeExtPopupBounds(
            keyBounds = rightEdgeKey,
            cellWidth = extCell.width,
            cellHeight = extCell.height,
            row0Count = 4,
            row1Count = 0,
            anchorLeft = false,
            anchorOffset = 0,
            keyboardWidth = keyboardWidth,
        )
        assertTrue(extBounds.left >= 4f, "Extended popup overflowed left: ${extBounds.left}")
        assertTrue(extBounds.right <= keyboardWidth - 4f, "Extended popup overflowed right: ${extBounds.right}")
        assertTrue(extBounds.bottom < rightEdgeKey.top, "Extended popup must float above key")
    }
}

/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

package dev.patrickgold.florisboard.ime.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.ime.input.InputShiftState
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.SnyggStylesheet

val FlorisImeThemeBaseStyle = SnyggStylesheet.v2 {
    defines {
        "--primary" to rgbaColor(244, 152, 165)
        "--primary-variant" to rgbaColor(229, 121, 138)
        "--on-primary" to rgbaColor(20, 14, 18)
        "--primary-container" to rgbaColor(105, 36, 52)
        "--on-primary-container" to rgbaColor(255, 217, 223)
        "--secondary" to rgbaColor(196, 198, 226)
        "--secondary-variant" to rgbaColor(164, 168, 202)
        "--secondary-container" to rgbaColor(50, 58, 78)
        "--on-secondary-container" to rgbaColor(226, 232, 248)
        "--tertiary-container" to rgbaColor(92, 68, 36)
        "--on-tertiary-container" to rgbaColor(255, 224, 178)
        "--background" to rgbaColor(22, 26, 36)
        "--background-variant" to rgbaColor(30, 36, 48)
        "--smartbar-background" to rgbaColor(18, 22, 31)
        "--surface" to rgbaColor(38, 44, 58)
        "--surface-variant" to rgbaColor(52, 60, 78)
        "--space-surface" to rgbaColor(46, 53, 69)
        "--popup-surface" to rgbaColor(54, 62, 80)

        "--on-background" to rgbaColor(242, 245, 250)
        "--on-background-disabled" to rgbaColor(126, 134, 148)
        "--on-surface" to rgbaColor(242, 245, 250)
        "--on-surface-variant" to rgbaColor(196, 205, 220)

        "--shape" to roundedCornerShape(12.dp)
        "--shape-variant" to roundedCornerShape(16.dp)
        "--shape-large" to roundedCornerShape(28.dp)
        "--shape-full" to roundedCornerShape(50)
    }

    FlorisImeUi.Window.elementName {
        background = `var`("--background")
        foreground = `var`("--on-background")
    }

    FlorisImeUi.Key.elementName {
        background = `var`("--surface")
        foreground = `var`("--on-surface")
        fontSize = fontSize(22.sp)
        shadowElevation = size(0.dp)
        shape = `var`("--shape")
        clip = no()
        textMaxLines = textMaxLines(1)
    }
    FlorisImeUi.Key.elementName(selector = SnyggSelector.PRESSED) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = roundedCornerShape(20.dp)
    }
    FlorisImeUi.Key.elementName(FlorisImeUi.Attr.Code to M3E_FUNCTION_KEY_CODES) {
        background = `var`("--secondary-container")
        foreground = `var`("--on-secondary-container")
        shape = `var`("--shape-variant")
    }
    FlorisImeUi.Key.elementName(
        FlorisImeUi.Attr.Code to M3E_FUNCTION_KEY_CODES,
        selector = SnyggSelector.PRESSED,
    ) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = `var`("--shape-full")
    }
    FlorisImeUi.Key.elementName(FlorisImeUi.Attr.Code to listOf(KeyCode.ENTER)) {
        background = `var`("--primary")
        foreground = `var`("--on-primary")
        fontWeight = fontWeight(FontWeight.Bold)
        shape = `var`("--shape-full")
    }
    FlorisImeUi.Key.elementName(
        FlorisImeUi.Attr.Code to listOf(KeyCode.ENTER),
        selector = SnyggSelector.PRESSED,
    ) {
        background = `var`("--primary-variant")
        foreground = `var`("--on-primary")
        shape = `var`("--shape-variant")
    }
    FlorisImeUi.Key.elementName(FlorisImeUi.Attr.Code to listOf(KeyCode.SPACE)) {
        background = `var`("--space-surface")
        foreground = `var`("--on-surface-variant")
        fontSize = fontSize(12.sp)
        shape = `var`("--shape-full")
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.Key.elementName(
        FlorisImeUi.Attr.Code to listOf(KeyCode.SPACE),
        selector = SnyggSelector.PRESSED,
    ) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = `var`("--shape-variant")
    }
    FlorisImeUi.Key.elementName(FlorisImeUi.Attr.Code to listOf(
        KeyCode.VIEW_CHARACTERS,
        KeyCode.VIEW_SYMBOLS,
        KeyCode.VIEW_SYMBOLS2,
    )) {
        fontSize = fontSize(18.sp)
    }
    FlorisImeUi.Key.elementName(FlorisImeUi.Attr.Code to listOf(
        KeyCode.VIEW_NUMERIC,
        KeyCode.VIEW_NUMERIC_ADVANCED,
    )) {
        fontSize = fontSize(12.sp)
    }
    FlorisImeUi.Key.elementName(FlorisImeUi.Attr.Code to listOf(KeyCode.VIEW_NUMERIC_ADVANCED)) {
        textMaxLines = textMaxLines(2)
    }
    FlorisImeUi.Key.elementName(
        FlorisImeUi.Attr.Code to listOf(KeyCode.SHIFT),
        FlorisImeUi.Attr.ShiftState to listOf(InputShiftState.CAPS_LOCK.toString()),
    ) {
        background = `var`("--tertiary-container")
        foreground = `var`("--on-tertiary-container")
        shape = `var`("--shape-full")
    }
    FlorisImeUi.KeyHint.elementName {
        background = rgbaColor(0, 0, 0, 0f)
        foreground = `var`("--on-surface-variant")
        fontSize = fontSize(12.sp)
        padding = padding(2.dp, 2.dp, 3.dp, 1.dp)
        textMaxLines = textMaxLines(1)
    }
    FlorisImeUi.KeyPopupBox.elementName {
        background = `var`("--popup-surface")
        foreground = `var`("--on-surface")
        fontSize = fontSize(20.sp)
        shape = `var`("--shape-variant")
        clip = no()
        shadowElevation = size(2.dp)
    }
    FlorisImeUi.KeyPopupElement.elementName(selector = SnyggSelector.FOCUS) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = `var`("--shape")
    }
    FlorisImeUi.KeyPopupExtendedIndicator.elementName {
        fontSize = fontSize(11.sp)
    }

    FlorisImeUi.Smartbar.elementName {
        background = `var`("--smartbar-background")
        fontSize = fontSize(18.sp)
    }
    FlorisImeUi.SmartbarSharedActionsToggle.elementName {
        background = `var`("--secondary-container")
        foreground = `var`("--on-secondary-container")
        margin = padding(6.dp)
        shape = `var`("--shape-full")
        shadowElevation = size(0.dp)
    }
    FlorisImeUi.SmartbarExtendedActionsToggle.elementName {
        background = rgbaColor(0, 0, 0, 0f)
        foreground = `var`("--on-background")
        margin = padding(6.dp)
        shape = `var`("--shape-full")
        shadowElevation = size(0.dp)
    }
    FlorisImeUi.SmartbarActionKey.elementName {
        background = rgbaColor(0, 0, 0, 0f)
        foreground = `var`("--on-background")
        shape = `var`("--shape-full")
    }
    FlorisImeUi.SmartbarActionKey.elementName(selector = SnyggSelector.PRESSED) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
    }
    FlorisImeUi.SmartbarActionKey.elementName(selector = SnyggSelector.DISABLED) {
        foreground = `var`("--on-background-disabled")
    }

    FlorisImeUi.SmartbarActionsOverflow.elementName {
        margin = padding(4.dp)
    }
    FlorisImeUi.SmartbarActionsOverflowCustomizeButton.elementName {
        background = `var`("--primary")
        foreground = `var`("--on-primary")
        fontSize = fontSize(14.sp)
        fontWeight = fontWeight(FontWeight.Bold)
        margin = padding(0.dp, 8.dp, 0.dp, 0.dp)
        shape = `var`("--shape-full")
    }
    FlorisImeUi.SmartbarActionTile.elementName {
        background = `var`("--background-variant")
        foreground = `var`("--on-background")
        fontSize = fontSize(14.sp)
        margin = padding(4.dp)
        padding = padding(4.dp)
        shape = `var`("--shape-variant")
        textAlign = textAlign(TextAlign.Center)
        textMaxLines = textMaxLines(2)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SmartbarActionTile.elementName(selector = SnyggSelector.DISABLED) {
        foreground = `var`("--on-background-disabled")
    }
    FlorisImeUi.SmartbarActionTileIcon.elementName {
        fontSize = fontSize(24.sp)
        margin = padding(0.dp, 0.dp, 0.dp, 8.dp)
    }

    FlorisImeUi.SmartbarActionsEditor.elementName {
        background = `var`("--background")
        foreground = `var`("--on-background")
        shape = roundedCornerShape(28.dp, 28.dp, 0.dp, 0.dp)
    }
    FlorisImeUi.SmartbarActionsEditorHeader.elementName {
        background = `var`("--surface")
        foreground = `var`("--on-surface")
        fontSize = fontSize(16.sp)
        textMaxLines = textMaxLines(1)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SmartbarActionsEditorHeaderButton.elementName {
        margin = padding(4.dp)
        shape = `var`("--shape-full")
    }
    FlorisImeUi.SmartbarActionsEditorSubheader.elementName {
        foreground = `var`("--secondary")
        fontSize = fontSize(16.sp)
        fontWeight = fontWeight(FontWeight.Bold)
        padding = padding(12.dp, 16.dp, 12.dp, 8.dp)
        textMaxLines = textMaxLines(1)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SmartbarActionsEditorTileGrid.elementName {
        margin = padding(4.dp, 0.dp)
    }
    FlorisImeUi.SmartbarActionsEditorTile.elementName {
        margin = padding(4.dp)
        padding = padding(8.dp)
        textAlign = textAlign(TextAlign.Center)
        textMaxLines = textMaxLines(2)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SmartbarActionsEditorTile.elementName(FlorisImeUi.Attr.Code to listOf(KeyCode.NOOP)) {
        foreground = `var`("--on-background-disabled")
    }
    FlorisImeUi.SmartbarActionsEditorTile.elementName(FlorisImeUi.Attr.Code to listOf(KeyCode.DRAG_MARKER)) {
        foreground = rgbaColor(255, 0, 0)
    }

    FlorisImeUi.SmartbarCandidateWord.elementName {
        background = rgbaColor(0, 0, 0, 0f)
        foreground = `var`("--on-background")
        fontSize = fontSize(14.sp)
        margin = padding(4.dp)
        padding = padding(8.dp, 0.dp)
        shape = `var`("--shape-full")
        textMaxLines = textMaxLines(1)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SmartbarCandidateWord.elementName(selector = SnyggSelector.PRESSED) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = `var`("--shape-full")
    }
    FlorisImeUi.SmartbarCandidateWord.elementName("auto-commit" to listOf(1)) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        fontWeight = fontWeight(FontWeight.Bold)
        shape = `var`("--shape-full")
    }
    FlorisImeUi.SmartbarCandidateWordSecondaryText.elementName {
        fontSize = fontSize(8.sp)
        margin = padding(0.dp, 2.dp, 0.dp, 0.dp)
    }
    FlorisImeUi.SmartbarCandidateClip.elementName {
        background = rgbaColor(0, 0, 0, 0f)
        foreground = `var`("--on-background")
        fontSize = fontSize(14.sp)
        margin = padding(4.dp)
        padding = padding(8.dp, 0.dp)
        shape = `var`("--shape-full")
        textMaxLines = textMaxLines(1)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SmartbarCandidateClip.elementName(selector = SnyggSelector.PRESSED) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = `var`("--shape-full")
    }
    FlorisImeUi.SmartbarCandidateClipIcon.elementName {
        margin = padding(0.dp, 0.dp, 4.dp, 0.dp)
    }
    FlorisImeUi.SmartbarCandidateSpacer.elementName {
        foreground = rgbaColor(255, 255, 255, 0.25f)
    }

    FlorisImeUi.ClipboardHeader.elementName {
        foreground = `var`("--on-background")
        fontSize = fontSize(16.sp)
    }
    FlorisImeUi.ClipboardSubheader.elementName {
        fontSize = fontSize(14.sp)
        margin = padding(6.dp)
    }
    FlorisImeUi.ClipboardContent.elementName {
        padding = padding(10.dp)
    }
    FlorisImeUi.ClipboardFilterChip.elementName {
        background = `var`("--surface")
        foreground = `var`("--on-surface")
        shape = `var`("--shape-full")
    }
    FlorisImeUi.ClipboardFilterChip.elementName("state" to listOf("active")) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        fontWeight = fontWeight(FontWeight.Bold)
        shape = `var`("--shape-full")
    }
    FlorisImeUi.ClipboardItem.elementName {
        background = `var`("--surface")
        foreground = `var`("--on-surface")
        fontSize = fontSize(14.sp)
        margin = padding(4.dp)
        padding = padding(12.dp, 8.dp)
        shape = `var`("--shape-variant")
        shadowElevation = size(0.dp)
        textMaxLines = textMaxLines(10)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.ClipboardItemPopup.elementName {
        background = `var`("--popup-surface")
        foreground = `var`("--on-surface")
        fontSize = fontSize(14.sp)
        margin = padding(4.dp)
        padding = padding(12.dp, 8.dp)
        shape = `var`("--shape-variant")
        shadowElevation = size(2.dp)
    }
    FlorisImeUi.ClipboardItemActions.elementName {
        background = `var`("--popup-surface")
        foreground = `var`("--on-surface")
        margin = padding(4.dp)
        shape = `var`("--shape-variant")
        shadowElevation = size(2.dp)
    }
    FlorisImeUi.ClipboardItemAction.elementName {
        fontSize = fontSize(16.sp)
        padding = padding(12.dp)
    }
    FlorisImeUi.ClipboardItemActionText.elementName {
        margin = padding(8.dp, 0.dp, 0.dp, 0.dp)
    }
    FlorisImeUi.ClipboardHistoryDisabledButton.elementName {
        background = `var`("--primary")
        foreground = `var`("--on-primary")
        fontWeight = fontWeight(FontWeight.Bold)
        shape = `var`("--shape-full")
    }

    FlorisImeUi.MediaEmojiKey.elementName {
        background = rgbaColor(0, 0, 0, 0f)
        foreground = `var`("--on-background")
        fontSize = fontSize(22.sp)
        shape = `var`("--shape")
    }
    FlorisImeUi.MediaEmojiKey.elementName(selector = SnyggSelector.PRESSED) {
        background = `var`("--primary-container")
        foreground = `var`("--on-primary-container")
        shape = `var`("--shape-full")
    }

    FlorisImeUi.GlideTrail.elementName {
        foreground = `var`("--primary")
    }

    FlorisImeUi.InlineAutofillChip.elementName {
        background = `var`("--surface")
        foreground = `var`("--on-surface")
        shape = `var`("--shape-full")
    }

    FlorisImeUi.IncognitoModeIndicator.elementName {
        foreground = rgbaColor(255, 255, 255, 0.067f)
    }

    FlorisImeUi.OneHandedPanel.elementName {
        background = `var`("--background-variant")
        foreground = `var`("--on-background")
    }

    FlorisImeUi.SubtypePanel.elementName {
        background = `var`("--background")
        foreground = `var`("--on-background")
        shape = roundedCornerShape(28.dp, 28.dp, 0.dp, 0.dp)
    }
    FlorisImeUi.SubtypePanelHeader.elementName {
        background = `var`("--surface")
        foreground = `var`("--on-surface")
        fontSize = fontSize(18.sp)
        padding = padding(12.dp)
        textAlign = textAlign(TextAlign.Center)
        textMaxLines = textMaxLines(1)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
    FlorisImeUi.SubtypePanelListItem.elementName {
        fontSize = fontSize(16.sp)
        padding = padding(16.dp)
    }
    FlorisImeUi.SubtypePanelListItemIconLeading.elementName {
        fontSize = fontSize(24.sp)
        padding = padding(0.dp, 0.dp, 16.dp, 0.dp)
    }
    FlorisImeUi.SubtypePanelListItemText.elementName {
        textMaxLines = textMaxLines(1)
        textOverflow = textOverflow(TextOverflow.Ellipsis)
    }
}

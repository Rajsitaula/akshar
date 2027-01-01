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

package dev.patrickgold.florisboard.ime.text.editing

import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPasteGo
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import org.florisboard.lib.compose.stringRes
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.editor.EditorInstance
import dev.patrickgold.florisboard.ime.editor.OperationUnit
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariScript
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggChip
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText

@Composable
fun TextEditingPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()

    var selectMode by remember { mutableStateOf(false) }

    fun shiftMeta(ctrl: Boolean = false): Int {
        var metaState = editorInstance.meta(ctrl = ctrl, shift = selectMode)
        if (selectMode) {
            metaState = metaState or KeyEvent.META_SHIFT_ON
        }
        return metaState
    }

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        // Header: Back-to-Keyboard, Title, Select Mode toggle
        SnyggRow(
            elementName = FlorisImeUi.ClipboardHeader.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val sizeModifier = Modifier
                .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                .aspectRatio(1f)
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = { keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT },
                modifier = sizeModifier,
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringRes(R.string.akshar__a11y__back_to_keyboard),
                )
            }
            SnyggText(
                elementName = FlorisImeUi.ClipboardHeaderText.elementName,
                modifier = Modifier.weight(1f),
                text = "Text Editing / पाठ सम्पादन",
            )
            SnyggChip(
                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                attributes = mapOf("state" to if (selectMode) "active" else "inactive"),
                modifier = Modifier.padding(end = 6.dp),
                onClick = { selectMode = !selectMode },
                imageVector = Icons.Default.SelectAll,
                text = if (selectMode) "Select: ON" else "Select",
            )
        }

        // 4-row ergonomic editing grid
        SnyggColumn(
            elementName = FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Row 1: Select All, Copy, Cut, Paste
            SnyggRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditActionKey(
                    icon = Icons.Default.SelectAll,
                    label = "Select All",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { editorInstance.performClipboardSelectAll() } },
                )
                EditActionKey(
                    icon = Icons.Default.ContentCopy,
                    label = "Copy",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { editorInstance.performClipboardCopy() } },
                )
                EditActionKey(
                    icon = Icons.Default.ContentCut,
                    label = "Cut",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { editorInstance.performClipboardCut() } },
                )
                EditActionKey(
                    icon = Icons.Default.ContentPasteGo,
                    label = "Paste",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { editorInstance.performClipboardPaste() } },
                )
            }

            // Row 2: Doc Start, Up, Doc End, Undo
            SnyggRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditActionKey(
                    icon = Icons.Default.VerticalAlignTop,
                    label = "Doc Start",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.sendDownUpKeyEvent(
                                KeyEvent.KEYCODE_MOVE_HOME,
                                shiftMeta(ctrl = true),
                            )
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.Default.KeyboardArrowUp,
                    label = "Up",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.sendDownUpKeyEvent(
                                KeyEvent.KEYCODE_DPAD_UP,
                                shiftMeta(),
                            )
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.Default.VerticalAlignBottom,
                    label = "Doc End",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.sendDownUpKeyEvent(
                                KeyEvent.KEYCODE_MOVE_END,
                                shiftMeta(ctrl = true),
                            )
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.AutoMirrored.Filled.Undo,
                    label = "Undo",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { editorInstance.performUndo() } },
                )
            }

            // Row 3: Left (Akshara-aware), Down, Right (Akshara-aware), Redo
            SnyggRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditActionKey(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    label = "Left",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            moveCursorLeft(editorInstance, selectMode)
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.Default.KeyboardArrowDown,
                    label = "Down",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.sendDownUpKeyEvent(
                                KeyEvent.KEYCODE_DPAD_DOWN,
                                shiftMeta(),
                            )
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    label = "Right",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            moveCursorRight(editorInstance, selectMode)
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.AutoMirrored.Filled.Redo,
                    label = "Redo",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { editorInstance.performRedo() } },
                )
            }

            // Row 4: Line Start, Line End, Delete Word, Backspace
            SnyggRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditActionKey(
                    icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                    label = "Line Start",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.sendDownUpKeyEvent(
                                KeyEvent.KEYCODE_MOVE_HOME,
                                shiftMeta(),
                            )
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.AutoMirrored.Filled.FormatAlignRight,
                    label = "Line End",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.sendDownUpKeyEvent(
                                KeyEvent.KEYCODE_MOVE_END,
                                shiftMeta(),
                            )
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.Default.DeleteSweep,
                    label = "Del Word",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.deleteBackwards(OperationUnit.WORDS)
                        }
                    },
                )
                EditActionKey(
                    icon = Icons.AutoMirrored.Outlined.Backspace,
                    label = "Backspace",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        runCatching {
                            editorInstance.deleteBackwards(OperationUnit.CHARACTERS)
                        }
                    },
                )
            }
        }
    }
}

/**
 * Moves cursor one Devanagari akshara left when on Devanagari text and not in select mode;
 * falls back cleanly to [KeyEvent.KEYCODE_DPAD_LEFT] (with [KeyEvent.META_SHIFT_ON] when selecting).
 */
private fun moveCursorLeft(editorInstance: EditorInstance, selectMode: Boolean) {
    if (selectMode) {
        editorInstance.sendDownUpKeyEvent(
            KeyEvent.KEYCODE_DPAD_LEFT,
            editorInstance.meta(shift = true) or KeyEvent.META_SHIFT_ON,
        )
        return
    }
    val content = editorInstance.activeContent
    val selection = content.selection
    val localSelection = content.localSelection
    val text = content.text
    if (!editorInstance.activeInfo.isRawInputEditor &&
        selection.isValid &&
        localSelection.isValid &&
        content.offset >= 0 &&
        text.isNotEmpty()
    ) {
        if (selection.isSelectionMode) {
            if (editorInstance.setSelection(selection.start, selection.start)) return
        } else {
            val localCursor = localSelection.start.coerceIn(0, text.length)
            if (localCursor > 0) {
                val prevChar = text[localCursor - 1]
                if (DevanagariScript.isDevanagari(prevChar) || DevanagariScript.isJoiner(prevChar)) {
                    val prevLocal = DevanagariDeletionEngine.previousAksharaBoundary(text, localCursor)
                    val delta = localCursor - prevLocal
                    if (delta > 0) {
                        val target = (selection.start - delta).coerceAtLeast(0)
                        if (editorInstance.setSelection(target, target)) return
                    }
                }
            }
        }
    }
    editorInstance.sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT)
}

/**
 * Moves cursor one Devanagari akshara right when on Devanagari text and not in select mode;
 * falls back cleanly to [KeyEvent.KEYCODE_DPAD_RIGHT] (with [KeyEvent.META_SHIFT_ON] when selecting).
 */
private fun moveCursorRight(editorInstance: EditorInstance, selectMode: Boolean) {
    if (selectMode) {
        editorInstance.sendDownUpKeyEvent(
            KeyEvent.KEYCODE_DPAD_RIGHT,
            editorInstance.meta(shift = true) or KeyEvent.META_SHIFT_ON,
        )
        return
    }
    val content = editorInstance.activeContent
    val selection = content.selection
    val localSelection = content.localSelection
    val text = content.text
    if (!editorInstance.activeInfo.isRawInputEditor &&
        selection.isValid &&
        localSelection.isValid &&
        content.offset >= 0 &&
        text.isNotEmpty()
    ) {
        if (selection.isSelectionMode) {
            if (editorInstance.setSelection(selection.end, selection.end)) return
        } else {
            val localCursor = localSelection.end.coerceIn(0, text.length)
            if (localCursor < text.length && DevanagariScript.isDevanagari(text[localCursor])) {
                val nextLocal = DevanagariDeletionEngine.nextAksharaBoundary(text, localCursor)
                val delta = nextLocal - localCursor
                if (delta > 0) {
                    val target = selection.end + delta
                    if (editorInstance.setSelection(target, target)) return
                }
            }
        }
    }
    editorInstance.sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT)
}

@Composable
private fun EditActionKey(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val selector = if (isPressed) SnyggSelector.PRESSED else SnyggSelector.NONE

    SnyggBox(
        elementName = FlorisImeUi.Key.elementName,
        selector = selector,
        modifier = modifier,
        clickAndSemanticsModifier = Modifier.clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            role = Role.Button,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = LocalContentColor.current,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                color = LocalContentColor.current,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

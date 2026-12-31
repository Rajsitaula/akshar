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

package dev.patrickgold.florisboard.ime.keyboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggIcon

private val RomanSearchKeypadRows = listOf(
    listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
    listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
    listOf("z", "x", "c", "v", "b", "n", "m"),
)

private val DevanagariSearchKeypadRows = listOf(
    listOf("क", "ख", "ग", "च", "ज", "त", "द", "न", "प", "फ"),
    listOf("ब", "भ", "म", "य", "र", "ल", "व", "स", "ह", "अ"),
    listOf("ा", "ि", "ी", "ु", "ू", "े", "ो", "ँ", "्", ":"),
)

/**
 * Shared compact letter keypad for in-panel searches (Emoji search, Emoji Studio, Smart Phrase).
 * An IME cannot type into its own window, so panels that filter offline lists embed this keypad.
 */
@Composable
internal fun InPanelSearchKeypad(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inputFeedbackController = LocalInputFeedbackController.current
    var useDevanagariKeypad by remember { mutableStateOf(false) }
    val rows = if (useDevanagariKeypad) DevanagariSearchKeypadRows else RomanSearchKeypadRows
    val backspaceA11y = stringRes(R.string.akshar__smart_phrase__search_backspace)
    val switchScriptA11y = stringRes(R.string.akshar__smart_phrase__search_switch_script)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 3.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((rowIdx, keys) in rows.withIndex()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (rowIdx == 2) {
                    InPanelSearchKeyButton(
                        label = if (useDevanagariKeypad) "ABC" else "नेपाली",
                        a11yLabel = switchScriptA11y,
                        modifier = Modifier.weight(1.6f),
                        onClick = { useDevanagariKeypad = !useDevanagariKeypad },
                    )
                }
                for (keyLabel in keys) {
                    InPanelSearchKeyButton(
                        label = keyLabel,
                        a11yLabel = keyLabel,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                            onQueryChange(query + keyLabel)
                        },
                    )
                }
                if (rowIdx == 2) {
                    SnyggBox(
                        elementName = FlorisImeUi.Key.elementName,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(32.dp),
                        clickAndSemanticsModifier = Modifier
                            .semantics {
                                contentDescription = backspaceA11y
                                role = Role.Button
                            }
                            .clickable(role = Role.Button) {
                                if (query.isNotEmpty()) {
                                    inputFeedbackController.keyPress(TextKeyData.DELETE)
                                    onQueryChange(query.dropLast(1))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        SnyggIcon(
                            modifier = Modifier.size(16.dp),
                            imageVector = Icons.AutoMirrored.Outlined.Backspace,
                            contentDescription = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InPanelSearchKeyButton(
    label: String,
    a11yLabel: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    SnyggBox(
        elementName = FlorisImeUi.Key.elementName,
        modifier = modifier.height(32.dp),
        clickAndSemanticsModifier = Modifier
            .semantics {
                contentDescription = a11yLabel
                role = Role.Button
            }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = LocalContentColor.current,
            fontSize = if (label.length > 2) 10.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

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

package dev.patrickgold.florisboard.ime.handwriting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.editor.OperationUnit
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.subtypeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggButton
import org.florisboard.lib.snygg.ui.SnyggChip
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery

private enum class RecognitionTiming(val label: String, val delayMs: Long) {
    FAST("Fast 450ms", 450L),
    NORMAL("Normal 750ms", 750L),
    RELAXED("Relaxed 1100ms", 1100L);

    fun next(): RecognitionTiming = when (this) {
        FAST -> NORMAL
        NORMAL -> RELAXED
        RELAXED -> FAST
    }
}

@Composable
fun HandwritingInputPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val editorInstance by context.editorInstance()
    val subtypeManager by context.subtypeManager()

    val activeSubtype by subtypeManager.activeSubtypeFlow.collectAsState()
    val recognizer: HandwritingRecognizer = remember { StrokeTemplateHandwritingRecognizer() }

    var language by remember {
        val defaultLang = if (activeSubtype.primaryLocale.language.equals("en", ignoreCase = true)) {
            HandwritingLanguage.ENGLISH
        } else {
            HandwritingLanguage.NEPALI
        }
        mutableStateOf(defaultLang)
    }
    var timing by remember { mutableStateOf(RecognitionTiming.NORMAL) }
    var strokes by remember { mutableStateOf<List<InkStroke>>(emptyList()) }
    var activeStrokePoints by remember { mutableStateOf<List<InkPoint>>(emptyList()) }
    var isDrawing by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<String>>(emptyList()) }

    DisposableEffect(recognizer) {
        onDispose {
            recognizer.close()
        }
    }

    LaunchedEffect(strokes, language, timing.delayMs, isDrawing) {
        if (isDrawing) return@LaunchedEffect
        if (strokes.isEmpty()) {
            candidates = emptyList()
            return@LaunchedEffect
        }
        delay(timing.delayMs)
        candidates = withContext(Dispatchers.Default) {
            recognizer.recognize(strokes, language, maxCandidates = 6)
        }
    }

    val glideTrailStyle = rememberSnyggThemeQuery(FlorisImeUi.GlideTrail.elementName)
    val strokeColor = glideTrailStyle.foreground(default = LocalContentColor.current)

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        // Header Row: Back, Language toggles, Timing selector, Undo Stroke, Clear Canvas
        SnyggRow(
            elementName = FlorisImeUi.ClipboardHeader.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconButtonModifier = Modifier
                .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                .aspectRatio(1f)
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = { keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT },
                modifier = iconButtonModifier,
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringRes(R.string.akshar__a11y__back_to_keyboard),
                )
            }

            SnyggRow(
                modifier = Modifier
                    .weight(1f)
                    .florisHorizontalScroll(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (lang in HandwritingLanguage.entries) {
                    val active = language == lang
                    SnyggChip(
                        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                        attributes = mapOf("state" to if (active) "active" else "inactive"),
                        onClick = { language = lang },
                        text = lang.label,
                    )
                }
                SnyggChip(
                    elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                    attributes = mapOf("state" to "inactive"),
                    onClick = { timing = timing.next() },
                    imageVector = Icons.Default.Schedule,
                    text = timing.label,
                )
            }

            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = {
                    if (strokes.isNotEmpty()) {
                        strokes = strokes.dropLast(1)
                    }
                },
                enabled = strokes.isNotEmpty(),
                modifier = iconButtonModifier,
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.Undo,
                    contentDescription = stringRes(R.string.akshar__a11y__handwriting_undo),
                )
            }

            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = {
                    strokes = emptyList()
                    activeStrokePoints = emptyList()
                    candidates = emptyList()
                },
                enabled = strokes.isNotEmpty() || candidates.isNotEmpty(),
                modifier = iconButtonModifier,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = stringRes(R.string.akshar__a11y__handwriting_clear),
                )
            }
        }

        // Candidate bar
        SnyggRow(
            elementName = FlorisImeUi.ClipboardFilterRow.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .padding(horizontal = 6.dp),
            clickAndSemanticsModifier = Modifier.florisHorizontalScroll(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (candidates.isEmpty()) {
                SnyggText(
                    elementName = FlorisImeUi.ClipboardItemDescription.elementName,
                    modifier = Modifier.padding(horizontal = 6.dp),
                    text = if (language == HandwritingLanguage.NEPALI) {
                        "तल अक्षर वा अङ्क लेख्नुहोस् (Draw Nepali character)"
                    } else {
                        "Draw a letter or digit below"
                    },
                )
            } else {
                candidates.forEachIndexed { index, candidate ->
                    SnyggChip(
                        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                        attributes = mapOf("state" to if (index == 0) "active" else "inactive"),
                        onClick = {
                            runCatching { editorInstance.commitText(candidate) }
                            strokes = emptyList()
                            activeStrokePoints = emptyList()
                            candidates = emptyList()
                        },
                        text = candidate,
                    )
                }
            }
        }

        // Interactive multi-stroke handwriting canvas
        SnyggBox(
            elementName = FlorisImeUi.ClipboardItem.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            val guidelineColor = LocalContentColor.current.copy(alpha = 0.16f)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                isDrawing = true
                                activeStrokePoints = listOf(
                                    InkPoint(offset.x, offset.y, System.currentTimeMillis()),
                                )
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val pos = change.position
                                activeStrokePoints = activeStrokePoints + InkPoint(
                                    pos.x,
                                    pos.y,
                                    System.currentTimeMillis(),
                                )
                            },
                            onDragEnd = {
                                if (activeStrokePoints.isNotEmpty()) {
                                    strokes = strokes + InkStroke(activeStrokePoints)
                                }
                                activeStrokePoints = emptyList()
                                isDrawing = false
                            },
                            onDragCancel = {
                                if (activeStrokePoints.isNotEmpty()) {
                                    strokes = strokes + InkStroke(activeStrokePoints)
                                }
                                activeStrokePoints = emptyList()
                                isDrawing = false
                            },
                        )
                    },
            ) {
                // Subtle baseline and Devanagari shirorekha writing guides
                val guideStrokePx = 1.dp.toPx()
                if (language == HandwritingLanguage.NEPALI) {
                    val shiroY = size.height * 0.22f
                    drawLine(
                        color = guidelineColor,
                        start = Offset(16.dp.toPx(), shiroY),
                        end = Offset(size.width - 16.dp.toPx(), shiroY),
                        strokeWidth = guideStrokePx,
                    )
                }
                val baseY = size.height * 0.80f
                drawLine(
                    color = guidelineColor,
                    start = Offset(16.dp.toPx(), baseY),
                    end = Offset(size.width - 16.dp.toPx(), baseY),
                    strokeWidth = guideStrokePx,
                )

                val inkStrokeStyle = Stroke(
                    width = 5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )

                for (stroke in strokes) {
                    drawInkPoints(stroke.points, strokeColor, inkStrokeStyle)
                }
                if (activeStrokePoints.isNotEmpty()) {
                    drawInkPoints(activeStrokePoints, strokeColor, inkStrokeStyle)
                }
            }
        }

        // Bottom utility bar: Space, Danda/Period, Backspace, Enter
        val compactPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
        SnyggRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SnyggButton(
                elementName = FlorisImeUi.Key.elementName,
                onClick = {
                    runCatching { editorInstance.commitText(" ") }
                },
                modifier = Modifier.weight(2f),
                contentPadding = compactPadding,
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.SpaceBar,
                    contentDescription = stringRes(R.string.akshar__a11y__space),
                )
            }

            val punctuation = if (language == HandwritingLanguage.NEPALI) "।" else "."
            SnyggButton(
                elementName = FlorisImeUi.Key.elementName,
                onClick = {
                    runCatching { editorInstance.commitText(punctuation) }
                },
                modifier = Modifier.weight(0.9f),
                contentPadding = compactPadding,
            ) {
                SnyggText(text = punctuation)
            }

            SnyggButton(
                elementName = FlorisImeUi.Key.elementName,
                onClick = {
                    runCatching { editorInstance.deleteBackwards(OperationUnit.CHARACTERS) }
                },
                modifier = Modifier.weight(1f),
                contentPadding = compactPadding,
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = stringRes(R.string.akshar__a11y__backspace),
                )
            }

            SnyggButton(
                elementName = FlorisImeUi.Key.elementName,
                attributes = mapOf(FlorisImeUi.Attr.Code to KeyCode.ENTER),
                onClick = {
                    runCatching { editorInstance.performEnter() }
                },
                modifier = Modifier.weight(1.1f),
                contentPadding = compactPadding,
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardReturn,
                    contentDescription = stringRes(R.string.akshar__a11y__enter),
                )
            }
        }
    }
}

private fun DrawScope.drawInkPoints(
    points: List<InkPoint>,
    color: Color,
    strokeStyle: Stroke,
) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        drawCircle(
            color = color,
            radius = strokeStyle.width * 0.5f,
            center = Offset(points[0].x, points[0].y),
        )
        return
    }
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val midX = (prev.x + curr.x) * 0.5f
            val midY = (prev.y + curr.y) * 0.5f
            quadraticTo(prev.x, prev.y, midX, midY)
        }
        val last = points.last()
        lineTo(last.x, last.y)
    }
    drawPath(path = path, color = color, style = strokeStyle)
}

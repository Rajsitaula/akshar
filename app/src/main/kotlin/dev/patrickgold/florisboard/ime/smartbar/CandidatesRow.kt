/*
 * Copyright (C) 2024-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

package dev.patrickgold.florisboard.ime.smartbar

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.editor.EditorInstance
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.nlp.ClipboardSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.DateSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SmartPhraseSuggestionCandidate
import dev.patrickgold.florisboard.ime.nlp.SuggestionCandidate
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhrase
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseActionMenuRow
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseEditRequest
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseEditor
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseSuggestions
import dev.patrickgold.florisboard.ime.smartphrase.SmartPhraseUndoRow
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import org.florisboard.lib.android.showShortToast
import org.florisboard.lib.compose.AksharMotionSpecs
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.conditional
import org.florisboard.lib.compose.florisHorizontalScroll
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggSpacer
import org.florisboard.lib.snygg.ui.SnyggText

val CandidatesRowScrollbarHeight = 2.dp

private sealed interface CandidatesRowUiState {
    data object Candidates : CandidatesRowUiState
    data class Menu(val phrase: SmartPhrase) : CandidatesRowUiState
    data class Undo(val phrase: SmartPhrase) : CandidatesRowUiState
}

@Composable
fun CandidatesRow(modifier: Modifier = Modifier) {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val editorInstance by context.editorInstance()
    val keyboardManager by context.keyboardManager()
    val nlpManager by context.nlpManager()
    val subtypeManager by context.subtypeManager()
    val inputFeedbackController = LocalInputFeedbackController.current
    val reducedMotion = LocalReducedMotion.current

    val displayMode by prefs.suggestion.displayMode.collectAsState()
    val candidates by nlpManager.activeCandidatesFlow.collectAsState()
    val lastCommitted by editorInstance.lastCommittedCandidateFlow.collectAsState()
    val pendingDeletedSmartPhrase by nlpManager.pendingDeletedSmartPhraseFlow.collectAsState()
    val smartPhraseRowEventVersion by nlpManager.smartPhraseRowEventVersion.collectAsState()
    val undoFailedMsg = stringRes(R.string.akshar__smart_phrase__row_undo_failed)

    var menuPhrase by remember { mutableStateOf<SmartPhrase?>(null) }
    // Close the inline menu whenever the row changes or the user types/switches session.
    LaunchedEffect(candidates, smartPhraseRowEventVersion) {
        if (menuPhrase != null) {
            menuPhrase = null
        }
    }

    val rowUiState = when {
        menuPhrase != null -> CandidatesRowUiState.Menu(menuPhrase!!)
        pendingDeletedSmartPhrase != null -> CandidatesRowUiState.Undo(pendingDeletedSmartPhrase!!)
        else -> CandidatesRowUiState.Candidates
    }

    AnimatedContent(
        targetState = rowUiState,
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            if (reducedMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                fadeIn(AksharMotionSpecs.fastEffects(false)) togetherWith
                    fadeOut(AksharMotionSpecs.fastEffects(false))
            }
        },
        contentAlignment = Alignment.Center,
        label = "candidatesRowSmartPhraseMode",
        contentKey = { it::class },
    ) { state ->
        when (state) {
            is CandidatesRowUiState.Menu -> {
                SmartPhraseActionMenuRow(
                    onEdit = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        menuPhrase = null
                        SmartPhraseEditor.open(context, SmartPhraseEditRequest.Edit(state.phrase.id))
                    },
                    onDelete = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        menuPhrase = null
                        nlpManager.deleteSmartPhraseWithUndo(state.phrase.id)
                    },
                    onClose = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        menuPhrase = null
                    },
                )
            }
            is CandidatesRowUiState.Undo -> {
                SmartPhraseUndoRow(
                    onUndo = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        nlpManager.undoDeletedSmartPhrase(
                            onRefused = { runCatching { context.showShortToast(undoFailedMsg) } },
                        )
                    },
                    onDismiss = {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        nlpManager.dismissSmartPhraseUndo()
                    },
                )
            }
            CandidatesRowUiState.Candidates -> {
                val showLeadingUndoChip = lastCommitted?.isAutoCommitted == true && candidates.isNotEmpty()
                val totalItemCount = candidates.size + if (showLeadingUndoChip) 1 else 0

                SnyggRow(
                    elementName = FlorisImeUi.SmartbarCandidatesRow.elementName,
                    modifier = Modifier
                        .fillMaxSize()
                        .conditional(displayMode == CandidatesDisplayMode.DYNAMIC_SCROLLABLE && totalItemCount > 1) {
                            florisHorizontalScroll(scrollbarHeight = CandidatesRowScrollbarHeight)
                        },
                    horizontalArrangement = if (totalItemCount > 1) {
                        Arrangement.Start
                    } else {
                        Arrangement.Center
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (candidates.isNotEmpty()) {
                        if (showLeadingUndoChip) {
                            UndoLastCommitChip(
                                lastCommitted = lastCommitted!!,
                                onUndoClick = { keyboardManager.revertLastCommittedCandidate() },
                            )
                            SnyggSpacer(
                                elementName = FlorisImeUi.SmartbarCandidateSpacer.elementName,
                                modifier = Modifier
                                    .width(1.dp)
                                    .fillMaxHeight(0.55f)
                                    .align(Alignment.CenterVertically),
                            )
                        }
                        val maxClassicCandidates = if (showLeadingUndoChip) 2 else 3
                        val list = when (displayMode) {
                            CandidatesDisplayMode.CLASSIC -> {
                                candidates.subList(0, maxClassicCandidates.coerceAtMost(candidates.size))
                            }
                            else -> candidates
                        }
                        val candidateModifier = if (list.size == 1 && !showLeadingUndoChip) {
                            Modifier
                                .fillMaxHeight()
                                .weight(1f, fill = false)
                        } else {
                            Modifier
                                .fillMaxHeight()
                                .conditional(displayMode == CandidatesDisplayMode.CLASSIC) {
                                    weight(1f)
                                }
                                .conditional(displayMode != CandidatesDisplayMode.CLASSIC) {
                                    wrapContentWidth().widthIn(min = 44.dp, max = 148.dp)
                                }
                        }
                        for ((n, candidate) in list.withIndex()) {
                            if (n > 0) {
                                SnyggSpacer(
                                    elementName = FlorisImeUi.SmartbarCandidateSpacer.elementName,
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight(0.55f)
                                        .align(Alignment.CenterVertically),
                                )
                            }
                            // A date or Smart Phrase is of no use when its end is cut off.
                            val isWideChip = (candidate is DateSuggestionCandidate ||
                                candidate is SmartPhraseSuggestionCandidate) &&
                                list.size > 1 &&
                                displayMode != CandidatesDisplayMode.CLASSIC
                            CandidateItem(
                                modifier = if (isWideChip) {
                                    Modifier.fillMaxHeight().wrapContentWidth().widthIn(min = 44.dp, max = 320.dp)
                                } else {
                                    candidateModifier
                                },
                                candidate = candidate,
                                displayMode = displayMode,
                                totalVisibleCandidates = list.size + if (showLeadingUndoChip) 1 else 0,
                                onClick = {
                                    candidates.getOrNull(n)?.let { keyboardManager.commitCandidate(it) }
                                },
                                onLongPress = {
                                    val candidateItem = candidates.getOrNull(n)
                                    when {
                                        candidateItem is SmartPhraseSuggestionCandidate -> {
                                            inputFeedbackController.keyLongPress(TextKeyData.UNSPECIFIED)
                                            menuPhrase = candidateItem.match.phrase
                                            true
                                        }
                                        candidateItem != null && candidateItem.isEligibleForUserRemoval -> {
                                            nlpManager.removeSuggestion(subtypeManager.activeSubtype, candidateItem)
                                        }
                                        else -> false
                                    }
                                },
                                onSmartPhraseEdit = {
                                    val item = candidates.getOrNull(n) as? SmartPhraseSuggestionCandidate
                                    if (item != null) {
                                        SmartPhraseEditor.open(
                                            context,
                                            SmartPhraseEditRequest.Edit(item.match.phrase.id),
                                        )
                                    }
                                },
                                onSmartPhraseDelete = {
                                    val item = candidates.getOrNull(n) as? SmartPhraseSuggestionCandidate
                                    if (item != null) {
                                        nlpManager.deleteSmartPhraseWithUndo(item.match.phrase.id)
                                    }
                                },
                                longPressDelay = prefs.keyboard.longPressDelay.get().toLong(),
                            )
                        }
                    } else if (lastCommitted != null) {
                        UndoLastCommitChip(
                            lastCommitted = lastCommitted!!,
                            onUndoClick = { keyboardManager.revertLastCommittedCandidate() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UndoLastCommitChip(
    lastCommitted: EditorInstance.LastCommittedCandidate,
    onUndoClick: () -> Unit,
) {
    val summary = remember(lastCommitted.committedText, lastCommitted.rawTypedText) {
        AksharCandidatePresentation.formatUndoChipSummary(
            committedText = lastCommitted.committedText,
            rawTypedText = lastCommitted.rawTypedText,
        )
    }
    val undoA11y = stringRes(
        R.string.akshar__a11y__undo_commit,
        "raw" to lastCommitted.rawTypedText,
        "committed" to lastCommitted.committedText,
    )
    SnyggRow(
        elementName = FlorisImeUi.SmartbarCandidateWord.elementName,
        attributes = mapOf("auto-commit" to 1),
        selector = SnyggSelector.NONE,
        modifier = Modifier
            .fillMaxHeight()
            .wrapContentWidth()
            .widthIn(min = 96.dp, max = 260.dp),
        clickAndSemanticsModifier = Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = undoA11y
                role = Role.Button
            }
            .clickable(role = Role.Button, onClick = onUndoClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggIcon(
            modifier = Modifier
                .padding(start = 2.dp)
                .size(16.dp),
            imageVector = Icons.AutoMirrored.Filled.Undo,
            contentDescription = null,
        )
        Spacer(modifier = Modifier.width(5.dp))
        SnyggText(
            elementName = "${FlorisImeUi.SmartbarCandidateWord.elementName}-text",
            attributes = mapOf("auto-commit" to 1),
            selector = SnyggSelector.NONE,
            text = summary,
        )
    }
}

@Composable
private fun CandidateItem(
    candidate: SuggestionCandidate,
    displayMode: CandidatesDisplayMode,
    totalVisibleCandidates: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = { },
    onLongPress: () -> Boolean = { false },
    onSmartPhraseEdit: () -> Unit = { },
    onSmartPhraseDelete: () -> Unit = { },
    longPressDelay: Long,
) = with(LocalDensity.current) {
    var isPressed by remember { mutableStateOf(false) }

    val visualRole = remember(candidate) { AksharCandidatePresentation.classifyRole(candidate) }
    val displayLabel = remember(candidate, visualRole) {
        AksharCandidatePresentation.formatDisplayLabel(candidate, visualRole)
    }
    val showSecondary = remember(candidate, visualRole, displayMode, totalVisibleCandidates) {
        AksharCandidatePresentation.shouldShowSecondaryText(
            candidate = candidate,
            role = visualRole,
            displayMode = displayMode,
            totalVisibleCandidates = totalVisibleCandidates,
        )
    }
    val visibleSecondaryText = remember(candidate, visualRole, displayLabel, showSecondary) {
        if (!showSecondary) {
            null
        } else {
            AksharCandidatePresentation.sanitizeSecondaryText(
                primaryText = candidate.text,
                secondaryText = candidate.secondaryText,
                role = visualRole,
            )?.takeIf { !it.equals(displayLabel.trim(), ignoreCase = true) }
        }
    }

    val a11yDescription = when (visualRole) {
        CandidateVisualRole.PRIMARY_AUTO_COMMIT -> {
            val raw = visibleSecondaryText.orEmpty()
            if (raw.isNotBlank() && !raw.equals(candidate.text.toString().trim(), ignoreCase = true)) {
                stringRes(
                    R.string.akshar__a11y__candidate_primary_from,
                    "text" to candidate.text.toString(),
                    "raw" to raw,
                )
            } else {
                stringRes(
                    R.string.akshar__a11y__candidate_primary,
                    "text" to candidate.text.toString(),
                )
            }
        }
        CandidateVisualRole.VERBATIM -> stringRes(
            R.string.akshar__a11y__candidate_verbatim,
            "text" to candidate.text.toString(),
        )
        CandidateVisualRole.CLIPBOARD -> stringRes(
            R.string.akshar__a11y__candidate_clipboard,
            "text" to candidate.text.toString(),
        )
        CandidateVisualRole.EMOJI -> stringRes(
            R.string.akshar__a11y__candidate_emoji,
            "text" to (candidate.secondaryText?.toString()?.takeIf { it.isNotBlank() } ?: candidate.text.toString()),
        )
        CandidateVisualRole.SECONDARY -> stringRes(
            R.string.akshar__a11y__candidate_secondary,
            "text" to candidate.text.toString(),
        )
        CandidateVisualRole.SMART_PHRASE -> stringRes(
            R.string.akshar__smart_phrase__row_a11y_candidate,
            "text" to SmartPhraseSuggestions.collapseWhitespace(candidate.text.toString()),
        )
    }

    val isSmartPhrase = candidate is SmartPhraseSuggestionCandidate
    val editActionLabel = if (isSmartPhrase) stringRes(R.string.akshar__smart_phrase__row_edit) else ""
    val deleteActionLabel = if (isSmartPhrase) stringRes(R.string.akshar__smart_phrase__row_delete) else ""

    val elementName = if (candidate is ClipboardSuggestionCandidate) {
        FlorisImeUi.SmartbarCandidateClip
    } else {
        FlorisImeUi.SmartbarCandidateWord
    }.elementName
    val attributes = remember(candidate.isEligibleForAutoCommit) {
        mapOf("auto-commit" to if (candidate.isEligibleForAutoCommit) 1 else 0)
    }
    val selector = if (isPressed) SnyggSelector.PRESSED else SnyggSelector.NONE
    val latestOnClick by rememberUpdatedState(onClick)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnSmartPhraseEdit by rememberUpdatedState(onSmartPhraseEdit)
    val latestOnSmartPhraseDelete by rememberUpdatedState(onSmartPhraseDelete)
    val latestLongPressDelay by rememberUpdatedState(longPressDelay)

    SnyggRow(
        elementName = elementName,
        attributes = attributes,
        selector = selector,
        modifier = modifier,
        clickAndSemanticsModifier = Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = a11yDescription
                role = Role.Button
                if (isSmartPhrase) {
                    customActions = listOf(
                        CustomAccessibilityAction(editActionLabel) {
                            latestOnSmartPhraseEdit()
                            true
                        },
                        CustomAccessibilityAction(deleteActionLabel) {
                            latestOnSmartPhraseDelete()
                            true
                        },
                    )
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    isPressed = true
                    if (down.pressed != down.previousPressed) down.consume()
                    var upOrCancel: PointerInputChange? = null
                    try {
                        upOrCancel = withTimeout(latestLongPressDelay) {
                            waitForUpOrCancellation()
                        }
                        upOrCancel?.let { if (it.pressed != it.previousPressed) it.consume() }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        if (latestOnLongPress()) {
                            upOrCancel = null
                            isPressed = false
                        }
                        waitForUpOrCancellation()?.let { if (it.pressed != it.previousPressed) it.consume() }
                    }
                    if (upOrCancel != null) {
                        latestOnClick()
                    }
                    isPressed = false
                }
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (candidate.icon != null) {
            SnyggBox(
                elementName = "$elementName-icon",
                attributes = attributes,
                selector = selector,
            ) {
                SnyggIcon(imageVector = candidate.icon!!, contentDescription = null)
            }
        }
        SnyggColumn(
            modifier = when {
                isSmartPhrase -> Modifier.weight(1f, fill = false)
                displayMode == CandidatesDisplayMode.CLASSIC -> Modifier.weight(1f)
                else -> Modifier
            }.padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SnyggText(
                elementName = "$elementName-text",
                attributes = attributes,
                selector = selector,
                text = displayLabel,
            )
            if (visibleSecondaryText != null) {
                SnyggText(
                    elementName = "$elementName-secondary-text",
                    attributes = attributes,
                    selector = selector,
                    text = visibleSecondaryText,
                )
            }
        }
        if (isSmartPhrase) {
            Spacer(modifier = Modifier.width(3.dp))
            SnyggIcon(
                modifier = Modifier.size(16.dp),
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
            )
        }
    }
}

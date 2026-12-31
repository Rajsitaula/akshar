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

package dev.patrickgold.florisboard.ime.smartbar.quickaction

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.ime.smartbar.SmartbarLayout
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import org.florisboard.lib.snygg.ui.SnyggRow

/** The actions of the default inner row: calendar, sticker, options, clipboard, smart phrase, settings. */
internal const val DEFAULT_BAR_SLOTS = 6

/** Index of the overflow (Options) button in the default row: directly between Sticker and Clipboard. */
internal const val SMARTBAR_OVERFLOW_INDEX = 2

/** Narrower than this, a button is too hard to hit, so fewer are shown instead. */
private const val MIN_SLOT_WIDTH_DP = 31f

/**
 * How many buttons a bar of [widthDp] by [heightDp] shows. Buttons are square when space allows,
 * and narrow equally down to [MIN_SLOT_WIDTH_DP] so all six inner controls (nine on the full bar)
 * still fit on a 320 dp phone.
 */
internal fun smartbarSlotCount(widthDp: Float, heightDp: Float): Int {
    if (widthDp <= 0f || heightDp <= 0f) return 0
    val square = (widthDp / heightDp).toInt()
    val shrunk = (widthDp / MIN_SLOT_WIDTH_DP).toInt().coerceAtMost(DEFAULT_BAR_SLOTS)
    return maxOf(square, shrunk)
}

/**
 * Width for each outer Smartbar button (Collapse, Voice, Language Flag) so all nine controls share
 * equal slot widths down to 320 dp while capping at [barHeightDp] on wider screens.
 */
internal fun smartbarOuterSlotWidthDp(barWidthDp: Float, barHeightDp: Float, outerSlotCount: Int): Float {
    if (barWidthDp <= 0f || barHeightDp <= 0f) return 0f
    val totalSlots = DEFAULT_BAR_SLOTS + outerSlotCount.coerceAtLeast(0)
    return minOf(barHeightDp, barWidthDp / totalSlots)
}

/**
 * Inserts [ToggleOverflowPanelAction] at [overflowIndex] (between Sticker and Clipboard by default)
 * when [showOverflowAction] is `true`.
 */
internal fun buildSmartbarRowItems(
    visibleActions: List<QuickAction>,
    showOverflowAction: Boolean,
    overflowIndex: Int = SMARTBAR_OVERFLOW_INDEX,
): List<QuickAction> {
    if (!showOverflowAction) return visibleActions
    val split = overflowIndex.coerceIn(0, visibleActions.size)
    return buildList(visibleActions.size + 1) {
        addAll(visibleActions.subList(0, split))
        add(ToggleOverflowPanelAction)
        addAll(visibleActions.subList(split, visibleActions.size))
    }
}

/** Returns exactly the dynamic actions that are not currently visible on the Smartbar. */
internal fun overflowDynamicActions(
    dynamicActions: List<QuickAction>,
    visibleDynamicActionsCount: Int,
): List<QuickAction> {
    if (dynamicActions.isEmpty()) return emptyList()
    return dynamicActions.drop(visibleDynamicActionsCount.coerceIn(0, dynamicActions.size))
}

internal val ToggleOverflowPanelAction = QuickAction.InsertKey(TextKeyData.TOGGLE_ACTIONS_OVERFLOW)

@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
fun QuickActionsRow(
    elementName: String,
    modifier: Modifier = Modifier,
) = with(LocalDensity.current) {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()

    val evaluator by keyboardManager.activeSmartbarEvaluator.collectAsState()
    val smartbarLayout by prefs.smartbar.layout.collectAsState()
    val actionArrangement by prefs.smartbar.actionArrangement.collectAsState()
    val sharedActionsExpanded by prefs.smartbar.sharedActionsExpanded.collectAsState()

    val hasPrependedSticky = smartbarLayout == SmartbarLayout.ACTIONS_ONLY && actionArrangement.stickyAction != null
    val dynamicActions = remember(smartbarLayout, actionArrangement) {
        if (hasPrependedSticky) {
            buildList {
                add(actionArrangement.stickyAction!!)
                addAll(actionArrangement.dynamicActions)
            }
        } else {
            actionArrangement.dynamicActions
        }
    }
    val showOverflowAction = actionArrangement.stickyAction != null ||
        smartbarLayout != SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED || !sharedActionsExpanded

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toDp()
        val height = constraints.maxHeight.toDp()
        val slotCount = smartbarSlotCount(width.value, height.value)
        val slotModifier = if (slotCount > 0) {
            Modifier
                .width(width / slotCount)
                .fillMaxHeight()
        } else {
            Modifier.fillMaxHeight()
        }
        val numActionsToShow = (slotCount - (if (showOverflowAction) 1 else 0)).coerceAtLeast(0)
        val visibleActions = dynamicActions
            .subList(0, numActionsToShow.coerceAtMost(dynamicActions.size))
        val overflowIndex = if (hasPrependedSticky) SMARTBAR_OVERFLOW_INDEX + 1 else SMARTBAR_OVERFLOW_INDEX
        val rowItems = if (slotCount > 0) {
            buildSmartbarRowItems(
                visibleActions = visibleActions,
                showOverflowAction = showOverflowAction,
                overflowIndex = overflowIndex,
            )
        } else {
            emptyList()
        }

        SideEffect {
            keyboardManager.smartbarVisibleDynamicActionsCount =
                if (hasPrependedSticky) {
                    numActionsToShow - 1
                } else {
                    numActionsToShow
                }.coerceAtLeast(0)
        }

        SnyggRow(
            elementName = elementName,
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            for (action in rowItems) {
                QuickActionButton(action, evaluator, slotModifier)
            }
        }
    }
}

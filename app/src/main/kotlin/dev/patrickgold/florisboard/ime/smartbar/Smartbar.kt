/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.core.AksharSubtypeDisplay
import dev.patrickgold.florisboard.ime.editor.EditorRange
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.nlp.NlpInlineAutofill
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickAction
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickActionButton
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickActionsRow
import dev.patrickgold.florisboard.ime.smartbar.quickaction.ToggleOverflowPanelAction
import dev.patrickgold.florisboard.ime.smartbar.quickaction.keyData
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.launch
import org.florisboard.lib.android.AndroidVersion
import org.florisboard.lib.compose.horizontalTween
import org.florisboard.lib.compose.rememberReducedMotionEnabled
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.compose.verticalTween
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggIconButton
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery

const val AnimationDuration = 200

/**
 * Determines whether the dedicated Flag Language Switch button should be rendered directly to
 * the right of the Smartbar sticky action (Voice Input mic). Returns `false` only if the user
 * already customized their sticky action slot to [KeyCode.LANGUAGE_SWITCH] so we never show two
 * duplicate Flag switches side by side.
 */
internal fun shouldShowDedicatedSmartbarLanguageSwitch(
    stickyAction: QuickAction?,
    smartbarLayout: SmartbarLayout = SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED,
): Boolean {
    if (smartbarLayout == SmartbarLayout.SUGGESTIONS_ONLY || smartbarLayout == SmartbarLayout.ACTIONS_ONLY) {
        return true
    }
    return stickyAction?.keyData()?.code != KeyCode.LANGUAGE_SWITCH
}

/**
 * Selects crisp single-line font sizing for Akshar's Flag/mode badges (`🇳🇵`, `🇺🇸`, `🇳🇵य`,
 * `🇳🇵अ`, `🇺🇸→🇳🇵`) inside the Smartbar action slot.
 */
internal fun computeSmartbarFlagBadgeFontSizeSp(badge: String): Int {
    return when {
        badge.contains("\u2192") -> 11
        badge.length > 4 -> 13
        else -> 18
    }
}

val VerticalEnterTransition = EnterTransition.verticalTween(AnimationDuration)
val VerticalExitTransition = ExitTransition.verticalTween(AnimationDuration)

private val HorizontalEnterTransition = EnterTransition.horizontalTween(AnimationDuration)
private val HorizontalExitTransition = ExitTransition.horizontalTween(AnimationDuration)

private val NoEnterTransition = EnterTransition.horizontalTween(0)
private val NoExitTransition = ExitTransition.horizontalTween(0)

private val AnimationTween = tween<Float>(AnimationDuration)
private val NoAnimationTween = tween<Float>(0)

@Composable
fun Smartbar() {
    val prefs by FlorisPreferenceStore
    val smartbarEnabled by prefs.smartbar.enabled.collectAsState()
    val extendedActionsPlacement by prefs.smartbar.extendedActionsPlacement.collectAsState()

    AnimatedVisibility(
        visible = smartbarEnabled,
        enter = VerticalEnterTransition,
        exit = VerticalExitTransition,
    ) {
        when (extendedActionsPlacement) {
            ExtendedActionsPlacement.ABOVE_CANDIDATES -> {
                SnyggColumn(FlorisImeUi.Smartbar.elementName) {
                    SmartbarSecondaryRow()
                    SmartbarMainRow()
                }
            }

            ExtendedActionsPlacement.BELOW_CANDIDATES -> {
                SnyggColumn(FlorisImeUi.Smartbar.elementName) {
                    SmartbarMainRow()
                    SmartbarSecondaryRow()
                }
            }

            ExtendedActionsPlacement.OVERLAY_APP_UI -> {
                SnyggBox(FlorisImeUi.Smartbar.elementName,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(FlorisImeSizing.smartbarHeight),
                    allowClip = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(FlorisImeSizing.smartbarHeight * 2)
                            .absoluteOffset(y = -FlorisImeSizing.smartbarHeight),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        SmartbarSecondaryRow()
                    }
                    SmartbarMainRow()
                }
            }
        }
    }
}

@Composable
private fun SmartbarMainRow(modifier: Modifier = Modifier) {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val nlpManager by context.nlpManager()
    val scope = rememberCoroutineScope()

    val inlineSuggestions by NlpInlineAutofill.suggestions.collectAsState()
    LaunchedEffect(inlineSuggestions) {
        nlpManager.autoExpandCollapseSmartbarActions(null, inlineSuggestions)
    }
    val shouldShowInlineSuggestionsUi = AndroidVersion.ATLEAST_API30_R && inlineSuggestions.isNotEmpty()

    val smartbarLayout by prefs.smartbar.layout.collectAsState()
    val flipToggles by prefs.smartbar.flipToggles.collectAsState()
    val sharedActionsExpanded by prefs.smartbar.sharedActionsExpanded.collectAsState()
    val extendedActionsExpanded by prefs.smartbar.extendedActionsExpanded.collectAsState()

    val shouldAnimatePref by prefs.smartbar.sharedActionsExpandWithAnimation.collectAsState()
    val reducedMotion = rememberReducedMotionEnabled()
    val shouldAnimate = shouldAnimatePref && !reducedMotion

    // Akshar: one-tap contextual Selection Actions (Sticker / Style / Translate / Convert).
    // Privacy-gated OFF for raw, password/PIN, number/phone/date and Incognito editors.
    // Derive only selection range + text via distinctUntilChanged so ordinary typing without
    // a text selection does not recompose SmartbarMainRow on every keystroke.
    val editorInstance by context.editorInstance()
    val selectionSnapshotFlow = remember(editorInstance) {
        editorInstance.activeContentFlow
            .map { content ->
                if (content.selection.isSelectionMode) {
                    content.selection to content.selectedText
                } else {
                    EditorRange.Unspecified to ""
                }
            }
            .distinctUntilChanged()
    }
    val selectionSnapshot by selectionSnapshotFlow.collectAsState(initial = EditorRange.Unspecified to "")
    val activeInfo by editorInstance.activeInfoFlow.collectAsState()
    val activeState by keyboardManager.activeState.collectAsState()
    val selectionActionsContext = SelectionActionsContext(
        selectedText = selectionSnapshot.second,
        isRawInputEditor = activeInfo.isRawInputEditor,
        isPasswordField = activeState.keyVariation == KeyVariation.PASSWORD ||
            SelectionActionsPolicy.isPasswordVariation(activeInfo.inputAttributes.variation),
        isNonTextField = SelectionActionsPolicy.isNonTextType(activeInfo.inputAttributes.type),
        isIncognito = activeState.isIncognitoMode,
        noPersonalizedLearning = activeInfo.imeOptions.flagNoPersonalizedLearning,
    )
    val selectionActionsAllowed = SelectionActionsPolicy.isAllowed(selectionActionsContext)
    val selectionKey = "${selectionSnapshot.first.start}:${selectionSnapshot.first.end}"
    var dismissedSelectionKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectionActionsAllowed) {
        if (!selectionActionsAllowed) dismissedSelectionKey = null
    }
    val showSelectionActions = selectionActionsAllowed && dismissedSelectionKey != selectionKey

    @Composable
    fun SharedActionsToggle() {
        val incognitoDisplayMode = prefs.keyboard.incognitoDisplayMode.collectAsState()
        val isIncognitoMode = activeState.isIncognitoMode
        val showIncognitoIcon = isIncognitoMode &&
            incognitoDisplayMode.value == IncognitoDisplayMode.REPLACE_SHARED_ACTIONS_TOGGLE
        val toggleDescription = stringRes(
            when {
                showIncognitoIcon && sharedActionsExpanded -> R.string.akshar__a11y__smartbar_actions_collapse_incognito
                showIncognitoIcon -> R.string.akshar__a11y__smartbar_actions_expand_incognito
                sharedActionsExpanded -> R.string.akshar__a11y__smartbar_actions_collapse
                else -> R.string.akshar__a11y__smartbar_actions_expand
            }
        )
        SnyggIconButton(
            elementName = FlorisImeUi.SmartbarSharedActionsToggle.elementName,
            onClick = {
                if (/* was */ sharedActionsExpanded) {
                    keyboardManager.activeState.isActionsOverflowVisible = false
                }
                scope.launch {
                    prefs.smartbar.sharedActionsExpanded.set(!sharedActionsExpanded)
                }
            },
            modifier = Modifier
                .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                .aspectRatio(1f)
                .semantics(mergeDescendants = true) {
                    contentDescription = toggleDescription
                    role = Role.Button
                },
        ) {
            val transition = updateTransition(sharedActionsExpanded, label = "sharedActionsExpandedToggleBtn")
            val rotation by transition.animateFloat(
                transitionSpec = {
                    if (shouldAnimate) AnimationTween else NoAnimationTween
                },
                label = "rotation",
            ) {
                if (it) 180f else 0f
            }
            val arrowIcon = if (flipToggles) {
                Icons.AutoMirrored.Default.KeyboardArrowLeft
            } else {
                Icons.AutoMirrored.Default.KeyboardArrowRight
            }
            val icon = if (showIncognitoIcon) {
                ImageVector.vectorResource(id = R.drawable.ic_incognito)
            } else {
                arrowIcon
            }
            SnyggIcon(
                modifier = Modifier.rotate(if (incognitoDisplayMode.value == IncognitoDisplayMode.DISPLAY_BEHIND_KEYBOARD) rotation else 0f),
                imageVector = icon,
                contentDescription = null,
            )
        }
    }

    @Composable
    fun RowScope.CenterContent() {
        val expanded = sharedActionsExpanded && smartbarLayout == SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            val enterTransition = if (shouldAnimate) HorizontalEnterTransition else NoEnterTransition
            val exitTransition = if (shouldAnimate) HorizontalExitTransition else NoExitTransition
            this@CenterContent.AnimatedVisibility(
                visible = !expanded,
                enter = enterTransition,
                exit = exitTransition,
            ) {
                if (shouldShowInlineSuggestionsUi) {
                    InlineSuggestionsUi(inlineSuggestions)
                } else {
                    CandidatesRow()
                }
            }
            this@CenterContent.AnimatedVisibility(
                visible = expanded,
                enter = enterTransition,
                exit = exitTransition,
            ) {
                QuickActionsRow(
                    FlorisImeUi.SmartbarSharedActionsRow.elementName,
                    modifier = modifier.fillMaxSize(),
                )
            }
        }
    }

    @Composable
    fun ExtendedActionsToggle() {
        val toggleDescription = stringRes(
            if (extendedActionsExpanded) {
                R.string.akshar__a11y__smartbar_extended_collapse
            } else {
                R.string.akshar__a11y__smartbar_extended_expand
            }
        )
        SnyggIconButton(
            FlorisImeUi.SmartbarExtendedActionsToggle.elementName,
            onClick = {
                if (/* was */ extendedActionsExpanded) {
                    keyboardManager.activeState.isActionsOverflowVisible = false
                }
                scope.launch {
                    prefs.smartbar.extendedActionsExpanded.set(!extendedActionsExpanded)
                }
            },
            modifier = Modifier
                .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                .aspectRatio(1f)
                .semantics(mergeDescendants = true) {
                    contentDescription = toggleDescription
                    role = Role.Button
                },
        ) {
            val transition = updateTransition(extendedActionsExpanded, label = "smartbarSecondaryRowToggleBtn")
            val alpha by transition.animateFloat(label = "alpha") { if (it) 1f else 0f }
            val rotation by transition.animateFloat(label = "rotation") { if (it) 180f else 0f }
            // Expanded icon
            SnyggIcon(
                FlorisImeUi.SmartbarExtendedActionsToggle.elementName,
                modifier = Modifier
                    .alpha(alpha)
                    .rotate(rotation),
                imageVector = Icons.Default.UnfoldLess,
                contentDescription = null,
            )
            // Not expanded icon
            SnyggIcon(
                FlorisImeUi.SmartbarExtendedActionsToggle.elementName,
                modifier = Modifier
                    .alpha(1f - alpha)
                    .rotate(rotation - 180f),
                imageVector = Icons.Default.UnfoldMore,
                contentDescription = null,
            )
        }
    }

    @Composable
    fun StickyAction() {
        val actionArrangement by prefs.smartbar.actionArrangement.collectAsState()
        val evaluator by keyboardManager.activeSmartbarEvaluator.collectAsState()

        val action = when {
            actionArrangement.stickyAction != null -> {
                actionArrangement.stickyAction
            }

            smartbarLayout == SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED && sharedActionsExpanded -> {
                ToggleOverflowPanelAction
            }

            else -> null
        }

        if (action != null) {
            QuickActionButton(
                modifier = Modifier.padding(horizontal = 2.dp),
                action = action,
                evaluator = evaluator,
            )
        } else {
            Spacer(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .aspectRatio(1f),
            )
        }
    }

    @Composable
    fun SmartbarLanguageSwitchButton(modifier: Modifier = Modifier) {
        val actionArrangement by prefs.smartbar.actionArrangement.collectAsState()
        if (!shouldShowDedicatedSmartbarLanguageSwitch(actionArrangement.stickyAction, smartbarLayout)) {
            return
        }
        val subtypeManager by context.subtypeManager()
        val activeSubtype by subtypeManager.activeSubtypeFlow.collectAsState()
        val subtypes by subtypeManager.subtypesFlow.collectAsState()
        val inputFeedbackController = LocalInputFeedbackController.current
        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()

        val badge = remember(activeSubtype) { AksharSubtypeDisplay.flagBadge(activeSubtype) }
        val badgeFontSizeSp = remember(badge) { computeSmartbarFlagBadgeFontSizeSp(badge) }
        val a11yDescription = stringRes(
            R.string.akshar__a11y__language_switch,
            "layout" to AksharSubtypeDisplay.accessibilityLabel(activeSubtype),
        )
        val attributes = remember { mapOf(FlorisImeUi.Attr.Code to KeyCode.LANGUAGE_SWITCH) }
        val selector = if (isPressed) SnyggSelector.PRESSED else null

        SnyggBox(
            elementName = FlorisImeUi.SmartbarActionKey.elementName,
            attributes = attributes,
            selector = selector,
            modifier = modifier
                .padding(start = 2.dp, end = 4.dp)
                .fillMaxHeight()
                .widthIn(min = FlorisImeSizing.smartbarHeight),
            clickAndSemanticsModifier = Modifier
                .semantics(mergeDescendants = true) {
                    contentDescription = a11yDescription
                    role = Role.Button
                }
                .indication(interactionSource, LocalIndication.current)
                .pointerInput(subtypes.size) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val press = PressInteraction.Press(down.position)
                        inputFeedbackController.keyPress(TextKeyData.LANGUAGE_SWITCH)
                        interactionSource.tryEmit(press)
                        val longPressDelay = prefs.keyboard.longPressDelay.get().toLong()
                        val up = try {
                            withTimeout(longPressDelay) {
                                waitForUpOrCancellation()
                            }
                        } catch (_: PointerEventTimeoutCancellationException) {
                            inputFeedbackController.keyLongPress(TextKeyData.LANGUAGE_SWITCH)
                            keyboardManager.activeState.isActionsOverflowVisible = false
                            keyboardManager.activeState.isSubtypeSelectionVisible = true
                            interactionSource.tryEmit(PressInteraction.Release(press))
                            waitForUpOrCancellation()?.consume()
                            return@awaitEachGesture
                        }
                        if (up != null) {
                            up.consume()
                            interactionSource.tryEmit(PressInteraction.Release(press))
                            keyboardManager.activeState.isActionsOverflowVisible = false
                            if (subtypes.size > 1) {
                                subtypeManager.switchToNextSubtype()
                            } else {
                                keyboardManager.activeState.isSubtypeSelectionVisible = true
                            }
                        } else {
                            interactionSource.tryEmit(PressInteraction.Cancel(press))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                modifier = Modifier.padding(horizontal = 4.dp),
                text = badge,
                color = LocalContentColor.current,
                fontSize = badgeFontSizeSp.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }

    SideEffect {
        if (!shouldAnimatePref) {
            scope.launch {
                prefs.smartbar.sharedActionsExpandWithAnimation.set(true)
            }
        }
    }

    SnyggRow(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.smartbarHeight),
    ) {
        if (showSelectionActions) {
            SelectionActionsBar(
                selectedText = selectionActionsContext.selectedText,
                isPrivacyBlocked = !selectionActionsAllowed,
                onDismiss = { dismissedSelectionKey = selectionKey },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp),
            )
        } else when (smartbarLayout) {
            SmartbarLayout.SUGGESTIONS_ONLY -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    if (shouldShowInlineSuggestionsUi) {
                        InlineSuggestionsUi(inlineSuggestions)
                    } else {
                        CandidatesRow()
                    }
                }
                SmartbarLanguageSwitchButton()
            }

            SmartbarLayout.ACTIONS_ONLY -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    if (shouldShowInlineSuggestionsUi) {
                        InlineSuggestionsUi(inlineSuggestions)
                    } else {
                        QuickActionsRow(FlorisImeUi.SmartbarSharedActionsRow.elementName)
                    }
                }
                SmartbarLanguageSwitchButton()
            }

            SmartbarLayout.SUGGESTIONS_ACTIONS_SHARED -> {
                if (!flipToggles) {
                    SharedActionsToggle()
                    CenterContent()
                    StickyAction()
                    SmartbarLanguageSwitchButton()
                } else {
                    StickyAction()
                    SmartbarLanguageSwitchButton()
                    CenterContent()
                    SharedActionsToggle()
                }
            }

            SmartbarLayout.SUGGESTIONS_ACTIONS_EXTENDED -> {
                if (!flipToggles) {
                    ExtendedActionsToggle()
                    CenterContent()
                    StickyAction()
                    SmartbarLanguageSwitchButton()
                } else {
                    StickyAction()
                    SmartbarLanguageSwitchButton()
                    CenterContent()
                    ExtendedActionsToggle()
                }
            }
        }
    }
}

@Composable
private fun SmartbarSecondaryRow(modifier: Modifier = Modifier) {
    val prefs by FlorisPreferenceStore
    val smartbarLayout by prefs.smartbar.layout.collectAsState()
    val secondaryRowStyle = rememberSnyggThemeQuery(FlorisImeUi.SmartbarExtendedActionsRow.elementName)
    val windowStyle = rememberSnyggThemeQuery(FlorisImeUi.Window.elementName)
    val extendedActionsExpanded by prefs.smartbar.extendedActionsExpanded.collectAsState()
    val extendedActionsPlacement by prefs.smartbar.extendedActionsPlacement.collectAsState()
    val background = secondaryRowStyle.background().let { color ->
        if (extendedActionsPlacement == ExtendedActionsPlacement.OVERLAY_APP_UI) {
            if (color.isUnspecified || color.alpha == 0f) {
                windowStyle.background(default = Color.Black)
            } else {
                color
            }
        } else {
            color
        }
    }

    AnimatedVisibility(
        visible = smartbarLayout == SmartbarLayout.SUGGESTIONS_ACTIONS_EXTENDED && extendedActionsExpanded,
        enter = VerticalEnterTransition,
        exit = VerticalExitTransition,
    ) {
        QuickActionsRow(
            FlorisImeUi.SmartbarExtendedActionsRow.elementName,
            modifier = modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight)
                .background(background),
        )
    }
}

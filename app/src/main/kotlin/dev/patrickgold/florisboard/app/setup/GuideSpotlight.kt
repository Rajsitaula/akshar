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

package dev.patrickgold.florisboard.app.setup

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Returns `true` when Android's global animator duration scale is disabled (`0f`), indicating that
 * looping animations and pulsing highlights should be suppressed.
 */
@Composable
internal fun rememberReducedMotionEnabled(): Boolean =
    org.florisboard.lib.compose.rememberReducedMotionEnabled()

private class LastRectHolder(var rect: Rect? = null)

/**
 * Spotlight scrim overlay drawn directly over [AksharKeyboardIllustration].
 *
 * Draws a 55% black scrim with a rounded `BlendMode.Clear` cut-out (10dp corners, 6dp padding)
 * around [target], framed by a 3dp accent ring and a 2dp white halo. Target transitions smoothly
 * animate each edge, and the gentle halo pulse is disabled when [reducedMotion] is `true`.
 */
@Composable
fun GuideSpotlight(
    target: Rect?,
    ringColor: Color,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = rememberReducedMotionEnabled(),
) {
    // Preserve the most recent non-empty target across one-frame layout transitions
    // (such as toggling between the key grid and the utilities panel) so edge animations
    // stay attached instead of tearing down and jumping.
    val lastKnownHolder = remember { LastRectHolder() }
    val validTarget = target?.takeUnless { it.isEmpty }
    if (validTarget != null) {
        lastKnownHolder.rect = validTarget
    }
    val activeTarget = validTarget ?: lastKnownHolder.rect ?: return

    val edgeSpec: AnimationSpec<Float> = if (reducedMotion) {
        snap()
    } else {
        tween(durationMillis = 280, easing = FastOutSlowInEasing)
    }

    val animLeft by animateFloatAsState(
        targetValue = activeTarget.left,
        animationSpec = edgeSpec,
        label = "spotlightLeft",
    )
    val animTop by animateFloatAsState(
        targetValue = activeTarget.top,
        animationSpec = edgeSpec,
        label = "spotlightTop",
    )
    val animRight by animateFloatAsState(
        targetValue = activeTarget.right,
        animationSpec = edgeSpec,
        label = "spotlightRight",
    )
    val animBottom by animateFloatAsState(
        targetValue = activeTarget.bottom,
        animationSpec = edgeSpec,
        label = "spotlightBottom",
    )

    val pulseProgress = if (reducedMotion) {
        0f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "spotlightPulse")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "spotlightPulseProgress",
        ).value
    }

    Canvas(
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
        },
    ) {
        val paddingPx = 6.dp.toPx()
        val cutoutCornerPx = 10.dp.toPx()
        val scrimCornerPx = 12.dp.toPx()
        val ringStrokePx = 3.dp.toPx()
        val haloStrokePx = 2.dp.toPx()
        val maxPulseOutsetPx = if (reducedMotion) 0f else 1.5.dp.toPx()
        val pulseOutsetPx = pulseProgress * maxPulseOutsetPx
        val edgeMarginPx = ringStrokePx / 2f + haloStrokePx + maxPulseOutsetPx

        if (size.width <= edgeMarginPx * 2f || size.height <= edgeMarginPx * 2f) {
            return@Canvas
        }

        val maxRight = size.width - edgeMarginPx
        val maxBottom = size.height - edgeMarginPx
        val cutoutLeft = (animLeft - paddingPx).coerceIn(edgeMarginPx, maxRight)
        val cutoutTop = (animTop - paddingPx).coerceIn(edgeMarginPx, maxBottom)
        val cutoutRight = (animRight + paddingPx).coerceIn(cutoutLeft, maxRight)
        val cutoutBottom = (animBottom + paddingPx).coerceIn(cutoutTop, maxBottom)
        val cutoutWidth = cutoutRight - cutoutLeft
        val cutoutHeight = cutoutBottom - cutoutTop

        drawRoundRect(
            color = Color.Black.copy(alpha = 0.55f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = CornerRadius(scrimCornerPx, scrimCornerPx),
        )

        if (cutoutWidth > 0f && cutoutHeight > 0f) {
            val effectiveCornerPx = minOf(cutoutCornerPx, cutoutWidth / 2f, cutoutHeight / 2f)

            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(cutoutLeft, cutoutTop),
                size = Size(cutoutWidth, cutoutHeight),
                cornerRadius = CornerRadius(effectiveCornerPx, effectiveCornerPx),
                blendMode = BlendMode.Clear,
            )

            val haloOffsetPx = (ringStrokePx + haloStrokePx) / 2f + pulseOutsetPx
            val haloAlpha = if (reducedMotion) 0.85f else (0.90f - 0.35f * pulseProgress)
            val haloCornerPx = effectiveCornerPx + haloOffsetPx
            drawRoundRect(
                color = Color.White.copy(alpha = haloAlpha),
                topLeft = Offset(cutoutLeft - haloOffsetPx, cutoutTop - haloOffsetPx),
                size = Size(cutoutWidth + haloOffsetPx * 2f, cutoutHeight + haloOffsetPx * 2f),
                cornerRadius = CornerRadius(haloCornerPx, haloCornerPx),
                style = Stroke(width = haloStrokePx),
            )

            drawRoundRect(
                color = ringColor,
                topLeft = Offset(cutoutLeft, cutoutTop),
                size = Size(cutoutWidth, cutoutHeight),
                cornerRadius = CornerRadius(effectiveCornerPx, effectiveCornerPx),
                style = Stroke(width = ringStrokePx),
            )
        }
    }
}
